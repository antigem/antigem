package ai.antigem.data.agent.acp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable internal data class AcpFileView(
    val path:String, val source:String, val encoding:String, val endings:String,
    val before:String, val after:String, val read:String, val revision:String, val review:String,
    val create:Boolean, val sensitive:Boolean, val receipt:String="", val outcome:String="",
) {
    val undo get()=source=="checkpoint"
    val removal get()=undo && create
    val replacement get()=(if(encoding=="UTF-8 BOM") "\uFEFF" else "")+after
}

internal data class AcpBuffer(
    val path:String, val original:String, val text:String, val dirty:Boolean,
    val conflict:Boolean=false, val readOnly:Boolean=false, val external:Boolean=false,
)

internal interface AcpEditorFiles {
    fun get(path:String):AcpBuffer?
    fun update(view:AcpFileView) {}
}

internal class AcpFileReview(
    val view:AcpFileView, val decision:AcpDecision?, internal val editor:JsonObject, internal val viewer:JsonObject,
)

/** File previews never enter the conversation reducer. Both clients re-read
 * editor state on approval and the owner independently rechecks disk state. */
internal class AcpFiles(
    private val api:AcpBridge, private val scope:()->JsonObject,
    private val inbox:()->AcpInbox?, private val refresh:suspend ()->Unit,
    private val tabs:AcpEditorFiles=AcpEditors,
) {
    val status=MutableStateFlow<String?>(null)
    private fun decision(d:AcpDecision) {
        if(d.kind !in setOf("file_read","file_write") || d.path.isBlank() ||
            inbox()?.pending?.contains(d)!=true) throw AcpFailure("stale")
    }

    private suspend fun editor(path:String,write:Boolean,draft:Boolean,remove:Boolean=false):JsonObject {
        if(path.contains("://"))throw AcpFailure("file_uri")
        val tab=tabs.get(path)
        if(tab!=null){
            if(tab.external)throw AcpFailure("file_uri")
            if(tab.conflict)throw AcpFailure("file_conflict")
            if(write && (tab.dirty || tab.readOnly)) throw AcpFailure("file_unsaved")
            if(remove)throw AcpFailure("file_open")
        }
        if(draft && (write || tab?.dirty != true))throw AcpFailure("file_editor")
        return withContext(Dispatchers.Default) {
            buildJsonObject {
                put("source",if(draft)"editor" else "disk")
                if(tab!=null){
                    // Only the explicitly selected draft may leave the editor.
                    if(draft && tab.text.encodeToByteArray().size>256*1024)throw AcpFailure("file_format")
                    put("revision",listOf(tab.path,tab.original.encodeToByteArray().acpHash(),
                        tab.text.encodeToByteArray().acpHash(),tab.dirty.toString()).joinToString("\u0000").encodeToByteArray().acpHash())
                    if(draft)put("content",tab.text)
                }
            }
        }
    }

    private suspend fun operate(
        action:String,viewer:JsonObject,path:String,d:AcpDecision?,buffer:JsonObject,
        review:String?=null,extra:Boolean=false,
    ):AcpFileView{
        if(viewer!=scope())throw AcpFailure("stale")
        d?.let(::decision)
        val result=api.request(action,viewer){
            if(d!=null){
                put("ticket",d.ticket)
                putJsonObject("answer"){put("proof",d.proof)}
            }
            if(review!=null)put("trust",true)
            putJsonObject("file"){
                put("editor",buffer)
                if(d==null)put("path",path)
                if(review!=null)put("review",review)
                if(extra)put("extra",true)
            }
        }
        if(viewer!=scope())throw AcpFailure("stale")
        val view=Json.decodeFromJsonElement<AcpFileView>(result)
        if(view.path!=path || view.review.isBlank() ||
            view.source!=(if(d==null)"checkpoint" else buffer.text("source")))throw AcpFailure("file_revision")
        return view
    }

    suspend fun preview(d:AcpDecision,draft:Boolean=false):AcpFileReview {
        decision(d)
        val viewer=scope()
        val buffer=editor(d.path,d.kind=="file_write",draft)
        val view=operate("file_preview",viewer,d.path,d,buffer)
        return AcpFileReview(view,d,buffer,viewer)
    }
    suspend fun checkpoint(path:String):AcpFileReview {
        val viewer=scope()
        val buffer=editor(path,true,false)
        val view=operate("file_checkpoint_preview",viewer,path,null,buffer)
        return AcpFileReview(view,null,buffer,viewer)
    }
    suspend fun apply(review:AcpFileReview,extra:Boolean=false):AcpFileView{
        val d=review.decision
        val v=review.view
        if(v.sensitive && !extra) throw AcpFailure("file_editor")
        val write=d?.kind!="file_read"
        val latest=editor(v.path,write,v.source=="editor",v.removal)
        if(latest!=review.editor)throw AcpFailure("file_editor")
        // The peer can consume the answer and close the sheet before the
        // HTTP response arrives. Finish syncing this approved operation.
        return withContext(NonCancellable) {
            try { complete(review,extra,latest) }
            catch(e:AcpFailure) {
                if(write)status.value=e.reason
                throw e
            }
        }
    }
    private suspend fun complete(review:AcpFileReview,extra:Boolean,latest:JsonObject):AcpFileView {
        val d=review.decision
        val v=review.view
        val write=d?.kind!="file_read"
        try {
            val result=operate(if(d==null)"file_checkpoint_restore" else "file_apply",
                review.viewer,v.path,d,latest,v.review,extra)
            if(write){
                if(result.outcome !in setOf("applied","recovered","unchanged") ||
                    v.replacement!=result.replacement || v.removal!=result.removal)throw AcpFailure("file_uncertain")
                if(!result.removal)tabs.update(result)
                status.value=result.outcome
            }
            return result
        }catch(e:AcpFailure){
            if(write && e.reason in setOf("offline","empty","limit","stale","invalid_result")) throw AcpFailure("file_uncertain")
            throw e
        }finally{
            try {refresh()}catch(e:CancellationException){throw e}catch(_:Exception){}
        }
    }
    suspend fun withdraw(choice:String) {
        require(choice=="read"||choice=="write")
        api.request("file_withdraw",scope()){put("choice",choice);put("trust",true)}
        refresh()
    }
    suspend fun changes():List<String> {
        val viewer=scope()
        val items=api.request("file_checkpoints",viewer).jsonObject.list("paths").map { it.jsonPrimitive.content }
        if(viewer!=scope())throw AcpFailure("stale")
        return items
    }
}

