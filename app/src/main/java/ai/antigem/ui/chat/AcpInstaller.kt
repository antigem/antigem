package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.*
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

private fun AcpInstallStep.label() = when (this) {
    AcpInstallStep.ACQUIRE -> L.acp.acquire
    AcpInstallStep.STAGE -> L.acp.stage
    AcpInstallStep.ACTIVATE -> L.acp.activate
    AcpInstallStep.ROLLBACK -> L.acp.rollback
    AcpInstallStep.VERIFY -> L.acp.repairVersion
    AcpInstallStep.DISABLE -> L.acp.disable
    AcpInstallStep.REMOVE -> L.acp.deleteFiles
    AcpInstallStep.CANCEL -> L.common.cancel
}

@Composable internal fun AcpInstaller(e: AcpEditor, item: AcpDraft, allowLaunch: Boolean) {
    val scope = rememberCoroutineScope()
    val d = item.document
    val source = d.obj("source")
    val kind = source.field("kind")
    val listing = e.library?.entries?.get(source.field("key"))
    var update by remember(item) { mutableStateOf<JsonObject?>(null) }
    if (source.isNotEmpty()) {
        ProfileLabel(L.acp.sourceOrigin, listOf(source.field("origin"), source.field("id"), source.field("version")).joinToString(" · "))
        val suggest = d["suggestUpdates"] == JsonPrimitive(true)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(L.acp.updatePolicy, Modifier.weight(1f))
            Switch(suggest, { e.edit(d.putValue("suggestUpdates", JsonPrimitive(it))) })
        }
        val offered = if (suggest) listing?.let { item.updateFrom(it) } else update
        if (!suggest) TextButton(onClick = {
            update = listing?.let { item.updateFrom(it) }
            e.info = when { listing == null -> L.acp.removed; update == null -> L.acp.noChanges; else -> null }
        }) { Text(L.acp.manualCheck) }
        if (offered != null) {
            Text(L.acp.updateAvailable + " · " + offered.obj("source").field("version"))
            ProfileLabel(L.acp.changes, AcpDocuments.changes(d, offered).joinToString("\n") {
                it.path + " · " + it.previous.orEmpty() + " → " + it.next.orEmpty()
            })
            TextButton(onClick = { e.edit(offered) }) { Text(L.acp.useVersion) }
        }
    }
    if (!allowLaunch || e.dirty) {
        Text(if (!allowLaunch) L.acp.noHost else L.acp.installNeedsSave)
        return
    }
    fun session(): AcpInstallSession {
        val api = e.installer?.takeIf { it.draft == item } ?: e.actions.installation(item)
        e.installer = api
        return api
    }
    var existing by remember(item) { mutableStateOf(d.field("program")) }
    var location by remember(item) { mutableStateOf<JsonObject?>(null) }
    Text(L.acp.unmanaged, style = MaterialTheme.typography.titleMedium)
    ProfileField(L.acp.program, existing) { existing = it; location = null }
    TextButton(enabled = !e.busy && existing.isNotBlank(), onClick = { e.run(scope) {
        location = session().locate(existing)
    } }) { Text(L.acp.locate) }
    location?.let { found ->
        ProfileLabel(L.acp.program,found.text("path"))
        ProfileLabel("SHA-256",found.text("digest"))
        TextButton(enabled = !e.busy, onClick = {
            e.edit(d.putValue("managed",null).putText("program",found.text("path")).putText("runtime","existing"))
        }) { Text(L.acp.useExisting) }
    }
    HorizontalDivider()
    Text(L.acp.installedFiles,style = MaterialTheme.typography.titleMedium)
    Text(L.acp.installHelp)
    var options by remember(item) { mutableStateOf(AcpInstallInputs()) }
    var request by remember { mutableStateOf<Pair<AcpInstallStep,JsonObject>?>(null) }
    var running by remember { mutableStateOf<JsonObject?>(null) }
    if (kind in listOf("binary","npx","uvx") && kind == d.field("runtime")) {
        if (kind == "binary") {
            ProfileLabel(L.acp.installTarget,source.field("target"))
            ProfileLabel(L.acp.sourceOrigin,source.field("archive"))
            if (source.field("sha256").isEmpty()) {
                Text(L.acp.missingDigest)
                ProfileField(L.acp.verifiedHash,options.digest,limit = 64) { options = options.copy(digest=it) }
            } else ProfileLabel("SHA-256",source.field("sha256"))
            ProfileField(L.acp.localCopy + " · " + L.acp.optional,options.local) { options=options.copy(local=it) }
        } else {
            ProfileLabel(L.acp.packageSource,source.field("package"))
            Text(L.acp.packageRisk)
            val manager = if (kind == "npx") "npm" else "uv"
            val runtime = if (kind == "npx") "node" else "python3"
            ProfileField(L.acp.installer + " · $manager",options.manager) { options=options.copy(manager=it) }
            ProfileField(L.acp.interpreter + " · $runtime",options.runtime) { options=options.copy(runtime=it) }
            ProfileField(L.acp.entryPoint + " · " + L.acp.optional,options.entry) { options=options.copy(entry=it) }
        }
        Button(enabled = !e.busy && (kind != "binary" || source.field("sha256").isNotBlank() || options.digest.length==64),
            onClick = { e.run(scope) { e.installs = session().preview(options) } }) { Text(L.acp.inspect) }
    }
    TextButton(enabled = !e.busy, onClick = { e.run(scope) { e.installs = session().state() } }) { Text(L.acp.checkStatus) }
    if (e.busy && running != null) TextButton(onClick = {
        val api = e.installer ?: return@TextButton
        val v = running ?: return@TextButton
        scope.launch {
            try { api.perform(AcpInstallStep.CANCEL,v) }
            catch (ex: CancellationException) { throw ex }
            catch (_: Exception) { e.error = L.acp.installFailure }
        }
    }) { Text(L.common.cancel) }
    e.installs?.let { state ->
        val active = state.field("active")
        val previous = state.field("previous")
        state.list("versions").asReversed().forEach { value ->
            val v = value.jsonObject
            val id = v.text("build")
            val status = v.text("state")
            HorizontalDivider()
            Text(v.obj("source").field("version") + " · " + id.takeLast(6) + " · " + when(id) {
                active -> L.acp.activeVersion
                previous -> L.acp.olderVersion
                else -> status
            }, style=MaterialTheme.typography.titleMedium)
            ProfileLabel(L.acp.destination,v.text("destination"))
            if (v.field("lock").isNotBlank()) ProfileLabel(L.acp.packageLocked,v.field("lock"))
            if (status == "staged") Text(L.acp.stageReady)
            if (status in setOf("staged","tested") && d.field("managed") != id) {
                FilledTonalButton(enabled = !e.busy, onClick = {
                    e.edit(session().select(v))
                }) { Text(L.acp.useVersion) }
            }
            val steps = buildList {
                when (status) {
                    "review","acquiring" -> add(AcpInstallStep.ACQUIRE)
                    "acquired","staging" -> add(AcpInstallStep.STAGE)
                    "staged","tested" -> {
                        if (status=="tested" && active!=id) add(if (previous==id) AcpInstallStep.ROLLBACK else AcpInstallStep.ACTIVATE)
                        add(AcpInstallStep.VERIFY)
                    }
                }
                add(if (id == active) AcpInstallStep.DISABLE else AcpInstallStep.REMOVE)
            }
            ProfileRow {
                steps.forEach { step ->
                    TextButton(enabled = !e.busy, onClick = { request = step to v }) { Text(step.label()) }
                }
            }
        }
    }
    request?.let { (step,v) ->
        InstallReviewDialog(step,v,{request=null}) {
            request=null
            e.run(scope) {
                val api = session()
                running = v
                try {
                    e.installs = api.perform(step,v)
                    e.resetCheck()
                    e.info = step.label() + " · " + L.acp.finished
                } finally {
                    running = null
                }
            }
        }
    }
}

