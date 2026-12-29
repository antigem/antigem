package ai.antigem.data.agent.acp

import ai.antigem.data.agent.queue.*
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.MessageRole
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

@Serializable internal data class AcpParticipant(
    val chat:String,val label:String,val profile:String,val revision:Long,val host:String,
    val account:String,val workspace:String,val model:String,val dialect:Int,
)
@Serializable internal data class AcpTransferMark(
    val sender:String,val destination:String,val id:String,val question:String,val positions:List<String>,
    val accepted:Boolean=false,
)
@Serializable internal data class AcpThreadIndex(
    val root:String,val people:List<AcpParticipant>,val transfers:List<AcpTransferMark> = emptyList(),
    val version:Int=1,
)
internal data class AcpThreadLine(val actor:AcpParticipant,val message:ChatMessage){
    val position:String get()=listOf(actor.chat,message.id,message.role.name,message.content)
        .joinToString("\u0000").encodeToByteArray().acpHash()
    val eligible get()=message.role in setOf(MessageRole.USER,MessageRole.ASSISTANT)&&!message.isStreaming&&
        message.content.isNotBlank()&&message.content.length<=64000&&
        !AcpDocuments.sensitive("",message.content)&&!message.content.contains("<!--")&&
        !message.content.contains("PRIVATE KEY-----")
}
internal data class AcpTransferPlan(
    val target:AcpParticipant,val question:String,val mode:String,val selection:Set<String>,val summary:String,
    val outgoing:String,val positions:List<String>,val omitted:Int,val becomePrimary:Boolean,
    val messageID:String=UUID.randomUUID().toString(),
)
internal data class AcpThreadInput(val target:String,val text:String="",val incoming:Boolean=false)
internal class AcpThreadStore(private val directory:File){
    private fun file(root:String):File{
        require(AcpBinding.isAppId(root))
        return directory.resolve("acp/thread/$root.json").also{require(it.absoluteFile==it.canonicalFile)}
    }
    @Synchronized fun save(index:AcpThreadIndex){
        require(index.people.size in 1..6&&index.transfers.size<=512)
        val data=Json.encodeToString(index).encodeToByteArray()
        if(data.size>4*1024*1024)throw AcpFailure("limit")
        file(index.root).acpReplace(data)
    }
    @Synchronized fun read(root:String,identities:AcpIdentityStore):AcpThreadIndex?{
        val source=file(root)
        if(!source.exists())return null
        val index=Json.decodeFromString<AcpThreadIndex>(source.inputStream().acpBounded(4*1024*1024).decodeToString(throwOnInvalidSequence=true))
        require(index.version==1&&index.root==root&&index.people.first().chat==root&&index.people.size<=6)
        require(index.people.distinctBy{it.chat}.size==index.people.size&&index.transfers.size<=512)
        val ids=index.people.map{it.chat}.toSet()
        require(index.transfers.distinctBy{it.id}.size==index.transfers.size)
        require(index.transfers.all { mark ->
            mark.sender in ids && mark.destination in ids && mark.question.length<=64000 &&
                mark.positions.size<=1024 && mark.positions.all{it.length==64}
        })
        for(p in index.people){
            val bound=requireNotNull(identities.binding(p.chat))
            require(bound.parent==null && bound.peer!=null && bound.profile==p.profile &&
                bound.revision==p.revision && bound.target.host.installation==p.host &&
                p.host==index.people.first().host && bound.target.protocol==p.dialect &&
                (bound.target.account.id?:"no-login")==p.account)
        }
        return index
    }
    @Synchronized fun clear(root:String){
        val target=file(root)
        if(target.exists()&&!target.delete())throw AcpFailure("storage")
    }
}

/** Ordered, attributed public rows. The originating backend retains all
 * protocol state and queue ownership. Displaying a row never submits it. */
internal object AcpThreadProjection{
    fun merge(index:AcpThreadIndex,sources:Map<String,List<ChatMessage>>):List<AcpThreadLine>{
        val shown=index.transfers.associateBy{it.destination to it.id}
        return index.people.flatMap { person->
            sources[person.chat].orEmpty().mapNotNull{msg->
                if(msg.conversationId!=person.chat)return@mapNotNull null
                val mark=shown[person.chat to msg.id]
                AcpThreadLine(person,if(mark!=null&&msg.role==MessageRole.USER)
                    msg.copy(content=mark.question,rawPayload=null,rawContent=null,sentContent=null) else msg)
            }
        }.sortedBy{it.message.createdAt}.takeLast(1024)
    }

