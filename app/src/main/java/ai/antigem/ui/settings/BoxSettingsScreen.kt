package ai.antigem.ui.settings

import ai.antigem.data.box.BoxCompanionManager
import ai.antigem.data.box.BoxFeature
import ai.antigem.i18n.L
import ai.antigem.theme.QuotaGreen
import ai.antigem.ui.components.bouncyVerticalScroll
import ai.antigem.ui.settings.search.SearchableSetting
import ai.antigem.ui.settings.search.searchableSetting
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch

/**
 * Settings → AntiGem Box: optional standalone companion app (`ai.antigem.box`, separate Linux UID,
 * zero `sharedUserId`) exposing `box_mcp` (`/box`) to AntiGem's AI agents with user-approved app allowlisting.
 */
@Composable
internal fun BoxSettingsScreen(cardBg: Color, cardBorder: BorderStroke) {
    val S = L.box.settings
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    remember { BoxFeature.init(context) }

    val featureOn by BoxFeature.on.collectAsState()
    val installed by BoxFeature.installed.collectAsState()
    val installedVersion by BoxFeature.installedVersion.collectAsState()
    val active by BoxFeature.active.collectAsState()
    val companionStatus by BoxCompanionManager.status.collectAsState()

    var testing by remember { mutableStateOf(false) }
    var requireAllowlist by remember { mutableStateOf(BoxCompanionManager.Prefs.requireAllowlist(context)) }
    var allowManagement by remember { mutableStateOf(BoxCompanionManager.Prefs.allowManagementTools(context)) }
    var autoStart by remember { mutableStateOf(BoxCompanionManager.Prefs.autoStartBox(context)) }
    var allowedPackages by remember { mutableStateOf(BoxCompanionManager.Prefs.allowedPackages(context)) }

    var resumed by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                BoxFeature.refresh(context)
                resumed++
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(active, resumed) {
        if (active) {
            testing = true
            BoxCompanionManager.ping(context)
            testing = false
        }
    }

    val dim = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
    val scroll = rememberScrollState()

    Column(
        Modifier
            .fillMaxSize()
            .bouncyVerticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Master on/off switch
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = cardBg),
            border = cardBorder,
        ) {
            Row(
                Modifier
                    .searchableSetting(
                        SettingsSection.VIRTUAL_BOX,
                        L.box.preset.title,
                        hint = L.box.preset.subtitle,
                        keywords = "virtual space clone xposed lsplant sandbox mcp",
                    )
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background((if (featureOn) QuotaGreen else dim).copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.Widgets,
                        contentDescription = null,
                        tint = if (featureOn) QuotaGreen else dim,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(L.box.preset.title, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(if (featureOn) S.switchOnHint else S.switchOffHint, fontSize = 12.sp, color = dim)
                }
                Switch(
                    checked = featureOn,
                    onCheckedChange = { BoxFeature.setOn(context, it) },
                    modifier = Modifier.semantics { contentDescription = L.box.preset.title },
                )
            }
        }

        // Companion APK status card (always visible so users can install or open ai.antigem.box)
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = cardBg),
            border = cardBorder,
        ) {
            Column(
                Modifier
                    .searchableSetting(
                        SettingsSection.VIRTUAL_BOX,
                        L.box.settings.companionApp,
                        keywords = "apk install download standalone",
                    )
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (installed) QuotaGreen else MaterialTheme.colorScheme.error),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(S.companionApp, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = if (installed) S.installedDetail(installedVersion ?: "?") else S.notInstalledDetail,
                            fontSize = 12.sp,
                            color = dim,
                        )
                    }
                }
                if (installed) {
                    OutlinedButton(
                        onClick = {
                            val launch = context.packageManager.getLaunchIntentForPackage(BoxFeature.BOX_PACKAGE)
                            if (launch != null) {
                                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                runCatching { context.startActivity(launch) }
                            }
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(S.openApp)
                    }
                } else {
                    Button(
                        onClick = {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(BoxFeature.RELEASES_URL))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(intent) }
                        },
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(S.getApp)
                    }
                }
            }
        }

        if (!featureOn || !installed) return@Column

        // Live Companion Bridge status card
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = cardBg),
            border = cardBorder,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val dotColor = when {
                        testing -> MaterialTheme.colorScheme.primary
                        companionStatus.connected && companionStatus.bridgeAllowed -> QuotaGreen
                        !companionStatus.bridgeAllowed || companionStatus.lastError != null -> MaterialTheme.colorScheme.error
                        else -> dim
                    }
                    Box(
                        Modifier
                            .size(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(dotColor),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(S.connectionTitle, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = when {
                                companionStatus.connected -> S.connectedStatus(
                                    companionStatus.boxVersion.ifBlank { "?" },
                                    companionStatus.spacesCount.toString(),
                                    companionStatus.toolsCount.toString(),
                                )
                                companionStatus.lastError != null -> companionStatus.lastError!!
                                else -> S.notConnected
                            },
                            fontSize = 12.sp,
                            color = if (companionStatus.lastError != null) MaterialTheme.colorScheme.error else dim,
                        )
                        if (companionStatus.connected) {
                            Text(
                                text = if (companionStatus.lsplantActive) S.lsplantActive else S.lsplantInactive,
                                fontSize = 11.5.sp,
                                color = if (companionStatus.lsplantActive) QuotaGreen else dim,
                            )
                        }
                    }
                    if (testing) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    testing = true
                                    BoxCompanionManager.ping(context)
                                    testing = false
                                }
                            },
                        ) {
                            Text(S.testConnection, fontSize = 12.sp)
                        }
                    }
                }
                if (companionStatus.connected && !companionStatus.bridgeAllowed) {
                    Text(
                        text = S.bridgeDisabledInBox,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        // Security & Agent Policy toggles
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = cardBg),
            border = cardBorder,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(S.securityTitle, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)

                SearchableSetting(
                    SettingsSection.VIRTUAL_BOX,
                    L.box.settings.requireAllowlist,
                    hint = L.box.settings.requireAllowlistHint,
                    keywords = "allowlist whitelist approve cloned apps security",
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(S.requireAllowlist, fontSize = 14.sp)
                            Text(S.requireAllowlistHint, fontSize = 12.sp, color = dim)
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = requireAllowlist,
                            onCheckedChange = {
                                requireAllowlist = it
                                BoxCompanionManager.Prefs.setRequireAllowlist(context, it)
                            },
                            modifier = Modifier.semantics { contentDescription = S.requireAllowlist },
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))

                SearchableSetting(
                    SettingsSection.VIRTUAL_BOX,
                    L.box.settings.allowManagement,
                    hint = L.box.settings.allowManagementHint,
                    keywords = "xposed spoof apk install clone media spaces",
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(S.allowManagement, fontSize = 14.sp)
                            Text(S.allowManagementHint, fontSize = 12.sp, color = dim)
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = allowManagement,
                            onCheckedChange = {
                                allowManagement = it
                                BoxCompanionManager.Prefs.setAllowManagementTools(context, it)
                            },
                            modifier = Modifier.semantics { contentDescription = S.allowManagement },
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))

                SearchableSetting(
                    SettingsSection.VIRTUAL_BOX,
                    L.box.settings.autoStart,
                    hint = L.box.settings.autoStartHint,
                    keywords = "wake binder service automatic mcp",
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(S.autoStart, fontSize = 14.sp)
                            Text(S.autoStartHint, fontSize = 12.sp, color = dim)
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = autoStart,
                            onCheckedChange = {
                                autoStart = it
                                BoxCompanionManager.Prefs.setAutoStartBox(context, it)
                            },
                            modifier = Modifier.semantics { contentDescription = S.autoStart },
                        )
                    }
                }
            }
        }

        // Approved Cloned Apps checklist
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = cardBg),
            border = cardBorder,
        ) {
            Column(
                Modifier
                    .searchableSetting(
                        SettingsSection.VIRTUAL_BOX,
                        L.box.settings.allowedAppsTitle,
                        hint = L.box.settings.allowedAppsHint,
                        keywords = "cloned apps allowlist permissions",
                    )
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(S.allowedAppsTitle, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                        Text(S.allowedAppsHint, fontSize = 12.sp, color = dim)
                    }
                    TextButton(
                        onClick = {
                            scope.launch {
                                testing = true
                                BoxCompanionManager.ping(context)
                                testing = false
                            }
                        },
                    ) {
                        Text(S.refreshApps, fontSize = 12.sp)
                    }
                }

                // Group distinct packages across spaces so one toggle covers a package cleanly while showing its spaces
                val distinctApps = remember(companionStatus.clonedApps) {
                    companionStatus.clonedApps
                        .groupBy { it.packageName }
                        .map { (pkg, entries) ->
                            Triple(
                                pkg,
                                entries.first().name,
                                entries.map { it.spaceId }.distinct().sorted(),
                            )
                        }
                        .sortedBy { it.second.lowercase() }
                }

                if (distinctApps.isEmpty()) {
                    Text(S.noClonedApps, fontSize = 12.5.sp, color = dim)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val all = distinctApps.map { it.first }.toSet()
                                allowedPackages = all
                                BoxCompanionManager.Prefs.setAllowedPackages(context, all)
                            },
                        ) {
                            Text(S.selectAll, fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                allowedPackages = emptySet()
                                BoxCompanionManager.Prefs.setAllowedPackages(context, emptySet())
                            },
                        ) {
                            Text(S.clearAll, fontSize = 12.sp)
                        }
                    }

                    distinctApps.forEachIndexed { idx, (pkg, name, spaceIds) ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
                        }
                        val checked = pkg in allowedPackages
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    allowedPackages = BoxCompanionManager.Prefs.setPackageAllowed(context, pkg, !checked)
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { next ->
                                    allowedPackages = BoxCompanionManager.Prefs.setPackageAllowed(context, pkg, next)
                                },
                            )
                            Spacer(Modifier.width(6.dp))
                            Column(Modifier.weight(1f)) {
                                Text(name, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    text = "$pkg · ${spaceIds.joinToString(", ") { "Space $it" }}",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = dim,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        Text(
            text = S.mcpReadyNote,
            fontSize = 12.sp,
            color = dim,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}
