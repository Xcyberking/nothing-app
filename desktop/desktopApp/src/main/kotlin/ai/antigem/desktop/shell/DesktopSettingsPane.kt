package ai.antigem.desktop.shell

import ai.antigem.data.agent.codex.CodexPolicy
import ai.antigem.desktop.auth.ProviderStatus
import ai.antigem.desktop.auth.WindowsProviderAuth
import ai.antigem.desktop.profile.DesktopAppearancePrefs
import ai.antigem.desktop.profile.DesktopThemeMode
import ai.antigem.desktop.profile.EndpointId
import ai.antigem.desktop.profile.Preferences
import ai.antigem.desktop.profile.ProfileRef
import ai.antigem.desktop.setup.ToolCategory
import ai.antigem.desktop.setup.WindowsSetupManager
import ai.antigem.desktop.transport.BridgeStatusInfo
import ai.antigem.desktop.transport.WindowsBridgeClient
import ai.antigem.desktop.transport.WindowsLocalBridge
import ai.antigem.desktop.update.WindowsUpdater
import ai.antigem.domain.model.AgentKind
import ai.antigem.i18n.L
import ai.antigem.theme.Accent
import ai.antigem.theme.AppColors
import ai.antigem.theme.ChatMono
import ai.antigem.theme.ChatType
import ai.antigem.theme.EtaSurface
import ai.antigem.theme.LocalBaseScheme
import ai.antigem.theme.Palette
import ai.antigem.ui.components.AgentLogo
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.awt.Component
import javax.imageio.ImageIO
import kotlin.math.roundToInt

/**
 * Desktop Settings destination rendered inside [DesktopNavigationController]'s caller stack.
 *
 * Follows the shared Settings design rules: grouped cards, plain 24 dp outline icons with no colored tile,
 * and title-only navigation links with a mirrored chevron. Returns to the exact caller via [onBack].
 */
