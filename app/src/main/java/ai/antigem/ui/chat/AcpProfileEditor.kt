package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.*
import ai.antigem.i18n.L
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal enum class AcpSection { GENERAL, INSTALL, ARGUMENTS, ENV, SESSION, PRESETS, JSON, CHECK, HISTORY }

internal class AcpEditor(
    val actions: AcpProfileActions, val listing: AcpListing? = null, val library: AcpLibrary? = null,
) {
    var entries by mutableStateOf(AcpDraftList(emptyList(), emptyList()))
    var draft by mutableStateOf<AcpDraft?>(null)
    var base by mutableStateOf<AcpDraft?>(null)
    var section by mutableStateOf(AcpSection.GENERAL)
    var json by mutableStateOf("")
    var contextDraft by mutableStateOf<String?>(null)
    var recoverable by mutableStateOf(AcpPending())
    var recovered by mutableStateOf(emptySet<String>())
    var once by mutableStateOf("")
    var inputs by mutableStateOf("")
    var busy by mutableStateOf(false)
    var repair by mutableStateOf<AcpRepair?>(null)
    var error by mutableStateOf<String?>(null)
    var info by mutableStateOf<String?>(null)
    var installer by mutableStateOf<AcpInstallSession?>(null)
    var installs by mutableStateOf<JsonObject?>(null)
    var pending by mutableStateOf<AcpTestReview?>(null)
    var provisional by mutableStateOf<List<AcpSetting>?>(null)
    var checked by mutableStateOf<AcpPreflight?>(null)
    var history by mutableStateOf<List<AcpDraft>>(emptyList())
    var conflict by mutableStateOf<AcpDraft?>(null)
    var confirmDiscard by mutableStateOf(false)
    var importing by mutableStateOf(false)
    var choosing by mutableStateOf(listing != null)
    var exporting by mutableStateOf<String?>(null)
    var comparison by mutableStateOf<AcpDraft?>(null)
    val dirty get() = draft != base || json.isNotEmpty()
    val document get() = requireNotNull(draft).document

    fun run(scope: CoroutineScope, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        repair = null
        error = null
        info = null
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: AcpConflict) { conflict = e.latest }
            catch (e: AcpFailure) {
                repair=AcpRepair.forCode(e.reason)
                error = when (e.reason) {
                    "release_held" -> L.acp.releaseHeld
                    "release_changed" -> L.acp.releaseNewer
                    "stale","conflict","review_required" -> L.acp.reviewChanged
                    "settings" -> L.acp.unsupportedOptions
                    "instructions" -> L.acp.unsupportedSystem
                    "installation_policy" -> L.acp.installUnsupported
                    "installation_busy" -> L.acp.installBusy
                    "installation_integrity" -> L.acp.dependenciesChanged
                    "installation_runtime" -> L.acp.missingRuntime
                    "installation_stale" -> L.acp.identityChanged
                    "installation_space","installation_fetch" -> L.acp.installFailure
                    else -> L.acp.testFailed
                }
            }
            catch (e: AcpFieldError) {
                repair=AcpRepair.forCode(e.reason,e.field)
                error = (if (e.reason == "sensitive") L.acp.sensitive else L.acp.badConfig) + " · " + e.field.take(80)
            }
            catch (_: java.io.IOException) { error = L.acp.storeError }
            catch (_: Exception) { error = L.acp.badConfig }
            finally { busy = false }
        }
    }

    fun open(d: AcpDraft?, saved: AcpDraft? = d?.takeIf { it.revision > 0 }) {
        draft = d
        base = saved
        importing = false
        choosing = false
        conflict = null
        confirmDiscard = false
        section = AcpSection.GENERAL
        history = emptyList()
        installer = null
        installs = null
        comparison = null
        contextDraft = null
        recoverable=AcpPending()
        recovered=emptySet()
        once = ""
        inputs = ""
        json = ""
        resetCheck()
    }

    fun resetCheck() { pending = null; provisional = null; checked = null; error = null; info = null }
    fun edit(doc: JsonObject, project: String = requireNotNull(draft).project) {
        if (busy) return
        draft = requireNotNull(draft).copy(document = doc, project = project)
        resetCheck()
    }

    fun applyRaw() {
        if (json.isEmpty()) return
        val next = AcpDocuments.parse(json)
        draft = requireNotNull(draft).copy(document = next)
        json = ""
        resetCheck()
    }

    suspend fun refresh() { entries = withContext(Dispatchers.IO) { actions.storage.list() } }

    suspend fun save(copy: Boolean = false) {
        applyRaw()
        val item = requireNotNull(draft)
        val next = withContext(Dispatchers.IO) { actions.storage.save(if (copy) item.copyAsNew() else item) }
        if (!copy) actions.invalidate(item.id)
        if (copy) open(next)
        else {
            draft = next
            base = next
            history = emptyList()
            installer = null
            installs = null
            conflict = null
            resetCheck()
        }
        refresh()
        info = L.acp.revision + " " + next.revision + " · " + L.acp.profileDraft
    }

    suspend fun check() {
        applyRaw()
        resetCheck()
        checked = actions.preflight(requireNotNull(draft), once, inputs)
        section = AcpSection.CHECK
    }
}

