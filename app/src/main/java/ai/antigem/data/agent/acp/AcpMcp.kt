package ai.antigem.data.agent.acp

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable internal data class AcpMcpEntry(
    val name:String, val source:String,val transport:String,val version:String,
    val program:String="",val digest:String="",val cwd:String="",val args:List<String> = emptyList(),
    val endpoint:String="",val fields:List<String> = emptyList(),
    @SerialName("private") val privateFields:List<String> = emptyList(),
    val allow:List<String> = emptyList(),val exclude:List<String> = emptyList(),
    val issue:String="",val transfer:JsonObject?=null,
)
@Serializable internal data class AcpMcpMenu(
    val host:String,val account:String,val workspace:String,val dialect:Int,
    val servers:List<AcpMcpEntry>,val issue:String="",val review:String="",val expires:Long=0,val minutes:Int=0,
)
@Serializable internal data class AcpMcpStatus(
    val name:String,val transport:String,val expires:Long,val declared:Boolean,
    val initialized:Boolean,val revoked:Boolean,val issue:String="",val tools:List<String>,val calls:Int,
)
internal data class AcpMcpChoice(
    val entry:AcpMcpEntry,val tools:List<String> = emptyList(),val credentials:Map<String,String> = emptyMap(),
)

/** Saved profiles opt into a review step. No selection, ticket, credential,
 * grant or custom declaration becomes a default for a different session. */
internal class AcpMcpSetup(
    val opening:AcpOpening,val viewer:JsonObject,val authenticated:Boolean,
) {
    val api=opening.check.api
    private var latest:AcpMcpMenu?=null
    private var offered:AcpMcpMenu?=null
    private var closed=false
    private fun current(){
        if(closed||!api.isCurrent())throw AcpFailure("stale")
    }
    fun clear(){closed=true;latest=null;offered=null}

    private suspend fun menu(op:String,body:JsonObject):AcpMcpMenu {
        current()
        latest=null
        val data=api.request(op,viewer){
            if(op=="mcp_review")put("trust",true)
            put("mcp",body)
        }
        current()
        val out=Json.decodeFromJsonElement<AcpMcpMenu>(data)
        if(out.host!=opening.check.host||out.dialect!=opening.dialect||
            out.account!=opening.check.report.field("account")||out.workspace!=opening.check.report.field("cwd"))
            throw AcpFailure("stale")
        return out
    }

    suspend fun catalog(custom:JsonObject=JsonObject(emptyMap())):AcpMcpMenu{
        val out=menu("mcp_list",buildJsonObject{put("custom",custom)})
        offered=out
        return out
    }
    suspend fun review(
        custom:JsonObject,choices:List<AcpMcpChoice>,minutes:Int,
    ):AcpMcpMenu{
        require(minutes in 1..120 && choices.size<=16 && choices.distinctBy{it.entry.name}.size==choices.size)
        val body=buildJsonObject{
            put("minutes",minutes)
            put("custom",custom)
            putJsonArray("choices"){
                choices.forEach{ selection->
                    val entry=selection.entry
                    require(offered?.servers?.contains(entry)==true && entry.issue.isEmpty())
                    require(selection.credentials.keys.all{it in entry.privateFields})
                    if(selection.credentials.values.any{value->value.encodeToByteArray().size>8192 ||
                        value.any{it=='\u0000'||it=='\r'||it=='\n'}})throw AcpFailure("credential")
                    addJsonObject{
                        put("name",entry.name)
                        put("version",entry.version)
                        putJsonArray("allow"){selection.tools.forEach{add(it)}}
                        putJsonObject("credentials"){selection.credentials.forEach{(key,value)->put(key,value)}}
                    }
                }
            }
        }
        val result=menu("mcp_review",body)
        if(result.review.isNotEmpty()){
            require(result.servers.map{it.name to it.version}==choices.map{it.entry.name to it.entry.version} &&
                result.minutes==minutes && result.servers.all {it.issue.isEmpty()&&it.transfer!=null})
            latest=result
        }
        return result
    }
    suspend fun submit(approval:AcpMcpMenu):JsonObject {
        current()
        if(approval!==latest||approval.review.isEmpty()||approval.expires<=System.currentTimeMillis())throw AcpFailure("stale")
        latest=null
        val result=api.request("mcp_apply",viewer){
            put("trust",true)
            putJsonObject("mcp"){put("review",approval.review)}
        }.jsonObject
        current()
        return result
    }
}

internal class AcpMcpServices(private val api:AcpBridge,private val viewer:()->JsonObject){
    val open=MutableStateFlow(false)
    var enabled=false
    suspend fun status(revoke:AcpMcpStatus?=null):List<AcpMcpStatus>{
        val scope=viewer()
        val result=api.request(if(revoke==null)"mcp_status" else "mcp_revoke",scope){
            if(revoke!=null){
                require(!revoke.revoked)
                put("trust",true)
                putJsonObject("mcp"){put("name",revoke.name)}
            }
        }
        if(viewer()!=scope) throw AcpFailure("stale")
        return Json.decodeFromJsonElement(result.jsonObject.getValue("servers"))
    }
}
