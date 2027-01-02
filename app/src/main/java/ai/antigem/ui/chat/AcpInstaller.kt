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

internal fun JsonObject.acpPackageLabel(): String {
    val runtime = when (field("target")) {
        "termux-node" -> "Node.js"
        "termux-bun" -> "Bun"
        "linux-aarch64" -> "Linux ARM64"
        else -> field("package").ifEmpty { field("target").ifEmpty { field("kind") } }
    }
    return if (field("package").isNotEmpty()) runtime
        else listOf(runtime, field("version")).filter { it.isNotBlank() }.joinToString(" · ")
}

internal fun JsonObject.matchingVersion(source: JsonObject): JsonObject? =
    list("versions").asReversed().map { it.jsonObject }.firstOrNull {
        val other = it.obj("source")
        listOf("key", "id", "origin", "version", "kind", "target", "package", "archive", "command").all { key ->
            other.field(key) == source.field(key)
        } && (source.field("sha256").isBlank() || source.field("sha256").equals(other.field("sha256"), true))
    }

@Composable internal fun AcpInstaller(e: AcpEditor, item: AcpDraft, allowLaunch: Boolean, scope: CoroutineScope) {
    val d = item.document
    fun session(): AcpInstallSession {
        val api = e.installer?.takeIf { it.draft == item } ?: e.actions.installation(item)
        e.installer = api
        return api
    }
    val source = d.obj("source")
    val kind = source.field("kind")
    val listing = e.library?.entries?.get(source.field("key"))
    var update by remember(item) { mutableStateOf<JsonObject?>(null) }
    var more by remember(item.id) { mutableStateOf(false) }
    val managed = kind in setOf("binary", "npx", "uvx") && kind == d.field("runtime")
    var request by remember(item) { mutableStateOf<Pair<AcpInstallStep, JsonObject>?>(null) }
    var running by remember(item) { mutableStateOf<Pair<AcpInstallStep, JsonObject>?>(null) }
    var cancelRequested by remember(item) { mutableStateOf(false) }
    fun approve(step: AcpInstallStep, reviewed: JsonObject, unpack: Boolean = false) {
        e.run(scope) {
            val api = session()
            cancelRequested = false
            running = step to reviewed
            try {
                val result = api.perform(step, reviewed)
                e.installs = result
                e.resetCheck()
                if (unpack && !cancelRequested) {
                    // Keep the two host operations separate. The approval only
                    // covers this exact archive and destination, never a launch.
                    val acquired = result.list("versions").map { it.jsonObject }.singleOrNull {
                        it.field("build") == reviewed.field("build")
                    } ?: throw AcpFailure("installation_stale")
                    if (acquired.field("state") != "acquired" ||
                        acquired.field("lock") != reviewed.obj("source").field("sha256") ||
                        listOf("source", "target", "runtime", "destination", "entry", "local").any { acquired[it] != reviewed[it] }
                    ) throw AcpFailure("installation_stale")
                    running = AcpInstallStep.STAGE to acquired
                    e.installs = api.perform(AcpInstallStep.STAGE, acquired)
                    e.info = L.acp.stagedFiles
                } else {
                    e.info = when (step) {
                        AcpInstallStep.ACQUIRE -> L.acp.downloaded
                        AcpInstallStep.STAGE -> L.acp.stagedFiles
                        AcpInstallStep.ACTIVATE -> L.acp.activated
                        else -> step.label() + " · " + L.common.done
                    }
                }
            } finally {
                running = null
            }
        }
    }
    val state = e.installs
    val version = state?.matchingVersion(source)
    val pinnedPhoneRoute = e.settings && e.setupHost.os == "termux" && source.field("origin") == ACP_PUBLIC &&
        source.field("sha256").length == 64
    val manualArchive = version == null && kind == "binary" && !pinnedPhoneRoute
    if (managed && allowLaunch && !e.dirty) {
        if (e.busy && version == null) {
            Text(L.acp.reviewingPackage)
            return
        }
        val status = version?.field("state")
        val expired = status in setOf("review", "acquiring") &&
            (version?.field("expires")?.toLongOrNull() ?: Long.MAX_VALUE) < System.currentTimeMillis()
        val active = version != null && version.field("build") == state.field("active")
        val selected = version != null && version.field("build") == d.field("managed")
        val step = when (status) {
            "review", "acquiring" -> AcpInstallStep.ACQUIRE
            "acquired", "staging" -> AcpInstallStep.STAGE
            "tested" -> if (selected && !active) AcpInstallStep.ACTIVATE else null
            else -> null
        }
        val phonePackage = e.settings && version?.field("target") == "android-aarch64" &&
            kind == "binary" && source.field("origin") == ACP_PUBLIC && source.field("sha256").length == 64 &&
            version.field("local").isBlank() && !more
        val installNow = phonePackage && step == AcpInstallStep.ACQUIRE && !expired
        val firstActivation = phonePackage && step == AcpInstallStep.ACTIVATE && selected &&
            state.field("active").isEmpty() && e.tested
        if (active && selected && e.settings) AcpSetupFinished(e)
        else AcpGroup {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.label, style = MaterialTheme.typography.titleMedium)
                Text(source.acpPackageLabel())
                Text(when {
                    running?.first == AcpInstallStep.ACQUIRE -> L.acp.downloadProgress
                    running?.first == AcpInstallStep.STAGE -> L.acp.installProgress
                    running?.first == AcpInstallStep.ACTIVATE -> L.acp.activateProgress
                    e.busy -> L.acp.checkingProfile
                    active && selected -> L.acp.preflightReady
                    expired -> L.acp.installExpired
                    installNow -> L.acp.phoneInstallHint
                    step == AcpInstallStep.ACQUIRE -> L.acp.downloadHint
                    step == AcpInstallStep.STAGE -> L.acp.stageHelp
                    step == AcpInstallStep.ACTIVATE -> L.acp.activateHint
                    status == "staged" || status == "tested" -> L.acp.connectHint
                    else -> L.acp.reviewDownload
                }, style = MaterialTheme.typography.bodyMedium)
                if (expired || version == null && !manualArchive) {
                    if (!expired && e.setupHost.os == "termux" && e.error != null) {
                        termuxTools(source.field("id"), kind, source.field("target"))?.let { TermuxCommand(it) }
                    }
                    Button(enabled = !e.busy, modifier = Modifier.fillMaxWidth(), onClick = { e.run(scope) {
                        e.installs = session().preview(AcpInstallInputs())
                    } }) { Text(if (expired) L.acp.newReview else L.common.retry) }
                } else if (installNow) {
                    if (!e.busy) PhonePackageReview(version)
                    Button(modifier = Modifier.fillMaxWidth(), enabled = !e.busy, onClick = {
                        approve(AcpInstallStep.ACQUIRE, version, unpack = true)
                    }) { Text(L.acp.downloadAndInstall) }
                } else if (firstActivation) {
                    Button(modifier = Modifier.fillMaxWidth(), enabled = !e.busy, onClick = {
                        approve(AcpInstallStep.ACTIVATE, version)
                    }) { Text(L.acp.activate) }
                } else if (step != null && version != null) {
                    Button(enabled = !e.busy, modifier = Modifier.fillMaxWidth(),
                        onClick = { request = step to version }) { Text(step.label()) }
                } else if (version != null && (!active || !selected) && status in setOf("staged", "tested")) {
                    Button(enabled = !e.busy, modifier = Modifier.fillMaxWidth(), onClick = {
                        e.run(scope) {
                            if (!selected) {
                                val api = e.installer ?: throw AcpFailure("stale")
                                e.draft = item.copy(document = api.select(version))
                                e.save()
                                e.installer = e.actions.installation(requireNotNull(e.draft))
                                e.installs = state
                            }
                            e.review(chat = false)
                        }
                    }) { Text(L.acp.testConnection) }
                } else if (active && selected && !e.settings) {
                    Button(enabled = !e.busy, onClick = { e.run(scope) { e.review(chat = true) } }) {
                        Text(L.acp.chatReview)
                    }
                }
            }
        }
        if (!manualArchive) {
            TextButton(enabled = !e.busy, onClick = { more = !more }) { Text(if (more) L.acp.lessDetails else L.acp.moreOptions) }
        }
        if (e.busy && running != null) TextButton(onClick = {
            val api = e.installer ?: return@TextButton
            val v = running?.second ?: return@TextButton
            cancelRequested = true
            scope.launch {
                try { api.perform(AcpInstallStep.CANCEL, v) }
                catch (ex: CancellationException) { throw ex }
                catch (_: Exception) { e.error = L.acp.installFailure }
            }
        }) { Text(L.common.cancel) }
    }
    if (more || !managed || manualArchive || e.dirty || !allowLaunch) {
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
        if (managed) {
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
    }
    request?.let { (step,v) ->
        InstallReviewDialog(step,v,{request=null}) {
            request=null
            approve(step, v)
        }
    }
}

