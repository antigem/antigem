package ai.antigem.ui.settings.agents

import ai.antigem.i18n.L
import ai.antigem.ui.chat.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.ui.settings.components.settingsToggle
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import ai.antigem.ui.components.AgentLogo
import ai.antigem.ui.components.label
import ai.antigem.data.agent.acp.AcpListing
import ai.antigem.data.agent.acp.AcpHostFacts
import ai.antigem.data.agent.acp.termuxSeed
import androidx.compose.ui.platform.LocalContext
import ai.antigem.domain.model.AgentKind
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.FolderOpen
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

/** This device owns picker visibility. Never add ACP to the native server restart set. */
@Composable
internal fun AcpSelection(vm: ChatViewModel, nav: SettingsNavigation) {
    val profiles by vm.acpPicker.profiles.collectAsState()
    val shown by vm.acpPicker.enabled.collectAsState()
    val agents by vm.enabledAgents.collectAsState()
    val names = profiles.pickerNames(agents.map { it.label() })
    val fill = settingsCardColor()
    val accents = homeAccents()
    Column {
        SettingsCardRow(0, profiles.size + 2) {
            SearchableSetting(SettingsSection.AGENT_SELECTION, L.acp.pickerTitle, hint = L.acp.pickerHint,
                keywords = "ACP enable profile new chat") {
                Column(Modifier.padding(16.dp)) {
                    Text(L.acp.pickerTitle, style = MaterialTheme.typography.titleMedium)
                    Text(L.acp.pickerHint, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        profiles.forEachIndexed { index, profile ->
            SettingsCardRow(index + 1, profiles.size + 2, separatorStart = 56.dp) {
                val checked = profile.id in shown
                val enabled = profile.configured || checked
                Row(Modifier.fillMaxWidth()
                    .settingsToggle(checked, { vm.acpPicker.show(profile.id, it) }, Role.Checkbox, enabled)
                    .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    AgentLogo(AgentKind.ACP, Modifier.size(24.dp))
                    Column(Modifier.weight(1f)) {
                        Text(names.getValue(profile.id), style = MaterialTheme.typography.titleMedium)
                        if (!profile.configured) Text(L.acp.finishSetup, style = MaterialTheme.typography.bodySmall)
                    }
                    Checkbox(checked, onCheckedChange = null, enabled = enabled)
                }
            }
        }
        SettingsRow(SettingsRowItem(Icons.Outlined.Hub, accents[0], L.acp.settingsTitle) {
            nav.open(SettingsSection.ACP_AGENTS)
        }, profiles.size + 1, profiles.size + 2, fill)
    }
}

/** Settings stays on the original page during edits. Launches use a separate chat review. */
@Composable internal fun AcpSettingsPage(vm:ChatViewModel,nav:SettingsNavigation){
    val backend=vm.acp
    val tools by backend.showTools.collectAsState()
    val activity by backend.showActivity.collectAsState()
    val thoughts by backend.showThoughts.collectAsState()
    var storage by remember(backend){mutableStateOf(false)}
    var help by remember(backend){mutableStateOf(false)}
    val profiles by vm.acpPicker.profiles.collectAsState()
    var browsing by remember(backend) { mutableStateOf(false) }
    var addingExisting by remember(backend) { mutableStateOf(false) }
    var editor by remember(backend) { mutableStateOf<AcpEditor?>(null) }
    val local = !AuthPreferences.currentRemoteMode
    val folders by ai.antigem.data.daemon.IdeDaemonManager.projects.collectAsState()
    val projects = remember(folders, local) {
        if (local) folders.map { it.path }.filter { it.startsWith("/") }.distinct() else emptyList()
    }
    val createFolder = rememberAcpFolder(vm, local)
    val library by produceState<ai.antigem.data.agent.acp.AcpLibrary?>(null, backend, browsing, profiles.isNotEmpty()) {
        if (!browsing && profiles.isNotEmpty()) value = withContext(Dispatchers.IO) {
            runCatching { backend.catalog.library() }.getOrNull()
        }
    }
    fun manage() {
        browsing = false
        editor = null
        nav.open(SettingsSection.AGENT_SELECTION)
    }
    fun newProgram(document: kotlinx.serialization.json.JsonObject? = null) {
        addingExisting = false
        editor = AcpEditor(backend.profiles, library = library, projectHint = acpProjectSuggestion(), projects = projects).apply {
            if (document == null) newProfile()
            else open(ai.antigem.data.agent.acp.AcpDraft(document = document, project = projectHint))
        }
    }
    if (browsing) AcpBrowser(backend, local, settings = true, projectHint = acpProjectSuggestion(), projects = projects,
        close = { browsing = false }, select = {}, manage = ::manage, createFolder = createFolder,
        ubuntuSetup = { item, open ->
            UbuntuAgentControls(backend, item, assist = { failure ->
                AgentSetupAssistant(vm, nav, item, "ubuntu", failure)
            }, open = open)
        },
        termuxSetup = { item, proceed ->
            TermuxAgentControls(backend, item, proceed) { failure ->
                AgentSetupAssistant(vm, nav, item, "termux", failure)
            }
        })
    if (addingExisting && local && backend.termuxArm64()) {
        ExistingAgentDialog(backend, { newProgram(it) }, { addingExisting = false })
    }
    editor?.let { current ->
        AcpProfileDialog(current, local, start = {}, settings = true, manage = ::manage, createFolder = createFolder) { editor = null }
    }
    AgentColumn {
        AgentCard {
            SearchableSetting(SettingsSection.ACP_AGENTS,L.acp.settingsStart,hint=L.acp.settingsLocal,keywords="agent client protocol setup stdio"){
                Text(L.acp.settingsStart,style=MaterialTheme.typography.titleMedium)
            }
            Text(L.acp.settingsLocal)
        }
        val fill=settingsCardColor()
        val accents=homeAccents()
        Column {
            SearchableSetting(SettingsSection.ACP_AGENTS, L.acp.catalog, keywords = "directory install registry packages Termux PRoot Ubuntu") {
                SettingsRow(SettingsRowItem(Icons.Outlined.Hub, accents[0], L.acp.catalog) {
                    browsing = true
                }, 0, 3, fill)
            }
            SearchableSetting(SettingsSection.ACP_AGENTS, L.acp.addExisting, keywords = "custom manual command stdio") {
                SettingsRow(SettingsRowItem(Icons.Outlined.Add, accents[1], L.acp.addExisting) {
                    if (local && backend.termuxArm64()) addingExisting = true else newProgram()
                }, 1, 3, fill)
            }
            SearchableSetting(SettingsSection.ACP_AGENTS, L.acp.profiles, keywords = "saved configuration edit import") {
                SettingsRow(SettingsRowItem(Icons.Outlined.FolderOpen, accents[2], L.acp.profiles) {
                    editor = AcpEditor(backend.profiles, library = library, projectHint = acpProjectSuggestion(), projects = projects)
                }, 2, 3, fill)
            }
        }
        if (profiles.isNotEmpty()) {
            val agents by vm.enabledAgents.collectAsState()
            val names = profiles.pickerNames(agents.map { it.label() })
            Column {
                profiles.forEachIndexed { index, profile ->
                    SettingsRow(SettingsRowItem(Icons.Outlined.Tune, accents[1], names.getValue(profile.id)) {
                        editor = AcpEditor(backend.profiles, library = library, projects = projects).apply { open(profile) }
                    }, index, profiles.size, fill)
                }
            }
        }
        SettingsRow(SettingsRowItem(Icons.Outlined.Tune, accents[0], L.settings.home.selection) {
            nav.open(SettingsSection.AGENT_SELECTION)
        }, 0, 1, fill)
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

/** Only signed catalog identifiers and local failure codes enter the editable
 * draft. Never insert untrusted README text, paths, logs or credentials. */
@Composable private fun AgentSetupAssistant(
    vm: ChatViewModel, nav: SettingsNavigation, item: AcpListing, environment: String, failure: String?,
) {
    if (item.termuxSeed(AcpHostFacts("termux", "aarch64")) == null || !vm.acp.termuxArm64()) return
    val context = LocalContext.current.applicationContext
    val generation by AgentManagerAccess.changes.collectAsState()
    val allowed = remember(generation) { AgentManagerAccess.grants(context).keys }
    val enabled by vm.enabledAgents.collectAsState()
    val choices = enabled.filter { it.name.lowercase() in allowed }
    var expanded by remember(item, environment) { mutableStateOf(false) }
    var error by remember(item, environment) { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }) {
        Text(if (failure == null) L.settings.setupWithAi.setUpWithAi else L.acp.managerFix)
    }
    if (!expanded) return
    Text(if (choices.isEmpty()) L.acp.managerEnable else L.acp.managerDraft, style = MaterialTheme.typography.bodySmall)
    if (error) Text(L.capture.chatOpenFailed, color = MaterialTheme.colorScheme.error)
    choices.forEach { agent ->
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
            if (vm.sharedDraft.value != null || !vm.acp.termuxArm64() || agent !in vm.enabledAgents.value ||
                agent.name.lowercase() !in AgentManagerAccess.grants(context)) {
                error = true
                return@OutlinedButton
            }
            // i18n: off
            val goal = if (failure == null) "Set up" else "Diagnose and fix"
            val reason = failure?.takeIf { it.matches(Regex("[a-z_]{1,48}")) }?.let { " Previous step returned $it." }.orEmpty()
            val prompt = "$goal the ACP agent ${item.id} in $environment on this phone.$reason " +
                "Read agent_manager_guide first, inspect the environment, propose the setup and check the result. " +
                "Use Agent Manager for changes and leave my existing agents intact."
            // i18n: on
            val before = vm.currentConversation.value?.id
            vm.startNewChat(agent)
            val chat = vm.currentConversation.value
            if (chat == null || chat.id == before || chat.agent != agent || chat.isCloud) {
                error = true
                return@OutlinedButton
            }
            nav.done()
            vm.stageShare(agent, chat.id, emptyList(), prompt)
        }) { Text(agent.label()) }
    }
}
