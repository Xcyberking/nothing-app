package ai.antigem.ui.settings

import ai.antigem.i18n.L
import ai.antigem.ui.settings.components.*
import ai.antigem.ui.settings.connections.ConnectionCard
import ai.antigem.ui.settings.connections.ConnectionColumn
import ai.antigem.ui.settings.search.SearchableSetting
import ai.antigem.ui.settings.search.searchableSetting
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import ai.antigem.ui.settings.home.SettingsHomeIcons
import ai.antigem.ui.settings.home.homeAccents
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ai.antigem.BuildConfig
import ai.antigem.R
import ai.antigem.data.remote.BridgeInfo
import ai.antigem.ui.settings.home.DirectoryLinks
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource

@Composable
internal fun AboutHelp(support: Boolean, open: (SettingsSection) -> Unit) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    // Developer options: the version tapped 7 times (a toast counts down from the 3rd tap)
    var versionTaps by remember { mutableStateOf(0) }
    var lastVersionTap by remember { mutableStateOf(0L) }
    val tapToast = remember { arrayOfNulls<android.widget.Toast>(1) }
    fun toast(text: String) {
        tapToast[0]?.cancel()
        tapToast[0] = android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).also { it.show() }
    }
    fun onVersionTap() {
        val options = ai.antigem.data.debug.DeveloperOptions
        if (options.isOn(context)) {
            toast(L.settings.developer.alreadyOn)
            return
        }
        val now = android.os.SystemClock.uptimeMillis()
        // a pause of a few seconds starts the count again
        versionTaps = if (now - lastVersionTap > 3000) 1 else versionTaps + 1
        lastVersionTap = now
        val left = options.TAPS_TO_UNLOCK - versionTaps
        when {
            left <= 0 -> {
                versionTaps = 0
                coroutineScope.launch {
                    val inspectorBack = options.unlock(context)
                    toast(if (inspectorBack) "${L.settings.developer.unlocked}\n${L.settings.developer.inspectorBack}" else L.settings.developer.unlocked)
                }
            }
            versionTaps >= 3 -> toast(L.settings.developer.tapsLeft(left))
        }
    }
    // the easter egg: the icon tapped 5 times (it spins, gems rain, a message)
    var iconTaps by remember { mutableStateOf(0) }
    var lastIconTap by remember { mutableStateOf(0L) }
    var eggOn by remember { mutableStateOf(false) }
    // after the egg: the Gem Vault game, full screen
    var vaultOpen by rememberSaveable { mutableStateOf(false) }
    val iconSpin = remember { androidx.compose.animation.core.Animatable(0f) }

    Box(Modifier.fillMaxSize()) {
        ConnectionColumn {
            SettingsCardRow {
                val appName = stringResource(R.string.app_name)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(176.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFF08080A))
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(22.dp))
                ) {
                    Image(
                        painter = painterResource(R.drawable.nothing_about_banner),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    0f to Color(0xEB08080A),
                                    0.58f to Color(0xB808080A),
                                    1f to Color(0x2808080A)
                                )
                            )
                    )
                    Column(
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = 20.dp, vertical = 18.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            ai.antigem.ui.components.AppIconImage(
                                contentDescription = appName,
                                modifier = Modifier
                                    .size(48.dp)
                                    .graphicsLayer { rotationZ = iconSpin.value }
                                    .clip(RoundedCornerShape(14.dp))
                                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(14.dp))
                                    // plain taps, not a button: the easter egg stays hidden (also from TalkBack)
                                    .pointerInput(Unit) {
                                        detectTapGestures {
                                            val now = android.os.SystemClock.uptimeMillis()
                                            iconTaps = if (now - lastIconTap > 1500) 1 else iconTaps + 1
                                            lastIconTap = now
                                            if (iconTaps >= 5 && !eggOn && !vaultOpen) {
                                                iconTaps = 0
                                                eggOn = true
                                                if (!animationsOff(context)) coroutineScope.launch {
                                                    iconSpin.snapTo(0f)
                                                    iconSpin.animateTo(720f, androidx.compose.animation.core.tween(1100))
                                                    iconSpin.snapTo(0f)
                                                }
                                            }
                                        }
                                    }
                            )
                            Column {
                                Text(
                                    appName,
                                    color = Color(0xFFF4F4F7),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.4.sp
                                )
                                Text(
                                    "OBSIDIAN EDITION",
                                    color = Color(0xFFFF4D4D),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 1.6.sp
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color.White.copy(alpha = 0.10f))
                                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(999.dp))
                                    .clickable(onClick = ::onVersionTap)
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                                    color = Color(0xFFF4F4F7),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Text(
                                "by Xcyberking",
                                color = Color(0xFFD4D4DC).copy(alpha = 0.8f),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
            DirectoryLinks(
                SettingsSection.UPDATES to Icons.Outlined.SystemUpdateAlt,
                SettingsSection.CHANGELOG to Icons.Outlined.History,
                SettingsSection.TROUBLESHOOT to Icons.Outlined.HealthAndSafety,
                open = open
            )
            val links = buildList {
                add(SettingsSection.ABOUT to Icons.Outlined.Info)
                if (support) add(SettingsSection.DONATE to Icons.Outlined.FavoriteBorder)
            }
            DirectoryLinks(*links.toTypedArray(), open = open)
        }
        if (LocalSettingsPresented.current) {
            if (eggOn) GemRainEasterEgg(onDone = { eggOn = false; vaultOpen = true })
            if (vaultOpen) GemVaultGame(onClose = { vaultOpen = false })
        }
    }
}

