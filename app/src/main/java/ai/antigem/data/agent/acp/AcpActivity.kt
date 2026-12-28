package ai.antigem.data.agent.acp

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.*

/** Bounded local display state. Raw tool data, thoughts, live notices and
 * action capabilities never become a reusable authorization or transcript. */
@Serializable internal data class AcpActivity(
    val tools: Map<String,JsonObject> = emptyMap(),
    val branches:AcpBranches=AcpBranches(),
    val terminals: Map<String,JsonObject> = emptyMap(),
    val plans: Map<String,JsonObject> = emptyMap(),
    val compactions: Map<String,JsonObject> = emptyMap(),
    val usage: JsonObject = JsonObject(emptyMap()),
    val info: JsonObject = JsonObject(emptyMap()),
    val annotations: Map<String,List<String>> = emptyMap(),
    val unknown: List<String> = emptyList(),
    val position: Long = 0,
    val truncated: Boolean = false,
    @Transient val raw: Map<String,JsonObject> = emptyMap(),
    @Transient val thoughts: Map<String,String> = emptyMap(),
    @Transient val notices: List<JsonObject> = emptyList(),
    @Transient val background: JsonArray = JsonArray(emptyList()),
) {
    val count get() = tools.size+terminals.size+plans.size+compactions.size+unknown.size+notices.size
}

internal class AcpTerminalBytes {
    private var bytes=ByteArray(0)
    var truncated=false
        private set
    fun update(next:String,replace:Boolean):String {
        val data=if(next.isEmpty()) ByteArray(0) else AcpContent.bytes(next)
        val all=if(replace) data else bytes+data
        if(replace) truncated=false
        bytes=if(all.size<=131072) all else {
            truncated=true
            all.copyOfRange(all.size-131072,all.size)
        }
        val decoder=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPLACE)
        val chars=CharBuffer.allocate(bytes.size)
        // Keep incomplete trailing sequences for the next independent packet.
        decoder.decode(ByteBuffer.wrap(bytes),chars,false)
        chars.flip()
        return acpTerminalText(chars.toString().replace("\r\n","\n"))
    }
}

internal class AcpActivityBook {
    var snapshot=AcpActivity()
        private set
    private val streams=mutableMapOf<String,AcpTerminalBytes>()
    private val branchBook=AcpBranchBook()
    fun unknownBranch(){branchBook.missing();snapshot=snapshot.copy(branches=branchBook.value)}

    private fun patch(old:JsonObject?,source:JsonObject,names:List<String>):JsonObject {
        var result=old ?: JsonObject(emptyMap())
        for(key in names){
            if(key !in source)continue
            val supplied=source[key]
            if(key=="_meta" && supplied is JsonObject){
                var values=result.obj(key)
                supplied.forEach{(k,v)->values=values.putValue(k,v.takeUnless { it==JsonNull })}
                result=result.putValue(key,values.takeIf { it.isNotEmpty() })
            }else result=result.putValue(key,supplied?.takeUnless { it==JsonNull })
        }
        return result
    }

    private fun <T> keep(map:Map<String,T>,id:String,v:T,max:Int):Map<String,T>{
        if (id !in map && map.size>=max){snapshot=snapshot.copy(truncated=true);return map}
        return map+(id to v)
    }