@Composable internal fun ProfileRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}
@Composable internal fun ProfileField(
    label: String, value: String, tag: String = "", lines: Int = 1, limit: Int = 4096, edit: (String) -> Unit,
) {
    OutlinedTextField(value, { if (it.length <= limit) edit(it) },
        Modifier.fillMaxWidth().then(if (tag.isBlank()) Modifier else Modifier.testTag(tag)),
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = lines == 1, maxLines = lines)
}
@Composable internal fun ProfileLabel(label: String, value: String) {
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    SelectionContainer { Text(value.ifBlank { L.acp.emptyField }, style = MaterialTheme.typography.bodySmall) }
}

@Composable internal fun AcpProfileDialog(editor: AcpEditor, allowLaunch: Boolean, start: suspend (AcpTestReview) -> Unit, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val e = editor
    LaunchedEffect(e) { e.run(scope) { e.refresh() } }
    fun back() {
        if (e.busy) return
        when {
            e.pending != null -> e.pending = null
            e.exporting != null -> e.exporting = null
            e.importing -> e.importing = false
            e.draft == null -> close()
            e.dirty -> e.confirmDiscard = true
            else -> e.open(null)
        }
    }
    val item = e.draft
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(12.dp).widthIn(max = 740.dp).fillMaxWidth().heightIn(max = 810.dp)
            .fillMaxHeight().imePadding(), shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (e.choosing) L.acp.profileSetup else if (item != null) item.label.ifBlank { L.acp.profileEditor }
                        else L.acp.profiles, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = ::back, enabled = !e.busy) { Text(L.acp.backToList) }
                }
                if (e.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                e.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                    AcpRecoveryButton(null,e.repair?:AcpRepair.R50)
                }
                e.info?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                when {
                    e.choosing -> DistributionChoices(e, requireNotNull(e.listing))
                    e.importing -> ProfileImport(e)
                    item == null -> ProfileList(e)
                    e.exporting != null -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(L.acp.exportHint)
                        ProfileLabel(L.acp.exportProfile, e.exporting.orEmpty())
                    }
                    e.conflict != null -> ConflictPanel(e, item, requireNotNull(e.conflict))
                    e.pending != null -> ConnectionApproval(e, requireNotNull(e.pending), allowLaunch, start)
                    else -> ProfileForm(e, item, allowLaunch)
                }
            }
        }
    }
    if (e.confirmDiscard) AlertDialog(
        onDismissRequest = { e.confirmDiscard = false },
        title = { Text(L.acp.unsaved) },
        confirmButton = { TextButton(onClick = { e.open(null) }) { Text(L.acp.discard) } },
        dismissButton = { TextButton(onClick = { e.confirmDiscard = false }) { Text(L.acp.editMore) } }
    )
}

@Composable private fun DistributionChoices(e: AcpEditor, item: AcpListing) {
    val host = remember { AcpHostFacts.local() }
    Text(item.name + " · " + item.id)
    Text(L.acp.configHelp, style = MaterialTheme.typography.bodySmall)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            FilledTonalButton(onClick = { e.open(AcpDraft(document = AcpDocuments.fromCatalog(item, null))) }) {
                Text(L.acp.profileNew + " · " + L.acp.program)
            }
        }
        items(item.routes.sortedBy { host.match(it) }) { route ->
            HorizontalDivider()
            Text(listOfNotNull(route.kind, route.target, route.spec).joinToString(" · "), style = MaterialTheme.typography.titleSmall)
            Text(host.match(route).reason(), style = MaterialTheme.typography.bodySmall)
            route.archive?.let { ProfileLabel(L.acp.sourceOrigin, it) }
            Button(onClick = { e.open(AcpDraft(document = AcpDocuments.fromCatalog(item, route))) },
                enabled = route.runtime != null && !e.busy) { Text(L.acp.useCurrent) }
        }
    }
}

