package ai.antigem.data.agent.acp

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable internal data class AcpBranch(
    val id:String,val parent:String,val title:String="",val description:String="",
    val state:String="unknown",val reason:String="",val review:String="",val epoch:Long=0,
    val pending:Boolean=false,val stale:Boolean=true,val background:Int=-1,val cwd:String="",
    val directories:List<String>?=null,
)
@Serializable internal data class AcpBranchControls(
    val root:String,val children:List<AcpBranch>,val followup:String="",val missing:Boolean=false,
)
@Serializable internal data class AcpBranchTool(
    val name:String="",val status:String="",val links:List<String> = emptyList(),val output:String="",val terminals:List<String> = emptyList(),
)
@Serializable internal data class AcpBranchInfo(
    val id:String,val parent:String,val title:String="",val description:String="",val phase:String="unknown",
    val reason:String="",val cwd:String="",val directories:List<String>?=null,
    val messages:Map<String,String> = emptyMap(),val tools:Map<String,AcpBranchTool> = emptyMap(),
    val terminals:Map<String,String> = emptyMap(),val usage:String="",val plan:String="",
    val configuration:String="",val historical:Boolean=false,val background:List<String> = emptyList(),
)
@Serializable internal data class AcpDirected(
    val session:String,val id:String,val sender:String="",val recipient:String="",
    val senderMessage:String="",val recipientMessage:String="",val content:String="",
)
@Serializable internal data class AcpBranches(
    val root:String="",val nodes:Map<String,AcpBranchInfo> = emptyMap(),
    val messages:List<AcpDirected> = emptyList(),val missing:Boolean=false,
    val truncated:Boolean=false,val stale:Boolean=false,val revision:Long=0,
) {
    fun depth(child:AcpBranchInfo):Int{
        var n=0
        var cursor=child.parent
        while(cursor!=root&&n<32){cursor=nodes[cursor]?.parent?:break;n++}
        return n
    }
    val visible get()=nodes.isNotEmpty()||messages.isNotEmpty()||missing
}

/** One view per (reporting session,message ID). Merge only when a supplied
 * cross-reference points to the matching participant. Equal text alone is
 * never proof of identity. Content patches do not grant a new relationship. */
internal class AcpBranchBook {
    private val views=linkedMapOf<Pair<String,String>,AcpDirected>()
    private val streams=mutableMapOf<Pair<String,String>,AcpTerminalBytes>()
    private var full=false
    private var used=0
    private var revision=0
    var value=AcpBranches()
        private set
    private fun clipped(text:String,n:Int):String{
        if(text.length<=n)return text
        full=true
        return text.take(if(n>0&&text[n-1].isHighSurrogate())n-1 else n)
    }
    private fun budget(old:String,text:String,n:Int):String{
        val remaining=(512*1024-used+old.length).coerceAtLeast(0)
        val next=clipped(AcpContent.visible(text),minOf(remaining,n))
        used+=next.length-old.length
        return next
    }
    private fun patch(u:JsonObject,key:String,before:String)=if(key in u)u.field(key) else before
    private fun message(session:String,u:JsonObject){
        val id=u.field("messageId")
        if(id.length !in 1..1024){full=true;return}
        val key=session to id
        if(views.size>=256 && key !in views){full=true;return}
        val old=views[key]?:AcpDirected(session,id)
        val append=u.field("sessionUpdate")=="session_message_chunk"
        val text=if("content" !in u)old.content else (if(append)old.content else "")+AcpContent.display(u["content"]).text
        fun reference(field:String,prior:String):String{
            if(append||field !in u)return prior
            if(u[field]==JsonNull)return ""
            val next=u.field(field)
            if(next.length>1024||prior.isNotEmpty()&&prior!=next){full=true;return prior}
            return next
        }
        views[key]=old.copy(sender=reference("senderSessionId",old.sender),recipient=reference("recipientSessionId",old.recipient),
            senderMessage=reference("senderMessageId",old.senderMessage),recipientMessage=reference("recipientMessageId",old.recipientMessage),
            content=budget(old.content,text,32768))
        value=value.copy(messages=mergeViews())
    }

