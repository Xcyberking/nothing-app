package ai.antigem.ui.settings.connections

import ai.antigem.data.pc.WindowsLinkServer
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.ui.settings.components.SettingsDetailRow
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private const val QR_PREFS = "windows_qr_pair"

private data class ScannedPc(
    val name: String,
    val ip: String,
    val port: Int,
    val hubPort: Int,
    val token: String,
)

private fun parseQrPayload(raw: String): ScannedPc? = runCatching {
    val obj = JSONObject(raw.trim())
    if (obj.optString("t") != "nothing-qr") return null
    val ip = obj.optString("ip").trim()
    val port = obj.optInt("port", 0)
    val hub = obj.optInt("hub", port + 1)
    val tok = obj.optString("tok").trim()
    val name = obj.optString("name", "Windows PC").ifBlank { "Windows PC" }
    if (ip.isBlank() || port !in 1..65535 || hub !in 1..65535 || tok.length != 12) return null
    ScannedPc(name, ip, port, hub, tok)
}.getOrNull()

private suspend fun notifyWindowsPair(pc: ScannedPc): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
        val conn = (URL("http://${pc.ip}:${pc.port}/api/nothing-qr/pair").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 5000
            setRequestProperty("X-Nothing-Token", pc.token)
            setRequestProperty("X-Nothing-Device", android.os.Build.MODEL ?: "Android")
        }
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code != 200) error("HTTP $code: $body".take(120))
        val obj = runCatching { JSONObject(body) }.getOrNull()
        obj?.optString("name")?.takeIf { it.isNotBlank() } ?: pc.name
    }
}