@Composable
internal fun DesktopSettingsPane(
    section: String,
    visitId: Long,
    parent: Component?,
    workspace: WorkspaceController,
    preferences: Preferences,
    restored: Placement,
    appearance: DesktopAppearancePrefs,
    onAppearanceChange: (DesktopAppearancePrefs) -> Unit,
    onSelectProfile: (ProfileRef, EndpointId) -> Unit,
    onNavigateSection: (String) -> Unit,
    onBack: (Long) -> Unit,
    onDone: (Long) -> Unit = onBack,
    modifier: Modifier = Modifier,
) {
    EtaSurface(LocalBaseScheme.current) {
        val colors = MaterialTheme.colorScheme
        val title = when (section) {
            DesktopNavigationController.SETTINGS_APPEARANCE -> L.desktopNav.settingsAppearance
            DesktopNavigationController.SETTINGS_AGENTS -> "AI Agents & Providers"
            DesktopNavigationController.SETTINGS_ANTIGRAVITY -> "Antigravity"
            DesktopNavigationController.SETTINGS_CODEX -> L.desktopNav.settingsCodex
            DesktopNavigationController.SETTINGS_MCP -> "MCP Servers"
            DesktopNavigationController.SETTINGS_HOSTED -> "Hosted Servers (/host)"
            DesktopNavigationController.SETTINGS_TERMINAL -> "Terminal & Shell"
            DesktopNavigationController.SETTINGS_PROJECTS -> "Projects & Workspace"
            DesktopNavigationController.SETTINGS_SYSTEM -> "Environment & Tools"
            DesktopNavigationController.SETTINGS_LANGUAGE -> "Language"
            DesktopNavigationController.SETTINGS_UPDATES -> "Updates"
            DesktopNavigationController.SETTINGS_ABOUT -> "About Nothing"
            else -> "Settings"
        }

        Column(
            modifier
                .fillMaxSize()
                .testTag("desktop-settings-pane-$section")
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                        onBack(visitId)
                        true
                    } else false
                }
        ) {
            Row(
                Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(
                    onClick = { onBack(visitId) },
                    modifier = Modifier.testTag("settings-back-button"),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = L.desktopNav.back,
                        tint = colors.onSurface,
                    )
                }
                Text(
                    title,
                    style = ChatType.title,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { onDone(visitId) },
                    modifier = Modifier.testTag("settings-done-button"),
                ) {
                    Text(L.desktopNav.done)
                }
            }
            HorizontalDivider(color = colors.outlineVariant)

            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    when (section) {
                        DesktopNavigationController.SETTINGS_MAIN -> {
                            SettingsCard {
                                SettingsLinkRow(Icons.Outlined.AutoAwesome, "Antigravity (Account, Models & CLI)", "settings-link-agy") {
                                    onNavigateSection(DesktopNavigationController.SETTINGS_ANTIGRAVITY)
                                }
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                                SettingsLinkRow(Icons.Outlined.SmartToy, "AI Agents & Providers (All 5)", "settings-link-agents") {
                                    onNavigateSection(DesktopNavigationController.SETTINGS_AGENTS)
                                }
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                                SettingsLinkRow(Icons.Outlined.Code, "Codex Settings", "settings-link-codex") {
                                    onNavigateSection(DesktopNavigationController.SETTINGS_CODEX)
                                }
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                                SettingsLinkRow(Icons.Outlined.Extension, "MCP Servers", "settings-link-mcp") {
                                    onNavigateSection(DesktopNavigationController.SETTINGS_MCP)
                                }
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                                SettingsLinkRow(Icons.Outlined.Public, "Hosted Servers (/host)", "settings-link-hosted") {
                                    onNavigateSection(DesktopNavigationController.SETTINGS_HOSTED)
                                }
                            }
                            SettingsCard {
                                SettingsLinkRow(Icons.Outlined.Palette, L.desktopNav.settingsAppearance, "settings-link-appearance") {
                                    onNavigateSection(DesktopNavigationController.SETTINGS_APPEARANCE)
                                }
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                                SettingsLinkRow(Icons.Outlined.Terminal, "Terminal & Shell (PowerShell / CMD)", "settings-link-terminal") {
                                    onNavigateSection(DesktopNavigationController.SETTINGS_TERMINAL)
                                }
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                                SettingsLinkRow(Icons.Outlined.FolderOpen, "Projects & Workspace", "settings-link-projects") {
                                    onNavigateSection(DesktopNavigationController.SETTINGS_PROJECTS)
                                }
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                                SettingsLinkRow(Icons.Outlined.Build, "Environment & Core Tools", "settings-link-system") {
                                    onNavigateSection(DesktopNavigationController.SETTINGS_SYSTEM)
                                }
                            }
                            SettingsCard {
                                SettingsLinkRow(Icons.Outlined.Language, "Language", "settings-link-language") {
                                    onNavigateSection(DesktopNavigationController.SETTINGS_LANGUAGE)
                                }
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                                SettingsLinkRow(Icons.Outlined.SystemUpdateAlt, "Updates", "settings-link-updates") {
                                    onNavigateSection(DesktopNavigationController.SETTINGS_UPDATES)
                                }
                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                                SettingsLinkRow(Icons.Outlined.Info, "About Nothing", "settings-link-about") {
                                    onNavigateSection(DesktopNavigationController.SETTINGS_ABOUT)
                                }
                            }
                        }

                        DesktopNavigationController.SETTINGS_APPEARANCE -> {
                            DesktopAppearanceSettingsContent(appearance, onAppearanceChange)
                        }

                        DesktopNavigationController.SETTINGS_ANTIGRAVITY -> {
                            DesktopAntigravitySettingsContent()
                        }

                        DesktopNavigationController.SETTINGS_AGENTS -> {
                            DesktopAgentsSettingsContent(workspace)
                        }

                        DesktopNavigationController.SETTINGS_TERMINAL -> {
                            DesktopTerminalSettingsContent()
                        }

                        DesktopNavigationController.SETTINGS_PROJECTS -> {
                            DesktopProjectsSettingsContent()
                        }

                        DesktopNavigationController.SETTINGS_SYSTEM -> {
                            DesktopSystemToolsContent()
                        }

                        DesktopNavigationController.SETTINGS_LANGUAGE -> {
                            DesktopLanguageSettingsContent()
                        }

                        DesktopNavigationController.SETTINGS_UPDATES -> {
                            DesktopUpdatesSettingsContent()
                        }

                        DesktopNavigationController.SETTINGS_ABOUT -> {
                            DesktopAboutSettingsContent()
                        }

                        DesktopNavigationController.SETTINGS_CODEX -> {
                            DesktopCodexSettingsContent(workspace)
                        }

                        DesktopNavigationController.SETTINGS_MCP -> {
                            DesktopMcpSettingsContent()
                        }

                        DesktopNavigationController.SETTINGS_HOSTED -> {
                            SettingsCard {
                                Box(Modifier.padding(16.dp)) {
                                    DesktopHostedAppsContent()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}


@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
private fun SettingsLinkRow(
    icon: ImageVector,
    title: String,
    tag: String,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = colors.onSurfaceVariant)
        Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface, modifier = Modifier.weight(1f))
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun DesktopAppearanceSettingsContent(
    appearance: DesktopAppearancePrefs,
    onChange: (DesktopAppearancePrefs) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    SettingsCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(L.settings.eta.colors, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(DesktopThemeMode.SYSTEM, DesktopThemeMode.LIGHT, DesktopThemeMode.DARK).forEach { mode ->
                    FilterChip(
                        selected = appearance.themeMode == mode,
                        onClick = { onChange(appearance.copy(themeMode = mode)) },
                        modifier = Modifier.testTag("settings-theme-mode-$mode"),
                        label = {
                            Text(
                                when (mode) {
                                    DesktopThemeMode.SYSTEM -> L.settings.eta.system
                                    DesktopThemeMode.LIGHT -> L.settings.themeQuick.light
                                    else -> L.settings.themeQuick.dark
                                }
                            )
                        },
                    )
                }
            }
            SettingsSwitchRow(L.settings.eta.monet, appearance.monet, tag = "settings-monet-switch") { onChange(appearance.copy(monet = it)) }
            if (appearance.monet) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(Palette.TONAL_SPOT, Palette.VIBRANT, Palette.EXPRESSIVE, Palette.NEUTRAL).forEach { palette ->
                        FilterChip(
                            selected = appearance.palette.equals(palette.name, ignoreCase = true),
                            onClick = { onChange(appearance.copy(palette = palette.name.lowercase())) },
                            label = { Text(palette.name.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase)) },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(Accent.BLUE, Accent.TEAL, Accent.GREEN, Accent.ORANGE, Accent.PURPLE).forEach { accent ->
                        FilterChip(
                            selected = appearance.accent.equals(accent.name, ignoreCase = true),
                            onClick = { onChange(appearance.copy(accent = accent.name.lowercase())) },
                            label = { Text(accent.name.lowercase().replaceFirstChar(Char::uppercase)) },
                        )
                    }
                }
                SettingsSwitchRow(L.settings.eta.black, appearance.pureBlack) {
                    onChange(appearance.copy(pureBlack = it))
                }
            }
            SettingsSwitchRow(L.settings.eta.effects, appearance.blurEffects) {
                onChange(appearance.copy(blurEffects = it))
            }
            SettingsSwitchRow(L.pets.packs.motion, appearance.reducedMotion) {
                onChange(appearance.copy(reducedMotion = it))
            }
        }
    }

    SettingsCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "${L.settings.dialog.appTextSize}: ${(appearance.appFontScale * 100).roundToInt()}%",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurface,
            )
            Slider(
                value = appearance.appFontScale,
                onValueChange = { onChange(appearance.copy(appFontScale = it)) },
                valueRange = 0.85f..1.40f,
            )
            Text(
                "${L.settings.dialog.chatTextSize}: ${(appearance.chatFontScale * 100).roundToInt()}%",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurface,
            )
            Slider(
                value = appearance.chatFontScale,
                onValueChange = { onChange(appearance.copy(chatFontScale = it)) },
                valueRange = 0.85f..1.50f,
            )
        }
    }
}


