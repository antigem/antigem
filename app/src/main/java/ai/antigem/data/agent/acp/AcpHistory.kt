package ai.antigem.data.agent.acp

import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.MessageRole
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/** Bounded private snapshots for the first local conversation. Viewer secrets
 * stay in memory. A native ID never participates in path construction. */
internal class AcpHistory(private val root: File) {
    // ChatMessage.createdAt has a clock-dependent default. Omitting it
    // when creation and persistence share a millisecond changes history.
    val media = AcpMediaStore(root)
    private val codec = Json { encodeDefaults = true; explicitNulls = false }

    private fun file(chat: String): File {
        require(AcpBinding.isAppId(chat))
        return root.resolve("acp/history/$chat.json")
    }

    fun save(chat: String, messages: List<ChatMessage>): List<ChatMessage> {
        val target = file(chat)
        val dir = requireNotNull(target.parentFile)
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create ACP history")
        require(messages.size <= 512 && messages.all { it.conversationId == chat })
        val compact=media.detach(chat,messages)
        val bytes = codec.encodeToString(compact).encodeToByteArray()
        if (bytes.size > 4 * 1024 * 1024) throw AcpFailure("limit")
        val temp = File.createTempFile("write", ".tmp", dir)
        try {
            temp.outputStream().use { it.write(bytes); it.fd.sync() }
            if (!temp.renameTo(target)) throw IOException("Cannot replace ACP history")
        } finally {
            temp.delete()
        }
        return compact
    }

    fun clear(chat: String) {
        val target=file(chat)
        media.clear(chat,keepDraft=true)
        if (target.exists() && !target.delete()) throw IOException("Cannot clear ACP history")
    }

    fun load(chat: String): List<ChatMessage> {
        val source = file(chat)
        if (!source.exists()) return emptyList()
        require(source.length() in 1..4L*1024*1024)
        return codec.decodeFromString<List<ChatMessage>>(source.readText()).also { messages ->
            require(messages.size <= 512 && messages.all { it.conversationId == chat })
        }.map { row ->
            // Old snapshots include one generated label for each inline file.
            // Only suppress an exact label-only reply with retained media.
            if (row.role == MessageRole.ASSISTANT && row.content.startsWith("\n[") &&
                row.attachments.isNotEmpty() && row.attachments.all {
                    (it.isImage || it.isAudio) && it.localUri?.startsWith("acp-inline:") == true
                } && row.content == row.attachments.joinToString("") { "\n[${it.name}]\n" }
            ) row.copy(content = "") else row
        }
    }
}
