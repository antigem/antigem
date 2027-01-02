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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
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
    val projectHint: String = "", val projects: List<String> = emptyList(),
    val setupHost: AcpHostFacts = AcpHostFacts.local(),
) {
    var savedHere by mutableStateOf(false)
    var tested by mutableStateOf(false)
    var advanced by mutableStateOf(false)
    var settings by mutableStateOf(false)
    var manage: (() -> Unit)? = null
    var createFolder by mutableStateOf<(suspend () -> String)?>(null)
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
                    "installation_runtime" -> when {
                        section == AcpSection.GENERAL -> L.acp.programMissing
                        draft?.document?.obj("source")?.field("target") == "termux-bun" ->
                            if (document.obj("source").field("id") == "codex-acp") L.acp.termuxCodex else L.acp.bunMissing
                        draft?.document?.obj("source")?.field("target") == "termux-node" -> L.acp.nodeMissing
                        draft?.document?.obj("source")?.field("target") == "linux-aarch64" &&
                            setupHost.os == "termux" -> L.acp.loaderMissing
                        installs?.list("versions")?.isNotEmpty() == true -> L.acp.packageFailed
                        else -> L.acp.missingRuntime
                    }
                    "offline" -> L.acp.bridgeUnavailable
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

    fun newProfile(route: AcpDistribution? = null) {
        val initial = listing?.let { AcpDocuments.newListingProfile(it, route, setupHost) }
            ?: AcpDocuments.template()
        open(AcpDraft(document = initial, project = projectHint))
    }

    fun open(d: AcpDraft?, saved: AcpDraft? = d?.takeIf { it.revision > 0 }) {
        draft = d
        advanced = false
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

    fun resetCheck() { tested = false; pending = null; provisional = null; checked = null; error = null; info = null }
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
        savedHere = true
        refresh()
        info = L.acp.savedProfile
    }

    // Resolve a short command on the same bridge as the check. Only a later
    // one-time approval can start the resolved executable.
    suspend fun saveAndCheck() {
        if (dirty) save()
        val saved = requireNotNull(draft)
        val name = saved.document.field("program")
        if (saved.document.field("runtime") == "existing" && name.isNotBlank() &&
            '/' !in name && '\\' !in name && "managed" !in saved.document) {
            val result = actions.installation(saved).locate(name)
            draft = saved.copy(document = saved.document.putText("program", result.text("path")))
            save()
        }
        check()
    }

    suspend fun review(chat: Boolean) {
        check()
        val result = requireNotNull(checked)
        if (!result.passed) return
        pending = actions.reviewTest(result, chat = chat).also { approval ->
            if (chat) {
                approval.excerpt = contextDraft
                if (recovered.isNotEmpty()) approval.media = AcpPending(
                    recoverable.items.filter { it.id in recovered }, recoverable.annotations.filterKeys { it in recovered })
            }
        }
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

@Composable internal fun AcpProfileDialog(editor: AcpEditor, allowLaunch: Boolean, start: suspend (AcpTestReview) -> Unit,
    quick: Boolean = false, settings: Boolean = false, manage: (() -> Unit)? = null,
    createFolder: (suspend () -> String)? = null, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val e = editor
    LaunchedEffect(e) {
        e.settings = settings
        e.manage = manage
        e.createFolder = createFolder
        e.run(scope) {
            if (quick && allowLaunch) e.review(chat = true) else e.refresh()
        }
    }
    fun back() {
        if (e.busy) return
        when {
            quick && !e.dirty -> close()
            e.pending != null -> e.pending = null
            e.exporting != null -> e.exporting = null
            e.importing -> e.importing = false
            e.draft == null -> close()
            e.section != AcpSection.GENERAL -> e.section = AcpSection.GENERAL
            e.dirty -> e.confirmDiscard = true
            settings && e.savedHere -> close()
            else -> e.open(null)
        }
    }
    val item = e.draft
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(12.dp).widthIn(max = 740.dp).fillMaxWidth().heightIn(max = 810.dp)
            .fillMaxHeight().imePadding(), shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        AcpHeading(when {
                            e.choosing -> L.acp.otherRoutes
                            e.importing -> L.acp.importProfile
                            item == null -> L.acp.profiles
                            e.pending != null || e.section == AcpSection.GENERAL -> item.label.ifBlank { L.acp.profileEditor }
                            else -> e.section.title()
                        }, !e.busy, ::back)
                    }
                    if (!quick && item != null && !e.dirty && e.pending == null && e.exporting == null)
                        TextButton(enabled = !e.busy, onClick = close) { Text(L.common.done) }
                }
                if (e.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                e.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                    AcpRecoveryButton(null,e.repair?:AcpRepair.R50)
                }
                e.info?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                when {
                    quick && e.busy && e.pending == null -> Text(L.acp.checkingProfile)
                    e.choosing -> DistributionChoices(e, requireNotNull(e.listing))
                    e.importing -> ProfileImport(e)
                    item == null -> ProfileList(e)
                    e.exporting != null -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(L.acp.exportHint)
                        ProfileLabel(L.acp.exportProfile, e.exporting.orEmpty())
                    }
                    e.conflict != null -> ConflictPanel(e, item, requireNotNull(e.conflict))
                    e.pending != null -> ConnectionApproval(e, requireNotNull(e.pending), allowLaunch, start, ::back)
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
    val host = e.setupHost
    Text(item.name + " · " + item.id)
    Text(L.acp.configHelp, style = MaterialTheme.typography.bodySmall)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            FilledTonalButton(onClick = { e.newProfile() }) {
                Text(L.acp.profileNew + " · " + L.acp.program)
            }
        }
        items(item.routes.sortedBy { if (item.termuxSetup(host, it) != null) AcpMatch.CHECK_INSTALL else host.match(it) }) { route ->
            HorizontalDivider()
            Text(listOfNotNull(route.kind, route.target, route.spec).joinToString(" · "), style = MaterialTheme.typography.titleSmall)
            Text(if (item.termuxSetup(host, route) != null) L.acp.termuxPreset else host.match(route).reason(),
                style = MaterialTheme.typography.bodySmall)
            route.archive?.let { ProfileLabel(L.acp.sourceOrigin, it) }
            Button(onClick = { e.newProfile(route) },
                enabled = route.runtime != null && !e.busy) { Text(L.acp.useCurrent) }
        }
    }
}

