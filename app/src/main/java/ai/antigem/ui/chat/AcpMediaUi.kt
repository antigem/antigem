package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.*
import ai.antigem.domain.model.ChatAttachment
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.MessageRole
import ai.antigem.i18n.L
import ai.antigem.ui.foundation.LocalUiSelectionHost
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** A text-only Markdown subset with no link activation, script host, model
 * commands, content-provider access or embedded HTML and diagram renderer. */
internal fun acpText(text:String)=buildAnnotatedString {
    val clean=AcpContent.visible(text)
    var code=false
    var position=0
    var spans=0
    while(position<clean.length){
        val end=clean.indexOf('\n',position).let{if(it<0)clean.length else it}
        val line=clean.substring(position,end)
        when {
            spans>4096 -> {append(clean.substring(position));break}
            line.startsWith("```")->{
                code=!code
                withStyle(SpanStyle(fontFamily=FontFamily.Monospace)){append(line)}
            }
            code -> withStyle(SpanStyle(fontFamily=FontFamily.Monospace)){append(line)}
            line.startsWith("#")&&line.takeWhile{it=='#'}.length in 1..6 ->
                withStyle(SpanStyle(fontWeight=FontWeight.Bold)){append(line)}
            else -> {
                var offset=0
                while(offset<line.length&&spans<4096){
                    val bold=line.indexOf("**",offset)
                    val mono=line.indexOf('`',offset)
                    if(bold<0&&mono<0)break
                    val first=if(bold<0)mono else if(mono<0)bold else minOf(bold,mono)
                    val marker=if(first==mono)"`" else "**"
                    val last=line.indexOf(marker,first+marker.length)
                    if(last<0)break
                    append(line.substring(offset,first))
                    withStyle(if(marker=="`") SpanStyle(fontFamily=FontFamily.Monospace) else SpanStyle(fontWeight=FontWeight.Bold)){
                        append(line.substring(first+marker.length,last))
                    }
                    offset=last+marker.length
                    spans++
                }
                if(offset<line.length)append(line.substring(offset))
            }
        }
        if(end<clean.length)append("\n")
        position=end+1
        spans++
    }
}

