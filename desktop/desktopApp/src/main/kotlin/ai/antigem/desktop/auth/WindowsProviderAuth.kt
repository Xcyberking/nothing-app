package ai.antigem.desktop.auth

import ai.antigem.desktop.setup.WindowsSetupManager
import ai.antigem.desktop.transport.BridgeStatusInfo
import ai.antigem.desktop.transport.WindowsLocalBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

enum class ProviderStatus { NOT_INSTALLED, SIGN_IN_REQUIRED, READY }

@Serializable
data class ProviderKeys(
    val anthropicApiKey: String = "",
    val openaiApiKey: String = "",
    val deepseekApiKey: String = "",
    val openrouterApiKey: String = "",
    val geminiApiKey: String = "",
)

data class ProviderAuthSnapshot(
    val statuses: Map<String, ProviderStatus> = emptyMap(),
    val details: Map<String, String> = emptyMap(),
    val keys: ProviderKeys = ProviderKeys(),
)

/**
 * Real provider installation & authentication state manager for Windows.
 * Never fakes "Ready" — a provider is READY only when its CLI is installed AND
 * a real sign-in credential file or API key exists (or AGY Hub reports authenticated).
 */
object WindowsProviderAuth {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow(ProviderAuthSnapshot(keys = loadKeys()))
    val state: StateFlow<ProviderAuthSnapshot> = _state.asStateFlow()

    private fun appDataDir(): Path {
        val local = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
            ?: File(System.getProperty("user.home"), "AppData/Local").absolutePath
        return Path.of(local, "Nothing").also { Files.createDirectories(it) }
    }

    private fun keysFile(): File = appDataDir().resolve("provider-keys.json").toFile()

    fun loadKeys(): ProviderKeys = runCatching {
        val f = keysFile()
        if (f.isFile) json.decodeFromString(ProviderKeys.serializer(), f.readText()) else ProviderKeys()
    }.getOrDefault(ProviderKeys())

    fun saveKeys(updated: ProviderKeys) {
        val clean = updated.copy(
            anthropicApiKey = updated.anthropicApiKey.trim(),
            openaiApiKey = updated.openaiApiKey.trim(),
            deepseekApiKey = updated.deepseekApiKey.trim(),
            openrouterApiKey = updated.openrouterApiKey.trim(),
            geminiApiKey = updated.geminiApiKey.trim(),
        )
        runCatching { keysFile().writeText(json.encodeToString(ProviderKeys.serializer(), clean)) }
        _state.value = _state.value.copy(keys = clean)
    }

    fun setKeyForProvider(providerId: String, key: String) {
        val cur = loadKeys()
        val next = when (providerId) {
            "claude" -> cur.copy(anthropicApiKey = key)
            "codex" -> cur.copy(openaiApiKey = key)
            "dsh" -> cur.copy(deepseekApiKey = key)
            "opencode" -> cur.copy(openrouterApiKey = key)
            "agy" -> cur.copy(geminiApiKey = key)
            else -> cur
        }
        saveKeys(next)
    }

    fun envFor(providerId: String): Map<String, String> {
        val k = loadKeys()
        val map = LinkedHashMap<String, String>()
        if (k.anthropicApiKey.isNotBlank()) map["ANTHROPIC_API_KEY"] = k.anthropicApiKey
        if (k.openaiApiKey.isNotBlank()) map["OPENAI_API_KEY"] = k.openaiApiKey
        if (k.deepseekApiKey.isNotBlank()) map["DEEPSEEK_API_KEY"] = k.deepseekApiKey
        if (k.openrouterApiKey.isNotBlank()) map["OPENROUTER_API_KEY"] = k.openrouterApiKey
        if (k.geminiApiKey.isNotBlank()) {
            map["GEMINI_API_KEY"] = k.geminiApiKey
            map["GOOGLE_API_KEY"] = k.geminiApiKey
        }
        return map
    }

    private fun hasEnvOrKey(vararg names: String): Boolean {
        val saved = envFor("all")
        return names.any { name ->
            !System.getenv(name).isNullOrBlank() || !saved[name].isNullOrBlank()
        }
    }

    private fun fileNonEmpty(vararg relPaths: String): Boolean {
        val home = File(System.getProperty("user.home"))
        return relPaths.any { rel ->
            val f = File(home, rel)
            f.isFile && f.length() > 10L
        }
    }

