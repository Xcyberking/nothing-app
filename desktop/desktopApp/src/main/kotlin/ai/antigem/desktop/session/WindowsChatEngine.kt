package ai.antigem.desktop.session

import ai.antigem.desktop.auth.ProviderStatus
import ai.antigem.desktop.auth.WindowsProviderAuth
import ai.antigem.desktop.host.WindowsHostManager
import ai.antigem.desktop.setup.WindowsSetupManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

@Serializable
data class LocalChatMsg(
    val id: String = UUID.randomUUID().toString(),
    val role: String, // "user" | "assistant" | "system"
    val text: String,
    val timeMs: Long = System.currentTimeMillis(),
)

@Serializable
data class LocalChatThread(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "New Chat",
    val agentId: String = "agy", // agy | claude | opencode | codex | dsh
    val projectDir: String = "",
    val updatedAtMs: Long = System.currentTimeMillis(),
    val messages: List<LocalChatMsg> = emptyList(),
)

data class WindowsChatState(
    val threads: List<LocalChatThread> = emptyList(),
    val activeThreadId: String? = null,
    val selectedAgentId: String = "agy",
    val selectedProjectDir: String = "",
    val streaming: Boolean = false,
) {
    val activeThread: LocalChatThread?
        get() = threads.firstOrNull { it.id == activeThreadId }
}

/**
 * Local standalone Windows chat engine & persistent history store (Today / Yesterday / Previous 7 days).
 * Runs real local CLIs (agy, claude, opencode, codex, dsh), `/host` (via WindowsHostManager), and
 * `/shell <cmd>` right inside PowerShell / CMD without requiring any phone connection.
 */
object WindowsChatEngine {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    @Volatile private var activeProc: Process? = null

    private fun storeFile(): File {
        val local = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
            ?: File(System.getProperty("user.home"), "AppData/Local").absolutePath
        return Path.of(local, "Nothing").also { Files.createDirectories(it) }.resolve("chats.json").toFile()
    }

    private fun loadThreads(): List<LocalChatThread> = runCatching {
        val f = storeFile()
        if (f.isFile) json.decodeFromString<List<LocalChatThread>>(f.readText()) else emptyList()
    }.getOrDefault(emptyList())

    private fun saveThreads(list: List<LocalChatThread>) {
        runCatching {
            storeFile().writeText(json.encodeToString(kotlinx.serialization.builtins.ListSerializer(LocalChatThread.serializer()), list))
        }
    }

    private val _state = MutableStateFlow(
        WindowsChatState(
            threads = loadThreads(),
            selectedProjectDir = WindowsSetupManager.defaultProjectsDir().absolutePath,
        )
    )
    val state: StateFlow<WindowsChatState> = _state.asStateFlow()

    private fun isWindows(): Boolean =
        System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    fun newChat(agentId: String? = null) {
        val cur = _state.value
        _state.value = cur.copy(
            activeThreadId = null,
            selectedAgentId = agentId ?: cur.selectedAgentId,
        )
    }

    fun selectAgent(agentId: String) {
        _state.value = _state.value.copy(selectedAgentId = agentId)
    }

    fun selectProject(dir: String) {
        _state.value = _state.value.copy(selectedProjectDir = dir)
    }

    fun openThread(id: String) {
        val t = _state.value.threads.firstOrNull { it.id == id } ?: return
        _state.value = _state.value.copy(
            activeThreadId = t.id,
            selectedAgentId = t.agentId,
            selectedProjectDir = t.projectDir.ifBlank { WindowsSetupManager.defaultProjectsDir().absolutePath },
        )
    }

    fun deleteThread(id: String) {
        val next = _state.value.threads.filterNot { it.id == id }
        saveThreads(next)
        _state.value = _state.value.copy(
            threads = next,
            activeThreadId = if (_state.value.activeThreadId == id) null else _state.value.activeThreadId,
        )
    }

    fun stop() {
        val p = activeProc
        activeProc = null
        if (p != null && p.isAlive) {
            runCatching { p.destroy() }
            runCatching { if (isWindows()) ProcessBuilder("taskkill", "/F", "/T", "/PID", "${p.pid()}").start() }
        }
        _state.value = _state.value.copy(streaming = false)
    }

    private fun ensureThread(firstText: String): LocalChatThread {
        val cur = _state.value
        val existing = cur.activeThread
        if (existing != null) return existing
        val created = LocalChatThread(
            title = firstText.trim().lineSequence().firstOrNull()?.take(42)?.ifBlank { "New Chat" } ?: "New Chat",
            agentId = cur.selectedAgentId,
            projectDir = cur.selectedProjectDir,
            messages = emptyList(),
        )
        val next = listOf(created) + cur.threads
        saveThreads(next)
        _state.value = cur.copy(threads = next, activeThreadId = created.id)
        return created
    }

