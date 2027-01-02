package ai.antigem.ui.chat

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*

import ai.antigem.data.agent.acp.*
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

private fun mcpIssue(code:String):String=when(code){
    "mcp_changed","changed","stale"->L.acp.mcpMissing
    "unreachable"->L.acp.mcpRemote
    "transport"->L.acp.mcpNoTransport
    "disabled"->L.acp.mcpDisabled
    "duplicate"->L.acp.mcpDuplicate
    "recursive"->L.acp.mcpBlocked
    "credential"->L.acp.mcpKey
    "permission","denied"->L.acp.mcpPermission
    "invalid"->L.acp.mcpInvalid
    "launch"->L.acp.mcpLaunch
    "missing_tools"->L.acp.mcpNoTools
    "partial"->L.acp.mcpPartial
    "account_changed"->L.acp.mcpWrong
    "expired"->L.acp.mcpExpired
    "revoked"->L.acp.mcpRevoked
    "config"->L.acp.mcpBadConfig
    "tool_failed"->L.acp.mcpFailure
    "offline"->L.acp.interrupted
    else->L.acp.mcpUnknown
}

@Composable private fun McpDetails(row:AcpMcpEntry){
    val origin=when(row.source){"app"->L.acp.mcpOwn;"host"->L.acp.mcpCatalog;else->L.acp.mcpCustom}
    Text(origin+" · "+row.transport,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
    if(row.issue.isNotBlank())Text(mcpIssue(row.issue),color=MaterialTheme.colorScheme.error)
    if(row.source=="app")Text(when(row.name){
        "antigem-read"->L.acp.mcpRead
        "antigem-write"->L.acp.mcpWrite
        "antigem-command"->L.acp.mcpRun
        else->L.acp.mcpStatus
    })
    if(row.program.isNotBlank())ProfileLabel(L.acp.program,AcpFileDiff.visible(row.program))
    if(row.digest.isNotEmpty())ProfileLabel("SHA-256",row.digest)
    if(row.args.isNotEmpty())ProfileLabel(L.acp.arguments,row.args.mapIndexed{i,arg->"[$i] "+AcpFileDiff.visible(arg)}.joinToString("\n"))
    if(row.cwd.isNotBlank())ProfileLabel(L.acp.workspace,AcpContent.visible(row.cwd))
    if(row.endpoint.isNotBlank())ProfileLabel(L.acp.mcpAddress,AcpContent.visible(row.endpoint))
    if(row.fields.isNotEmpty())ProfileLabel(L.acp.environment,row.fields.joinToString())
    if(row.privateFields.isNotEmpty())ProfileLabel(L.acp.mcpCred,row.privateFields.joinToString())
    if(row.exclude.isNotEmpty())ProfileLabel(L.acp.mcpBlockedTools,row.exclude.joinToString())
    if(row.issue.isEmpty())ProfileLabel(L.acp.mcpTools,row.allow.joinToString().ifEmpty{L.acp.mcpAll})
    row.transfer?.let{ProfileLabel(L.acp.mcpWire,AcpContent.visible(it.pretty()))}
}

@Composable internal fun AcpMcpPicker(backend:AcpChatBackend,dialog:AcpMcpSetup,open:(String)->Unit) {
    val scope=rememberCoroutineScope()
    var menu by remember(dialog){mutableStateOf<AcpMcpMenu?>(null)}
    var custom by remember(dialog){mutableStateOf("")}
    var manual by remember(dialog){mutableStateOf(false)}
    var revision by remember(dialog){mutableStateOf("")}
    var access by remember(dialog){mutableStateOf(setOf<String>())}
    val credentials=remember(dialog){mutableMapOf<Pair<String,String>,TextFieldState>()}
    fun forget(name:String?=null){
        for(key in credentials.keys.toList())if(name==null||key.first==name)credentials.remove(key)?.clearText()
    }
    DisposableEffect(dialog){onDispose{forget()}}
    var tools by remember(dialog){mutableStateOf(mapOf<String,String>())}
    var duration by remember(dialog){mutableStateOf("30")}
    var approval by remember(dialog){mutableStateOf<AcpMcpMenu?>(null)}
    var consent by remember(dialog){mutableStateOf(false)}
    var busy by remember(dialog){mutableStateOf(false)}
    var issue by remember(dialog){mutableStateOf<String?>(null)}
    var filter by remember(dialog){mutableStateOf("")}
    val current=menu
    val plan=approval
    val source=custom.trim()
    fun act(action:suspend ()->Unit){
        if(busy)return
        busy=true;issue=null
        scope.launch{
            try{action()}
            catch(e:CancellationException){throw e}
            catch(e:Exception){issue=mcpIssue((e as? AcpFailure)?.reason?:"invalid");approval=null;consent=false}
            finally{busy=false}
        }
    }
    fun parse()=AcpDocuments.raw(source.ifEmpty{"{}"})
    fun refresh(){
        act{
            menu=null;access=emptySet();forget();tools=emptyMap()
            val result=dialog.catalog(parse())
            revision=source
            menu=result
        }
    }
    fun skip(){
        act{
            forget()
            val empty=dialog.review(JsonObject(emptyMap()),emptyList(),1)
            backend.continueAfterMcp(dialog,empty,open)
        }
    }
    fun back(){
        if(busy)return
        if(approval!=null){approval=null;consent=false}
        else{forget();backend.dismissMcp(dialog)}
    }
    LaunchedEffect(dialog){refresh()}
    HistorySheet(if(plan==null)L.acp.mcpChoose else L.acp.mcpReview,busy,issue,::back){
        val info=plan?:current
        if(info!=null){
            Text(AcpContent.visible(dialog.opening.check.draft.label)+" · v"+info.dialect+" · "+AcpContent.visible(info.account),
                style=MaterialTheme.typography.titleSmall)
            Text(info.host+" · "+AcpContent.visible(info.workspace),style=MaterialTheme.typography.bodySmall,maxLines=3)
        }
        if(plan==null){
            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
                item{
                    Text(L.acp.mcpIntro)
                    Text(L.acp.mcpReviewHint,style=MaterialTheme.typography.bodySmall)
                    current?.issue?.takeIf{it.isNotBlank()}?.let{Text(mcpIssue(it),color=MaterialTheme.colorScheme.error)}
                    ProfileRow{
                        TextButton(enabled=!busy,onClick={manual=!manual}){Text(L.acp.mcpManual)}
                        TextButton(enabled=!busy,onClick=::refresh){Text(L.acp.mcpLoad)}
                    }
                    if(manual){
                        Text(L.acp.mcpCustomHint)
                        ProfileField(L.acp.mcpCustom,custom,"mcpCustom",8,AcpDocuments.MAX){if(!busy)custom=it}
                    }
                    if(source!=revision)Text(L.acp.mcpMissing,color=MaterialTheme.colorScheme.error)
                    if(current!=null){
                        ProfileField(L.acp.mcpDuration,duration,limit=3){if(!busy)duration=it}
                        if(duration.toIntOrNull() !in 1..120)Text(L.acp.mcpExpiry,color=MaterialTheme.colorScheme.error)
                        ProfileField(L.acp.mcpSource,filter){filter=it}
                    }
                }
                items(current?.servers.orEmpty().filter{it.name.contains(filter,true)},key={it.name}){row->
                    HorizontalDivider()
                    val selected=row.name in access
                    FilterChip(selected,{
                        access=if(selected)access-row.name else access+row.name
                        if(selected)forget(row.name)
                    },label={Text(AcpContent.visible(row.name))},enabled=!busy&&source==revision&&row.issue.isEmpty()&&(selected||access.size<16),
                        modifier=Modifier.testTag("mcpPick-"+row.name))
                    McpDetails(row)
                    if(selected&&row.source!="app"){
                        ProfileField(L.acp.mcpTools,tools[row.name].orEmpty()){if(!busy)tools=tools+(row.name to it)}
                        Text(L.acp.mcpToolsHint,style=MaterialTheme.typography.bodySmall)
                        if(row.privateFields.isNotEmpty())Text(L.acp.mcpSecretHint)
                        row.privateFields.forEach{field->
                            val key=row.name to field
                            val input=credentials.getOrPut(key){TextFieldState()}
                            OutlinedSecureTextField(input,enabled=!busy,label={Text(L.acp.mcpBinding+" · "+field)},
                                inputTransformation=InputTransformation { if(length>8192)revertAllChanges() },
                                textObfuscationMode=TextObfuscationMode.Hidden,modifier=Modifier.fillMaxWidth().testTag("mcpKey-"+row.name+"-"+field))
                        }
                    }
                }
            }
            ProfileRow{
                TextButton(enabled=!busy,onClick=::skip){Text(L.acp.mcpSkip)}
                Button(enabled=!busy&&access.isNotEmpty()&&current!=null&&source==revision&&duration.toIntOrNull() in 1..120,onClick={
                    act{
                        val selected=requireNotNull(current).servers.filter{it.name in access}.map{row->
                            val wanted=tools[row.name].orEmpty().split(',').map{it.trim()}.filter{it.isNotEmpty()}
                            AcpMcpChoice(row,wanted,credentials.filterKeys{it.first==row.name}.mapKeys{it.key.second}.mapValues{it.value.text.toString()})
                        }
                        approval=dialog.review(parse(),selected,duration.toInt())
                        if(approval?.review?.isNotEmpty()==true) forget()
                    }
                }){Text(L.acp.mcpReview+" · "+access.size)}
            }
        }else{
            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
                item{
                    Text(L.acp.mcpBridge)
                    Text(L.acp.mcpScope)
                    Text(L.acp.mcpProtocol,style=MaterialTheme.typography.bodySmall)
                    if(plan.issue.isNotEmpty())Text(mcpIssue(plan.issue),color=MaterialTheme.colorScheme.error)
                    ProfileLabel(L.acp.mcpDuration,plan.minutes.toString())
                }
                items(plan.servers,key={it.name}){row->
                    HorizontalDivider()
                    Text(row.name,style=MaterialTheme.typography.titleMedium)
                    McpDetails(row)
                }
                item{
                    if(plan.review.isBlank())Text(L.acp.mcpApplyFix,color=MaterialTheme.colorScheme.error)
                    else FilterChip(consent,{consent=!consent},enabled=!busy,label={Text(L.acp.mcpWarning)},modifier=Modifier.testTag("mcpAgree"))
                }
            }
            ProfileRow{
                TextButton(enabled=!busy,onClick=::back){Text(L.acp.editMore)}
                Button(enabled=!busy&&consent&&plan.review.isNotBlank(),onClick={
                    act{backend.continueAfterMcp(dialog,plan,open)}
                }){Text(L.acp.mcpStart)}
            }
        }
    }
}

