package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.*
import ai.antigem.i18n.L
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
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
import java.text.DateFormat
import java.util.Date

private enum class CatalogPage { LIST, SOURCES, MANUAL, FILTERS, COMPARE, DETAILS }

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

@Composable
internal fun AcpBrowser(backend: AcpChatBackend, allowLaunch: Boolean, select: (String) -> Unit) {
    var editor by remember(backend) { mutableStateOf<AcpEditor?>(null) }
    var local by remember(backend) { mutableStateOf(false) }
    if (local) {
        AcpLocalHistory(backend, select, { draft,excerpt,media ->
            local=false
            editor=AcpEditor(backend.profiles).apply { open(draft); contextDraft=excerpt; recoverable=media }
        }) { local = false }
        return
    }

    val project by backend.requestedProject.collectAsState()
    LaunchedEffect(project){if(project!=null&&editor==null)editor=AcpEditor(backend.profiles)}
    LaunchedEffect(editor,editor?.draft?.id,project){
        val current=editor
        val draft=current?.draft
        if(current!=null&&draft!=null&&project!=null){
            current.edit(draft.document,requireNotNull(project))
            backend.requestedProject.value=null
        }
    }
    val excerpt by backend.link.excerpt.collectAsState()
    LaunchedEffect(excerpt){if(excerpt!=null&&editor==null)editor=AcpEditor(backend.profiles)}
    LaunchedEffect(editor,editor?.draft?.id,excerpt){
        val owner=editor
        if(owner?.draft!=null&&excerpt!=null){owner.contextDraft=excerpt;backend.link.excerpt.value=null}
    }
    val currentEditor = editor
    if (currentEditor != null) {
        AcpProfileDialog(currentEditor, allowLaunch, { backend.startProfile(it, select) }) { editor = null;backend.link.excerpt.value=null;backend.requestedProject.value=null }
        return
    }
    val facts by backend.profiles.observations.collectAsState()
    val observed = if (allowLaunch && backend.profiles.observationsCurrent()) facts else emptyMap()
    val store = backend.catalog
    val scope = rememberCoroutineScope()
    var library by remember { mutableStateOf<AcpLibrary?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var filters by remember { mutableStateOf(AcpFilters()) }
    var page by remember { mutableStateOf(CatalogPage.LIST) }
    var selected by remember { mutableStateOf<String?>(null) }
    var compare by remember { mutableStateOf(listOf<String>()) }
    val localHost = remember { AcpHostFacts.local() }
    // Filtering by a registry platform previews its compatibility only. Launch
    // always obtains its own current target from the reviewed host.
    val host = remember(filters.target) { AcpHostFacts.forTarget(filters.target) ?: localHost }
    val state = rememberLazyListState()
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
        if (page == CatalogPage.LIST) backend.dismiss()
        else navigate(CatalogPage.LIST)
    }
    val title = when (page) {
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = ::back) { Text(if (page == CatalogPage.LIST) L.acp.close else L.acp.backToList) }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                val catalog = library
                if (catalog?.unreadable == true) Text(L.acp.storage, color = MaterialTheme.colorScheme.error)
                if (catalog == null) {
                    if (!busy) TextButton(onClick = { perform() }) { Text(L.common.retry) }
                } else when (page) {
                    CatalogPage.LIST -> {
                        val found by produceState<List<AcpListing>>(emptyList(), catalog, filters, observed) {
                            value = withContext(Dispatchers.Default) {
                                filters.search(catalog.catalogs, host, catalog.saved, catalog.recent, observed)
                            }
                        }
                        LaunchedEffect(filters) { state.scrollToItem(0) }
                        OutlinedTextField(filters.query, { filters = filters.copy(query = it.take(256)) },
                            Modifier.fillMaxWidth().testTag("acp-search"), singleLine = true,
                            placeholder = { Text(L.acp.catalogHint, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                        CatalogRow {
                            listOf(AcpSubset.ALL, AcpSubset.SAVED, AcpSubset.RECENT, AcpSubset.DIRECTORY,
                                AcpSubset.READY, AcpSubset.INSTALLED, AcpSubset.SETUP, AcpSubset.ELSEWHERE, AcpSubset.UPDATES
                            ).forEach { part ->
                                FilterChip(filters.subset == part, { filters = filters.copy(subset = part) },
                                    label = { Text(part.title()) })
                            }
                        }
                        CatalogRow {
                            TextButton(onClick = { navigate(CatalogPage.FILTERS) }) { Text(L.acp.filters + " · " + found.size) }
                            AcpRecoveryButton(backend)
                            TextButton(onClick = { navigate(CatalogPage.SOURCES) }) { Text(L.acp.sources) }
                            if(backend.link.vault!=null)TextButton(onClick={backend.link.open.value=true}){Text(L.acp.link)}
                            filters.target?.takeIf { it.isNotBlank() }?.let { target ->
                                TextButton(onClick = { filters = filters.copy(target = null) }) { Text(target + " ×") }
                            }
                            if (compare.isNotEmpty()) TextButton(onClick = { navigate(CatalogPage.COMPARE) }) {
                                Text(L.acp.compare + " · " + compare.size)
                            }
                            if (filters != AcpFilters()) TextButton(onClick = { filters = AcpFilters() }) { Text(L.acp.clear) }
                        }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = state) {
                            if (found.isEmpty()) item { Text(L.acp.noResults) }
                            items(found, key = { it.key }) { item ->
                                ListItem(
                                    content = { Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                    overlineContent = { Text(item.source.display(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    supportingContent = { Text(listOfNotNull(item.id, item.version,
                                        item.routes.map { it.kind }.distinct().joinToString(" · ").ifBlank { null }
                                    ).joinToString(" · "), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                    trailingContent = { if (item.key in catalog.saved) Text("★") },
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
                            FilledTonalButton(onClick = { editor = AcpEditor(backend.profiles, library = catalog) }) { Text(L.acp.profiles) }
                            TextButton(onClick = { local=true }) { Text(L.acp.history) }
                            TextButton(onClick = { navigate(CatalogPage.MANUAL) }) { Text(L.acp.manual) }
                            if (allowLaunch) TextButton(onClick = { backend.dismiss(); backend.reviewExample(1) }) { Text(L.acp.example) }
                        }
                    }
                    CatalogPage.FILTERS -> FilterEditor(catalog, filters) { filters = it }
                    CatalogPage.SOURCES -> FeedEditor(catalog, store, busy) { perform(action = it) }
                    CatalogPage.MANUAL -> ManualEditor { id, name, url -> perform(true) { store.manual(id, name, url) } }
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
                        CatalogRow {
                            FilledTonalButton(onClick = { editor = AcpEditor(backend.profiles, item, catalog) }) { Text(L.acp.profileSetup) }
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
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            AgentFacts(item, catalog, host, observed[item.key])
                            if (item.icon != null) AgentIcon(item, store)
                        }
                    }
                }
            }
        }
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
    CatalogFact(L.acp.compatibility, item.match(host).reason())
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
        Text(host.match(d).reason(), style = MaterialTheme.typography.bodySmall)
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
