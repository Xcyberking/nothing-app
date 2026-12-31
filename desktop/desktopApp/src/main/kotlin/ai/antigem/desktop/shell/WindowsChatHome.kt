package ai.antigem.desktop.shell

import ai.antigem.desktop.host.WindowsHostManager
import ai.antigem.desktop.profile.ProfileId
import ai.antigem.desktop.session.LocalChatMsg
import ai.antigem.desktop.session.WindowsChatEngine
import ai.antigem.desktop.setup.ToolCategory
import ai.antigem.desktop.setup.WindowsSetupManager
import ai.antigem.desktop.transport.BridgeStatusInfo
import ai.antigem.desktop.transport.HubMode
import ai.antigem.desktop.transport.LocalBridgeStatus
import ai.antigem.desktop.transport.WindowsBridgeClient
import ai.antigem.desktop.transport.WindowsLocalBridge
import ai.antigem.domain.model.AgentKind
import ai.antigem.theme.AppColors
import ai.antigem.theme.ChatMono
import ai.antigem.ui.components.AgentLogo
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.io.File

private fun kindForId(id: String): AgentKind = when (id) {
    "agy" -> AgentKind.AGY
    "claude" -> AgentKind.CLAUDE
    "opencode" -> AgentKind.OPENCODE
    "codex" -> AgentKind.CODEX
    "dsh" -> AgentKind.DSH
    else -> AgentKind.AGY
}

/**
 * Phone-identical Nothing Chat Home for Windows:
 * - Centered "What are we building?" empty state
 * - Floating Agent Picker pill & rounded popup with all 5 providers & live status dots
 * - Rounded bottom composer with +, tune, model pill, shell launcher, and send/stop
 * - Real streaming CLI chat, built-in `/host` server hosting in PowerShell/CMD, and `/shell`
 */