    fun observe(session:String,root:String,u:JsonObject,seq:Long,historical:Boolean=false) {
        if(seq>0)snapshot=snapshot.copy(position=seq)
        branchBook.observe(session,root,u,historical)
        if(snapshot.branches!==branchBook.value)snapshot=snapshot.copy(branches=branchBook.value)
        if(session!=root)return
        val tag=u.field("sessionUpdate")
        val s=snapshot
        fun id(key:String)=u.field(key).also {require(it.length in 1..1024)}
        fun Map<String,JsonObject>.add(key:String,data:JsonObject,max:Int=128):Map<String,JsonObject>{
            val encoded=data.toString().length
            require(encoded<=256000)
            // Avoid allocating a Cartesian product of large values and IDs.
            if (encoded>4096) {
                val others=entries.asSequence().filter{it.key!=key}.sumOf{it.value.toString().length}
                require(others+encoded<=1024*1024)
            }
            return keep(this,key,data,max)
        }
        try{
            when(tag){
                "tool_call","tool_call_update","tool_call_content_chunk" -> {
                    val key=id("toolCallId")
                    val old=s.tools[key]
                    val raw=s.raw
                    val private=patch(raw[key],u,listOf("rawInput","rawOutput","_meta"))
                    var next=patch(old,u,listOf("toolCallId","kind","title","name","status","locations"))
                    if(tag=="tool_call_content_chunk") {
                        val chunk=u["content"] ?: throw IllegalArgumentException()
                        val values=if(chunk is JsonArray)chunk else listOf(chunk)
                        next=next.putValue("content",JsonArray(next.list("content")+values))
                    } else if ("content" in u) next=next.putValue("content",u["content"]?.takeUnless{it==JsonNull})
                    val merged=s.tools.add(key,next,512)
                    val details=if(private.isEmpty()) raw-key else raw.add(key,private,128)
                    snapshot=snapshot.copy(tools=merged,raw=details)
                }
                "terminal_update","terminal_output_chunk" -> {
                    val key=id("terminalId")
                    require(key in streams||streams.size<32)
                    val bytes=streams.getOrPut(key){AcpTerminalBytes()}
                    var next=patch(s.terminals[key],u,listOf("terminalId","command","cwd","size","exitStatus"))
                    if(tag=="terminal_output_chunk"||"output" in u){
                        val replace=tag=="terminal_update"
                        val data=if(replace)u.obj("output").field("data") else u.field("data")
                        next=next.putText("text",bytes.update(data,replace))
                    }
                    val terminals=s.terminals.add(key,next,32)
                    snapshot=snapshot.copy(terminals=terminals,truncated=snapshot.truncated||bytes.truncated)
                }
                "plan","plan_update" -> {
                    val plan=if(tag=="plan")u else u.obj("plan")
                    val key=if(tag=="plan")"legacy" else plan.text("planId")
                    val plans=s.plans.add(key,plan.putValue("_meta",null),64)
                    snapshot=snapshot.copy(plans=plans)
                }
                "plan_removed" -> snapshot=s.copy(plans=s.plans-id("planId"))
                "usage_update" -> snapshot=s.copy(usage=patch(s.usage,u,listOf("used","size","cost")))
                "session_info_update" -> snapshot=s.copy(info=patch(s.info,u,listOf("title","updatedAt","additionalDirectories")))
                "state_update" -> snapshot=s.copy(background=u.list("background"))
                "compaction_update","compaction_summary_chunk" -> {
                    val key=id("compactionId")
                    var next=patch(s.compactions[key],u,listOf("compactionId","status","error"))
                    if(tag=="compaction_summary_chunk"){
                        val data=AcpContent.display(u["content"])
                        next=next.putText("summary",next.field("summary")+data.text)
                    }else if("summary" in u){
                        next=next.putText("summary",AcpContent.display(u["summary"]).text)
                    }
                    val summaries=s.compactions.add(key,next,64)
                    snapshot=snapshot.copy(compactions=summaries)
                }
                "notice" -> if(!historical) {
                    val data=patch(null,u,listOf("severity","title","description"))
                    if (data.toString().length<=16384) snapshot=s.copy(notices=(s.notices+listOf(data)).takeLast(12))
                }
                "agent_thought","agent_thought_chunk" -> {
                    val key=u.field("messageId").ifEmpty{"legacy"}
                    val value=AcpContent.display(u["content"]).text
                    val next=if(tag=="agent_thought")value else s.thoughts[key].orEmpty()+value
                    require(next.length<=64000&&s.thoughts.size<64)
                    snapshot=s.copy(thoughts=s.thoughts+(key to next))
                }
                "agent_message","user_message","agent_message_chunk","user_message_chunk" -> {
                    if("content" in u){
                        val content=AcpContent.display(u["content"])
                        val key=u.field("messageId").ifBlank { tag }
                        val prev=if(tag.endsWith("_chunk")) s.annotations[key].orEmpty() else emptyList()
                        val notes=(prev+content.notes).takeLast(32)
                        val annotations=if(notes.isEmpty())s.annotations-key else keep(s.annotations,key,notes,128)
                        snapshot=snapshot.copy(annotations=annotations,truncated=snapshot.truncated||content.truncated)
                    }
                }
                "available_commands_update","current_mode_update","config_option_update","replay_complete",
                "subagent_update","session_message","session_message_chunk" -> Unit
                else -> snapshot=s.copy(unknown=(s.unknown+("#$seq · "+tag.take(128))).takeLast(64))
            }
        }catch (_:Exception){
            snapshot=s.copy(truncated=true,unknown=(s.unknown+("#$seq · "+tag.take(128))).takeLast(64))
        }
    }
}
