package ai.antigem.data.agent.acp

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable internal data class AcpJobCommand(
    val review:String,val command:String,val program:String,val args:List<String>,val cwd:String,
    val environment:Map<String,String>,val digest:String,val limit:Int,val seconds:Int,
)

@Serializable internal data class AcpJobExit(val exitCode:Long?=null,val signal:String?=null)

@Serializable internal data class AcpJob(
    val terminalId:String,val pid:Long,val state:String,val created:Long,
    val sessionId:String="",val command:String="",val cwd:String="",
    val exitStatus:AcpJobExit?=null,val live:Boolean=false,val released:Boolean=false,val interrupted:Boolean=false,
)
@Serializable internal data class AcpJobOutput(val output:String,val truncated:Boolean,val exitStatus:AcpJobExit?=null)
@Serializable internal data class AcpLiveItem(
    val sessionId:String,val kind:String,val id:String,val status:String,
    val review:String="",val requested:Boolean=false,val final:Boolean=false,
) {
    val cancellable get()=kind in setOf("terminal","tool_call") && !final && !requested && review.isNotBlank()
}
@Serializable internal data class AcpWork(
    val enabled:Boolean=false,val jobs:List<AcpJob> = emptyList(),
    val items:List<AcpLiveItem> = emptyList(),val prior:List<AcpJob> = emptyList(),
)

/** A v1 process and a v2 item can never use each other's operations. No
 * display terminal exposes a stream to write to, an interactive shell or a
 * signal by PID. Tokens expire on the host even if a sheet is still visible. */
internal class AcpJobs(
    private val api:AcpBridge,private val scope:()->JsonObject,
    private val pending:()->List<AcpDecision>,private val refresh:suspend ()->Unit,
) {
    val problem=MutableStateFlow<String?>(null)
    val open=MutableStateFlow(false)
    var preview=false

    private suspend fun execute(op:String,fields:JsonObjectBuilder.()->Unit={}):JsonElement {
        val viewer=scope()
        val data=api.request(op,viewer,fields)
        if(viewer!=scope())throw AcpFailure("stale")
        return data
    }
    private fun JsonObjectBuilder.bind(d:AcpDecision){
        if(d.kind!="terminal"||d !in pending())throw AcpFailure("stale")
        put("ticket",d.ticket)
        putJsonObject("answer"){put("proof",d.proof)}
    }
    suspend fun review(d:AcpDecision):AcpJobCommand {
        val data=execute("terminal_review"){bind(d)}
        return Json.decodeFromJsonElement<AcpJobCommand>(data).also{
            if(it.review.isEmpty()||it.command!=d.title||it.seconds<=0||it.limit<0)throw AcpFailure("stale")
        }
    }
    suspend fun start(d:AcpDecision,command:AcpJobCommand,network:Boolean,account:Boolean):AcpJob {
        if(!network||!account||d.title!=command.command)throw AcpFailure("denied")
        return withContext(NonCancellable){
            try {
                problem.value=null
                Json.decodeFromJsonElement<AcpJob>(execute("terminal_start"){
                    bind(d)
                    put("trust",true)
                    putJsonObject("job"){
                        put("review",command.review)
                        put("account",account);put("network",network)
                    }
                })
            }catch(e:AcpFailure){
                problem.value=e.reason
                throw e
            }finally{try{refresh()}catch(_:Exception){}}
        }
    }
    suspend fun list():AcpWork=Json.decodeFromJsonElement(execute("terminal_jobs"))

    suspend fun read(session:String,id:String):AcpJobOutput {
        require(session.isNotBlank()&&id.isNotBlank())
        return Json.decodeFromJsonElement(execute("terminal_output"){
            putJsonObject("job"){put("sessionId",session);put("id",id)}
        })
    }
    suspend fun signal(item:AcpJob,choice:String){
        require(!item.released && !item.interrupted && item.sessionId.isNotEmpty() &&
            (choice=="release" || choice=="kill" && item.live))
        execute("terminal_signal"){
            put("trust",true);put("choice",choice)
            putJsonObject("job"){put("sessionId",item.sessionId);put("id",item.terminalId)}
        }
    }
    suspend fun cancel(item:AcpLiveItem){
        if(!item.cancellable)throw AcpFailure("item_gone")
        execute("item_cancel"){
            put("trust",true)
            putJsonObject("job"){
                put("sessionId",item.sessionId);put("id",item.id)
                put("review",item.review);put("kind",item.kind)
            }
        }
    }
    suspend fun withdraw(){
        execute("terminal_withdraw"){put("trust",true)}
        refresh()
    }
}

/** A plain text projection. Strip CSI and string controls, including OSC
 * clipboard and hyperlink operations. Called on the entire retained window
 * after decoding, so string controls spanning many packets remain inert. */
internal fun acpTerminalText(s:String):String {
    var state=0
    val text=buildString{
        for(ch in s)when(state){
            0 -> when(ch){
                '\u001b' -> state=1
                '\u009b' -> state=2
                '\u0090','\u0098','\u009d','\u009e','\u009f' -> state=3
                '\n','\t' -> append(ch)
                '\r' -> append('\n')
                else -> if(!ch.isISOControl())append(ch)
            }
            1 -> state=when(ch){
                '[' -> 2
                ']','P','X','^','_' -> 3
                else -> 0
            }
            2 -> if(ch in '@'..'~')state=0
            3 -> when(ch){
                '\u0007','\u009c' -> state=0
                '\u001b' -> state=4
            }
            4 -> state=if(ch=='\\')0 else 3
        }
    }
    return AcpContent.visible(text)
}