@Composable internal fun McpServicesButton(access:AcpMcpServices){
    if(!access.enabled)return
    val scope=rememberCoroutineScope()
    val open by access.open.collectAsState()
    AcpLinkRow(Icons.Outlined.Hub, L.acp.mcpTitle) { access.open.value = true }
    if(!open)return
    var entries by remember(access){mutableStateOf<List<AcpMcpStatus>?>(null)}
    var issue by remember(access){mutableStateOf<String?>(null)}
    var revoke by remember(access){mutableStateOf<AcpMcpStatus?>(null)}
    var busy by remember(access){mutableStateOf(false)}
    fun query(row:AcpMcpStatus?=null){
        if(busy)return
        busy=true;issue=null
        scope.launch{
            try{entries=access.status(row)}
            catch(e:CancellationException){throw e}
            catch(e:Exception){issue=mcpIssue((e as? AcpFailure)?.reason.orEmpty())}
            finally{busy=false}
        }
    }
    LaunchedEffect(access){query()}
    HistorySheet(L.acp.mcpTitle,busy,issue,{access.open.value=false}){
        Text(L.acp.mcpNoChanges,style=MaterialTheme.typography.bodySmall)
        TextButton(enabled=!busy,onClick={query()}){Text(L.acp.mcpLoad)}
        LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
            val rows=entries
            if(rows!=null&&rows.isEmpty())item{Text(L.acp.mcpActive+" · 0")}
            items(rows.orEmpty(),key={it.name}){row->
                HorizontalDivider()
                Text(row.name+" · "+row.transport,style=MaterialTheme.typography.titleMedium)
                val state=when{
                    row.revoked -> L.acp.mcpRevoked
                    row.initialized -> L.acp.mcpConnected
                    row.declared -> L.acp.mcpSent
                    else -> L.acp.mcpPending
                }
                Text(state,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
                if(row.issue.isNotBlank())Text(mcpIssue(row.issue),color=MaterialTheme.colorScheme.error)
                if(row.tools.isNotEmpty())ProfileLabel(L.acp.mcpAvailable,row.tools.joinToString())
                if(row.calls>0)Text(L.acp.mcpUsed+" · "+row.calls) else Text(L.acp.mcpUnverified)
                ProfileLabel(L.acp.mcpTTL,DateFormat.getDateTimeInstance().format(Date(row.expires)))
                if(!row.revoked)OutlinedButton(enabled=!busy,onClick={revoke=row}){Text(L.acp.mcpRevoke)}
            }
        }
    }
    revoke?.let{row->
        AlertDialog(onDismissRequest={revoke=null},title={Text(row.name)},text={Text(L.acp.mcpRevokeHint)},
            confirmButton={TextButton(onClick={revoke=null;query(row)}){Text(L.acp.mcpRevoke)}},
            dismissButton={TextButton(onClick={revoke=null}){Text(L.common.cancel)}})
    }
}
