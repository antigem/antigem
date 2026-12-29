package ai.antigem.data.jarvis

import ai.antigem.data.agent.acp.*
import ai.antigem.data.jarvis.JarvisTasks.State
import ai.antigem.data.jarvis.JarvisTasks.Task
import ai.antigem.domain.model.AgentKind
import ai.antigem.i18n.L
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*

/** The persisted task is a record, never permission to resume a worker.
 * Only this live adapter retains the exact manager and session route. */
internal class JarvisAcp(
    private val scope: CoroutineScope,
    private val service: AcpWorkService,
    private val validManager: (String) -> Boolean,
    private val find: (String) -> Task?,
    private val publish: (Task) -> Unit,
    // Share the task store's monitor. Closing a task and publishing its
    // result must never take the two owners' locks in opposite orders.
    private val gate:Any=Any(),
) {
    private val calls = ConcurrentHashMap<String,AcpCall>()
    private val routes = ConcurrentHashMap<String,AcpRoute>()

    fun current(task:Task) = calls[task.id]?.takeIf { task==find(task.id) && task.owner==it.input.owner }
    fun running(id:String) = calls.containsKey(id)

    fun start(goal:String,title:String,owner:String,route:AcpRoute,project:String?,
                            team:String,context:String,previous:Task?=null):Task = synchronized(gate) {
        require(validManager(owner) && service.route(AcpCaller.JARVIS)==route &&
            (project.isNullOrBlank() || project==route.project))
        val id=previous?.id ?: "jarvis-acp-"+UUID.randomUUID()
        if(previous!=null)require(previous.agent==AgentKind.ACP && previous.owner==owner &&
            previous==find(id) && routes[id]==route)
        if(running(id))throw AcpFailure("conflict")
        val call=service.request(AcpCallRequest(AcpCaller.JARVIS,owner,route.key,goal,route.project,context))
        val task=Task(id=id,agent=AgentKind.ACP,title=title,goal=goal.take(600),project=route.project,
            state=State.NEEDS_APPROVAL,owner=owner,team=team,followUps=if(previous==null)0 else previous.followUps+1,
            note=L.acp.callerWaiting)
        calls[id]=call
        routes[id]=route
        publish(task)
        scope.launch {
            val response=try {
                call.result.await()
                if(!validManager(owner) || calls[id]!==call || find(id)!=task)throw AcpFailure("stale")
                service.receive(call,AcpCaller.JARVIS,owner)
            } catch(e:CancellationException) {
                release(id,call)
                throw e
            } catch(_:Exception) {
                try { service.interrupt(call,AcpCaller.JARVIS,owner) } catch (_:Exception) { /* Already withdrawn. */ }
                null
            }
            synchronized(gate) {
                if(!calls.remove(id,call) || find(id)!=task)return@launch
                val ok=validManager(owner) && response!=null && response.outcome=="end_turn" &&
                    !response.partial && !response.uncertain
                val body=if(ok)requireNotNull(response).text else L.acp.callerStale
                publish(task.copy(state=if(ok)State.DONE else State.FAILED,reported=true,
                    updatedAt=System.currentTimeMillis(),note=if(ok)L.acp.callerSent else L.acp.callerStale,
                    result=JarvisTasks.cutEnd(body,JarvisTasks.RESULT_MAX),resultChars=body.length))
            }
        }
        task
    }

    fun follow(task:Task,text:String,interrupt:Boolean):Task = synchronized(gate) {
        val route=routes[task.id] ?: throw AcpFailure("stale")
        require(task==find(task.id) && validManager(task.owner) && service.route(AcpCaller.JARVIS)==route)
        val previous=if(task.active){
            require(interrupt)
            stop(task)
            task.copy(state=State.STOPPED,updatedAt=System.currentTimeMillis(),note=L.acp.stopped).also(publish)
        }else task
        start(text,task.title,task.owner,route,task.project,task.team,"",previous)
    }

    fun stop(task:Task):Unit = synchronized(gate){
        val call=calls[task.id] ?: throw AcpFailure("stale")
        require(task==find(task.id) && task.owner==call.input.owner)
        // A Main.immediate waiter can resume synchronously on interrupt.
        if(!calls.remove(task.id,call))throw AcpFailure("stale")
        try { service.interrupt(call,AcpCaller.JARVIS,task.owner) }
        catch(e:Exception){calls.putIfAbsent(task.id,call);throw e}
    }

    fun release(id:String,expected:AcpCall?=calls[id]):Unit = synchronized(gate){
        if(expected!=null && !calls.remove(id,expected))return@synchronized
        routes.remove(id)
        if(expected!=null)try { service.interrupt(expected,AcpCaller.JARVIS,expected.input.owner) }
        catch (_:Exception) { /* Already withdrawn. */ }
        Unit
    }

    companion object {
        fun resolve(tasks:List<Task>,id:String):Task? = tasks.singleOrNull { it.id==id }
            ?: if(id.length>=4)tasks.singleOrNull { it.id.startsWith(id) } else null

        fun restored(agent:AgentKind,state:State) = when {
            !state.active -> state
            agent==AgentKind.ACP -> State.FAILED
            else -> State.STARTING
        }
    }
}
