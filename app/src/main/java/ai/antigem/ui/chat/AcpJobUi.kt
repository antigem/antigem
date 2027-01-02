package ai.antigem.ui.chat

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*

import ai.antigem.data.agent.acp.*
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal fun jobIssue(e:Exception)=when((e as? AcpFailure)?.reason) {
    "terminal_host"->L.acp.jobWithhold
    "terminal_program"->L.acp.jobMissing
    "terminal_invalid","denied"->L.acp.jobInvalid
    "file_scope"->L.acp.filePrivate
    "stale"->L.acp.jobStale
    "terminal_gone"->L.acp.jobNoProcess
    "item_gone"->L.acp.jobWithdrawn
    "limit"->L.acp.jobFull
    "launch"->L.acp.jobLaunchFailed
    "storage"->L.acp.storage
    else->L.acp.jobReviewAgain
}

@Composable internal fun TerminalRequest(
    requests:AcpDecisions,d:AcpDecision,busy:Boolean,act:(suspend ()->Unit)->Unit,
){
    var review by remember(d.ticket){mutableStateOf<AcpJobCommand?>(null)}
    var account by remember(d.ticket){mutableStateOf(false)}
    var network by remember(d.ticket){mutableStateOf(false)}
    Text(L.acp.jobRequest,style=MaterialTheme.typography.titleMedium)
    Text(L.acp.jobWarn)
    OutlinedButton(enabled=!busy,onClick={
        act{
            review=null;account=false;network=false
            review=requests.jobs.review(d)
        }
    }){Text(L.acp.jobReview)}
    review?.let{plan->
        ProfileLabel(L.acp.program,AcpFileDiff.visible(plan.program))
        ProfileLabel("SHA-256",plan.digest)
        ProfileLabel(L.acp.workspace,AcpFileDiff.visible(plan.cwd))
        ProfileLabel(L.acp.arguments,plan.args.mapIndexed{index,value->
            "[$index] "+AcpFileDiff.visible(JsonPrimitive(value).toString())
        }.joinToString("\n"))
        ProfileLabel(L.acp.environment,plan.environment.toSortedMap().entries.joinToString("\n"){
            it.key+"="+AcpFileDiff.visible(JsonPrimitive(it.value).toString())
        })
        ProfileLabel(L.acp.jobLimit,plan.limit.toString())
        ProfileLabel(L.acp.jobTime,plan.seconds.toString())
        Text(L.acp.jobWarning,color=MaterialTheme.colorScheme.error)
        FilterChip(account,{account=!account},enabled=!busy,label={Text(L.acp.jobOS)},modifier=Modifier.testTag("acpJobOS"))
        FilterChip(network,{network=!network},enabled=!busy,label={Text(L.acp.jobNetwork)},modifier=Modifier.testTag("acpJobNetwork"))
        Button(enabled=account&&network&&!busy,onClick={
            act{review=null;requests.jobs.start(d,plan,network,account)}
        },modifier=Modifier.testTag("acpJobStart")){Text(L.acp.jobCreate)}
    }
}

@Composable internal fun JobsButton(requests:AcpDecisions,backend:AcpChatBackend) {
    val box by requests.inbox.collectAsState()
    val jobs=requests.jobs
    val error by jobs.problem.collectAsState()
    val open by jobs.open.collectAsState()
    if(!jobs.preview&&box?.terminal!=true&&!open&&error==null)return
    AcpLinkRow(Icons.Outlined.Terminal, L.acp.jobs) { jobs.open.value = true }
    error?.let{value->
        TextButton(onClick={jobs.open.value=true}){
            Text(jobIssue(AcpFailure(value)),Modifier.widthIn(max=260.dp),color=MaterialTheme.colorScheme.error)
        }
    }
    if(open)WorkMonitor(jobs,backend){
        jobs.open.value=false
        jobs.problem.value=null
    }
}

@Composable internal fun TerminalMetadata(id:String,terminal:JsonObject,state:AcpActivity) {
    val size=terminal.obj("size")
    val cols=size.field("cols").toIntOrNull()
    val rows=size.field("rows").toIntOrNull()
    if(cols!=null && cols>0 && rows!=null && rows>0)
        Text(L.acp.jobColumn+" × "+L.acp.jobRow+" · "+cols+" × "+rows)
    if(terminal.field("cwd").isNotEmpty())ProfileLabel(L.acp.workspace,AcpContent.visible(terminal.field("cwd")))
    val associated=remember(state.tools,id){
        state.tools.filterValues { tool->tool.list("content").any{ item->
            item is JsonObject && item.field("type")=="terminal" && item.field("terminalId")==id
        } }.keys
    }
    if(associated.isNotEmpty())ProfileLabel(L.acp.jobAssociated,AcpContent.visible(associated.joinToString()))
    Text(L.acp.jobDisplay,style=MaterialTheme.typography.bodySmall)
}

