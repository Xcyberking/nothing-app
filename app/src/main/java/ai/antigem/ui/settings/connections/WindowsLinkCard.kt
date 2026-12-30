package ai.antigem.ui.settings.connections

import ai.antigem.data.pc.WindowsLinkServer
import ai.antigem.ui.settings.components.SettingsDetailRow
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun WindowsLinkCard() {
    val context = LocalContext.current
    val state by WindowsLinkServer.state.collectAsState()
    var usernameInput by remember { mutableStateOf(state.username) }

    LaunchedEffect(Unit) {
        val loaded = WindowsLinkServer.load(context)
        usernameInput = loaded.username
        if (loaded.enabled && !loaded.running) WindowsLinkServer.start(context)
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
            Icon(Icons.Outlined.Computer, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text("Windows Link (Username + Token)", fontWeight = FontWeight.SemiBold, fontSize = 15.5.sp)
                Text(
                    if (state.running) "Listening on Wi-Fi · ${state.connectedClients} PC connected"
                    else "Share this phone's chats, agents & projects with Nothing for Windows",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = state.running,
                onCheckedChange = { WindowsLinkServer.setEnabled(context, it) },
            )
        }

        state.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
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
                    Text("12-Character Token", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        state.token,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        letterSpacing = 1.2.sp,
                    )
                }
                Row {
                    IconButton(onClick = { WindowsLinkServer.regenerateToken(context) }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Generate new token")
                    }
                    IconButton(onClick = { copy("Token", state.token) }) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy token")
                    }
                }
            }
        }

        val ipDisplay = state.lanIp.ifBlank { "Connect Wi-Fi or Hotspot" }
        SettingsDetailRow("Phone IP", ipDisplay)
        SettingsDetailRow("Bridge Port", state.bridgePort.toString())
        SettingsDetailRow("Username", state.username)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { WindowsLinkServer.refreshIp() },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Refresh IP")
            }
            Button(
                onClick = {
                    val info = "IP: ${state.lanIp}\nPort: ${state.bridgePort}\nUsername: ${state.username}\nToken: ${state.token}"
                    copy("Windows Link details", info)
                },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Copy All")
            }
        }

        Text(
            "In Nothing for Windows → Android Phone, enter this Phone IP, Port, Username, and 12-character Token (keep both devices on the same Wi-Fi or hotspot).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
