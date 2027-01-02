package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.*
import ai.antigem.i18n.L
import ai.antigem.ui.foundation.LocalUiSelectionHost
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonObject
import java.text.DateFormat
import java.util.Date

private enum class CatalogPage { HOME, LIST, SOURCES, MANUAL, FILTERS, COMPARE, DETAILS }

// A small set of familiar names first. Preserve the normal catalog relevance order for searches.
private val firstPhoneAgents = listOf("codex-acp", "claude-acp", "gemini", "opencode", "antigravity-acp")

private fun AcpSubset.title() = when (this) {
    AcpSubset.ALL -> L.acp.allAgents
    AcpSubset.SAVED -> L.acp.savedAgents
    AcpSubset.RECENT -> L.acp.recentAgents
    AcpSubset.DIRECTORY -> L.acp.directory
    AcpSubset.READY -> L.acp.ready
    AcpSubset.INSTALLED -> L.acp.installed
    AcpSubset.SETUP -> L.acp.needsSetup
    AcpSubset.ELSEWHERE -> L.acp.otherHosts
    AcpSubset.UPDATES -> L.acp.updates
}
internal fun AcpMatch.reason() = when (this) {
    AcpMatch.CHECK_INSTALL -> L.acp.availableRoute
    AcpMatch.NO_DIGEST -> L.acp.missingDigest
    AcpMatch.RUNTIME -> L.acp.needsRuntime
    AcpMatch.UNKNOWN_HOST -> L.acp.needsHost
    AcpMatch.WRONG_HOST -> L.acp.unsupported
    AcpMatch.MANUAL -> L.acp.needsManual
    AcpMatch.UNSUPPORTED -> L.acp.inert
}
private fun AcpSource.display() = when (origin) {
    ACP_PUBLIC -> "ACP Registry"
    ACP_MANUAL -> L.acp.manualFact
    ACP_DIRECTORY -> L.acp.directory
    else -> origin
} + if (preview) " · Preview" else ""
private fun checkedDate(time: Long) = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time))

@Composable private fun CatalogRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable private fun CatalogFact(label: String, value: String?) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        SelectionContainer { Text(value.orEmpty().ifBlank { L.acp.unknown }, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable internal fun AcpHeading(title: String, enabled: Boolean, back: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(enabled = enabled, onClick = back) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, L.common.back)
        }
        Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable internal fun AcpGroup(content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        color = if (colors.surface == androidx.compose.ui.graphics.Color.Black)
            androidx.compose.ui.graphics.Color(0xff1b1b1b) else colors.surfaceContainer) {
        Column(content = content)
    }
}

