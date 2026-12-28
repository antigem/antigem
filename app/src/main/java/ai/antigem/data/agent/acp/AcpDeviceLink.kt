package ai.antigem.data.agent.acp

import ai.antigem.data.devicelink.*
import java.io.File
import java.util.UUID
import kotlin.io.encoding.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable internal data class AcpPublicEntry(val id:Long,val role:String,val text:String)
@Serializable internal data class AcpLinkedPage(
    val conversation:String,val revision:Long,val cursor:Long,val more:Boolean,val gap:Boolean,
    val trimmed:Boolean,val running:Boolean,val rows:List<AcpPublicEntry>,
)
internal class AcpLinkOffer(
    val op:LinkedAcpOp,val slot:Int,val conversation:String,val dialect:Int,val request:JsonObject,
    private val handle:ByteArray,private val owner:LinkedServices,
) {
    private var used=false
    suspend fun perform(choice:String="",text:String="",cursor:Long=0,revision:Long=0):JsonObject{
        if(used)throw PairFailure("expired")
        val payload=buildJsonObject{
            put("conversation",conversation)
            when(op){
                LinkedAcpOp.READ->{put("cursor",cursor);put("revision",revision)}
                LinkedAcpOp.SEND->{require(text.isNotBlank()&&text.encodeToByteArray().size<=8192);put("text",text)}
                LinkedAcpOp.DECIDE->{
                    require(request.list("options").any{it.jsonObject.field("optionId")==choice&&
                        it.jsonObject.field("kind") in setOf("allow_once","reject_once")})
                    put("choice",choice)
                }
                else->Unit
            }
        }.toString().encodeToByteArray()
        used=true
        val answer=try{owner.acp(op,slot,handle,payload)}finally{handle.fill(0);payload.fill(0)}
        return try {
            val data=AcpDocuments.raw(answer.decodeToString(throwOnInvalidSequence=true),14*1024)
            if(data.field("conversation")!=conversation)throw PairFailure("identity_changed")
            data
        }finally{answer.fill(0)}
    }
    fun clear(){used=true;handle.fill(0)}
}

/** Immutable peer and slot. Re-resolve the operation each time. No change
 * of peer, pairing generation or conversation can silently inherit a draft. */
internal class AcpLinkedChat(private val services:LinkedServices,val slot:Int){
    val channel=services.channel
    private var target:String?=null
    private var cursor=0L
    private var revision=0L
    val rows=MutableStateFlow<List<AcpPublicEntry>>(emptyList())
    val gap=MutableStateFlow(false)
    val running=MutableStateFlow(false)
    suspend fun offer(op:LinkedAcpOp):AcpLinkOffer{
        val reply=services.acp(op,slot)
        try {
            if(reply.size<=32)throw PairFailure("invalid_frame")
            val data=AcpDocuments.raw(reply.decodeToString(32,reply.size,true),14*1024)
            val id=data.text("conversation")
            val dialect=data.field("dialect").toIntOrNull()
            if(id.length>128||data.field("role").toIntOrNull()!=op.code||dialect==null||dialect !in 1..2||
                target!=null&&id!=target)throw PairFailure("identity_changed")
            target=id
            return AcpLinkOffer(op,slot,id,dialect,data.obj("request"),reply.copyOf(32),services)
        }finally{reply.fill(0)}
    }
    suspend fun refresh(){
        repeat(16){
            val grant=offer(LinkedAcpOp.READ)
            val page=Json.decodeFromJsonElement<AcpLinkedPage>(grant.perform(cursor=cursor,revision=revision))
            if(page.cursor<0||page.revision<1||page.rows.size>48)throw PairFailure("invalid_frame")
            val reset=page.gap||revision!=0L&&revision!=page.revision
            var last=if(reset)0L else cursor
            page.rows.forEach{record->
                if(record.id<=last||record.role !in setOf("user","agent")||record.text.length>1500)throw PairFailure("invalid_frame")
                last=record.id
            }
            if(page.cursor!=last||page.more&&page.rows.isEmpty())throw PairFailure("invalid_frame")
            val prior=if(reset) emptyList()else rows.value
            gap.value=gap.value||reset||page.trimmed||prior.size+page.rows.size>256
            rows.value=(prior+page.rows).takeLast(256)
            cursor=page.cursor
            revision=page.revision
            running.value=page.running
            if(!page.more)return
        }
        gap.value=true
    }
}

