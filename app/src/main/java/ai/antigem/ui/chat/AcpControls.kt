package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.AcpChatBackend
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Shared review for the bundled, local-only ACP example. No tap in the
 * picker constitutes permission to execute a program. */
@Composable
internal fun AcpLaunchDialog(backend: AcpChatBackend, allowLaunch: Boolean = true, select: (String) -> Unit) {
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
    if (browsing) return AcpBrowser(backend, allowLaunch, select)
    val busy by backend.connecting.collectAsState()
    val review by backend.review.collectAsState()
    val failure by backend.launchError.collectAsState()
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
internal fun AcpTurnControls(backend: AcpChatBackend) {
    val request by backend.question.collectAsState()
    val remoteWriter by backend.linkedWriter.collectAsState()
    if(remoteWriter)Text(L.acp.linkHold,color=MaterialTheme.colorScheme.error)
    val agentLabel by backend.agentLabel.collectAsState()
    val example by backend.example.collectAsState()
    val reason by backend.outcome.collectAsState()
    val streaming by backend.isStreaming.collectAsState()
    val current by backend.currentConversation.collectAsState()
    val q = request
    AcpActivityPanel(backend)
    if(!example)ProfileRow{AcpRecoveryButton(backend);AcpThreadButton(backend);AcpBranchesButton(backend);AssignmentsButton(backend);AcpApplicationButton(backend.integrations)}
    val settings by backend.settingsOpen.collectAsState()
    val controls by backend.controls.collectAsState()
    if (!example && current?.readOnly == false) {
        AcpSessionActions(backend,streaming)
        if (controls.held) Text(L.acp.controlsRequired,color=MaterialTheme.colorScheme.error)
        if (settings) AcpSettingsDialog(backend)
    }
    val inbox by backend.decisions.collectAsState()
    if(!example)inbox?.let { AcpInboxButton(it,agentLabel) }
    if (q != null && example) {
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
    } else {
        Text(when {
            current?.readOnly == true -> L.acp.saved
            streaming -> L.acp.working
            reason == "cancelled" -> L.acp.stopped
            reason == "end_turn" -> L.acp.finished
            reason != null -> L.acp.incomplete
            else -> if (example) L.acp.hint else agentLabel
        }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
    }
}
