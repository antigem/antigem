package ai.antigem.ui.settings.agents

import ai.antigem.i18n.L
import ai.antigem.ui.chat.AcpRecoverySheet
import ai.antigem.ui.chat.AcpStorageSheet
import ai.antigem.ui.chat.ChatViewModel
import ai.antigem.ui.settings.SettingsSection
import ai.antigem.ui.settings.SettingsRow
import ai.antigem.ui.settings.SettingsRowItem
import ai.antigem.ui.settings.components.settingsCardColor
import ai.antigem.ui.settings.home.homeAccents
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Hub
import ai.antigem.ui.settings.components.SettingsCardRow
import ai.antigem.ui.settings.components.SettingsSwitch
import ai.antigem.ui.settings.navigation.SettingsNavigation
import ai.antigem.ui.settings.search.SearchableSetting
import ai.antigem.ui.settings.search.searchableSetting
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Android LOCAL. No bridge calls, native agent enablement or remote edits
 * are required to view support information or inspect this device's data. */
@Composable internal fun AcpSettingsPage(vm:ChatViewModel,nav:SettingsNavigation){
    val backend=vm.acp
    val tools by backend.showTools.collectAsState()
    val activity by backend.showActivity.collectAsState()
    val thoughts by backend.showThoughts.collectAsState()
    var storage by remember(backend){mutableStateOf(false)}
    var help by remember(backend){mutableStateOf(false)}
    AgentColumn {
        AgentCard {
            SearchableSetting(SettingsSection.ACP_AGENTS,L.acp.settingsStart,hint=L.acp.settingsLocal,keywords="agent client protocol setup stdio"){
                Text(L.acp.settingsStart,style=MaterialTheme.typography.titleMedium)
            }
            Text(L.acp.settingsLocal)
        }
        val fill=settingsCardColor()
        val accents=homeAccents()
        SearchableSetting(SettingsSection.ACP_AGENTS,L.acp.catalog,keywords="directory profile install account"){
            SettingsRow(SettingsRowItem(Icons.Outlined.Hub,accents[0],L.acp.catalog){
                nav.guardedAction {
                    nav.done()
                    vm.requestViewMode("CHAT")
                    backend.browse()
                }
            },0,1,fill)
        }
        Column {
            SettingsCardRow(0,4){
                SearchableSetting(SettingsSection.ACP_AGENTS,L.acp.settingsPrivacy,hint=L.acp.settingsPrivacyHint,keywords="private visibility"){
                    Column(Modifier.padding(16.dp)){
                        Text(L.acp.settingsPrivacy,style=MaterialTheme.typography.titleMedium)
                        Text(L.acp.settingsPrivacyHint,style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
            SettingsCardRow(1,4){
                SettingsSwitch(L.acp.showTools,tools,{backend.showTools.value=it},
                    modifier=Modifier.searchableSetting(SettingsSection.ACP_AGENTS,L.acp.showTools,keywords="tools cards"))
            }
            SettingsCardRow(2,4){
                SettingsSwitch(L.acp.showActivity,activity,{backend.showActivity.value=it},
                    modifier=Modifier.searchableSetting(SettingsSection.ACP_AGENTS,L.acp.showActivity,keywords="activity timeline"))
            }
            SettingsCardRow(3,4){
                SettingsSwitch(L.acp.showThoughts,thoughts,{backend.showThoughts.value=it},
                    modifier=Modifier.searchableSetting(SettingsSection.ACP_AGENTS,L.acp.showThoughts,keywords="reasoning privacy"))
            }
        }
        Column {
            SearchableSetting(SettingsSection.ACP_AGENTS,L.acp.settingsStorage,hint=L.acp.settingsStorageHint,
                keywords="clear transcript hidden draft data"){
                SettingsRow(SettingsRowItem(Icons.Outlined.History,accents[1],L.acp.settingsStorage){storage=true},0,2,fill)
            }
            SearchableSetting(SettingsSection.ACP_AGENTS,L.acp.recoveryTitle,hint=L.acp.recoveryHint,
                keywords="diagnostics support repair troubleshoot export"){
                SettingsRow(SettingsRowItem(Icons.AutoMirrored.Outlined.HelpOutline,accents[2],L.acp.recoveryTitle){help=true},1,2,fill)
            }
        }
    }
    if(storage)AcpStorageSheet(backend){storage=false}
    if(help)AcpRecoverySheet(backend){help=false}
}
