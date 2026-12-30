package ai.antigem.desktop.transport

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@Serializable
data class LocalLinkConfig(
    val username: String = "NothingPC",
    val token: String = "",
    val bridgePort: Int = 1234,
    val hubPort: Int = 1235,
)

data class LocalBridgeStatus(
    val running: Boolean = false,
    val starting: Boolean = false,
    val bundledAvailable: Boolean = false,
    val shellName: String = "PowerShell / CMD",
    val bridgePort: Int = 1234,
    val hubPort: Int = 1235,
    val username: String = "NothingPC",
    val token: String = "",
    val localIp: String = "127.0.0.1",
    val qrPort: Int = 1242,
    val qrHubPort: Int = 1243,
    val qrPayload: String = "",
    val connectedPhone: String? = null,
    val error: String? = null,
    val logs: List<String> = emptyList(),
)

data class PhoneVerifyResult(
    val ok: Boolean,
    val hubPort: Int = 1241,
    val device: String = "",
    val error: String? = null,
)

/**
 * Manages the bundled Windows `agy_ide_bridge.exe` (with ConPTY PowerShell/CMD terminal),
 * persisted Username + 12-character token generation, and Android Phone Link verification.
 */
object WindowsLocalBridge {
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
    private const val TOKEN_LEN = 12
    private val random = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    @Volatile private var process: Process? = null
    @Volatile private var qrBridgeServer: ServerSocket? = null
    @Volatile private var qrHubServer: ServerSocket? = null
    private val qrRunning = AtomicBoolean(false)
    private val qrAuthorizedIps = ConcurrentHashMap<String, Long>()
    private val qrPool = Executors.newCachedThreadPool()
    private val logRing = ArrayDeque<String>()

    private val _status = MutableStateFlow(LocalBridgeStatus(shellName = detectShell().first, bundledAvailable = hasBundledBridge()))
    val status: StateFlow<LocalBridgeStatus> = _status.asStateFlow()

    fun generateToken(): String = buildString(TOKEN_LEN) {
        repeat(TOKEN_LEN) { append(ALPHABET[random.nextInt(ALPHABET.length)]) }
    }

    private fun appDataDir(): Path {
        val local = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
            ?: File(System.getProperty("user.home"), "AppData/Local").absolutePath
        return Path.of(local, "Nothing").also { Files.createDirectories(it) }
    }

    private fun configFile(): File = appDataDir().resolve("local-link.json").toFile()

    fun hasBundledBridge(): Boolean =
        WindowsLocalBridge::class.java.getResource("/bridge/agy_ide_bridge.exe") != null

    fun detectShell(): Pair<String, List<String>> {
        val pathDirs = System.getenv("PATH").orEmpty().split(File.pathSeparator)
        fun findExe(name: String): String? = pathDirs.asSequence()
            .map { File(it, name) }
            .firstOrNull { it.isFile && it.canExecute() }?.absolutePath
            ?: File("C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\$name").takeIf { it.isFile }?.absolutePath
            ?: File("C:\\Windows\\System32\\$name").takeIf { it.isFile }?.absolutePath

        findExe("pwsh.exe")?.let { return "PowerShell 7" to listOf(it, "-NoLogo") }
        findExe("powershell.exe")?.let { return "Windows PowerShell" to listOf(it, "-NoLogo") }
        val comspec = System.getenv("COMSPEC")?.takeIf { File(it).isFile } ?: "cmd.exe"
        return "CMD" to listOf(comspec)
    }

    fun openShell(workdir: File? = null) {
        runCatching {
            val (_, cmd) = detectShell()
            val dir = workdir?.takeIf { it.isDirectory } ?: File(System.getProperty("user.home"))
            val isWin = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
            val full = if (isWin) listOf("cmd.exe", "/c", "start", "") + cmd else cmd
            ProcessBuilder(full).directory(dir).start()
        }
    }