    private fun appendMessage(threadId: String, msg: LocalChatMsg) {
        val next = _state.value.threads.map { t ->
            if (t.id == threadId) t.copy(messages = t.messages + msg, updatedAtMs = System.currentTimeMillis()) else t
        }.sortedByDescending { it.updatedAtMs }
        saveThreads(next)
        _state.value = _state.value.copy(threads = next)
    }

    private fun updateLastAssistant(threadId: String, text: String) {
        val next = _state.value.threads.map { t ->
            if (t.id != threadId) t
            else {
                val msgs = t.messages.toMutableList()
                val idx = msgs.indexOfLast { it.role == "assistant" }
                if (idx >= 0) msgs[idx] = msgs[idx].copy(text = text)
                else msgs.add(LocalChatMsg(role = "assistant", text = text))
                t.copy(messages = msgs, updatedAtMs = System.currentTimeMillis())
            }
        }
        saveThreads(next)
        _state.value = _state.value.copy(threads = next)
    }

    suspend fun send(rawPrompt: String) = withContext(Dispatchers.IO) {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty() || _state.value.streaming) return@withContext
        val thread = ensureThread(prompt)
        appendMessage(thread.id, LocalChatMsg(role = "user", text = prompt))
        val workDir = File(_state.value.selectedProjectDir.ifBlank { WindowsSetupManager.defaultProjectsDir().absolutePath })
        runCatching { workDir.mkdirs() }

        // Built-in /help
        if (prompt.equals("/help", ignoreCase = true)) {
            appendMessage(
                thread.id,
                LocalChatMsg(
                    role = "assistant",
                    text = "Built-in Windows Commands:\n" +
                        "• /host — auto-detect & host the active project (HTML, Node/Vite, Python Flask/FastAPI, bots)\n" +
                        "• /host <folder path> — host a specific folder\n" +
                        "• /shell <command> — run any PowerShell / CMD command right here\n" +
                        "• /help — show this help\n\n" +
                        "Or just type normally to chat with the selected AI provider CLI.",
                ),
            )
            return@withContext
        }

        // Built-in /host (Windows equivalent of Android Termux /host!)
        if (prompt.equals("/host", ignoreCase = true) || prompt.startsWith("/host ", ignoreCase = true)) {
            val arg = prompt.removePrefix("/host").trim()
            val target = if (arg.isNotBlank()) File(arg) else workDir
            _state.value = _state.value.copy(streaming = true)
            val res = WindowsHostManager.hostDirectory(target)
            _state.value = _state.value.copy(streaming = false)
            res.onSuccess { app ->
                appendMessage(
                    thread.id,
                    LocalChatMsg(
                        role = "assistant",
                        text = "Hosted ${app.name} (${app.kind}) ✓\n" +
                            "Command: ${app.command}\n" +
                            "PID: ${app.pid}\n" +
                            (app.localUrl?.let { "Local: $it\n" } ?: "") +
                            (app.lanUrl?.let { "LAN: $it\n" } ?: "") +
                            "Manage or stop it anytime from Sidebar → Hosted Apps.",
                    ),
                )
            }.onFailure { err ->
                appendMessage(thread.id, LocalChatMsg(role = "assistant", text = "Could not host project: ${err.message}"))
            }
            return@withContext
        }

        // Built-in /shell <command>
        if (prompt.startsWith("/shell ", ignoreCase = true)) {
            val cmdStr = prompt.substringAfter(' ').trim()
            runCommandStreaming(thread.id, workDir, if (isWindows()) listOf("cmd.exe", "/c", cmdStr) else listOf("sh", "-c", cmdStr))
            return@withContext
        }

        // Kilo Free AI (real SSE streaming via https://api.kilo.ai/api/gateway/chat/completions)
        if (thread.agentId == "kilo") {
            streamKiloFree(thread.id)
            return@withContext
        }

        // Route to selected AI provider CLI — require REAL install & auth (no fake local fallback!)
        val agent = thread.agentId
        val st = WindowsProviderAuth.statusOf(agent)
        if (st == ProviderStatus.NOT_INSTALLED) {
            appendMessage(
                thread.id,
                LocalChatMsg(
                    role = "assistant",
                    text = "${agentName(agent)} is not installed yet. Click Install on the screen (or Settings → Agents) first.",
                ),
            )
            return@withContext
        }
        if (st == ProviderStatus.SIGN_IN_REQUIRED) {
            appendMessage(
                thread.id,
                LocalChatMsg(
                    role = "assistant",
                    text = "${agentName(agent)} requires sign-in before chatting. Click Sign in or add your API key first.",
                ),
            )
            return@withContext
        }

