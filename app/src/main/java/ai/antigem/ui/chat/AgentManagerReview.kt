package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.*
import ai.antigem.i18n.L
import ai.antigem.ui.settings.agents.AgentCard
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private fun AgentReview.actionLabel() = when (stage) {
    "test" -> L.acp.testApprove
    "activate" -> L.acp.activate
    "acquire" -> L.acp.acquire
    "stage" -> L.acp.stage
    "done" -> L.common.done
    "failed" -> L.common.close
    else -> when (proposal.action) {
        "show" -> L.acp.managerShow
        "hide" -> L.acp.managerHide
        "test" -> L.acp.testConnection
        "repair" -> L.acp.managerRepair
        else -> L.acp.managerInstall
    }
}

@Composable internal fun AgentManagerReviewPage(
    manager: AgentManager, state: AgentReview, active: Boolean, back: () -> Unit,
) {
    val p = state.proposal
    BackHandler(enabled = active, onBack = back)
    var archive by remember(p.ticket) { mutableStateOf<android.net.Uri?>(null) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri?.scheme == "content") archive = uri
    }
    val finished = state.stage in setOf("done", "failed")
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
            AcpHeading(L.acp.agentManager, true, back)
            key(state.stage) {
                Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 620.dp).fillMaxWidth()
                    .verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AgentCard {
                        Text(state.draft?.label ?: p.label, style = MaterialTheme.typography.titleLarge)
                        ProfileLabel(L.acp.managerRequested, p.caller)
                        if (p.action in setOf("install", "connect", "repair")) {
                            ProfileLabel(L.acp.runIn, if (p.ubuntu) L.acp.ubuntuName else L.acp.termuxName)
                        }
                        if (p.action !in setOf("show", "hide")) {
                            ProfileLabel(L.acp.projectPath, state.draft?.project ?: p.project.ifBlank { L.acp.managerNoProject })
                        }
                    }
                    AgentCard {
                        when {
                            state.problem != null -> {
                                Text(when (state.problem) {
                                    "offline" -> L.acp.bridgeUnavailable
                                    "busy" -> L.acp.setupBusy
                                    "stale", "changed", "installation_stale" -> L.acp.reviewChanged
                                    "installation_integrity" -> L.acp.dependenciesChanged
                                    "workspace_unavailable" -> L.acp.folderHint
                                    "executable_unavailable", "program_missing" -> L.acp.programMissing
                                    "startup_failed" -> L.acp.ubuntuStartFailed
                                    else -> L.acp.managerFailed
                                }, color = MaterialTheme.colorScheme.error)
                                ProfileLabel(L.acp.managerDetails, state.problem)
                            }
                            finished -> {
                                if (state.protocol != null) Text(L.acp.managerChecked + " · ACP v" + state.protocol)
                                Text(when (p.action) {
                                    "hide" -> L.acp.managerHide + " · " + L.common.done
                                    "test" -> L.common.done
                                    else -> L.acp.managerAdded
                                })
                            }
                            state.test != null -> {
                                Text(L.acp.testWarning)
                                AcpLaunchFacts(state.test)
                                if (p.action != "test") Text(L.acp.managerAdd)
                            }
                            state.version != null -> {
                                val step = when (state.stage) {
                                    "acquire" -> AcpInstallStep.ACQUIRE
                                    "stage" -> AcpInstallStep.STAGE
                                    else -> AcpInstallStep.ACTIVATE
                                }
                                AcpInstallFacts(step, state.version)
                                if (step == AcpInstallStep.ACTIVATE) Text(L.acp.managerAdd)
                            }
                            else -> {
                                if (p.action == "repair") Text(L.acp.managerKeep)
                                p.item?.let { item ->
                                    ProfileLabel(L.acp.release, item.name + " · " + item.version.orEmpty())
                                    item.terms?.let { ProfileLabel(L.acp.license, it) }
                                    val pkg = p.native?.pkg
                                    val source = p.guest?.agent?.origin ?: pkg?.source
                                    if (source != null && source != "local") ProfileLabel(L.acp.sourceOrigin, source)
                                    val digest = p.guest?.agent?.digest ?: pkg?.digest
                                    if (digest != null) ProfileLabel("SHA-256", digest)
                                    if (p.native?.installPackage == true) Text(L.acp.termuxPackageRisk)
                                    if (pkg?.runner == "extra") Text(L.acp.termuxPrivateLibs)
                                }
                                if (p.ubuntu) Text(L.acp.ubuntuBoundary)
                                p.native?.missing?.takeIf { it.isNotEmpty() }?.let {
                                    Text(L.acp.termuxToolsRisk)
                                    ProfileLabel(L.acp.requiredTools, it.joinToString(" "))
                                }
                                if (p.program.isNotBlank()) {
                                    ProfileLabel(L.acp.program, p.program)
                                    ProfileLabel(L.acp.argumentList, p.args.joinToString("\n"))
                                }
                                if (p.needsArchive) {
                                    Text(L.acp.termuxLocalArchive)
                                    OutlinedButton(enabled = !state.busy, onClick = { file.launch(arrayOf("*/*")) }) {
                                        Text(L.acp.managerPickFile)
                                    }
                                    archive?.let { ProfileLabel(L.acp.localCopy, it.lastPathSegment.orEmpty()) }
                                }
                            }
                        }
                        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Button(enabled = active && !state.busy && (finished || state.stage != "review" ||
                            !p.needsArchive || archive != null), modifier = Modifier.fillMaxWidth(), onClick = {
                            if (finished) { manager.dismiss(state); back() }
                            else manager.approve(state, archive)
                        }) { Text(state.actionLabel()) }
                        if (!finished) TextButton(onClick = { manager.dismiss(state); back() }) {
                            Text(if (state.busy) L.common.cancel else L.acp.deny)
                        }
                    }
                }
            }
        }
    }
}