/** A single exact hunk with common leading/trailing lines collapsed. No
 * quadratic diff or hidden ANSI, bidi, zero-width or newline-only changes. */
internal object AcpFileDiff {
    fun visible(raw:String)=buildString {
        for(c in raw)when {
            c=='\r' -> append("\\r")
            c=='\n' -> append("\\n\n")
            c=='\t' -> append("\\t")
            c=='\\' -> append("\\\\")
            c.isISOControl() || Character.getType(c)==Character.FORMAT.toInt() ||
                c=='\u2028' || c=='\u2029' -> append("\\u"+c.code.toString(16).padStart(4,'0'))
            else -> append(c)
        }
    }
    fun hunk(a:String,b:String):String{
        if(a==b)return ""
        fun lines(s:String)=if(s.isEmpty())emptyList() else visible(s).split('\n').dropLastWhile{it.isEmpty()}
        val before=lines(a)
        val after=lines(b)
        val shared=minOf(before.size,after.size)
        var start=0
        while(start<shared && before[start]==after[start])start++
        var end=0
        while(end<shared-start && before[before.lastIndex-end]==after[after.lastIndex-end])end++
        return buildString{
            appendLine("@@ -${start+1},${before.size-start-end} +${start+1},${after.size-start-end} @@")
            for(i in start until before.size-end)appendLine("- "+before[i])
            for(i in start until after.size-end)appendLine("+ "+after[i])
        }
    }
    fun pages(s:String,size:Int=4096):List<String>{
        require(size>=2)
        return buildList {
            var pos=0
            while(pos<s.length){
                var stop=(pos+size).coerceAtMost(s.length)
                if(stop<s.length && s[stop-1].isHighSurrogate())stop--
                add(s.substring(pos,stop))
                pos=stop
            }
        }
    }
}
