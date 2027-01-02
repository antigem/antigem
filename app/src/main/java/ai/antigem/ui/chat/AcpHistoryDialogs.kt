package ai.antigem.ui.chat

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*

import ai.antigem.data.agent.acp.*
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

private fun historyFailure(err: Exception) = when ((err as? AcpFailure)?.reason) {
    "unconfirmed" -> L.acp.repair27
    "cursor" -> L.acp.cursorError
    "replay_incomplete" -> L.acp.replayLost
    "missing_session" -> L.acp.agentMissing
    "stale","account_changed","denied" -> L.acp.historyChanged
    "conflict","session_in_use","review_required" -> L.acp.sessionBusy
    else -> L.acp.loadFailed
}

@Composable internal fun HistorySheet(
    title: String, busy: Boolean, message: String?, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest=dismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.padding(12.dp).widthIn(max=680.dp).fillMaxWidth().heightIn(max=740.dp).fillMaxHeight().imePadding(),
            shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(title,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                    TextButton(onClick=dismiss){Text(L.acp.close)}
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                message?.let { Text(it,color=MaterialTheme.colorScheme.error) }
                content()
            }
        }
    }
}

@Composable private fun ConfirmSessionAction(
    title: String, text: String, initial: String? = null, dismiss: () -> Unit, action: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial.orEmpty()) }
    AlertDialog(onDismissRequest=dismiss,title={Text(title)},text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(text)
            if (initial!=null) ProfileField(L.acp.sessionTitle,value,limit=256){value=it}
        }
    },confirmButton={
        Button(enabled=initial==null||value.isNotBlank(),onClick={action(value)}) { Text(L.acp.confirmAction) }
    },dismissButton={TextButton(onClick=dismiss){Text(L.common.cancel)}})
}

@Composable internal fun AcpLocalHistory(backend:AcpChatBackend, select:(String)->Unit, fresh:(AcpDraft,String,AcpPending)->Unit, manageOnly:Boolean=false, exit:()->Unit) {
    val scope = rememberCoroutineScope()
    val list by backend.localItems.collectAsState()
    val active by backend.currentConversation.collectAsState()
    val streaming by backend.isStreaming.collectAsState()
    var query by remember { mutableStateOf("") }
    var hidden by remember { mutableStateOf(false) }
    var limit by remember { mutableIntStateOf(40) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var rename by remember { mutableStateOf<AcpLocalItem?>(null) }
    var remove by remember { mutableStateOf<AcpLocalItem?>(null) }
    fun run(job:suspend ()->Unit) {
        if (busy) return
        busy=true;failure=null
        scope.launch {
            try { job() } catch (e:CancellationException){throw e}
            catch (e:AcpFailure){failure=historyFailure(e)}
            catch (_:Exception){failure=L.acp.storage}
            finally { busy=false }
        }
    }
    LaunchedEffect(backend) { run { backend.refreshLocal() } }
    val results=remember(list,query,hidden){
        list.filter { item -> item.hidden==hidden && listOf(item.title,item.profile,item.binding.peer.orEmpty()).any { it.contains(query,true) } }
    }
    HistorySheet(L.acp.onDevice,busy,failure,exit) {
        if(manageOnly){
            val space by produceState<AcpSpace?>(null,backend,list){
                value=try{backend.localSpace()}catch(e:CancellationException){throw e}catch(_:Exception){AcpSpace(0,true)}
            }
            space?.let{
                Text(L.acp.recoveryBytes+" · "+it.bytes)
                if(it.partial)Text(L.acp.recoveryPartial)
            }
        }else Text(L.acp.localRecovery,style=MaterialTheme.typography.bodySmall)
        ProfileField(L.acp.searchHistory,query,limit=256){query=it;limit=40}
        ProfileRow {
            FilterChip(hidden,{hidden=!hidden;limit=40},label={Text(L.acp.showHidden)})
            Text(results.size.toString())
        }
        LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            if (!busy&&results.isEmpty()) item{Text(L.acp.noHistory)}
            items(results.take(limit),key={it.binding.chat}) { item ->
                val chat=item.binding.chat
                Text(item.title,style=MaterialTheme.typography.titleMedium)
                Text(item.profile+" · ACP v"+item.binding.target.protocol+" · "+item.binding.peer,
                    style=MaterialTheme.typography.bodySmall)
                if (item.interrupted) Text(L.acp.interrupted,color=MaterialTheme.colorScheme.error)
                ProfileRow {
                    if (!manageOnly && !hidden) TextButton(enabled=!busy&&!streaming,onClick={
                        backend.dismiss(); select(chat)
                    }) { Text(if (active?.id==chat) L.acp.activeChat else L.acp.history) }
                    if(!manageOnly)TextButton(enabled=!busy&&!streaming,onClick={run{
                        val (profile,excerpt)=backend.freshContext(item)
                        fresh(profile,excerpt,backend.savedMedia(item.binding.chat))
                    }}) { Text(L.acp.fresh) }
                    TextButton(enabled=!busy,onClick={rename=item}) { Text(L.acp.localTitle) }
                    if (active?.id!=chat || active?.readOnly==true) {
                        TextButton(enabled=!busy,onClick={run{backend.editLocal(item,hidden=!hidden)}}) {
                            Text(if (hidden) L.acp.unhide else L.acp.hide)
                        }
                        TextButton(enabled=!busy,onClick={remove=item}) { Text(L.acp.localDelete) }
                    }
                    if (!manageOnly && item.interrupted) TextButton(enabled=!busy,onClick={run{failure=backend.receipt(item)}}) {
                        Text(L.acp.inspectReceipt)
                    }
                }
                HorizontalDivider()
            }
            if (limit<results.size) item{ TextButton(onClick={limit+=40}) { Text(L.acp.moreHistory) } }
        }
    }
    rename?.let { item ->
        ConfirmSessionAction(L.acp.localTitle,item.profile,item.title,{rename=null}){ title ->
            rename=null;run{backend.editLocal(item,name=title)}
        }
    }
    remove?.let { item ->
        ConfirmSessionAction(L.acp.localDelete,L.acp.localImpact,dismiss={remove=null}) {
            remove=null;run{backend.clearLocal(item)}
        }
    }
}