@Composable private fun ProfileList(e: AcpEditor) {
    val scope = rememberCoroutineScope()
    ProfileRow {
        FilledTonalButton(enabled = !e.busy, onClick = { e.newProfile() }) { Text(L.acp.profileNew) }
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

@Composable private fun ColumnScope.ProfileImport(e: AcpEditor) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var command by remember { mutableStateOf(false) }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(L.acp.configHelp)
        ProfileRow {
            FilterChip(!command, { command = false }, label = { Text(L.acp.rawJson) })
            FilterChip(command, { command = true }, label = { Text("command · args · env") })
        }
        ProfileField(L.acp.paste, text, lines = 7, limit = AcpDocuments.MAX) { text = it }
    }
    Button(modifier = Modifier.fillMaxWidth(), enabled = text.isNotBlank() && !e.busy, onClick = { e.run(scope) {
        val doc = withContext(Dispatchers.Default) { AcpDocuments.import(text, command) }
        e.open(AcpDraft(document = doc, project = e.projectHint))
    } }) { Text(L.acp.importReview) }
}

private fun AcpSection.title() = when (this) {
    AcpSection.GENERAL -> L.acp.form
    AcpSection.INSTALL -> L.acp.install
    AcpSection.ARGUMENTS -> L.acp.arguments
    AcpSection.ENV -> L.acp.variables
    AcpSection.SESSION -> L.acp.advanced
    AcpSection.PRESETS -> L.acp.projectPreset
    AcpSection.JSON -> L.acp.rawJson
    AcpSection.CHECK -> L.acp.profileCheck
    AcpSection.HISTORY -> L.acp.timeline
}