@Composable internal fun AcpLinkRow(icon: ImageVector, label: String, modifier: Modifier = Modifier, action: () -> Unit) {
    Row(modifier.fillMaxWidth().clickable(onClick = action).heightIn(min = 52.dp).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun AcpBrowser(
    backend: AcpChatBackend, allowLaunch: Boolean, select: (String) -> Unit,
    settings: Boolean = false, projectHint: String = "", projects: List<String> = emptyList(), close: () -> Unit = backend::dismiss, manage: (() -> Unit)? = null,
    createFolder: (suspend () -> String)? = null,
    ubuntuSetup: (@Composable (AcpListing, (JsonObject) -> Unit) -> Unit)? = null,
    termuxSetup: (@Composable (AcpListing, () -> Unit) -> Unit)? = null,
    directExample: Boolean = false,
) {
    var page by remember { mutableStateOf(if (settings) CatalogPage.LIST else CatalogPage.HOME) }
    var filters by remember { mutableStateOf(AcpFilters()) }
    val localHost = if (allowLaunch && backend.termuxArm64()) AcpHostFacts("termux", "aarch64")
        else remember { AcpHostFacts.local() }
    val phoneCatalog = settings && localHost.os == "termux"
    var phoneOnly by remember(backend, phoneCatalog) { mutableStateOf(phoneCatalog && filters.subset == AcpSubset.ALL) }
    var selected by remember { mutableStateOf<String?>(null) }
    var compare by remember { mutableStateOf(listOf<String>()) }
    val state = rememberLazyListState()
    var library by remember { mutableStateOf<AcpLibrary?>(null) }
    var editor by remember(backend) { mutableStateOf<AcpEditor?>(null) }
    var local by remember(backend) { mutableStateOf(false) }
    if (local) {
        AcpLocalHistory(backend, select, { draft,excerpt,media ->
            local=false
            editor=AcpEditor(backend.profiles).apply { open(draft); contextDraft=excerpt; recoverable=media }
        }) { local = false }
        return
    }

    val project = if (settings) null else backend.requestedProject.collectAsState().value
    LaunchedEffect(project){if(project!=null&&editor==null)editor=AcpEditor(backend.profiles)}
    LaunchedEffect(editor,editor?.draft?.id,project){
        val current=editor
        val draft=current?.draft
        if(current!=null&&draft!=null&&project!=null){
            current.edit(draft.document,requireNotNull(project))
            backend.requestedProject.value=null
        }
    }
    val excerpt = if (settings) null else backend.link.excerpt.collectAsState().value
    LaunchedEffect(excerpt){if(excerpt!=null&&editor==null)editor=AcpEditor(backend.profiles)}
    LaunchedEffect(editor,editor?.draft?.id,excerpt){
        val owner=editor
        if(owner?.draft!=null&&excerpt!=null){owner.contextDraft=excerpt;backend.link.excerpt.value=null}
    }
    val currentEditor = editor
    if (currentEditor != null) {
        AcpProfileDialog(currentEditor, allowLaunch, { backend.startProfile(it, select) }, settings = settings, manage = manage, createFolder = createFolder) {
            editor = null
            if (settings && currentEditor.entries.entries.isNotEmpty() && currentEditor.savedHere) close()
            if (!settings) {
                backend.link.excerpt.value = null
                backend.requestedProject.value = null
            }
        }
        return
    }
    val updates by backend.profiles.storage.changes.collectAsState()
    val profiles by produceState<List<AcpDraft>>(emptyList(), updates) {
        value = withContext(Dispatchers.IO) {
            runCatching { backend.profiles.storage.list().entries }.getOrDefault(emptyList())
        }
    }
    val facts by backend.profiles.observations.collectAsState()
    val observed = if (allowLaunch && backend.profiles.observationsCurrent()) facts else emptyMap()
    val store = backend.catalog
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    // Filtering by a registry platform previews its compatibility only. Launch
    // always obtains its own current target from the reviewed host.
    val host = remember(filters.target, localHost) { AcpHostFacts.forTarget(filters.target) ?: localHost }
    fun navigate(to: CatalogPage) { page = to; failure = null }
    fun perform(back: Boolean = false, action: () -> Unit = {}) {
        if (busy) return
        busy = true
        failure = null
        scope.launch {
            try {
                library = withContext(Dispatchers.IO) { action(); store.library() }
                compare = compare.filter { library?.entries?.containsKey(it) == true }
                if (back) navigate(CatalogPage.LIST)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failure = L.acp.catalogFailure }
            finally { busy = false }
        }
    }
    LaunchedEffect(store) { perform() }
    fun back() {
        when (page) {
            CatalogPage.HOME -> close()
            CatalogPage.LIST -> if (settings) close() else navigate(CatalogPage.HOME)
            else -> navigate(CatalogPage.LIST)
        }
    }
    val title = when (page) {
        CatalogPage.HOME -> L.acp.settingsTitle
        CatalogPage.LIST -> L.acp.catalog
        CatalogPage.SOURCES -> L.acp.sources
        CatalogPage.MANUAL -> L.acp.manual
        CatalogPage.FILTERS -> L.acp.filters
        CatalogPage.COMPARE -> L.acp.compare
        CatalogPage.DETAILS -> library?.entries?.get(selected)?.name ?: L.acp.catalog
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(12.dp).widthIn(max = 760.dp).fillMaxWidth().heightIn(max = 810.dp)
            .fillMaxHeight().imePadding(), shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AcpHeading(title, !busy, ::back)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                val catalog = library
                if (catalog?.unreadable == true) Text(L.acp.storage, color = MaterialTheme.colorScheme.error)
                if (page == CatalogPage.HOME) {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (profiles.isEmpty()) Text(L.acp.hubIntro, style = MaterialTheme.typography.bodyMedium)
                        else AcpGroup {
                            profiles.forEach { profile ->
                                AcpLinkRow(Icons.Outlined.SmartToy, profile.label) {
                                    editor = AcpEditor(backend.profiles, library = catalog).apply { open(profile) }
                                }
                            }
                        }
                        Button(onClick = { navigate(CatalogPage.LIST) }, modifier = Modifier.fillMaxWidth()) {
                            Text(L.acp.catalog)
                        }
                        AcpGroup {
                            AcpLinkRow(Icons.Outlined.Add, L.acp.addExisting) {
                                editor = AcpEditor(backend.profiles, projectHint = projectHint, projects = projects).apply { newProfile() }
                            }
                            AcpLinkRow(Icons.Outlined.FolderOpen, L.acp.profiles) {
                                editor = AcpEditor(backend.profiles, library = catalog, projectHint = projectHint, projects = projects)
                            }
                            AcpLinkRow(Icons.Outlined.History, L.acp.history) { local = true }
                        }
                        AcpGroup {
                            if (allowLaunch) AcpLinkRow(Icons.Outlined.PlayArrow, L.acp.example) {
                                backend.dismiss()
                                backend.reviewExample(1)
                            }
                            if (allowLaunch && directExample) AcpLinkRow(Icons.Outlined.PlayArrow, L.acp.examplePreview) {
                                backend.dismiss()
                                backend.reviewExample(2)
                            }
                            if (backend.link.vault != null) AcpLinkRow(Icons.Outlined.Devices, L.acp.link) {
                                backend.link.open.value = true
                            }
                        }
                        AcpRecoveryButton(backend)
                    }
                } else if (catalog == null) {
                    if (!busy) TextButton(onClick = { perform() }) { Text(L.common.retry) }
                } else when (page) {
                    CatalogPage.HOME -> Unit
                    CatalogPage.LIST -> {
                        val showUbuntu = phoneCatalog && ubuntuSetup != null
                        val found by produceState<List<AcpListing>>(emptyList(), catalog, filters, observed, localHost, phoneOnly, showUbuntu) {
                            value = withContext(Dispatchers.Default) {
                                val matches = filters.search(catalog.catalogs, host, catalog.saved, catalog.recent, observed)
                                if (phoneOnly) {
                                    val phone = matches.filter {
                                        it.hasTermuxSetup(localHost) ||
                                            (showUbuntu && it.id != "opencode-v2" && it.termuxSeed(localHost) != null)
                                    }
                                    if (filters.query.isNotBlank()) phone else phone.sortedBy { entry ->
                                        firstPhoneAgents.indexOf(entry.id).takeIf { it >= 0 } ?: firstPhoneAgents.size
                                    }
                                } else if (filters.query.isBlank() && filters.subset == AcpSubset.ALL && filters.target == null)
                                    matches.sortedBy { it.suggestedRoute(localHost) == null && it.termuxCommand(localHost) == null }
                                else matches
                            }
                        }
                        fun allResults() {
                            phoneOnly = false
                            filters = AcpFilters(query = filters.query)
                        }
                        LaunchedEffect(filters, phoneOnly) { state.scrollToItem(0) }
                        OutlinedTextField(filters.query, { filters = filters.copy(query = it.take(256)) },
                            Modifier.fillMaxWidth().testTag("acp-search"), singleLine = true,
                            placeholder = { Text(L.acp.catalogHint, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                        CatalogRow {
                            if (phoneCatalog) FilterChip(phoneOnly, {
                                filters = AcpFilters(query = filters.query)
                                phoneOnly = true
                            }, label = { Text(L.acp.thisPhone) })
                            FilterChip(!phoneOnly && filters.subset == AcpSubset.ALL, ::allResults,
                                label = { Text(L.acp.allAgents) })
                            FilterChip(filters.subset == AcpSubset.SAVED, {
                                phoneOnly = false
                                filters = filters.copy(subset = AcpSubset.SAVED)
                            },
                                label = { Text(L.acp.savedAgents) })
                            TextButton(onClick = { navigate(CatalogPage.FILTERS) },
                                contentPadding = PaddingValues(horizontal = 4.dp)) {
                                if (phoneCatalog) {
                                    Icon(Icons.Outlined.FilterList, L.acp.filters, Modifier.size(20.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(found.size.toString())
                                } else Text(L.acp.filters + " · " + found.size)
                            }
                            if (compare.isNotEmpty()) TextButton(onClick = { navigate(CatalogPage.COMPARE) }) {
                                Text(L.acp.compare + " · " + compare.size)
                            }
                        }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = state) {
                            if (found.isEmpty()) item {
                                if (phoneOnly) {
                                    Text(L.acp.noPhoneSetup, style = MaterialTheme.typography.bodyMedium)
                                    TextButton(onClick = ::allResults) { Text(L.acp.searchAllAgents) }
                                } else Text(L.acp.noResults)
                            }
                            items(found, key = { it.key }) { item ->
                                ListItem(
                                    content = { Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                    supportingContent = {
                                        val route = item.suggestedRoute(localHost)
                                        val saved = profiles.any { it.document.obj("source").field("key") == item.key }
                                        val tryUbuntu = showUbuntu && item.termuxSeed(localHost) != null &&
                                            item.termuxCommand(localHost) == null && !item.hasTermuxSetup(localHost)
                                        val action = when {
                                            saved -> L.acp.configuredProfile
                                            tryUbuntu -> L.acp.tryUbuntu
                                            item.termuxCommand(localHost) != null -> L.acp.termuxPreset
                                            item.preparedTermux(localHost) != null && termuxSetup != null -> L.acp.installAgent
                                            item.preparedTermux(localHost) != null -> L.acp.termuxKit
                                            route == null -> L.acp.manualSetup
                                            else -> L.acp.installAgent
                                        }
                                        val runtime = when {
                                            tryUbuntu -> null
                                            route?.target == "linux-aarch64" && item.termuxSetup(localHost, route) != null -> "Linux ARM64"
                                            else -> route?.runtime
                                        }
                                        Text(listOfNotNull(action, runtime, item.source.display()).joinToString(" · "),
                                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    },
                                    trailingContent = {
                                        if (item.key in catalog.saved) Icon(Icons.Outlined.Star, L.acp.savedAgents)
                                        else Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null)
                                    },
                                    modifier = Modifier.testTag("acp-entry-" + item.key).clickable {
                                        selected = item.key
                                        navigate(CatalogPage.DETAILS)
                                        scope.launch {
                                            try { withContext(Dispatchers.IO) { store.recent(item.key) } }
                                            catch (e: CancellationException) { throw e }
                                            catch (_: Exception) { return@launch }
                                            library = library?.let {
                                                it.copy(recent = (listOf(item.key) + (it.recent - item.key)).take(30))
                                            }
                                        }
                                    }
                                )
                                HorizontalDivider()
                            }
                        }
                        CatalogRow {
                            TextButton(onClick = { navigate(CatalogPage.SOURCES) }) { Text(L.acp.sources) }
                            TextButton(onClick = { navigate(CatalogPage.MANUAL) }) { Text(L.acp.manual) }
                        }
                    }
                    CatalogPage.FILTERS -> FilterEditor(catalog, filters) { phoneOnly = false; filters = it }
                    CatalogPage.SOURCES -> FeedEditor(catalog, store, busy) { perform(action = it) }
                    CatalogPage.MANUAL -> ManualEditor { id, name, url ->
                        phoneOnly = false
                        perform(true) { store.manual(id, name, url) }
                    }
                    CatalogPage.COMPARE -> {
                        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            compare.mapNotNull { catalog.entries[it] }.forEach { entry ->
                                Column(Modifier.width(275.dp).verticalScroll(rememberScrollState())) {
                                    Text(entry.name, style = MaterialTheme.typography.titleMedium)
                                    TextButton(onClick = { compare = compare - entry.key }) { Text(L.acp.clear) }
                                    AgentFacts(entry, catalog, host, observed[entry.key])
                                }
                            }
                        }
                    }
                    CatalogPage.DETAILS -> catalog.entries[selected]?.let { item ->
                        val route = item.suggestedRoute(localHost)
                        val setup = item.termuxSetup(localHost, route)
                        val prepared = item.preparedTermux(localHost)
                        fun useTermuxProfile() {
                            if (busy || !allowLaunch || !backend.termuxArm64()) return
                            busy = true
                            failure = null
                            scope.launch {
                                try {
                                    val doc = withContext(Dispatchers.IO) {
                                        AcpDocuments.preparedTermux(item, localHost, backend.termuxTemplate)
                                    }
                                    if (selected == item.key && page == CatalogPage.DETAILS && backend.termuxArm64()) {
                                        editor = AcpEditor(backend.profiles, library = catalog, projects = projects,
                                            setupHost = localHost).apply { open(AcpDraft(document = doc, project = projectHint)) }
                                    }
                                } catch (e: CancellationException) { throw e }
                                catch (e: AcpFailure) {
                                    failure = if (e.reason == "termux_missing") L.acp.termuxPrepareFirst else L.acp.termuxTemplateError
                                }
                                catch (_: Exception) { failure = L.acp.termuxTemplateError }
                                finally { busy = false }
                            }
                        }
                        val offerUbuntu = phoneCatalog && ubuntuSetup != null
                        val preferUbuntu = offerUbuntu && item.termuxSeed(localHost) != null &&
                            item.termuxCommand(localHost) == null && !item.hasTermuxSetup(localHost)
                        var inUbuntu by remember(item.key, item.version, offerUbuntu) { mutableStateOf(preferUbuntu) }
                        var details by remember(item.key) { mutableStateOf(false) }
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            item.description?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                            val matches = profiles.filter { it.document.obj("source").field("key") == item.key }
                            if (matches.isNotEmpty()) {
                                Text(L.acp.profiles, style = MaterialTheme.typography.labelLarge)
                                AcpGroup {
                                    matches.forEach { profile ->
                                        AcpLinkRow(Icons.Outlined.Tune, profile.label) {
                                            editor = AcpEditor(backend.profiles, library = catalog, projects = projects)
                                                .apply { open(profile) }
                                        }
                                    }
                                }
                            }
                            AcpGroup {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(listOfNotNull(item.source.display(), item.version).joinToString(" · "),
                                        style = MaterialTheme.typography.titleMedium)
                                    if (item.authors.isNotEmpty()) Text(item.authors.joinToString())
                                    if (offerUbuntu) {
                                        AcpEnvironmentChoice(inUbuntu) { inUbuntu = it; failure = null }
                                        val recommendation = when {
                                            preferUbuntu && inUbuntu -> L.acp.ubuntuFallback
                                            !inUbuntu && (item.hasTermuxSetup(localHost) || item.termuxCommand(localHost) != null) ->
                                                L.acp.termuxRecommended
                                            else -> null
                                        }
                                        if (recommendation != null)
                                            Text(recommendation, style = MaterialTheme.typography.bodySmall)
                                    }
                                    if (!inUbuntu && phoneCatalog && termuxSetup != null &&
                                        (prepared != null || item.termuxCommand(localHost) != null ||
                                            (route != null && item.termuxSeed(localHost) != null))) {
                                        termuxSetup(item) {
                                            if (selected == item.key && page == CatalogPage.DETAILS && backend.termuxArm64()) {
                                                if (route == null) useTermuxProfile()
                                                else editor = AcpEditor(backend.profiles, item, catalog, projectHint,
                                                    projects, localHost).apply { newProfile(route) }
                                            }
                                        }
                                    } else if (inUbuntu && ubuntuSetup != null) {
                                        ubuntuSetup(item) { document ->
                                            if (selected == item.key && page == CatalogPage.DETAILS && backend.termuxArm64()) {
                                                editor = AcpEditor(backend.profiles, library = catalog, projects = projects,
                                                    setupHost = localHost).apply {
                                                    open(AcpDraft(document = document, project = projectHint))
                                                }
                                            }
                                        }
                                    } else if (route != null) {
                                        val bun = setup == AcpTermuxSetup.CODEX || setup == AcpTermuxSetup.BUN
                                        val node = route.target == "termux-node"
                                        if (bun || node) {
                                            val pkg = if (item.id == "minimax-code") "@minimax-ai/code@" + item.version
                                                else item.routes.single { it.kind == "npx" }.spec
                                            Text(route.runtime + " · " + pkg)
                                        } else Text(listOfNotNull(route.runtime, route.spec ?: route.target).joinToString(" · "))
                                        if (setup == AcpTermuxSetup.GLIBC && route == item.termuxArchive(localHost))
                                            Text(L.acp.termuxNativeNpm, style = MaterialTheme.typography.bodyMedium)
                                        Text(when {
                                            setup == AcpTermuxSetup.DIRECT -> L.acp.termuxStatic
                                            setup == AcpTermuxSetup.CODEX -> L.acp.termuxCodex
                                            setup == AcpTermuxSetup.BUN -> L.acp.termuxBun
                                            setup == AcpTermuxSetup.GLIBC -> L.acp.termuxLoader
                                            setup != null -> L.acp.termuxNode
                                            route.kind == "npx" -> L.acp.nodeRequired
                                            route.kind == "uvx" -> L.acp.pythonRequired
                                            else -> L.acp.reviewDownload
                                        }, style = MaterialTheme.typography.bodySmall)
                                        if (localHost.os == "termux") {
                                            termuxTools(item.id, route.kind, route.target)?.let { TermuxCommand(it) }
                                        }
                                        Button(onClick = {
                                            editor = AcpEditor(backend.profiles, item, catalog, projectHint, projects, localHost).apply { newProfile(route) }
                                        }, modifier = Modifier.fillMaxWidth()) { Text(L.acp.installAgent) }
                                    } else if (item.termuxCommand(localHost) != null) {
                                        Text(L.acp.termuxOpenCode, style = MaterialTheme.typography.bodyMedium)
                                        TermuxCommand("pkg install opencode")
                                        Button(modifier = Modifier.fillMaxWidth(), enabled = !busy, onClick = ::useTermuxProfile) {
                                            Text(L.acp.termuxUseOpenCode)
                                        }
                                    } else if (prepared != null) {
                                        Text(L.acp.termuxKitHelp, style = MaterialTheme.typography.bodyMedium)
                                        if (prepared == "kilo") Text(L.acp.kiloRecipe)
                                        if (prepared == "docker-agent") Text(L.acp.dockerRecipe)
                                        if (prepared == "command-code") Text(L.acp.commandCodeRecipe)
                                        val localArchive = prepared == "cursor" || prepared == "devin"
                                        if (localArchive) Text(L.acp.termuxLocalArchive, style = MaterialTheme.typography.bodySmall)
                                        val prerequisite = when (prepared) {
                                            "command-code" -> "pkg install nodejs-lts npm bun && "
                                            "auggie" -> "pkg install nodejs-lts && "
                                            "grok-build" -> "pkg install brotli && "
                                            "qoder" -> "pkg install bun && "
                                            "dirac" -> "pkg install nodejs-lts npm bun ripgrep && "
                                            "nova" -> "pkg install nodejs-lts npm && "
                                            else -> ""
                                        }
                                        TermuxCommand(prerequisite + "bash \"\$PREFIX/../acp-termux/prepare.sh\" " +
                                            prepared + if (localArchive) " /path/to/archive.tar.gz" else "")
                                        Button(modifier = Modifier.fillMaxWidth(), enabled = !busy, onClick = ::useTermuxProfile) {
                                            Text(L.acp.usePrepared)
                                        }
                                    } else Text(when (item.termuxRestriction(localHost)) {
                                        TermuxRestriction.PLATFORM -> L.acp.termuxPlatform
                                        TermuxRestriction.PYTHON -> L.acp.termuxWheels
                                        TermuxRestriction.CLIENT -> L.acp.termuxUnconfirmed
                                        null -> L.acp.noPackage
                                    }, style = MaterialTheme.typography.bodyMedium)
                                    if (!inUbuntu) OutlinedButton(onClick = {
                                        editor = AcpEditor(backend.profiles, item, catalog, projectHint, projects).apply { newProfile() }
                                    }, modifier = Modifier.fillMaxWidth()) { Text(L.acp.addExisting) }
                                }
                            }
                            AcpGroup {
                                if (!inUbuntu && item.routes.isNotEmpty()) AcpLinkRow(Icons.Outlined.Tune, L.acp.otherRoutes) {
                                    editor = AcpEditor(backend.profiles, item, catalog, projectHint, projects, localHost)
                                }
                                AcpLinkRow(Icons.Outlined.Info, L.acp.packageDetails) { details = !details }
                            }
                            if (details) {
                                AgentFacts(item, catalog, host, observed[item.key])
                                if (item.icon != null) AgentIcon(item, store)
                            }
                            CatalogRow {
                            val saved = item.key in catalog.saved
                            FilterChip(saved, { perform { store.favorite(item.key) } },
                                label = { Text(if (saved) L.acp.unfavorite else L.acp.favorite) }, enabled = !busy)
                            FilterChip(item.key in compare, {
                                compare = if (item.key in compare) compare - item.key else compare + item.key
                            }, label = { Text(L.acp.compare) }, enabled = compare.size < 4 || item.key in compare)
                            if (compare.size >= 2) TextButton(onClick = { navigate(CatalogPage.COMPARE) }) {
                                Text(L.acp.compare + " · " + compare.size)
                            }
                            if (item.source.origin == ACP_MANUAL) TextButton(
                                onClick = { perform(true) { store.removeManual(item.id) } }
                            ) { Text(L.acp.clear) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun AcpEnvironmentChoice(ubuntu: Boolean, onSelect: (Boolean) -> Unit) {
    Text(L.acp.runIn, style = MaterialTheme.typography.labelLarge)
    CatalogRow {
        FilterChip(selected = !ubuntu, onClick = { onSelect(false) }, label = { Text(L.acp.termuxName) },
            leadingIcon = if (ubuntu) null else ({ Icon(Icons.Outlined.Check, null, Modifier.size(17.dp)) }))
        FilterChip(selected = ubuntu, onClick = { onSelect(true) }, label = { Text(L.acp.ubuntuName) },
            leadingIcon = if (!ubuntu) null else ({ Icon(Icons.Outlined.Check, null, Modifier.size(17.dp)) }))
    }
}

internal fun termuxTools(id: String, kind: String, target: String?): String? = when {
    target == "termux-node" -> "pkg install nodejs-lts"
    target == "termux-bun" && id == "codex-acp" -> "pkg install openssl bun codex"
    target == "termux-bun" -> "pkg install bun"
    kind == "npx" -> "pkg install nodejs-lts npm"
    else -> null
}

@Composable internal fun TermuxCommand(command: String) {
    val clipboard = LocalUiSelectionHost.current
    var copied by remember(command) { mutableStateOf(false) }
    SelectionContainer {
        Text(command, style = MaterialTheme.typography.bodyMedium,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
    }
    TextButton(onClick = { copied = clipboard.copyText(L.acp.terminal, command) }) {
        Text(if (copied) L.common.copied else L.acp.copySetupCommand)
    }
}

@Composable private fun AgentFacts(item: AcpListing, library: AcpLibrary, host: AcpHostFacts, observed: AcpObservation?) {
    val index = library.catalogs.first { it.source == item.source }
    Text(item.description.orEmpty())
    CatalogFact(L.acp.agentId, item.id)
    CatalogFact(L.acp.sourceOrigin, item.source.display() + if (index.checked > 0) " · " + checkedDate(index.checked) else "")
    if (index.format.isNotEmpty()) CatalogFact(L.acp.catalogFormat, index.format)
    CatalogFact(L.acp.release, item.version)
    CatalogFact(L.acp.target, listOfNotNull(host.os, host.arch, host.libc).joinToString(" · "))
    CatalogFact(L.acp.compatibility, when {
        item.termuxCommand(host) != null || item.termuxSetup(host, item.suggestedRoute(host)) != null -> L.acp.termuxPreset
        item.preparedTermux(host) != null -> L.acp.termuxKit
        else -> item.match(host).reason()
    })
    CatalogFact(L.acp.testStatus, if (observed?.tested == true) L.acp.tested else L.acp.untested)
    if (observed == null) Text(L.acp.evidenceUnknown, style = MaterialTheme.typography.bodySmall)
    else {
        CatalogFact(L.acp.installed, observed.installed)
        CatalogFact(L.acp.protocol, observed.protocol?.let { "ACP v$it" })
        CatalogFact(L.acp.accountLabel, observed.account)
        CatalogFact(L.acp.workspace, observed.project)
    }
    item.status?.let { CatalogFact(L.acp.catalogFact, it) }
    CatalogFact(L.acp.publisher, item.authors.joinToString())
    CatalogFact(L.acp.license, item.license)
    item.terms?.let { CatalogFact(L.acp.terms, it) }
    item.repository?.let { CatalogFact(L.acp.sourceOrigin, it) }
    item.website?.let { CatalogFact(L.acp.setupGuide, it) }
    item.adapter?.let { CatalogFact(L.acp.dependencies, it) }
    CatalogFact(L.acp.features, item.features.joinToString())
    item.routes.sortedBy { host.match(it) }.forEach { d ->
        HorizontalDivider()
        CatalogFact(L.acp.launchMethod, listOfNotNull(d.kind, d.spec, d.target).joinToString(" · "))
        Text(if (item.termuxSetup(host, d) != null) L.acp.termuxPreset else host.match(d).reason(),
            style = MaterialTheme.typography.bodySmall)
        d.archive?.let { CatalogFact(d.command.orEmpty(), it) }
        if (d.archive != null) CatalogFact("SHA-256", d.sha256)
        if (d.args.isNotEmpty()) CatalogFact(L.acp.arguments, d.args.joinToString("\n") { "“$it”" })
        if (d.env.isNotEmpty()) CatalogFact(L.acp.environment, d.env.keys.joinToString())
    }
}

@Composable private fun AgentIcon(item: AcpListing, store: AcpCatalogStore) {
    val scope = rememberCoroutineScope()
    var icon by remember(item.key) { mutableStateOf<AcpIcon?>(null) }
    var failed by remember(item.key) { mutableStateOf(false) }
    var loading by remember(item.key) { mutableStateOf(false) }
    CatalogFact(L.acp.icon, item.icon)
    val color = MaterialTheme.colorScheme.onSurface
    val value = icon
    if (value != null) {
        val paths = remember(value) {
            runCatching { value.paths.map { PathParser().parsePathString(it).toPath() } }.getOrNull()
        }
        if (paths == null) Text(L.acp.iconError)
        else Canvas(Modifier.size(40.dp)) {
            val ratio = minOf(size.width / value.width, size.height / value.height)
            scale(ratio, ratio, androidx.compose.ui.geometry.Offset.Zero) {
                paths.forEach { drawPath(it, color) }
            }
        }
    } else if (failed) Text(L.acp.iconError)
    else TextButton(enabled = !loading, onClick = {
        loading = true
        scope.launch {
            try { icon = withContext(Dispatchers.IO) { store.icon(item) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { loading = false }
        }
    }) { Text(L.acp.icon) }
}

@Composable private fun FilterEditor(library: AcpLibrary, f: AcpFilters, change: (AcpFilters) -> Unit) {
    val listings = library.entries.values
    val routes = remember(library) { listings.flatMap { it.routes } }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(AcpSubset.entries.toList()) { part ->
                FilterChip(f.subset == part, { change(f.copy(subset = part)) }, label = { Text(part.title()) })
            }
        }
        TextButton(onClick = { change(AcpFilters()) }) { Text(L.acp.clear) }
        FilterValues(L.acp.sourceOrigin, library.catalogs.map { it.source.origin }, f.origin, false) {
            change(f.copy(origin = it))
        }
        FilterValues(L.acp.target, remember(routes) { routes.mapNotNull { it.target }.distinct().sorted() }, f.target) {
            change(f.copy(target = it))
        }
        FilterValues(L.acp.runtime, remember(routes) { routes.mapNotNull { it.runtime }.distinct() }, f.runtime) {
            change(f.copy(runtime = it))
        }
        FilterValues(L.acp.license, remember(library) { listings.mapNotNull { it.license }.distinct().sorted() }, f.license) {
            change(f.copy(license = it))
        }
        FilterValues(L.acp.features, remember(library) { listings.flatMap { it.features }.distinct().sorted() }, f.feature) {
            change(f.copy(feature = it))
        }
        FilterValues(L.acp.channel, listOf("Stable", "Preview"), f.preview?.let { if (it) "Preview" else "Stable" }, false) {
            change(f.copy(preview = it?.let { s -> s == "Preview" }))
        }
        FilterValues(L.acp.testStatus, listOf(L.acp.tested, L.acp.untested),
            f.tested?.let { if (it) L.acp.tested else L.acp.untested }, false) {
            change(f.copy(tested = it?.let { s -> s == L.acp.tested }))
        }
    }
}

@Composable private fun FilterValues(
    label: String, values: List<String>, value: String?, unknown: Boolean = true, change: (String?) -> Unit,
) {
    Text(label, style = MaterialTheme.typography.labelLarge)
    val choices = if (unknown) values + "" else values
    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item { FilterChip(value == null, { change(null) }, label = { Text(L.acp.allAgents) }) }
        items(choices) { id ->
            FilterChip(value == id, { change(id) }, label = { Text(id.ifBlank { L.acp.unknown }, maxLines = 1) })
        }
    }
}

@Composable private fun ManualEditor(save: (String, String, String) -> Unit) {
    var id by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(L.acp.needsManual)
        OutlinedTextField(id, { id = it.take(128) }, Modifier.fillMaxWidth(), label = { Text(L.acp.agentId) }, singleLine = true)
        OutlinedTextField(label, { label = it.take(128) }, Modifier.fillMaxWidth(), label = { Text(L.acp.label) }, singleLine = true)
        OutlinedTextField(url, { url = it.take(2048) }, Modifier.fillMaxWidth(), label = { Text(L.acp.manualLink) }, singleLine = true)
        Button(onClick = { save(id, label, url) }, enabled = id.isNotBlank() && label.isNotBlank()) { Text(L.acp.save) }
    }
}

@Composable private fun FeedEditor(library: AcpLibrary, store: AcpCatalogStore, busy: Boolean, perform: (() -> Unit) -> Unit) {
    var url by remember { mutableStateOf("") }
    var json by remember { mutableStateOf("") }
    val bearer = remember { TextFieldState() }
    var preview by remember { mutableStateOf(false) }
    var paste by remember { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(L.acp.sourceHelp)
        library.feeds.forEach { feed ->
            val s = feed.source
            HorizontalDivider()
            CatalogFact(s.display(), s.origin)
            val index = feed.index
            if (index != null) {
                if (index.checked > 0) CatalogFact(L.acp.asOf, checkedDate(index.checked))
                if (index.digest.isNotEmpty()) CatalogFact("SHA-256", index.digest)
                if (index.quarantine.isNotEmpty()) CatalogFact(L.acp.quarantined, index.quarantine.take(50).joinToString())
                if (index.removed.isNotEmpty()) CatalogFact(L.acp.removed, index.removed.take(50).joinToString())
                if (index.changed.isNotEmpty()) CatalogFact(L.acp.edited, index.changed.take(50).joinToString())
            } else Text(L.acp.catalogFailure, color = MaterialTheme.colorScheme.error)
            if (s.origin !in setOf(ACP_MANUAL, ACP_DIRECTORY)) CatalogRow {
                if (feed.active && s.origin.startsWith("https:")) TextButton(enabled = !busy, onClick = {
                    perform { store.refresh(s.origin, s.preview) }
                }) { Text(L.acp.refresh) }
                if (feed.restore) TextButton(enabled = !busy, onClick = { perform { store.restore(s) } }) {
                    Text(L.acp.restore)
                }
                TextButton(enabled = !busy, onClick = { perform { store.enable(s, !feed.active) } }) {
                    Text(if (feed.active) L.acp.disable else L.acp.enable)
                }
            }
        }
        HorizontalDivider()
        CatalogRow {
            FilterChip(!paste, { paste = false }, label = { Text("HTTPS") })
            FilterChip(paste, { paste = true; bearer.clearText() }, label = { Text(L.acp.localIndex) })
        }
        OutlinedTextField(url, { url = it.take(2048) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(if (paste) L.acp.label else L.acp.sourceUrl) })
        if (paste) OutlinedTextField(json, { if (it.length <= ACP_INDEX_LIMIT) json = it },
            Modifier.fillMaxWidth(), maxLines = 6, label = { Text(L.acp.localIndex) })
        else OutlinedSecureTextField(bearer, Modifier.fillMaxWidth(),
            label = { Text(L.acp.privateKey) }, textObfuscationMode = TextObfuscationMode.Hidden)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(preview, { preview = it })
            Text(L.acp.previewFeed)
        }
        Button(enabled = !busy && url.isNotBlank() && bearer.text.length <= 2048 && (!paste || json.isNotBlank()), onClick = {
            val secret = bearer.text.toString().ifBlank { null }
            val name = url.trim()
            val content = json
            val channel = preview
            val local = paste
            bearer.clearText()
            perform {
                if (local) store.paste(name, content.encodeToByteArray(), channel)
                else store.refresh(name, channel, secret)
            }
        }) { Text(L.acp.addSource) }
    }
}
