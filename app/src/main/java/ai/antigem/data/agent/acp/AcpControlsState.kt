package ai.antigem.data.agent.acp

import ai.antigem.data.remote.SlashCommandItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable internal data class AcpChoice(
    val id:String, val name:String, val description:String="", val group:String="", val groupName:String="",
)
@Serializable internal data class AcpSetting(
    val id:String, val type:String, val name:String, val category:String="", val description:String="",
    val value:JsonPrimitive?=null, val choices:List<AcpChoice> = emptyList(), val legacy:Boolean=false,
) {
    val current get()=choices.firstOrNull { it.id==value?.content }?.name ?: value?.content.orEmpty()
    val writable get()=type=="select"||type=="boolean"
    fun allows(selection:JsonPrimitive):Boolean = when(type){
        "select" -> selection.isString && choices.any { it.id==selection.content }
        "boolean" -> !selection.isString && selection.booleanOrNull!=null
        else -> false
    }

    fun preference(selection:JsonPrimitive, required:Boolean=false):JsonObject{
        require(allows(selection))
        return buildJsonObject {
            put("configId",id)
            put(if(type=="boolean") "value" else "choice",selection)
            put("required",required)
        }
    }
    fun matches(query:String)=listOf(name,id,description,category,current).any { it.contains(query,true) } ||
        choices.any { listOf(it.id,it.name,it.description,it.groupName).any { word->word.contains(query,true) } }
}

@Serializable internal data class AcpCommand(
    val name:String,val description:String,val argument:Boolean=false,val hint:String="",
){
    fun text(args:String):String {
        require(name.isNotEmpty()&&!name.startsWith("/")&&name.none(Char::isWhitespace))
        return "/$name"+if (args.isEmpty()) "" else " $args"
    }
    fun item()=SlashCommandItem(name,"/$name","ACP · "+description,type="command",argumentHint=hint)
}

@Serializable internal data class AcpControlsState(
    val revision:Long=0,val options:List<AcpSetting> = emptyList(),val commands:List<AcpCommand> = emptyList(),
    val ignored:List<JsonObject> = emptyList(),val missing:List<String> = emptyList(),val held:Boolean=false,
) {
    val model get()=options.firstOrNull { it.category=="model" && it.writable }?.current
    fun findCommand(text:String):AcpCommand? {
        if (!text.startsWith('/')) return null
        val name=text.drop(1).takeWhile { !it.isWhitespace() }
        return commands.firstOrNull { it.name==name }
    }
    fun collides(text:String,localNames:Collection<String>):Boolean {
        val cmd=findCommand(text) ?: return false
        return localNames.any { local -> cmd.name.equals(local,true) || local=="plu" && cmd.name.startsWith("plu:") }
    }
    fun complete(text:String):List<AcpCommand> {
        if (!text.startsWith("/")||text.any(Char::isWhitespace))return emptyList()
        val name=text.drop(1)
        return commands.filter { it.name.startsWith(name,true) }.take(24)
    }

    companion object {
        private val codec=Json { ignoreUnknownKeys=true }
        fun decode(raw:JsonObject)=codec.decodeFromJsonElement<AcpControlsState>(raw).also {
            require(it.revision>=0&&it.options.distinctBy { item -> item.id }.size==it.options.size)
            require(it.commands.distinctBy { cmd -> cmd.name }.size==it.commands.size)
        }
    }
}

internal fun JsonObject.withAcpDefault(setting:AcpSetting, selection:JsonPrimitive, required:Boolean):JsonObject {
    val others=list("options").filterNot { it.jsonObject.field("configId")==setting.id }
    val next=putValue("options",JsonArray(others+setting.preference(selection,required)))
    return if (setting.category=="model") next.putValue("model",null) else next
}