    fun loadConfig(): LocalLinkConfig {
        val f = configFile()
        val parsed = runCatching {
            if (f.isFile) json.decodeFromString(LocalLinkConfig.serializer(), f.readText()) else null
        }.getOrNull()
        val defaultUser = System.getProperty("user.name").orEmpty()
            .replace(Regex("[^A-Za-z0-9_-]"), "").ifBlank { "NothingPC" }.take(24)
        val cfg = LocalLinkConfig(
            username = parsed?.username?.takeIf { it.isNotBlank() } ?: defaultUser,
            token = parsed?.token?.takeIf { it.length == TOKEN_LEN } ?: generateToken(),
            bridgePort = parsed?.bridgePort?.takeIf { it in 1024..65530 } ?: 1234,
            hubPort = parsed?.hubPort?.takeIf { it in 1024..65531 } ?: 1235,
        )
        saveConfig(cfg)
        _status.value = _status.value.copy(
            username = cfg.username,
            token = cfg.token,
            bridgePort = cfg.bridgePort,
            hubPort = cfg.hubPort,
            shellName = detectShell().first,
            bundledAvailable = hasBundledBridge(),
            localIp = localLanIp(),
            running = process?.isAlive == true,
        )
        return cfg
    }

    private fun saveConfig(cfg: LocalLinkConfig) {
        runCatching { configFile().writeText(json.encodeToString(LocalLinkConfig.serializer(), cfg)) }
    }

    fun updateUsername(username: String): LocalLinkConfig {
        val cur = loadConfig()
        val clean = username.trim().replace(Regex("\\s+"), "_").take(32).ifBlank { "NothingPC" }
        return cur.copy(username = clean).also {
            saveConfig(it)
            _status.value = _status.value.copy(username = it.username)
        }
    }

