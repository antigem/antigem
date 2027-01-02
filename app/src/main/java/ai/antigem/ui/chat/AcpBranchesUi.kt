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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

private fun phaseLabel(state:String)=when(state){
    "idle"->L.acp.branchIdle
    "running"->L.acp.branchRunning
    "requires_action"->L.acp.waitingForYou
    else->L.acp.branchUnknown
}
@Composable internal fun AcpBranchesButton(backend:AcpChatBackend) {
    val activity by backend.activity.collectAsState()
    val requests by backend.decisions.collectAsState()
    val tree=activity.branches
    val actions=requests?.children
    var saved by remember(tree.root){mutableStateOf(false)}
    val live=actions?.open?.collectAsState()?.value==true
    if(!tree.visible&&actions?.enabled!=true)return
    AcpLinkRow(Icons.Outlined.AccountTree, L.acp.branches + " · " + tree.nodes.size) {
        if (actions != null) actions.open.value = true else saved = true
    }
    if(saved||live)BranchPanel(tree,requests){actions?.open?.value=false;saved=false}
}

@Composable private fun BranchPanel(tree:AcpBranches,requests:AcpDecisions?,close:()->Unit) {
    val scope=rememberCoroutineScope()
    val actions=requests?.children
    val controls=actions?.controls?.collectAsState()?.value
    val inbox=requests?.inbox?.collectAsState()?.value
    var active by remember{mutableStateOf<String?>(null)}
    var stop by remember{mutableStateOf<Pair<String,String>?>(null)}
    var busy by remember{mutableStateOf(false)}
    var issue by remember{mutableStateOf<String?>(null)}
    fun load(cancel:Pair<String,String>?=null){
        if(actions==null||busy)return
        busy=true;issue=null
        scope.launch{
            try{
                if(cancel==null)actions.fetch() else actions.fetch(cancel.first,cancel.second)
            }catch(e:CancellationException){throw e}
            catch(_:Exception){issue=L.acp.branchLate}
            finally{busy=false}
        }
    }
    LaunchedEffect(actions,tree.revision,tree.stale){
        if(actions!=null&&!tree.stale)load()
    }
    fun label(id:String)=AcpContent.visible(tree.nodes[id]?.title?.ifBlank{id}?:id)
    HistorySheet(L.acp.branches,busy,issue,close){
        Text(L.acp.branchHelp,style=MaterialTheme.typography.bodySmall)
        if(tree.stale||requests==null)Text(L.acp.branchStale)
        if(tree.missing || controls?.missing==true)Text(L.acp.branchNotice,color=MaterialTheme.colorScheme.error)
        if(tree.truncated)Text(L.acp.branchOmitted,color=MaterialTheme.colorScheme.error)
        if(actions!=null)ProfileRow{
            TextButton(enabled=!busy,onClick={load()}){Text(L.acp.branchControl)}
            if(controls!=null&&controls.followup.isNotBlank())TextButton(enabled=!busy,onClick={
                stop=controls.root to controls.followup
            }){Text(L.acp.branchStopParent)}
            requests.jobs.let{jobs-> if(jobs.preview)TextButton(onClick={close();jobs.open.value=true}){Text(L.acp.jobs)} }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
            if(tree.nodes.isEmpty())item{Text(L.acp.branchEmpty)}
            items(tree.nodes.values.toList(),key={it.id}){child->
                val authority=controls?.children?.find{it.id==child.id&&it.parent==child.parent}
                val stale=tree.stale||child.historical||authority?.stale==true
                val state=if(stale)"unknown" else child.phase
                val decisions=inbox?.pending.orEmpty().filter{it.session==child.id}
                val expanded=child.id==active
                HorizontalDivider()
                Column(Modifier.padding(start=(tree.depth(child).coerceAtMost(5)*12).dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    TextButton(onClick={active=if(expanded)null else child.id},modifier=Modifier.testTag("branch-"+child.id)){
                        Column{
                            Text(label(child.id),style=MaterialTheme.typography.titleMedium)
                            Text(phaseLabel(state)+" · "+L.acp.toolCount+" "+child.tools.size,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
                        }
                    }
                    if(decisions.isNotEmpty())FilledTonalButton(onClick={
                        requests?.selected?.value=decisions.first().ticket
                        close()
                        requests?.open?.value=true
                    }){Text(L.acp.waitingForYou+" · "+decisions.size)}
                    if(expanded){
                        ProfileLabel(L.acp.childSession,AcpContent.visible(child.id))
                        ProfileLabel(L.acp.branchChild,label(child.parent))
                        if(child.description.isNotBlank())ProfileLabel(L.acp.branchTitle,AcpContent.visible(child.description))
                        Text(L.acp.branchReadOnly,style=MaterialTheme.typography.bodySmall)
                        if(stale)Text(L.acp.branchHistory)
                        if(child.reason.isNotBlank())Text(AcpContent.visible(child.reason))
                        if(child.cwd.isNotBlank()||child.directories!=null)ProfileLabel(L.acp.branchScope,
                            AcpContent.visible((listOf(child.cwd)+child.directories.orEmpty()).joinToString("\n")))
                        if(child.configuration.isNotBlank())ProfileLabel(L.acp.controls,child.configuration)
                        if(authority!=null&&!stale && !busy){
                            if(authority.pending)Text(L.acp.branchStopping)
                            else if(authority.review.isNotBlank())OutlinedButton(onClick={stop=child.id to authority.review}){
                                Text(L.acp.branchStop)
                            }
                        }
                        if(child.plan.isNotEmpty())ProfileLabel(L.acp.plans,child.plan)
                        if(child.usage.isNotEmpty()){
                            ProfileLabel(L.acp.usage,child.usage)
                            Text(L.acp.branchCosts,style=MaterialTheme.typography.bodySmall)
                        }
                        child.tools.forEach{(id,tool)->
                            val status=if(state=="unknown"&&tool.status in listOf("pending","in_progress","paused"))L.acp.branchUnknown else tool.status
                            ProfileLabel(L.acp.branchTools,AcpContent.visible(tool.name.ifBlank{id}+" · "+status))
                            if(tool.output.isNotBlank())ProfileLabel(L.acp.toolOutput,tool.output)
                            if(tool.links.isNotEmpty())ProfileLabel(L.acp.branchLink,tool.links.joinToString { label(it) })
                        }
                        child.terminals.forEach{(id,tail)->ProfileLabel(L.acp.displayTerminal+" · "+AcpContent.visible(id),tail)}
                        child.messages.values.forEach{ProfileLabel(L.acp.branchOutput,it)}
                    }
                }
            }
            if(tree.messages.isNotEmpty())item{Text(L.acp.branchMessages,style=MaterialTheme.typography.titleMedium)}
            items(tree.messages){msg->
                val from=if(msg.sender.isEmpty())L.acp.branchSender else label(msg.sender)
                val to=if(msg.recipient.isEmpty())L.acp.branchRecipient else label(msg.recipient)
                ProfileLabel("$from → $to",msg.content)
                Text(L.acp.branchOwner+" · "+label(msg.session),style=MaterialTheme.typography.labelSmall)
            }
        }
    }
    stop?.let{choice->
        AlertDialog(onDismissRequest={stop=null},title={Text(label(choice.first))},
            text={Text(if(choice.first==tree.root)L.acp.branchCancelParentHint else L.acp.branchStopHint)},
            confirmButton={Button(onClick={stop=null;load(choice)}){Text(L.acp.confirmAction)}},
            dismissButton={TextButton(onClick={stop=null}){Text(L.common.cancel)}})
    }
}
