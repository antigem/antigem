package ai.antigem.ui.chat

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*

import ai.antigem.data.agent.acp.*
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

private fun callerName(kind:AcpCaller)=when(kind){
    AcpCaller.TEAMS->L.acp.callerTeams
    AcpCaller.JARVIS->L.acp.callerJarvis
    AcpCaller.COORDINATOR->L.acp.callerCoordinator
    AcpCaller.AGENT_MCP->L.acp.callerAgent
}

@Composable internal fun AcpApplicationButton(service:AcpIntegrations, close: () -> Unit) {
    val available by service.current.collectAsState()
    if(available==null||service.installed.isEmpty())return
    val active by service.active.collectAsState()
    val pending=active.count{it.stage.collectAsState().value in setOf(AcpCallStage.REVIEW,AcpCallStage.SELECTING,AcpCallStage.RUNNING)}
    AcpLinkRow(Icons.Outlined.Apps, L.acp.callerTitle + if (pending > 0) " · $pending" else "",
        Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        close()
        service.panel.value = true
    }
}

@Composable internal fun AcpApplicationPanel(service:AcpIntegrations) {
    val route by service.current.collectAsState()
    val target=route?:return
    val open by service.panel.collectAsState()
    if(!open)return
    val active by service.active.collectAsState()
    val selected by service.selected.collectAsState()
    val allowed by service.allowed.collectAsState()
    val scope=rememberCoroutineScope()
    var issue by remember{mutableStateOf<String?>(null)}
    var busy by remember{mutableStateOf(false)}
    var withdraw by remember{mutableStateOf<AcpCaller?>(null)}
    val current=selected
    fun act(block:suspend()->Unit){
        if(busy)return
        issue=null;busy=true
        scope.launch{
            try{block()}catch(e:CancellationException){throw e}
            catch(_:Exception){issue=L.acp.callerUnavailable}
            finally{busy=false}
        }
    }
    fun dismiss(){if(!busy){service.selected.value=null;service.panel.value=false}}
    HistorySheet(L.acp.callerTitle,busy,issue,::dismiss){
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            ProfileLabel(L.acp.target,AcpContent.visible(target.label+" · "+target.host+" · "+target.account))
            ProfileLabel(L.acp.callerProject,AcpContent.visible(target.project))
            if(current==null){
                Text(L.acp.callerIntro)
                for(kind in service.installed){
                    Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                        Text(callerName(kind),Modifier.weight(1f))
                        Switch(kind in allowed,{
                            if(it)act{service.enable(kind,true)} else withdraw=kind
                        },enabled=!busy,modifier=Modifier.testTag("allow-"+kind.name).semantics{stateDescription=kind.name})
                    }
                }
                val unread by service.unread.collectAsState()
                val inspected by service.inspected.collectAsState()
                if(allowed.isNotEmpty())TextButton(enabled=!busy,onClick={act{service.listUnread()}}){
                    Text(L.acp.callerRecover)
                }
                unread.forEach { lookup ->
                    OutlinedButton(enabled=!busy,onClick={act{service.inspect(lookup,lookup.caller,lookup.owner)}}){
                        Text(callerName(lookup.caller)+" · "+AcpContent.visible(lookup.owner)+" · "+lookup.assignment.takeLast(8))
                    }
                    inspected?.takeIf { it.first==lookup }?.second?.let { report ->
                        Text(if(report.active)L.acp.working else AcpContent.visible(report.outcome))
                        if(report.partial||report.uncertain||report.truncated)Text(L.acp.callerStale)
                        Text(AcpContent.visible(report.text))
                        if(!report.active)TextButton(enabled=!busy,onClick={act{
                            service.inspect(lookup,lookup.caller,lookup.owner,ack=true)
                        }}){Text(L.acp.callerRead)}
                    }
                }
                HorizontalDivider()
                Text(L.acp.callerCount,style=MaterialTheme.typography.titleMedium)
                active.forEach{call->
                    val status by call.stage.collectAsState()
                    OutlinedButton(onClick={service.selected.value=call}){
                        Text(callerName(call.input.caller)+" · "+AcpContent.visible(call.input.owner)+" · "+
                            when(status){
                                AcpCallStage.COMPLETE->L.acp.callerSent
                                AcpCallStage.STOPPED->L.acp.callerRejected
                                AcpCallStage.RUNNING->L.acp.working
                                else->L.acp.callerPending
                            })
                    }
                }
            }else key(current){
                val status by current.stage.collectAsState()
                val candidate by current.work.candidate.collectAsState()
                val workers by current.work.workers.collectAsState()
                val item=current.input
                TextButton(onClick={service.selected.value=null}){Text(L.acp.backToList)}
                Text(L.acp.callerScope)
                ProfileLabel(L.acp.callerOwner,callerName(item.caller)+" · "+AcpContent.visible(item.owner))
                ProfileLabel(L.acp.assignTask,AcpContent.visible(item.task))
                if(item.context.isNotBlank())ProfileLabel(L.acp.assignContext,AcpContent.visible(item.context))
                if(item.criteria.isNotBlank())ProfileLabel(L.acp.assignCriteria,AcpContent.visible(item.criteria))
                val child=candidate
                val session=child?.currentConversation?.collectAsState()?.value
                var preview by remember{mutableStateOf<AcpAssignmentPlan?>(null)}
                when(status){
                    AcpCallStage.SELECTING,AcpCallStage.REVIEW->{
                        if(child==null||session==null)Button(enabled=!busy,onClick={
                            act{(child?:service.choose(current)).browse()}
                        }){Text(L.acp.callerReview)}
                        else{
                            ProfileLabel(L.acp.assignWorker,child.agentLabel.collectAsState().value)
                            val plan=preview
                            if(plan==null)Button(enabled=!busy,onClick={act{preview=service.review(current)}}){Text(L.acp.assignReview)}
                            else{
                                ProfileLabel(L.acp.target,plan.account+" · "+plan.host+" · "+AcpContent.visible(plan.workspace))
                                ProfileLabel(L.acp.threadReviewData,AcpContent.visible(plan.prompt))
                                Text(L.acp.callerQuotas)
                                Button(enabled=!busy,onClick={act{service.approve(current,plan)}}){Text(L.acp.callerConsent)}
                            }
                            TextButton(onClick={preview=null;act{service.choose(current).browse()}}){Text(L.acp.profileChoice)}
                        }
                        TextButton(enabled=!busy,onClick={service.decline(current)}){Text(L.acp.decline)}
                    }
                    AcpCallStage.RUNNING->{
                        Text(L.acp.working)
                        workers.values.firstOrNull()?.let{worker->
                            AcpTurnControls(worker)
                            val messages by worker.messages.collectAsState()
                            messages.lastOrNull()?.let{ProfileLabel(L.acp.branchUpdates,AcpContent.visible(it.content.takeLast(4096)))}
                        }
                        OutlinedButton(onClick={service.decline(current)}){Text(L.acp.assignInterrupt)}
                    }
                    AcpCallStage.REPORT ->Text(L.acp.assignReady)
                    AcpCallStage.COMPLETE ->Text(L.acp.callerSent)
                    AcpCallStage.STOPPED ->Text(L.acp.callerRejected)
                }
                child?.let{AcpLaunchDialog(it,select=it::selectConversation)}
            }
        }
    }
    withdraw?.let{kind->
        AlertDialog(onDismissRequest={withdraw=null},title={Text(callerName(kind))},text={Text(L.acp.callerStop)},
            confirmButton={TextButton(onClick={service.enable(kind,false);withdraw=null}){Text(L.acp.callerDeny)}},
            dismissButton={TextButton(onClick={withdraw=null}){Text(L.common.cancel)}})
    }
}