@Composable private fun ProfileList(e: AcpEditor) {
    val scope = rememberCoroutineScope()
    ProfileRow {
        FilledTonalButton(enabled = !e.busy, onClick = { e.open(AcpDraft()) }) { Text(L.acp.profileNew) }
        TextButton(enabled = !e.busy, onClick = { e.importing = true }) { Text(L.acp.importProfile) }
    }
    if (e.entries.entries.isEmpty() && e.entries.incompatible.isEmpty() && e.entries.corrupt.isEmpty()) Text(L.acp.profilesEmpty)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(e.entries.incompatible) { id ->
            Text(L.acp.releaseNewer+" · "+AcpContent.visible(id.takeLast(6)),color=MaterialTheme.colorScheme.error)
        }
        items(e.entries.corrupt) { id ->
            Text(L.acp.profileCorrupt, color = MaterialTheme.colorScheme.error)
            TextButton(enabled = !e.busy, onClick = { e.run(scope) {
                val old = withContext(Dispatchers.IO) { e.actions.storage.recover(id) }
                e.refresh()
                e.open(old)
            } }) { Text(L.acp.restore + " · " + id.takeLast(6)) }
        }
        items(e.entries.entries, key = { it.id }) { profile ->
            Surface(onClick = { e.open(profile) }, enabled = !e.busy, shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.fillMaxWidth().padding(14.dp)) {
                    Text(profile.label, style = MaterialTheme.typography.titleMedium)
                    Text(profile.document.field("runtime") + " · " + L.acp.revision + " " + profile.revision +
                        " · " + profile.id.takeLast(6), style = MaterialTheme.typography.labelSmall)
                    Text(L.acp.profileReady, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable private fun ProfileImport(e: AcpEditor) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var command by remember { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(L.acp.configHelp)
        ProfileRow {
            FilterChip(!command, { command = false }, label = { Text(L.acp.rawJson) })
            FilterChip(command, { command = true }, label = { Text("command · args · env") })
        }
        ProfileField(L.acp.paste, text, lines = 16, limit = AcpDocuments.MAX) { text = it }
        Button(enabled = text.isNotBlank() && !e.busy, onClick = { e.run(scope) {
            val doc = withContext(Dispatchers.Default) { AcpDocuments.import(text, command) }
            e.open(AcpDraft(document = doc))
        } }) { Text(L.acp.importReview) }
    }
}

private fun AcpSection.title() = when (this) {
    AcpSection.GENERAL -> L.acp.form
    AcpSection.INSTALL -> L.acp.install
    AcpSection.ARGUMENTS -> L.acp.arguments
    AcpSection.ENV -> L.acp.variables
    AcpSection.SESSION -> L.acp.advanced
    AcpSection.PRESETS -> L.acp.projectPreset
    AcpSection.JSON -> L.acp.rawJson
    AcpSection.CHECK -> L.acp.preview
    AcpSection.HISTORY -> L.acp.timeline
}

@Composable private fun ColumnScope.ProfileForm(e: AcpEditor, item: AcpDraft, allowLaunch: Boolean) {
    val scope = rememberCoroutineScope()
    ProfileRow {
        AcpSection.entries.forEach { section ->
            FilterChip(e.section == section, {
                e.run(scope) {
                    e.applyRaw()
                    if (section == AcpSection.HISTORY && item.revision > 0) {
                        e.history = withContext(Dispatchers.IO) { e.actions.storage.revisions(item.id) }
                    }
                    e.section = section
                }
            }, enabled = !e.busy, label = { Text(section.title()) })
        }
    }
    key(e.section, item.id) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (e.section) {
                AcpSection.GENERAL -> {
                    e.contextDraft?.let { content ->
                        Text(L.acp.freshHelp)
                        ProfileField(L.acp.freshContext,content,lines=6,limit=100000) { e.contextDraft=it }
                        TextButton(onClick={e.contextDraft=null}) { Text(L.acp.clear) }
                    }
                    if(e.recoverable.items.isNotEmpty()){
                        Text(L.acp.pendingMediaHelp)
                        e.recoverable.items.forEach { media ->
                            Row(verticalAlignment=Alignment.CenterVertically){
                                Checkbox(media.id in e.recovered,{ checked ->
                                    e.recovered=if (checked)e.recovered+media.id else e.recovered-media.id
                                })
                                Text(AcpContent.visible(media.name)+" · "+media.size+" B")
                            }
                        }
                    }
                    ProfileBasics(e,item)
                }
                AcpSection.INSTALL -> AcpInstaller(e, item, allowLaunch)
                AcpSection.ARGUMENTS -> ArgumentEditor(e)
                AcpSection.ENV -> EnvironmentEditor(e)
                AcpSection.SESSION -> SessionEditor(e)
                AcpSection.PRESETS -> ProjectEditor(e)
                AcpSection.JSON -> {
                    Text(L.acp.configHelp)
                    ProfileField(L.acp.rawJson, e.json.ifEmpty { e.document.pretty() }, lines = 24, limit = AcpDocuments.MAX) {
                        e.json = it.ifEmpty { " " }
                        e.resetCheck()
                    }
                    ProfileRow {
                        TextButton(onClick = { e.run(scope) { e.applyRaw() } }) { Text(L.acp.apply) }
                        TextButton(onClick = { e.json = "" }) { Text(L.acp.reload) }
                    }
                }
                AcpSection.CHECK -> ProfilePreview(e, allowLaunch)
                AcpSection.HISTORY -> RevisionsPanel(e, item)
            }
        }
    }
    ProfileRow {
        Button(enabled = !e.busy && e.dirty, onClick = { e.run(scope) { e.save() } }) { Text(L.acp.saveDraft) }
        FilledTonalButton(enabled = !e.busy && allowLaunch, onClick = { e.run(scope) { e.check() } }) {
            Text(L.acp.preflight)
        }
        TextButton(enabled = !e.busy, onClick = { e.run(scope) { e.save(copy = true) } }) { Text(L.acp.copyProfile) }
        TextButton(enabled = !e.busy, onClick = { e.run(scope) {
            e.applyRaw()
            e.exporting = AcpDocuments.portable(e.document).pretty()
        } }) { Text(L.acp.exportProfile) }
    }
    if (!allowLaunch) Text(L.acp.noHost, style = MaterialTheme.typography.bodySmall)
}

@Composable private fun RevisionsPanel(e: AcpEditor, item: AcpDraft) {
    val base = e.comparison ?: e.base
    Text(L.acp.changes, style = MaterialTheme.typography.titleMedium)
    if (base != null) {
        val changes = remember(base, item) { AcpDocuments.changes(base.document, item.document) }
        if (base.project != item.project) ProfileLabel(L.acp.projectPath, base.project + " → " + item.project)
        if (changes.isEmpty() && base.project == item.project) Text(L.acp.noChanges)
        changes.forEach { change ->
            ProfileLabel(change.path + if (change.requiresReview) " · " + L.acp.activeFor else "",
                (change.previous ?: "—") + " → " + (change.next ?: "—"))
        }
    }
    HorizontalDivider()
    e.history.asReversed().forEach { rev ->
        Text(rev.label + " · " + L.acp.revision + " " + rev.revision)
        ProfileRow {
            TextButton(onClick = { e.comparison = rev }) { Text(L.acp.diff) }
            TextButton(onClick = { e.edit(rev.document, rev.project); e.comparison = null }) { Text(L.acp.restoreRevision) }
        }
    }
}

@Composable private fun ConflictPanel(e: AcpEditor, item: AcpDraft, latest: AcpDraft) {
    val base = e.base ?: return
    val scope = rememberCoroutineScope()
    val merge = remember(item, latest) { AcpDocuments.merge(base.document, item.document, latest.document) }
    val projectConflict = base.project != item.project && base.project != latest.project && item.project != latest.project
    val paths = merge.conflicts + if (projectConflict) listOf("/project") else emptyList()
    var decisions by remember(item, latest) { mutableStateOf(mapOf<String, Boolean>()) }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(L.acp.conflict)
        paths.forEach { path ->
            Text(path)
            ProfileRow {
                FilterChip(decisions[path] == true, { decisions = decisions + (path to true) }, label = { Text(L.acp.keepMine) })
                FilterChip(decisions[path] == false, { decisions = decisions + (path to false) }, label = { Text(L.acp.useTheirs) })
            }
        }
        ProfileRow {
            Button(enabled = paths.all { it in decisions }, onClick = {
                val result = AcpDocuments.merge(base.document, item.document, latest.document, decisions.filterValues { it }.keys)
                val project = if (item.project == base.project || decisions["/project"] == false) latest.project else item.project
                e.open(latest.copy(document = result.result, project = project), latest)
            }) { Text(L.acp.merge) }
            TextButton(onClick = { e.open(latest) }) { Text(L.acp.reload) }
            TextButton(onClick = { e.run(scope) { e.save(copy = true) } }) { Text(L.acp.copyProfile) }
        }
    }
}

