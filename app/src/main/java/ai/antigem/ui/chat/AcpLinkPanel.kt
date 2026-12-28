package ai.antigem.ui.chat

import ai.antigem.data.agent.acp.*
import ai.antigem.data.devicelink.*
import ai.antigem.i18n.L
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

private fun linkError(e:Exception,effect:Boolean=false):String{
    val reason=(e as? PairFailure)?.reason?:(e as? AcpFailure)?.reason
    return when(reason){
        "permission_denied","denied"->L.acp.linkDenied
        "identity_changed","stale"->L.acp.linkLost
        "unsupported_version","unsupported_capability"->L.acp.linkCompat
        "session_busy","conflict"->L.acp.linkBusy
        "expired"->L.acp.linkExpired
        "invalid_address","address_changed"->L.acp.linkPort
        "invalid_enrollment","identity_missing","identity_locked","identity_unavailable","already_known"->L.acp.linkPairFailed
        else->if(effect)L.acp.linkUnknown else L.acp.linkOffline
    }
}

@Composable internal fun AcpLinkPanel(backend:AcpChatBackend,allowLaunch:Boolean) {
    val scope=rememberCoroutineScope()
    val link=backend.link
    val active by link.active.collectAsState()
    val visible=hostWindowActive()
    var name by remember{mutableStateOf("")}
    var bind by remember{mutableStateOf("127.0.0.1:38491")}
    var tcp by remember{mutableStateOf(false)}
    var only by remember{mutableStateOf(!allowLaunch)}
    var launched by remember{mutableStateOf<Job?>(null)}
    var issue by remember{mutableStateOf<String?>(null)}
    fun stop(){
        launched?.cancel()
        launched=null
    }
    fun close(){stop();link.open.value=false}
    LaunchedEffect(visible){
        if(!visible&&launched!=null){stop();issue=L.acp.linkFocus}
    }
    DisposableEffect(link){onDispose{launched?.cancel()}}
    HistorySheet(L.acp.link,launched!=null&&active==null,issue,::close){
        val live=active
        if(live==null){
            val busy=launched!=null
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(L.acp.linkInfo)
                Text(L.acp.linkCredential,style=MaterialTheme.typography.bodySmall)
                Text(L.acp.linkPrivacy,style=MaterialTheme.typography.bodySmall)
                ProfileField(L.acp.linkName,name,"linkName",limit=64){if(!busy)name=it}
                ProfileField(L.acp.linkBind,bind,"linkAddress",limit=100){if(!busy)bind=it}
                Text(L.acp.linkPort,style=MaterialTheme.typography.bodySmall)
                FilterChip(tcp,{tcp=!tcp},enabled=!busy,label={Text(L.acp.linkTCP)})
                FilterChip(only,{only=!only},enabled=allowLaunch&&!busy,label={Text(L.acp.linkDirect)})
                val direct=if(only){Text(L.acp.linkLinkOnly);directAcpLink()}else null
                Button(enabled=!busy&&visible&&name.isNotBlank()&&bind.isNotBlank()&&(!only||direct!=null),
                    onClick={
                        issue=null
                        launched=scope.launch{
                            try{link.use(name.trim(),bind.trim(),tcp,direct){awaitCancellation()}}
                            catch(e:CancellationException){throw e}
                            catch(e:Exception){issue=linkError(e)}
                            finally{if(launched===currentCoroutineContext().job)launched=null}
                        }
                    },modifier=Modifier.testTag("linkStart")){Text(L.acp.linkGo)}
                if(busy)TextButton(onClick=::stop){Text(L.acp.linkQuit)}
            }
        }else key(live){
            LinkWorkspace(backend,live,allowLaunch,::close,::stop)
        }
    }
}

