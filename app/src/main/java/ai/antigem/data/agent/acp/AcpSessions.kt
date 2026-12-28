package ai.antigem.data.agent.acp

import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.MessageRole
import ai.antigem.domain.model.ToolCall
import ai.antigem.domain.model.ToolType
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

internal data class AcpLocalItem(
    val binding: AcpBinding, val profile: String, val title: String, val hidden: Boolean, val interrupted: Boolean,
)

/** Saved display data is independent of native listing, leases and grants.
 * Keep the pre-ACP10 identity schema readable with an older app. */
internal class AcpLocalIndex(private val root: File) {
    @Serializable private data class Entry(val title: String = "", val hidden: Boolean = false, val nonce: String? = null)
    private val file get() = root.resolve("acp/local-history.json")
    private fun read(): Map<String,Entry> {
        if (!file.exists()) return emptyMap()
        val text = file.inputStream().acpBounded(8*1024*1024).decodeToString(throwOnInvalidSequence = true)
        return Json.decodeFromString<Map<String,Entry>>(text).also { items ->
            require(items.size <= 50000 && items.all { AcpBinding.isAppId(it.key) && it.value.title.length <= 256 })
        }
    }

    private fun update(chat: String, block: (Entry) -> Entry) {
        require(AcpBinding.isAppId(chat))
        val data = read()
        val next = data + (chat to block(data[chat] ?: Entry()))
        val bytes = Json.encodeToString(next).encodeToByteArray()
        require(bytes.size <= 8*1024*1024)
        file.acpReplace(bytes)
    }
    @Synchronized fun title(chat: String, title: String) {
        require(title.isNotBlank() && title.length <= 256 && title.none(Char::isISOControl))
        update(chat) { it.copy(title = title) }
    }
    @Synchronized fun hidden(chat: String, on: Boolean) = update(chat) { it.copy(hidden=on) }
    @Synchronized fun pending(chat: String, nonce: String, suggestion: String) {
        require(nonce.isNotBlank() && nonce.length <= 256)
        update(chat) {
            it.copy(nonce = nonce, title = it.title.ifBlank { suggestion.filterNot(Char::isISOControl).take(60) })
        }
    }
    @Synchronized fun settle(chat: String, nonce: String) = update(chat) {
        if (it.nonce==nonce) it.copy(nonce=null) else it
    }
    @Synchronized fun nonce(chat: String) = read()[chat]?.nonce
    @Synchronized fun list(db: AcpIdentityStore): List<AcpLocalItem> {
        val info = read()
        val labels = db.profiles().associate { it.id to it.label }
        return db.bindings().asSequence().filter { it.parent==null && it.peer!=null }.map { b ->
            val meta = info[b.chat] ?: Entry()
            val name = labels[b.profile] ?: "ACP"
            AcpLocalItem(b,name,meta.title.ifBlank { name },meta.hidden,meta.nonce!=null)
        }.sortedByDescending { it.binding.createdAt }.toList()
    }
}

internal data class AcpSessionPage(
    val entries: List<JsonObject> = emptyList(),
    val more: Boolean = false,
    val loop: Boolean = false,
)

