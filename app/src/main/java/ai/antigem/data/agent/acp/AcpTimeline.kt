package ai.antigem.data.agent.acp

import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.MessageRole
import ai.antigem.domain.model.ToolCall
import ai.antigem.domain.model.ToolType
import kotlinx.serialization.json.*

/** One preview session. Keep server IDs out of the application's ID namespace.
 * Only foreground completion on the root can release a submitted queue item. */
internal class AcpTimeline(private val root: String, private val chat: String) {
    data class Child(val parent: String, val title: String?, val canCancel: Boolean)
    private val childMap = mutableMapOf<String, Child>()
    val children: Map<String, Child> get() = childMap.toMap()
    private val userIds = mutableMapOf<String, String>()
    private val agentIds = mutableMapOf<String, String>()
    private val echoes = mutableMapOf<String,AcpContent.Display>()
    private val canonical = mutableSetOf<String>()
    private val directed = mutableMapOf<Pair<String, String>, String>()
    private var active = false
    var state = "idle"
        private set
    var epoch = 0L
        private set
    var background: List<JsonElement>? = null
        private set

    fun inserted(id: String, local: String, rows: List<ChatMessage>): List<ChatMessage> {
        require(id.length <= 1024 && userIds.getOrPut(id) { local } == local)
        val content = echoes.remove(id) ?: return rows
        canonical+=id
        return rows.map { if (it.id == local && it.role == MessageRole.USER) it.copy(content=content.text,attachments=content.files) else it }
    }

    private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
    private fun joined(u: JsonObject,before: String="",files:List<ai.antigem.domain.model.ChatAttachment> = emptyList()):AcpContent.Display {
        val packet=u["content"] ?: return AcpContent.Display(before,files,emptyList())
        val part=AcpContent.display(packet)
        if(packet !is JsonObject) return part
        val text=before+part.text
        val media=files+part.files
        require(text.length<=256000 && media.size<=32 && media.sumOf{it.base64?.length?:0}<=3*1024*1024)
        return part.copy(text=text,files=media)
    }

    private fun text(u: JsonObject, previous: String): String {
        val result = when (val block = u["content"]) {
            null -> previous
            JsonNull -> ""
            is JsonObject -> previous + block.string("text").orEmpty()
            is JsonArray -> block.joinToString("") { it.jsonObject.string("text").orEmpty() }
            else -> error("Invalid ACP content")
        }
        require(result.length <= 256000)
        return result
    }

    fun apply(session: String, u: JsonObject, rows: List<ChatMessage>, restoring: Boolean = false): List<ChatMessage> {
        require(session == root || session in childMap)
        val tag = u.text("sessionUpdate")
        if (tag == "subagent_update") {
            val id = u.text("sessionId")
            val old = childMap[id]
            require(id != root && id != session && (old == null || old.parent == session))
            require(old != null || childMap.size < 127)
            val title = if ("title" in u) u.string("title") else old?.title
            val cancel = if ("capabilities" in u) (u["capabilities"] as? JsonObject)?.get("cancel") is JsonObject
                else old?.canCancel == true
            childMap[id] = Child(session, title, cancel)
            return rows
        }
        if (tag == "session_message" || tag == "session_message_chunk") {
            val key = session to u.text("messageId")
            require(directed.size < 128 || key in directed)
            directed[key] = text(u, directed[key].orEmpty())
            return rows
        }
        if (session != root) return rows
        when (tag) {
            "state_update" -> {
                state = when (val current = u.string("state")) {
                    "running", "requires_action" -> {
                        if (!active) epoch++
                        active = true
                        current
                    }
                    "idle" -> { active = false; "idle" }
                    else -> "unknown"
                }
                background = u["background"] as? JsonArray
                return rows
            }
            "user_message", "user_message_chunk" -> {
                val id = u.text("messageId")
                val appId = userIds[id]
                if (appId == null && restoring) {
                    val part=joined(u)
                    val user = ChatMessage(conversationId=chat,role=MessageRole.USER,content=part.text,attachments=part.files)
                    userIds[id]=user.id
                    canonical+=id
                    return rows+user
                }
                if (appId == null) {
                    require(echoes.size < 16 || id in echoes)
                    val old=echoes[id]
                    echoes[id] = joined(u, old?.text.orEmpty(), old?.files.orEmpty())
                    return rows
                }
                val first=canonical.add(id)
                return rows.map {
                    if(it.id!=appId) it else {
                        val packet=if(first) joined(u) else joined(u,it.content,it.attachments)
                        it.copy(content=packet.text,attachments=packet.files)
                    }
                }
            }
            "agent_message", "agent_message_chunk" -> {
                val id = u.text("messageId")
                var current = rows.find { it.id == agentIds[id] }
                if (current == null) {
                    require(agentIds.size < 512)
                    current = rows.lastOrNull()?.takeIf { it.isStreaming && it.role == MessageRole.ASSISTANT && it.id !in agentIds.values }
                        ?: ChatMessage(conversationId = chat, role = MessageRole.ASSISTANT, content = "", isStreaming = active)
                    agentIds[id] = current.id
                }
                val packet=joined(u,current.content,current.attachments)
                val row = current.copy(content=packet.text,attachments=packet.files)
                return if (current in rows) rows.map { if (it.id == row.id) row else it } else rows + row
            }
            "tool_call_update" -> {
                val id = u.text("toolCallId")
                val index = rows.indexOfLast { row -> row.toolCalls.any { it.id == id } }
                val prior = rows.getOrNull(index)?.toolCalls?.find { it.id == id }
                    ?: ToolCall(id = id, name = "ACP", command = "", toolType = ToolType.UNKNOWN)
                val call = prior.copy(command = if ("title" in u) u.string("title").orEmpty() else prior.command, status = when (u.string("status")) {
                    "completed" -> "SUCCESS"
                    "failed" -> "FAILED"
                    "cancelled" -> "TERMINATED"
                    "paused" -> "PAUSED"
                    "in_progress" -> "RUNNING"
                    "pending" -> "PENDING"
                    null -> if ("status" in u || index<0) "PENDING" else prior.status
                    else -> prior.status
                })
                if (index == -1 && restoring && rows.lastOrNull()?.role != MessageRole.ASSISTANT) {
                    return rows+ChatMessage(conversationId=chat,role=MessageRole.ASSISTANT,content="",toolCalls=listOf(call))
                }
                val position = if (index == -1) rows.lastIndex else index
                val target = rows.getOrNull(position) ?: return rows
                val calls = if (index == -1) target.toolCalls + call else target.toolCalls.map { if (it.id == id) call else it }
                return rows.toMutableList().apply { set(position, target.copy(toolCalls = calls)) }
            }
            else -> return rows
        }
    }
}