@Composable internal fun AcpAgentHistory(backend:AcpChatBackend, directory:AcpAgentSessions, select:(String)->Unit) {
    val scope=rememberCoroutineScope()
    val page by directory.page.collectAsState()
    val caps by directory.capabilities.collectAsState()
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var rename by remember { mutableStateOf<JsonObject?>(null) }
    var remove by remember { mutableStateOf<JsonObject?>(null) }
    var attaching by remember { mutableStateOf<Pair<String,Boolean>?>(null) }
    fun run(job:suspend ()->Unit) {
        if (busy) return
        busy=true; failure=null
        scope.launch {
            try {job()}catch(e:CancellationException){throw e}
            catch(e:Exception){failure=historyFailure(e)}
            finally {busy=false}
        }
    }
    fun dismiss()=backend.dismissSessions(directory)
    LaunchedEffect(directory) {
        run { directory.refresh() }
        while (isActive) {
            delay(25000)
            try { directory.api.request("heartbeat",directory.viewer) }
            catch (e:CancellationException){throw e}
            catch (_:Exception){failure=L.acp.historyChanged;break}
        }
    }
    val matches=remember(page,query){
        page.entries.filter { it.field("title").contains(query,true)||it.field("sessionId").contains(query,true) }
    }
    val additional=remember(page,directory,query) {
        val known=page.entries.map { it.text("sessionId") }.toSet()
        directory.candidates.filter { it.binding.peer !in known && (it.title.contains(query,true) ||
            it.binding.peer.orEmpty().contains(query,true)) }.distinctBy { it.binding.peer }
    }
    HistorySheet(L.acp.onAgent,busy,failure,::dismiss) {
        Text(directory.opening.check.draft.label+" · "+directory.opening.check.report.text("cwd"),
            style=MaterialTheme.typography.labelMedium)
        ProfileField(L.acp.searchHistory,query,limit=256){ query=it }
        if (page.loop) Text(L.acp.cursorError,color=MaterialTheme.colorScheme.error)
        if (caps.isNotEmpty()&&!directory.supports("list")) Text(L.acp.unsupportedList)
        ProfileRow {
            TextButton(enabled=!busy,onClick={run{directory.refresh()}}){Text(L.acp.refresh)}
            if (page.more) FilledTonalButton(enabled=!busy,onClick={run{directory.refresh(true)}}){Text(L.acp.moreHistory)}
        }
        LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            if (!busy && matches.isEmpty() && additional.isEmpty()) item{Text(L.acp.noHistory)}
            items(matches,key={it.text("sessionId")}) { row ->
                val id=row.text("sessionId")
                val valid=directory.compatible(row)
                Text(row.field("title").ifBlank{ id },style=MaterialTheme.typography.titleMedium)
                Text(id+" · "+row.field("updatedAt"),style=MaterialTheme.typography.bodySmall)
                if (!valid) Text(L.acp.rootMismatch,color=MaterialTheme.colorScheme.error)
                ProfileRow {
                    SessionTargets(directory,id,valid&&!busy) { attaching=it }
                    if (directory.supports("rename")) TextButton(enabled=!busy,onClick={rename=row}){Text(L.acp.agentRename)}
                    if (directory.supports("delete")) TextButton(enabled=!busy,onClick={remove=row}){Text(L.acp.agentDelete)}
                }
                HorizontalDivider()
            }
            if (additional.isNotEmpty()) item{Text(L.acp.manualSession,style=MaterialTheme.typography.titleSmall)}
            items(additional) { item ->
                Text(item.title + " · " + item.binding.peer)
                ProfileRow { SessionTargets(directory,requireNotNull(item.binding.peer),!busy){attaching=it} }
            }
        }
    }
    attaching?.let { (id,replay) ->
        ConfirmSessionAction(if (replay) L.acp.restoreChat else L.acp.resumeEmpty,
            id+"\n"+L.acp.resumeHelp,dismiss={attaching=null}){
            attaching=null
            run{backend.restoreSession(directory,id,replay,select)}
        }
    }
    rename?.let { row ->
        ConfirmSessionAction(L.acp.agentRename,row.text("sessionId"),row.field("title"),{rename=null}){
            rename=null
            run{directory.rename(row.text("sessionId"),it)}
        }
    }
    remove?.let { row ->
        ConfirmSessionAction(L.acp.agentDelete,row.text("sessionId")+"\n"+L.acp.deleteImpact,dismiss={remove=null}){
            remove=null
            run{directory.delete(row.text("sessionId"))}
        }
    }
}