    private fun mergeViews():List<AcpDirected>{
        val back=mutableMapOf<Pair<String,String>,Pair<String,String>>()
        for((id,v) in views){
            for(pair in listOf(v.sender to v.senderMessage,v.recipient to v.recipientMessage)){
                if(pair.first==id.first||pair.second.isEmpty())continue
                val peer=views[pair]?:continue
                if(v.sender.isBlank()||v.recipient.isBlank()||v.sender!=peer.sender||v.recipient!=peer.recipient)continue
                val other=if(peer.session==peer.sender)peer.recipientMessage else peer.senderMessage
                if(other.isNotEmpty()&&other!=v.id)continue
                if(back[id]!=null&&back[id]!=pair||back[pair]!=null&&back[pair]!=id){full=true;continue}
                back[id]=pair;back[pair]=id
            }
        }
        val seen=mutableSetOf<Pair<String,String>>()
        return buildList{
            for((id,v) in views){
                if(!seen.add(id))continue
                val other=back[id]?.let{seen.add(it);views[it]}
                if(other==null)add(v)
                else{
                    val incoming=if(v.session==v.recipient)v else other
                    add(incoming.copy(content=incoming.content.ifBlank{if(v===incoming)other.content else v.content},
                        senderMessage=if(v.session==v.sender)v.id else other.id,recipientMessage=incoming.id))
                }
            }
        }
    }

    fun missing(){value=value.copy(missing=true)}
    fun observe(session:String,root:String,u:JsonObject,historical:Boolean){
        val tag=u.field("sessionUpdate")
        if(session==root&&tag !in setOf("session_message","session_message_chunk","subagent_update"))return
        if(value.root.isEmpty())value=value.copy(root=root)
        if(tag=="subagent_update"||tag=="state_update")value=value.copy(revision=value.revision+1)
        if(session!=root && session !in value.nodes){missing();return}
        try{
            when(tag){
                "subagent_update"->{
                    val id=u.text("sessionId")
                    val old=value.nodes[id]?:AcpBranchInfo(id,session)
                    if(id==root||id==session||old.parent!=session||id !in value.nodes&&value.nodes.size>=127){missing();return}
                    val state=u.obj("state")
                    val phase=if("state" in u)state.field("state").ifBlank{"unknown"} else old.phase
                    val next=old.copy(title=clipped(patch(u,"title",old.title),1024),
                        description=budget(old.description,patch(u,"description",old.description),4096),
                        phase=if(historical)"unknown" else phase,background=if("background" in state)background(state)else old.background,
                        reason=if("state" in u)state.field("stopReason") else old.reason,
                        cwd=clipped(patch(u,"cwd",old.cwd),4096),historical=historical,
                        directories=if("additionalDirectories" in u)(u["additionalDirectories"] as? JsonArray)?.take(32)?.map{clipped(it.jsonPrimitive.content,4096)}else old.directories)
                    update(next)
                }
                "session_message","session_message_chunk"->message(session,u)
                else -> {
                    val node=value.nodes[session]?:return
                    update(reduce(node,u,tag,historical))
                }
            }
        }catch(_:Exception){full=true}
        if(full)value=value.copy(truncated=true)
    }

    private fun background(u:JsonObject)=u.list("background").filterIsInstance<JsonObject>().take(128).map{
        it.field("toolCallId").ifBlank{it.field("terminalId")}
    }.filter{it.length in 1..1024}

    private fun update(node:AcpBranchInfo){
        val next=if(node.phase=="idle"&&node.reason=="cancelled"&&node.tools.isNotEmpty())node.copy(tools=node.tools.mapValues{(key,tool)->
            if(tool.status in setOf("pending","in_progress","paused") && key !in node.background && tool.terminals.none{it in node.background})tool.copy(status="cancelled") else tool
        })else node
        value=value.copy(nodes=value.nodes+(node.id to next))
    }

