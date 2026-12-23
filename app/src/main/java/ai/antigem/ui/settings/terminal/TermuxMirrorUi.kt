package ai.antigem.ui.settings.terminal

import ai.antigem.data.local.LocalEnvironmentManager
import ai.antigem.data.local.TermuxMirror
import ai.antigem.data.local.TermuxMirrorManager
import ai.antigem.data.local.TermuxMirrorRegion
import ai.antigem.data.local.TermuxMirrors
import ai.antigem.data.local.chroot.ChrootManager
import ai.antigem.data.pc.PcConnect
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.i18n.L
import ai.antigem.ui.components.AppToastHelper
import ai.antigem.ui.components.ChatToastType
import ai.antigem.ui.settings.LocalSettingsPresented
import ai.antigem.ui.settings.LocalSettingsReady
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.components.SettingsCardRow
import ai.antigem.ui.settings.components.SettingsGroupLabel
import ai.antigem.ui.settings.components.SettingsSheet
import ai.antigem.ui.settings.components.settingsFocusRing
import ai.antigem.ui.settings.search.SearchableSetting
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings → Terminal: shows the Termux mirror in use, opens the mirror picker and resets to the official repository. */
@Composable
internal fun TermuxMirrorAction(prefs: AuthPreferences) {
    val app = LocalContext.current.applicationContext
    val installer by LocalEnvironmentManager.installerState.collectAsState()
    val path by ChrootManager.activePath.collectAsState()
    val pc by PcConnect.activeId.collectAsState()
    val ready = LocalSettingsReady.current
    val presented = LocalSettingsPresented.current
    val available by produceState(false, ready, installer, path, pc) {
        value = ready && withContext(Dispatchers.IO) {
            !AuthPreferences.currentRemoteMode && !prefs.isChrootModeSync() &&
                LocalEnvironmentManager.isTermuxInstalled(app)
        }
    }
    if (!available || prefs.isChrootModeSync() || AuthPreferences.currentRemoteMode) return

    val scope = rememberCoroutineScope()
    val official = TermuxMirrors.official
    var current by remember(app) { mutableStateOf<TermuxMirror>(TermuxMirrorManager.current(app)) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pickerOpen by rememberSaveable { mutableStateOf(false) }

    SettingsCardRow {
        SearchableSetting(
            SettingsSection.TERMINAL,
            L.settings.terminal.termuxMirror,
            keywords = "termux pkg mirror repository apt source change choose select reset official"
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        Icons.Outlined.Public, null, Modifier.size(24.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            L.settings.terminal.termuxMirror,
                            fontSize = 16.sp,
                            lineHeight = 21.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            current.name,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            current.host,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                val message = error
                if (message != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        message,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        TextButton(
                            enabled = presented,
                            onClick = { pickerOpen = true }
                        ) { Text(L.settings.terminal.termuxMirrorChange) }
                        Spacer(Modifier.width(4.dp))
                        TextButton(
                            enabled = presented && current.id != official.id,
                            onClick = {
                                busy = true
                                error = null
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching { TermuxMirrorManager.apply(app, official) }
                                    }
                                    busy = false
                                    result.onSuccess {
                                        current = official
                                        AppToastHelper.showToast(
                                            L.settings.terminal.termuxMirrorResetDone,
                                            ChatToastType.SUCCESS
                                        )
                                    }.onFailure { failure ->
                                        error = L.settings.terminal.termuxMirrorFailed(
                                            failure.localizedMessage ?: L.common.failed
                                        )
                                    }
                                }
                            }
                        ) { Text(L.settings.terminal.termuxMirrorReset) }
                    }
                }
                Text(
                    L.settings.terminal.termuxMirrorHint,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (pickerOpen) {
        MirrorPickerSheet(
            current = current,
            onDismiss = { pickerOpen = false },
            onApplied = { mirror ->
                current = mirror
                pickerOpen = false
            }
        )
    }
}

@Composable
private fun MirrorPickerSheet(
    current: TermuxMirror,
    onDismiss: () -> Unit,
    onApplied: (TermuxMirror) -> Unit
) {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var selectedId by rememberSaveable(current.id) { mutableStateOf(current.id) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val selected = remember(selectedId) { TermuxMirrors.byId(selectedId) }
    val grouped = remember { TermuxMirrors.byRegion }

    fun confirm() {
        val mirror = selected ?: return
        if (busy) return
        busy = true
        error = null
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                if (mirror.id != current.id && !TermuxMirrorManager.isReachable(mirror)) {
                    null
                } else {
                    runCatching { TermuxMirrorManager.apply(app, mirror) }
                }
            }
            busy = false
            if (outcome == null) {
                error = L.onboarding.mirror.unreachable(mirror.name)
            } else {
                outcome.onSuccess { changedNow ->
                    AppToastHelper.showToast(
                        if (changedNow) L.onboarding.mirror.applied(mirror.name)
                        else L.onboarding.mirror.savedForInstall,
                        ChatToastType.SUCCESS
                    )
                    onApplied(mirror)
                }.onFailure { failure ->
                    error = L.settings.terminal.termuxMirrorFailed(failure.localizedMessage ?: L.common.failed)
                }
            }
        }
    }

    SettingsSheet(onDismiss = { if (!busy) onDismiss() }) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                L.settings.terminal.termuxMirrorPickTitle,
                fontSize = 20.sp,
                lineHeight = 25.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() }
            )
            Spacer(Modifier.height(4.dp))
            Text(
                L.settings.terminal.termuxMirrorPickHint,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            val message = error
            if (message != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    message,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            Spacer(Modifier.height(8.dp))
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 480.dp).selectableGroup()
            ) {
                TermuxMirrorRegion.entries.forEach { region ->
                    val mirrors = grouped[region].orEmpty()
                    if (mirrors.isNotEmpty()) {
                        item(key = "region:${region.name}") {
                            SettingsGroupLabel(regionLabel(region))
                        }
                        items(mirrors, key = { it.id }, contentType = { "mirror" }) { mirror ->
                            MirrorOptionRow(
                                mirror = mirror,
                                selected = selectedId == mirror.id,
                                current = current.id == mirror.id,
                                enabled = !busy,
                                onClick = {
                                    selectedId = mirror.id
                                    error = null
                                }
                            )
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                TextButton(enabled = !busy, onClick = onDismiss) { Text(L.common.cancel) }
                Spacer(Modifier.width(8.dp))
                Button(enabled = selected != null && !busy, onClick = { confirm() }) {
                    Text(if (busy) L.onboarding.mirror.applying else L.onboarding.mirror.apply)
                }
            }
        }
    }
}

@Composable
private fun MirrorOptionRow(
    mirror: TermuxMirror,
    selected: Boolean,
    current: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().settingsFocusRing()
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    mirror.name,
                    Modifier.weight(1f),
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (current) {
                    Text(
                        L.onboarding.mirror.current,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Text(
                mirror.host,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (selected) {
            Icon(
                Icons.Default.Check, null, Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}

private fun regionLabel(region: TermuxMirrorRegion): String = when (region) {
    TermuxMirrorRegion.DEFAULT -> L.onboarding.mirror.groupGlobal
    TermuxMirrorRegion.CHINESE_MAINLAND -> L.onboarding.mirror.groupChineseMainland
    TermuxMirrorRegion.ASIA -> L.onboarding.mirror.groupAsia
    TermuxMirrorRegion.EUROPE -> L.onboarding.mirror.groupEurope
    TermuxMirrorRegion.NORTH_AMERICA -> L.onboarding.mirror.groupNorthAmerica
    TermuxMirrorRegion.OCEANIA -> L.onboarding.mirror.groupOceania
    TermuxMirrorRegion.RUSSIA -> L.onboarding.mirror.groupRussia
    TermuxMirrorRegion.SOUTH_AMERICA -> L.onboarding.mirror.groupSouthAmerica
}
