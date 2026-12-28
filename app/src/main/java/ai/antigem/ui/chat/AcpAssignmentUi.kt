package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.*
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

private fun assignmentError(e:Exception)=when((e as? AcpFailure)?.reason){
    "assignment_busy","conflict"->L.acp.assignNoRoom
    "assignment_workspace"->L.acp.assignUnsafe
    "limit"->L.acp.assignLimit
    "review_required","offline"->L.acp.assignUnknown
    else->L.acp.assignFailed
}
private fun policyText(key:String)=when(key){
    "wait"->L.acp.assignWait
    "background"->L.acp.assignBackground
    else->L.acp.assignNotify
}
private fun stageText(report:AcpReport)=when(report.stage){
    "running"->L.acp.assignWaiting
    "waiting"->L.acp.assignHold
    "ready"->L.acp.assignReady
    "claimed"->L.acp.assignPending
    "delivered"->L.acp.assignDelivered
    else->L.acp.assignUnknown
}

@Composable internal fun AssignmentsButton(backend:AcpChatBackend){
    val current by backend.assignments.collectAsState()
    val work=current?:return
    val open by work.open.collectAsState()
    val rows by work.rows.collectAsState()
    val workers by work.workers.collectAsState()
    val candidate by work.candidate.collectAsState()
    val pending=rows.count{it.ready}
    TextButton(onClick={work.open.value=true},modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite}){
        Text(L.acp.assignments+if(pending>0)" · $pending" else "")
    }
    for((id,worker) in workers){
        key(id){
            val alert by worker.alerts.collectAsState()
            if(alert?.pending?.isNotEmpty()==true && !open)FilledTonalButton(onClick={
                work.selected.value=id;work.open.value=true
            }){Text(L.acp.assignWorker+" · "+L.acp.waitingForYou)}
        }
    }
    if(!open)return
    AssignmentPanel(work,rows,candidate)
}

@Composable private fun AssignmentPanel(work:AcpAssignments,rows:List<AcpReport>,candidate:AcpChatBackend?){
    val scope=rememberCoroutineScope()
    val selected by work.selected.collectAsState()
    val workers by work.workers.collectAsState()
    var busy by remember{mutableStateOf(false)}
    var issue by remember{mutableStateOf<String?>(null)}
    var confirm by remember{mutableStateOf<Pair<String,suspend ()->Unit>?>(null)}
    var share by remember{mutableStateOf<List<AcpReport>?>(null)}
    fun act(job:suspend ()->Unit){
        if(busy)return
        busy=true;issue=null
        scope.launch{
            try{job()}
            catch(e:CancellationException){throw e}
            catch(e:Exception){issue=assignmentError(e)}
            finally{busy=false}
        }
    }
    LaunchedEffect(work){act{work.refresh()}}
    fun close(){work.open.value=false}
    val choice=rows.firstOrNull{it.id==selected}
    HistorySheet(L.acp.assignments,busy,issue,::close){
        when{
            candidate!=null->AssignmentForm(work,candidate,busy,::act)
            choice!=null->{
                ProfileRow{
                    TextButton(onClick={work.selected.value=null}){Text(L.acp.backToList)}
                    TextButton(enabled=!busy,onClick={act{work.refresh()}}){Text(L.acp.refresh)}
                }
                val worker=workers[choice.id]
                key(choice.id){
                    AssignmentDetail(work,choice,worker,busy,::act,
                        confirm={label,job->confirm=label to job},
                        send={reports->share=reports})
                }
            }
            else->{
                Text(L.acp.assignScope,style=MaterialTheme.typography.bodySmall)
                ProfileRow{
                    Button(onClick={work.newWorker().browse()},enabled=!busy&&workers.size<5){Text(L.acp.assignNew)}
                    TextButton(enabled=!busy,onClick={act{work.refresh()}}){Text(L.acp.refresh)}
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    if(rows.isEmpty())item{Text(L.acp.assignNoReports)}
                    items(rows,key={it.id}){r->
                        HorizontalDivider()
                        TextButton(onClick={work.selected.value=r.id},modifier=Modifier.fillMaxWidth()){
                            Column(Modifier.fillMaxWidth()){
                                Text((workers[r.id]?.agentLabel?.value?:r.profile)+" · "+r.id.takeLast(7),
                                    style=MaterialTheme.typography.titleMedium)
                                Text(stageText(r))
                                if(r.group.isNotBlank())Text(AcpContent.visible(r.group))
                            }
                        }
                    }
                    val groups=rows.filter{it.group.isNotBlank()}.groupBy{it.group}.values
                    for(group in groups){
                        if(group.size in 2..16&&group.all{it.ready})item{
                            OutlinedButton(enabled=!busy,onClick={act{share=group.map{work.get(it.id)}}}){
                                Text(L.acp.assignShare+" · "+group.first().group+" · "+group.size)
                            }
                        }
                    }
                }
            }
        }
    }
    candidate?.let{AcpLaunchDialog(it,select=it::selectConversation)}
    confirm?.let{plan->
        AlertDialog(onDismissRequest={confirm=null},title={Text(L.acp.confirmAction)},text={Text(plan.first)},
            confirmButton={Button(onClick={confirm=null;act(plan.second)}){Text(L.acp.confirmAction)}},
            dismissButton={TextButton(onClick={confirm=null}){Text(L.common.cancel)}})
    }
    share?.let{batch->
        AlertDialog(onDismissRequest={share=null},title={Text(L.acp.assignShare)},text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text(L.acp.assignManual)
                Text(AcpContent.visible(work.body(batch)))
            }
        },confirmButton={Button(onClick={
            share=null;act{work.send(batch);close()}
        }){Text(L.acp.assignShare)}},dismissButton={TextButton(onClick={share=null}){Text(L.common.cancel)}})
    }
}

