package ai.antigem.ui.settings.agents

import ai.antigem.data.agent.acp.AcpChatBackend
import ai.antigem.data.agent.acp.AcpListing
import ai.antigem.data.local.TermuxAcpSetup
import ai.antigem.data.local.UbuntuSetup
import ai.antigem.i18n.L
import ai.antigem.ui.chat.ProfileField
import ai.antigem.ui.chat.ProfileLabel
import ai.antigem.ui.chat.TermuxCommand
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

/** A separate approval covers Termux packages and user-managed files. Selecting
 * an agent or its runtime only reads the local installation state. */
@Composable internal fun TermuxAgentControls(
    backend: AcpChatBackend, item: AcpListing, proceed: () -> Unit, assist: @Composable (String?) -> Unit,
) {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var revision by remember(item) { mutableIntStateOf(0) }
    var plan by remember(item) { mutableStateOf<TermuxAcpSetup.Plan?>(null) }
    var review by remember(item) { mutableStateOf(false) }
    var manual by remember(item) { mutableStateOf(false) }
    var archive by remember(item) { mutableStateOf("") }
    var failure by remember(item) { mutableStateOf<String?>(null) }
    var job by remember(item) { mutableStateOf<Job?>(null) }
    var phase by remember(item) { mutableStateOf("") }
    val next by rememberUpdatedState(proceed)
    LaunchedEffect(item, revision) {
        if (!backend.termuxArm64()) return@LaunchedEffect
        try {
            plan = withContext(Dispatchers.IO) { TermuxAcpSetup.inspect(app, item) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failure = "setup_failed" }
    }
    val current = plan
    if (current == null) {
        if (failure == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else Text(L.acp.termuxTemplateError, color = MaterialTheme.colorScheme.error)
        return
    }
    if (!current.termux) {
        Text(L.settings.dialog.installTheLocalEnvironmentFirst)
        return
    }
    if (job?.isActive == true) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(if (phase == "environment") L.acp.termuxInstallingTools else L.acp.installProgress,
            Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        TextButton(onClick = { job?.cancel() }) { Text(L.common.cancel) }
        return
    }
    val pkg = current.pkg
    val local = current.installPackage && pkg?.local == true
    val tools = current.missing.joinToString(" ")
    val label = when {
        current.installPackage -> L.acp.installAgent
        current.needsSetup -> L.acp.termuxPrepareTools
        current.id == "opencode" -> L.acp.termuxUseOpenCode
        current.prepared -> L.acp.usePrepared
        else -> L.acp.installAgent
    }
    when (current.id) {
        "kilo" -> Text(L.acp.kiloRecipe)
        "docker-agent" -> Text(L.acp.dockerRecipe)
        "command-code" -> Text(L.acp.commandCodeRecipe)
    }
    if (local) {
        Text(L.acp.termuxLocalArchive, style = MaterialTheme.typography.bodySmall)
        ProfileField(L.acp.trustedArchivePath, archive, limit = 2048) { archive = it }
    }
    if (tools.isNotBlank()) {
        ProfileLabel(L.acp.requiredTools, tools)
    }
    if (current.conflict) Text(L.acp.termuxConflict, color = MaterialTheme.colorScheme.error)
    failure?.let { code ->
        val message = when (code) {
            "busy" -> L.acp.setupBusy
            "changed" -> L.acp.ubuntuChanged
            "program_missing" -> L.acp.archiveMissing
            "conflict" -> L.acp.termuxConflict
            "missing_tools" -> L.acp.toolsFailed
            else -> L.acp.termuxFailed
        }
        Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
    }
    if (!current.conflict) {
        Button(modifier = Modifier.fillMaxWidth(), enabled = !local || archive.trim().startsWith("/"),
            onClick = { if (current.needsSetup) review = true else next() }) { Text(label) }
    }
    assist(failure ?: if (current.conflict) "conflict" else null)
    if (current.needsSetup || current.conflict) {
        TextButton(onClick = { manual = !manual }) {
            Text(if (manual) L.acp.lessDetails else L.acp.terminalOption)
        }
        if (manual) {
            val steps = buildList {
                if (tools.isNotEmpty()) add("pkg install $tools")
                if (current.installPackage) {
                    val file = if (local) " /path/to/archive.tar.gz" else ""
                    add("bash \"\$PREFIX/../acp-termux/prepare.sh\" ${current.id}$file")
                }
            }
            if (steps.isNotEmpty()) TermuxCommand(steps.joinToString(" && "))
            TextButton(onClick = { failure = null; revision++ }) { Text(L.acp.checkStatus) }
        }
    }
    if (review) AlertDialog(onDismissRequest = { review = false },
        title = { Text(label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(listOfNotNull(item.name, pkg?.version).joinToString(" · "), style = MaterialTheme.typography.titleMedium)
                if (tools.isNotEmpty()) {
                    Text(L.acp.termuxToolsRisk)
                    ProfileLabel(L.acp.requiredTools, tools)
                }
                if (current.installPackage && pkg != null) {
                    Text(L.acp.termuxPackageRisk)
                    if (local) {
                        Text(L.acp.termuxLocalArchive)
                        ProfileLabel(L.acp.localCopy, archive.trim())
                    } else if (pkg.format != "lock") ProfileLabel(L.acp.sourceOrigin, pkg.source)
                    if (pkg.runner == "extra") Text(L.acp.termuxPrivateLibs)
                    if (pkg.locked) Text(L.acp.termuxLocked)
                    var details by remember { mutableStateOf(false) }
                    TextButton(onClick = { details = !details }) {
                        Text(if (details) L.acp.lessDetails else L.acp.moreDetails)
                    }
                    if (details) {
                        ProfileLabel(L.acp.destination, "~/.antigem-acp-termux/" + pkg.folder)
                        ProfileLabel(if (pkg.format == "lock") L.acp.packageLocked else "SHA-256", pkg.digest)
                        ProfileLabel(L.acp.program, pkg.entry)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                review = false
                failure = null
                if (!backend.termuxArm64()) { failure = "changed"; return@Button }
                phase = if (tools.isEmpty()) "package" else "environment"
                job = UbuntuSetup.launchOnce(scope, { failure = "busy" }) {
                    try {
                        val result = TermuxAcpSetup.prepare(app, item, current, archive.trim(), backend.termuxArm64) {
                            withContext(Dispatchers.Main) { phase = it }
                        }
                        if (result != "ready") failure = result
                        else if (backend.termuxArm64()) next() else failure = "changed"
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { failure = "setup_failed" }
                    finally { job = null; revision++ }
                }
            }) { Text(if (current.installPackage) L.acp.stage else L.acp.termuxPrepareTools) }
        },
        dismissButton = { TextButton(onClick = { review = false }) { Text(L.common.cancel) } })
}
