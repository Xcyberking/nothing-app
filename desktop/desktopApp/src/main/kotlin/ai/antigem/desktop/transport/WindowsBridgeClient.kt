package ai.antigem.desktop.transport

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.awt.Desktop
import java.net.URI
import java.util.concurrent.TimeUnit

data class BridgeStatusInfo(
    val online: Boolean = false,
    val version: String = "",
    val hubStatus: String = "stopped",
    val agyInstalled: Boolean = false,
    val agyVersion: String = "",
    val modelsCount: Int = 0,
    val modelsPreview: List<String> = emptyList(),
    val signedIn: Boolean = false,
    val error: String? = null,
)

/**
 * Direct REST client for the bundled local Windows `agy_ide_bridge.exe`.
 * Uses the exact Go bridge contract: POST /api/auth/start-login -> poll GET /api/auth/login-url ("loginUrl").
 */
object WindowsBridgeClient {
    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private fun baseUrl(): String = "http://127.0.0.1:${WindowsLocalBridge.status.value.bridgePort}"
    private fun authHeader(): Pair<String, String>? {
        val tok = WindowsLocalBridge.status.value.token
        return if (tok.length == 12) "x-ag${tok}_9qx" to "true" else null
    }

    private fun request(path: String): Request.Builder {
        val b = Request.Builder().url("${baseUrl()}$path")
        authHeader()?.let { (k, v) -> b.header(k, v) }
        return b
    }

    suspend fun fetchStatus(): BridgeStatusInfo = withContext(Dispatchers.IO) {
        if (!WindowsLocalBridge.status.value.running) {
            return@withContext BridgeStatusInfo(online = false, error = "Local engine is starting…")
        }
        try {
            val statusJson = http.newCall(request("/api/status").get().build()).execute().use { r ->
                if (!r.isSuccessful) return@withContext BridgeStatusInfo(online = false, error = "HTTP ${r.code}")
                r.body?.string().orEmpty()
            }
            val root = runCatching { json.parseToJsonElement(statusJson).jsonObject }.getOrNull()
            val hubObj = root?.get("hub")?.let { runCatching { it.jsonObject }.getOrNull() }
            val hubStatus = hubObj?.get("status")?.jsonPrimitive?.content ?: "stopped"
            val hubActive = hubObj?.get("active")?.jsonPrimitive?.content == "true"

            val agyJson = runCatching {
                http.newCall(request("/api/agy/cli").get().build()).execute().use { r ->
                    if (r.isSuccessful) r.body?.string().orEmpty() else ""
                }
            }.getOrDefault("")
            val agyRoot = runCatching { json.parseToJsonElement(agyJson).jsonObject }.getOrNull()
            val agyInstalled = agyRoot?.get("installed")?.jsonPrimitive?.content == "true"
            val agyVersion = agyRoot?.get("version")?.jsonPrimitive?.content.orEmpty()

            val modelsJson = runCatching {
                http.newCall(request("/api/models").get().build()).execute().use { r ->
                    if (r.isSuccessful) r.body?.string().orEmpty() else ""
                }
            }.getOrDefault("")
            val modelsList = runCatching {
                val arr = json.parseToJsonElement(modelsJson).jsonObject["models"]?.jsonArray ?: return@runCatching emptyList()
                arr.mapNotNull { el ->
                    el.jsonObject["display_name"]?.jsonPrimitive?.content
                        ?: el.jsonObject["name"]?.jsonPrimitive?.content
                        ?: el.jsonObject["id"]?.jsonPrimitive?.content
                }
            }.getOrDefault(emptyList())

            BridgeStatusInfo(
                online = true,
                version = root?.get("version")?.jsonPrimitive?.content.orEmpty(),
                hubStatus = hubStatus,
                agyInstalled = agyInstalled,
                agyVersion = agyVersion,
                modelsCount = modelsList.size,
                modelsPreview = modelsList.take(10),
                signedIn = hubActive && hubStatus.equals("ready", ignoreCase = true) && modelsList.isNotEmpty(),
            )
        } catch (e: Exception) {
            BridgeStatusInfo(online = false, error = e.message ?: "Could not query local engine")
        }
    }

    suspend fun installAgyCli(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val req = request("/api/agy/cli/install")
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { r ->
                val body = r.body?.string().orEmpty()
                val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                val ok = obj?.get("success")?.jsonPrimitive?.content == "true"
                val err = obj?.get("error")?.jsonPrimitive?.content
                if (!r.isSuccessful || !ok) {
                    if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                        runCatching { Desktop.getDesktop().browse(URI("https://antigravity.google")) }
                    }
                    error(err ?: "Open https://antigravity.google to install the Windows Antigravity CLI, then click Refresh.")
                }
                "Antigravity CLI install started ✓"
            }
        }
    }

    suspend fun updateAgyCli(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val req = request("/api/agy/cli/update")
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { r ->
                val body = r.body?.string().orEmpty()
                val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                val ok = obj?.get("success")?.jsonPrimitive?.content == "true"
                if (!r.isSuccessful || !ok) {
                    error(obj?.get("error")?.jsonPrimitive?.content ?: "Update failed (HTTP ${r.code})")
                }
                "Antigravity CLI update started ✓"
            }
        }
    }

    /**
     * Real OAuth sign-in flow matching Android:
     * 1. POST /api/auth/start-login to kick off AGY Hub login
     * 2. Poll GET /api/auth/login-url reading JSON field "loginUrl" (camelCase!)
     * 3. Open the Google OAuth URL in the user's default browser
     */
    suspend fun startGoogleSignIn(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val st = fetchStatus()
            if (!st.agyInstalled) {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                    runCatching { Desktop.getDesktop().browse(URI("https://antigravity.google")) }
                }
                error("Antigravity CLI (agy) is not installed on Windows yet. Opened https://antigravity.google — install it and click Refresh.")
            }

            // Step 1: initiate login on AGY Hub
            val startReq = request("/api/auth/start-login")
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()
            runCatching {
                http.newCall(startReq).execute().use { it.body?.string() }
            }

            // Step 2: poll GET /api/auth/login-url for camelCase "loginUrl"
            repeat(20) {
                val urlJson = runCatching {
                    http.newCall(request("/api/auth/login-url").get().build()).execute().use { r ->
                        if (r.isSuccessful) r.body?.string().orEmpty() else ""
                    }
                }.getOrDefault("")
                if (urlJson.isNotBlank()) {
                    val obj = runCatching { json.parseToJsonElement(urlJson).jsonObject }.getOrNull()
                    val loginUrl = obj?.get("loginUrl")?.jsonPrimitive?.content
                        ?: obj?.get("url")?.jsonPrimitive?.content
                        ?: ""
                    if (loginUrl.startsWith("http")) {
                        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                            Desktop.getDesktop().browse(URI(loginUrl))
                        }
                        return@runCatching loginUrl
                    }
                }
                delay(500)
            }
            error("Hub did not emit a browser OAuth URL yet (hub status: ${st.hubStatus}). Click 'Open agy in Shell' to sign in directly in PowerShell/CMD.")
        }
    }
}