@Composable private fun ColumnScope.AssignmentForm(
    work:AcpAssignments,worker:AcpChatBackend,busy:Boolean,act:(suspend ()->Unit)->Unit,
){
    val connected by worker.currentConversation.collectAsState()
    val label by worker.agentLabel.collectAsState()
    val controls by worker.controls.collectAsState()
    var task by remember(worker){mutableStateOf("")}
    var context by remember(worker){mutableStateOf("")}
    var criteria by remember(worker){mutableStateOf("")}
    var group by remember(worker){mutableStateOf("")}
    var policy by remember(worker){mutableStateOf("notify")}
    var detail by remember(worker){mutableStateOf(false)}
    var evidence by remember(worker){mutableStateOf(false)}
    var preview by remember(worker){mutableStateOf<AcpAssignmentPlan?>(null)}
    val plan=preview
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(L.acp.assignHelp)
        if(connected==null){
            OutlinedButton(enabled=!busy,onClick=worker::browse){Text(L.acp.profileChoice)}
        }else{
            ProfileLabel(L.acp.assignWorker,label+" · "+connected?.id)
            if(plan==null){
                if(controls.held)Text(L.acp.controlsRequired,color=MaterialTheme.colorScheme.error)
                AcpTurnControls(worker)
                ProfileField(L.acp.assignTask,task,"assignTask",5,32768){if(!busy)task=it}
                ProfileField(L.acp.assignCriteria,criteria,lines=3,limit=8192){if(!busy)criteria=it}
                ProfileField(L.acp.assignContext,context,lines=5,limit=65536){if(!busy)context=it}
                ProfileField(L.acp.assignGroup,group,limit=96){if(!busy)group=it}
                Text(L.acp.assignPolicy,style=MaterialTheme.typography.titleSmall)
                listOf("notify","wait","background").forEach{option->
                    FilterChip(policy==option,{policy=option},enabled=!busy,label={Text(policyText(option))})
                }
                FilterChip(evidence,{evidence=!evidence},enabled=!busy,label={Text(L.acp.assignEvidence)})
                FilterChip(detail,{detail=!detail},enabled=!busy,label={Text(L.acp.assignRetain)})
            }else{
                ProfileLabel(L.acp.target,plan.host+" · "+plan.account+" · "+AcpContent.visible(plan.workspace))
                if(plan.model.isNotBlank())ProfileLabel(L.acp.modelLabel,AcpContent.visible(plan.model))
                ProfileLabel(L.acp.assignParent,plan.parent)
                ProfileLabel(L.acp.assignTask,AcpContent.visible(plan.prompt))
                Text(policyText(plan.policy))
                if(plan.evidence)Text(L.acp.assignEvidence)
                if(plan.detail)Text(L.acp.assignRetain)
                Text(L.acp.assignScope)
            }
        }
    }
    ProfileRow{
        TextButton(enabled=!busy,onClick={if(plan!=null)preview=null else work.discard()}){
            Text(if(plan!=null)L.acp.editMore else L.common.cancel)
        }
        if(plan==null)Button(enabled=!busy&&!controls.held&&task.isNotBlank()&&connected!=null,onClick={
            act{preview=work.review(AcpWorkRequest(task,criteria,context,policy,group,evidence,detail))}
        }){Text(L.acp.assignReview)}
        else Button(enabled=!busy,onClick={act{work.start(plan);work.refresh()}}){Text(L.acp.assignConfirm)}
    }
}

