package ai.antigem.ui.settings.agents

import ai.antigem.data.agent.acp.*
import ai.antigem.data.local.UbuntuAcpSetup
import ai.antigem.data.local.UbuntuSetup
import ai.antigem.i18n.L
import ai.antigem.ui.chat.*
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
import kotlinx.serialization.json.JsonObject

@Composable internal fun ExistingAgentDialog(
    backend: AcpChatBackend, open: (JsonObject?) -> Unit, close: () -> Unit,
) {
    var ubuntu by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = close,
        title = { Text(L.acp.addExisting) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AcpEnvironmentChoice(ubuntu) { ubuntu = it }
                if (ubuntu) UbuntuAgentControls(backend, null) { open(it) }
                else Text(L.acp.programHint)
            }
        },
        confirmButton = {
            if (!ubuntu) Button(onClick = { open(null) }) { Text(L.acp.useTermux) }
        },
        dismissButton = { TextButton(onClick = close) { Text(L.common.cancel) } })
}

private fun setupStatus(status: String): String = when (status) {
    "environment" -> L.acp.ubuntuEnvironment
    "ubuntu" -> L.acp.ubuntuInstalling
    "checking" -> L.acp.ubuntuChecking
    "runtime" -> L.acp.ubuntuRuntime
    "package" -> L.acp.ubuntuAgentInstalling
    "startup_failed" -> L.acp.ubuntuStartFailed
    "ubuntu_failed" -> L.acp.ubuntuInstallFailed
    "program_missing" -> L.acp.ubuntuProgramMissing
    "integrity" -> L.acp.ubuntuIntegrity
    "legacy", "conflict" -> L.acp.ubuntuConflict
    "changed" -> L.acp.ubuntuChanged
    "busy" -> L.settings.setup.runOther
    "invalid" -> L.acp.badConfig
    "download_failed" -> L.acp.ubuntuDownloadFailed
    else -> L.acp.ubuntuFailed
}

