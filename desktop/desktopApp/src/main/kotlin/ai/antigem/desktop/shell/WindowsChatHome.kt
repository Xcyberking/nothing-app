package ai.antigem.desktop.shell

import ai.antigem.desktop.auth.ProviderStatus
import ai.antigem.desktop.auth.WindowsProviderAuth
import ai.antigem.desktop.host.WindowsHostManager
import ai.antigem.desktop.profile.ProfileId
import ai.antigem.desktop.session.LocalChatMsg
import ai.antigem.desktop.session.WindowsChatEngine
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
import androidx.compose.ui.text.style.TextAlign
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

@Composable
private fun ProviderLogo(id: String, size: androidx.compose.ui.unit.Dp, bg: Color) {
    if (id == "kilo") {
        Box(
            Modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(Color(0xFF10B981).copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Bolt, null, tint = Color(0xFF10B981), modifier = Modifier.size(size * 0.72f))
        }
    } else {
        AgentLogo(kindForId(id), Modifier.size(size), background = bg)
    }
}

private fun brandTint(id: String): Color = when (id) {
    "claude" -> Color(0xFFD97757)
    "codex" -> Color(0xFF2563EB)
    "agy" -> Color(0xFF2563EB)
    "opencode" -> Color(0xFF27272A)
    "dsh" -> Color(0xFF3B82F6)
    else -> Color(0xFF2563EB)
}

private fun signInSubtitle(id: String): String = when (id) {
    "claude" -> "Use your Claude Pro or Max subscription, or an Anthropic Console account, to chat with Claude Code."
    "codex" -> "Sign in with your ChatGPT / OpenAI account, or add an OpenAI API key, to chat with Codex."
    "agy" -> "Sign in with your Google account to connect Antigravity and unlock Gemini models."
    "opencode" -> "Connect OpenRouter, OpenAI, Anthropic, or Gemini to chat with OpenCode."
    "dsh" -> "Add your DeepSeek, OpenAI, Anthropic, or Gemini API key to chat with DeepSeek Harness."
    else -> "Connect your account to start chatting."
}

private fun keyLabelFor(id: String): String = when (id) {
    "claude" -> "Anthropic API Key (sk-ant-…)"
    "codex" -> "OpenAI API Key (sk-…)"
    "agy" -> "Gemini API Key (AIza…)"
    "opencode" -> "OpenRouter API Key (sk-or-…)"
    "dsh" -> "DeepSeek API Key (sk-…)"
    else -> "API Key"
}

