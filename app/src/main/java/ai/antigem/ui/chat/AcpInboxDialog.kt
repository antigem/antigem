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
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

@Composable internal fun AcpInboxButton(requests:AcpDecisions,label:String, showButton: Boolean = true) {
    val box by requests.inbox.collectAsState()
    val model=box ?: return
    if(model.pending.isEmpty())return
    val open by requests.open.collectAsState()
    val selected by requests.selected.collectAsState()
    val index=model.pending.indexOfFirst{it.ticket==selected}.coerceAtLeast(0)
    val current=model.pending[index]
    if (showButton) FilledTonalButton(onClick={requests.open.value=true},modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite }){
        Text(L.acp.waitingForYou+" · "+model.pending.size)
    }
    if (open) key(current.ticket) {
        InboxSheet(requests,label,model,index,current)
    }
}

@Composable private fun InboxSheet(requests:AcpDecisions,label:String,box:AcpInbox,index:Int,d:AcpDecision){
    val scope=rememberCoroutineScope()
    val browser=LocalUriHandler.current
    val drafts by requests.answers.collectAsState()
    val values=drafts[d.ticket]?:AcpAnswers.defaults(d)
    // Pin a single, unambiguous allow/deny pair. Never infer a default or
    // drop peer-specific choices, persistent grants or long explanations.
    val paired = d.kind == "permission" && d.options.size == 2 &&
        d.options.map { it.kind }.toSet() == setOf("allow_once", "reject_once") &&
        d.options.all { it.name.length <= 28 && !it.name.contains('\n') }
    var reviewed by remember {mutableStateOf<JsonObject?>(null)}
    var confirm by remember {mutableStateOf<AcpDecisionChoice?>(null)}
    var sending by remember {mutableStateOf(false)}
    var issue by remember {mutableStateOf<String?>(null)}
    fun dismiss(){requests.open.value=false}
    fun act(job:suspend ()->Unit){
        if(sending)return
        sending=true;issue=null
        scope.launch{
            try {job()}
            catch(e:CancellationException){throw e}
            catch(e:Exception){
                issue=if(d.kind=="terminal")jobIssue(e) else if(d.kind.startsWith("file_"))fileIssue(e) else when((e as? AcpFailure)?.reason){
                    "invalid_form"->L.acp.invalidAnswer
                    "browser"->L.acp.authBrowserFailed
                    else->L.acp.decisionGone
                }
                reviewed=null
                confirm=null
            } finally {sending=false}
        }
    }
    LaunchedEffect(d.ticket){
        delay((d.expires-System.currentTimeMillis()).coerceIn(1000L,1800000L)+150)
        try {requests.refresh()}catch(e:CancellationException){throw e}catch(_:Exception){issue=L.acp.decisionGone}
    }
    Dialog(onDismissRequest=::dismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.padding(12.dp).widthIn(max=690.dp).fillMaxWidth().heightIn(max=790.dp).fillMaxHeight()
            .imePadding().onPreviewKeyEvent { event ->
                if(event.type!=KeyEventType.KeyDown||sending)false
                else when{
                    event.key==Key.Escape->{dismiss();true}
                    event.isAltPressed&&event.key==Key.DirectionLeft->{requests.select(index-1);true}
                    event.isAltPressed&&event.key==Key.DirectionRight->{requests.select(index+1);true}
                    else->false
                }
            },shape=MaterialTheme.shapes.extraLarge){
            Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text(L.acp.inbox+" · "+(index+1)+"/"+box.pending.size,style=MaterialTheme.typography.titleLarge,
                        modifier=Modifier.weight(1f))
                    TextButton(onClick=::dismiss){Text(L.acp.close)}
                }
                if(box.pending.size>1)ProfileRow {
                    TextButton(enabled=!sending&&index>0,onClick={requests.select(index-1)}){Text(L.acp.formPrevious)}
                    TextButton(enabled=!sending&&index<box.pending.lastIndex,onClick={requests.select(index+1)}){Text(L.acp.formNext)}
                }
                if(sending)LinearProgressIndicator(Modifier.fillMaxWidth())
                issue?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    Text(AcpContent.visible(d.title), style = MaterialTheme.typography.titleMedium)
                    AcpGroup {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(AcpContent.visible(label) + " · " + acpAccountLabel(box.account),
                                style = MaterialTheme.typography.titleSmall)
                            ProfileLabel(L.acp.projectPath, AcpContent.visible(box.workspace))
                            if (d.session.isNotEmpty() && d.session != box.root)
                                ProfileLabel(L.acp.childSession, AcpContent.visible(d.session))
                            ProfileLabel(L.acp.expiry, DateFormat.getDateTimeInstance().format(Date(d.expires)))
                            var details by remember(d.ticket) { mutableStateOf(false) }
                            TextButton(onClick = { details = !details }) {
                                Text(if (details) L.acp.lessDetails else L.acp.moreDetails)
                            }
                            if (details) {
                                ProfileLabel(L.acp.requestedBy, box.profile)
                                ProfileLabel(L.acp.target, box.host)
                                if (d.session.isEmpty()) ProfileLabel(L.acp.scopeRequest, d.request)
                                else ProfileLabel(L.acp.parentSession, AcpContent.visible(box.root))
                            }
                        }
                    }
                    if(d.description.isNotBlank())Text(AcpContent.visible(d.description))
                    when (d.kind) {
                        "terminal" -> TerminalRequest(requests,d,sending,::act)
                        "file_read","file_write" -> FileRequest(requests,d,sending,::act)
                        "permission"->{
                            Text(L.acp.decisionWarning,style=MaterialTheme.typography.bodySmall)
                            val subject=d.subject
                            if (subject?.field("type") !in listOf("command","tool_call"))Text(L.acp.noSubject)
                            if (subject != null) PermissionSubject(subject)
                            val chosen=confirm
                            if(chosen!=null){
                                Text(L.acp.persistent)
                                ProfileLabel(L.acp.agentRemembers,choiceTitle(chosen)+" · "+AcpContent.visible(chosen.name))
                                Button(enabled=!sending,onClick={act{requests.answer(d,"select",chosen,true)}}){
                                    Text(L.acp.confirmRemember)
                                }
                                TextButton(onClick={confirm=null}){Text(L.acp.backToList)}
                            } else if (!paired) {
                                d.options.forEach { option ->
                                    OutlinedButton(enabled=!sending&&option.known&&(!option.persistent||box.persistent),
                                        onClick={if(option.persistent) confirm=option else act{requests.answer(d,"select",option)}}){
                                        Column{
                                            Text(choiceTitle(option))
                                            Text(AcpContent.visible(option.name),style=MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                                if(!box.persistent&&d.options.any{it.persistent})Text(L.acp.persistentOff)
                            }
                        }
                        "form"-> {
                            Text(L.acp.requestFormHelp,style=MaterialTheme.typography.bodySmall)
                            val submitted=reviewed
                            if(submitted==null){
                                FormEditor(requireNotNull(d.form),values){requests.edit(d,it)}
                                Button(enabled=!sending,onClick={
                                    try{reviewed=AcpAnswers.review(d,values);issue=null}
                                    catch(_:Exception){issue=L.acp.invalidAnswer}
                                }){Text(L.acp.reviewAnswer)}
                            }else{
                                ProfileLabel(L.acp.answerRequest,AcpContent.visible(submitted.pretty()))
                                ProfileRow{
                                    TextButton(onClick={reviewed=null}){Text(L.acp.editMore)}
                                    Button(enabled=!sending,onClick={act{requests.answer(d,"accept",form=submitted)}}){Text(L.acp.submitAnswer)}
                                }
                            }
                        }
                        "url"-> {
                            Text(L.acp.authWebNotice)
                            Text(AcpContent.visible(d.host),style=MaterialTheme.typography.titleLarge)
                            Text(AcpContent.visible(d.url))
                            Button(enabled=!sending&&d.url.isNotBlank(),onClick={
                                act {requests.answer(d,"accept",opener=browser::openUri)}
                            }){Text(L.acp.formBrowser)}
                        }
                    }
                }
                if (paired) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (option in d.options.sortedBy { it.kind == "allow_once" }) {
                            val title = choiceTitle(option)
                            OutlinedButton(modifier = Modifier.weight(1f), enabled = !sending,
                                onClick = { act { requests.answer(d, "select", option) } }) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(title)
                                    if (option.name.isNotBlank() && !option.name.equals(title, ignoreCase = true))
                                        Text(AcpContent.visible(option.name), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
                ProfileRow{
                    TextButton(enabled=!sending,onClick={act{requests.answer(d,"cancel")}}){Text(L.acp.cancelRequest)}
                    if(d.kind!="permission") TextButton(enabled=!sending,onClick={act{requests.answer(d,"decline")}}){Text(L.acp.decline)}
                    TextButton(enabled=!sending,onClick={act{requests.refresh()}}){Text(L.acp.recheckDecision)}
                }
            }
        }
    }
}

private fun choiceTitle(item:AcpDecisionChoice)=when(item.kind){
    "allow_once"->L.acp.allowOnce
    "reject_once"->L.acp.denyOnce
    "allow_always"->L.acp.allowAlways
    "reject_always"->L.acp.denyAlways
    else->L.acp.unknown
}

@Composable private fun FormEditor(form:JsonObject,values:JsonObject,edit:(JsonObject)->Unit){
    if(form.field("title").isNotBlank())Text(AcpContent.visible(form.field("title")),style=MaterialTheme.typography.titleMedium)
    if(form.field("description").isNotBlank())Text(AcpContent.visible(form.field("description")))
    for (value in form.list("fields")){
        val field=value.jsonObject
        val name=field.text("key")
        val type=field.field("type")
        val label=AcpContent.visible(field.field("title").ifBlank{name})
        val required=field.field("required")=="true"
        val current=values[name]
        val choices=field.list("choices")
        key(name){
            HorizontalDivider()
            Text(label+if (required) " · "+L.acp.requiredField else "",style=MaterialTheme.typography.titleSmall)
            if(field.field("description").isNotBlank())Text(AcpContent.visible(field.field("description")))
            val limits=listOf("format","minLength","maxLength","minimum","maximum","minItems","maxItems","pattern")
                .filter{it in field}.joinToString(" · "){it+" "+AcpContent.visible(field.field(it))}
            if(limits.isNotBlank())Text(limits,style=MaterialTheme.typography.labelSmall)
            fun write(v:JsonElement?){edit(values.putValue(name,v))}
            if(!required) {
                FilterChip(current!=null,{
                    if(current!=null) write(null)
                    else write(field["default"]?: when(type){
                        "array"->JsonArray(emptyList())
                        "boolean"->JsonNull
                        else->JsonPrimitive("")
                    })
                },label={Text(L.acp.includeOptional)})
            }
            if(required||current!=null){
                when {
                    type=="boolean"->ProfileRow{
                        FilterChip(current==JsonPrimitive(true),{write(JsonPrimitive(true))},label={Text(L.acp.yesChoice)})
                        FilterChip(current==JsonPrimitive(false),{write(JsonPrimitive(false))},label={Text(L.acp.noChoice)})
                    }
                    choices.isNotEmpty()->{
                        if(type=="array")Text(L.acp.multiSelection)
                        val selected=current as? JsonArray?:JsonArray(emptyList())
                        var limit by remember {mutableIntStateOf(36)}
                        choices.take(limit).forEach { raw->
                            val o=raw.jsonObject
                            val id=o.getValue("const")
                            FilterChip(if(type=="array")id in selected else current==id,{
                                if(type=="array") write(JsonArray(if(id in selected) selected-id else selected+id))
                                else write(id)
                            },label={Text(AcpContent.visible(o.field("title")))})
                            if(o.field("description").isNotBlank())Text(AcpContent.visible(o.field("description")),style=MaterialTheme.typography.bodySmall)
                        }
                        if(limit<choices.size)TextButton(onClick={limit+=36}){Text(L.acp.more)}
                    }
                    else->ProfileField(label,current?.jsonPrimitive?.contentOrNull.orEmpty(),
                        lines=if(type=="string")4 else 1,limit=65536){write(JsonPrimitive(it))}
                }
            }
        }
    }
}

/** Show exact proposed edits and commands. Extra or unknown fields stay visible by default. */
@Composable
private fun PermissionSubject(subject: JsonObject) {
    val tool = subject.obj("toolCall")
    val blocks = tool.list("content")
    val command = subject.field("type") == "command"
    val diff = subject.field("type") == "tool_call" && tool.field("kind") == "edit" &&
        blocks.isNotEmpty() && blocks.all { block ->
            block is JsonObject && block.field("type") == "diff" && block.field("path").isNotBlank() &&
                (block["newText"] as? JsonPrimitive)?.isString == true &&
                block.keys.all { it in setOf("type", "path", "oldText", "newText") }
        }
    val read = subject.field("type") == "tool_call" && tool.field("kind") == "read" &&
        tool.field("title").isNotBlank() && tool.keys.all { it in setOf("kind", "toolCallId", "title", "status") }
    val complete = when {
        command -> subject.keys.all { it in setOf("type", "command", "cwd", "terminalId", "toolCallId") }
        read -> subject.keys.all { it in setOf("type", "toolCall") }
        diff -> subject.keys.all { it in setOf("type", "toolCall") } &&
            tool.keys.all { it in setOf("kind", "content", "title", "toolCallId", "status") }
        else -> false
    }
    if (command) {
        ProfileLabel(L.acp.exactCommand, AcpContent.visible(subject.field("command")))
        ProfileLabel(L.acp.cwd, AcpContent.visible(subject.field("cwd")))
    } else if (read) {
        ProfileLabel(L.acp.reportedAction, AcpContent.visible(tool.field("title")))
    } else if (diff) {
        blocks.forEach { item ->
            val block = item.jsonObject
            AcpGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(AcpContent.visible(block.field("path")), style = MaterialTheme.typography.titleSmall)
                    if ("oldText" in block) ProfileLabel(L.acp.before, AcpContent.visible(block.field("oldText")))
                    ProfileLabel(L.acp.after, AcpContent.visible(block.field("newText")))
                }
            }
        }
    }
    var raw by remember(subject) { mutableStateOf(false) }
    if (complete) TextButton(onClick = { raw = !raw }) {
        Text(if (raw) L.acp.lessDetails else L.acp.originalRequest)
    }
    if (!complete || raw) ProfileLabel(L.acp.reportedAction, AcpContent.visible(subject.pretty()))
}