@Composable internal fun AcpMessageRow(backend:AcpChatBackend,message:ChatMessage,modifier:Modifier=Modifier) {
    val defaultLabel by backend.agentLabel.collectAsState()
    val authors by backend.threadAuthors.collectAsState()
    val participant=authors[message.id]
    val label=participant?.label?:defaultLabel
    val owner=participant?.let{backend.thread.value?.people?.value?.get(it.chat)}?:backend
    val tools by backend.showTools.collectAsState()
    val self=message.role==MessageRole.USER
    val colors=MaterialTheme.colorScheme
    val copy=LocalUiSelectionHost.current
    var options by remember(message.id){mutableStateOf(false)}
    Column(modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=6.dp),
        horizontalAlignment=if(self)Alignment.End else Alignment.Start,
        verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text(if(self&&message.id.startsWith("acp-link/"))L.acp.linkPromptActor else if(self)L.acp.user else AcpContent.visible(label),style=MaterialTheme.typography.labelMedium,
            color=colors.onSurfaceVariant)
        if(tools)message.toolCalls.forEach{tool->
            key(tool.id){
                var expanded by remember{mutableStateOf(false)}
                Surface(onClick={expanded=!expanded},shape=MaterialTheme.shapes.medium,
                    color=colors.surfaceContainerHigh,modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                        Text(AcpContent.visible(tool.command.ifBlank{tool.name}),maxLines=if(expanded)10 else 2,
                            overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.titleSmall)
                        Text(when(tool.status){
                            "SUCCESS"->L.acp.toolDone
                            "FAILED"->L.acp.toolFailed
                            "TERMINATED"->L.acp.toolStopped
                            "PAUSED"->L.acp.toolPaused
                            "PENDING"->L.acp.jobQueue
                            else->L.acp.toolWorking
                        },style=MaterialTheme.typography.labelMedium)
                        if(expanded) {
                            val detail by owner.activity.collectAsState()
                            if(participant==null || owner.currentConversation.value?.id==participant.chat)AcpToolDetail(detail,tool.id,owner.decisions.collectAsState().value)
                        }
                    }
                }
            }
        }
        if(message.content.isNotEmpty()){
            val rendered=remember(message.content,self){if(self)androidx.compose.ui.text.AnnotatedString(AcpContent.visible(message.content))
                else acpText(message.content)}
            Surface(shape=MaterialTheme.shapes.large,color=if(self)colors.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent) {
                SelectionContainer {
                    Text(rendered,modifier=if(self)Modifier.padding(horizontal=14.dp,vertical=10.dp)else Modifier,
                        color=if(self)colors.onSecondaryContainer else colors.onSurface,style=MaterialTheme.typography.bodyLarge)
                }
            }
        }else if(message.isStreaming&&message.toolCalls.isEmpty()) Text(L.acp.awaitingResult,style=MaterialTheme.typography.bodySmall)
        message.attachments.forEach { file ->
            key(file.id){AcpAttachmentRow(owner,participant?.chat?:message.conversationId,file)}
        }
        if (!message.isStreaming&&message.content.isNotBlank()){
            ProfileRow {
                TextButton(onClick={copy.copyText(label,message.content,sensitive=true)}){Text(L.acp.copyText)}
                if(!self)TextButton(onClick={options=!options}){Text(if(options)L.acp.hideDetails else L.acp.moreDetails)}
            }
            if(options) Text(message.id+" · "+message.createdAt,style=MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable private fun AcpAttachmentRow(backend:AcpChatBackend,chat:String,file:ChatAttachment) {
    var show by remember(file.id){mutableStateOf(false)}
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer,MaterialTheme.shapes.medium).padding(12.dp)) {
        Text(AcpContent.visible(file.name),style=MaterialTheme.typography.titleSmall)
        Text(listOfNotNull(file.mimeType,file.size.takeIf{it>0}?.let{"$it B"}).joinToString(" · "),style=MaterialTheme.typography.labelSmall)
        if(file.path.isNotBlank())SelectionContainer{Text(AcpContent.visible(file.path),style=MaterialTheme.typography.bodySmall)}
        if(file.isImage&&(file.base64!=null||file.localUri!=null)){
            TextButton(onClick={show=!show}){Text(if(show)L.acp.hideDetails else L.acp.openMedia)}
            if(show) {
                var finished by remember{mutableStateOf(false)}
                val image by produceState<ImageBitmap?>(null,chat,file.id) {
                    try {
                        val bytes=backend.inline(chat,file)
                        value=withContext(Dispatchers.Default){acpRaster(bytes,file.mimeType.orEmpty())}
                    }catch(e:CancellationException){throw e}
                    catch(_:Exception){value=null}
                    finally{finished=true}
                }
                val decoded=image
                if(decoded!=null)Image(decoded,file.name,Modifier.fillMaxWidth().heightIn(max=300.dp))
                else if(finished)Text(L.acp.invalidMedia)
                else LinearProgressIndicator()
            }
        } else if(!file.reference&&file.isImage)Text(L.acp.invalidMedia)
    }
}

