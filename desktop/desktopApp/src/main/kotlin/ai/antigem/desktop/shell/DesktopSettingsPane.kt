package ai.antigem.desktop.shell

import ai.antigem.data.agent.codex.CodexPolicy
import ai.antigem.desktop.profile.DesktopAppearancePrefs
import ai.antigem.desktop.profile.DesktopThemeMode
import ai.antigem.desktop.profile.EndpointId
import ai.antigem.desktop.profile.Preferences
import ai.antigem.desktop.profile.ProfileRef
import ai.antigem.i18n.L
import ai.antigem.theme.Accent
import ai.antigem.theme.ChatType
import ai.antigem.theme.EtaSurface
import ai.antigem.theme.LocalBaseScheme
import ai.antigem.theme.Palette
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.*
import ai.antigem.ui.chat.AcpRecoverySheet
import ai.antigem.ui.chat.AcpStorageSheet
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.awt.Component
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
            DesktopNavigationController.SETTINGS_CONNECTIONS -> L.desktopNav.settingsConnections
            DesktopNavigationController.SETTINGS_ACP -> L.acp.settingsTitle
            DesktopNavigationController.SETTINGS_CODEX -> L.desktopNav.settingsCodex
            else -> L.desktopNav.settingsTitle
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
                            var query by remember(visitId){mutableStateOf("")}
                            SettingsCard {
                                OutlinedTextField(query,{query=it.take(128)},singleLine=true,
                                    label={Text(L.common.search)},modifier=Modifier.fillMaxWidth().padding(12.dp).testTag("settings-filter"))
                            }
                            val links=listOf(
                                DesktopSettingLink(DesktopNavigationController.SETTINGS_APPEARANCE,L.desktopNav.settingsAppearance,Icons.Outlined.Palette,"appearance"),
                                DesktopSettingLink(DesktopNavigationController.SETTINGS_CONNECTIONS,L.desktopNav.settingsConnections,Icons.Outlined.Hub,"connections"),
                                DesktopSettingLink(DesktopNavigationController.SETTINGS_CODEX,L.desktopNav.settingsCodex,Icons.Outlined.SmartToy,"codex"),
                                DesktopSettingLink(DesktopNavigationController.SETTINGS_ACP,L.acp.settingsTitle,Icons.Outlined.Hub,"acp",
                                    listOf(L.acp.settingsHint,L.acp.recoveryHint,L.acp.recoveryTitle,L.acp.catalog,L.acp.settingsStorage,
                                        L.acp.showThoughts,L.acp.showActivity,L.acp.showTools))
                            ).filter{row->(row.hints+row.title).any{it.contains(query.trim(),true)}}
                            SettingsCard {
                                if(links.isEmpty())Text(L.acp.noResults,Modifier.padding(16.dp))
                                links.forEachIndexed { index,row ->
                                    if(index!=0)HorizontalDivider(Modifier.padding(start=56.dp,end=16.dp),0.5.dp,colors.onSurface.copy(alpha=0.2f))
                                    SettingsLinkRow(row.icon,row.title,"settings-link-"+row.tag){onNavigateSection(row.section)}
                                }
                            }
                        }
                        DesktopNavigationController.SETTINGS_ACP -> {
                            DesktopAcpSettings(workspace)
                        }

                        DesktopNavigationController.SETTINGS_APPEARANCE -> {
                            DesktopAppearanceSettingsContent(appearance, onAppearanceChange)
                        }

                        DesktopNavigationController.SETTINGS_CONNECTIONS -> {
                            ConnectionsWorkbench(
                                parent = parent,
                                controller = workspace,
                                preferences = preferences,
                                restored = restored,
                                selected = onSelectProfile,
                                showStatusPanel = true,
                            )
                        }

                        DesktopNavigationController.SETTINGS_CODEX -> {
                            DesktopCodexSettingsContent(workspace)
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
        horizontalArrangement = Arrangement.spacedBy(16.dp),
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

private data class DesktopSettingLink(val section:String,val title:String,val icon:ImageVector,val tag:String,
    val hints:List<String> = emptyList())

@Composable private fun DesktopAcpSettings(workspace:WorkspaceController){
    val state by workspace.state.collectAsState()
    val owner by workspace.acp.collectAsState()
    val enabled=state.attached && state.peer==null
    val backend=owner?.chat?.takeIf{enabled}
    var help by remember(backend){mutableStateOf(false)}
    var storage by remember(backend){mutableStateOf(false)}
    SettingsCard {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(L.acp.settingsStart,style=MaterialTheme.typography.titleMedium)
            Text(if(enabled)L.acp.settingsLocal else L.acp.settingsNeedsHost)
        }
    }
    if(enabled)SettingsCard{
        SettingsLinkRow(Icons.Outlined.Hub,L.acp.catalog,"settings-acp-browse",workspace::browseAcp)
    }
    if(backend!=null)SettingsCard {
        Column(Modifier.padding(16.dp)){
            Text(L.acp.settingsPrivacy,style=MaterialTheme.typography.titleMedium)
            Text(L.acp.settingsPrivacyHint)
            listOf(L.acp.showTools to backend.showTools,L.acp.showActivity to backend.showActivity,
                L.acp.showThoughts to backend.showThoughts).forEach { (label,value) ->
                val checked by value.collectAsState()
                Row(Modifier.fillMaxWidth().heightIn(min=48.dp).toggleable(checked,role=Role.Switch,onValueChange={value.value=it}),
                    verticalAlignment=Alignment.CenterVertically){
                    Text(label,Modifier.weight(1f))
                    Switch(checked,onCheckedChange=null)
                }
            }
        }
    }
    SettingsCard {
        if(backend!=null){
            SettingsLinkRow(Icons.Outlined.History,L.acp.settingsStorage,"settings-acp-storage"){storage=true}
            HorizontalDivider(Modifier.padding(start=56.dp,end=16.dp),0.5.dp,MaterialTheme.colorScheme.onSurface.copy(alpha=0.2f))
        }
        SettingsLinkRow(Icons.AutoMirrored.Outlined.HelpOutline,L.acp.recoveryTitle,"settings-acp-support"){help=true}
    }
    if(storage && backend!=null)AcpStorageSheet(backend){storage=false}
    if(help)AcpRecoverySheet(backend){help=false}
}