@Composable
internal fun AppInformation() {
    val context = LocalContext.current
    val bridge by BridgeInfo.version.collectAsState()
    val details = L.settings.dialog
    val colors = homeAccents()
    fun link(title: String, url: String, icon: androidx.compose.ui.graphics.vector.ImageVector) =
        SettingsRowItem(icon, colors[0], title) {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                .onFailure { Toast.makeText(context, details.pageUnavailable, Toast.LENGTH_SHORT).show() }
        }
    ConnectionColumn {
        ConnectionCard {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(148.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF08080A))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
            ) {
                Image(
                    painter = painterResource(R.drawable.nothing_about_banner),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                0f to Color(0xEB08080A),
                                0.62f to Color(0xA608080A),
                                1f to Color(0x2208080A)
                            )
                        )
                )
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ai.antigem.ui.components.AppIconImage(
                            null,
                            Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(10.dp))
                        )
                        Column {
                            Text(
                                stringResource(R.string.app_name),
                                fontSize = 18.sp,
                                lineHeight = 22.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFF4F4F7)
                            )
                            Text(
                                "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                color = Color(0xFFD4D4DC).copy(alpha = 0.85f)
                            )
                        }
                    }
                    Text(
                        "AI Coding Workspace · Android 9–16",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.4.sp,
                        color = Color(0xFFFF5252)
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = .2f), thickness = .5.dp)
            Text(details.buildPackageInformation, Modifier.searchableSetting(SettingsSection.ABOUT,
                L.settings.dialog.buildPackageInformation, keywords = "version application id architecture variant"),
                fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
            SettingsDetailRow(details.applicationId, BuildConfig.APPLICATION_ID,
                Modifier.searchableSetting(SettingsSection.ABOUT, L.settings.dialog.applicationId))
            SettingsDetailRow("Edition", "Nothing Obsidian · Android 9–16")
            SettingsDetailRow("Maintainer", "Xcyberking")
            SettingsDetailRow(details.buildType, BuildConfig.BUILD_TYPE.uppercase(),
                Modifier.searchableSetting(SettingsSection.ABOUT, L.settings.dialog.buildType))
            val variant = when {
                BuildConfig.TARGET_ABI == "x86_64" -> "x86_64"
                BuildConfig.HAS_CHROOT -> "${details.variantChroot} · ${BuildConfig.TARGET_ABI}"
                else -> "${details.variantNormal} · ${BuildConfig.TARGET_ABI}"
            }
            SettingsDetailRow(details.variant, variant,
                Modifier.searchableSetting(SettingsSection.ABOUT, L.settings.dialog.variant))
            val version = bridge
            val mismatch = version != null && BridgeInfo.compareBridgeToApp(version) != 0
            SettingsDetailRow(
                L.settings.serversSettings.ideBridge,
                when {
                    version == null -> details.notConnected
                    mismatch -> details.vBvAppIsVVersion(version, BuildConfig.VERSION_NAME)
                    else -> "v$version"
                },
                Modifier.searchableSetting(SettingsSection.ABOUT, L.settings.serversSettings.ideBridge, keywords = "version compatibility"),
                valueColor = when {
                    version == null -> MaterialTheme.colorScheme.onSurfaceVariant
                    mismatch -> colors[2]
                    else -> colors[1]
                }
            )
        }
        ConnectionCard {
            Row(Modifier.searchableSetting(SettingsSection.ABOUT, L.settings.eta.system),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(SettingsHomeIcons.Device, null, Modifier.size(24.dp), tint = colors[0])
                Text(L.settings.eta.system, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
            }
            val device = if (Build.MODEL.startsWith(Build.MANUFACTURER, ignoreCase = true)) Build.MODEL
                else "${Build.MANUFACTURER} ${Build.MODEL}"
            SettingsDetailRow(L.settings.troubleshoot.device, device,
                Modifier.searchableSetting(SettingsSection.ABOUT, L.settings.troubleshoot.device, keywords = "model manufacturer phone"))
            SettingsDetailRow(details.android, "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                Modifier.searchableSetting(SettingsSection.ABOUT, L.settings.dialog.android, keywords = "os sdk api"))
            SettingsDetailRow(details.nativeArchitecture, Build.SUPPORTED_ABIS.firstOrNull() ?: BuildConfig.TARGET_ABI,
                Modifier.searchableSetting(SettingsSection.ABOUT, L.settings.dialog.nativeArchitecture, keywords = "cpu abi"))
        }
        SearchableSetting(SettingsSection.ABOUT, L.settings.dialog.resourcesRepository, keywords = "website github links help nothing") {
            Column {
                SettingsGroupLabel(details.resourcesRepository)
                SettingsRowGroup(listOf(
                    link(details.discordCommunity, stringResource(R.string.discord_invite_url), Icons.Outlined.Language),
                    link(details.githubRepository, "https://github.com/Xcyberking/nothing-app", Icons.Outlined.Code),
                    link(details.releaseChangelogs, "https://github.com/Xcyberking/nothing-app/releases", Icons.Outlined.History)
                ))
            }
        }
    }
}