@Composable private fun ColumnScope.LinkWorkspace(
    backend:AcpChatBackend,live:AcpLinkConnection,allowLaunch:Boolean,close:()->Unit,stop:()->Unit
){
    val scope=rememberCoroutineScope()
    val pair=live.pairing
    val connections by pair.connections.collectAsState()
    val shared by live.shared.collectAsState()
    var peers by remember{mutableStateOf<List<PeerPin>>(emptyList())}
    var hostPeer by remember{mutableStateOf<PeerConnection?>(null)}
    var selected by remember{mutableStateOf<String?>(null)}
    var address by remember{mutableStateOf("")}
    var slot by remember{mutableStateOf("1")}
    var showingCode by remember{mutableStateOf<PairCode?>(null)}
    var input by remember{mutableStateOf("")}
    var review by remember{mutableStateOf<PairReview?>(null)}
    var busy by remember{mutableStateOf(false)}
    var issue by remember{mutableStateOf<String?>(null)}
    var peerChat by remember{mutableStateOf<AcpLinkedChat?>(null)}
    var revoke by remember{mutableStateOf<PeerPin?>(null)}
    fun act(work:suspend ()->Unit){
        if(busy)return
        busy=true;issue=null
        scope.launch{
            try{work()}
            catch(e:CancellationException){throw e}
            catch(e:Exception){issue=linkError(e)}
            finally{busy=false}
        }
    }
    suspend fun refresh(){peers=pair.peers();pair.refreshConnections()}
    LaunchedEffect(pair){act{refresh()}}
    val pin=peers.singleOrNull{it.id==selected}
    val channel=connections[selected]
    val prompt=review
    val permissions=hostPeer
    val chat=peerChat
    issue?.let{Text(it,color=MaterialTheme.colorScheme.error)}
    if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
    if(prompt!=null){
        PairingReview(prompt,confirm={choice->act{
            showingCode=pair.confirm(choice);input="";review=null;refresh()
        }},cancel={act{pair.cancel();review=null;showingCode=null;input=""}})
        return
    }
    if(permissions!=null){
        TextButton(onClick={hostPeer=null}){Text(L.acp.backToList)}
        if(channel==permissions&&pin!=null)HostPermissionsPage(pair.permissions,pin,channel)
        else Text(L.acp.linkLost)
        return
    }
    if(chat!=null){
        TextButton(onClick={peerChat=null}){Text(L.acp.backToList)}
        if(channel!=chat.channel)Text(L.acp.linkLost)
        else LinkConversation(chat,allowLaunch){text->
            close()
            backend.link.excerpt.value=text
            backend.browse()
        }
        return
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        ProfileLabel(L.acp.linkReady,live.address)
        Text(L.acp.linkConnectHint,style=MaterialTheme.typography.bodySmall)
        ProfileRow {
            OutlinedButton(enabled=!busy,onClick={act{showingCode=pair.invite()}}){Text(L.acp.linkPair)}
            TextButton(enabled=!busy,onClick={act{refresh()}}){Text(L.acp.refresh)}
            TextButton(onClick=stop){Text(L.acp.linkQuit)}
        }
        showingCode?.let{code->
            var expired by remember(code){mutableStateOf(false)}
            LaunchedEffect(code){
                delay((code.until*1000-System.currentTimeMillis()).coerceIn(0,120000))
                expired=true
            }
            if(!expired){
                Text(L.acp.linkReturnCode)
                PairingCodeView(code)
                SelectionContainer{Text(code.text,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
            }else Text(L.deviceLink.expired)
            TextButton(onClick={act{pair.cancel();showingCode=null;input=""}}){Text(L.deviceLink.deny)}
        }
        ProfileField(L.acp.linkPairText,input,"linkCode",3,1536){if(!busy)input=it}
        ProfileRow{
            Button(enabled=!busy&&input.isNotBlank(),onClick={act{review=pair.review(input.trim())}}){Text(L.acp.linkReview)}
            TextButton(enabled=!busy&&input.isNotBlank(),onClick={
                act{pair.complete(input.trim());showingCode=null;input="";refresh()}
            }){Text(L.acp.linkComplete)}
        }
        HorizontalDivider()
        Text(L.acp.linkChoose,style=MaterialTheme.typography.titleMedium)
        if(peers.isEmpty())Text(L.acp.linkEmpty)
        for(item in peers.take(64)){
            FilterChip(item.id==selected,{selected=item.id;address="";slot="1";issue=null},
                label={Text(AcpContent.visible(item.alias)+" · "+item.id.take(10))},enabled=!busy&&item.guest==0L)
        }
        if(pin!=null){
            ProfileLabel(L.acp.linkDevice,pin.id.chunked(8).joinToString(" "))
            if(channel==null){
                ProfileField(L.acp.linkAddress,address,limit=100){if(!busy)address=it}
                Button(enabled=!busy&&address.isNotBlank(),onClick={act{pair.connect(pin,address.trim());refresh()}}){
                    Text(L.acp.linkConnect)
                }
            }else{
                Text(channel.transport+" · "+channel.generation.take(8))
                ProfileField(L.acp.linkSlot,slot,limit=1){if(!busy)slot=it}
                Text(L.acp.linkSlotHelp,style=MaterialTheme.typography.bodySmall)
                val number=slot.toIntOrNull()
                ProfileRow{
                    Button(enabled=!busy&&number in 1..6,onClick={act{peerChat=live.linked(channel,requireNotNull(number))}}){
                        Text(L.acp.linkActive)
                    }
                    OutlinedButton(enabled=!busy,onClick={act{pair.disconnect(channel);refresh()}}){Text(L.acp.linkStopPeer)}
                }
                if(live.canHost && number!=null&&number in 1..6){
                    HorizontalDivider()
                    if(shared!=null){
                        Text(L.acp.linkShared)
                        ProfileLabel(L.acp.linkSlot,shared.toString())
                        Text(L.acp.linkHostReview)
                        Button(onClick={hostPeer=channel}){Text(L.acp.linkReviewHost)}
                        OutlinedButton(enabled=!busy,onClick={act{live.withdraw()}}){Text(L.acp.linkWithdraw)}
                    }else LinkSharing(backend,live,number,busy,::act)
                }
            }
            TextButton(enabled=!busy,onClick={revoke=pin}){Text(L.acp.linkRevokePeer)}
        }
    }
    revoke?.let{peer->
        AlertDialog(onDismissRequest={revoke=null},title={Text(L.acp.linkRevokePeer)},text={
            Text(L.acp.linkForgetWarn+"\n"+peer.id.chunked(8).joinToString(" "))
        },confirmButton={Button(onClick={revoke=null;act{pair.edit(peer,PeerEdit.REVOKE);selected=null;refresh()}}){
            Text(L.acp.linkRevokePeer)
        }},dismissButton={TextButton(onClick={revoke=null}){Text(L.common.cancel)}})
    }
}

@Composable private fun LinkSharing(
    backend:AcpChatBackend,live:AcpLinkConnection,slot:Int,busy:Boolean,act:(suspend()->Unit)->Unit,
){
    val current by backend.currentConversation.collectAsState()
    val choices by backend.alerts.collectAsState()
    val streaming by backend.isStreaming.collectAsState()
    var read by remember(slot){mutableStateOf(false)}
    var write by remember(slot){mutableStateOf(false)}
    var stop by remember(slot){mutableStateOf(false)}
    var ticket by remember(slot){mutableStateOf("")}
    var handoff by remember(slot){mutableStateOf("")}
    val label by backend.agentLabel.collectAsState()
    val options=choices?.pending.orEmpty().filter{it.kind=="permission"&&it.session==choices?.root}
    Text(L.acp.linkShare,style=MaterialTheme.typography.titleMedium)
    ProfileLabel(L.acp.target,AcpContent.visible(label)+" · "+current?.id.orEmpty())
    Text(L.acp.linkHostHint)
    Text(L.acp.linkWarning,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
    FilterChip(read,{read=!read},enabled=!busy,label={Text(L.acp.linkReader)})
    FilterChip(write,{write=!write},enabled=!busy,label={Text(L.acp.linkWriter)})
    if(streaming)FilterChip(stop,{stop=!stop},enabled=!busy,label={Text(L.acp.linkStop)})
    if(options.isNotEmpty())Text(L.acp.linkApproval)
    options.forEach{option->
        FilterChip(ticket==option.ticket,{ticket=if(ticket==option.ticket)"" else option.ticket},enabled=!busy,
            label={Text(AcpContent.visible(option.title))})
        if(ticket==option.ticket)option.subject?.let{ProfileLabel(L.acp.reportedAction,AcpContent.visible(it.pretty()))}
    }
    ProfileField(L.acp.linkExport,handoff,lines=6,limit=2048){if(!busy)handoff=it}
    val approval=ticket.takeIf{key->options.any{it.ticket==key}}.orEmpty()
    Button(enabled=!busy&&(read||write||stop&&streaming||approval.isNotBlank()||handoff.isNotBlank()),onClick={
        act{live.share(slot,read,write,streaming&&stop,approval,handoff)}
    }){Text(L.acp.linkShare)}
}

@Composable private fun ColumnScope.LinkConversation(chat:AcpLinkedChat,local:Boolean,transfer:(String)->Unit){
    val scope=rememberCoroutineScope()
    val rows by chat.rows.collectAsState()
    val gap by chat.gap.collectAsState()
    val live by chat.running.collectAsState()
    var message by remember(chat){mutableStateOf("")}
    var status by remember(chat){mutableStateOf<String?>(null)}
    var issue by remember(chat){mutableStateOf<String?>(null)}
    var busy by remember(chat){mutableStateOf(false)}
    var offer by remember(chat){mutableStateOf<AcpLinkOffer?>(null)}
    var handoff by remember(chat){mutableStateOf("")}
    var follow by remember(chat){mutableStateOf(false)}
    fun act(effect:Boolean=false,job:suspend ()->Unit){
        if(busy)return
        busy=true;issue=null;status=null
        scope.launch{
            try{job()}
            catch(e:CancellationException){throw e}
            catch(e:Exception){issue=linkError(e,effect);follow=false}
            finally{busy=false}
        }
    }
    fun accept(grant:AcpLinkOffer,choice:String=""){
        offer=null
        act(true){
            val response=grant.perform(choice,message)
            if(grant.op==LinkedAcpOp.HANDOFF){
                handoff=response.text("excerpt")
            }else{
                if(response.field("accepted")!="true")throw PairFailure("unconfirmed")
                status=L.acp.linkSent
                if(grant.op==LinkedAcpOp.SEND)message=""
            }
        }
    }
    DisposableEffect(chat){onDispose{offer?.clear()}}
    LaunchedEffect(chat,follow){
        while(follow&&isActive){
            delay(1500)
            if(!busy&&offer==null)act{chat.refresh()}
        }
    }
    Text(chat.channel.peer.chunked(8).joinToString(" ")+" · "+chat.slot,style=MaterialTheme.typography.labelMedium)
    issue?.let{Text(it,color=MaterialTheme.colorScheme.error,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})}
    status?.let{Text(it,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})}
    if(gap)Text(L.acp.linkSnapshot,style=MaterialTheme.typography.bodySmall)
    ProfileRow{
        OutlinedButton(enabled=!busy,onClick={act{chat.refresh()}}){Text(L.acp.linkRead)}
        FilterChip(follow,{follow=!follow},label={Text(L.acp.linkLive)})
        TextButton(enabled=!busy,onClick={act{offer=chat.offer(LinkedAcpOp.DECIDE)}}){Text(L.acp.linkApprove)}
        TextButton(enabled=!busy,onClick={act{offer=chat.offer(LinkedAcpOp.STOP)}}){Text(L.acp.linkCancel)}
        TextButton(enabled=!busy,onClick={act{offer=chat.offer(LinkedAcpOp.HANDOFF)}}){Text(L.acp.linkHandoff)}
    }
    if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
    LazyColumn(Modifier.fillMaxWidth().weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
        if(rows.isEmpty())item{Text(L.acp.linkUnread)}
        items(rows,key={it.id}){row->
            ProfileLabel(if(row.role=="user")L.acp.linkUser else L.acp.linkAgent,AcpContent.visible(row.text))
        }
        if(live)item{Text(L.acp.working)}
    }
    ProfileField(L.acp.linkData,message,lines=4,limit=8192){if(!busy&&offer==null)message=it}
    Button(enabled=!busy&&message.isNotBlank(),onClick={act{offer=chat.offer(LinkedAcpOp.SEND)}}){Text(L.acp.linkSend)}
    offer?.let{action->
        fun dismiss(){action.clear();offer=null}
        AlertDialog(onDismissRequest=::dismiss,title={Text(L.acp.linkConfirmTitle)},text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                ProfileLabel(L.acp.target,chat.channel.peer+" · "+action.slot+" · v"+action.dialect)
                Text(L.acp.linkOnce)
                when(action.op){
                    LinkedAcpOp.SEND->{Text(L.acp.linkModelCost);ProfileLabel(L.acp.linkSubmit,AcpFileDiff.visible(message))}
                    LinkedAcpOp.STOP->Text(L.acp.linkCancel)
                    LinkedAcpOp.HANDOFF->Text(L.acp.linkTransferHelp)
                    LinkedAcpOp.DECIDE->{
                        val request=action.request
                        ProfileLabel(L.acp.reportedAction,AcpContent.visible(request.field("title")))
                        ProfileLabel(L.acp.toolDetails,AcpContent.visible(request.obj("subject").pretty()))
                        request.list("options").forEach{raw->
                            val choice=raw.jsonObject
                            val permit=choice.field("kind")=="allow_once"
                            if(permit||choice.field("kind")=="reject_once")OutlinedButton(onClick={accept(action,choice.text("optionId"))}){
                                Text((if(permit)L.acp.allowOnce else L.acp.denyOnce)+" · "+AcpContent.visible(choice.field("name")))
                            }
                        }
                    }
                    else->Unit
                }
            }
        },confirmButton={if(action.op!=LinkedAcpOp.DECIDE)Button(onClick={accept(action)}){Text(L.acp.confirmAction)}},
            dismissButton={TextButton(onClick=::dismiss){Text(L.common.cancel)}})
    }
    if(handoff.isNotEmpty())AlertDialog(onDismissRequest={handoff=""},title={Text(L.acp.linkTransfer)},text={
        Column(Modifier.verticalScroll(rememberScrollState())){
            Text(L.acp.linkTransferHelp)
            SelectionContainer{Text(AcpContent.visible(handoff))}
        }
    },confirmButton={if(local)Button(onClick={transfer(handoff)}){Text(L.acp.linkLocalCopy)}},
        dismissButton={TextButton(onClick={handoff=""}){Text(L.common.cancel)}})
}