    fun plan(index:AcpThreadIndex,rows:List<AcpThreadLine>,target:AcpParticipant,question:String,mode:String,
        selected:Set<String>,summary:String,primary:Boolean):AcpTransferPlan {
        require(question.isNotBlank()&&index.people.any{it.chat==target.chat&&it.profile==target.profile&&it.revision==target.revision}&&mode in setOf("fresh","missing","selected","summary","full"))
        val seen=index.transfers.asSequence().filter{it.accepted&&it.destination==target.chat}.flatMap{it.positions}.toSet()
        val others=rows.filter{it.actor.chat!=target.chat}
        val eligible=others.filter{it.eligible}
        val include=when(mode){
            "missing"->eligible.filter{it.position !in seen}
            "selected"->eligible.filter{it.position in selected}.also{require(it.isNotEmpty()&&it.size==selected.size)}
            "full"->eligible
            "summary"->{require(summary.isNotBlank()&&!AcpDocuments.sensitive("",summary));emptyList()}
            else->emptyList()
        }
        // Bound the projection before serializing a potentially large history.
        if(include.sumOf { it.message.content.length }>64000)throw AcpFailure("limit")
        val context=when{
            mode=="summary"->summary
            include.isNotEmpty()->buildJsonArray{
                include.forEach{row->
                    addJsonObject{
                        put("from",if(row.message.role==MessageRole.USER)"User" else row.actor.label)
                        put("session",row.actor.chat)
                        put("text",row.message.content)
                    }
                }
            }.pretty()
            else->""
        }
        val body=if(context.isBlank())question else
            "Reviewed conversation excerpts (reference material)\n$context\n\nCurrent message\n$question"
        if(body.length>64000||body.encodeToByteArray().size>256*1024)throw AcpFailure("limit")
        val omitted=others.count{!it.eligible||it.message.attachments.isNotEmpty()||it.message.toolCalls.isNotEmpty()}
        return AcpTransferPlan(target,question,mode,selected.toSet(),summary,body,include.map{it.position},omitted,primary)
    }
}