    private fun pcDisplayName(): String = runCatching {
        InetAddress.getLocalHost().hostName
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Windows PC"

    fun buildQrPayload(ip: String, qrPort: Int, qrHubPort: Int, username: String, token: String): String {
        fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
        return """{"t":"nothing-qr","v":1,"ip":"${esc(ip)}","port":$qrPort,"hub":$qrHubPort,"user":"${esc(username)}","tok":"${esc(token)}","name":"${esc(pcDisplayName())}"}"""
    }

    private fun startQrRelay(localBridgePort: Int, localHubPort: Int, token: String, username: String) {
        stopQrRelay()
        runCatching {
            val qrPort = pickFreePort(1242, avoid = localBridgePort)
            val qrHubPort = pickFreePort(qrPort + 1, avoid = localHubPort)
            val bs = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("0.0.0.0", qrPort))
            }
            val hs = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("0.0.0.0", qrHubPort))
            }
            qrBridgeServer = bs
            qrHubServer = hs
            qrRunning.set(true)
            val ip = localLanIp()
            val payload = buildQrPayload(ip, qrPort, qrHubPort, username, token)
            _status.value = _status.value.copy(
                localIp = ip,
                qrPort = qrPort,
                qrHubPort = qrHubPort,
                qrPayload = payload,
            )
            qrPool.execute { qrAcceptLoop(bs, localBridgePort, token, isHub = false) }
            qrPool.execute { qrAcceptLoop(hs, localHubPort, token, isHub = true) }
        }
    }

    fun stopQrRelay() {
        qrRunning.set(false)
        qrAuthorizedIps.clear()
        runCatching { qrBridgeServer?.close() }
        runCatching { qrHubServer?.close() }
        qrBridgeServer = null
        qrHubServer = null
    }

    private fun qrAcceptLoop(server: ServerSocket, targetPort: Int, token: String, isHub: Boolean) {
        while (qrRunning.get() && !server.isClosed) {
            val client = try { server.accept() } catch (_: Exception) { break }
            qrPool.execute {
                runCatching {
                    if (isHub) handleQrHubClient(client, targetPort)
                    else handleQrBridgeClient(client, targetPort, token)
                }
            }
        }
    }

    private fun handleQrHubClient(client: Socket, localHubPort: Int) {
        val ip = client.inetAddress?.hostAddress.orEmpty()
        client.use { src ->
            if (!qrAuthorizedIps.containsKey(ip)) return
            Socket("127.0.0.1", localHubPort).use { dst ->
                val t = qrPool.submit { runCatching { copyStream(src.getInputStream(), dst.getOutputStream()) } }
                runCatching { copyStream(dst.getInputStream(), src.getOutputStream()) }
                t.cancel(true)
            }
        }
    }

    private fun handleQrBridgeClient(client: Socket, localBridgePort: Int, token: String) {
        val ip = client.inetAddress?.hostAddress.orEmpty()
        client.use { src ->
            src.soTimeout = 30_000
            val inp = BufferedInputStream(src.getInputStream())
            val out = src.getOutputStream()
            val headBytes = readHttpHeader(inp) ?: return
            val headText = String(headBytes, Charsets.ISO_8859_1)
            val lines = headText.split("\r\n")
            if (lines.isEmpty()) return
            val reqParts = lines[0].split(" ")
            if (reqParts.size < 3) return
            val path = reqParts[1].substringBefore('?')
            val headers = LinkedHashMap<String, String>()
            for (i in 1 until lines.size) {
                val line = lines[i]
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }

            if (path == "/api/nothing-qr/pair") {
                val got = headers["x-nothing-token"].orEmpty()
                val ok = MessageDigest.isEqual(got.toByteArray(Charsets.UTF_8), token.toByteArray(Charsets.UTF_8))
                if (!ok) {
                    writeSimpleJson(out, 401, """{"ok":false,"error":"Invalid token"}""")
                    return
                }
                val device = headers["x-nothing-device"].orEmpty().ifBlank { ip }.take(40)
                qrAuthorizedIps[ip] = System.currentTimeMillis()
                _status.value = _status.value.copy(connectedPhone = "$device ($ip)")
                val safeName = pcDisplayName().replace("\\", "\\\\").replace("\"", "\\\"")
                writeSimpleJson(out, 200, """{"ok":true,"name":"$safeName"}""")
                return
            }

            val expectedFramed = "x-ag${token}_9qx".lowercase()
            val isUpgrade = headers["upgrade"]?.equals("websocket", ignoreCase = true) == true
            val isHealth = !isUpgrade && (path == "/api/health" || path == "/health" || path == "/ping")
            if (!isHealth && !headers.containsKey(expectedFramed)) {
                writeSimpleJson(out, 401, """{"error":"Unauthorized"}""")
                return
            }
            if (headers.containsKey(expectedFramed)) qrAuthorizedIps[ip] = System.currentTimeMillis()

            val rebuilt = StringBuilder().append(lines[0]).append("\r\n")
            for (i in 1 until lines.size) {
                val line = lines[i]
                if (line.isEmpty()) break
                if (line.lowercase().startsWith("host:")) {
                    rebuilt.append("Host: 127.0.0.1:").append(localBridgePort).append("\r\n")
                } else {
                    rebuilt.append(line).append("\r\n")
                }
            }
            rebuilt.append("\r\n")

            src.soTimeout = 0
            Socket("127.0.0.1", localBridgePort).use { dst ->
                val dstOut = dst.getOutputStream()
                dstOut.write(rebuilt.toString().toByteArray(Charsets.ISO_8859_1))
                dstOut.flush()
                val t = qrPool.submit { runCatching { copyStream(inp, dstOut) } }
                runCatching { copyStream(dst.getInputStream(), out) }
                t.cancel(true)
            }
        }
    }

    private fun readHttpHeader(inp: InputStream): ByteArray? {
        val buf = ByteArrayOutputStream()
        var matched = 0
        while (buf.size() < 64 * 1024) {
            val b = inp.read()
            if (b == -1) return null
            buf.write(b)
            matched = when {
                (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                (matched == 1 || matched == 3) && b == '\n'.code -> matched + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) return buf.toByteArray()
        }
        return null
    }

    private fun writeSimpleJson(out: OutputStream, status: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = if (status == 200) "OK" else "Unauthorized"
        out.write("HTTP/1.1 $status $reason\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
        out.write(bytes)
        out.flush()
    }

    private fun copyStream(inp: InputStream, out: OutputStream) {
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = inp.read(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
            out.flush()
        }
    }

    fun regenerateToken(): LocalLinkConfig {
        val cur = loadConfig()
        val next = cur.copy(token = generateToken())
        saveConfig(next)
        _status.value = _status.value.copy(token = next.token, connectedPhone = null)
        if (process?.isAlive == true) {
            startQrRelay(next.bridgePort, next.hubPort, next.token, next.username)
        }
        return next
    }

    private fun pickFreePort(preferred: Int, avoid: Int = -1): Int {
        if (preferred != avoid && isPortFree(preferred)) return preferred
        return ServerSocket(0).use { it.localPort }.takeIf { it != avoid } ?: pickFreePort(preferred + 2, avoid)
    }

    private fun isPortFree(port: Int): Boolean = runCatching {
        ServerSocket(port).use { true }
    }.getOrDefault(false)

    private fun extractBridgeBinary(): File? {
        val stream = WindowsLocalBridge::class.java.getResourceAsStream("/bridge/agy_ide_bridge.exe") ?: return null
        val binDir = appDataDir().resolve("bin").also { Files.createDirectories(it) }
        val target = binDir.resolve("agy_ide_bridge.exe")
        val tmp = binDir.resolve("agy_ide_bridge.exe.tmp")
        stream.use { Files.copy(it, tmp, StandardCopyOption.REPLACE_EXISTING) }
        val needCopy = !Files.exists(target) || Files.size(target) != Files.size(tmp)
        if (needCopy) {
            runCatching { Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING) }
                .onFailure { if (!Files.exists(target)) throw it }
        } else {
            runCatching { Files.deleteIfExists(tmp) }
        }
        return target.toFile()
    }

    private fun appendLog(line: String) {
        synchronized(logRing) {
            logRing.addLast(line.take(300))
            while (logRing.size > 60) logRing.removeFirst()
            _status.value = _status.value.copy(logs = logRing.toList())
        }
    }

    suspend fun startLocal(): LocalBridgeStatus = withContext(Dispatchers.IO) {
        val cfg = loadConfig()
        val existing = process
        if (existing != null && existing.isAlive && isHealthy(cfg.bridgePort)) {
            val ready = _status.value.copy(running = true, starting = false, error = null)
            _status.value = ready
            return@withContext ready
        }
        stop()

        _status.value = _status.value.copy(starting = true, error = null, shellName = detectShell().first)
        val exe = try {
            extractBridgeBinary()
        } catch (e: Exception) {
            val fail = _status.value.copy(starting = false, running = false, error = "Could not extract bridge: ${e.message}")
            _status.value = fail
            return@withContext fail
        }
        if (exe == null) {
            val fail = _status.value.copy(
                starting = false,
                running = false,
                bundledAvailable = false,
                error = "Bundled agy_ide_bridge.exe is not present in this build. Use Android Phone sync or Advanced attach.",
            )
            _status.value = fail
            return@withContext fail
        }

        val bPort = pickFreePort(cfg.bridgePort)
        val hPort = pickFreePort(cfg.hubPort, avoid = bPort)
        val updated = cfg.copy(bridgePort = bPort, hubPort = hPort)
        saveConfig(updated)

        try {
            val pb = ProcessBuilder(
                exe.absolutePath,
                "--port", bPort.toString(),
                "--hub-port", hPort.toString(),
                "--bind", "127.0.0.1",
                "--token", updated.token,
                "--no-agy-patch",
                "--show-token",
            )
                .directory(File(System.getProperty("user.home")))
                .redirectErrorStream(true)
            pb.environment()["PORT"] = bPort.toString()
            val proc = pb.start()
            process = proc

            Thread({
                runCatching {
                    proc.inputStream.bufferedReader().forEachLine { appendLog(it) }
                }
            }, "nothing-bridge-log").apply { isDaemon = true; start() }

            repeat(40) {
                if (!proc.isAlive) {
                    val fail = _status.value.copy(
                        starting = false,
                        running = false,
                        error = "Local bridge exited early (code ${proc.exitValue()}).",
                    )
                    _status.value = fail
                    return@withContext fail
                }
                if (isHealthy(bPort)) {
                    startQrRelay(bPort, hPort, updated.token, updated.username)
                    val ok = _status.value.copy(
                        running = true,
                        starting = false,
                        bridgePort = bPort,
                        hubPort = hPort,
                        username = updated.username,
                        token = updated.token,
                        localIp = localLanIp(),
                        error = null,
                    )
                    _status.value = ok
                    return@withContext ok
                }
                delay(250)
            }
            val timeout = _status.value.copy(
                starting = false,
                running = proc.isAlive,
                bridgePort = bPort,
                hubPort = hPort,
                error = "Bridge started but /api/health did not respond yet. Check logs below.",
            )
            _status.value = timeout
            timeout
        } catch (e: Exception) {
            val fail = _status.value.copy(starting = false, running = false, error = e.message ?: "Failed to launch bridge")
            _status.value = fail
            fail
        }
    }

    fun stop() {
        stopQrRelay()
        val p = process
        process = null
        if (p != null && p.isAlive) {
            runCatching { p.destroy() }
            runCatching { if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroyForcibly() }
        }
        _status.value = _status.value.copy(running = false, starting = false)
    }

    private fun isHealthy(port: Int): Boolean = runCatching {
        val req = Request.Builder().url("http://127.0.0.1:$port/api/health").get().build()
        http.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    suspend fun verifyAndroidPhone(host: String, bridgePort: Int, username: String, token: String): PhoneVerifyResult =
        withContext(Dispatchers.IO) {
            val cleanHost = host.trim().removePrefix("http://").removePrefix("https://").substringBefore('/').substringBefore(':')
            if (cleanHost.isBlank() || bridgePort !in 1..65535) {
                return@withContext PhoneVerifyResult(false, error = "Enter a valid Phone IP and Port.")
            }
            if (username.isBlank() || token.length != TOKEN_LEN) {
                return@withContext PhoneVerifyResult(false, error = "Enter your Username and exact 12-character Token.")
            }
            try {
                val req = Request.Builder()
                    .url("http://$cleanHost:$bridgePort/api/nothing-link/info")
                    .header("X-Nothing-User", username.trim())
                    .header("X-Nothing-Token", token)
                    .get()
                    .build()
                http.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (resp.code == 401) {
                        return@withContext PhoneVerifyResult(false, error = "Invalid Username or 12-character Token.")
                    }
                    if (!resp.isSuccessful) {
                        return@withContext PhoneVerifyResult(false, error = "Phone returned HTTP ${resp.code}.")
                    }
                    val obj = json.parseToJsonElement(body).jsonObject
                    PhoneVerifyResult(
                        ok = obj["ok"]?.jsonPrimitive?.content == "true",
                        hubPort = obj["hub_port"]?.jsonPrimitive?.content?.toIntOrNull() ?: (bridgePort + 1),
                        device = obj["device"]?.jsonPrimitive?.content.orEmpty(),
                    )
                }
            } catch (e: Exception) {
                PhoneVerifyResult(false, error = "Could not reach phone at $cleanHost:$bridgePort. Check same Wi-Fi & Windows Link toggle.")
            }
        }

    fun localLanIp(): String = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }
            .firstOrNull { it.startsWith("192.168.") || it.startsWith("10.") || it.startsWith("172.") }
            ?: "127.0.0.1"
    }.getOrDefault("127.0.0.1")
}