@Composable private fun AcpToolDetail(state:AcpActivity,id:String,requests:AcpDecisions?=null) {
    val detail=state.tools[id] ?: return
    var raw by remember(id){mutableStateOf(false)}
    Text(L.acp.displayOnly,style=MaterialTheme.typography.labelSmall)
    if ("locations" in detail) ProfileLabel(L.acp.toolLocation,AcpContent.visible(detail.getValue("locations").pretty()))
    detail.list("content").take(40).forEach { body ->
        val block=body as? JsonObject ?: return@forEach
        when(block.field("type")){
            "content"->ProfileLabel(L.acp.toolOutput,AcpContent.visible(AcpContent.display(block["content"]).text))
            "diff"-> {
                Text(L.acp.toolChanges,style=MaterialTheme.typography.titleSmall)
                if ("path" in block)ProfileLabel(L.acp.toolLocation,AcpContent.visible(block.field("path")))
                if ("oldText" in block)ProfileLabel(L.acp.before,AcpContent.visible(block.field("oldText")))
                if ("newText" in block)ProfileLabel(L.acp.after,AcpContent.visible(block.field("newText")))
                if ("changes" in block)ProfileLabel(L.acp.diff,AcpContent.visible(block.getValue("changes").pretty()))
                if ("patch" in block)ProfileLabel(L.acp.diffPatch,AcpContent.visible(block.obj("patch").field("text")))
            }
            "terminal"->{
                val handle=block.field("terminalId")
                val display=state.terminals[handle]
                if(display!=null)ProfileLabel(L.acp.displayTerminal,AcpContent.visible(display.field("text")))
                else if(requests!=null&&!requests.jobs.preview)JobTailButton(requests,handle)
                else ProfileLabel(L.acp.displayTerminal,AcpContent.visible(handle))
            }
            "session"->{
                val child=block.field("sessionId")
                if(requests!=null&&child in state.branches.nodes)
                    TextButton(onClick={requests.children.open.value=true}){Text(L.acp.branchLink+" · "+AcpContent.visible(child))}
                else ProfileLabel(L.acp.sessionId,AcpContent.visible(child))
            }
            else->Text(L.acp.unsupportedBlock)
        }
    }
    if(id in state.raw){
        TextButton(onClick={raw=!raw}){Text(if(raw)L.acp.hideDetails else L.acp.raw)}
        if(raw) SelectionContainer{Text(AcpContent.visible(state.raw.getValue(id).pretty()).take(65536),
            fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
    }
}

@Composable internal fun AcpActivityPanel(backend:AcpChatBackend) {
    val state by backend.activity.collectAsState()
    val pending by backend.pendingMedia.collectAsState()
    val busy by backend.mediaBusy.collectAsState()
    val error by backend.mediaError.collectAsState()
    val verbose by backend.showActivity.collectAsState()
    val inspector by backend.inspector.collectAsState()
    val current by backend.currentConversation.collectAsState()
    var link by remember {mutableStateOf(false)}
    var selected by remember {mutableStateOf<ChatAttachment?>(null)}
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    error?.let{Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)}
    if(pending.items.isNotEmpty())ProfileRow {
        pending.items.forEach { item ->
            InputChip(selected=false,onClick={selected=item},label={Text(item.name.take(42))})
        }
    }
    if (verbose && (state.truncated||state.notices.isNotEmpty()||state.plans.isNotEmpty()||state.usage.isNotEmpty())) {
        val notice=state.notices.lastOrNull()
        val summary=when{
            state.truncated -> L.acp.transcriptLimit
            notice!=null -> AcpContent.visible(notice.field("title"))
            state.plans.isNotEmpty()->L.acp.plans+" · "+state.plans.size
            else -> L.acp.usage+" · "+state.usage.field("used")+" / "+state.usage.field("size")
        }
        Text(summary,style=MaterialTheme.typography.labelMedium,maxLines=2,overflow=TextOverflow.Ellipsis,
            modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
    }
    ProfileRow {
        TextButton(onClick={backend.inspector.value=true}){Text(L.acp.activity+" · "+state.count)}
        if(current?.readOnly==false&&!backend.example.value)
            TextButton(onClick={link=true}){Text(L.acp.attachLink)}
        if(state.background.isNotEmpty())Text(L.acp.background+" · "+state.background.size)
    }
    val chat=current?.id ?: return
    if(link)AcpLinkDialog(backend,chat){link=false}
    selected?.let{item -> AcpAttachmentReview(backend,chat,item,pending.annotations[item.id]){selected=null} }
    if(inspector)AcpInspector(backend,state)
}

@Composable private fun AcpLinkDialog(backend:AcpChatBackend,chat:String,close:()->Unit) {
    val scope=rememberCoroutineScope()
    var uri by remember {mutableStateOf("")}
    var name by remember {mutableStateOf("")}
    var error by remember {mutableStateOf<String?>(null)}
    AlertDialog(onDismissRequest=close,title={Text(L.acp.attachLink)},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(L.acp.mediaHelp)
            ProfileField(L.acp.resourceUri,uri){uri=it}
            ProfileField(L.acp.fileName,name,limit=200){name=it}
            error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
        }
    },confirmButton={Button(enabled=uri.isNotBlank()&&name.isNotBlank(),onClick={
        scope.launch {
            try {
                val media=AcpContent.link(uri,name)
                backend.editMedia(chat) { it.copy(items=it.items+media) }
                close()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=(e as? AcpMediaError)?.hint?:L.acp.attachmentFailed}
        }
    }){Text(L.acp.addToDraft)}},dismissButton={TextButton(onClick=close){Text(L.common.cancel)}})
}

