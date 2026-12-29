package ai.antigem.data.teams.engine

import ai.antigem.data.agent.acp.*
import ai.antigem.data.teams.run.TurnRunner
import ai.antigem.data.teams.Access
import ai.antigem.data.teams.Member
import ai.antigem.data.teams.health.MemberHealth
import ai.antigem.data.teams.run.Persona
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.MessageRole
import ai.antigem.i18n.L
import kotlinx.coroutines.*

/** A Teams owner dispatches one reviewed assignment per turn. The task
 * engine remains the sole scheduler. No team token or native tool approval
 * is passed to the worker. The session ID is private to Teams. */
internal class AcpTeamSession(
    private val service:AcpWorkService,private var setup:EngineRunner.Setup,
    id:String="team-acp-"+setup.sessionId,
):EngineSession(AgentKind.ACP,id){
    val setupKey get()=setup.key
    private val owner=setup.sessionId
    private val route=setup.model
    private var pending:AcpCall?=null
    private var rows=emptyList<ChatMessage>()

    init{
        require(id=="team-acp-"+owner)
        checkTarget(setup)
    }
    private fun checkTarget(value:EngineRunner.Setup){
        val target=service.route(AcpCaller.TEAMS)
        require(value.token.isEmpty() && value.access==Access.TALK && value.sessionId==owner && value.model==route && target?.key==route && target.project==value.folder){
            L.acp.callerUnavailable
        }
    }
    fun sync(value:EngineRunner.Setup){checkTarget(value);setup=value}
    override fun snapshot():Snapshot{
        val task=pending
        val waiting=task?.stage?.value in listOf(AcpCallStage.REVIEW,AcpCallStage.SELECTING)
        return Snapshot(task!=null,waiting,null,task?.input?.id?:sigOf(rows),rows.size)
    }
    override suspend fun messages()=rows
    override suspend fun send(text:String){
        check(pending==null)
        checkTarget(setup)
        // Include the member persona as a separate, visible review field.
        // Do not expand app MCP identity, native model or login controls.
        val task=service.request(AcpCallRequest(AcpCaller.TEAMS,owner,route,text,
            requireNotNull(setup.folder),context=setup.persona))
        pending=task
        rows=(rows+ChatMessage(conversationId=nativeId,role=MessageRole.USER,
            content=ai.antigem.data.remote.PromptExpansion.collapse(text))).takeLast(100)
    }
    suspend fun runTurn(text:String,start:Long,maxMs:Long,onProgress:(Snapshot)->Unit):TurnRunner.Outcome{
        check(pending==null)
        return try{
            send(text)
            val call=requireNotNull(pending)
            onProgress(snapshot())
            val result=withTimeoutOrNull(maxMs){service.receive(call,AcpCaller.TEAMS,owner)}
            if(result==null)stop()
            val success=result!=null&&result.outcome=="end_turn"&&!result.partial&&!result.uncertain
            val status=when{result==null->"timeout";success->"done";result.outcome=="cancelled"->"stopped";else->"failed"}
            val output=result?.text.orEmpty()
            if(output.isNotEmpty())rows=(rows+ChatMessage(conversationId=nativeId,role=MessageRole.ASSISTANT,content=output)).takeLast(100)
            TurnRunner.Outcome(status,output,if(success)null else L.acp.callerStale,false,start,System.currentTimeMillis())
        }catch(e:CancellationException){stop();throw e}
        catch(_:Exception){release();TurnRunner.Outcome("failed","",L.acp.callerRejected,false,start,System.currentTimeMillis())}
        finally{pending=null}
    }
    override suspend fun sendForDisplay(text:String):Unit=throw AcpFailure("denied")
    override suspend fun stop(){release()}
    companion object {
        fun setup(member:Member,id:String,health:MemberHealth.Status):EngineRunner.Setup {
            require(member.agentKind==AgentKind.ACP && health.ok && member.access==Access.TALK &&
                health.model==member.talk.model && member.work?.model.isNullOrBlank())
            // Do not read the company files, roster, private notes or member token.
            val persona=listOf(member.name,member.role,member.about).filter(String::isNotBlank).joinToString("\n")
            return EngineRunner.Setup(Persona.hash(persona,health.model),id,persona,"",Access.TALK,
                member.folder,health.model,"",member.name)
        }
    }
    override fun release(){
        val task=pending?:return
        pending=null
        try{service.interrupt(task,AcpCaller.TEAMS,owner)}catch(_:AcpFailure){ /* Already withdrawn. */ }
    }
}
