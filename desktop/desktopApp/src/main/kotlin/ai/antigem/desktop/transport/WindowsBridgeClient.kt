package ai.antigem.desktop.transport

import kotlinx.coroutines.Dispatchers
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
    val quotaSummary: String = "",
    val error: String? = null,
)

/**
 * Direct REST client for the bundled local Windows `agy_ide_bridge.exe`.
 * Uses the local auto-generated token silently so Windows users never see ports or tokens.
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
            val hubStatus = hubObj?.get("status")?.jsonPrimitive?.content
                ?: root?.get("status")?.jsonPrimitive?.content
                ?: "unknown"
            val signedIn = hubObj?.get("authenticated")?.jsonPrimitive?.content == "true" ||
                hubObj?.get("signed_in")?.jsonPrimitive?.content == "true"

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
                val obj = json.parseToJsonElement(modelsJson)
                val arr = obj.jsonObject["models"]?.jsonArray ?: return@runCatching emptyList()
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
                modelsPreview = modelsList.take(8),
                signedIn = signedIn,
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
                if (!r.isSuccessful) error("HTTP ${r.code}: ${body.take(180)}")
                "Antigravity CLI install requested ✓"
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
                if (!r.isSuccessful) error("HTTP ${r.code}: ${body.take(180)}")
                "Antigravity CLI update requested ✓"
            }
        }
    }

    suspend fun startGoogleSignIn(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val urlJson = http.newCall(request("/api/auth/login-url").get().build()).execute().use { r ->
                if (!r.isSuccessful) error("Sign-in URL unavailable (HTTP ${r.code}). Make sure Antigravity CLI is installed.")
                r.body?.string().orEmpty()
            }
            val obj = json.parseToJsonElement(urlJson).jsonObject
            val loginUrl = obj["url"]?.jsonPrimitive?.content
                ?: obj["login_url"]?.jsonPrimitive?.content
                ?: error("Bridge did not return a sign-in URL.")
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(loginUrl))
            }
            loginUrl
        }
    }

    suspend fun refreshModels(): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val req = request("/api/models/refresh")
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) error("HTTP ${r.code}")
                val body = r.body?.string().orEmpty()
                val arr = runCatching { json.parseToJsonElement(body).jsonObject["models"]?.jsonArray }.getOrNull()
                arr?.size ?: 0
            }
        }
    }
}