    fun refresh(agyInfo: BridgeStatusInfo) {
        val items = WindowsSetupManager.state.value.items
        fun installed(id: String): Boolean =
            if (id == "agy") (items.firstOrNull { it.id == "agy" }?.installed == true || agyInfo.agyInstalled)
            else (items.firstOrNull { it.id == id }?.installed == true)

        val statuses = LinkedHashMap<String, ProviderStatus>()
        val details = LinkedHashMap<String, String>()

        // Kilo Free AI: always Ready (free OpenAI-compatible gateway, no install/login required)
        statuses["kilo"] = ProviderStatus.READY
        details["kilo"] = "Free · upstage/solar-mini-4-5-free"

        // Antigravity: requires CLI installed + real authenticated hub session (or Gemini key)
        when {
            !installed("agy") -> {
                statuses["agy"] = ProviderStatus.NOT_INSTALLED
                details["agy"] = "Install Antigravity CLI to get started."
            }
            agyInfo.signedIn -> {
                statuses["agy"] = ProviderStatus.READY
                details["agy"] = "Signed in · ${agyInfo.modelsCount} models"
            }
            else -> {
                statuses["agy"] = ProviderStatus.SIGN_IN_REQUIRED
                details["agy"] = "Sign in with Google to use Antigravity."
            }
        }

        // Claude Code: requires CLI installed + real ~/.claude/.credentials.json or ANTHROPIC_API_KEY
        when {
            !installed("claude") -> {
                statuses["claude"] = ProviderStatus.NOT_INSTALLED
                details["claude"] = "Install Claude Code CLI first."
            }
            fileNonEmpty(".claude/.credentials.json", ".claude.json") &&
                (File(System.getProperty("user.home"), ".claude/.credentials.json").exists() || hasEnvOrKey("ANTHROPIC_API_KEY")) -> {
                statuses["claude"] = ProviderStatus.READY
                details["claude"] = if (hasEnvOrKey("ANTHROPIC_API_KEY")) "API key connected" else "Account signed in"
            }
            hasEnvOrKey("ANTHROPIC_API_KEY") -> {
                statuses["claude"] = ProviderStatus.READY
                details["claude"] = "API key connected"
            }
            else -> {
                statuses["claude"] = ProviderStatus.SIGN_IN_REQUIRED
                details["claude"] = "Use your Claude Pro or Max subscription, or an Anthropic Console account, to chat with Claude Code."
            }
        }

        // Codex: requires CLI installed + real ~/.codex/auth.json or OPENAI_API_KEY
        when {
            !installed("codex") -> {
                statuses["codex"] = ProviderStatus.NOT_INSTALLED
                details["codex"] = "Install OpenAI Codex CLI first."
            }
            fileNonEmpty(".codex/auth.json") || hasEnvOrKey("OPENAI_API_KEY") -> {
                statuses["codex"] = ProviderStatus.READY
                details["codex"] = if (hasEnvOrKey("OPENAI_API_KEY")) "API key connected" else "OpenAI account signed in"
            }
            else -> {
                statuses["codex"] = ProviderStatus.SIGN_IN_REQUIRED
                details["codex"] = "Sign in with your ChatGPT/OpenAI account or add an OpenAI API key to chat with Codex."
            }
        }

        // OpenCode: requires CLI installed + auth.json or any provider API key
        when {
            !installed("opencode") -> {
                statuses["opencode"] = ProviderStatus.NOT_INSTALLED
                details["opencode"] = "Install OpenCode CLI first."
            }
            fileNonEmpty(".local/share/opencode/auth.json", ".opencode/auth.json") ||
                hasEnvOrKey("OPENROUTER_API_KEY", "OPENAI_API_KEY", "ANTHROPIC_API_KEY", "GEMINI_API_KEY", "GOOGLE_API_KEY") -> {
                statuses["opencode"] = ProviderStatus.READY
                details["opencode"] = "Provider connected"
            }
            else -> {
                statuses["opencode"] = ProviderStatus.SIGN_IN_REQUIRED
                details["opencode"] = "Connect OpenRouter, OpenAI, Anthropic, or Gemini to use OpenCode."
            }
        }

        // DeepSeek Harness: requires CLI installed + any supported provider API key
        when {
            !installed("dsh") -> {
                statuses["dsh"] = ProviderStatus.NOT_INSTALLED
                details["dsh"] = "Install DeepSeek Harness CLI first."
            }
            hasEnvOrKey("DEEPSEEK_API_KEY", "OPENAI_API_KEY", "ANTHROPIC_API_KEY", "GEMINI_API_KEY", "OPENROUTER_API_KEY") -> {
                statuses["dsh"] = ProviderStatus.READY
                details["dsh"] = "API key connected"
            }
            else -> {
                statuses["dsh"] = ProviderStatus.SIGN_IN_REQUIRED
                details["dsh"] = "Add your DeepSeek, OpenAI, Anthropic, or Gemini API key to chat with DeepSeek Harness."
            }
        }

        _state.value = _state.value.copy(
            statuses = statuses,
            details = details,
            keys = loadKeys(),
        )
    }

    fun statusOf(providerId: String): ProviderStatus =
        _state.value.statuses[providerId] ?: ProviderStatus.NOT_INSTALLED

    fun isReady(providerId: String): Boolean = statusOf(providerId) == ProviderStatus.READY

    // Real MCP config read/write via bundled agy_ide_bridge.exe (/api/mcp/config)
    private fun mcpRequest(path: String): Request.Builder {
        val port = WindowsLocalBridge.status.value.bridgePort
        val tok = WindowsLocalBridge.status.value.token
        val b = Request.Builder().url("http://127.0.0.1:$port$path")
        if (tok.length == 12) b.header("x-ag${tok}_9qx", "true")
        return b
    }

    suspend fun loadMcpConfig(): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = mcpRequest("/api/mcp/config").get().build()
            http.newCall(req).execute().use { r ->
                val body = r.body?.string().orEmpty()
                if (!r.isSuccessful) error("HTTP ${r.code}: ${body.take(120)}")
                val obj = json.parseToJsonElement(body).jsonObject
                val path = obj["path"]?.jsonPrimitive?.content.orEmpty()
                val content = obj["content"]?.jsonPrimitive?.content.orEmpty()
                path to content
            }
        }
    }

    suspend fun saveMcpConfig(content: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = """{"content":${kotlinx.serialization.json.JsonPrimitive(content)}}"""
            val req = mcpRequest("/api/mcp/config")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { r ->
                val body = r.body?.string().orEmpty()
                if (!r.isSuccessful) error("HTTP ${r.code}: ${body.take(140)}")
                "MCP configuration saved ✓"
            }
        }
    }
}