@Composable private fun ProfilePreview(e: AcpEditor, allowLaunch: Boolean) {
    val scope = rememberCoroutineScope()
    Text(L.acp.preflightInfo)
    e.provisional?.let { options ->
        Text(L.acp.provisional, style=MaterialTheme.typography.titleMedium)
        if (options.isEmpty()) Text(L.acp.noControls)
        var filter by remember(options) { mutableStateOf("") }
        var limit by remember(options,filter) { mutableIntStateOf(40) }
        ProfileField(L.acp.settingsSearch,filter,limit=160) { filter=it }
        val matches=options.filter { it.matches(filter) }
        matches.take(limit).forEach { option ->
            key(option.id) {
                AcpOptionEditor(option,enabled=!option.legacy && !e.busy,provisional=true,
                    save={ value,required->
                        e.edit(e.document.withAcpDefault(option,value,required))
                        e.provisional=options
                        e.info=L.acp.unsaved
                    })
            }
        }
        if(limit<matches.size) TextButton(onClick={limit+=40}) { Text(L.acp.more) }
    }
    val check = e.checked ?: return
    val report = check.report
    Text(if (check.passed) L.acp.preflightPass else L.acp.preflightFail, style = MaterialTheme.typography.titleMedium)
    ProfileLabel(L.acp.target, report.field("platform") + " · " + check.host.takeLast(12))
    ProfileLabel(L.acp.accountLabel, report.field("account"))
    report.list("issues").forEach { v ->
        val issue = v.jsonObject
        val reason=when(issue.field("code")){
            "extension_required" -> L.acp.compatRequired
            "transport_unsupported" -> L.acp.compatTransport
            "preview_disabled" -> L.acp.compatPreview
            "release_held" -> L.acp.releaseHeld
            else -> issue.field("code").replace('_',' ')
        }
        Text(issue.field("field") + " · " + reason +
            issue.list("chain").joinToString(" → ", prefix = " ") { it.jsonPrimitive.content },
            color = MaterialTheme.colorScheme.error)
    }
    report.list("issues").firstOrNull()?.jsonObject?.let{
        AcpRecoveryButton(null,AcpRepair.forCode(it.field("code"),it.field("field")))
    }
    if (check.passed) {
        ProfileLabel(L.acp.program, report.field("program"))
        ProfileLabel(L.acp.cwd, report.field("cwd"))
        ProfileLabel(L.acp.protocol, report.obj("protocol").toString())
        ProfileLabel(L.acp.argumentList, report.list("args").mapIndexed { i, entry -> "[$i] $entry" }.joinToString("\n"))
        ProfileLabel(L.acp.preview, report.field("illustration"))
        if (report.field("configFile").isNotBlank()) ProfileLabel(L.acp.configPath, report.field("configFile"))
        if (report.list("roots").isNotEmpty()) ProfileLabel(L.acp.extraRoots, report.list("roots").pretty())
        ProfileLabel(L.acp.modelSettings, listOf(report.field("model"),report.list("options").pretty()).joinToString(" "))
        ContextDisclosure(report)
        ProfileLabel(L.acp.policies, report.obj("policies").pretty())
        ProfileLabel(L.acp.timeouts, report.obj("timeouts").pretty())
        ProfileLabel(L.acp.signature, report.text("fingerprint"))
    }
    if (report.list("environment").isNotEmpty()) {
        ProfileLabel(L.acp.environment, report.list("environment").joinToString("\n") { entry ->
            val v = entry.jsonObject
            v.field("key") + " · " + v.field("origin") + " · " + v.field("mode") +
                if (v.field("mode") in listOf("empty","unset")) "" else " · " + L.acp.masked
        })
    }
    val refs = report.list("environment").map { it.jsonObject }.filter { it.field("mode") == "secret" }
    if (refs.isNotEmpty() && allowLaunch) {
        Text(L.acp.secretHelp)
        refs.distinctBy { it.field("alias") }.forEach { key ->
            key(key.field("alias")) { SecretBinding(e, check, key) }
        }
    }
    ProfileLabel(L.acp.sourceOrigin, report.obj("origins").entries.sortedBy { it.key }.joinToString("\n") {
        it.key + " · " + it.value.jsonPrimitive.content
    })
    if (e.dirty) Text(L.acp.saveOnly, style = MaterialTheme.typography.labelLarge)
    if (check.passed && allowLaunch) {
        Button(enabled = !e.busy && !e.dirty, onClick = { e.run(scope) {
            e.pending = e.actions.reviewTest(check, chat = true).also { approval ->
                approval.excerpt=e.contextDraft
                if(e.recovered.isNotEmpty())approval.media=AcpPending(e.recoverable.items.filter{it.id in e.recovered},
                    e.recoverable.annotations.filterKeys{it in e.recovered})
            }
        } }) { Text(L.acp.chatReview) }
        FilledTonalButton(enabled = !e.busy && !e.dirty, onClick = { e.run(scope) {
            e.pending = e.actions.reviewTest(check, chat = true, history = true)
        } }) { Text(L.acp.historyReview) }
        FilledTonalButton(enabled = !e.busy && !e.dirty, onClick = { e.run(scope) {
            e.pending = e.actions.reviewTest(check)
        } }) { Text(L.acp.testConnection) }
        OutlinedButton(enabled=!e.busy && !e.dirty,onClick={e.run(scope){e.pending=e.actions.reviewTest(check,options=true)}}){Text(L.acp.inspectOptions)}
    }
}