@Composable private fun InstallReviewDialog(step: AcpInstallStep, version: JsonObject, dismiss: () -> Unit, approve: () -> Unit) {
    val source = version.obj("source")
    AlertDialog(onDismissRequest = dismiss, title = { Text(step.label()) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(when (step) {
                    AcpInstallStep.REMOVE -> L.acp.uninstallWarning
                    AcpInstallStep.ACQUIRE -> L.acp.installHelp
                    AcpInstallStep.STAGE -> L.acp.stageHelp
                    else -> L.acp.approvalRequired
                })
                ProfileLabel(L.acp.releaseId,version.text("build"))
                ProfileLabel(L.acp.installTarget,version.text("target"))
                ProfileLabel(L.acp.destination,version.text("destination"))
                ProfileLabel(L.acp.diskFree,version.field("free") + " B")
                ProfileLabel(L.acp.sourceOrigin,source.pretty())
                if (version.field("local").isNotEmpty()) ProfileLabel(L.acp.localCopy,version.text("local"))
                if (version.field("lock").isNotEmpty()) ProfileLabel(L.acp.packageLocked,version.text("lock"))
                if (version.field("program").isNotEmpty()) ProfileLabel(L.acp.program,version.text("program"))
                if ("manager" in version) {
                    Text(L.acp.packageRisk)
                    ProfileLabel(L.acp.installer,version.obj("manager").pretty())
                    ProfileLabel(L.acp.runtime,version.obj("runtime").pretty())
                    if (version.field("packages").isNotEmpty()) ProfileLabel(L.acp.dependencies,version.field("packages"))
                }
                if (version.obj("stamp").field("digest").isNotEmpty()) {
                    ProfileLabel(L.acp.checkIntegrity,version.obj("stamp").pretty())
                } else Text(L.acp.unknownSize)
            }
        },
        confirmButton = { Button(onClick = approve) { Text(L.acp.approveStep) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(L.common.cancel) } })
}