@Composable private fun ColumnScope.ProfileForm(e: AcpEditor, item: AcpDraft, allowLaunch: Boolean) {
    val scope = rememberCoroutineScope()
    val managedSetup = item.document.field("runtime") in setOf("npx", "uvx", "binary") &&
        item.document.obj("source").field("kind") == item.document.field("runtime") && item.document.field("managed").isEmpty()
    fun go(section: AcpSection) {
        e.run(scope) {
            e.applyRaw()
            if (section == AcpSection.HISTORY && item.revision > 0)
                e.history = withContext(Dispatchers.IO) { e.actions.storage.revisions(item.id) }
            e.section = section
            if (section == AcpSection.INSTALL && !e.dirty && allowLaunch) {
                val api = e.actions.installation(item)
                e.installer = api
                e.installs = api.state()
            }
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
                    ProfileBasics(e, item, managedSetup, allowLaunch)
                    AcpGroup {
                        if (!managedSetup) AcpLinkRow(Icons.Outlined.Download, L.acp.install) { go(AcpSection.INSTALL) }
                        AcpLinkRow(Icons.Outlined.Terminal, L.acp.arguments) { go(AcpSection.ARGUMENTS) }
                        AcpLinkRow(Icons.Outlined.Tune, L.acp.moreOptions) { e.advanced = !e.advanced }
                    }
                    if (e.advanced) {
                        if (allowLaunch && e.dirty) TextButton(enabled = !e.busy, onClick = {
                            e.run(scope) { e.check() }
                        }) { Text(L.acp.preflight) }
                        AcpGroup {
                            AcpLinkRow(Icons.Outlined.Key, L.acp.variables) { go(AcpSection.ENV) }
                            AcpLinkRow(Icons.Outlined.Security, L.acp.advanced) { go(AcpSection.SESSION) }
                            AcpLinkRow(Icons.Outlined.FolderOpen, L.acp.projectPreset) { go(AcpSection.PRESETS) }
                            AcpLinkRow(Icons.Outlined.Code, L.acp.rawJson) { go(AcpSection.JSON) }
                            AcpLinkRow(Icons.Outlined.History, L.acp.timeline) { go(AcpSection.HISTORY) }
                        }
                        ProfileRow {
                            TextButton(enabled = !e.busy, onClick = { e.run(scope) { e.save(copy = true) } }) { Text(L.acp.copyProfile) }
                            TextButton(enabled = !e.busy, onClick = { e.run(scope) {
                                e.applyRaw()
                                e.exporting = AcpDocuments.portable(e.document).pretty()
                            } }) { Text(L.acp.exportProfile) }
                        }
                    }
                }
                AcpSection.INSTALL -> AcpInstaller(e, item, allowLaunch, scope)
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
    if (e.section == AcpSection.GENERAL) {
        if (allowLaunch) {
            val hasFolder = item.project.isNotBlank() || item.document.field("cwd").let {
                it.isNotBlank() && it != "\${workspace.path}"
            }
            val layered = e.once.isNotBlank() || listOf("template", "session", "presets", "registry").any { it in item.document }
            val canCheck = item.label.isNotBlank() && (layered || hasFolder &&
                (managedSetup || item.document.field("program").isNotBlank()))
            Button(enabled = !e.busy && canCheck, modifier = Modifier.fillMaxWidth(), onClick = {
                e.run(scope) {
                    if (managedSetup) {
                        if (e.dirty) e.save()
                        e.info = null
                        e.section = AcpSection.INSTALL
                        val api = e.actions.installation(requireNotNull(e.draft))
                        e.installer = api
                        val current = api.state()
                        e.installs = current
                        val src = item.document.obj("source")
                        if (current.matchingVersion(src) == null &&
                            (src.field("kind") != "binary" || src.field("sha256").isNotBlank())) {
                            e.installs = api.preview(AcpInstallInputs())
                        }
                    } else e.saveAndCheck()
                }
            }) { Text(when {
                managedSetup && e.dirty -> L.acp.reviewInstall
                managedSetup -> L.acp.manageFiles
                e.dirty -> L.acp.saveCheck
                else -> L.acp.preflight
            }) }
        }
    }
    if (e.dirty) {
        OutlinedButton(enabled = !e.busy && item.label.isNotBlank(), modifier = Modifier.fillMaxWidth(),
            onClick = { e.run(scope) { e.save() } }) { Text(L.acp.saveDraft) }
    } else if (e.section != AcpSection.GENERAL && e.section != AcpSection.CHECK && e.section != AcpSection.INSTALL) {
        TextButton(enabled = !e.busy, onClick = { go(AcpSection.GENERAL) }) { Text(L.common.back) }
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

@Composable internal fun AcpSetupFinished(e: AcpEditor) {
    AcpGroup {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(e.draft?.label.orEmpty(), style = MaterialTheme.typography.titleMedium)
            Text(L.acp.afterSetup, style = MaterialTheme.typography.bodyMedium)
            e.manage?.let { open ->
                Button(onClick = open, enabled = !e.busy, modifier = Modifier.fillMaxWidth()) { Text(L.settings.home.selection) }
            }
        }
    }
}

private fun hostLabel(platform: String) = if (platform.startsWith("android/")) L.acp.thisPhone else platform

internal fun acpAccountLabel(account: String) =
    if (account == "no-login") L.acp.noAccountAlias else AcpContent.visible(account)

@Composable private fun ProfilePreview(e: AcpEditor, allowLaunch: Boolean) {
    val scope = rememberCoroutineScope()
    if (e.checked == null && e.provisional == null && !e.tested) {
        Text(L.acp.preflightInfo)
        if (allowLaunch) Button(enabled = !e.busy, onClick = { e.run(scope) { e.check() } }) { Text(L.acp.preflight) }
    }
    if (e.tested && e.settings) AcpSetupFinished(e)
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
    Text(when {
        e.busy -> L.acp.checkingProfile
        check.passed -> L.acp.preflightPass
        else -> L.acp.preflightFail
    }, style = MaterialTheme.typography.titleMedium)
    Text(hostLabel(report.field("platform")) + " · " + acpAccountLabel(report.field("account")),
        style = MaterialTheme.typography.bodyMedium)
    report.list("issues").forEach { v ->
        val issue = v.jsonObject
        val reason=when(issue.field("code")){
            "absolute_path_required" -> if (issue.field("field") == "program") L.acp.programHint else L.acp.folderHint
            "executable_unavailable" -> L.acp.programMissing
            "workspace_unavailable" -> L.acp.folderHint
            "invalid_bind_path" -> L.acp.ubuntuFolderInvalid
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
        AcpGroup {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ProfileLabel(L.acp.program, report.field("program"))
                ProfileLabel(L.acp.cwd, report.field("cwd"))
            }
        }
    }
    val refs = report.list("environment").map { it.jsonObject }.filter { it.field("mode") == "secret" }
    if (refs.isNotEmpty() && allowLaunch) {
        Text(L.acp.secretHelp)
        refs.distinctBy { it.field("alias") }.forEach { key ->
            key(key.field("alias")) { SecretBinding(e, check, key) }
        }
    }
    if (e.dirty) Text(L.acp.saveOnly, style = MaterialTheme.typography.labelLarge)
    if (check.passed && allowLaunch) {
        if (!e.settings) {
            Button(enabled = !e.busy && !e.dirty, modifier = Modifier.fillMaxWidth(), onClick = {
                e.run(scope) {
                    e.pending = e.actions.reviewTest(check, chat = true).also { approval ->
                        approval.excerpt = e.contextDraft
                        if (e.recovered.isNotEmpty()) approval.media = AcpPending(
                            e.recoverable.items.filter { it.id in e.recovered },
                            e.recoverable.annotations.filterKeys { it in e.recovered })
                    }
                }
            }) { Text(L.acp.chatReview) }
            FilledTonalButton(enabled = !e.busy && !e.dirty, onClick = { e.run(scope) {
                e.pending = e.actions.reviewTest(check, chat = true, history = true)
            } }) { Text(L.acp.historyReview) }
        }
        FilledTonalButton(enabled = !e.busy && !e.dirty, onClick = { e.run(scope) {
            e.pending = e.actions.reviewTest(check)
        } }) { Text(L.acp.testConnection) }
        OutlinedButton(enabled=!e.busy && !e.dirty,onClick={e.run(scope){e.pending=e.actions.reviewTest(check,options=true)}}){Text(L.acp.inspectOptions)}
    }
    var expanded by remember(check) { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) L.acp.lessDetails else L.acp.moreDetails) }
    if (expanded) {
        ProfileLabel(L.acp.target, report.field("platform") + " · " + check.host.takeLast(12))
        if (check.passed) {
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
        ProfileLabel(L.acp.sourceOrigin, report.obj("origins").entries.sortedBy { it.key }.joinToString("\n") {
            it.key + " · " + it.value.jsonPrimitive.content
        })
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

@Composable private fun ColumnScope.ConnectionApproval(e: AcpEditor, review: AcpTestReview, allowed: Boolean, start: suspend (AcpTestReview) -> Unit,
    cancel: () -> Unit) {
    val scope = rememberCoroutineScope()
    val details = review.inspection
    val args = details.list("args")
    // Only abbreviate the app-owned package prefix of a leased installation.
    // The exact entry and every user argument remain available for review.
    val build = review.checked.draft.document.field("managed")
    val document = review.checked.draft.document
    val source = document.obj("source")
    val managedIndex = when (document.field("runtime")) {
        "npx" -> 0
        "binary" -> when (source.field("target")) {
            "termux-node" -> 0
            "termux-bun", "linux-aarch64" -> 2
            else -> -1
        }
        else -> -1
    }
    val entry = (args.getOrNull(managedIndex) as? JsonPrimitive)?.content.orEmpty()
    val marker = "/$build/tree/"
    val managedEntry = when {
        build.isEmpty() || !entry.startsWith("/") || marker !in entry -> null
        document.field("runtime") == "npx" -> entry.substringAfter(marker).removePrefix("node_modules/")
        entry.substringAfter(marker) == source.field("command").removePrefix("./") -> entry.substringAfter(marker)
        else -> null
    }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (review.options) L.acp.inspectOptionsHint else if (review.history) L.acp.historyWarning else if (review.chat) L.acp.chatWarning else L.acp.testWarning)
        AcpGroup {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(hostLabel(details.text("platform")), style = MaterialTheme.typography.titleMedium)
                ProfileLabel(L.acp.program, details.text("program"))
                if (managedEntry != null && managedIndex == 0)
                    ProfileLabel(L.acp.managedEntry, AcpContent.visible(managedEntry))
                val visibleArgs = when {
                    managedEntry == null -> args
                    managedIndex == 0 -> args.drop(1)
                    else -> args.mapIndexed { index, value ->
                        if (index == managedIndex) JsonPrimitive(managedEntry) else value
                    }
                }
                if (visibleArgs.isNotEmpty()) ProfileLabel(L.acp.argumentList, visibleArgs.joinToString("\n"))
                if (details.list("envNames").isNotEmpty()) ProfileLabel(L.acp.environment,
                    details.list("envNames").joinToString { AcpContent.visible(it.jsonPrimitive.content) })
                ProfileLabel(L.acp.projectPath, details.text("workspace"))
                ProfileLabel(L.acp.accountLabel, acpAccountLabel(review.checked.draft.account))
            }
        }
        val roots = review.checked.report.list("roots")
        if (roots.isNotEmpty()) ProfileLabel(L.acp.extraRoots, roots.pretty())
        val policies = review.checked.report.obj("policies").filterValues { it == JsonPrimitive(true) }
        if (policies.isNotEmpty()) ProfileLabel(L.acp.policies, policies.keys.joinToString())
        var full by remember(review) { mutableStateOf(false) }
        TextButton(onClick = { full = !full }) { Text(if (full) L.acp.lessDetails else L.acp.moreDetails) }
        if (full) {
            ProfileLabel(L.acp.target, details.text("platform") + " · " + review.checked.host)
            if (managedEntry != null) ProfileLabel(L.acp.argumentList, args.joinToString("\n"))
            ProfileLabel("SHA-256", details.text("sha256"))
        }
        if (review.chat) {
            ContextDisclosure(review.checked.report)
            if (review.checked.report.list("options").isNotEmpty())
                ProfileLabel(L.acp.reviewChoices,review.checked.report.list("options").pretty())
        }
        review.excerpt?.let { ProfileLabel(L.acp.freshContext,it) }
        review.media?.let { ProfileLabel(L.acp.pendingMedia,it.items.joinToString("\n") { file->AcpContent.visible(file.name) }) }
    }
    ProfileRow {
        Button(enabled = !e.busy && allowed, onClick = { e.run(scope) {
            try {
                if (review.options) e.provisional=e.actions.inspectOptions(review)
                else if (review.chat) start(review)
                else {
                    val version = e.actions.test(review)
                    e.info = L.acp.testPassed + " · ACP v" + version
                    e.tested = true
                    if (review.checked.draft.document.field("managed").isNotEmpty()) {
                        e.section = AcpSection.INSTALL
                        val api = e.actions.installation(review.checked.draft)
                        e.installer = api
                        e.installs = api.state()
                    }
                }
            } finally {
                e.pending = null
                e.checked = null
                e.once = ""
                e.inputs = ""
            }
        } }) {
            Text(when {
                e.busy -> L.acp.connectingProgram
                review.options -> L.acp.inspectOptionsStart
                review.history -> L.acp.historyLaunch
                review.chat -> L.acp.startChat
                else -> L.acp.testApprove
            })
        }
        TextButton(enabled = !e.busy, onClick = cancel) { Text(L.common.cancel) }
    }
}