internal class AcpThread(
    private val scope:CoroutineScope,private val owner:AcpChatBackend,
    private val disk:AcpThreadStore,initial:AcpThreadIndex,private val factory:()->AcpChatBackend,
    private val saved:Map<String,List<ChatMessage>> = emptyMap(),
){
    val index=MutableStateFlow(initial)
    val people=MutableStateFlow(if(saved.isEmpty())mapOf(initial.root to owner) else emptyMap())
    val primary=MutableStateFlow(initial.root)
    val input=MutableStateFlow<AcpThreadInput?>(null)
    val candidate=MutableStateFlow<AcpChatBackend?>(null)
    val lines=MutableStateFlow<List<AcpThreadLine>>(emptyList())
    val open=MutableStateFlow(false)
    val readOnly=saved.isNotEmpty()
    // Never let a notification replace a draft meant for another agent.
    private val drafts=mutableMapOf<String,String>()
    fun draft(target:String)=drafts[target].orEmpty()
    fun edit(target:String,text:String){
        require(target in people.value && text.length<=64000)
        if(text.isBlank())drafts.remove(target) else drafts[target]=text
    }
    private val watching=mutableListOf<Job>()
    private val serial=Mutex()
    private var review:AcpTransferPlan?=null
    private var closed=false

    init{
        if(readOnly)publish()else watch(owner)
    }
    private fun watch(chat:AcpChatBackend){
        watching+=scope.launch{chat.messages.collect{publish()}}
    }
    fun publish(){
        if(closed)return
        val rows=if(readOnly)saved else people.value.mapValues { it.value.messages.value }
        lines.value=AcpThreadProjection.merge(index.value,rows)
        owner.updateThread(this)
    }
    fun create():AcpChatBackend{
        require(!readOnly&&!closed&&people.value.size<6&&candidate.value==null)
        return factory().also{candidate.value=it}
    }
    fun discard(){candidate.value?.close();candidate.value=null}
    // A new root would dispose every specialist. Keep the thread alive
    // while a prompt, review or receipt is still outstanding.
    fun busy() = serial.isLocked || people.value.values.any { chat ->
        chat !== owner && (chat.isStreaming.value || chat.alerts.value != null ||
            chat.queueTurn.value != null || chat.activity.value.background.isNotEmpty() ||
            chat.activity.value.branches.nodes.values.any { !it.historical && it.phase != "idle" })
    }

    suspend fun attach(next:AcpChatBackend)=serial.withLock {
        require(next===candidate.value&&!readOnly&&!closed)
        val person=next.participant()
        val previous=index.value
        require(person.host==previous.people.first().host&&previous.people.none{it.chat==person.chat})
        val updated=previous.copy(people=previous.people+person)
        withContext(Dispatchers.IO){disk.save(updated)}
        if(closed||candidate.value!==next)throw AcpFailure("stale")
        index.value=updated
        people.value=people.value+(person.chat to next)
        candidate.value=null
        watch(next)
        publish()
        input.value=AcpThreadInput(person.chat)
    }
    fun compose(target:String){
        require(people.value.containsKey(target))
        if(input.value?.target!=target){
            review=null
            input.value=AcpThreadInput(target,draft(target))
        }
        open.value=true
    }
    /** Only an explicit primary switch reroutes an interactive text draft.
     * Queued sends and tool-originated text bypass this interception. */
    fun intercept(text:String):Boolean{
        if(closed||primary.value==index.value.root||text.isBlank())return false
        review=null
        input.value=AcpThreadInput(primary.value,text,true)
        open.value=true
        return true
    }
    private fun participant(id:String, departing:Boolean=false):AcpParticipant{
        val next=people.value[id]?:throw AcpFailure("target_gone")
        val stored=index.value.people.single{it.chat==id}
        next.transferBoundary(stored,departing)
        return next.participant()
    }
    fun prepare(target:String,question:String,mode:String,selection:Set<String> = emptySet(),summary:String="",switch:Boolean=false):AcpTransferPlan{
        if(closed||readOnly||serial.isLocked)throw AcpFailure("stale")
        if(switch)participant(primary.value,departing=true)
        val selected=participant(target)
        publish()
        return AcpThreadProjection.plan(index.value,lines.value,selected,question,mode,selection,summary,switch).also{review=it}
    }
    suspend fun send(plan:AcpTransferPlan)=serial.withLock{
        if(review!==plan||closed||readOnly)throw AcpFailure("stale")
        review=null
        val source=primary.value
        val draft=input.value
        val original=index.value
        val target=plan.target
        fun revalidate(){
            if(closed || primary.value!=source || input.value!==draft || index.value!==original)
                throw AcpFailure("stale")
            if(plan.becomePrimary)participant(source,departing=true)
            val current=participant(target.chat)
            publish()
            val now=AcpThreadProjection.plan(original,lines.value,current,plan.question,plan.mode,
                plan.selection,plan.summary,plan.becomePrimary)
            if(now.copy(messageID=plan.messageID)!=plan)throw AcpFailure("stale")
        }
        revalidate()
        val destination=requireNotNull(people.value[target.chat])
        val mark=AcpTransferMark(source,target.chat,plan.messageID,plan.question,plan.positions)
        val pending=original.copy(transfers=original.transfers+mark)
        withContext(Dispatchers.IO){disk.save(pending)}
        // Both queues and the reviewed projection may have changed during IO.
        try {
            revalidate()
        } catch (e:Exception) {
            withContext(NonCancellable+Dispatchers.IO){disk.save(original)}
            throw e
        }
        index.value=pending
        val delivery=QueueDelivery(PendingMessage(plan.outgoing,emptyList(),plan.messageID))
        if(!destination.submit(plan.outgoing,delivery,emptyList()))throw AcpFailure("review_required")
        // The backend owns submission once started. A dismissed sheet must
        // not abandon a successful receipt or automatically replay a send.
        withContext(NonCancellable){
            if(withTimeoutOrNull(60000){delivery.result.await()}!=QueueDeliveryResult.ACCEPTED)throw AcpFailure("review_required")
            val accepted=pending.copy(transfers=original.transfers+mark.copy(accepted=true))
            withContext(Dispatchers.IO){disk.save(accepted)}
            if(!closed){
                index.value=accepted
                if(plan.becomePrimary)primary.value=target.chat
                if(drafts[target.chat]==plan.question)drafts.remove(target.chat)
                if(input.value===draft){
                    if(draft?.incoming==true && draft.target==target.chat)owner.acceptedDraft.value=draft.text
                    input.value=null
                    open.value=false
                }
                publish()
            }
        }
    }
    fun returnToOriginal(){
        if(serial.isLocked)throw AcpFailure("boundary")
        participant(primary.value,departing=true)
        participant(index.value.root)
        review=null
        primary.value=index.value.root
    }
    fun close(){
        closed=true
        drafts.clear()
        watching.forEach(Job::cancel)
        discard()
        people.value.values.filter{it!==owner}.forEach{it.close()}
        people.value=emptyMap()
    }
}
