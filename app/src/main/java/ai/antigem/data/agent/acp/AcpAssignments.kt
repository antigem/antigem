package ai.antigem.data.agent.acp

import ai.antigem.data.agent.queue.PendingMessage
import ai.antigem.data.agent.queue.QueueDelivery
import ai.antigem.data.agent.queue.QueueDeliveryResult
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable internal data class AcpTaskEvidence(
    val source:String,val kind:String,val label:String,val status:String,
)
@Serializable internal data class AcpReport(
    val id:String,val group:String,val worker:String,val profile:String,val policy:String,
    val created:Long,val finished:Long,val stage:String,val outcome:String,val text:String,
    val truncated:Boolean,val uncertain:Boolean,val partial:Boolean,val followup:Boolean,
    val pending:Int,val background:Int,val hasDetail:Boolean,val continuation:Boolean,
    val evidence:List<AcpTaskEvidence>,
) {
    val active get()=stage=="running"||stage=="waiting"
    val ready get()=stage=="ready"||stage=="claimed"
}
@Serializable internal data class AcpAssignmentPlan(
    val id:String,val review:String,val expires:Long,val parent:String,val worker:String,val host:String,
    val profile:String,val account:String,val workspace:String,val model:String,val prompt:String,
    val policy:String,val group:String,val evidence:Boolean,val detail:Boolean,val continuation:Boolean,
)
@Serializable internal data class AcpDelivery(
    val reports:List<AcpReport>,val receipt:String="",val continuation:Boolean=false,val recovered:Boolean=false,
)
internal data class AcpWorkRequest(
    val task:String,val criteria:String="",val context:String="",val policy:String="notify",val group:String="",
    val evidence:Boolean=false,val detail:Boolean=false,val continuation:Boolean=false,
)

/** A dedicated worker gets its own conversation, account decisions, queue
 * and event projection. Only the owner can ask for a bounded return. */
