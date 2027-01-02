package ai.antigem.data.agent.kilo

import ai.antigem.data.daemon.IdeApiClient
import ai.antigem.data.files.FileExplorerApi
import ai.antigem.data.memory.MemoryBridgeClient
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.Conversation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Gives Kilo Free real, live awareness of EVERYTHING inside Nothing:
 * - Full text of ALL saved Agent Memories (`MemoryBridgeClient.list()`)
 * - All past conversations across Antigravity, Claude Code, OpenCode, Codex, DSH, Kilo & Local
 * - Live Railway account / workspaces / projects / services / latest deployments (token NEVER leaves Kotlin)
 * - Connected MCP servers (`~/.gemini/antigravity/mcp_config.json`) + HTTP JSON-RPC tool calling
 * - Workspace project folders & safe file reading via bridge `/api/fs/browse` + `/api/file/read`
 * - Direct `save_memory` tool so Kilo Free saves facts straight to `~/.antigem/memory`
 */
class KiloToolEngine(
    private val conversationsProvider: () -> List<Conversation>,
    private val loadMessagesProvider: suspend (Conversation) -> List<ChatMessage>,
) {
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val externalHttp = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    private fun fmtTime(ms: Long): String = if (ms <= 0L) "unknown" else dateFmt.format(Date(ms))

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun isBlockedSecretPath(path: String): Boolean {
        val lower = path.lowercase(Locale.ROOT)
        val name = lower.substringAfterLast('/')
        return name == ".env" || name.startsWith(".env.") ||
            name.endsWith(".jks") || name.endsWith(".keystore") ||
            name.endsWith(".pem") || name.endsWith(".key") ||
            lower.contains("/.railway/config.json") ||
            lower.contains("mcp_config.json") ||
            lower.contains("/.ssh/") ||
            name.contains("credentials") ||
            name.contains("secret") ||
            name == "auth.json"
    }

    /** Reads raw text from bridge `/api/file/read` (works on phone & remote servers). */
    private suspend fun readBridgeRaw(path: String, maxBytes: Int = 65_536): String? = withContext(Dispatchers.IO) {
        val base = AuthPreferences.currentBridgeHttpUrl.trimEnd('/')
        if (base.isBlank()) return@withContext null
        runCatching {
            val req = Request.Builder()
                .url("$base/api/file/read?path=${enc(path)}&max=$maxBytes")
                .get()
                .build()
            IdeApiClient.okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body?.string()
            }
        }.getOrNull()
    }

    /** Resolves bridge home path via FileExplorerApi.roots(). */
    private suspend fun bridgeHome(): String = runCatching {
        FileExplorerApi.roots().first.ifBlank { FileExplorerApi.list("").getOrNull()?.home.orEmpty() }
    }.getOrDefault("")

    /**
     * Builds a rich, real snapshot injected into Kilo Free's system prompt on EVERY turn:
     * full saved memories + recent conversations across ALL agents + projects folder + connected MCP servers.
     */
    suspend fun buildLiveSnapshot(projectPath: String, userQuery: String): String = withContext(Dispatchers.IO) {
        val out = StringBuilder()

        // 1. ALL saved memories (full text, not just filenames!)
        val memories = MemoryBridgeClient.list().getOrNull()?.second.orEmpty()
            .sortedWith(compareByDescending<MemoryBridgeClient.Memory> { it.isAlways }.thenByDescending { it.updated })
        if (memories.isNotEmpty()) {
            out.append("### Saved Agent Memories (FULL CONTENT, shared by ALL agents)\n")
            var used = 0
            for (mem in memories) {
                val block = buildString {
                    append("- **").append(mem.id).append("** (").append(mem.scope).append(", ").append(mem.mode)
                    if (mem.description.isNotBlank()) append(" — ").append(mem.description)
                    append(")\n")
                    if (mem.text.isNotBlank()) {
                        append(mem.text.trim().take(1200)).append("\n")
                    }
                }
                if (used + block.length > 6500 && used > 0) {
                    out.append("… (+ more memories available via `search_memory_and_chats`)\n")
                    break
                }
                out.append(block).append('\n')
                used += block.length
            }
        } else {
            out.append("### Saved Agent Memories\nNo memory files saved yet (or bridge unreachable).\n\n")
        }

        // 2. Recent conversations across ALL agents (Antigravity, Claude, OpenCode, Codex, DSH, Kilo, Local)
        val allChats = runCatching { conversationsProvider() }.getOrDefault(emptyList())
            .sortedByDescending { it.updatedAt }
            .take(35)
        if (allChats.isNotEmpty()) {
            out.append("### Recent Chats Across ALL Agents (use `read_past_chat` or `search_memory_and_chats` for details)\n")
            for (c in allChats) {
                val proj = c.workspaceUri.trimEnd('/').substringAfterLast('/').ifBlank { "no-project" }
                out.append("- [").append(c.agent.name).append("] \"")
                    .append(c.title.ifBlank { "Untitled" }.take(60))
                    .append("\" (id=").append(c.id)
                    .append(", project=").append(proj)
                    .append(", updated=").append(fmtTime(c.updatedAt))
                    .append(")\n")
            }
            out.append('\n')
        }

        // 3. Projects folder listing
        val home = bridgeHome()
        if (home.isNotBlank()) {
            val projListing = FileExplorerApi.list("$home/projects").getOrNull()
            if (projListing != null && projListing.entries.isNotEmpty()) {
                out.append("### Projects in ~/projects\n")
                projListing.entries.sortedByDescending { it.modTime }.take(25).forEach { e ->
                    out.append("- ").append(e.name).append(if (e.isDir) "/" else "").append('\n')
                }
                out.append('\n')
            }
        }

        // 4. Connected MCP servers summary (names & enabled status only — NO headers/secrets!)
        val mcpSummary = mcpServersSummary(home)
        if (mcpSummary.isNotBlank()) {
            out.append("### Connected MCP Servers\n").append(mcpSummary).append('\n')
        }

        // 5. Fast live Railway pre-check ONLY when the user mentions railway/deploy/project/bot/running!
        val qLower = userQuery.lowercase(Locale.ROOT)
        if (qLower.contains("railway") || qLower.contains("deploy") || qLower.contains("hosting") || qLower.contains("server") || qLower.contains("run")) {
            val rw = runCatching { fetchRailwayStatus() }.getOrNull()
            if (!rw.isNullOrBlank()) {
                out.append("### Live Railway Status (just fetched right now)\n").append(rw).append("\n\n")
            }
        }

        if (projectPath.isNotBlank()) {
            out.append("### Active Project Folder\n").append(projectPath).append('\n')
        }

        out.toString().trim()
    }

    /** OpenAI function tool definitions for `upstage/solar-mini-4-5-free`. */
    fun toolDefinitions(): JSONArray = JSONArray().apply {
        put(toolDef(
            "railway_status",
            "Check the user's real live Railway account, workspaces, projects, services, latest deployment status, and public domains using their connected Railway login on this device.",
            JSONObject().put("type", "object").put("properties", JSONObject())
        ))
        put(toolDef(
            "search_memory_and_chats",
            "Search all saved Agent Memories, saved chat history transcripts, and all conversation titles across Antigravity, Claude Code, OpenCode, Codex, DSH, Kilo Free, and Local.",
            JSONObject().put("type", "object")
                .put("properties", JSONObject().put("query", JSONObject().put("type", "string").put("description", "Keyword to search, e.g. railway, cybermusic, launcher, keystore, hosting")))
                .put("required", JSONArray().put("query"))
        ))
        put(toolDef(
            "list_past_chats",
            "List recent conversations across all agents (Antigravity, Claude, Codex, OpenCode, DSH, Kilo, Local) with their ids, titles, agents, projects, and dates.",
            JSONObject().put("type", "object")
                .put("properties", JSONObject().put("limit", JSONObject().put("type", "integer").put("description", "Max chats to list (default 30)")))
        ))
        put(toolDef(
            "read_past_chat",
            "Read the messages of any past chat by its chat id (from Recent Chats or list_past_chats or search_memory_and_chats) so you know exact details of what the user previously did.",
            JSONObject().put("type", "object")
                .put("properties", JSONObject().put("chat_id", JSONObject().put("type", "string").put("description", "The conversation id to read")))
                .put("required", JSONArray().put("chat_id"))
        ))
        put(toolDef(
            "list_files",
            "List files and folders inside a directory on the user's device/workspace (e.g. ~/projects or ~/projects/nothing-app).",
            JSONObject().put("type", "object")
                .put("properties", JSONObject().put("path", JSONObject().put("type", "string").put("description", "Folder path to list (empty = home)")))
        ))
        put(toolDef(
            "read_file",
            "Read a non-secret text file (README.md, code, docs, memory .md files) from the user's workspace.",
            JSONObject().put("type", "object")
                .put("properties", JSONObject().put("path", JSONObject().put("type", "string").put("description", "Absolute or ~/ file path")))
                .put("required", JSONArray().put("path"))
        ))
        put(toolDef(
            "list_mcp_servers",
            "List configured MCP servers (railway, cyberhost, instabox, jarvis_mcp, cloudrun, etc.) and whether each is HTTP-callable by Kilo Free.",
            JSONObject().put("type", "object").put("properties", JSONObject())
        ))
        put(toolDef(
            "call_http_mcp_tool",
            "Call a tool on an enabled HTTP MCP server (e.g. cyberhost, instabox, jarvis_mcp) via JSON-RPC. Leave tool_name empty to list the server's available tools.",
            JSONObject().put("type", "object")
                .put("properties", JSONObject()
                    .put("server", JSONObject().put("type", "string").put("description", "MCP server name"))
                    .put("tool_name", JSONObject().put("type", "string").put("description", "Tool name to call (or empty to list tools)"))
                    .put("arguments", JSONObject().put("type", "object").put("description", "JSON arguments for the tool")))
                .put("required", JSONArray().put("server"))
        ))
        put(toolDef(
            "save_memory",
            "Permanently save a fact, user preference, or project note into shared Agent Memory (~/.antigem/memory) so ALL agents in Nothing remember it forever.",
            JSONObject().put("type", "object")
                .put("properties", JSONObject()
                    .put("file", JSONObject().put("type", "string").put("description", "Short kebab-case filename ending in .md"))
                    .put("scope", JSONObject().put("type", "string").put("description", "global or project"))
                    .put("mode", JSONObject().put("type", "string").put("description", "always or passive"))
                    .put("description", JSONObject().put("type", "string").put("description", "One-line summary"))
                    .put("text", JSONObject().put("type", "string").put("description", "The fact to remember")))
                .put("required", JSONArray().put("file").put("description").put("text"))
        ))
    }

    private fun toolDef(name: String, desc: String, params: JSONObject) = JSONObject()
        .put("type", "function")
        .put("function", JSONObject().put("name", name).put("description", desc).put("parameters", params))

    /** Executes one tool call requested by the model and returns plain text result (never exposing secrets). */
    suspend fun executeTool(name: String, argsJson: String, activeProjectPath: String): String = withContext(Dispatchers.IO) {
        val args = runCatching { JSONObject(argsJson.ifBlank { "{}" }) }.getOrDefault(JSONObject())
        try {
            when (name) {
                "railway_status" -> fetchRailwayStatus()
                "search_memory_and_chats" -> searchMemoryAndChats(args.optString("query"))
                "list_past_chats" -> listPastChats(args.optInt("limit", 30).coerceIn(1, 80))
                "read_past_chat" -> readPastChat(args.optString("chat_id"))
                "list_files" -> listFiles(args.optString("path"))
                "read_file" -> readFileSafe(args.optString("path"))
                "list_mcp_servers" -> mcpServersSummary(bridgeHome()).ifBlank { "No MCP servers found in mcp_config.json." }
                "call_http_mcp_tool" -> callHttpMcp(
                    server = args.optString("server"),
                    toolName = args.optString("tool_name"),
                    arguments = args.optJSONObject("arguments") ?: JSONObject()
                )
                "save_memory" -> saveMemoryDirect(args, activeProjectPath)
                else -> "Unknown tool: $name"
            }
        } catch (e: Exception) {
            "Tool '$name' failed: ${e.message}"
        }
    }

    private suspend fun expandHome(raw: String): String {
        val p = raw.trim()
        val home = bridgeHome()
        return when {
            p.isEmpty() -> home
            p == "~" -> home
            p.startsWith("~/") && home.isNotBlank() -> "$home/${p.removePrefix("~/")}"
            else -> p
        }
    }

    /** Live Railway GraphQL v2 status read directly using `~/.railway/config.json` (token NEVER exposed!). */
    suspend fun fetchRailwayStatus(): String = withContext(Dispatchers.IO) {
        val home = bridgeHome()
        if (home.isBlank()) return@withContext "IDE bridge is not reachable, so I cannot read Railway connection status right now."
        val raw = readBridgeRaw("$home/.railway/config.json", 32_768)
            ?: return@withContext "Railway is not connected on this device yet (~/.railway/config.json not found)."
        val cfg = runCatching { JSONObject(raw) }.getOrNull()
            ?: return@withContext "Could not parse Railway config file."
        val user = cfg.optJSONObject("user")
        val token = user?.optString("accessToken")?.takeIf { it.isNotBlank() }
            ?: user?.optString("token")?.takeIf { it.isNotBlank() }
            ?: return@withContext "Railway config found, but no login token is present. Sign in via `railway login` first."

        fun gql(query: String): JSONObject {
            val body = JSONObject().put("query", query).toString().toRequestBody(jsonType)
            val req = Request.Builder()
                .url("https://backboard.railway.com/graphql/v2")
                .header("Authorization", "Bearer $token")
                .header("User-Agent", "Nothing-Android/5.4")
                .post(body)
                .build()
            return externalHttp.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Railway API HTTP ${resp.code}: ${text.take(180)}")
                JSONObject(text)
            }
        }

        val meResp = gql("{ me { name email workspaces { id name } projects { edges { node { id name } } } } }")
        val errors = meResp.optJSONArray("errors")
        if (errors != null && errors.length() > 0) {
            return@withContext "Railway API error (token may be expired — run `railway login`): ${errors.getJSONObject(0).optString("message")}"
        }
        val me = meResp.optJSONObject("data")?.optJSONObject("me")
            ?: return@withContext "Railway returned empty user info."
        val email = me.optString("email")
        val workspaces = me.optJSONArray("workspaces") ?: JSONArray()

        val sb = StringBuilder()
        sb.append("Connected Railway account: ").append(email.ifBlank { "unknown" }).append('\n')
        var totalProjects = 0

        for (i in 0 until workspaces.length()) {
            val w = workspaces.getJSONObject(i)
            val wid = w.optString("id")
            val wname = w.optString("name", "Workspace")
            val q = """{ projects(workspaceId: "$wid") { edges { node { id name updatedAt services { edges { node { name serviceInstances { edges { node { latestDeployment { status createdAt } domains { serviceDomains { domain } customDomains { domain } } } } } } } } } } } }"""
            val pResp = runCatching { gql(q) }.getOrNull() ?: continue
            val edges = pResp.optJSONObject("data")?.optJSONObject("projects")?.optJSONArray("edges") ?: JSONArray()
            sb.append("Workspace '").append(wname).append("': ").append(edges.length()).append(" project(s)\n")
            for (j in 0 until edges.length()) {
                totalProjects++
                val proj = edges.getJSONObject(j).optJSONObject("node") ?: continue
                sb.append("  ").append(totalProjects).append(". ").append(proj.optString("name"))
                val sEdges = proj.optJSONObject("services")?.optJSONArray("edges") ?: JSONArray()
                if (sEdges.length() == 0) {
                    sb.append(" (no services)\n")
                    continue
                }
                sb.append('\n')
                for (k in 0 until sEdges.length()) {
                    val svc = sEdges.getJSONObject(k).optJSONObject("node") ?: continue
                    val insts = svc.optJSONObject("serviceInstances")?.optJSONArray("edges") ?: JSONArray()
                    val firstInst = if (insts.length() > 0) insts.getJSONObject(0).optJSONObject("node") else null
                    val dep = firstInst?.optJSONObject("latestDeployment")
                    val status = dep?.optString("status")?.ifBlank { "NONE" } ?: "NONE"
                    val at = dep?.optString("createdAt")?.take(16)?.replace('T', ' ').orEmpty()
                    val doms = mutableListOf<String>()
                    firstInst?.optJSONObject("domains")?.let { d ->
                        d.optJSONArray("customDomains")?.let { arr -> for (x in 0 until arr.length()) doms += arr.getJSONObject(x).optString("domain") }
                        d.optJSONArray("serviceDomains")?.let { arr -> for (x in 0 until arr.length()) doms += arr.getJSONObject(x).optString("domain") }
                    }
                    sb.append("     - Service: ").append(svc.optString("name"))
                        .append(" | Status: ").append(status)
                    if (at.isNotBlank()) sb.append(" | Last deploy: ").append(at)
                    if (doms.isNotEmpty()) sb.append(" | Domains: ").append(doms.joinToString(", "))
                    sb.append('\n')
                }
            }
        }
        sb.append("Total Railway projects: ").append(totalProjects)
        sb.toString().trim()
    }

    private suspend fun searchMemoryAndChats(rawQuery: String): String {
        val q = rawQuery.trim()
        if (q.isEmpty()) return "Provide a non-empty search query."
        val sb = StringBuilder()

        // Bridge full search (memories + saved history files)
        val res = MemoryBridgeClient.search(q).getOrNull()
        if (res != null) {
            if (res.memories.isNotEmpty()) {
                sb.append("Matching Memories:\n")
                res.memories.take(10).forEach { m ->
                    sb.append("- ").append(m.id).append(" (").append(m.description).append("):\n")
                    sb.append(m.text.trim().take(1200)).append("\n\n")
                }
            }
            if (res.history.isNotEmpty()) {
                sb.append("Matching Saved History Transcripts:\n")
                res.history.take(10).forEach { h ->
                    sb.append("- [").append(h.agent.uppercase()).append("] \"").append(h.title)
                        .append("\" (chat_id=").append(h.chatId).append("): ")
                        .append(h.snippet.replace('\n', ' ').take(280)).append('\n')
                }
                sb.append('\n')
            }
        }

        // Also search in-memory conversation titles across ALL agents (works even when saveHistory=false!)
        val lower = q.lowercase(Locale.ROOT)
        val matchingChats = runCatching { conversationsProvider() }.getOrDefault(emptyList())
            .filter {
                it.title.lowercase(Locale.ROOT).contains(lower) ||
                    it.workspaceUri.lowercase(Locale.ROOT).contains(lower) ||
                    it.agent.name.lowercase(Locale.ROOT).contains(lower)
            }
            .sortedByDescending { it.updatedAt }
            .take(15)
        if (matchingChats.isNotEmpty()) {
            sb.append("Matching Chat Titles:\n")
            matchingChats.forEach { c ->
                sb.append("- [").append(c.agent.name).append("] \"").append(c.title)
                    .append("\" (chat_id=").append(c.id).append(", updated=").append(fmtTime(c.updatedAt)).append(")\n")
            }
        }

        return sb.toString().trim().ifBlank { "No memories or chats matched '$q'." }
    }

    private fun listPastChats(limit: Int): String {
        val chats = runCatching { conversationsProvider() }.getOrDefault(emptyList())
            .sortedByDescending { it.updatedAt }
            .take(limit)
        if (chats.isEmpty()) return "No conversations found."
        return chats.joinToString("\n") { c ->
            val proj = c.workspaceUri.trimEnd('/').substringAfterLast('/').ifBlank { "none" }
            "- [${c.agent.name}] \"${c.title.ifBlank { "Untitled" }}\" (chat_id=${c.id}, project=$proj, updated=${fmtTime(c.updatedAt)})"
        }
    }

    private suspend fun readPastChat(chatId: String): String {
        val id = chatId.trim()
        if (id.isEmpty()) return "chat_id is required."

        // 1. Try saved history file on bridge first
        val hist = MemoryBridgeClient.historyGet(id).getOrNull()
        if (hist != null && hist.second.isNotBlank()) {
            return "Chat '${hist.first.title}' (${hist.first.agent}):\n" + hist.second.takeLast(6000)
        }

        // 2. Fall back to reading live messages directly from the owning agent backend!
        val conv = runCatching { conversationsProvider() }.getOrDefault(emptyList()).firstOrNull { it.id == id }
            ?: return "Conversation '$id' not found."
        val msgs = runCatching { loadMessagesProvider(conv) }.getOrDefault(emptyList())
        if (msgs.isEmpty()) return "Conversation '${conv.title}' has no readable messages."
        val transcript = msgs.takeLast(24).joinToString("\n\n") { m ->
            val role = m.role.name
            "$role: ${m.content.trim().take(700)}"
        }
        return "Chat '${conv.title}' (${conv.agent.name}):\n${transcript.takeLast(6000)}"
    }

    private suspend fun listFiles(path: String): String {
        val resolved = expandHome(path)
        val listing = FileExplorerApi.list(resolved).getOrElse { return "Could not list '$resolved': ${it.message}" }
        val lines = listing.entries.take(60).map { e ->
            (if (e.isDir) "[DIR] " else "[FILE] ") + e.name + if (!e.isDir) " (${e.size} B)" else ""
        }
        return "Folder: ${listing.path}\n" + lines.joinToString("\n").ifBlank { "(empty)" }
    }

    private suspend fun readFileSafe(path: String): String {
        val resolved = expandHome(path)
        if (resolved.isBlank()) return "path is required."
        if (isBlockedSecretPath(resolved)) return "Access blocked for safety (credential/secret file)."
        val text = readBridgeRaw(resolved, 24_000) ?: return "Could not read '$resolved'."
        return text.take(6000)
    }

    private suspend fun loadMcpConfig(): JSONObject? {
        val home = bridgeHome()
        if (home.isBlank()) return null
        val raw = readBridgeRaw("$home/.gemini/antigravity/mcp_config.json", 32_768) ?: return null
        return runCatching { JSONObject(raw).optJSONObject("mcpServers") }.getOrNull()
    }

    private suspend fun mcpServersSummary(home: String): String {
        if (home.isBlank()) return ""
        val raw = readBridgeRaw("$home/.gemini/antigravity/mcp_config.json", 32_768) ?: return ""
        val servers = runCatching { JSONObject(raw).optJSONObject("mcpServers") }.getOrNull() ?: return ""
        val names = servers.keys().asSequence().toList().sorted()
        if (names.isEmpty()) return ""
        return names.joinToString("\n") { n ->
            val obj = servers.optJSONObject(n) ?: return@joinToString "- $n"
            val disabled = obj.optBoolean("disabled", false)
            val url = obj.optString("serverUrl").ifBlank { obj.optString("url") }
            val type = when {
                n == "railway" -> "built-in live tool: railway_status"
                url.isNotBlank() -> "HTTP MCP (callable via call_http_mcp_tool)"
                else -> "local stdio MCP (use coding agent like Antigravity)"
            }
            "- $n: ${if (disabled) "disabled" else "enabled"} · $type"
        }
    }

    private suspend fun callHttpMcp(server: String, toolName: String, arguments: JSONObject): String {
        val name = server.trim()
        if (name.equals("railway", ignoreCase = true)) return fetchRailwayStatus()
        val servers = loadMcpConfig() ?: return "Could not load MCP config."
        val cfg = servers.optJSONObject(name) ?: return "MCP server '$name' not found."
        if (cfg.optBoolean("disabled", false)) return "MCP server '$name' is disabled."
        val url = cfg.optString("serverUrl").ifBlank { cfg.optString("url") }
        if (url.isBlank()) return "MCP server '$name' is a local stdio server (not HTTP). Use Antigravity/Claude for its tools, or `railway_status` for Railway."

        val headersObj = cfg.optJSONObject("headers")
        fun rpc(method: String, params: JSONObject): String {
            val payload = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 1)
                .put("method", method)
                .put("params", params)
                .toString()
            val reqB = Request.Builder()
                .url(url)
                .header("Accept", "application/json, text/event-stream")
                .post(payload.toRequestBody(jsonType))
            headersObj?.keys()?.forEach { hk -> reqB.header(hk, headersObj.optString(hk)) }
            return externalHttp.newCall(reqB.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("HTTP ${resp.code}: ${raw.take(240)}")
                // Parse either raw JSON or SSE `data: {...}` line
                if (raw.trimStart().startsWith("{")) raw
                else raw.lineSequence()
                    .filter { it.startsWith("data:") }
                    .map { it.removePrefix("data:").trim() }
                    .lastOrNull { it.startsWith("{") } ?: raw
            }
        }

        val respStr = if (toolName.isBlank()) {
            rpc("tools/list", JSONObject())
        } else {
            rpc("tools/call", JSONObject().put("name", toolName).put("arguments", arguments))
        }
        return respStr.take(6000)
    }

    private suspend fun saveMemoryDirect(args: JSONObject, activeProjectPath: String): String {
        val file = args.optString("file").trim().ifBlank { "note.md" }.let { if (it.endsWith(".md")) it else "$it.md" }
        val scope = args.optString("scope").trim().lowercase(Locale.ROOT).let { if (it == "project" && activeProjectPath.isNotBlank()) "project" else "global" }
        val mode = args.optString("mode").trim().lowercase(Locale.ROOT).let { if (it == "always") "always" else "passive" }
        val description = args.optString("description").trim()
        val text = args.optString("text").trim()
        if (text.isBlank()) return "Cannot save empty memory text."
        return MemoryBridgeClient.save(
            id = null,
            file = file,
            scope = scope,
            project = if (scope == "project") activeProjectPath else null,
            mode = mode,
            description = description,
            text = text
        ).fold(
            onSuccess = { mem -> "Saved memory '${mem.id}' (${mem.scope}, ${mem.mode}) — all agents in Nothing can now see it." },
            onFailure = { err -> "Failed to save memory: ${err.message}" }
        )
    }
}
