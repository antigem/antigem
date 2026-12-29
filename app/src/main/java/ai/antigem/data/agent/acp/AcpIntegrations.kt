package ai.antigem.data.agent.acp

import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Set by an in-process adapter, never decoded from a model's tool input. */
internal enum class AcpCaller { TEAMS, JARVIS, COORDINATOR, AGENT_MCP }

internal data class AcpRoute(
    val key:String,val label:String,val project:String,val chat:String,val profile:String,
    val revision:Long,val host:String,val account:String,
){
    companion object {
        fun of(p:AcpParticipant):AcpRoute{
            val key=listOf(p.host,p.profile,p.revision.toString(),p.account,p.workspace,p.dialect.toString())
                .joinToString("\u0000").encodeToByteArray().acpHash()
            return AcpRoute("acp/$key",p.label,p.workspace,p.chat,p.profile,p.revision,p.host,p.account)
        }
    }
}

internal data class AcpCallRequest(
    val caller:AcpCaller,val owner:String,val route:String,val task:String,val project:String,
    val context:String="",val criteria:String="",val trace:List<String> = emptyList(),
    val id:String=UUID.randomUUID().toString(),
)
internal data class AcpCallResult(val request:String,val assignment:String,val outcome:String,
    val text:String,val truncated:Boolean,val partial:Boolean,val uncertain:Boolean)
internal enum class AcpCallStage{ REVIEW, SELECTING, RUNNING, REPORT, COMPLETE, STOPPED }
internal interface AcpWorkService {
    fun route(caller:AcpCaller):AcpRoute?
    fun request(input:AcpCallRequest):AcpCall
    suspend fun receive(call:AcpCall,caller:AcpCaller,owner:String):AcpCallResult
    fun interrupt(call:AcpCall,caller:AcpCaller,owner:String)
}
internal class AcpCall(
    val input:AcpCallRequest,val route:AcpRoute,val work:AcpAssignments,
) {
    val stage=MutableStateFlow(AcpCallStage.REVIEW)
    val result=CompletableDeferred<AcpCallResult>()
    val consumed=AtomicBoolean(false)
    var review:AcpAssignmentPlan?=null
    var assignment:String?=null
    var delivery:AcpDelivery?=null
    var monitor:Job?=null
    var expiry:Job?=null
}

/** The caller may ask. A new reviewed worker and an explicit task decision
 * are required every time. No raw viewer, secret or decision capability
 * leaves this service. The original consumer owns the only completion. */
internal class AcpIntegrations(private val scope:CoroutineScope):AcpWorkService {
    var installed:Set<AcpCaller> = emptySet()
    val allowed=MutableStateFlow<Set<AcpCaller>>(emptySet())
    val current=MutableStateFlow<AcpRoute?>(null)
    val active=MutableStateFlow<List<AcpCall>>(emptyList())
    val panel=MutableStateFlow(false)
    val selected=MutableStateFlow<AcpCall?>(null)
    private var source:AcpAssignments?=null
    private var binding:(()->Boolean)?=null
    private val ids=mutableSetOf<String>()