@Composable private fun SecretBinding(e: AcpEditor, check: AcpPreflight, ref: JsonObject) {
    val scope = rememberCoroutineScope()
    val value = remember(check) { TextFieldState() }
    val alias = ref.text("alias")
    val available = ref["available"] == JsonPrimitive(true)
    Text(alias + " · " + if (available) L.acp.bound else L.acp.secretMissing)
    OutlinedSecureTextField(value, Modifier.fillMaxWidth(), label = { Text(L.acp.secretValue) },
        textObfuscationMode = TextObfuscationMode.Hidden)
    fun bind(newValue: String?) {
        value.clearText()
        e.run(scope) {
            e.actions.bind(check.draft, alias, newValue, check)
            e.check()
        }
    }
    ProfileRow {
        Button(enabled = !e.busy && value.text.length in 1..16384, onClick = { bind(value.text.toString()) }) {
            Text(L.acp.bindSecret)
        }
        if (available) TextButton(enabled = !e.busy, onClick = { bind(null) }) { Text(L.acp.removeSecret) }
    }
}

@Composable private fun ConnectionApproval(e: AcpEditor, review: AcpTestReview, allowed: Boolean, start: suspend (AcpTestReview) -> Unit) {
    val scope = rememberCoroutineScope()
    val details = review.inspection
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (review.options) L.acp.inspectOptionsHint else if (review.history) L.acp.historyWarning else if (review.chat) L.acp.chatWarning else L.acp.testWarning)
        ProfileLabel(L.acp.target, details.text("platform") + " · " + review.checked.host.takeLast(12))
        ProfileLabel(L.acp.program, details.text("program"))
        ProfileLabel(L.acp.argumentList, details.list("args").pretty())
        ProfileLabel(L.acp.environment, details.list("envNames").pretty())
        ProfileLabel(L.acp.cwd, details.text("workspace"))
        val roots = review.checked.report.list("roots")
        if (roots.isNotEmpty()) ProfileLabel(L.acp.extraRoots, roots.pretty())
        ProfileLabel("SHA-256", details.text("sha256"))
        ProfileLabel(L.acp.accountLabel, review.checked.draft.account)
        if (review.chat) {
            ContextDisclosure(review.checked.report)
            ProfileLabel(L.acp.reviewChoices,review.checked.report.list("options").pretty())
        }
        review.excerpt?.let { ProfileLabel(L.acp.freshContext,it) }
        review.media?.let { ProfileLabel(L.acp.pendingMedia,it.items.joinToString("\n") { file->AcpContent.visible(file.name) }) }
        ProfileRow {
            Button(enabled = !e.busy && allowed, onClick = { e.run(scope) {
                try {
                    if (review.options) e.provisional=e.actions.inspectOptions(review)
                    else if (review.chat) start(review)
                    else {
                        val version = e.actions.test(review)
                        e.info = L.acp.testPassed + " · ACP v" + version
                        e.installs = null
                    }
                } finally {
                    e.pending = null
                    e.checked = null
                    e.once = ""
                    e.inputs = ""
                }
            } }) { Text(if (review.options) L.acp.inspectOptionsStart else if (review.history) L.acp.historyLaunch else if (review.chat) L.acp.startChat else L.acp.testApprove) }
            TextButton(enabled = !e.busy, onClick = { e.pending = null }) { Text(L.common.cancel) }
        }
    }
}