/**
 * Real phone-identical Nothing Chat Home for Windows:
 * - Zero fake local mode: every provider shows real Ready / Sign in required / Not installed status
 * - Exact centered Sign in / Install card matching Android Screenshot #2
 * - Floating 5-provider picker popup matching Android Screenshot #1
 * - Built-in API key dialog, OAuth login, MCP Servers access, /host, and /shell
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
    val auth by WindowsProviderAuth.state.collectAsState()
    val localBridge by WindowsLocalBridge.status.collectAsState()
    val ws by controller.state.collectAsState()

    var draft by remember { mutableStateOf("") }
    var showAgentPicker by remember { mutableStateOf(false) }
    var showPlusMenu by remember { mutableStateOf(false) }
    var showHostedSheet by remember { mutableStateOf(false) }
    var apiKeyDialogFor by remember { mutableStateOf<String?>(null) }
    var apiKeyInput by remember { mutableStateOf("") }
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

    suspend fun refreshAllStatuses() {
        WindowsSetupManager.scan()
        agyInfo = WindowsBridgeClient.fetchStatus()
        WindowsProviderAuth.refresh(agyInfo)
    }

    LaunchedEffect(Unit) {
        WindowsLocalBridge.loadConfig()
        launch {
            WindowsSetupManager.scan()
            WindowsProviderAuth.refresh(agyInfo)
        }
        if (!autoStarted && !ws.attached && !ws.loading && WindowsLocalBridge.hasBundledBridge()) {
            autoStarted = true
            val res = WindowsLocalBridge.startLocal()
            if (res.running) attachLocal(res)
            agyInfo = WindowsBridgeClient.fetchStatus()
            WindowsProviderAuth.refresh(agyInfo)
        } else if (localBridge.running) {
            agyInfo = WindowsBridgeClient.fetchStatus()
            WindowsProviderAuth.refresh(agyInfo)
        }
    }

    LaunchedEffect(setup.items, agyInfo) {
        WindowsProviderAuth.refresh(agyInfo)
    }

    LaunchedEffect(messages.size, messages.lastOrNull()?.text?.length) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    val activeStatus = if (activeAgentId == "kilo") ProviderStatus.READY else (auth.statuses[activeAgentId] ?: ProviderStatus.NOT_INSTALLED)
    val composerEnabled = activeStatus == ProviderStatus.READY || draft.trimStart().startsWith("/")

    fun sendCurrent() {
        val text = draft.trim()
        if (text.isEmpty() || chat.streaming) return
        if (!composerEnabled) {
            notice = "Please sign in or connect $activeAgentName first."
            return
        }
        draft = ""
        scope.launch { WindowsChatEngine.send(text) }
    }

    fun triggerSignIn(id: String) {
        when (id) {
            "agy" -> scope.launch {
                notice = "Starting Antigravity Google sign-in…"
                WindowsBridgeClient.startGoogleSignIn()
                    .onSuccess { notice = "Opened Google sign-in in your browser ✓" }
                    .onFailure { notice = it.message }
            }
            "claude" -> {
                notice = "Opened Claude Code sign-in in your shell. Complete login there, then click Refresh."
                WindowsSetupManager.launchInShell("claude auth login || claude")
            }
            "codex" -> {
                notice = "Opened Codex sign-in in your shell. Complete login there, then click Refresh."
                WindowsSetupManager.launchInShell("codex login || codex")
            }
            "opencode" -> {
                apiKeyInput = auth.keys.openrouterApiKey
                apiKeyDialogFor = "opencode"
            }
            "dsh" -> {
                apiKeyInput = auth.keys.deepseekApiKey
                apiKeyDialogFor = "dsh"
            }
        }
    }

    fun triggerInstall(id: String) {
        val item = setup.items.firstOrNull { it.id == id }
        if (item?.installCmd != null) {
            scope.launch {
                notice = "Installing ${item.name}…"
                WindowsSetupManager.install(item)
                refreshAllStatuses()
                notice = WindowsSetupManager.state.value.lastMessage ?: WindowsSetupManager.state.value.lastError
            }
        } else if (id == "agy") {
            scope.launch {
                WindowsBridgeClient.installAgyCli()
                    .onSuccess { notice = it }
                    .onFailure { notice = it.message }
                refreshAllStatuses()
            }
        } else {
            onOpenSettings(DesktopNavigationController.SETTINGS_AGENTS)
        }
    }

    val agentItems = remember(auth.statuses) {
        listOf("agy", "claude", "opencode", "codex", "dsh", "kilo").map { id ->
            val st = if (id == "kilo") ProviderStatus.READY else (auth.statuses[id] ?: ProviderStatus.NOT_INSTALLED)
            val label = when {
                id == "kilo" -> "Free · Ready"
                st == ProviderStatus.READY -> "Ready"
                st == ProviderStatus.SIGN_IN_REQUIRED -> "Sign in required"
                else -> "Not installed"
            }
            val dot = when (st) {
                ProviderStatus.READY -> AppColors.success
                ProviderStatus.SIGN_IN_REQUIRED -> Color(0xFF9333EA)
                ProviderStatus.NOT_INSTALLED -> AppColors.danger
            }
            Triple(id, WindowsChatEngine.agentName(id), label to dot)
        }
    }

    Box(Modifier.fillMaxSize().background(colors.background)) {
        Column(Modifier.fillMaxSize()) {
            // Center Area: Exact phone-style Sign in / Install card OR "What are we building?" OR live chat
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (messages.isNotEmpty()) {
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
                } else if (activeStatus != ProviderStatus.READY) {
                    // EXACT Android Screenshot #2 centered Sign-in / Install view!
                    val isMissing = activeStatus == ProviderStatus.NOT_INSTALLED
                    val dotColor = if (isMissing) AppColors.danger else Color(0xFF9333EA)
                    val accent = brandTint(activeAgentId)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.widthIn(max = 420.dp).padding(horizontal = 28.dp),
                    ) {
                        Box(contentAlignment = Alignment.BottomEnd) {
                            Box(
                                Modifier
                                    .size(84.dp)
                                    .clip(CircleShape)
                                    .background(accent.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                AgentLogo(kindForId(activeAgentId), Modifier.size(44.dp), background = Color.Transparent)
                            }
                            Box(
                                Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(colors.background)
                                    .padding(3.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                        }
                        Text(
                            if (isMissing) "Install $activeAgentName" else "Sign in to $activeAgentName",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.onBackground,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            if (isMissing)
                                "Install $activeAgentName CLI to connect your account and start chatting on Windows."
                            else signInSubtitle(activeAgentId),
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = colors.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(2.dp))
                        Button(
                            enabled = setup.installingId == null,
                            onClick = { if (isMissing) triggerInstall(activeAgentId) else triggerSignIn(activeAgentId) },
                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 28.dp, vertical = 12.dp),
                        ) {
                            Text(
                                when {
                                    setup.installingId == activeAgentId -> "Installing…"
                                    isMissing -> "Install"
                                    else -> "Sign in"
                                },
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!isMissing) {
                                TextButton(onClick = {
                                    apiKeyInput = when (activeAgentId) {
                                        "claude" -> auth.keys.anthropicApiKey
                                        "codex" -> auth.keys.openaiApiKey
                                        "agy" -> auth.keys.geminiApiKey
                                        "opencode" -> auth.keys.openrouterApiKey
                                        "dsh" -> auth.keys.deepseekApiKey
                                        else -> ""
                                    }
                                    apiKeyDialogFor = activeAgentId
                                }) { Text("Use API Key") }
                            }
                            TextButton(onClick = {
                                scope.launch {
                                    refreshAllStatuses()
                                    notice = "Status refreshed."
                                }
                            }) { Text("Refresh Status") }
                        }
                        if (setup.installingId == activeAgentId) {
                            LinearProgressIndicator(Modifier.width(200.dp))
                        }
                        notice?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = colors.primary, textAlign = TextAlign.Center)
                        }
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(24.dp),
                    ) {
                        Text(
                            "What are we building?",
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.5).sp,
                            color = colors.onBackground,
                        )
                        notice?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = colors.primary)
                        }
                    }
                }
            }

            // Floating Agent Picker Popup + Pill + Composer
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
                                                notice = null
                                                if (id == "codex" && ws.attached && statusText == "Ready") {
                                                    onOpenCodex()
                                                }
                                            }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        ProviderLogo(id, 24.dp, colors.surfaceContainerHigh)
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
                                    "Switch providers anytime · Configure MCP in Settings",
                                    fontSize = 11.sp,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }

                    // Agent Pill Selector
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
                            ProviderLogo(activeAgentId, 18.dp, colors.surfaceContainer)
                            Text(activeAgentName, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = colors.onSurface)
                            Icon(Icons.Default.KeyboardArrowDown, null, modifier = Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                        }
                    }

                    // Rounded Bottom Composer Box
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
                                        if (activeStatus == ProviderStatus.READY)
                                            "Reply to $activeAgentName… (or /host, /shell, /help)"
                                        else
                                            "Sign in to $activeAgentName first… (or use /host, /shell)",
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
                                            text = { Text("MCP Servers") },
                                            leadingIcon = { Icon(Icons.Outlined.Extension, null) },
                                            onClick = {
                                                showPlusMenu = false
                                                onOpenSettings(DesktopNavigationController.SETTINGS_MCP)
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
                                        enabled = draft.isNotBlank() && composerEnabled,
                                        onClick = ::sendCurrent,
                                        modifier = Modifier.size(36.dp).clip(CircleShape)
                                            .background(if (draft.isNotBlank() && composerEnabled) colors.primary else colors.surfaceContainerHighest),
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.Send,
                                            "Send",
                                            tint = if (draft.isNotBlank() && composerEnabled) colors.onPrimary else colors.onSurfaceVariant,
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

    // Real API Key Dialog
    apiKeyDialogFor?.let { pid ->
        AlertDialog(
            onDismissRequest = { apiKeyDialogFor = null },
            title = { Text("Connect ${WindowsChatEngine.agentName(pid)}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Paste your real API key below. It is saved locally in %LOCALAPPDATA%\\Nothing\\provider-keys.json.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it.trim() },
                        label = { Text(keyLabelFor(pid)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = apiKeyInput.isNotBlank(),
                    onClick = {
                        WindowsProviderAuth.setKeyForProvider(pid, apiKeyInput)
                        WindowsProviderAuth.refresh(agyInfo)
                        apiKeyDialogFor = null
                        notice = "${WindowsChatEngine.agentName(pid)} connected ✓"
                    },
                ) { Text("Connect") }
            },
            dismissButton = {
                TextButton(onClick = { apiKeyDialogFor = null }) { Text("Cancel") }
            },
        )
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
