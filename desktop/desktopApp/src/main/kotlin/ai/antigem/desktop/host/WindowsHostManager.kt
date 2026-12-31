package ai.antigem.desktop.host

import ai.antigem.desktop.transport.WindowsLocalBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File
import java.net.ServerSocket
import java.net.URI

data class HostedApp(
    val id: String,
    val name: String,
    val kind: String,
    val dir: String,
    val command: String,
    val port: Int?,
    val localUrl: String?,
    val lanUrl: String?,
    val pid: Long,
    val running: Boolean,
    val logs: List<String> = emptyList(),
)

/**
 * Windows equivalent of Nothing Android's `/host` Termux hosting command.
 * Auto-detects static HTML, Node/Vite/Next, Python Flask/FastAPI/bots and runs them natively
 * in the Windows shell with live logs, local/LAN URLs, browser open, and clean Stop.
 */
object WindowsHostManager {
    private val processes = LinkedHashMap<String, Process>()
    private val logBuffers = LinkedHashMap<String, ArrayDeque<String>>()
    private val _apps = MutableStateFlow<List<HostedApp>>(emptyList())
    val apps: StateFlow<List<HostedApp>> = _apps.asStateFlow()

    private fun isWindows(): Boolean =
        System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    private fun pickPort(preferred: Int): Int = runCatching {
        ServerSocket(preferred).use { preferred }
    }.getOrElse {
        runCatching { ServerSocket(0).use { it.localPort } }.getOrDefault(preferred)
    }

    private fun detectProject(dir: File): Triple<String, Int?, List<String>> {
        val pkg = File(dir, "package.json")
        if (pkg.isFile) {
            val txt = runCatching { pkg.readText() }.getOrDefault("")
            val port = pickPort(if (txt.contains("vite")) 5173 else 3000)
            return when {
                txt.contains("\"dev\"") -> Triple("Node / Dev Server", port, listOf("npm", "run", "dev", "--", "--host", "0.0.0.0", "--port", "$port"))
                txt.contains("\"start\"") -> Triple("Node App", port, listOf("npm", "start"))
                else -> Triple("Node Project", null, listOf("node", "index.js"))
            }
        }
        val appPy = File(dir, "app.py")
        val mainPy = File(dir, "main.py")
        val botPy = File(dir, "bot.py")
        val pyBin = if (isWindows()) "python" else "python3"
        if (appPy.isFile || mainPy.isFile) {
            val target = if (appPy.isFile) appPy else mainPy
            val txt = runCatching { target.readText() }.getOrDefault("").lowercase()
            val port = pickPort(8000)
            return when {
                txt.contains("fastapi") -> Triple("Python FastAPI", port, listOf(pyBin, "-m", "uvicorn", "${target.nameWithoutExtension}:app", "--host", "0.0.0.0", "--port", "$port"))
                txt.contains("flask") -> Triple("Python Flask", port, listOf(pyBin, target.name))
                txt.contains("telegram") || txt.contains("pyrogram") || txt.contains("telethon") || txt.contains("aiogram") ->
                    Triple("Python Bot", null, listOf(pyBin, target.name))
                else -> Triple("Python Server", port, listOf(pyBin, target.name))
            }
        }
        if (botPy.isFile) return Triple("Python Bot", null, listOf(pyBin, "bot.py"))
        if (File(dir, "index.html").isFile) {
            val port = pickPort(8080)
            return Triple("Static Website (HTML)", port, listOf(pyBin, "-m", "http.server", "$port", "--bind", "0.0.0.0"))
        }
        val port = pickPort(8080)
        return Triple("Static Folder Server", port, listOf(pyBin, "-m", "http.server", "$port", "--bind", "0.0.0.0"))
    }

    suspend fun hostDirectory(dir: File): Result<HostedApp> = withContext(Dispatchers.IO) {
        runCatching {
            require(dir.isDirectory) { "Project folder not found: ${dir.absolutePath}" }
            val (kind, port, cmd) = detectProject(dir)
            val id = "${dir.name}-${System.currentTimeMillis() % 100000}"
            val wrapped = if (isWindows()) listOf("cmd.exe", "/c") + cmd else cmd
            val pb = ProcessBuilder(wrapped).directory(dir).redirectErrorStream(true)
            port?.let { pb.environment()["PORT"] = "$it" }
            val proc = pb.start()
            val buf = ArrayDeque<String>()
            val lanIp = WindowsLocalBridge.localLanIp()
            val app = HostedApp(
                id = id,
                name = dir.name,
                kind = kind,
                dir = dir.absolutePath,
                command = cmd.joinToString(" "),
                port = port,
                localUrl = port?.let { "http://localhost:$it" },
                lanUrl = port?.let { "http://$lanIp:$it" },
                pid = runCatching { proc.pid() }.getOrDefault(0L),
                running = true,
            )
            synchronized(processes) {
                processes[id] = proc
                logBuffers[id] = buf
                _apps.value = listOf(app) + _apps.value
            }

            Thread({
                runCatching {
                    proc.inputStream.bufferedReader().forEachLine { line ->
                        synchronized(processes) {
                            buf.addLast(line.take(260))
                            while (buf.size > 80) buf.removeFirst()
                            updateApp(id) { it.copy(logs = buf.toList()) }
                        }
                    }
                }
                val alive = runCatching { proc.isAlive }.getOrDefault(false)
                updateApp(id) { it.copy(running = alive) }
            }, "nothing-host-$id").apply { isDaemon = true; start() }

            app
        }
    }

    private fun updateApp(id: String, transform: (HostedApp) -> HostedApp) {
        synchronized(processes) {
            _apps.value = _apps.value.map { if (it.id == id) transform(it) else it }
        }
    }

    fun stop(id: String) {
        val proc = synchronized(processes) { processes.remove(id) }
        if (proc != null && proc.isAlive) {
            runCatching { proc.destroy() }
            runCatching {
                if (isWindows()) ProcessBuilder("taskkill", "/F", "/T", "/PID", "${proc.pid()}").start()
            }
        }
        updateApp(id) { it.copy(running = false) }
    }

    fun stopAll() {
        val ids = synchronized(processes) { processes.keys.toList() }
        ids.forEach(::stop)
    }

    fun openUrl(url: String) {
        runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url))
            }
        }
    }
}