internal class AcpLinkConnection(
    val pairing:Pairing,val version:String,val address:String,val profile:String,
    private val api:AcpBridge?,private val key:String?,private val viewer:JsonObject?,
) {
    val shared=MutableStateFlow<Int?>(null)
    val canHost get()=api!=null&&viewer!=null
    private suspend fun host(action:String,fields:JsonObjectBuilder.()->Unit={}):JsonObject{
        val endpoint=api?:throw PairFailure("unsupported_capability")
        if(!endpoint.isCurrent())throw PairFailure("identity_changed")
        return endpoint.request("link_$action",viewer){
            put("trust",true)
            putJsonObject("link"){put("portal",key);fields()}
        }.jsonObject
    }
    suspend fun share(slot:Int,read:Boolean,write:Boolean,stop:Boolean,ticket:String,handoff:String){
        require(canHost&&slot in 1..6&&shared.value==null)
        require(read||write||stop||ticket.isNotBlank()||handoff.isNotBlank())
        require(handoff.encodeToByteArray().size<=2048&&!AcpDocuments.sensitive("",handoff))
        val result=host("share"){
            put("slot",slot);put("read",read);put("write",write);put("stop",stop)
            put("ticket",ticket);put("handoff",handoff)
        }
        if(result.field("slot").toIntOrNull()!=slot)throw PairFailure("invalid_frame")
        shared.value=slot
    }
    suspend fun withdraw(){
        val slot=shared.value?:return
        host("withdraw"){put("slot",slot)}
        shared.value=null
    }
    suspend fun keepAlive(){if(api!=null)host("heartbeat")}
    fun linked(channel:PeerConnection,slot:Int)=AcpLinkedChat(pairing.linked(channel,version),slot)
}

// A platform may supply a private Link-only process. The remote client then
// has no local ACP process owner or service-publishing operation.
internal fun interface AcpLinkOnly {
    suspend fun run(binding:LinkBinding,ip:String,port:Int,name:String,vault:IdentityVault,
        connected:suspend (Pairing,String)->Unit)
}

internal class AcpDeviceLink(
    private val directory:File,private val endpoint:()->AcpBridge,
    private val current:()->JsonObject?,
) {
    var vault:IdentityVault?=null
    val open=MutableStateFlow(false)
    val active=MutableStateFlow<AcpLinkConnection?>(null)
    val excerpt=MutableStateFlow<String?>(null)

    internal fun identity():UUID {
        val file=directory.resolve("acp/link/profile")
        if(!file.exists())file.acpReplace(UUID.randomUUID().toString().encodeToByteArray())
        require(file.canonicalFile==file.absoluteFile&&file.length()==36L)
        return UUID.fromString(file.readText())
    }
    /** A UI-owned coroutine owns the entire listener. No startup service,
     * profile redirect, password export or reconnect on another machine. */
    suspend fun use(name:String,bind:String,tcp:Boolean,only:AcpLinkOnly?=null,ready:suspend(AcpLinkConnection)->Unit){
        val signer=vault?:throw PairFailure("identity_unavailable")
        val public=withContext(Dispatchers.IO){
            try{signer.key(IdentityAction.LOAD)}
            catch(e:PairFailure){
                if(e.reason!="identity_missing")throw e
                signer.key(IdentityAction.CREATE)
            }
        }
        val profile=withContext(Dispatchers.IO){identity()}
        val account=current()
        suspend fun run(pair:Pairing,version:String,api:AcpBridge?,key:String?){
            val listener=pair.listen(tcp)
            val versioned=AcpLinkConnection(pair,version,listener.address,profile.toString(),api,key,account)
            if(!active.compareAndSet(null,versioned))throw PairFailure("session_busy")
            try{
                coroutineScope{
                    val heartbeat=launch{
                        while(isActive){
                            delay(15000)
                            if(api!=null&&(!api.isCurrent()||current()!=account))throw PairFailure("identity_changed")
                            versioned.keepAlive()
                        }
                    }
                    try{ready(versioned)}finally{heartbeat.cancel()}
                }
            }finally{active.compareAndSet(versioned,null)}
        }
        if(only!=null){
            val ip=bind.substringBeforeLast(':').removeSurrounding("[","]")
            val port=bind.substringAfterLast(':').toIntOrNull()?:throw PairFailure("invalid_address")
            require(port in 1..65535)
            val binding=LinkBinding(profile,public.identity().hexToByteArray(),System.currentTimeMillis())
            only.run(binding,ip,port,name,signer){pair,version->run(pair,version,null,null)}
            return
        }
        val api=endpoint()
        val info=api.request("link_open"){
            put("trust",true)
            putJsonObject("link"){put("profile",profile.toString());put("bind",bind)}
        }.jsonObject
        val key=info.text("portal")
        suspend fun relay(op:String,data:ByteArray):ByteArray{
            val response=api.request("link_$op"){
                putJsonObject("link"){put("portal",key);put("data",Base64.encode(data))}
            }.jsonObject
            return Base64.decode(response.field("data"))
        }
        val pair=Pairing(name,signer,service={relay("exchange",it)}){relay("pair",it)}
        try {
            withContext(Dispatchers.IO){pair.open()}
            run(pair,info.text("version"),api,key)
        } finally {
            withContext(NonCancellable){
                try{pair.close()}catch(_:Exception){}
                try{api.request("link_close"){putJsonObject("link"){put("portal",key)}}}catch(_:Exception){}
            }
        }
    }
}
