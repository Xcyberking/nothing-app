package ai.antigem.desktop.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

data class DesktopUpdateState(
    val currentVersion: String = "0.0.0",
    val checking: Boolean = false,
    val updateAvailable: Boolean = false,
    val latestVersion: String? = null,
    val notes: String = "",
    val downloadUrl: String? = null,
    val assetName: String? = null,
    val assetSize: Long = 0L,
    val downloading: Boolean = false,
    val downloadedBytes: Long = 0L,
    val downloadedFile: File? = null,
    val message: String? = null,
    val error: String? = null,
)

/**
 * In-app updater for Nothing for Windows: checks GitHub Releases directly,
 * downloads the latest Windows Setup (.exe) with live progress, and launches it in-place.
 */
object WindowsUpdater {
    private const val RELEASES_URL = "https://api.github.com/repos/Xcyberking/nothing-app/releases/latest"
    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun currentVersion(): String = runCatching {
        WindowsUpdater::class.java.getResourceAsStream("/app-version.txt")?.bufferedReader()?.use { it.readText().trim() }
    }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: runCatching {
            WindowsUpdater::class.java.getResourceAsStream("/bridge-version.txt")?.bufferedReader()?.use { it.readText().trim() }
        }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: "4.5.1"

    private val _state = MutableStateFlow(DesktopUpdateState(currentVersion = currentVersion()))
    val state: StateFlow<DesktopUpdateState> = _state.asStateFlow()

    private fun parseVersion(raw: String): List<Int> =
        raw.trim().removePrefix("v").substringBefore('-')
            .split('.').map { it.toIntOrNull() ?: 0 }

    private fun isNewer(latest: String, current: String): Boolean {
        val a = parseVersion(latest)
        val b = parseVersion(current)
        val len = maxOf(a.size, b.size)
        for (i in 0 until len) {
            val av = a.getOrElse(i) { 0 }
            val bv = b.getOrElse(i) { 0 }
            if (av != bv) return av > bv
        }
        return false
    }

    suspend fun checkForUpdates(silent: Boolean = false) = withContext(Dispatchers.IO) {
        val cur = currentVersion()
        _state.value = _state.value.copy(
            currentVersion = cur,
            checking = true,
            error = null,
            message = if (silent) null else "Checking GitHub Releases…",
        )
        try {
            val req = Request.Builder()
                .url(RELEASES_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Nothing-Desktop/$cur")
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    _state.value = _state.value.copy(
                        checking = false,
                        error = if (silent) null else "Update check failed (HTTP ${resp.code}).",
                        message = null,
                    )
                    return@withContext
                }
                val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val tag = root["tag_name"]?.jsonPrimitive?.content.orEmpty()
                val latest = tag.removePrefix("v")
                val body = root["body"]?.jsonPrimitive?.content.orEmpty().take(500)
                val assets = root["assets"]?.jsonArray.orEmpty().map { it.jsonObject }
                val exeAsset = assets.firstOrNull {
                    val name = it["name"]?.jsonPrimitive?.content.orEmpty().lowercase()
                    name.endsWith("-setup.exe") || name.endsWith(".exe")
                } ?: assets.firstOrNull {
                    it["name"]?.jsonPrimitive?.content.orEmpty().lowercase().endsWith(".msi")
                }

                val newer = latest.isNotBlank() && isNewer(latest, cur) && exeAsset != null
                _state.value = _state.value.copy(
                    checking = false,
                    updateAvailable = newer,
                    latestVersion = latest.ifBlank { null },
                    notes = body,
                    downloadUrl = exeAsset?.get("browser_download_url")?.jsonPrimitive?.content,
                    assetName = exeAsset?.get("name")?.jsonPrimitive?.content,
                    assetSize = exeAsset?.get("size")?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
                    message = when {
                        newer -> "Update v$latest is ready to download and install."
                        silent -> null
                        else -> "You're up to date (v$cur)."
                    },
                    error = null,
                )
            }
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                checking = false,
                error = if (silent) null else "Could not check for updates: ${e.message}",
                message = null,
            )
        }
    }

    suspend fun downloadUpdate() = withContext(Dispatchers.IO) {
        val snap = _state.value
        val url = snap.downloadUrl ?: return@withContext
        val name = snap.assetName ?: "Nothing-Update-Setup.exe"
        _state.value = snap.copy(downloading = true, downloadedBytes = 0L, error = null, message = "Downloading $name…")
        try {
            val local = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
                ?: File(System.getProperty("user.home"), "AppData/Local").absolutePath
            val dir = Path.of(local, "Nothing", "updates").also { Files.createDirectories(it) }
            val outFile = dir.resolve(name).toFile()
            val req = Request.Builder().url(url).header("User-Agent", "Nothing-Desktop/${snap.currentVersion}").build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    _state.value = _state.value.copy(downloading = false, error = "Download failed (HTTP ${resp.code}).")
                    return@withContext
                }
                val body = resp.body ?: error("Empty download response")
                val total = if (body.contentLength() > 0) body.contentLength() else snap.assetSize
                var readTotal = 0L
                val buf = ByteArray(32 * 1024)
                body.byteStream().use { inp ->
                    outFile.outputStream().use { out ->
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            readTotal += n
                            _state.value = _state.value.copy(downloadedBytes = readTotal, assetSize = total)
                        }
                    }
                }
                _state.value = _state.value.copy(
                    downloading = false,
                    downloadedFile = outFile,
                    downloadedBytes = readTotal,
                    message = "Download complete! Click Install & Restart to update.",
                )
            }
        } catch (e: Exception) {
            _state.value = _state.value.copy(downloading = false, error = "Download error: ${e.message}")
        }
    }

    fun launchInstallerAndQuit(quit: () -> Unit) {
        val file = _state.value.downloadedFile ?: return
        if (!file.isFile) return
        runCatching {
            val isMsi = file.name.endsWith(".msi", ignoreCase = true)
            val cmd = if (isMsi) listOf("msiexec", "/i", file.absolutePath) else listOf(file.absolutePath)
            ProcessBuilder(cmd).start()
            quit()
        }.onFailure {
            _state.value = _state.value.copy(error = "Could not start installer: ${it.message}")
        }
    }
}
