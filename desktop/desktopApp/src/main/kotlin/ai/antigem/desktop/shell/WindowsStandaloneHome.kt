package ai.antigem.desktop.shell

import ai.antigem.desktop.profile.ProfileId
import ai.antigem.desktop.setup.SetupItem
import ai.antigem.desktop.setup.ToolCategory
import ai.antigem.desktop.setup.WindowsSetupManager
import ai.antigem.desktop.transport.Availability
import ai.antigem.desktop.transport.HubMode
import ai.antigem.desktop.transport.LocalBridgeStatus
import ai.antigem.desktop.transport.WindowsLocalBridge
import ai.antigem.desktop.update.WindowsUpdater
import ai.antigem.domain.model.AgentKind
import ai.antigem.theme.AppColors
import ai.antigem.theme.ChatMono
import ai.antigem.ui.agents.AgentStatusDot
import ai.antigem.ui.components.AgentLogo
import ai.antigem.ui.components.uiSurfacePanel
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.io.File
import javax.imageio.ImageIO

@Composable
private fun HomePanel(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(Modifier.fillMaxWidth().uiSurfacePanel(shape, backdrop = null)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

private fun agentKindFor(id: String): AgentKind? = when (id) {
    "agy" -> AgentKind.AGY
    "codex" -> AgentKind.CODEX
    "claude" -> AgentKind.CLAUDE
    "opencode" -> AgentKind.OPENCODE
    "dsh" -> AgentKind.DSH
    else -> null
}

/**
 * Pure standalone Nothing for Windows home & first-launch setup experience.
 * Automatically starts the bundled local Windows Go bridge (PowerShell/CMD), scans local tools
 * and AI coding agents, offers 1-click installs, launches chats directly, and handles in-app updates.
 * Zero phone pairing or QR screens cluttering the desktop workspace.
 */
@Composable
internal fun WindowsStandaloneHome(
    controller: WorkspaceController,
    onOpenCodex: () -> Unit,
    onOpenSettings: () -> Unit,
    onQuit: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val ws by controller.state.collectAsState()
    val localBridge by WindowsLocalBridge.status.collectAsState()
    val setup by WindowsSetupManager.state.collectAsState()
    val update by WindowsUpdater.state.collectAsState()

    var showWizard by remember { mutableStateOf(!setup.setupCompleted) }
    var autoStarted by remember { mutableStateOf(false) }

    val heroBanner = remember {
        runCatching {
            WindowsStandaloneHome::class.java.getResourceAsStream("/nothing-about-banner.jpg")?.use {
                ImageIO.read(it)?.toPainter()
            }
        }.getOrNull()
    }
    val appIcon = remember {
        runCatching {
            WindowsStandaloneHome::class.java.getResourceAsStream("/nothing-icon.png")?.use {
                ImageIO.read(it)?.toPainter()
            }
        }.getOrNull()
    }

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
        WindowsUpdater.checkForUpdates(silent = true)
        launch { WindowsSetupManager.scan() }
        if (!autoStarted && !ws.attached && !ws.loading && WindowsLocalBridge.hasBundledBridge()) {
            autoStarted = true
            val res = WindowsLocalBridge.startLocal()
            if (res.running) attachLocal(res)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Flagship Nothing Obsidian Hero Banner (matches Android About look!)
        Box(
            Modifier
                .fillMaxWidth()
                .height(172.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF08080A))
                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(22.dp))
        ) {
            if (heroBanner != null) {
                Image(
                    painter = heroBanner,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0f to Color(0xF008080A),
                            0.60f to Color(0xB808080A),
                            1f to Color(0x2808080A),
                        )
                    )
            )
            Column(
                Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (appIcon != null) {
                        Image(
                            painter = appIcon,
                            contentDescription = "Nothing",
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(14.dp)),
                        )
                    }
                    Column {
                        Text(
                            "Nothing",
                            color = Color(0xFFF4F4F7),
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.4.sp,
                        )
                        Text(
                            "WINDOWS DESKTOP EDITION · ${localBridge.shellName.uppercase()}",
                            color = Color(0xFFFF4D4D),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.4.sp,
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.10f))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        Text(
                            "v${update.currentVersion}",
                            color = Color(0xFFF4F4F7),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AgentStatusDot(
                            colors = listOf(
                                when {
                                    ws.attached || localBridge.running -> AppColors.success
                                    localBridge.starting -> AppColors.warning
                                    else -> AppColors.textSecondary
                                }
                            ),
                            size = 8.dp,
                            pulsing = localBridge.starting,
                        )
                        Text(
                            when {
                                ws.attached -> "Local Engine Ready"
                                localBridge.running -> "Bridge Running"
                                localBridge.starting -> "Starting Engine…"
                                else -> "Ready to Start"
                            },
                            color = Color(0xFFE4E4EC),
                            fontSize = 12.5.sp,
                        )
                    }
                }
            }
        }

        // Quick Actions Bar
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { WindowsSetupManager.launchInShell() },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Outlined.Terminal, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Open ${localBridge.shellName}")
            }
            OutlinedButton(
                onClick = { WindowsSetupManager.openProjectsFolder() },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Outlined.FolderOpen, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Projects")
            }
            OutlinedButton(
                onClick = { showWizard = !showWizard },
            ) {
                Icon(Icons.Outlined.Build, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (showWizard) "Dashboard" else "Setup")
            }
            OutlinedButton(onClick = onOpenSettings) {
                Icon(Icons.Outlined.Settings, null, Modifier.size(18.dp))
            }
        }

        if (localBridge.error != null) {
            HomePanel {
                Text("Local engine notice", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
                Text(localBridge.error.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                Button(
                    enabled = !localBridge.starting,
                    onClick = {
                        scope.launch {
                            val res = WindowsLocalBridge.startLocal()
                            if (res.running) attachLocal(res)
                        }
                    },
                ) { Text("Start Local Engine") }
            }
        }

        if (showWizard) {
            // Android-style First-Launch Setup Wizard
            HomePanel {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Windows Environment Setup",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            "Install core tools & AI coding agents automatically right here — just like Nothing on Android.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(
                        enabled = !setup.scanning && setup.installingId == null,
                        onClick = { scope.launch { WindowsSetupManager.scan() } },
                    ) { Text(if (setup.scanning) "Scanning…" else "Rescan") }
                }

                if (setup.scanning || setup.installingId != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                setup.lastMessage?.let {
                    Text(it, color = AppColors.success, style = MaterialTheme.typography.bodySmall)
                }
                setup.lastError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }

                val coreMissing = setup.items.any { it.category == ToolCategory.CORE && !it.installed && it.installCmd != null }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (coreMissing) {
                        Button(
                            enabled = setup.installingId == null,
                            onClick = { scope.launch { WindowsSetupManager.installAllMissingCore() } },
                        ) { Text("Install All Core Tools") }
                    }
                    OutlinedButton(
                        enabled = setup.installingId == null,
                        onClick = {
                            WindowsSetupManager.markSetupCompleted(true)
                            showWizard = false
                        },
                    ) { Text("Continue to Workspace →") }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text("1. Core Windows Tools", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                setup.items.filter { it.category == ToolCategory.CORE }.forEach { item ->
                    SetupRow(
                        item = item,
                        installing = setup.installingId == item.id,
                        busy = setup.installingId != null,
                        onInstall = { scope.launch { WindowsSetupManager.install(item) } },
                        onLaunch = null,
                        onOpenChat = null,
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text("2. AI Coding Agents", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                setup.items.filter { it.category == ToolCategory.AGENT }.forEach { item ->
                    SetupRow(
                        item = item,
                        installing = setup.installingId == item.id,
                        busy = setup.installingId != null,
                        onInstall = { scope.launch { WindowsSetupManager.install(item) } },
                        onLaunch = item.launchCmd?.let { cmd -> { WindowsSetupManager.launchInShell(cmd) } },
                        onOpenChat = if (item.id == "codex" && ws.attached) onOpenCodex else null,
                    )
                }

                if (setup.logs.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Setup Output", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { WindowsSetupManager.clearLogs() }) { Text("Clear") }
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0A0A0E))
                            .padding(12.dp)
                    ) {
                        Text(
                            setup.logs.takeLast(14).joinToString("\n"),
                            fontFamily = ChatMono,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            color = Color(0xFFD8D8E4),
                        )
                    }
                }
            }
        } else {
            // Standalone AI Coding Providers Dashboard
            HomePanel {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "AI Coding Agents",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            "Launch any agent directly on this PC — zero pairing required.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(
                        enabled = !setup.scanning,
                        onClick = {
                            scope.launch { WindowsSetupManager.scan() }
                            if (ws.attached) controller.check(null)
                        },
                    ) { Text(if (setup.scanning) "Checking…" else "Refresh") }
                }
                if (setup.scanning || setup.installingId != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                setup.items.filter { it.category == ToolCategory.AGENT }.forEach { item ->
                    SetupRow(
                        item = item,
                        installing = setup.installingId == item.id,
                        busy = setup.installingId != null,
                        onInstall = { scope.launch { WindowsSetupManager.install(item) } },
                        onLaunch = item.launchCmd?.let { cmd -> { WindowsSetupManager.launchInShell(cmd) } },
                        onOpenChat = if (item.id == "codex" && ws.attached) onOpenCodex else null,
                    )
                }
            }

            // Projects Directory Card
            HomePanel {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Projects Workspace",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            setup.projectsDir,
                            fontFamily = ChatMono,
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(onClick = { WindowsSetupManager.openProjectsFolder() }) { Text("Open Folder") }
                }
                if (setup.projects.isEmpty()) {
                    Text(
                        "Create a project folder inside NothingProjects or click Open ${localBridge.shellName} to start building.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    setup.projects.take(8).forEach { dir: File ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { WindowsSetupManager.launchInShell(dir = dir) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(dir.name, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
                            Text("Open Shell", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            // Compact Core Environment Summary
            HomePanel {
                Text(
                    "Installed Tools",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                setup.items.filter { it.category == ToolCategory.CORE }.forEach { item ->
                    SetupRow(
                        item = item,
                        installing = setup.installingId == item.id,
                        busy = setup.installingId != null,
                        onInstall = { scope.launch { WindowsSetupManager.install(item) } },
                        onLaunch = null,
                        onOpenChat = null,
                    )
                }
            }
        }

        // Built-in Windows In-App Updater
        HomePanel {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Nothing Updates (v${update.currentVersion})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    update.message?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    update.error?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            if (update.downloading) {
                val pct = if (update.assetSize > 0) (update.downloadedBytes.toFloat() / update.assetSize).coerceIn(0f, 1f) else 0f
                val gotMb = String.format("%.1f", update.downloadedBytes / 1048576.0)
                val totMb = if (update.assetSize > 0) String.format("%.1f", update.assetSize / 1048576.0) else "?"
                Text(
                    "Downloading ${update.assetName.orEmpty()} — $gotMb / $totMb MB (${(pct * 100).toInt()}%)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    enabled = !update.checking && !update.downloading,
                    onClick = { scope.launch { WindowsUpdater.checkForUpdates(silent = false) } },
                ) { Text(if (update.checking) "Checking…" else "Check for Updates") }
                if (update.updateAvailable && update.downloadedFile == null && !update.downloading) {
                    Button(onClick = { scope.launch { WindowsUpdater.downloadUpdate() } }) {
                        Text("Download v${update.latestVersion}")
                    }
                }
                if (update.downloadedFile != null) {
                    Button(onClick = { WindowsUpdater.launchInstallerAndQuit(onQuit) }) {
                        Text("Install & Restart")
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupRow(
    item: SetupItem,
    installing: Boolean,
    busy: Boolean,
    onInstall: () -> Unit,
    onLaunch: (() -> Unit)?,
    onOpenChat: (() -> Unit)?,
) {
    val kind = agentKindFor(item.id)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (kind != null) {
            AgentLogo(kind, Modifier.size(24.dp), background = AppColors.card)
        } else {
            Icon(
                if (item.installed) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                null,
                Modifier.size(22.dp),
                tint = if (item.installed) AppColors.success else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.name, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                AgentStatusDot(
                    colors = listOf(
                        when {
                            installing -> AppColors.warning
                            item.installed -> AppColors.success
                            else -> AppColors.textSecondary.copy(alpha = 0.5f)
                        }
                    ),
                    size = 7.dp,
                    pulsing = installing,
                )
            }
            Text(
                when {
                    installing -> "Installing…"
                    item.installed && !item.version.isNullOrBlank() -> "Installed · ${item.version}"
                    item.installed -> "Installed & ready"
                    else -> item.subtitle
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (onOpenChat != null && item.installed) {
                Button(onClick = onOpenChat) { Text("Open Chat") }
            }
            if (item.installed && onLaunch != null) {
                OutlinedButton(onClick = onLaunch) { Text("Launch") }
            } else if (!item.installed && item.installCmd != null) {
                Button(enabled = !busy, onClick = onInstall) {
                    Text(if (installing) "Installing…" else item.installLabel)
                }
            } else if (!item.installed && item.docsUrl != null) {
                OutlinedButton(onClick = { WindowsSetupManager.openUrl(item.docsUrl) }) {
                    Text("Guide")
                }
            }
        }
    }
}