@Composable
internal fun WindowsChatHome(
    controller: WorkspaceController,
    onOpenCodex: () -> Unit,
    onOpenSettings: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val chat by WindowsChatEngine.state.collectAsState()
    val setup by WindowsSetupManager.state.collectAsState()
    val localBridge by WindowsLocalBridge.status.collectAsState()
    val ws by controller.state.collectAsState()

    var draft by remember { mutableStateOf("") }
    var showAgentPicker by remember { mutableStateOf(false) }
    var showPlusMenu by remember { mutableStateOf(false) }
    var showHostedSheet by remember { mutableStateOf(false) }
    var agyInfo by remember { mutableStateOf(BridgeStatusInfo()) }
    var notice by remember { mutableStateOf<String?>(null) }
    var autoStarted by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val activeThread = chat.activeThread
    val messages = activeThread?.messages.orEmpty()
    val activeAgentId = chat.selectedAgentId
    val activeAgentName = WindowsChatEngine.agentName(activeAgentId)
    val activeProjectName = File(chat.selectedProjectDir).name.ifBlank { "NothingProjects" }

    fun attachLocal(res: LocalBridgeStatus) {
        controller.attach(
            AttachTarget.Local(
                profile = ProfileId.new(),
                bridge = res.bridgePort,
                hub = res.hubPort,
                create = true,
                mode = HubMode.HTTP2,
                host = "127.0.0.1",
            ),
            res.token.toByteArray(Charsets.US_ASCII),
        )
    }

    LaunchedEffect(Unit) {
        WindowsLocalBridge.loadConfig()
        launch { WindowsSetupManager.scan() }
        if (!autoStarted && !ws.attached && !ws.loading && WindowsLocalBridge.hasBundledBridge()) {
            autoStarted = true
            val res = WindowsLocalBridge.startLocal()
            if (res.running) attachLocal(res)
            agyInfo = WindowsBridgeClient.fetchStatus()
        } else if (localBridge.running) {
            agyInfo = WindowsBridgeClient.fetchStatus()
        }
    }

    LaunchedEffect(messages.size, messages.lastOrNull()?.text?.length) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    fun sendCurrent() {
        val text = draft.trim()
        if (text.isEmpty() || chat.streaming) return
        if (text.equals("/host", ignoreCase = true) || text.startsWith("/host ", ignoreCase = true)) {
            draft = ""
            scope.launch { WindowsChatEngine.send(text) }
            return
        }
        draft = ""
        scope.launch { WindowsChatEngine.send(text) }
    }

    val agentItems = remember(setup.items, agyInfo) {
        listOf("agy", "claude", "opencode", "codex", "dsh").map { id ->
            val found = setup.items.firstOrNull { it.id == id }
            val installed = if (id == "agy") (found?.installed == true || agyInfo.agyInstalled) else (found?.installed == true)
            val statusLabel = when {
                !installed -> "Not installed"
                id == "agy" && !agyInfo.signedIn && agyInfo.online -> "Sign in required"
                else -> "Ready"
            }
            val dotColor = when (statusLabel) {
                "Ready" -> AppColors.success
                "Sign in required" -> Color(0xFF9333EA)
                else -> AppColors.danger
            }
            Triple(id, WindowsChatEngine.agentName(id), statusLabel to dotColor)
        }
    }

    val currentAgentStatus = agentItems.firstOrNull { it.first == activeAgentId }?.third?.first ?: "Not installed"

    Box(Modifier.fillMaxSize().background(colors.background)) {
        Column(Modifier.fillMaxSize()) {
            // Center Area: Phone-identical "What are we building?" or live chat feed
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (messages.isEmpty()) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(24.dp),
                    ) {
                        Text(
                            "What are we building?",
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.5).sp,
                            color = colors.onBackground,
                        )
                        if (currentAgentStatus != "Ready") {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = colors.surfaceContainer,
                                modifier = Modifier.border(1.dp, colors.outlineVariant, RoundedCornerShape(999.dp)),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        "$activeAgentName · $currentAgentStatus",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant,
                                    )
                                    TextButton(
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        onClick = {
                                            if (currentAgentStatus == "Sign in required") {
                                                scope.launch {
                                                    notice = "Starting Google sign-in…"
                                                    WindowsBridgeClient.startGoogleSignIn()
                                                        .onSuccess { notice = "Opened Google sign-in in browser ✓" }
                                                        .onFailure { notice = it.message }
                                                }
                                            } else {
                                                val item = setup.items.firstOrNull { it.id == activeAgentId }
                                                if (item?.installCmd != null) {
                                                    scope.launch {
                                                        notice = "Installing ${item.name}…"
                                                        WindowsSetupManager.install(item)
                                                        notice = WindowsSetupManager.state.value.lastMessage
                                                            ?: WindowsSetupManager.state.value.lastError
                                                    }
                                                } else {
                                                    onOpenSettings(DesktopNavigationController.SETTINGS_ANTIGRAVITY)
                                                }
                                            }
                                        },
                                    ) {
                                        Text(
                                            if (currentAgentStatus == "Sign in required") "Sign In" else "Install",
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                        notice?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = colors.primary)
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(messages, key = { it.id }) { msg ->
                            ChatBubbleRow(msg)
                        }
                    }
                }
            }

            // Floating Agent Picker Popup (mirrors Android Screenshot 3!)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(horizontal = 20.dp),
                ) {
                    AnimatedVisibility(visible = showAgentPicker) {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = colors.surfaceContainerHigh,
                            shadowElevation = 10.dp,
                            modifier = Modifier
                                .padding(bottom = 10.dp)
                                .widthIn(min = 280.dp, max = 330.dp)
                                .border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(24.dp)),
                        ) {
                            Column(Modifier.padding(vertical = 8.dp)) {
                                agentItems.forEach { (id, name, statusPair) ->
                                    val (statusText, dotColor) = statusPair
                                    val selected = id == activeAgentId
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 8.dp, vertical = 2.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(if (selected) colors.primaryContainer.copy(alpha = 0.45f) else Color.Transparent)
                                            .clickable {
                                                WindowsChatEngine.selectAgent(id)
                                                showAgentPicker = false
                                                if (id == "codex" && ws.attached && statusText == "Ready") {
                                                    onOpenCodex()
                                                }
                                            }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        AgentLogo(kindForId(id), Modifier.size(24.dp), background = colors.surfaceContainerHigh)
                                        Column(Modifier.weight(1f)) {
                                            Text(name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = colors.onSurface)
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                                                Text(statusText, fontSize = 12.sp, color = colors.onSurfaceVariant)
                                            }
                                        }
                                        if (selected) Icon(Icons.Default.Check, null, tint = colors.primary, modifier = Modifier.size(18.dp))
                                    }
                                }
                                HorizontalDivider(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), color = colors.outlineVariant.copy(alpha = 0.5f))
                                Text(
                                    "Tap any provider to switch · Install in Settings → Agents",
                                    fontSize = 11.sp,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }

                    // Agent Pill Selector (mirrors Android Screenshot 2!)
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = colors.surfaceContainer,
                        shadowElevation = 2.dp,
                        modifier = Modifier
                            .padding(bottom = 12.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .border(1.dp, colors.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(999.dp))
                            .clickable { showAgentPicker = !showAgentPicker },
                    ) {
                        Row(
                            Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AgentLogo(kindForId(activeAgentId), Modifier.size(18.dp), background = colors.surfaceContainer)
                            Text(activeAgentName, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = colors.onSurface)
                            Icon(Icons.Default.KeyboardArrowDown, null, modifier = Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                        }
                    }

                    // Rounded Bottom Composer Box (mirrors Android Screenshot 2!)
                    Surface(
                        shape = RoundedCornerShape(26.dp),
                        color = colors.surfaceContainer,
                        shadowElevation = 3.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 18.dp)
                            .border(1.dp, colors.outlineVariant.copy(alpha = 0.65f), RoundedCornerShape(26.dp)),
                    ) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Box(Modifier.fillMaxWidth().heightIn(min = 38.dp, max = 140.dp)) {
                                if (draft.isEmpty()) {
                                    Text(
                                        "Reply to $activeAgentName… (or /host, /shell, /help)",
                                        color = colors.onSurfaceVariant.copy(alpha = 0.75f),
                                        fontSize = 15.sp,
                                    )
                                }
                                BasicTextField(
                                    value = draft,
                                    onValueChange = { draft = it },
                                    textStyle = TextStyle(color = colors.onSurface, fontSize = 15.sp, lineHeight = 22.sp),
                                    cursorBrush = SolidColor(colors.primary),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onPreviewKeyEvent { ev ->
                                            if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter && !ev.isShiftPressed) {
                                                sendCurrent()
                                                true
                                            } else false
                                        },
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Box {
                                    IconButton(onClick = { showPlusMenu = true }, modifier = Modifier.size(34.dp)) {
                                        Icon(Icons.Default.Add, "Actions", tint = colors.onSurface)
                                    }
                                    DropdownMenu(expanded = showPlusMenu, onDismissRequest = { showPlusMenu = false }) {
                                        DropdownMenuItem(
                                            text = { Text("Host Current Project (/host)") },
                                            leadingIcon = { Icon(Icons.Outlined.Public, null) },
                                            onClick = {
                                                showPlusMenu = false
                                                scope.launch { WindowsChatEngine.send("/host") }
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Open ${localBridge.shellName}") },
                                            leadingIcon = { Icon(Icons.Outlined.Terminal, null) },
                                            onClick = {
                                                showPlusMenu = false
                                                WindowsSetupManager.launchInShell(dir = File(chat.selectedProjectDir))
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Open Projects Folder") },
                                            leadingIcon = { Icon(Icons.Outlined.FolderOpen, null) },
                                            onClick = {
                                                showPlusMenu = false
                                                WindowsSetupManager.openProjectsFolder(File(chat.selectedProjectDir))
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Hosted Apps") },
                                            leadingIcon = { Icon(Icons.Outlined.Dns, null) },
                                            onClick = {
                                                showPlusMenu = false
                                                showHostedSheet = true
                                            },
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { onOpenSettings(DesktopNavigationController.SETTINGS_MAIN) },
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(Icons.Outlined.Tune, "Settings", tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
                                }
                                Text(
                                    activeProjectName,
                                    fontSize = 12.5.sp,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 6.dp).weight(1f),
                                )
                                IconButton(
                                    onClick = { WindowsSetupManager.launchInShell(dir = File(chat.selectedProjectDir)) },
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(Icons.Outlined.Terminal, "Open Shell", tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
                                }
                                if (chat.streaming) {
                                    IconButton(
                                        onClick = { WindowsChatEngine.stop() },
                                        modifier = Modifier.size(36.dp).clip(CircleShape).background(AppColors.danger),
                                    ) {
                                        Icon(Icons.Default.Stop, "Stop", tint = Color.White, modifier = Modifier.size(18.dp))
                                    }
                                } else {
                                    IconButton(
                                        enabled = draft.isNotBlank(),
                                        onClick = ::sendCurrent,
                                        modifier = Modifier.size(36.dp).clip(CircleShape)
                                            .background(if (draft.isNotBlank()) colors.primary else colors.surfaceContainerHighest),
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.Send,
                                            "Send",
                                            tint = if (draft.isNotBlank()) colors.onPrimary else colors.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showHostedSheet) {
        AlertDialog(
            onDismissRequest = { showHostedSheet = false },
            title = { Text("Hosted Apps (/host)") },
            text = { DesktopHostedAppsContent() },
            confirmButton = { TextButton(onClick = { showHostedSheet = false }) { Text("Done") } },
        )
    }
}

@Composable
private fun ChatBubbleRow(msg: LocalChatMsg) {
    val colors = MaterialTheme.colorScheme
    val isUser = msg.role == "user"
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (isUser) colors.primaryContainer else colors.surfaceContainer,
            modifier = Modifier.widthIn(max = 680.dp),
        ) {
            Text(
                msg.text,
                fontFamily = if (isUser) androidx.compose.ui.text.font.FontFamily.Default else ChatMono,
                fontSize = if (isUser) 14.5.sp else 13.sp,
                lineHeight = 20.sp,
                color = if (isUser) colors.onPrimaryContainer else colors.onSurface,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
internal fun DesktopHostedAppsContent() {
    val hosted by WindowsHostManager.apps.collectAsState()
    val scope = rememberCoroutineScope()
    val chat by WindowsChatEngine.state.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                scope.launch { WindowsHostManager.hostDirectory(File(chat.selectedProjectDir)) }
            }) { Text("Host Active Project") }
        }
        if (hosted.isEmpty()) {
            Text(
                "No hosted servers running yet. Type /host in chat or tap Host Active Project to start HTML, Node/Vite, Python Flask/FastAPI, or bot apps right in your Windows shell.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            hosted.forEach { app ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${app.name} · ${app.kind}", fontWeight = FontWeight.SemiBold)
                        Text(
                            (if (app.running) "● Running (PID ${app.pid})" else "● Stopped") +
                                (app.localUrl?.let { " · $it" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (app.running) AppColors.success else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (app.localUrl != null && app.running) {
                                OutlinedButton(onClick = { WindowsHostManager.openUrl(app.localUrl) }) { Text("Open Browser") }
                            }
                            if (app.running) {
                                OutlinedButton(onClick = { WindowsHostManager.stop(app.id) }) { Text("Stop") }
                            }
                        }
                    }
                }
            }
        }
    }
}