@Composable private fun AcpAttachmentReview(
    backend:AcpChatBackend,chat:String,file:ChatAttachment,notes:JsonObject?,close:()->Unit,
) {
    val scope=rememberCoroutineScope()
    var priority by remember {mutableStateOf(notes?.field("priority").orEmpty())}
    var audience by remember {mutableStateOf(notes?.list("audience")?.firstOrNull()?.jsonPrimitive?.content)}
    var modified by remember {mutableStateOf(notes?.field("lastModified").orEmpty())}
    var error by remember {mutableStateOf<String?>(null)}
    AlertDialog(onDismissRequest=close,title={Text(L.acp.mediaReview)},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text(L.acp.mediaHelp)
            AcpAttachmentRow(backend,chat,file)
            Text(if (file.reference) L.acp.reference else AcpContent.classify(file))
            Text(L.acp.audience)
            ProfileRow {
                listOf(null,"user","assistant").forEach { item ->
                    FilterChip(audience==item,{audience=item},label={Text(item?:L.acp.defaults)})
                }
            }
            ProfileField(L.acp.priority+" · 0–1",priority,limit=8){priority=it}
            ProfileField(L.acp.modified+" · ISO 8601",modified,limit=64){modified=it}
            error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
        }
    },confirmButton={Button(onClick={
        scope.launch {
            try {
                val v=priority.takeIf {it.isNotBlank()}?.toDouble()
                backend.editMedia(chat) { it.note(file.id,v,audience,modified) }
                close()
            }catch(e:CancellationException){throw e}
            catch(_:Exception){error=L.acp.invalidInput}
        }
    }){Text(L.acp.apply)}},dismissButton={
        TextButton(onClick={backend.removeMedia(setOf(file.id));close()}){Text(L.acp.delete)}
    })
}

