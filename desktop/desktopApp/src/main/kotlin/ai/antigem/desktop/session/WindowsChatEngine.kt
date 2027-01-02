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
        val cur = _state.value
        val active = cur.activeThread
        // Seamless provider switching: keep the active thread and history when switching to/from Kilo Free!
        if (active != null && agentId == "kilo" && active.agentId != "kilo") {
            val updated = cur.threads.map { t ->
                if (t.id == active.id) t.copy(agentId = agentId, updatedAtMs = System.currentTimeMillis()) else t
            }
            saveThreads(updated)
            _state.value = cur.copy(selectedAgentId = agentId, threads = updated)
        } else {
            _state.value = cur.copy(selectedAgentId = agentId)
        }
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

    private fun fetchRailwayStatusDesktop(): String = runCatching {
        val home = System.getProperty("user.home").orEmpty()
        val cfgFile = File(home, ".railway/config.json")
        if (!cfgFile.isFile) return@runCatching "Railway is not connected on this PC (~/.railway/config.json not found)."
        val parser = Json { ignoreUnknownKeys = true }
        val cfg = parser.parseToJsonElement(cfgFile.readText()) as? kotlinx.serialization.json.JsonObject
            ?: return@runCatching ""
        val user = cfg["user"] as? kotlinx.serialization.json.JsonObject
        val tok = (user?.get("accessToken") as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
            ?: (user?.get("token") as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
            ?: return@runCatching "Railway config found, but not signed in."
        fun gql(query: String): kotlinx.serialization.json.JsonObject {
            val c = (java.net.URL("https://backboard.railway.com/graphql/v2").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 8_000
                readTimeout = 12_000
                setRequestProperty("Authorization", "Bearer $tok")
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", "Nothing-Desktop/5.4")
            }
            val payload = kotlinx.serialization.json.buildJsonObject { put("query", kotlinx.serialization.json.JsonPrimitive(query)) }.toString()
            c.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val txt = c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            c.disconnect()
            return parser.parseToJsonElement(txt) as kotlinx.serialization.json.JsonObject
        }
        val meResp = gql("{ me { email workspaces { id name } } }")
        val me = (meResp["data"] as? kotlinx.serialization.json.JsonObject)?.get("me") as? kotlinx.serialization.json.JsonObject
            ?: return@runCatching "Railway API returned empty response."
        val email = (me["email"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
        val wsArr = me["workspaces"] as? kotlinx.serialization.json.JsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
        buildString {
            append("Connected Railway account: ").append(email).append('\n')
            var total = 0
            wsArr.forEach { el ->
                val w = el as? kotlinx.serialization.json.JsonObject ?: return@forEach
                val wid = (w["id"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
                val wname = (w["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
                val pResp = runCatching {
                    gql("""{ projects(workspaceId: "$wid") { edges { node { name services { edges { node { name serviceInstances { edges { node { latestDeployment { status createdAt } } } } } } } } } } }""")
                }.getOrNull() ?: return@forEach
                val edges = ((pResp["data"] as? kotlinx.serialization.json.JsonObject)?.get("projects") as? kotlinx.serialization.json.JsonObject)
                    ?.get("edges") as? kotlinx.serialization.json.JsonArray ?: return@forEach
                append("Workspace '").append(wname).append("': ").append(edges.size).append(" project(s)\n")
                edges.forEach { pe ->
                    val node = (pe as? kotlinx.serialization.json.JsonObject)?.get("node") as? kotlinx.serialization.json.JsonObject ?: return@forEach
                    total++
                    append("  ").append(total).append(". ").append((node["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()).append('\n')
                    val sEdges = (node["services"] as? kotlinx.serialization.json.JsonObject)?.get("edges") as? kotlinx.serialization.json.JsonArray
                    sEdges?.forEach { se ->
                        val snode = (se as? kotlinx.serialization.json.JsonObject)?.get("node") as? kotlinx.serialization.json.JsonObject ?: return@forEach
                        val sname = (snode["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
                        val inst = ((snode["serviceInstances"] as? kotlinx.serialization.json.JsonObject)?.get("edges") as? kotlinx.serialization.json.JsonArray)
                            ?.firstOrNull() as? kotlinx.serialization.json.JsonObject
                        val dep = (inst?.get("node") as? kotlinx.serialization.json.JsonObject)?.get("latestDeployment") as? kotlinx.serialization.json.JsonObject
                        val status = (dep?.get("status") as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
                        append("     - Service: ").append(sname).append(" | Status: ").append(status.ifBlank { "NONE" }).append('\n')
                    }
                }
            }
            append("Total Railway projects: ").append(total)
        }.trim()
    }.getOrDefault("")

    private fun loadSharedMemoryContext(workDir: File): String = buildString {
        val home = System.getProperty("user.home").orEmpty()
        val localAppData = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
            ?: File(home, "AppData/Local").absolutePath
        // 1. Read ALL shared AntiGem/Nothing memory markdown files (global + project folders)
        val memRoot = File(home, ".antigem/memory")
        if (memRoot.isDirectory) {
            memRoot.walkTopDown()
                .filter { it.isFile && it.name.endsWith(".md") && it.name != "INDEX.md" }
                .sortedByDescending { it.lastModified() }
                .take(20)
                .forEach { f ->
                    val content = runCatching { f.readText().trim().take(1200) }.getOrDefault("")
                    if (content.isNotBlank()) {
                        append("### Memory: ").append(f.relativeTo(memRoot).path).append('\n').append(content).append("\n\n")
                    }
                }
        }
        // 2. Include summary of ALL recent chat threads so Kilo Free knows past work on this PC
        val recent = _state.value.threads.sortedByDescending { it.updatedAtMs }.take(25)
        if (recent.isNotEmpty()) {
            append("### Recent Chats on This PC\n")
            recent.forEach { t ->
                val lastMsg = t.messages.lastOrNull()?.text?.replace('\n', ' ')?.take(90).orEmpty()
                append("- [").append(t.agentId).append("] \"").append(t.title).append("\"")
                if (lastMsg.isNotBlank()) append(" — ").append(lastMsg)
                append('\n')
            }
            append('\n')
        }
        // 3. Include live Railway status if ~/.railway/config.json is present
        val rw = fetchRailwayStatusDesktop()
        if (rw.isNotBlank()) {
            append("### Live Railway Status\n").append(rw).append("\n\n")
        }
        // 4. Read Nothing desktop memory.md if present
        val desktopMem = File(localAppData, "Nothing/memory.md")
        if (desktopMem.isFile) {
            val content = runCatching { desktopMem.readText().trim().take(2000) }.getOrDefault("")
            if (content.isNotBlank()) {
                append("### Desktop Memory\n").append(content).append("\n\n")
            }
        }
        // 5. Read workspace AGENTS.md / CLAUDE.md if present
        listOf("AGENTS.md", "CLAUDE.md").forEach { name ->
            val f = File(workDir, name)
            if (f.isFile) {
                val content = runCatching { f.readText().trim().take(1600) }.getOrDefault("")
                if (content.isNotBlank()) {
                    append("### Project ").append(name).append('\n').append(content).append("\n\n")
                }
            }
        }
    }.trim().take(8000)

    private fun saveMemoryBlocksFromReply(reply: String) {
        val regex = Regex("```antigem-memory\\s*\\n([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
        val home = System.getProperty("user.home").orEmpty()
        val globalDir = File(home, ".antigem/memory/global")
        regex.findAll(reply).forEach { m ->
            runCatching {
                val block = m.groupValues[1]
                val parts = block.split(Regex("\\n---\\s*\\n"), limit = 2)
                if (parts.size != 2) return@runCatching
                val header = parts[0]
                val body = parts[1].trim()
                val fileName = Regex("^file:\\s*(\\S+)", RegexOption.MULTILINE).find(header)?.groupValues?.get(1) ?: return@runCatching
                val clean = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                if (clean.isBlank()) return@runCatching
                globalDir.mkdirs()
                File(globalDir, if (clean.endsWith(".md")) clean else "$clean.md").writeText(header.trim() + "\n---\n" + body + "\n")
            }
        }
    }

    private fun streamKiloFree(threadId: String) {
        _state.value = _state.value.copy(streaming = true)
        appendMessage(threadId, LocalChatMsg(role = "assistant", text = "Thinking…"))
        val acc = StringBuilder()
        var conn: java.net.HttpURLConnection? = null
        try {
            val thread = _state.value.threads.firstOrNull { it.id == threadId }
            val workDir = File(thread?.projectDir?.ifBlank { _state.value.selectedProjectDir } ?: _state.value.selectedProjectDir)
            val memory = loadSharedMemoryContext(workDir)
            val systemPrompt = buildString {
                append("You are Kilo Free (model: upstage/solar-mini-4-5-free), a built-in AI assistant inside the Nothing desktop app.\n")
                append("You share the same conversation history and memory as all other agents on this PC.\n")
                append("Be concise, helpful, and reply in the user's language.\n")
                if (workDir.absolutePath.isNotBlank()) append("Active workspace: ").append(workDir.absolutePath).append('\n')
                if (memory.isNotBlank()) {
                    append("\n[Shared Agent Memory]\n").append(memory).append('\n')
                    append("\nWhen the user asks you to remember something permanently, output an ```antigem-memory block with `file: name.md`, `mode: passive`, `scope: global`, `description: ...`, `---`, and the fact.\n")
                }
            }
            val msgs = thread?.messages.orEmpty()
                .filter { it.role == "user" || (it.role == "assistant" && it.text != "Thinking…") }
                .takeLast(40)
            val jsonMsgs = kotlinx.serialization.json.buildJsonArray {
                add(kotlinx.serialization.json.buildJsonObject {
                    put("role", kotlinx.serialization.json.JsonPrimitive("system"))
                    put("content", kotlinx.serialization.json.JsonPrimitive(systemPrompt))
                })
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
            if (acc.isNotEmpty()) saveMemoryBlocksFromReply(acc.toString())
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
