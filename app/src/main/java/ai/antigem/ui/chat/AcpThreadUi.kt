package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.*
import ai.antigem.domain.model.MessageRole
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

private fun threadError(error:Exception)=when((error as? AcpFailure)?.reason){
    "exhausted"->L.acp.threadNoBudget
    "limit"->L.acp.threadTooLong
    "boundary"->L.acp.threadBlocked
    "review_required"->L.acp.threadReplayed
    "target_gone","account_changed"->L.acp.threadUnavailable
    else->L.acp.threadStale
}

@Composable internal fun AcpThreadButton(backend:AcpChatBackend){
    val controller by backend.thread.collectAsState()
    val thread=controller?:return
    val index by thread.index.collectAsState()
    val parties by thread.people.collectAsState()
    val primary by thread.primary.collectAsState()
    val open by thread.open.collectAsState()
    TextButton(onClick={thread.open.value=true},modifier=Modifier.testTag("acp-thread")){
        Text(L.acp.thread+" · "+index.people.size)
    }
    if(primary!=index.root)TextButton(onClick={thread.compose(primary)}){
        Text(L.acp.threadPrimary+" · "+index.people.firstOrNull{it.chat==primary}?.label.orEmpty())
    }
    parties.filterKeys{it!=index.root}.forEach{(id,session)->
        key(id){
            val active by session.isStreaming.collectAsState()
            val requests by session.alerts.collectAsState()
            val label by session.agentLabel.collectAsState()
            if(active||requests!=null)FilledTonalButton(onClick={thread.compose(id)},
                modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite}){
                Text(AcpContent.visible(label)+" · "+if(requests!=null)L.acp.waitingForYou else L.acp.working)
            }
        }
    }
    if(open)ThreadPanel(thread,index,parties)
}

