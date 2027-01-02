package ai.antigem.ui.settings

import ai.antigem.BuildConfig
import ai.antigem.data.local.LocalEnvironmentManager
import ai.antigem.data.preferences.readChrootModeSync
import ai.antigem.i18n.L
import ai.antigem.ui.chat.AgentManagerAccess
import ai.antigem.ui.settings.components.SettingsCardRow
import ai.antigem.ui.settings.components.SettingsSwitch
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The saved MCP entry and Android's revocable fingerprint are distinct.
 * A collision with a user-written entry must never overwrite that entry. */
@Composable
internal fun AgentManagerSetting(
    client: String, ready: Boolean, occupied: Boolean, existingUrl: String?,
    modifier: Modifier, change: (String, Map<String, String>?) -> Unit,
): Boolean {
    val app = LocalContext.current.applicationContext
    if (BuildConfig.TARGET_ABI != "arm64" || !LocalEnvironmentManager.isTermuxInstalled(app) ||
        readChrootModeSync(app)) return false
    val url = AgentManagerAccess.endpoint() ?: return false
    val scope = rememberCoroutineScope()
    var enrolling by remember(client, url) { mutableStateOf(false) }
    var failed by remember(client, url) { mutableStateOf(false) }
    val currentChange by rememberUpdatedState(change)
    val canSave by rememberUpdatedState(ready && !occupied)
    val generation by AgentManagerAccess.changes.collectAsState()
    val enabled = remember(generation, client, url) { AgentManagerAccess.enabled(app, client) }
    val match = existingUrl == url
    val collision = occupied && !match
    SettingsCardRow(0, 1) {
        SettingsSwitch(L.acp.agentManager, enabled, { on ->
            if (url != AgentManagerAccess.endpoint()) return@SettingsSwitch
            if (on) {
                if (occupied) return@SettingsSwitch
                enrolling = true
                failed = false
                scope.launch {
                    val headers = AgentManagerAccess.enable(app, client, url)
                    val grant = AgentManagerAccess.grants(app)[client]
                    var saved = false
                    try {
                        if (grant == null || withTimeoutOrNull(9000) {
                            AgentManagerAccess.acknowledged.first { grant in it }
                        } == null || !canSave || url != AgentManagerAccess.endpoint() ||
                            AgentManagerAccess.grants(app)[client] != grant || readChrootModeSync(app)) {
                            failed = true
                            return@launch
                        }
                        currentChange(url, headers)
                        saved = true
                    } finally {
                        if (!saved && AgentManagerAccess.grants(app)[client] == grant)
                            AgentManagerAccess.revoke(app, client)
                        enrolling = false
                    }
                }
            } else {
                AgentManagerAccess.revoke(app, client)
                if (match) change(url, null)
            }
        }, enabled = !enrolling && (enabled || ready && !occupied), hint = when {
            enrolling -> L.common.connecting
            failed -> L.acp.managerError
            collision -> L.acp.managerConflict
            ready && enabled && !match -> L.acp.managerMissing
            ready && !enabled && match -> L.acp.managerDetached
            else -> L.acp.managerExplanation
        }, modifier = modifier)
    }
    return match && enabled
}
