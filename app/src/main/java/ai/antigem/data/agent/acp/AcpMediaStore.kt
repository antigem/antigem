package ai.antigem.data.agent.acp

import ai.antigem.domain.model.ChatAttachment
import ai.antigem.domain.model.ChatMessage
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

@Serializable internal data class AcpPending(
    val items:List<ChatAttachment> = emptyList(),
    val annotations:Map<String,JsonObject> = emptyMap(),
) {
    fun remove(ids:Set<String>,queued:Boolean=false)=copy(items=items.filterNot { it.id in ids },
        annotations=if(queued) annotations else annotations-ids)
    fun note(id:String,priority:Double?,audience:String?,modified:String?=null):AcpPending{
        require(items.any { it.id==id } && (priority==null||priority in 0.0..1.0))
        require(audience==null||audience in listOf("user","assistant"))
        val note=buildJsonObject{
            priority?.let{put("priority",it)}
            modified?.takeIf{it.isNotBlank()}?.let{put("lastModified",java.time.Instant.parse(it).toString())}
            audience?.let{putJsonArray("audience"){add(it)}}
        }
        return copy(annotations=if(note.isEmpty())annotations-id else annotations+(id to note))
    }
}

internal class AcpMediaStore(private val base:File) {
    private fun folder(chat:String):File{
        require(AcpBinding.isAppId(chat))
        return base.canonicalFile.resolve("acp/media/$chat").also { require(it.canonicalFile==it) }
    }

    @Synchronized fun savePending(chat:String,draft:AcpPending) {
        val file=folder(chat).resolve("pending.json")
        require(draft.items.size<=32&&draft.annotations.size<=512)
        if(draft.items.isEmpty()&&draft.annotations.isEmpty()){
            require(!file.exists()||file.delete())
            return
        }
        val bytes=Json.encodeToString(draft).encodeToByteArray()
        require(bytes.size<=4*1024*1024)
        file.acpReplace(bytes)
    }

    @Synchronized fun pending(chat:String):AcpPending {
        val file=folder(chat).resolve("pending.json")
        if(!file.exists())return AcpPending()
        require(file.canonicalFile==file)
        return Json.decodeFromString<AcpPending>(file.inputStream().acpBounded(4*1024*1024).decodeToString(throwOnInvalidSequence=true))
            .also{require(it.items.size<=32&&it.annotations.size<=512)}
    }

    @Synchronized fun activity(chat:String,value:AcpActivity) {
        val file=folder(chat).resolve("activity.json")
        val saved=if(value.branches.visible)value.copy(branches=value.branches.copy(stale=true))else value
        val bytes=Json.encodeToString(saved).encodeToByteArray()
        val bounded=if(bytes.size<=3*1024*1024)bytes else Json.encodeToString(AcpActivity(
            truncated=true,position=value.position,unknown=value.unknown.takeLast(20),
        )).encodeToByteArray()
        file.acpReplace(bounded)
    }

    @Synchronized fun activity(chat:String):AcpActivity {
        val file=folder(chat).resolve("activity.json")
        if(!file.exists())return AcpActivity()
        require(file.canonicalFile==file)
        return Json.decodeFromString<AcpActivity>(file.inputStream().acpBounded(3*1024*1024).decodeToString(throwOnInvalidSequence=true))
    }

    /** Only bytes provided inline may enter this private cache. Ignore any
     * sender-supplied file paths, URLs, identifiers or backing-store names. */
    @Synchronized fun detach(chat:String,rows:List<ChatMessage>):List<ChatMessage>{
        if(rows.none { it.attachments.isNotEmpty() })return rows
        val directory=folder(chat).resolve("bytes")
        require(directory.canonicalFile==directory)
        var stored=directory.listFiles()?.sumOf{it.length()}?:0L
        return rows.map{row->
            if(row.attachments.isEmpty())row else row.copy(attachments=row.attachments.map { media ->
                val raw=media.base64
                if(raw==null) media.copy(localUri=media.localUri?.takeIf{it.matches(Regex("acp-inline:[0-9a-f]{64}"))},url=null)
                else {
                    val bytes=AcpContent.bytes(raw)
                    val id=bytes.acpHash()
                    val path=directory.resolve(id)
                    require(path.canonicalFile==path)
                    val retain=path.exists()||stored+bytes.size<=12*1024*1024
                    if(retain&&!path.exists()){path.acpReplace(bytes);stored+=bytes.size}
                    media.copy(base64=null,url=null,localUri=if(retain)"acp-inline:$id" else null)
                }
            })
        }
    }

    @Synchronized fun inline(chat:String,media:ChatAttachment):ByteArray {
        media.base64?.let { return AcpContent.bytes(it) }
        val key=requireNotNull(media.localUri)
        require(key.matches(Regex("acp-inline:[0-9a-f]{64}")))
        val id=key.substringAfter(':')
        val file=folder(chat).resolve("bytes/$id")
        require(file.canonicalFile==file)
        val data=file.inputStream().acpBounded(AcpContent.MAX_ITEM)
        require(data.acpHash()==id)
        return data
    }

    @Synchronized fun clear(chat:String,keepDraft:Boolean=false) {
        val dir=folder(chat)
        if(!dir.exists())return
        // No recursive deletion through arbitrary entries in a damaged cache.
        val retained=if(keepDraft)pending(chat).items.mapNotNull{it.localUri?.removePrefix("acp-inline:")}.toSet() else emptySet()
        val blobs=dir.resolve("bytes")
        require(blobs.canonicalFile==blobs)
        blobs.listFiles()?.forEach {
            require(it.isFile&&it.canonicalFile==it&&it.name.matches(Regex("[0-9a-f]{64}")))
            if(it.name !in retained)require(it.delete())
        }
        if(retained.isEmpty())require(!blobs.exists()||blobs.delete())
        for(name in listOf("pending.json","activity.json")){
            if(keepDraft && name=="pending.json")continue
            val target=dir.resolve(name)
            require(!target.exists()||target.delete())
        }
        if(!keepDraft || !dir.resolve("pending.json").exists())require(dir.delete())
    }
}
