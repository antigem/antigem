package ai.antigem.data.agent.acp

import ai.antigem.domain.model.ChatAttachment
import ai.antigem.domain.model.ChatMessage
import ai.antigem.i18n.L
import java.net.URI
import kotlin.io.encoding.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable internal data class AcpPromptCaps(
    val image:Boolean=false,val audio:Boolean=false,val resources:Boolean=false,
)
internal class AcpMediaError(val hint:String):IllegalArgumentException()

/** Agent content is data. This projection never opens a URI or a local path,
 * expands a command, evaluates markup, or decodes a platform bitmap. */
internal object AcpContent {
    const val MAX_ITEM=1024*1024
    const val MAX_TOTAL=2*MAX_ITEM
    const val MAX_ITEMS=32
    private val mimePattern=Regex("[a-zA-Z0-9.+_-]{1,80}/[a-zA-Z0-9.+_-]{1,100}")
    private val textTypes=setOf("application/json","application/xml","application/javascript","application/yaml","application/toml")
    private fun check(ok:Boolean) { if (!ok) throw AcpMediaError(L.acp.invalidInput) }
    private fun supports(ok:Boolean) { if (!ok) throw AcpMediaError(L.acp.unsupportedInput) }
    private fun cleanLabel(name:String):String = name.filterNot { it.isISOControl() || it in '\u202a'..'\u202e' ||
        it in '\u2066'..'\u2069' }.take(200).ifBlank { L.acp.content }

    fun link(uri:String,name:String,mime:String?=null):ChatAttachment{
        val parsed=runCatching{URI(uri)}.getOrNull() ?: throw AcpMediaError(L.acp.invalidInput)
        check(uri.length<=4096 && parsed.rawUserInfo==null && !AcpDocuments.sensitive("",uri) &&
            (parsed.scheme=="https" && !parsed.host.isNullOrEmpty() ||
                parsed.scheme=="file" && parsed.host.isNullOrEmpty() && parsed.path?.startsWith('/')==true &&
                parsed.rawFragment==null && parsed.rawQuery==null && parsed.normalize()==parsed &&
                parsed.path.split('/').none { it==".." || it=="." }))
        return ChatAttachment(name=cleanLabel(name),path=uri,mimeType=mime,reference=true)
    }

    fun selected(name:String,mime:String?,data:ByteArray):ChatAttachment{
        if(data.size>MAX_ITEM)throw AcpMediaError(L.acp.fileLimit)
        val type=mime?.substringBefore(';')?.trim()?.lowercase()?.takeIf(mimePattern::matches)?:"application/octet-stream"
        return ChatAttachment(name=cleanLabel(name),path="",base64=Base64.encode(data),mimeType=type,
            isImage=type.startsWith("image/"),isAudio=type.startsWith("audio/"),size=data.size.toLong())
    }

    fun classify(a:ChatAttachment):String=when{
        a.reference -> "resource_link"
        a.isImage -> "image"
        a.isAudio -> "audio"
        a.mimeType?.startsWith("text/")==true||a.mimeType in textTypes -> "text"
        else -> "blob"
    }

    fun bytes(encoded:String):ByteArray{
        check(encoded.length<=((MAX_ITEM+2)/3)*4 && encoded.length%4==0)
        val data=try{Base64.decode(encoded)}catch(_:IllegalArgumentException){throw AcpMediaError(L.acp.invalidInput)}
        check(data.size<=MAX_ITEM&&Base64.encode(data)==encoded)
        return data
    }

    private fun shape(type:String,data:ByteArray):Boolean{
        fun at(s:String,pos:Int=0)=data.size>=pos+s.length&&s.indices.all{(data[pos+it].toInt() and 255)==s[it].code}
        return when(type){
            "image/png"->at("\u0089PNG\r\n\u001a\n")&&data.size>24
            "image/jpeg"->at("\u00ff\u00d8\u00ff")
            "image/gif"->at("GIF8")
            "image/webp"->at("RIFF")&&at("WEBP",8)
            "audio/wav","audio/x-wav","audio/wave"->at("RIFF")&&at("WAVE",8)&&data.size>=44
            "audio/ogg","audio/opus"->at("OggS")
            "audio/flac"->at("fLaC")
            "audio/m4a","audio/mp4","audio/x-m4a"->at("ftyp",4)
            "audio/mp3","audio/mpeg"->at("ID3")||data.size>4&&at("\u00ff")&&(data[1].toInt() and 224)==224
            "audio/webm"->at("\u001aE\u00df\u00a3")
            "audio/aac"->data.size>7&&at("\u00ff")&&(data[1].toInt() and 246)==240
            else->false
        }
    }