    fun bind(route:AcpRoute,work:AcpAssignments,valid:()->Boolean){
        clear()
        source=work;binding=valid;current.value=route
    }
    fun clear(){
        binding=null
        source=null
        current.value=null
        allowed.value=emptySet()
        active.value.forEach{cancel(it,false)}
        active.value=emptyList()
        selected.value=null
        panel.value=false
        ids.clear()
    }
    fun enable(caller:AcpCaller,on:Boolean){
        if(on){
            require(caller in installed&&current.value!=null&&binding?.invoke()==true)
            allowed.value=allowed.value+caller
        }else{
            allowed.value=allowed.value-caller
            active.value.filter{it.input.caller==caller}.forEach{cancel(it,true)}
        }
    }
    override fun route(caller:AcpCaller):AcpRoute?=current.value?.takeIf{
        caller in allowed.value&&binding?.invoke()==true
    }
    @Synchronized override fun request(input:AcpCallRequest):AcpCall{
        val route=route(input.caller)?:throw AcpFailure("denied")
        if(input.route!=route.key||input.project!=route.project||input.owner.isBlank()||input.owner.length>256||
            input.owner.any(Char::isISOControl)||input.trace.size>=4||route.key in input.trace||
            input.trace.distinct().size!=input.trace.size||input.task.isBlank()||input.task.encodeToByteArray().size>32768||
            input.context.encodeToByteArray().size>65536||input.criteria.encodeToByteArray().size>8192||
            AcpDocuments.sensitive("",input.task+input.context+input.criteria))throw AcpFailure("denied")
        if(!input.id.matches(Regex("[a-zA-Z0-9_-]{1,128}"))||input.id in ids||ids.size>=512||
            active.value.count{it.stage.value !in setOf(AcpCallStage.COMPLETE,AcpCallStage.STOPPED)}>=5)throw AcpFailure("conflict")
        val token=listOf(input.caller.name,input.owner,input.id,route.key,route.chat)
            .joinToString("\u0000").encodeToByteArray().acpHash()
        val work=source?.forCaller(token)?:throw AcpFailure("stale")
        val call=AcpCall(input,route,work)
        ids+=input.id
        active.update{list->list.filter{it.stage.value !in setOf(AcpCallStage.COMPLETE,AcpCallStage.STOPPED)}+call}
        if(selected.value==null)selected.value=call
        panel.value=true
        call.expiry=scope.launch{
            delay(10*60*1000L)
            if(call.stage.value in setOf(AcpCallStage.REVIEW,AcpCallStage.SELECTING))cancel(call,true)
        }
        return call
    }
    private fun authorized(call:AcpCall,caller:AcpCaller=call.input.caller,owner:String=call.input.owner){
        if(call !in active.value||call.input.caller!=caller||call.input.owner!=owner||route(caller)!=call.route||
            call.stage.value==AcpCallStage.STOPPED)throw AcpFailure("stale")
    }
    fun choose(call:AcpCall):AcpChatBackend{
        authorized(call)
        require(call.stage.value in setOf(AcpCallStage.REVIEW,AcpCallStage.SELECTING))
        call.review=null
        call.stage.value=AcpCallStage.SELECTING
        return call.work.newWorker()
    }
    suspend fun review(call:AcpCall):AcpAssignmentPlan{
        authorized(call)
        val request=call.input
        val plan=call.work.review(AcpWorkRequest(request.task,request.criteria,request.context,"wait"))
        authorized(call)
        if(plan.workspace!=request.project||plan.host!=call.route.host||plan.parent!=call.route.chat)throw AcpFailure("stale")
        call.review=plan
        return plan
    }
    suspend fun approve(call:AcpCall,plan:AcpAssignmentPlan){
        authorized(call)
        require(call.review===plan&&call.stage.compareAndSet(AcpCallStage.SELECTING,AcpCallStage.RUNNING))
        call.expiry?.cancel()
        try{
            val report=call.work.start(plan)
            call.assignment=report.id
            authorized(call)
            call.monitor=scope.launch {
                try {
                    val done=call.work.waitFor(report.id)
                    authorized(call)
                    call.stage.value=AcpCallStage.REPORT
                    val out=if(done.uncertain||done.partial||done.followup) {
                        AcpCallResult(call.input.id,done.id,done.outcome,"",done.truncated,true,true)
                    }else{
                        val group=call.work.claim(listOf(done.id),false)
                        authorized(call)
                        val result=group.reports.single()
                        call.delivery=group
                        AcpCallResult(call.input.id,done.id,result.outcome,result.text,result.truncated,result.partial,result.uncertain)
                    }
                    call.result.complete(out)
                }catch(e:CancellationException){throw e}
                catch(_:Exception){cancel(call,false)}
            }
        }catch(e:Exception){cancel(call,true);throw e}
    }
    override suspend fun receive(call:AcpCall,caller:AcpCaller,owner:String):AcpCallResult{
        authorized(call,caller,owner)
        val result=call.result.await()
        authorized(call,caller,owner)
        if(!call.consumed.compareAndSet(false,true))throw AcpFailure("conflict")
        try{
            call.delivery?.let{call.work.acknowledge(it)}
            authorized(call,caller,owner)
            call.stage.value=AcpCallStage.COMPLETE
            call.work.close()
            return result
        }catch(e:Exception){
            call.stage.value=AcpCallStage.STOPPED
            call.work.close()
            throw e
        }
    }
    override fun interrupt(call:AcpCall,caller:AcpCaller,owner:String){
        authorized(call,caller,owner)
        cancel(call,true)
    }
    fun decline(call:AcpCall){cancel(call,true)}
    private fun cancel(call:AcpCall,interrupt:Boolean){
        if(call.stage.value in setOf(AcpCallStage.COMPLETE,AcpCallStage.STOPPED))return
        call.stage.value=AcpCallStage.STOPPED
        call.expiry?.cancel();call.monitor?.cancel()
        call.result.completeExceptionally(AcpFailure("withdrawn"))
        val id=call.assignment
        if(interrupt&&id!=null)scope.launch{
            try{call.work.interrupt(id)}catch(_:Exception){}finally{call.work.close()}
        }else call.work.close()
        if(selected.value===call)selected.value=null
    }
}