internal class AcpAssignments(
    private val scope:CoroutineScope,private val api:AcpBridge,private val viewer:()->JsonObject,
    private val parent:AcpChatBackend,private val consumer:String="",private val factory:()->AcpChatBackend,
) {
    val rows=MutableStateFlow<List<AcpReport>>(emptyList())
    val open=MutableStateFlow(false)
    val selected=MutableStateFlow<String?>(null)
    val workers=MutableStateFlow<Map<String,AcpChatBackend>>(emptyMap())
    val candidate=MutableStateFlow<AcpChatBackend?>(null)
    val failed=MutableStateFlow(false)
    private val serial=Mutex()
    private var ready:AcpAssignmentPlan?=null
    private var active=true

    fun forCaller(id:String):AcpAssignments{
        require(active&&consumer.isEmpty()&&id.length==64)
        return AcpAssignments(scope,api,viewer,parent,id,factory)
    }
    fun newWorker():AcpChatBackend{
        require(active)
        discard()
        return factory().also{candidate.value=it}
    }
    fun discard(){
        ready=null
        candidate.value?.close()
        candidate.value=null
    }
    fun close(keepRunning:Boolean=false){
        active=false
        discard()
        workers.value.forEach{(id,worker)->
            if(keepRunning && rows.value.find{it.id==id}?.active!=false)parent.park(id,worker) else worker.close()
        }
        workers.value=emptyMap()
    }
    private suspend fun request(
        op:String,trust:Boolean=false,review:String?=null,nonce:String?=null,fields:JsonObjectBuilder.()->Unit={},
    ):JsonObject{
        if(!active||!api.isCurrent())throw AcpFailure("stale")
        val target=viewer()
        val data=api.request("assignment_$op",target){
            if(trust)put("trust",true)
            if(review!=null)put("review",review)
            if(nonce!=null)put("nonce",nonce)
            putJsonObject("assignment"){if(consumer.isNotEmpty())put("consumer",consumer);fields()}
        }.jsonObject
        if(!active||viewer()!=target)throw AcpFailure("stale")
        return data
    }

    suspend fun refresh()=serial.withLock{
        val data=request("list")
        rows.value=Json.decodeFromJsonElement<List<AcpReport>>(data.getValue("reports"))
        for(report in rows.value){parent.recoverWorker(report)?.let{workers.value=workers.value+(report.id to it)}}
        failed.value=false
    }
    fun changed(){
        if(active)scope.launch{
            try{refresh()}catch(e:CancellationException){throw e}catch(_:Exception){failed.value=true}
        }
    }

    suspend fun review(q:AcpWorkRequest):AcpAssignmentPlan {
        val worker=requireNotNull(candidate.value)
        val handle=worker.workerViewer()
        require(q.task.isNotBlank()&&(!q.continuation||q.policy=="background"))
        ready=null
        val data=request("review"){
            put("worker",handle)
            put("task",q.task);put("context",q.context);put("criteria",q.criteria)
            put("group",q.group);put("policy",q.policy);put("evidence",q.evidence)
            put("detail",q.detail);put("continuation",q.continuation)
        }
        val plan=Json.decodeFromJsonElement<AcpAssignmentPlan>(data)
        require(plan.parent==viewer().field("chat")&&plan.worker==handle.field("chat")&&candidate.value===worker)
        ready=plan
        return plan
    }
    suspend fun start(plan:AcpAssignmentPlan):AcpReport{
        val worker=requireNotNull(candidate.value)
        val handle=worker.workerViewer()
        if(ready!==plan||handle.field("chat")!=plan.worker)throw AcpFailure("stale")
        ready=null
        val report=worker.startWorker(plan){
            Json.decodeFromJsonElement<AcpReport>(request("start",true,plan.review){put("worker",handle)})
        }
        workers.value=workers.value+(report.id to worker)
        candidate.value=null
        selected.value=report.id
        changed()
        return report
    }
    suspend fun get(id:String):AcpReport=Json.decodeFromJsonElement(request("get"){put("id",id)})
    suspend fun waitFor(id:String):AcpReport{
        while(currentCoroutineContext().isActive){
            val current=Json.decodeFromJsonElement<AcpReport>(request("wait"){put("id",id)})
            if(!current.active)return current
        }
        throw CancellationException()
    }
    suspend fun detail(id:String):List<String> = request("detail",true){put("id",id)}.list("messages").map{it.jsonPrimitive.content}
    suspend fun interrupt(id:String){
        request("interrupt",true){put("id",id)}
        changed()
    }
    suspend fun partial(id:String):AcpReport{
        val item=Json.decodeFromJsonElement<AcpReport>(request("partial",true){put("id",id)})
        changed()
        return item
    }
    private fun nonce(ids:List<String>)="return-"+ids.sorted().joinToString("\u0000").encodeToByteArray().acpHash()
    suspend fun claim(ids:List<String>,manual:Boolean):AcpDelivery{
        require(ids.size in 1..16 && ids.distinct().size==ids.size)
        val delivery=Json.decodeFromJsonElement<AcpDelivery>(request("claim",manual,nonce=nonce(ids)){
            putJsonArray("ids"){ids.forEach{add(it)}}
        })
        require(delivery.receipt.isNotBlank() && delivery.reports.map{it.id}.sorted()==ids.sorted())
        return delivery
    }
    suspend fun acknowledge(delivery:AcpDelivery){
        val ids=delivery.reports.map{it.id}
        request("ack",true,nonce=nonce(ids)){
            putJsonArray("ids"){ids.forEach{add(it)}}
            put("receipt",delivery.receipt)
        }
        refresh()
    }

    // One retained delivery key per group. A consumer that has already
    // accepted these reports can acknowledge the old key after reconnect.
    fun body(reports:List<AcpReport>):String {
        require(reports.isNotEmpty())
        val payload=buildJsonArray {
            reports.sortedBy{it.id}.forEach{report->
                addJsonObject{
                    put("assignment",report.id);put("workerProfile",report.profile)
                    put("outcome",report.outcome);put("partial",report.partial)
                    put("unconfirmed",report.uncertain);put("truncated",report.truncated)
                    put("publicResponse",report.text)
                    put("evidence",Json.encodeToJsonElement(report.evidence))
                }
            }
        }
        return "AntiGem assignment reports\n"+payload.pretty()
    }
    suspend fun send(reports:List<AcpReport>){
        val message=body(reports)
        if(message.length>64000)throw AcpFailure("limit")
        val ids=reports.map{it.id}
        if(parent.isStreaming.value||parent.currentConversation.value?.id!=viewer().field("chat"))throw AcpFailure("stale")
        val delivery=claim(ids,true)
        if(body(delivery.reports)!=message)throw AcpFailure("stale")
        val key=nonce(ids)
        if(parent.messages.value.none{it.id==key}){
            if(delivery.recovered)throw AcpFailure("review_required")
            val transfer=QueueDelivery(PendingMessage(message,emptyList(),id=key))
            if(!parent.submit(message,transfer,emptyList())||transfer.result.await()!=QueueDeliveryResult.ACCEPTED)
                throw AcpFailure("review_required")
        }else{
            val status=api.request("receipt",viewer()){put("nonce",key)}.jsonObject
            if(status.field("state") !in setOf("end_turn","max_tokens","max_turn_requests","refusal","cancelled","error"))
                throw AcpFailure("review_required")
        }
        acknowledge(delivery)
    }

    fun release(id:String){
        require(rows.value.any{it.id==id&&!it.active})
        workers.value[id]?.close()
        workers.value=workers.value-id
    }
}