@Composable private fun PhonePackageReview(version: JsonObject) {
    val source = version.obj("source")
    val publisher = listOf(source.field("publisher"), source.field("license")).filter { it.isNotBlank() }
    if (publisher.isNotEmpty()) Text(publisher.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
    ProfileLabel(L.acp.sourceOrigin, source.field("archive"))
    if (source.field("terms").isNotEmpty()) ProfileLabel(L.acp.license, source.field("terms"))
    Text(L.acp.unknownSize, style = MaterialTheme.typography.bodySmall)
    var details by remember(version) { mutableStateOf(false) }
    TextButton(onClick = { details = !details }) { Text(if (details) L.acp.lessDetails else L.acp.moreDetails) }
    if (details) {
        ProfileLabel(L.acp.installTarget, version.field("target"))
        ProfileLabel(L.acp.sourceOrigin, source.pretty())
        ProfileLabel(L.acp.releaseId, version.field("build"))
        ProfileLabel(L.acp.destination, version.field("destination"))
        ProfileLabel(L.acp.diskFree, version.field("free") + " B")
        if ("runtime" in version) ProfileLabel(L.acp.runtime, version.obj("runtime").pretty())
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
                val pkg = source.field("package")
                val target = version.text("target")
                ProfileLabel(L.acp.release, source.field("id") + " · " + source.field("version"))
                ProfileLabel(L.acp.sourceOrigin, source.field("origin"))
                if (source.field("license").isNotBlank()) ProfileLabel(L.acp.license, source.field("license"))
                if (source.field("publisher").isNotBlank()) ProfileLabel(L.acp.publisher, source.field("publisher"))
                if (pkg.isNotBlank()) ProfileLabel(L.acp.packageSource, pkg)
                ProfileLabel(L.acp.installTarget, if (target.startsWith("android-")) L.acp.thisPhone else target)
                if (source.field("archive").isNotBlank()) ProfileLabel(L.acp.sourceOrigin, source.field("archive"))
                if (version.field("local").isNotEmpty()) ProfileLabel(L.acp.localCopy,version.text("local"))
                if ("runtime" in version && "manager" !in version) {
                    val hint = when {
                        source.field("target") == "termux-node" -> L.acp.termuxNode
                        source.field("target") != "termux-bun" -> L.acp.termuxLoader
                        source.field("id") == "codex-acp" -> L.acp.termuxCodex
                        else -> L.acp.termuxBun
                    }
                    Text(hint, style = MaterialTheme.typography.bodySmall)
                    ProfileLabel(L.acp.runtime, version.obj("runtime").field("path"))
                }
                if ("manager" in version) {
                    Text(L.acp.packageRisk, style = MaterialTheme.typography.bodySmall)
                    ProfileLabel(L.acp.installer, version.obj("manager").field("path"))
                    ProfileLabel(L.acp.runtime, version.obj("runtime").field("path"))
                    if ((version.field("packages").toIntOrNull() ?: 0) > 0)
                        ProfileLabel(L.acp.packageCount, version.field("packages"))
                }
                if (version.field("program").isNotEmpty()) ProfileLabel(L.acp.program,version.text("program"))
                if (version.obj("stamp").field("digest").isEmpty()) Text(L.acp.unknownSize)
                var details by remember(version) { mutableStateOf(false) }
                TextButton(onClick = { details = !details }) { Text(if (details) L.acp.lessDetails else L.acp.moreDetails) }
                if (details) {
                    ProfileLabel(L.acp.sourceOrigin, source.pretty())
                    ProfileLabel(L.acp.releaseId,version.text("build"))
                    ProfileLabel(L.acp.installTarget,target)
                    ProfileLabel(L.acp.destination,version.text("destination"))
                    ProfileLabel(L.acp.diskFree,version.field("free") + " B")
                    if (version.field("lock").isNotEmpty()) ProfileLabel(L.acp.packageLocked,version.text("lock"))
                    if ("manager" in version) ProfileLabel(L.acp.installer, version.obj("manager").pretty())
                    if ("runtime" in version) ProfileLabel(L.acp.runtime, version.obj("runtime").pretty())
                    if (version.obj("stamp").field("digest").isNotEmpty())
                        ProfileLabel(L.acp.checkIntegrity,version.obj("stamp").pretty())
                }
            }
        },
        confirmButton = { Button(onClick = approve) { Text(step.label()) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(L.common.cancel) } })
}
