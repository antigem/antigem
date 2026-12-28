package ai.antigem.data.agent.acp

import java.net.URI
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable internal data class AcpDecisionChoice(
    val optionId:String,val name:String,val kind:String,
) {
    val persistent get()=kind=="allow_always"||kind=="reject_always"
    val known get()=persistent||kind=="allow_once"||kind=="reject_once"
}

@Serializable internal data class AcpDecision(
    val ticket:String,val proof:String,val kind:String,val title:String,
    val created:Long,val expires:Long,val session:String="",val request:String="",
    val description:String="",val tool:String="",val terminal:String="",
    val path:String="",val start:Long?=null,val limit:Long?=null,
    val subject:JsonObject?=null,val form:JsonObject?=null,
    val options:List<AcpDecisionChoice> = emptyList(),val url:String="",val host:String="",
)

@Serializable internal data class AcpInbox(
    val chat:String,val generation:String,val root:String,val profile:String,val account:String,
    val workspace:String,val host:String,val persistent:Boolean,val pending:List<AcpDecision>,
    val filesRead:Boolean=false,val filesWrite:Boolean=false,val terminal:Boolean=false,
)

internal object AcpAnswers {
    fun defaults(d:AcpDecision):JsonObject=buildJsonObject{
        for(row in d.form?.list("fields").orEmpty()){
            val field=row.jsonObject
            field["default"]?.takeIf{it!=JsonNull}?.let{put(field.text("key"),it)}
        }
    }

    // Working text stays in memory until review. No answer is inferred from
    // a blank optional field, and decimal/integer/false retain their JSON type.
    fun review(d:AcpDecision,input:JsonObject):JsonObject=buildJsonObject{
        val schema=requireNotNull(d.form)
        val known=mutableSetOf<String>()
        for(row in schema.list("fields")){
            val field=row.jsonObject
            val key=field.text("key")
            known+=key
            val item=input[key]
            if(item==null){require(field.field("required")!="true");continue}
            when(field.field("type")){
                "boolean" -> {
                    require(!item.jsonPrimitive.isString&&item.jsonPrimitive.booleanOrNull!=null)
                    put(key,item)
                }
                "number","integer"->{
                    val s=item.jsonPrimitive.content
                    val number=s.toDouble()
                    require(number.isFinite())
                    val min=field.field("minimum").toDoubleOrNull()
                    val max=field.field("maximum").toDoubleOrNull()
                    require((min==null||number>=min)&&(max==null||number<=max))
                    if (field.field("type")=="integer") {
                        val n=s.toLong()
                        require(n in -9007199254740991L..9007199254740991L)
                        put(key,n)
                    } else put(key,number)
                }
                "string" -> {
                    val s=item.jsonPrimitive
                    require(s.isString && !AcpDocuments.sensitive("",s.content))
                    val count=s.content.codePointCount(0,s.content.length)
                    require(count in (field.field("minLength").toIntOrNull()?:0)..(field.field("maxLength").toIntOrNull()?:65536))
                    val choices=field.list("choices")
                    require(choices.isEmpty()||choices.any{it.jsonObject.field("const")==s.content})
                    put(key,item)
                }
                "array" -> {
                    val list=item.jsonArray
                    require(list.size in (field.field("minItems").toIntOrNull()?:0)..(field.field("maxItems").toIntOrNull()?:512))
                    require(list.distinct().size==list.size&&list.all{v ->field.list("choices").any{it.jsonObject["const"]==v}})
                    put(key,list)
                }
                else -> throw IllegalArgumentException()
            }
        }
        require(input.keys.all{it in known})
    }
}

/** A dialog can disappear or rotate without losing the pending host tickets.
 * No approval, URL or typed form is placed in saved state, history or intents. */
internal class AcpDecisions(
    private val api:AcpBridge, private val viewer:()->JsonObject,
    private val changed:(AcpInbox)->Unit = {},
) {
    val inbox=MutableStateFlow<AcpInbox?>(null)
    val open=MutableStateFlow(false)
    val answers=MutableStateFlow<Map<String,JsonObject>>(emptyMap())
    val selected=MutableStateFlow<String?>(null)
    val children=AcpChildControls(api,::scope)
    val mcp=AcpMcpServices(api,::scope)
    val jobs=AcpJobs(api,::scope,{inbox.value?.pending.orEmpty()},{refresh()})
    val files=AcpFiles(api,::scope,{inbox.value},{refresh()})
    private val serial=Mutex()
    private var closed=false

    fun clear(){
        closed=true
        open.value=false
        answers.value=emptyMap()
        selected.value=null
        inbox.value=null
    }

    private fun scope():JsonObject {
        if (closed||!api.isCurrent())throw AcpFailure("stale")
        return viewer()
    }

    suspend fun refresh()=serial.withLock{
        val target=scope()
        val data=Json.decodeFromJsonElement<AcpInbox>(api.request("decisions",target))
        if (scope()!=target||target.field("chat")!=data.chat||target.field("generation")!=data.generation)throw AcpFailure("stale")
        require(data.pending.distinctBy{it.ticket}.size==data.pending.size)
        val valid=data.pending.associateBy{it.ticket}
        answers.update { prior -> prior.filterKeys { it in valid } }
        if(selected.value !in valid)selected.value=data.pending.firstOrNull()?.ticket
        if(valid.isEmpty()) open.value=false
        inbox.value=data
        changed(data)
    }

    fun edit(d:AcpDecision,values:JsonObject){
        require(d.kind=="form" && inbox.value?.pending?.contains(d)==true)
        answers.update { it+(d.ticket to values) }
    }
    fun select(index:Int){
        val list=inbox.value?.pending.orEmpty()
        if(list.isNotEmpty())selected.value=list[index.coerceIn(0,list.lastIndex)].ticket
    }

    suspend fun answer(
        d:AcpDecision, action:String, option:AcpDecisionChoice?=null, remember:Boolean=false,
        form:JsonObject?=null, opener:((String)->Unit)?=null,
    ){
        val target=scope()
        if (inbox.value?.pending?.contains(d)!=true) throw AcpFailure("stale")
        if(action=="select"){
            require(option!=null && option in d.options && option.known)
            require(!option.persistent||remember&&inbox.value?.persistent==true)
        }
        suspend fun respond(choice:String):JsonObject{
            if(scope()!=target)throw AcpFailure("stale")
            return api.request("decision_answer",target){
                put("trust",true);put("ticket",d.ticket)
                putJsonObject("answer"){
                    put("proof",d.proof)
                    put("action",choice)
                    if(choice=="select"){put("option",requireNotNull(option).optionId);put("persistent",remember)}
                    if(choice=="accept"&&d.kind=="form")put("values",AcpAnswers.review(d,requireNotNull(form)))
                }
            }.jsonObject
        }
        try{
            if(action=="accept"&&d.kind=="url"){
                val show=requireNotNull(opener)
                val address=respond("open").text("url")
                try {
                    val uri=URI(address)
                    if(address!=d.url||uri.scheme!="https"||uri.host.isNullOrBlank()||uri.rawAuthority!=d.host||
                        uri.rawUserInfo!=null||uri.rawFragment!=null)throw AcpFailure("browser")
                    show(address)
                }catch(e:Exception){
                    withContext(NonCancellable){try{respond("cancel")}catch(_:Exception){}}
                    throw AcpFailure("browser")
                }
            }
            respond(action)
        }finally{
            if(!closed){
                try{refresh()}catch(e:CancellationException){throw e}catch(_:Exception){open.value=false}
            }
        }
    }
}