@Composable private fun ColumnScope.AssignmentDetail(
    work:AcpAssignments,summary:AcpReport,worker:AcpChatBackend?,busy:Boolean,
    act:(suspend ()->Unit)->Unit,confirm:(String,suspend ()->Unit)->Unit,send:(List<AcpReport>)->Unit,
){
    var report by remember{mutableStateOf(summary)}
    var details by remember{mutableStateOf<List<String>?>(null)}
    var waiting by remember{mutableStateOf(summary.policy=="wait")}
    var issue by remember{mutableStateOf<String?>(null)}
    val latest=worker?.messages?.collectAsState()?.value
    LaunchedEffect(summary,waiting){
        try{
            report=work.get(summary.id)
            if(report.active&&waiting)report=work.waitFor(summary.id)
        }catch(e:CancellationException){throw e}
        catch(e:Exception){issue=assignmentError(e)}
    }
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        val current=report
        Text(stageText(current),style=MaterialTheme.typography.titleMedium,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
        issue?.let{Text(it,color=MaterialTheme.colorScheme.error)}
        ProfileLabel(L.acp.assignWorker,(worker?.agentLabel?.value?:current.profile)+" · "+current.id)
        Text(policyText(current.policy))
        if(current.active){
            if(worker!=null)AcpTurnControls(worker)
            val progress=latest?.lastOrNull()
            if(progress!=null&&progress.content.isNotBlank())ProfileLabel(L.acp.branchUpdates,AcpContent.visible(progress.content.takeLast(4096)))
            ProfileRow{
                TextButton(onClick={waiting=!waiting}){Text(if(waiting)L.acp.assignDetach else L.acp.assignWait)}
                OutlinedButton(enabled=!busy,onClick={
                    confirm(L.acp.assignStopHint){work.interrupt(current.id)}
                }){Text(L.acp.assignInterrupt)}
            }
            if(current.stage=="waiting")OutlinedButton(enabled=!busy,onClick={
                confirm(L.acp.assignHold){report=work.partial(current.id)}
            }){Text(L.acp.assignPartial)}
        }
        if(current.pending+current.background>0)ProfileLabel(L.acp.assignActivity,
            L.acp.waitingForYou+" · "+current.pending+"\n"+L.acp.background+" · "+current.background)
        if(current.uncertain||current.partial)Text(L.acp.assignUnconfirmed,color=MaterialTheme.colorScheme.error)
        if(!current.active){
            ProfileLabel(L.acp.assignShow,AcpContent.visible(current.outcome))
            ProfileLabel(L.acp.assignReported,AcpContent.visible(current.text).ifBlank{L.acp.assignEmpty})
            if(current.truncated)Text(L.acp.assignTruncated)
            if(current.hasDetail)TextButton(enabled=!busy,onClick={
                if(details==null)act{details=work.detail(current.id)}else details=null
            }){Text(if(details==null)L.acp.assignDetails else L.acp.hideDetails)}
            details?.forEach{Text(AcpContent.visible(it))}
        }
        current.evidence.forEach{item->
            val source=when(item.source){"host"->L.acp.assignObserve;"worker"->L.acp.assignReported;else->L.acp.unknown}
            ProfileLabel(source+" · "+item.kind,AcpContent.visible(item.label+" · "+item.status))
        }
        if(current.ready)Button(enabled=!busy,onClick={send(listOf(current))}){Text(L.acp.assignShare)}
        if(!current.active && worker!=null)TextButton(enabled=!busy,onClick={
            confirm(L.acp.closeImpact){work.release(current.id)}
        }){Text(L.acp.endSession)}
    }
}
