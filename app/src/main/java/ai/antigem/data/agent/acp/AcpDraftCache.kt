package ai.antigem.data.agent.acp

import java.io.File
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable internal data class AcpTextDraft(val text: String, val anchor: Int = text.length, val cursor: Int = anchor) {
    init { require(text.length<=100000 && anchor in 0..text.length && cursor in 0..text.length) }
}

/** Per-chat private text, independent of the send journal. Coalesce writes
 * for the same chat. A pending receipt is never turned into a queued send. */
internal class AcpDraftCache(
    private val root: File, private val scope: CoroutineScope, private val io: CoroutineDispatcher,
    private val report: () -> Unit,
) {
    private val recent = LinkedHashMap<String,AcpTextDraft>()
    private val queued = LinkedHashMap<String,AcpTextDraft>()
    private var flush: Job? = null
    private var closed = false
    private val files = Any()
    private fun path(chat: String): File {
        require(AcpBinding.isAppId(chat))
        return root.resolve("acp/composer/$chat.json")
    }
    @Synchronized fun current(id: String) = queued[id] ?: recent[id]

    @Synchronized fun change(id: String, value: AcpTextDraft) {
        require(AcpBinding.isAppId(id))
        if (closed || current(id)==value) return
        if (id !in queued && queued.size>=32) {report();return}
        recent.remove(id)
        recent[id]=value
        if (recent.size>32) recent.remove(recent.keys.first())
        queued[id]=value
        if (flush==null) flush=scope.launch(io) {delay(300);drain()}
    }

    suspend fun read(id: String): AcpTextDraft? = withContext(io) {
        current(id) ?: synchronized(files) {
            val file = path(id)
            if (file.exists()) Json.decodeFromString<AcpTextDraft>(
                file.inputStream().acpBounded(700000).decodeToString(throwOnInvalidSequence=true)
            ) else null
        }
    }

    private fun drain() {
        synchronized(files) {
            while (true) {
                val pair = synchronized(this) {
                    val item = queued.entries.firstOrNull()
                    if (item==null) { flush=null; return }
                    item.key to item.value
                }
                try {
                    val f=path(pair.first)
                    if (pair.second.text.isEmpty()) {
                        if (f.exists() && !f.delete()) throw IOException()
                    } else f.acpReplace(Json.encodeToString(pair.second).encodeToByteArray())
                } catch (_: Exception) { report() }
                synchronized(this) { if (queued[pair.first]==pair.second) queued.remove(pair.first) }
            }
        }
    }

    @Synchronized fun close() {
        closed=true
        flush?.cancel()
        if (queued.isNotEmpty()) scope.launch(io+NonCancellable) { drain() }
    }
}