@Composable internal fun UbuntuAgentControls(
    backend: AcpChatBackend, item: AcpListing?, assist: @Composable (String?) -> Unit = {}, open: (JsonObject) -> Unit,
) {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var revision by remember(item) { mutableIntStateOf(0) }
    var plan by remember(item) { mutableStateOf<UbuntuAcpSetup.Plan?>(null) }
    var failure by remember(item) { mutableStateOf<String?>(null) }
    var status by remember(item) { mutableStateOf<String?>(null) }
    var job by remember(item) { mutableStateOf<Job?>(null) }
    var review by remember(item) { mutableStateOf(false) }
    var preferExisting by remember(item) { mutableStateOf(false) }
    val source = item?.termuxSeed(AcpHostFacts("termux", "aarch64"))
    val linux = source?.routes?.singleOrNull { it.target == "linux-aarch64" }
    var program by remember(item) { mutableStateOf(linux?.command?.substringAfterLast('/').orEmpty()) }
    var arguments by remember(item) {
        mutableStateOf((linux ?: source?.routes?.singleOrNull())?.args.orEmpty().joinToString("\n"))
    }

    LaunchedEffect(item, revision) {
        if (!backend.termuxArm64()) return@LaunchedEffect
        try {
            plan = withContext(Dispatchers.IO) { UbuntuAcpSetup.inspect(app, item) }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { failure = "setup_failed" }
    }

    val snapshot = plan
    if (snapshot == null) {
        if (failure == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else Text(L.acp.ubuntuFailed, color = MaterialTheme.colorScheme.error)
        return
    }
    if (!snapshot.termuxPresent) {
        Text(L.settings.dialog.installTheLocalEnvironmentFirst)
        return
    }
    val pkg = snapshot.agent.takeUnless { preferExisting }
    val needUbuntu = !snapshot.ubuntuPresent || !snapshot.distroPresent
    val setupOnly = pkg == null && program.isBlank() && needUbuntu
    val customProgram = program.trim()
    val active = job?.isActive == true
    val environment = if (snapshot.ubuntuPresent) L.acp.ubuntuReuse else L.acp.ubuntuCreate
    if (active) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(setupStatus(status ?: "checking"), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        TextButton(onClick = { job?.cancel() }) { Text(L.common.cancel) }
        return
    }
    assist(failure)
    if (failure == null) {
        Text(if (snapshot.ubuntuPresent) L.acp.ubuntuFound else L.acp.ubuntuCreate,
            style = MaterialTheme.typography.bodyMedium)
    }
    if (pkg == null) {
        Text(L.acp.ubuntuExistingHint, style = MaterialTheme.typography.bodySmall)
        if (snapshot.ubuntuPresent && failure != "startup_failed") TermuxCommand("proot-distro login ubuntu")
        ProfileField(L.acp.ubuntuProgram, program, limit = 512) { program = it; failure = null }
        ProfileField(L.acp.ubuntuArguments, arguments, lines = 4, limit = 4096) { arguments = it; failure = null }
        if (program.isNotEmpty() && !UbuntuAcpSetup.validCommand(customProgram))
            Text(L.acp.ubuntuInvalidCommand, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    } else if (failure == null) {
        Text(if (snapshot.installed) L.acp.ubuntuPrepared else L.acp.ubuntuUnverified,
            style = MaterialTheme.typography.bodySmall)
    }
    failure?.let {
        Text(setupStatus(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error)
        if (it == "startup_failed") TermuxCommand("proot-distro login --isolated --user 1000:1000 ubuntu -- /usr/bin/true")
    }
    Button(modifier = Modifier.fillMaxWidth(),
        enabled = pkg != null || setupOnly || UbuntuAcpSetup.validCommand(customProgram),
        onClick = { review = true }) {
        Text(if (setupOnly) L.acp.ubuntuSetupOnly else L.acp.ubuntuReview)
    }
    if (snapshot.agent != null) {
        TextButton(onClick = { preferExisting = !preferExisting; failure = null }) {
            Text(if (preferExisting) L.acp.ubuntuUsePackage else L.acp.ubuntuUseExisting)
        }
    }

    if (review) AlertDialog(onDismissRequest = { review = false },
        title = { Text(L.acp.ubuntuReview) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (item != null) Text(listOfNotNull(item.name, pkg?.version).joinToString(" · "),
                    style = MaterialTheme.typography.titleMedium)
                Text(environment)
                if (!snapshot.distroPresent) Text(L.acp.ubuntuDistro)
                if (pkg != null) {
                    if (!snapshot.installed) {
                        Text(when (pkg.type) {
                            "npm" -> L.acp.ubuntuNpm
                            "python" -> L.acp.ubuntuPython
                            "zip" -> L.acp.ubuntuZip
                            "brotli" -> L.acp.ubuntuBrotli
                            else -> L.acp.ubuntuArchive
                        })
                        ProfileLabel(L.acp.sourceOrigin, pkg.origin)
                    }
                    Text(L.acp.ubuntuFolder)
                    var full by remember { mutableStateOf(false) }
                    TextButton(onClick = { full = !full }) { Text(if (full) L.acp.lessDetails else L.acp.moreDetails) }
                    if (full) {
                        ProfileLabel(L.acp.destination, "~/.antigem-acp-ubuntu/" + pkg.folder)
                        ProfileLabel(L.acp.checkIntegrity, pkg.digest)
                        ProfileLabel(L.acp.program, pkg.program)
                        if (pkg.route.args.isNotEmpty()) ProfileLabel(L.acp.argumentList, pkg.route.args.joinToString("\n"))
                    }
                } else if (!setupOnly) {
                    ProfileLabel(L.acp.program, customProgram)
                    if (arguments.isNotBlank()) ProfileLabel(L.acp.argumentList, arguments)
                }
                Text(L.acp.ubuntuBoundary, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            Button(onClick = {
                review = false
                failure = null
                if (!backend.termuxArm64()) {
                    failure = "changed"
                    return@Button
                }
                val doc = try {
                    if (setupOnly) null else UbuntuAcpSetup.document(item, pkg, customProgram,
                        arguments.lines().filter { it.isNotBlank() })
                } catch (_: Exception) {
                    failure = "invalid"
                    return@Button
                }
                val existing = when {
                    pkg != null -> null
                    setupOnly -> "/usr/bin/true"
                    else -> customProgram
                }
                status = "checking"
                job = UbuntuSetup.launchOnce(scope, { failure = "busy" }) {
                    try {
                        val result = UbuntuAcpSetup.prepare(app, item, snapshot, existing, backend.termuxArm64) {
                            withContext(Dispatchers.Main) { status = it }
                        }
                        if (result != "ready") failure = result
                        else if (!backend.termuxArm64()) failure = "changed"
                        else if (doc != null) open(doc)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { failure = "setup_failed" }
                    finally {
                        status = null
                        job = null
                        revision++
                    }
                }
            }) {
                Text(when {
                    needUbuntu -> L.acp.ubuntuPrepare
                    pkg != null && !snapshot.installed -> L.acp.installAgent
                    else -> L.acp.ubuntuCheck
                })
            }
        },
        dismissButton = { TextButton(onClick = { review = false }) { Text(L.common.cancel) } })
}