@Composable private fun SafeOutput(tail:AcpJobOutput) {
    if(tail.truncated)Text(L.acp.jobTrim,style=MaterialTheme.typography.labelSmall)
    val parts=remember(tail.output){AcpFileDiff.pages(acpTerminalText(tail.output.replace("\r\n","\n")),8192)}
    var offset by remember{mutableIntStateOf(0)}
    if(parts.isEmpty())Text(L.acp.jobOutputEmpty)
    else{
        val current=(parts.lastIndex-offset).coerceIn(0,parts.lastIndex)
        if(parts.size>1)ProfileRow{
            TextButton(onClick={offset=parts.size-current},enabled=current>0){Text(L.acp.formPrevious)}
            Text("${current+1}/${parts.size}")
            TextButton(onClick={offset=parts.lastIndex-current-1},enabled=current<parts.lastIndex){Text(L.acp.formNext)}
        }
        SelectionContainer{Text(parts[current],fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
    }
}

@Composable internal fun JobTailButton(requests:AcpDecisions,handle:String) {
    val scope=rememberCoroutineScope()
    var tail by remember(requests,handle){mutableStateOf<AcpJobOutput?>(null)}
    var issue by remember(requests,handle){mutableStateOf<String?>(null)}
    var busy by remember{mutableStateOf(false)}
    TextButton(enabled=!busy,onClick={
        if(tail!=null){tail=null;return@TextButton}
        busy=true;issue=null
        scope.launch{
            try{
                val owner=requests.inbox.value?.root?:throw AcpFailure("terminal_gone")
                tail=requests.jobs.read(owner,handle)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){issue=jobIssue(e)}
            finally{busy=false}
        }
    }){Text(if(tail==null)L.acp.jobTail else L.acp.hideDetails)}
    issue?.let{Text(it,color=MaterialTheme.colorScheme.error)}
    tail?.let{SafeOutput(it)}
}

private class JobConfirmation(val title:String,val text:String,val effect:suspend ()->Unit)

@Composable private fun JobHeading(job:AcpJob) {
    val status=when {
        job.interrupted->L.acp.jobInterrupted
        job.live->L.acp.jobLive
        job.state=="timeout"->L.acp.jobTimeout
        job.state=="stopped"->L.acp.jobTerminated
        job.state=="failed"->L.acp.jobLaunchFailed
        else->L.acp.jobDone
    }
    Text(status+(if(job.released&&job.sessionId.isNotBlank())" · "+L.acp.jobReleased else ""),
        style=MaterialTheme.typography.titleMedium,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
    if(job.command.isNotBlank())Text(AcpContent.visible(job.command))
    if(job.cwd.isNotBlank())Text(AcpContent.visible(job.cwd),style=MaterialTheme.typography.bodySmall)
    if(job.sessionId.isNotBlank())Text(AcpContent.visible(job.sessionId),style=MaterialTheme.typography.labelMedium)
    Text(L.acp.jobHandle+" · "+AcpContent.visible(job.terminalId))
    Text(L.acp.jobPID+" · "+job.pid+" · "+DateFormat.getDateTimeInstance().format(Date(job.created)),
        style=MaterialTheme.typography.bodySmall)
    if(job.interrupted)Text(L.acp.jobReviewAgain,color=MaterialTheme.colorScheme.error)
    job.exitStatus?.let{exit->
        exit.exitCode?.let{Text(L.acp.jobExit+" · "+it)}
        exit.signal?.let{Text(L.acp.jobSignal+" · "+AcpContent.visible(it))}
    }
}

@Composable private fun WorkMonitor(jobs:AcpJobs,backend:AcpChatBackend,close:()->Unit) {
    val activity by backend.activity.collectAsState()
    var listing by remember{mutableStateOf<AcpWork?>(null)}
    var target by remember{mutableStateOf<String?>(null)}
    var tail by remember{mutableStateOf<AcpJobOutput?>(null)}
    var confirm by remember{mutableStateOf<JobConfirmation?>(null)}
    var issue by remember{mutableStateOf(jobs.problem.value?.let{jobIssue(AcpFailure(it))})}
    var busy by remember{mutableStateOf(false)}
    var reload by remember{mutableIntStateOf(0)}
    val scope=rememberCoroutineScope()
    LaunchedEffect(jobs,reload,target,busy){
        if(busy)return@LaunchedEffect
        while(isActive){
            try{
                val work=jobs.list()
                listing=work
                val selected=work.jobs.firstOrNull{it.terminalId==target}
                if(selected!=null)tail=jobs.read(selected.sessionId,selected.terminalId) else tail=null
                if(work.jobs.none{it.live}&&work.items.none{!it.final})break
            }catch(e:CancellationException){throw e}
            catch(e:Exception){issue=jobIssue(e);break}
            delay(1200)
        }
    }
    HistorySheet(L.acp.jobs,busy,issue,close){
        val current=listing
        Text(L.acp.jobBackground,style=MaterialTheme.typography.bodySmall)
        ProfileRow{
            TextButton(enabled=!busy,onClick={reload++;issue=null}){Text(L.acp.jobRecheck)}
            if(current?.enabled==true)TextButton(enabled=!busy,onClick={
                confirm=JobConfirmation(L.acp.jobDisable,L.acp.jobDisableHint){jobs.withdraw()}
            }){Text(L.acp.jobDisable)}
        }
        if(current==null){if(issue==null)LinearProgressIndicator(Modifier.fillMaxWidth())}
        else LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp)){
            if(current.jobs.isEmpty() && current.items.isEmpty())item{Text(L.acp.jobNone)}
            items(current.jobs,key={it.terminalId}){job->
                HorizontalDivider()
                JobHeading(job)
                ProfileRow{
                    TextButton(enabled=!busy,onClick={tail=null;target=job.terminalId.takeIf{it!=target}}){
                        Text(if(target==job.terminalId)L.acp.hideDetails else L.acp.jobTail)
                    }
                    if(!job.released&&!job.interrupted){
                        if(job.live)TextButton(enabled=!busy,onClick={
                            confirm=JobConfirmation(L.acp.jobKill,L.acp.jobStopConfirm+"\n"+job.terminalId){jobs.signal(job,"kill")}
                        }){Text(L.acp.jobKill)}
                        TextButton(enabled=!busy,onClick={
                            confirm=JobConfirmation(L.acp.jobRelease,L.acp.jobReleaseHint+"\n"+job.terminalId){jobs.signal(job,"release")}
                        }){Text(L.acp.jobRelease)}
                    }
                }
                if(target==job.terminalId)tail?.let{SafeOutput(it)}
            }
            if(current.items.isNotEmpty())item{Text(L.acp.jobPreview,style=MaterialTheme.typography.titleMedium)}
            items(current.items,key={listOf(it.sessionId,it.kind,it.id)}){item->
                HorizontalDivider()
                val name=AcpContent.visible(item.sessionId+" · "+item.kind+" · "+item.id)
                ProfileLabel(name,when(item.status){
                    "paused"->L.acp.toolPaused
                    "pending"->L.acp.jobQueue
                    "in_progress"->L.acp.jobLive
                    else->AcpContent.visible(item.status)
                })
                if(item.kind=="terminal" && item.sessionId==backend.decisions.value?.inbox?.value?.root){
                    activity.terminals[item.id]?.let{
                        Text(AcpContent.visible(it.field("command")))
                        TerminalMetadata(item.id,it,activity)
                        if("exitStatus" in it)Text(AcpContent.visible(it.obj("exitStatus").pretty()))
                        if(it.field("text").isNotEmpty())SafeOutput(AcpJobOutput(it.field("text"),false))
                    }
                }
                if(item.cancellable)OutlinedButton(enabled=!busy,onClick={
                    confirm=JobConfirmation(L.acp.jobCancelItem,L.acp.jobCancelConfirm+"\n"+name){jobs.cancel(item)}
                }){Text(L.acp.jobCancelItem)}
                if(item.requested&&!item.final)Text(L.acp.jobWorking)
            }
            if(current.prior.isNotEmpty())item{Text(L.acp.jobReceipt,style=MaterialTheme.typography.titleMedium)}
            items(current.prior,key={"older/"+it.terminalId}){past->HorizontalDivider();JobHeading(past)}
        }
    }
    confirm?.let{plan->
        AlertDialog(onDismissRequest={confirm=null},title={Text(plan.title)},text={Text(plan.text)},
            confirmButton={Button(enabled=!busy,onClick={
                busy=true;confirm=null;issue=null
                scope.launch{
                    try{plan.effect()}
                    catch(e:CancellationException){throw e}
                    catch(e:Exception){issue=jobIssue(e)}
                    finally{busy=false;reload++}
                }
            }){Text(plan.title)}},dismissButton={TextButton(onClick={confirm=null}){Text(L.common.cancel)}})
    }
}