    private fun reduce(node:AcpBranchInfo,u:JsonObject,tag:String,past:Boolean):AcpBranchInfo {
        return when(tag){
            "state_update"->if(past)node else node.copy(background=background(u),phase=u.field("state").ifBlank{"unknown"},reason=u.field("stopReason"),historical=false)
            "agent_message","agent_message_chunk"->{
                val id=u.field("messageId").ifBlank{"legacy-${revision}"}
                require(id.length in 1..1024)
                val old=node.messages[id].orEmpty()
                if(node.messages.size>=32&&id !in node.messages){full=true;return node}
                val next=if("content" !in u)old else (if(tag.endsWith("_chunk"))old else "")+AcpContent.display(u["content"]).text
                node.copy(messages=node.messages+(id to budget(old,next,32768)))
            }
            "tool_call","tool_call_update","tool_call_content_chunk"->{
                val id=u.text("toolCallId").also{ require(it.length in 1..1024) }
                if(tag=="tool_call")revision++
                if(node.tools.size>=48 && id !in node.tools){full=true;return node}
                val old=node.tools[id]?:AcpBranchTool()
                val blocks=when(val content=u["content"]){is JsonArray->content;is JsonObject->listOf(content);else->emptyList()}
                val sessionRefs=blocks.filterIsInstance<JsonObject>().filter{it.field("type")=="session"}.map{it.field("sessionId")}.filter{it.length in 1..1024}
                val output=blocks.filterIsInstance<JsonObject>().joinToString("\n"){block->
                    when(block.field("type")){
                        "content"->AcpContent.display(block["content"]).text
                        "terminal"->block.field("terminalId")
                        "session"->block.field("sessionId")
                        else->""
                    }
                }
                val append=tag.endsWith("_chunk")
                val next=old.copy(terminals=if("content" in u)blocks.filterIsInstance<JsonObject>().map{it.field("terminalId")}.filter{it.length in 1..1024}.take(16)else old.terminals,name=clipped(patch(u,"title",old.name),512),status=patch(u,"status",old.status).take(128),
                    links=if("content" in u)((if(append) old.links else emptyList())+sessionRefs).distinct().take(16) else old.links,
                    output=if("content" in u)budget(old.output,(if(append)old.output else "")+output,4096) else old.output)
                node.copy(tools=node.tools+(id to next))
            }
            "terminal_update","terminal_output_chunk"->{
                val id=u.text("terminalId")
                require(id.length in 1..1024)
                val key=node.id to id
                if(streams.size>=16&&key !in streams){full=true;return node}
                if(tag!="terminal_output_chunk"&&"output" !in u)return node
                val stream=streams.getOrPut(key){AcpTerminalBytes()}
                val replace=tag=="terminal_update"
                val text=stream.update(if(replace)u.obj("output").field("data") else u.field("data"),replace)
                node.copy(terminals=node.terminals+(id to budget(node.terminals[id].orEmpty(),text.takeLast(8192),8192)))
            }
            "plan","plan_update"->node.copy(plan=budget(node.plan,(u["plan"]?:u["entries"])?.toString().orEmpty(),4096))
            "usage_update"->node.copy(usage=budget(node.usage,JsonObject(u.filterKeys{it in setOf("used","size","cost")}).toString(),1024))
            "config_option_update"->node.copy(configuration=budget(node.configuration,
                u.list("configOptions").take(16).joinToString("\n"){it.jsonObject.field("name")+" · "+it.jsonObject.field("currentValue")},2048))
            else->node
        }
    }
}

internal class AcpChildControls(
    private val api:AcpBridge,private val scope:()->JsonObject,
) {
    var enabled=false
    val controls=MutableStateFlow<AcpBranchControls?>(null)
    val open=MutableStateFlow(false)
    private val serial=kotlinx.coroutines.sync.Mutex()
    suspend fun fetch(id:String="",review:String=""){
        serial.lock()
        try{
            val target=scope()
            val reply=api.request(if(id.isEmpty())"children" else "child_cancel",target){
                if(id.isNotEmpty()){
                    require(review.isNotBlank())
                    put("trust",true);put("review",review)
                    putJsonObject("session"){put("id",id)}
                }
            }
            if(scope()!=target)throw AcpFailure("stale")
            controls.value=Json.decodeFromJsonElement<AcpBranchControls>(reply)
        }finally{serial.unlock()}
    }
}
