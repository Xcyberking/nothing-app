package ai.antigem.data.pc

import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.data.remote.core.BridgeProtocol
import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class WindowsLinkState(
    val enabled: Boolean = false,
    val running: Boolean = false,
    val username: String = "NothingUser",
    val token: String = "",
    val lanIp: String = "",
    val bridgePort: Int = WindowsLinkServer.DEFAULT_RELAY_PORT,
    val hubPort: Int = WindowsLinkServer.DEFAULT_RELAY_PORT + 1,
    val connectedClients: Int = 0,
    val lastClient: String? = null,
    val error: String? = null,
)

/**
 * Lets Nothing for Windows pair directly with this Android phone using a Username + 12-character
 * token on the same Wi-Fi/hotspot LAN. Rewrites the authenticated header to the phone's internal
 * bridge header in memory so the phone's internal token never leaves the device.
 */
object WindowsLinkServer {
    private const val TAG = "WindowsLinkServer"
    private const val PREFS = "windows_link_prefs"
    private const val K_ENABLED = "enabled"
    private const val K_USERNAME = "username"
    private const val K_TOKEN = "token"
    private const val K_PORT = "port"
    const val DEFAULT_RELAY_PORT = 1240
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
    private const val AUTH_TTL_MS = 60L * 60L * 1000L

    private val random = SecureRandom()
    private val running = AtomicBoolean(false)
    private val authorizedIps = ConcurrentHashMap<String, Long>()
    private val executor = Executors.newCachedThreadPool()
    @Volatile private var bridgeServer: ServerSocket? = null
    @Volatile private var hubServer: ServerSocket? = null

    private val _state = MutableStateFlow(WindowsLinkState())
    val state: StateFlow<WindowsLinkState> = _state.asStateFlow()

    fun generateToken(): String = buildString(BridgeProtocol.TOKEN_LENGTH) {
        repeat(BridgeProtocol.TOKEN_LENGTH) {
            append(ALPHABET[random.nextInt(ALPHABET.length)])
        }
    }

    private fun defaultUsername(): String {
        val raw = (Build.MODEL ?: "Nothing").replace(Regex("[^A-Za-z0-9_-]"), "")
        return raw.ifBlank { "NothingUser" }.take(24)
    }

    fun load(context: Context): WindowsLinkState {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var token = prefs.getString(K_TOKEN, null).orEmpty()
        if (token.length != BridgeProtocol.TOKEN_LENGTH) {
            token = generateToken()
            prefs.edit().putString(K_TOKEN, token).apply()
        }
        val username = prefs.getString(K_USERNAME, null)?.takeIf { it.isNotBlank() } ?: defaultUsername().also {
            prefs.edit().putString(K_USERNAME, it).apply()
        }
        val enabled = prefs.getBoolean(K_ENABLED, false)
        val port = prefs.getInt(K_PORT, DEFAULT_RELAY_PORT).takeIf { it in 1024..65530 } ?: DEFAULT_RELAY_PORT
        val snap = WindowsLinkState(
            enabled = enabled,
            running = running.get(),
            username = username,
            token = token,
            lanIp = getLocalWifiIp(),
            bridgePort = port,
            hubPort = port + 1,
            connectedClients = authorizedIps.size,
            lastClient = _state.value.lastClient,
            error = _state.value.error,
        )
        _state.value = snap
        return snap
    }

    fun setUsername(context: Context, raw: String) {
        val clean = raw.trim().replace(Regex("\\s+"), "_").take(32).ifBlank { defaultUsername() }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(K_USERNAME, clean).apply()
        authorizedIps.clear()
        _state.value = _state.value.copy(username = clean, connectedClients = 0, lanIp = getLocalWifiIp())
    }

    fun regenerateToken(context: Context): String {
        val next = generateToken()
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(K_TOKEN, next).apply()
        authorizedIps.clear()
        _state.value = _state.value.copy(token = next, connectedClients = 0, lanIp = getLocalWifiIp())
        return next
    }