internal class AcpAgentSessions(
    val opening: AcpOpening, val viewer: JsonObject, val authenticated: Boolean,
    val candidates: List<AcpLocalItem>,
) {
    val api = opening.check.api
    val page = MutableStateFlow(AcpSessionPage())
    val capabilities = MutableStateFlow(JsonObject(emptyMap()))
    fun supports(key: String) = capabilities.value[key] == JsonPrimitive(true)

    suspend fun request(op: String, id: String = "", parameters: JsonObjectBuilder.() -> Unit = {}): JsonObject {
        require(op in setOf("capabilities","list","restore","delete","rename"))
        return api.request("session_$op",viewer) {
            put("nonce",UUID.randomUUID().toString())
            put("trust",op !in listOf("capabilities","list"))
            putJsonObject("session") {
                if (id.isNotBlank()) put("id",id)
                parameters()
            }
        }.jsonObject
    }

    suspend fun refresh(next: Boolean = false) {
        if (!next) {
            capabilities.value = request("capabilities")
            if (!supports("list")) return
        } else require(page.value.more)
        val response = request("list") { put("next",next) }
        val old = if (next) page.value.entries else emptyList()
        val entries = (old + response.list("sessions").map { it.jsonObject }).associateBy { it.text("sessionId") }
        page.value = AcpSessionPage(entries.values.toList(),response["more"]==JsonPrimitive(true),response["loop"]==JsonPrimitive(true))
    }

    suspend fun rename(id: String, title: String) {
        require(supports("rename") && title.isNotBlank())
        val actual = request("rename",id) { put("title",title) }.field("title")
        page.value = page.value.copy(entries=page.value.entries.map { if (it.text("sessionId")==id) it.putText("title",actual) else it })
    }
    suspend fun delete(id: String) {
        require(supports("delete"))
        request("delete",id)
        page.value = page.value.copy(entries=page.value.entries.filterNot { it.text("sessionId")==id })
    }

    fun compatible(row: JsonObject): Boolean {
        val reported = row.list("additionalDirectories")
        return row.field("cwd")==opening.check.report.field("cwd") &&
            (reported.isEmpty() || reported == opening.check.report.list("roots"))
    }

    suspend fun restore(id: String, replay: Boolean): JsonObject {
        val row = page.value.entries.firstOrNull { it.text("sessionId")==id }
        require(if (replay) supports("replay") else supports("resume"))
        if (row == null) require(candidates.any { it.binding.peer == id }) else require(compatible(row))
        return request("restore",id) { put("saved",row==null);put("replay",replay) }
    }
}

/** One new reducer per restoration. Original history is immutable and
 * callbacks are intentionally absent from the input type. */
internal class AcpReplay(private val root: String, private val chat: String, private val preview: AcpTimeline?) {
    private val speakers = mutableMapOf<String,String>()
    fun restore(setup: JsonObject): List<ChatMessage> {
        require(setup.text("session")==root)
        var rows = emptyList<ChatMessage>()
        for (value in setup.list("updates")) {
            val item = value.jsonObject
            val session = item.text("session")
            val u = item.obj("update")
            if (preview!=null) rows = preview.apply(session,u,rows,restoring=true)
            else if (session == root) rows = v1(rows,u)
            require(rows.size <= 512)
        }
        return rows.map { it.copy(isStreaming=false) }
    }

    private fun v1(rows: List<ChatMessage>,u: JsonObject): List<ChatMessage> {
        val kind = u.field("sessionUpdate")
        if (kind=="tool_call" || kind=="tool_call_update") {
            val id = u.text("toolCallId")
            val index = rows.indexOfLast { r -> r.toolCalls.any { it.id==id } }
            val existing = rows.getOrNull(index)?.toolCalls?.find { it.id==id }
            val tool = (existing ?: ToolCall(id=id,name="ACP",toolType=ToolType.UNKNOWN,command="")).copy(
                command=u.field("title").ifBlank { existing?.command.orEmpty() },
                status=when(u.field("status")){
                    "completed" -> "SUCCESS"
                    "failed" -> "FAILED"
                    else -> existing?.status ?: "TERMINATED"
                },
            )
            val i = if (index>=0) index else rows.lastIndex.takeIf { rows.lastOrNull()?.role==MessageRole.ASSISTANT } ?: rows.size
            val row = rows.getOrNull(i) ?: ChatMessage(conversationId=chat,role=MessageRole.ASSISTANT,content="")
            val next = row.copy(toolCalls=if (existing==null) row.toolCalls+tool else row.toolCalls.map { if (it.id==id) tool else it })
            return if (i==rows.size) rows+next else rows.toMutableList().apply { set(i,next) }
        }
        val role = when (kind) {
            "agent_message_chunk" -> MessageRole.ASSISTANT
            "user_message_chunk" -> MessageRole.USER
            else -> return rows
        }
        val message = u.field("messageId")
        val old = if (message.isBlank()) rows.lastOrNull()?.takeIf { it.role==role }
            else rows.firstOrNull { it.id==speakers[message] && it.role==role }
        val item = old ?: ChatMessage(conversationId=chat,role=role,content="")
        if (message.isNotBlank()) speakers[message]=item.id
        val text = item.content + u.obj("content").field("text")
        require(text.length <= 256000)
        val copy = item.copy(content=text)
        return if (old==null) rows+copy else rows.map { if (it.id==copy.id) copy else it }
    }
}
