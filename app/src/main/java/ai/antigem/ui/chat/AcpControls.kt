package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.AcpChatBackend
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Android can open the bundled local example directly. Standalone clients
 * retain their original launch review and version selector. */
@Composable
internal fun AcpLaunchDialog(
    backend: AcpChatBackend, allowLaunch: Boolean = true,
    projectHint: String = "", projects: List<String> = emptyList(),
    createFolder: (suspend () -> String)? = null,
    directExample: Boolean = false, launchFailure: (String) -> Unit = {},
    select: (String) -> Unit
) {
    val link by backend.link.open.collectAsState()
    if(link){
        AcpLinkPanel(backend,allowLaunch)
        return
    }
    val login by backend.login.collectAsState()
    val pending = login
    if (pending != null) {
        if (allowLaunch) AcpAccountDialog(backend,pending,select)
        else LaunchedEffect(pending) { backend.dismissAccount(pending) }
        return
    }
    val mcp by backend.mcpSetup.collectAsState()
    mcp?.let{dialog->
        if(allowLaunch) AcpMcpPicker(backend,dialog,select)
        else LaunchedEffect(dialog){backend.dismissMcp(dialog)}
        return
    }
    val sessions by backend.agentSessions.collectAsState()
    sessions?.let { directory ->
        if (allowLaunch) AcpAgentHistory(backend,directory,select)
        else LaunchedEffect(directory) { backend.dismissSessions(directory) }
        return
    }
    val browsing by backend.browsing.collectAsState()
    if (browsing) return AcpBrowser(backend, allowLaunch, select, directExample = directExample,
        projectHint = projectHint, projects = projects, createFolder = createFolder)
    val busy by backend.connecting.collectAsState()
    val review by backend.review.collectAsState()
    val failure by backend.launchError.collectAsState()
    if (directExample) {
        LaunchedEffect(review, busy, failure, allowLaunch) {
            if (busy) return@LaunchedEffect
            when {
                failure != null -> {
                    launchFailure(failure.orEmpty())
                    backend.dismiss()
                }
                review != null && allowLaunch -> backend.approveLaunch(select)
                review != null -> backend.dismiss()
            }
        }
        return
    }
    val saved by backend.conversations.collectAsState()
    if (!busy && review == null && failure == null) return
    AlertDialog(
        onDismissRequest = backend::dismiss,
        title = { Text(L.acp.example) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    failure != null -> Text(failure.orEmpty(), color = MaterialTheme.colorScheme.error)
                    else -> review?.let { plan ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text("ACP v2 Preview", Modifier.weight(1f))
                            Switch(checked = plan.dialect == 2, modifier = Modifier.semantics { contentDescription = "ACP v2 Preview" },
                                onCheckedChange = { backend.reviewExample(if (it) 2 else 1) })
                        }
                        Text(L.acp.explanation)
                        Text(plan.program + " --acp-fixture", style = MaterialTheme.typography.bodySmall)
                        Text(plan.folder, style = MaterialTheme.typography.bodySmall)
                        Text("SHA-256 · " + plan.fingerprint, style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (!busy && saved.isNotEmpty()) {
                    HorizontalDivider()
                    Text(L.acp.recent, style = MaterialTheme.typography.titleSmall)
                    saved.take(10).forEach { item ->
                        TextButton(onClick = { backend.dismiss(); select(item.id) }) {
                            Text(item.title + " · " + item.id.takeLast(6))
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (failure != null) TextButton(onClick = { backend.startNewChat() }) { Text(L.common.retry) }
            else Button(enabled = review != null && !busy, onClick = { backend.approveLaunch(select) }) {
                Text(L.acp.launch)
            }
        },
        dismissButton = { TextButton(onClick = backend::dismiss) { Text(L.common.cancel) } }
    )
}

@Composable
internal fun AcpTurnControls(backend: AcpChatBackend, menu: MutableState<Boolean>? = null) {
    val request by backend.question.collectAsState()
    val remoteWriter by backend.linkedWriter.collectAsState()
    if(remoteWriter)Text(L.acp.linkHold,color=MaterialTheme.colorScheme.error)
    val agentLabel by backend.agentLabel.collectAsState()
    val example by backend.example.collectAsState()
    val reason by backend.outcome.collectAsState()
    val streaming by backend.isStreaming.collectAsState()
    val current by backend.currentConversation.collectAsState()
    val q = request
    val localMenu = remember(current?.id) { mutableStateOf(false) }
    var more by (menu ?: localMenu)
    var link by remember(current?.id) { mutableStateOf(false) }
    if (menu == null) {
        // Standalone panes have no host chat menu.
        AcpActivityPanel(backend) {
            if (!example) TextButton(onClick = { more = true }) { Text(L.acp.moreActions) }
        }
    } else {
        val inspect by backend.inspector.collectAsState()
        if (inspect) AcpInspector(backend, backend.activity.collectAsState().value)
        val mediaError by backend.mediaError.collectAsState()
        mediaError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    if (!example) {
        // Notifications and specialist decisions remain live even while the menu is closed.
        AcpThreadActivity(backend)
        AssignmentActivity(backend)
        if (more) {
            fun close() { more = false }
            Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(Modifier.padding(12.dp).widthIn(max = 620.dp).fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        AcpHeading(L.acp.moreActions, true, ::close)
                        if (menu != null) AcpPendingMedia(backend)
                        if (current?.readOnly == false) {
                            AcpSessionActions(backend, streaming, ::close) { close(); link = true }
                        }
                        AcpGroup {
                            val thread by backend.thread.collectAsState()
                            thread?.let { owner ->
                                val index by owner.index.collectAsState()
                                AcpLinkRow(Icons.Outlined.Group, L.acp.thread + " · " + index.people.size,
                                    Modifier.testTag("acp-thread")) { close(); owner.open.value = true }
                            }
                            AcpBranchesButton(backend)
                            val assignments by backend.assignments.collectAsState()
                            assignments?.let { work ->
                                val rows by work.rows.collectAsState()
                                val pending = rows.count { it.ready }
                                AcpLinkRow(Icons.AutoMirrored.Outlined.Assignment,
                                    L.acp.assignments + if (pending > 0) " · $pending" else "") {
                                    close()
                                    work.open.value = true
                                }
                            }
                            AcpApplicationButton(backend.integrations, ::close)
                            AcpRecoveryButton(backend, menu = true)
                        }
                    }
                }
            }
        }
        val id = current?.id
        if (link && id != null) AcpLinkDialog(backend, id) { link = false }
    }
    val settings by backend.settingsOpen.collectAsState()
    val controls by backend.controls.collectAsState()
    if (!example && current?.readOnly == false) {
        if (controls.held) Text(L.acp.controlsRequired,color=MaterialTheme.colorScheme.error)
        if (settings) AcpSettingsDialog(backend)
    }
    val inbox by backend.decisions.collectAsState()
    if (menu != null || !example) inbox?.let { AcpInboxButton(it, agentLabel, showButton = menu == null) }
    if (q != null && example && menu == null) {
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.fillMaxWidth().padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(agentLabel, style = MaterialTheme.typography.labelLarge)
                Text(q.title, style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { backend.answer(q.ticket, false) }) { Text(L.acp.deny) }
                    Button(onClick = { backend.answer(q.ticket, true) }) { Text(L.acp.allowOnce) }
                }
            }
        }
    } else if (q == null && current?.readOnly == false && !streaming) {
        val notice = when {
            reason == "cancelled" -> L.acp.stopped
            reason != null && reason != "end_turn" -> L.acp.incomplete
            menu == null && example && reason == null -> L.acp.hint
            else -> null
        }
        if (notice != null) Text(notice, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
    }
}