    fun setEnabled(context: Context, enable: Boolean) {
        val app = context.applicationContext
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(K_ENABLED, enable).apply()
        if (enable) start(app) else stop(app)
    }

    fun refreshIp() {
        _state.value = _state.value.copy(lanIp = getLocalWifiIp())
    }

    @Synchronized
    fun start(context: Context) {
        val cfg = load(context)
        if (running.get()) {
            _state.value = _state.value.copy(enabled = true, running = true, lanIp = getLocalWifiIp(), error = null)
            return
        }
        try {
            val bs = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("0.0.0.0", cfg.bridgePort))
            }
            val hs = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("0.0.0.0", cfg.hubPort))
            }
            bridgeServer = bs
            hubServer = hs
            running.set(true)
            _state.value = cfg.copy(enabled = true, running = true, lanIp = getLocalWifiIp(), error = null)

            executor.execute { acceptLoop(bs, isHub = false) }
            executor.execute { acceptLoop(hs, isHub = true) }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start Windows Link relay: ${e.message}", e)
            stop(context)
            _state.value = _state.value.copy(error = e.message ?: "Could not bind LAN port ${cfg.bridgePort}")
        }
    }

    @Synchronized
    fun stop(context: Context? = null) {
        running.set(false)
        authorizedIps.clear()
        runCatching { bridgeServer?.close() }
        runCatching { hubServer?.close() }
        bridgeServer = null
        hubServer = null
        _state.value = _state.value.copy(
            enabled = context?.applicationContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                ?.getBoolean(K_ENABLED, false) ?: false,
            running = false,
            connectedClients = 0,
        )
    }

    private fun acceptLoop(server: ServerSocket, isHub: Boolean) {
        while (running.get() && !server.isClosed) {
            val client = try {
                server.accept()
            } catch (_: Exception) {
                break
            }
            executor.execute {
                if (isHub) handleHubClient(client) else handleBridgeClient(client)
            }
        }
    }

    private fun localPortOf(url: String, fallback: Int): Int =
        runCatching { URI(url).port.takeIf { it in 1..65535 } }.getOrNull() ?: fallback

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    private fun authorizeIp(ip: String) {
        val now = System.currentTimeMillis()
        authorizedIps.entries.removeIf { now - it.value > AUTH_TTL_MS }
        authorizedIps[ip] = now
        _state.value = _state.value.copy(connectedClients = authorizedIps.size, lastClient = ip)
    }

    private fun isIpAuthorized(ip: String): Boolean {
        val ts = authorizedIps[ip] ?: return false
        if (System.currentTimeMillis() - ts > AUTH_TTL_MS) {
            authorizedIps.remove(ip)
            _state.value = _state.value.copy(connectedClients = authorizedIps.size)
            return false
        }
        return true
    }

    private fun handleHubClient(client: Socket) {
        val ip = client.inetAddress?.hostAddress.orEmpty()
        client.use { src ->
            if (!isIpAuthorized(ip)) return
            val hubPort = localPortOf(AuthPreferences.currentHubUrl, 1235)
            Socket("127.0.0.1", hubPort).use { dst ->
                relayBidirectional(src, dst)
            }
        }
    }

    private fun handleBridgeClient(client: Socket) {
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
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                }
            }

            val cur = _state.value
            val expectedFramed = BridgeProtocol.framedHeader(cur.token).lowercase()

            // Pairing/handshake endpoint requiring Username + 12-char Token
            if (path == "/api/nothing-link/info") {
                val u = headers["x-nothing-user"].orEmpty()
                val t = headers["x-nothing-token"].orEmpty()
                if (!constantTimeEquals(u, cur.username) || !constantTimeEquals(t, cur.token)) {
                    writeJson(out, 401, JSONObject().put("ok", false).put("error", "Invalid username or token"))
                    return
                }
                authorizeIp(ip)
                val body = JSONObject()
                    .put("ok", true)
                    .put("username", cur.username)
                    .put("device", Build.MODEL ?: "Android")
                    .put("bridge_port", cur.bridgePort)
                    .put("hub_port", cur.hubPort)
                writeJson(out, 200, body)
                return
            }

            // Allow plain health probes without token; require exact framed token for everything else.
            val isUpgrade = headers["upgrade"]?.equals("websocket", ignoreCase = true) == true
            val isHealth = !isUpgrade && (path == "/api/health" || path == "/health" || path == "/ping")
            val hasValidFramed = headers.containsKey(expectedFramed)
            if (!isHealth && !hasValidFramed) {
                writeJson(out, 401, JSONObject().put("error", "Unauthorized"))
                return
            }
            if (hasValidFramed) authorizeIp(ip)

            // Rewrite Windows token header -> phone internal bridge framed header in memory
            val internalHeader = AuthPreferences.currentFramedHeader
            val rebuilt = StringBuilder()
            rebuilt.append(lines[0]).append("\r\n")
            var injectedInternal = false
            val targetPort = localPortOf(AuthPreferences.currentBridgeHttpUrl, 1234)
            for (i in 1 until lines.size) {
                val line = lines[i]
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon <= 0) continue
                val key = line.substring(0, colon).trim()
                val lower = key.lowercase()
                when {
                    lower == expectedFramed -> {
                        if (!injectedInternal && internalHeader.isNotBlank()) {
                            rebuilt.append(internalHeader).append(": true\r\n")
                            injectedInternal = true
                        }
                    }
                    lower == "host" -> rebuilt.append("Host: 127.0.0.1:").append(targetPort).append("\r\n")
                    else -> rebuilt.append(line).append("\r\n")
                }
            }
            if (!injectedInternal && hasValidFramed && internalHeader.isNotBlank()) {
                rebuilt.append(internalHeader).append(": true\r\n")
            }
            rebuilt.append("\r\n")

            src.soTimeout = 0
            Socket("127.0.0.1", targetPort).use { dst ->
                val dstOut = dst.getOutputStream()
                dstOut.write(rebuilt.toString().toByteArray(Charsets.ISO_8859_1))
                dstOut.flush()
                val t1 = executor.submit { runCatching { copyStream(inp, dstOut) } }
                runCatching { copyStream(dst.getInputStream(), out) }
                t1.cancel(true)
            }
        }
    }

    private fun readHttpHeader(inp: InputStream): ByteArray? {
        val buf = java.io.ByteArrayOutputStream()
        var matched = 0
        val max = 64 * 1024
        while (buf.size() < max) {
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

    private fun writeJson(out: OutputStream, status: Int, json: JSONObject) {
        val body = json.toString().toByteArray(Charsets.UTF_8)
        val reason = if (status == 200) "OK" else "Unauthorized"
        val head = "HTTP/1.1 $status $reason\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        out.write(body)
        out.flush()
    }

    private fun relayBidirectional(a: Socket, b: Socket) {
        val t1 = executor.submit { runCatching { copyStream(a.getInputStream(), b.getOutputStream()) } }
        runCatching { copyStream(b.getInputStream(), a.getOutputStream()) }
        t1.cancel(true)
    }

    private fun copyStream(inp: InputStream, out: OutputStream) {
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = inp.read(buffer)
            if (n <= 0) break
            out.write(buffer, 0, n)
            out.flush()
        }
    }

    fun getLocalWifiIp(): String = runCatching {
        val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        val candidates = mutableListOf<String>()
        for (ni in interfaces) {
            if (!ni.isUp || ni.isLoopback) continue
            for (addr in ni.inetAddresses) {
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val host = addr.hostAddress.orEmpty()
                    if (host.startsWith("192.168.") || host.startsWith("10.") || host.startsWith("172.")) {
                        if (ni.name.contains("wlan", true) || ni.name.contains("ap", true)) return@runCatching host
                        candidates.add(host)
                    }
                }
            }
        }
        candidates.firstOrNull().orEmpty()
    }.getOrDefault("")
}