@Composable private fun ThreadPanel(thread:AcpThread,index:AcpThreadIndex,parties:Map<String,AcpChatBackend>){
    val scope=rememberCoroutineScope()
    val candidate by thread.candidate.collectAsState()
    val input by thread.input.collectAsState()
    val primary by thread.primary.collectAsState()
    val lines by thread.lines.collectAsState()
    var plan by remember(input){mutableStateOf<AcpTransferPlan?>(null)}
    var issue by remember{mutableStateOf<String?>(null)}
    var busy by remember{mutableStateOf(false)}
    fun act(action:suspend ()->Unit){
        if(busy)return
        busy=true;issue=null
        scope.launch{
            try{action()}
            catch(e:CancellationException){throw e}
            catch(e:Exception){issue=threadError(e);plan=null}
            finally{busy=false}
        }
    }
    val person=index.people.firstOrNull{it.chat==input?.target}
    val receiver=parties[person?.chat]
    fun close(){
        if(!busy){thread.open.value=false;plan=null}
    }
    HistorySheet(L.acp.thread,busy,issue,::close){
        val next=candidate
        if(next!=null){
            val resident by next.currentConversation.collectAsState()
            val label by next.agentLabel.collectAsState()
            Text(L.acp.threadProfile)
            if(resident==null)TextButton(onClick=next::browse){Text(L.acp.profileChoice)}
            else{
                Text(AcpContent.visible(label))
                Button(enabled=!busy&&resident?.readOnly==false,onClick={act{thread.attach(next)}}){Text(L.acp.threadPin)}
            }
            TextButton(enabled=!busy,onClick=thread::discard){Text(L.common.cancel)}
            AcpLaunchDialog(next,select=next::selectConversation)
        }else if(person==null||receiver==null||thread.readOnly){
            Text(L.acp.threadIntro)
            Text(L.acp.threadBoundary,style=MaterialTheme.typography.bodySmall)
            if(thread.readOnly)Text(L.acp.threadUnavailable)
            LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
                items(index.people,key={it.chat}){member->
                    HorizontalDivider()
                    Text(AcpContent.visible(member.label),style=MaterialTheme.typography.titleMedium)
                    if(member.chat==index.root)Text(L.acp.threadOriginal)
                    if(!thread.readOnly&&member.chat==primary)Text(L.acp.threadPrimary)
                    ProfileLabel(L.acp.target,member.account+" · "+member.host+" · v"+member.dialect)
                    ProfileLabel(L.acp.workspace,AcpContent.visible(member.workspace))
                    if(member.chat in parties)ProfileRow{
                        Button(onClick={thread.compose(member.chat)},enabled=!busy){
                            Text(if(member.chat==index.root&&primary!=index.root)L.acp.threadReturn else L.acp.threadDirect)
                        }
                        if(member.chat==index.root&&primary!=index.root)TextButton(
                            onClick={act{thread.returnToOriginal()}},enabled=!busy){Text(L.acp.threadFresh)}
                    }
                }
            }
            if(!thread.readOnly)Button(enabled=!busy&&index.people.size<6,onClick={
                thread.create().browse()
            }){Text(L.acp.threadAdd)}
        }else key(input){
            var message by remember{mutableStateOf(
                if(input?.incoming==true)input?.text.orEmpty() else thread.draft(person.chat)
            )}
            var mode by remember{mutableStateOf(if(person.chat==index.root&&primary!=index.root)"missing" else "fresh")}
            var summary by remember{mutableStateOf("")}
            var selected by remember{mutableStateOf(emptySet<String>())}
            var switch by remember{mutableStateOf(person.chat==index.root&&primary!=index.root)}
            val active by receiver.isStreaming.collectAsState()
            val review=plan
            Text(AcpContent.visible(person.label)+" · v"+person.dialect,style=MaterialTheme.typography.titleMedium)
            if(review==null){
                if(person.chat!=index.root){
                    AcpTurnControls(receiver)
                    if(active)TextButton(onClick=receiver::stopStreaming){Text(L.common.stop)}
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    item{
                        ProfileField(L.acp.threadQuestion,message,"thread-question",6,64000){
                            if(!busy){
                                message=it
                                thread.edit(person.chat,it)
                            }
                        }
                        if(person.chat!=primary)FilterChip(switch,{switch=!switch},enabled=!busy,label={Text(L.acp.threadUsePrimary)})
                        Text(L.acp.threadTransfer,style=MaterialTheme.typography.titleSmall)
                        val choices=listOf("fresh" to L.acp.threadFresh,"missing" to L.acp.threadMissing,
                            "selected" to L.acp.threadSelected,"summary" to L.acp.threadSummary,"full" to L.acp.threadAll)
                        ProfileRow{choices.forEach{(k,v)->FilterChip(k==mode,{mode=k},enabled=!busy,label={Text(v)})}}
                        if(mode=="summary")ProfileField(L.acp.threadSummary,summary,lines=6,limit=32768){summary=it}
                        if(mode!="fresh")Text(L.acp.threadOmitted,style=MaterialTheme.typography.bodySmall)
                    }
                    if(mode=="selected")items(lines.filter{it.actor.chat!=person.chat&&it.eligible},key={it.position}){line->
                        val id=line.position
                        val name=if(line.message.role==MessageRole.USER)L.acp.user else line.actor.label
                        FilterChip(id in selected,{selected=if(id in selected)selected-id else selected+id},enabled=!busy,
                            label={Text(AcpContent.visible(name+" · "+line.message.content.take(320)))})
                    }
                }
            }else Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                ProfileLabel(L.acp.target,review.target.host+" · "+review.target.account)
                ProfileLabel(L.acp.workspace,AcpContent.visible(review.target.workspace))
                if(review.target.model.isNotEmpty())ProfileLabel(L.acp.modelLabel,AcpContent.visible(review.target.model))
                Text(L.acp.threadCost)
                if(review.becomePrimary)Text(L.acp.threadUsePrimary)
                if(review.omitted>0)Text(L.acp.threadOmitted+" · "+review.omitted)
                ProfileLabel(L.acp.threadReviewData,AcpContent.visible(review.outgoing))
            }
            ProfileRow{
                TextButton(enabled=!busy,onClick={issue=null;if(plan!=null)plan=null else thread.input.value=null}){
                    Text(if(review==null)L.acp.backToList else L.acp.editMore)
                }
                if(review==null)Button(enabled=!busy&&!active&&message.isNotBlank()&&(mode!="summary"||summary.isNotBlank())&&
                    (mode!="selected"||selected.isNotEmpty()),onClick={
                    act{plan=thread.prepare(person.chat,message,mode,selected,summary,switch)}
                }){Text(L.acp.threadReview)}
                else Button(enabled=!busy,onClick={act{thread.send(review)}}){Text(L.acp.threadSend)}
            }
        }
    }
}