        val cliCmd: List<String> = when (agent) {
            "claude" -> listOf("claude", "-p", prompt)
            "codex" -> listOf("codex", "exec", prompt)
            "opencode" -> listOf("opencode", "run", prompt)
            "agy" -> listOf("agy", "-p", prompt)
            "dsh" -> listOf("dsh", "-p", prompt)
            else -> listOf(agent, prompt)
        }
        val wrapped = if (isWindows()) listOf("cmd.exe", "/c") + cliCmd else cliCmd
        runCommandStreaming(thread.id, workDir, wrapped, WindowsProviderAuth.envFor(agent))
    }

    private fun runCommandStreaming(
        threadId: String,
        workDir: File,
        cmd: List<String>,
        extraEnv: Map<String, String> = emptyMap(),
    ) {
        _state.value = _state.value.copy(streaming = true)
        appendMessage(threadId, LocalChatMsg(role = "assistant", text = "Thinking…"))
        val acc = StringBuilder()
        try {
            val pb = ProcessBuilder(cmd)
                .directory(workDir)
                .redirectErrorStream(true)
            extraEnv.forEach { (k, v) -> pb.environment()[k] = v }
            val proc = pb.start()
            activeProc = proc
            proc.inputStream.bufferedReader().forEachLine { line ->
                if (acc.isNotEmpty()) acc.append('\n')
                acc.append(line)
                updateLastAssistant(threadId, acc.toString().takeLast(24_000))
            }
            val code = proc.waitFor()
            if (acc.isBlank()) {
                updateLastAssistant(
                    threadId,
                    if (code == 0) "Done ✓" else "Exited with code $code (sign in first using Settings → Agents / Antigravity).",
                )
            }
        } catch (e: Exception) {
            updateLastAssistant(threadId, "Error: ${e.message}")
        } finally {
            activeProc = null
            _state.value = _state.value.copy(streaming = false)
        }
    }

    private fun streamKiloFree(threadId: String) {
        _state.value = _state.value.copy(streaming = true)
        appendMessage(threadId, LocalChatMsg(role = "assistant", text = "Thinking…"))
        val acc = StringBuilder()
        var conn: java.net.HttpURLConnection? = null
        try {
            val msgs = _state.value.threads.firstOrNull { it.id == threadId }?.messages.orEmpty()
                .filter { it.role == "user" || (it.role == "assistant" && it.text != "Thinking…") }
                .takeLast(30)
            val jsonMsgs = kotlinx.serialization.json.buildJsonArray {
                msgs.forEach { m ->
                    add(kotlinx.serialization.json.buildJsonObject {
                        put("role", kotlinx.serialization.json.JsonPrimitive(m.role))
                        put("content", kotlinx.serialization.json.JsonPrimitive(m.text))
                    })
                }
            }
            val payload = kotlinx.serialization.json.buildJsonObject {
                put("model", kotlinx.serialization.json.JsonPrimitive("upstage/solar-mini-4-5-free"))
                put("messages", jsonMsgs)
                put("stream", kotlinx.serialization.json.JsonPrimitive(true))
            }.toString()
            conn = (java.net.URL("https://api.kilo.ai/api/gateway/chat/completions").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 90_000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "text/event-stream")
                setRequestProperty("User-Agent", "Nothing-Desktop/1.0")
            }
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty().take(240)
                updateLastAssistant(threadId, "HTTP $code: $errBody")
                return
            }
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val parser = Json { ignoreUnknownKeys = true }
                while (_state.value.streaming) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    if (data.isEmpty()) continue
                    val obj = runCatching { parser.parseToJsonElement(data) as? kotlinx.serialization.json.JsonObject }.getOrNull() ?: continue
                    val choices = obj["choices"] as? kotlinx.serialization.json.JsonArray ?: continue
                    val first = choices.firstOrNull() as? kotlinx.serialization.json.JsonObject ?: continue
                    val delta = first["delta"] as? kotlinx.serialization.json.JsonObject ?: continue
                    val piece = (delta["content"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
                    if (piece.isNotEmpty()) {
                        acc.append(piece)
                        updateLastAssistant(threadId, acc.toString())
                    }
                }
            }
        } catch (e: Exception) {
            updateLastAssistant(threadId, "Kilo Free error: ${e.message}")
        } finally {
            runCatching { conn?.disconnect() }
            _state.value = _state.value.copy(streaming = false)
        }
    }

    fun agentName(id: String): String = when (id) {
        "agy" -> "Antigravity"
        "claude" -> "Claude Code"
        "opencode" -> "OpenCode"
        "codex" -> "Codex"
        "dsh" -> "DeepSeek Harness"
        "kilo" -> "Kilo Free"
        else -> id
    }
}