@Composable
private fun SettingsSwitchRow(
    label: String,
    checked: Boolean,
    tag: String? = null,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = if (tag != null) Modifier.testTag(tag) else Modifier,
        )
    }
}

@Composable
private fun DesktopCodexSettingsContent(workspace: WorkspaceController) {
    val codex = workspace.codex
    val snap by codex.state.collectAsState()
    val colors = MaterialTheme.colorScheme
    SettingsCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(L.common.codex, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                snap.codexState.label + (snap.account?.email?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            if (snap.sessionReady) {
                Text(L.desktopCodex.approvals, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CodexPolicy.MODES.forEach { mode ->
                        FilterChip(
                            selected = snap.permissionMode == mode,
                            onClick = { codex.setPermissionMode(mode) },
                            label = { Text(mode) },
                        )
                    }
                }
                SettingsSwitchRow(L.desktopCodex.planMode, snap.planMode) { codex.setPlanMode(it) }
                OutlinedButton(onClick = codex::retryConnections) { Text(L.desktopCodex.refresh) }
            } else {
                Text(L.desktopNav.attachToBrowse, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DesktopAntigravitySettingsContent() {
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf(BridgeStatusInfo()) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        scope.launch {
            busy = true
            err = null
            info = WindowsBridgeClient.fetchStatus()
            busy = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    SettingsCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AgentLogo(AgentKind.AGY, Modifier.size(26.dp), background = AppColors.card)
                Column(Modifier.weight(1f)) {
                    Text("Antigravity CLI & Account", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (info.online) "Hub: ${info.hubStatus} · CLI: ${if (info.agyInstalled) info.agyVersion.ifBlank { "Installed" } else "Not installed"}"
                        else (info.error ?: "Local engine starting…"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(enabled = !busy, onClick = ::refresh) { Text("Refresh") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            msg?.let { Text(it, color = AppColors.success, style = MaterialTheme.typography.bodySmall) }
            err?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !busy && info.online,
                    onClick = {
                        scope.launch {
                            busy = true; msg = null; err = null
                            WindowsBridgeClient.startGoogleSignIn()
                                .onSuccess { msg = "Opened Google sign-in in your browser ✓" }
                                .onFailure { err = it.message }
                            busy = false
                        }
                    },
                ) { Text(if (info.signedIn) "Re-Sign In (Google)" else "Sign In with Google") }
                OutlinedButton(
                    enabled = !busy && info.online,
                    onClick = {
                        scope.launch {
                            busy = true; msg = null; err = null
                            val res = if (info.agyInstalled) WindowsBridgeClient.updateAgyCli() else WindowsBridgeClient.installAgyCli()
                            res.onSuccess { msg = it }.onFailure { err = it.message }
                            busy = false
                            refresh()
                        }
                    },
                ) { Text(if (info.agyInstalled) "Update CLI" else "Install CLI") }
            }
            if (info.modelsPreview.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text("Available Models (${info.modelsCount})", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                info.modelsPreview.forEach { m ->
                    Text("• $m", fontFamily = ChatMono, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            OutlinedButton(onClick = { WindowsSetupManager.launchInShell("agy") }) { Text("Open agy in Shell") }
        }
    }
}

@Composable
private fun DesktopAgentsSettingsContent(workspace: WorkspaceController) {
    val scope = rememberCoroutineScope()
    val setup by WindowsSetupManager.state.collectAsState()
    val ws by workspace.state.collectAsState()
    LaunchedEffect(Unit) { WindowsSetupManager.scan() }

    SettingsCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("All 5 AI Coding Providers", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                OutlinedButton(enabled = !setup.scanning, onClick = { scope.launch { WindowsSetupManager.scan() } }) {
                    Text(if (setup.scanning) "Scanning…" else "Rescan")
                }
            }
            if (setup.scanning || setup.installingId != null) LinearProgressIndicator(Modifier.fillMaxWidth())
            setup.items.filter { it.category == ToolCategory.AGENT }.forEach { item ->
                val kind = when (item.id) {
                    "agy" -> AgentKind.AGY
                    "codex" -> AgentKind.CODEX
                    "claude" -> AgentKind.CLAUDE
                    "opencode" -> AgentKind.OPENCODE
                    "dsh" -> AgentKind.DSH
                    else -> null
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (kind != null) AgentLogo(kind, Modifier.size(22.dp), background = AppColors.card)
                    Column(Modifier.weight(1f)) {
                        Text(item.name, fontWeight = FontWeight.Medium)
                        Text(
                            if (item.installed) "Installed${item.version?.let { " · $it" } ?: ""}" else item.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (item.id == "codex" && item.installed && ws.attached) {
                        Button(onClick = { workspace.openCodex() }) { Text("Open") }
                    } else if (item.installed && item.launchCmd != null) {
                        OutlinedButton(onClick = { WindowsSetupManager.launchInShell(item.launchCmd) }) { Text("Launch") }
                    } else if (!item.installed && item.installCmd != null) {
                        Button(enabled = setup.installingId == null, onClick = { scope.launch { WindowsSetupManager.install(item) } }) {
                            Text(if (setup.installingId == item.id) "Installing…" else "Install")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopTerminalSettingsContent() {
    val localBridge by WindowsLocalBridge.status.collectAsState()
    SettingsCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Default Shell", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text("Detected: ${localBridge.shellName}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            Text(
                "Nothing automatically selects PowerShell 7 if installed, then Windows PowerShell, then CMD.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { WindowsSetupManager.launchInShell() }) { Text("Open ${localBridge.shellName}") }
                OutlinedButton(onClick = { WindowsSetupManager.launchInShell("cmd.exe") }) { Text("Open CMD") }
            }
        }
    }
}

@Composable
private fun DesktopProjectsSettingsContent() {
    val setup by WindowsSetupManager.state.collectAsState()
    LaunchedEffect(Unit) { WindowsSetupManager.scan() }
    SettingsCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Projects Workspace", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(setup.projectsDir, fontFamily = ChatMono, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = { WindowsSetupManager.openProjectsFolder() }) { Text("Open in File Explorer") }
            if (setup.projects.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                setup.projects.forEach { dir ->
                    Row(
                        Modifier.fillMaxWidth().clickable { WindowsSetupManager.launchInShell(dir = dir) }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(dir.name, modifier = Modifier.weight(1f))
                        Text("Open Shell", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopSystemToolsContent() {
    val scope = rememberCoroutineScope()
    val setup by WindowsSetupManager.state.collectAsState()
    LaunchedEffect(Unit) { WindowsSetupManager.scan() }
    SettingsCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Core Windows Tools", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (setup.scanning || setup.installingId != null) LinearProgressIndicator(Modifier.fillMaxWidth())
            setup.lastMessage?.let { Text(it, color = AppColors.success, style = MaterialTheme.typography.bodySmall) }
            setup.lastError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = setup.installingId == null, onClick = { scope.launch { WindowsSetupManager.installAllMissingCore() } }) {
                    Text("Install All Missing")
                }
                OutlinedButton(enabled = !setup.scanning, onClick = { scope.launch { WindowsSetupManager.scan() } }) {
                    Text("Rescan")
                }
            }
            setup.items.filter { it.category == ToolCategory.CORE }.forEach { item ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(
                        if (item.installed) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                        null,
                        tint = if (item.installed) AppColors.success else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(item.name, fontWeight = FontWeight.Medium)
                        Text(
                            if (item.installed) "Installed${item.version?.let { " · $it" } ?: ""}" else item.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!item.installed && item.installCmd != null) {
                        Button(enabled = setup.installingId == null, onClick = { scope.launch { WindowsSetupManager.install(item) } }) {
                            Text(if (setup.installingId == item.id) "Installing…" else "Install")
                        }
                    }
                }
            }
            if (setup.logs.isNotEmpty()) {
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF0A0A0E)).padding(10.dp)) {
                    Text(setup.logs.takeLast(12).joinToString("\n"), fontFamily = ChatMono, fontSize = 11.sp, color = Color(0xFFD8D8E4))
                }
            }
        }
    }
}

@Composable
private fun DesktopLanguageSettingsContent() {
    SettingsCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Language", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                "Current language: English (Nothing). Pass --language=<code> when launching Nothing.exe to load a custom language pack.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DesktopUpdatesSettingsContent() {
    val scope = rememberCoroutineScope()
    val update by WindowsUpdater.state.collectAsState()
    LaunchedEffect(Unit) { WindowsUpdater.checkForUpdates(silent = true) }
    SettingsCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Nothing Updates (v${update.currentVersion})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            update.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            update.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            if (update.downloading) {
                val pct = if (update.assetSize > 0) (update.downloadedBytes.toFloat() / update.assetSize).coerceIn(0f, 1f) else 0f
                LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !update.checking && !update.downloading, onClick = { scope.launch { WindowsUpdater.checkForUpdates(false) } }) {
                    Text(if (update.checking) "Checking…" else "Check for Updates")
                }
                if (update.updateAvailable && update.downloadedFile == null && !update.downloading) {
                    Button(onClick = { scope.launch { WindowsUpdater.downloadUpdate() } }) {
                        Text("Download v${update.latestVersion}")
                    }
                }
                if (update.downloadedFile != null) {
                    Button(onClick = { WindowsUpdater.launchInstallerAndQuit { kotlin.system.exitProcess(0) } }) {
                        Text("Install & Restart")
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopAboutSettingsContent() {
    val update by WindowsUpdater.state.collectAsState()
    val banner = remember {
        runCatching {
            WindowsSetupManager::class.java.getResourceAsStream("/nothing-about-banner.jpg")?.use {
                ImageIO.read(it)?.toPainter()
            }
        }.getOrNull()
    }
    Box(
        Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF08080A))
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(18.dp))
    ) {
        if (banner != null) Image(banner, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xEC08080A), 0.65f to Color(0x9908080A), 1f to Color(0x2208080A))))
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text("Nothing", color = Color(0xFFF4F4F7), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("OBSIDIAN EDITION · XCYBERKING", color = Color(0xFFFF4D4D), fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp)
            }
            Text("v${update.currentVersion} · Windows Desktop (x64)", color = Color(0xFFE4E4EC), fontSize = 12.5.sp)
        }
    }
    SettingsCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("System Information", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text("OS: ${System.getProperty("os.name")} ${System.getProperty("os.version")} (${System.getProperty("os.arch")})", fontFamily = ChatMono, fontSize = 12.sp)
            Text("Runtime: Java ${System.getProperty("java.version")} (Bundled)", fontFamily = ChatMono, fontSize = 12.sp)
            Text("Data Folder: %LOCALAPPDATA%\\Nothing", fontFamily = ChatMono, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { WindowsSetupManager.openUrl("https://xcyberking.github.io/nothing-app/") }) { Text("Official Website") }
                OutlinedButton(onClick = { WindowsSetupManager.openUrl("https://github.com/Xcyberking/nothing-app") }) { Text("GitHub") }
            }
        }
    }
}

@Composable
private fun DesktopMcpSettingsContent() {
    val scope = rememberCoroutineScope()
    var path by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("{\n  \"mcpServers\": {}\n}") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }

    fun load() {
        scope.launch {
            busy = true; err = null
            WindowsProviderAuth.loadMcpConfig()
                .onSuccess { (p, c) ->
                    path = p
                    if (c.isNotBlank()) content = c
                }
                .onFailure { err = it.message }
            busy = false
        }
    }

    LaunchedEffect(Unit) { load() }

    SettingsCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("MCP Servers Configuration", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    if (path.isNotBlank()) Text(path, fontFamily = ChatMono, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedButton(enabled = !busy, onClick = ::load) { Text("Reload") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            msg?.let { Text(it, color = AppColors.success, style = MaterialTheme.typography.bodySmall) }
            err?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                label = { Text("mcp_config.json") },
                textStyle = LocalTextStyle.current.copy(fontFamily = ChatMono, fontSize = 12.sp),
                minLines = 10,
                maxLines = 22,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        busy = true; msg = null; err = null
                        WindowsProviderAuth.saveMcpConfig(content)
                            .onSuccess { msg = it }
                            .onFailure { err = it.message }
                        busy = false
                    }
                },
            ) { Text("Save MCP Config") }
        }
    }
}