@Composable private fun SessionTargets(shelf:AcpAgentSessions,id:String,enabled:Boolean,pick:(Pair<String,Boolean>)->Unit){
    if (shelf.supports("replay")) TextButton(enabled=enabled,onClick={pick(id to true)}){ Text(L.acp.restoreChat) }
    if (shelf.supports("resume")) TextButton(enabled=enabled,onClick={pick(id to false)}){ Text(L.acp.resumeEmpty) }
}

@Composable internal fun AcpSessionActions(backend: AcpChatBackend, busy: Boolean, close: () -> Unit, attach: () -> Unit) {
    val scope=rememberCoroutineScope()
    val closable by backend.canCloseSession.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    AcpGroup {
        AcpLinkRow(Icons.Outlined.Tune, L.acp.controls) { close(); backend.showControls() }
        AcpLinkRow(Icons.Outlined.AccountCircle, L.acp.authManage) { close(); backend.manageAccount() }
        AcpLinkRow(Icons.Outlined.Link, L.acp.attachLink, action = attach)
        if (backend.link.vault != null) AcpLinkRow(Icons.Outlined.Devices, L.acp.link) {
            close()
            backend.link.open.value = true
        }
        CompatibilityButton(backend)
        val requests by backend.decisions.collectAsState()
        requests?.let { FileAccessButton(it); JobsButton(it,backend); McpServicesButton(it.mcp) }
        if (closable) TextButton(enabled=!busy,onClick={confirm=true}) {Text(L.acp.endSession)}
    }
    failure?.let { Text(it,color=MaterialTheme.colorScheme.error) }
    if (confirm) ConfirmSessionAction(L.acp.endSession,L.acp.closeImpact,dismiss={confirm=false}) {
        confirm=false
        scope.launch {
            try { backend.closeSession() }
            catch(e:CancellationException){throw e}
            catch(e:Exception){failure=historyFailure(e)}
        }
    }
}