    fun blocks(files:List<ChatAttachment>,caps:AcpPromptCaps,annotations:Map<String,JsonObject> = emptyMap()):JsonArray{
        if(files.size>MAX_ITEMS||files.sumOf{it.size.coerceAtLeast(0)}>MAX_TOTAL)throw AcpMediaError(L.acp.fileLimit)
        var total=0
        return buildJsonArray {
            files.forEach { a ->
                val mime=a.mimeType?:"application/octet-stream"
                val kind=classify(a)
                check(mimePattern.matches(mime))
                addJsonObject {
                    annotations[a.id]?.let{put("annotations",it)}
                    if(kind=="resource_link"){
                        val ref=link(a.path,a.name,mime)
                        put("type","resource_link");put("uri",ref.path);put("name",ref.name);put("mimeType",mime)
                    }else{
                        val encoded=a.base64?:throw AcpMediaError(L.acp.invalidInput)
                        val raw=bytes(encoded)
                        check(raw.size.toLong()==a.size)
                        total+=raw.size
                        if(total>MAX_TOTAL)throw AcpMediaError(L.acp.fileLimit)
                        if(kind=="image"||kind=="audio"){
                            supports(if(kind=="image")caps.image else caps.audio)
                            check(shape(mime,raw))
                            put("type",kind);put("data",encoded);put("mimeType",mime)
                        }else{
                            supports(caps.resources)
                            put("type","resource")
                            putJsonObject("resource"){
                                val safe=java.net.URLEncoder.encode(a.name,"UTF-8").replace("+","%20")
                                put("uri","urn:antigem:"+raw.acpHash()+":"+safe)
                                put("mimeType",mime)
                                if(kind=="text"){
                                    val text=try {raw.decodeToString(throwOnInvalidSequence=true)}
                                        catch(_:Exception){throw AcpMediaError(L.acp.invalidInput)}
                                    check('\u0000' !in text)
                                    put("text",text)
                                }else put("blob",encoded)
                            }
                        }
                    }
                }
            }
        }.also { if(it.toString().encodeToByteArray().size>3*MAX_ITEM)throw AcpMediaError(L.acp.fileLimit) }
    }

    data class Display(val text:String,val files:List<ChatAttachment>,val notes:List<String>,val truncated:Boolean=false)
    fun display(content:JsonElement?, renderAttachments: Boolean = false):Display{
        val items=when(content){
            null,JsonNull->emptyList()
            is JsonArray->content
            else->listOf(content)
        }
        val text=StringBuilder()
        val files=mutableListOf<ChatAttachment>()
        val notes=mutableListOf<String>()
        var truncated=items.size>256
        var kept=0
        for(element in items.take(256)){
            val b=element as? JsonObject
            val type=b?.field("type").orEmpty()
            if(b==null){text.append("[…]");continue}
            if("annotations" in b)notes+=b["annotations"].toString().take(2048)
            when(type){
                "text"->text.append(b.field("text"))
                "image","audio","resource","resource_link"->{
                    val value=if(type=="resource")b.obj("resource")else b
                    val mime=cleanLabel(value.field("mimeType").ifBlank { "application/octet-stream" })
                    val uri=value.field("uri").take(4096)
                    val name=cleanLabel(value.field("name").ifBlank { value.field("title").ifBlank { mime } })
                    val raw=value.field(if(type=="resource")"blob" else "data")
                    var payload:String?=null
                    var size=value.field("size").toLongOrNull()?.coerceAtLeast(0)?:0
                    if(raw.isNotBlank()){
                        val decoded=runCatching{bytes(raw)}.getOrNull()
                        if(decoded!=null&&kept+decoded.size<=MAX_TOTAL&&
                            (type=="resource"||shape(mime,decoded))){
                            size=decoded.size.toLong();kept+=decoded.size;payload=raw
                        }else truncated=true
                    }
                    if(type=="resource"&&"text" in value)text.append(value.field("text"))
                    else if (renderAttachments && payload != null && files.size < MAX_ITEMS &&
                        (type == "image" || type == "audio")) {
                        // The attachment itself renders in the feed. Separate adjacent text
                        // chunks without displaying a synthetic [image/png] chat message.
                        if (text.isNotEmpty() && text.last() != '\n') text.append('\n')
                    } else text.append("\n[").append(name).append("]\n")
                    if(files.size<MAX_ITEMS) files+=ChatAttachment(name=name,path=uri,isImage=type=="image",isAudio=type=="audio",
                        mimeType=mime,base64=payload,size=size,reference=type=="resource_link")
                    else truncated=true
                }
                else->text.append("\n[").append(L.acp.unsupportedBlock).append(" · ").append(cleanLabel(type)).append("]\n")
            }
            if(text.length>256000){text.setLength(256000);truncated=true;break}
        }
        return Display(text.toString(),files,notes,truncated)
    }

    private val secretLine=Regex("""(?i)\b(bearer\s+\S+|(?:password|secret|token|api[_-]?key|authorization)\s*[:=]\s*\S+|(?:sk-|ghp_|xox[baprs]-)[\w-]{10,})""")
    fun visible(text:String):String=buildString(text.length) {
        for (c in text) append(if (c in '\u202a'..'\u202e'||c in '\u2066'..'\u2069'||c.isISOControl() && c!='\n' && c!='\t') '\ufffd' else c)
    }
    fun export(rows:List<ChatMessage>,label:String):String=rows.joinToString("\n\n") { row ->
        val name=if (row.role==ai.antigem.domain.model.MessageRole.USER) L.acp.user else label
        visible(name)+"\n"+secretLine.replace(visible(row.content),"[•••]")
    }
}