@Composable
internal fun WindowsLinkCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by WindowsLinkServer.state.collectAsState()
    val qrPrefs = remember { context.applicationContext.getSharedPreferences(QR_PREFS, Context.MODE_PRIVATE) }

    var pairedName by remember { mutableStateOf(qrPrefs.getString("pc_name", null)) }
    var pairedAddr by remember { mutableStateOf(qrPrefs.getString("pc_addr", null)) }
    var usingPc by remember { mutableStateOf(qrPrefs.getBoolean("using_pc", false)) }
    var busy by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var showAdvanced by remember { mutableStateOf(false) }
    var usernameInput by remember { mutableStateOf(state.username) }

    LaunchedEffect(Unit) {
        val loaded = WindowsLinkServer.load(context)
        usernameInput = loaded.username
        if (loaded.enabled && !loaded.running) WindowsLinkServer.start(context)
    }

    fun applyQrResult(raw: String) {
        val pc = parseQrPayload(raw)
        if (pc == null) {
            errorMsg = "Not a valid Nothing Windows QR code."
            statusMsg = null
            return
        }
        busy = true
        errorMsg = null
        statusMsg = "Connecting to ${pc.name}…"
        scope.launch {
            val res = notifyWindowsPair(pc)
            busy = false
            res.onSuccess { confirmedName ->
                val prefs = AuthPreferences(context.applicationContext)
                // Save phone's original local config before switching so "Back to Phone" is 1 tap.
                if (!qrPrefs.getBoolean("using_pc", false)) {
                    qrPrefs.edit()
                        .putString("bak_bridge", AuthPreferences.currentBridgeHttpUrl)
                        .putString("bak_hub", AuthPreferences.currentHubUrl)
                        .putString("bak_token", prefs.securityToken.first())
                        .putBoolean("bak_remote", AuthPreferences.currentRemoteMode)
                        .apply()
                }
                val bridgeUrl = "http://${pc.ip}:${pc.port}"
                val hubUrl = "http://${pc.ip}:${pc.hubPort}"
                prefs.saveAgyBridgeHttpUrl(bridgeUrl)
                prefs.saveAgyHubUrl(hubUrl)
                prefs.saveSecurityToken(pc.token)
                prefs.saveRemoteModeSync(true)
                prefs.saveRemoteTunnelSync(false)

                qrPrefs.edit()
                    .putString("pc_name", confirmedName)
                    .putString("pc_addr", "${pc.ip}:${pc.port}")
                    .putBoolean("using_pc", true)
                    .apply()
                pairedName = confirmedName
                pairedAddr = "${pc.ip}:${pc.port}"
                usingPc = true
                statusMsg = "Connected to $confirmedName ✓"
                Toast.makeText(context, "Connected to $confirmedName!", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                statusMsg = null
                errorMsg = "Could not connect to ${pc.ip}:${pc.port}. Make sure phone & PC are on the same Wi-Fi. (${err.message})"
            }
        }
    }

    fun switchBackToPhone() {
        scope.launch {
            val prefs = AuthPreferences(context.applicationContext)
            val bakBridge = qrPrefs.getString("bak_bridge", null).orEmpty()
            val bakHub = qrPrefs.getString("bak_hub", null).orEmpty()
            val bakToken = qrPrefs.getString("bak_token", null).orEmpty()
            val bakRemote = qrPrefs.getBoolean("bak_remote", false)
            if (bakBridge.isNotBlank()) prefs.saveAgyBridgeHttpUrl(bakBridge)
            if (bakHub.isNotBlank()) prefs.saveAgyHubUrl(bakHub)
            if (bakToken.isNotBlank()) prefs.saveSecurityToken(bakToken)
            prefs.saveRemoteModeSync(bakRemote)
            qrPrefs.edit().putBoolean("using_pc", false).apply()
            usingPc = false
            statusMsg = "Switched back to this phone's local workspace."
            errorMsg = null
        }
    }

    val qrScanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val text = result?.contents
        if (!text.isNullOrBlank()) applyQrResult(text)
    }

    fun launchCameraScan() {
        val opts = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            setPrompt("Scan the QR code shown in Nothing for Windows")
            setBeepEnabled(false)
            setOrientationLocked(false)
        }
        qrScanner.launch(opts)
    }

    val camPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCameraScan()
        else errorMsg = "Camera permission needed to scan QR code. You can also use 'From Screenshot'."
    }

    val pickScreenshot = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val decoded = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val bmp = BitmapFactory.decodeStream(stream) ?: return@runCatching null
                        val pixels = IntArray(bmp.width * bmp.height)
                        bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                        val src = RGBLuminanceSource(bmp.width, bmp.height, pixels)
                        QRCodeReader().decode(
                            BinaryBitmap(HybridBinarizer(src)),
                            mapOf(DecodeHintType.TRY_HARDER to true),
                        ).text
                    }
                }.getOrNull()
            }
            if (decoded != null) applyQrResult(decoded)
            else errorMsg = "No QR code found in the selected image."
        }
    }

    fun copy(label: String, value: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
    }

    ConnectionCard {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Outlined.QrCodeScanner, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text("Connect Windows (QR)", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(
                    if (usingPc && pairedName != null) "Connected to $pairedName ($pairedAddr)"
                    else "Scan the QR code on your PC — no typing needed",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        statusMsg?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
        errorMsg?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                enabled = !busy,
                onClick = {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
                    if (granted) launchCameraScan() else camPermission.launch(Manifest.permission.CAMERA)
                },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Outlined.QrCodeScanner, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Scan Windows QR")
            }
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    pickScreenshot.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
            ) {
                Icon(Icons.Outlined.PhotoLibrary, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Photo")
            }
        }

        if (usingPc) {
            OutlinedButton(
                onClick = ::switchBackToPhone,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Outlined.PhoneAndroid, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Switch Back to This Phone")
            }
        }

        TextButton(onClick = { showAdvanced = !showAdvanced }) {
            Text(if (showAdvanced) "Hide Manual / Advanced" else "Manual / Advanced (Share Phone with PC)")
        }

        AnimatedVisibility(visible = showAdvanced) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        if (state.running) "Sharing phone on Wi-Fi (${state.connectedClients} PC)"
                        else "Allow manual Username + Token connection",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = state.running,
                        onCheckedChange = { WindowsLinkServer.setEnabled(context, it) },
                    )
                }
                OutlinedTextField(
                    value = usernameInput,
                    onValueChange = {
                        usernameInput = it.take(32)
                        WindowsLinkServer.setUsername(context, usernameInput)
                    },
                    label = { Text("Username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("12-Char Token", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(state.token, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                        Row {
                            IconButton(onClick = { WindowsLinkServer.regenerateToken(context) }) {
                                Icon(Icons.Outlined.Refresh, contentDescription = "New token")
                            }
                            IconButton(onClick = { copy("Token", state.token) }) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy token")
                            }
                        }
                    }
                }
                SettingsDetailRow("Phone IP", state.lanIp.ifBlank { "Connect Wi-Fi" })
                SettingsDetailRow("Port", state.bridgePort.toString())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { WindowsLinkServer.refreshIp() }, modifier = Modifier.weight(1f)) {
                        Text("Refresh IP")
                    }
                    Button(
                        onClick = {
                            copy("Windows Link", "IP: ${state.lanIp}\nPort: ${state.bridgePort}\nUsername: ${state.username}\nToken: ${state.token}")
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Copy All")
                    }
                }
            }
        }
    }
}