@Composable private fun AcpInspector(backend:AcpChatBackend,state:AcpActivity) {
    val rows by backend.messages.collectAsState()
    val thoughts by backend.showThoughts.collectAsState()
    val tools by backend.showTools.collectAsState()
    val details by backend.showActivity.collectAsState()
    val clipboard=LocalUiSelectionHost.current
    var tab by remember {mutableIntStateOf(0)}
    var search by remember {mutableStateOf("")}
    var export by remember {mutableStateOf("")}
    var copied by remember {mutableStateOf(false)}
    fun dismiss(){backend.inspector.value=false}
    Dialog(onDismissRequest=::dismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.padding(12.dp).widthIn(max=720.dp).fillMaxWidth().heightIn(max=780.dp).fillMaxHeight().imePadding(),
            shape=MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(L.acp.transcript,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                    TextButton(onClick=::dismiss){Text(L.acp.close)}
                }
                ProfileRow {
                    listOf(L.acp.activity,L.acp.searchTranscript,L.acp.export,L.acp.verbosity).forEachIndexed { i,label->
                        FilterChip(tab==i,{
                            tab=i
                            if(i==2){export=AcpContent.export(rows,backend.agentLabel.value);copied=false}
                        },label={Text(label)})
                    }
                }
                when(tab) {
                    0 -> ActivityList(state,thoughts)
                    1 -> {
                        ProfileField(L.acp.searchTranscript,search,limit=256){search=it}
                        val result=remember(rows,search){rows.filter { it.content.contains(search,true) }}
                        LazyColumn(verticalArrangement=Arrangement.spacedBy(12.dp)){
                            if(result.isEmpty())item{Text(L.acp.noMatches)}
                            items(result,key={it.id}){m->
                                ProfileLabel(if(m.role==MessageRole.USER)L.acp.user else L.acp.assistant,AcpContent.visible(m.content))
                            }
                        }
                    }
                    2 -> {
                        Text(L.acp.exportHelp,style=MaterialTheme.typography.bodySmall)
                        OutlinedTextField(export,{export=it;copied=false},Modifier.weight(1f).fillMaxWidth())
                        Button(enabled=export.isNotBlank(),onClick={
                            copied=clipboard.copyText(L.acp.transcript,export,sensitive=true)
                        }){Text(if(copied)L.common.copied else L.acp.copyTranscript)}
                    }
                    else -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(L.acp.safeOutput)
                        listOf(L.acp.showTools to tools,L.acp.showActivity to details,L.acp.showThoughts to thoughts).forEachIndexed { index,(name,on)->
                            Row(verticalAlignment=Alignment.CenterVertically){
                                Text(name,Modifier.weight(1f))
                                Switch(on,{
                                    when(index){0->backend.showTools.value=it;1->backend.showActivity.value=it;else->backend.showThoughts.value=it}
                                })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun ActivityList(state:AcpActivity,thoughts:Boolean){
    LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)) {
        item {
            Text(L.acp.atPosition+" · "+state.position)
            if(state.truncated) Text(L.acp.transcriptLimit,color=MaterialTheme.colorScheme.error)
            Text(L.acp.safeOutput,style=MaterialTheme.typography.bodySmall)
        }
        if(state.info.isNotEmpty()) item{ ProfileLabel(L.acp.sessionInfo,AcpContent.visible(state.info.pretty())) }
        if(state.usage.isNotEmpty())item{
            val data=state.usage
            ProfileLabel(L.acp.usage,listOf(data.field("used"),data.field("size")).joinToString(" / "))
            val cost=data.obj("cost")
            if(cost.isNotEmpty())ProfileLabel(L.acp.cost,AcpContent.visible(cost.field("amount")+" "+cost.field("currency")))
        }
        if(state.background.isNotEmpty())item{ProfileLabel(L.acp.background,AcpContent.visible(state.background.pretty()))}
        items(state.notices){notice->
            ProfileLabel(L.acp.notice+" · "+AcpContent.visible(notice.field("title")),AcpContent.visible(notice.field("description")))
        }
        items(state.plans.keys.toList(),key={"plan/$it"}){id ->
            val plan=state.plans.getValue(id)
            Text(L.acp.plans+" · "+AcpContent.visible(id),style=MaterialTheme.typography.titleMedium)
            if(plan.field("content").isNotEmpty()) SelectionContainer{Text(acpText(plan.field("content")))}
            plan.list("entries").take(128).forEach{value->
                val row=value as? JsonObject?:return@forEach
                Text(AcpContent.visible(listOf(row.field("priority"),row.field("status"),row.field("content")).joinToString(" · ")))
            }
            if(plan.list("entries").size>128) Text(L.acp.markTruncated)
        }
        items(state.tools.keys.toList(),key={"tool/$it"}){id->
            var open by remember(id){mutableStateOf(false)}
            val item=state.tools.getValue(id)
            TextButton(onClick={open=!open}){
                Text(AcpContent.visible(item.field("title").ifBlank { id }+" · "+item.field("status")))
            }
            if(open)AcpToolDetail(state,id)
        }
        items(state.terminals.keys.toList(),key={"terminal/$it"}){id->
            val terminal=state.terminals.getValue(id)
            var expanded by remember(id){mutableStateOf(false)}
            Text(L.acp.displayTerminal+" · "+AcpContent.visible(id),style=MaterialTheme.typography.titleMedium)
            Text(AcpContent.visible(terminal.field("command")))
            TerminalMetadata(id,terminal,state)
            if("exitStatus" in terminal)ProfileLabel(L.acp.authExit,AcpContent.visible(terminal.obj("exitStatus").toString()))
            TextButton(onClick={expanded=!expanded}){Text(if(expanded)L.acp.hideDetails else L.acp.moreDetails)}
            if(expanded)SelectionContainer{Text(terminal.field("text"),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
        }
        items(state.compactions.keys.toList(),key={"compact/$it"}){id->
            val item=state.compactions.getValue(id)
            ProfileLabel(L.acp.compaction+" · "+AcpContent.visible(item.field("status")),
                AcpContent.visible(item.field("summary").ifBlank { item.field("error") }))
        }
        if(thoughts)items(state.thoughts.keys.toList(),key={"thought/$it"}){id->
            ProfileLabel(L.acp.showThoughts,AcpContent.visible(state.thoughts.getValue(id)))
        }
        items(state.annotations.keys.toList(),key={"notes/$it"}){id->
            ProfileLabel(L.acp.annotation+" · "+AcpContent.visible(id),AcpContent.visible(state.annotations.getValue(id).joinToString("\n")))
        }
        items(state.unknown){note->ProfileLabel(L.acp.unknownUpdate,AcpContent.visible(note))}
    }
}

@Composable internal fun AcpMentionSuggestions(
    backend:AcpChatBackend, query:String, select:(String)->Unit,
) {
    val names by produceState<List<AcpDraft>>(emptyList(),backend) {
        value=withContext(Dispatchers.IO){runCatching{backend.profiles.storage.list().entries}.getOrDefault(emptyList())}
    }
    val items=remember(names,query){names.filter{it.label.contains(query,true)||it.id.startsWith(query,true)}.take(20)}
    if(items.isNotEmpty()) {
        Surface(shape=MaterialTheme.shapes.large, color=MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(10.dp)){
                Text(L.acp.mentionInfo,style=MaterialTheme.typography.labelSmall)
                ProfileRow {
                    items.forEach { draft ->
                        val label=draft.label+" · "+draft.id.takeLast(6)
                        TextButton(onClick={select("@["+label+"] ")}){Text(label)}
                    }
                }
            }
        }
    }
}

internal fun acpMention(text:String):String?{
    if(text.length>64000)return null
    val start=text.lastIndexOf('@')
    if(start<0||start>0&&!text[start-1].isWhitespace()||text.take(start).count{it=='`'}%2!=0)return null
    val q=text.substring(start+1)
    return q.takeIf{it.length<=96&&it.none{ch->ch.isWhitespace()||ch=='['||ch=='`'}}
}
