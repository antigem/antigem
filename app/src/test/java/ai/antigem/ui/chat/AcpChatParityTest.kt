package ai.antigem.ui.chat

import ai.antigem.domain.model.ChatAttachment
import ai.antigem.data.agent.acp.AcpDraft
import ai.antigem.data.agent.acp.AcpDocuments
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.MessageRole
import ai.antigem.domain.model.ToolCall
import ai.antigem.domain.model.ToolType
import ai.antigem.ui.components.MarkdownBlock
import org.junit.Assert.*
import org.junit.Test

class AcpChatParityTest {
    private val acp = "acp-00000000-0000-4000-8000-000000000001"
    private val native = "native-test"

    @Test fun onlyCollidingAgentNamesNeedDisambiguation() {
        val codex = AcpDraft(document = AcpDocuments.template(name = "Codex"))
        val cursor = AcpDraft(document = AcpDocuments.template(name = "Cursor"))
        val entries = listOf(codex, cursor)
        val labels = entries.pickerNames(listOf("codex"))
        assertEquals("Codex (ACP)", labels[codex.id])
        assertEquals("Cursor", labels[cursor.id])
        assertEquals("Codex", entries.pickerNames()[codex.id])
        val other = codex.copyAsNew()
        val duplicates = (entries + other).pickerNames(listOf("Codex"))
        assertNotEquals(duplicates[codex.id], duplicates[other.id])
        val qualified = AcpDraft(document = AcpDocuments.template(name = "Codex (ACP)"))
        val mixed = (entries + qualified).pickerNames(listOf("Codex"))
        assertNotEquals(mixed[codex.id], mixed[qualified.id])
    }

    private fun rows(chat: String, text: String, streaming: Boolean, tools: List<ToolCall> = emptyList()): List<ChatFeedItem> {
        val messages = listOf(
            ChatMessage(id = "prompt", conversationId = chat, role = MessageRole.USER, content = "Show me", createdAt = 1L),
            ChatMessage(id = "answer", conversationId = chat, role = MessageRole.ASSISTANT, content = text,
                createdAt = 2L, isStreaming = streaming, toolCalls = tools)
        )
        return ChatFeedCache.buildFeedItems(messages, "same-model")
    }

    @Test fun identicalRepliesUseTheSameNativeRows() {
        val answer = """
            # Result

            **Formatted** text

            ![Example](https://example.org/example.png)

            ```kotlin
            val value = 1
            ```

            ```html_app
            <p>Example</p>
            ```
        """.trimIndent()
        for (streaming in listOf(true, false)) {
            val standard = rows(native, answer, streaming)
            val external = rows(acp, answer, streaming)
            assertEquals(standard.map { it.key }, external.map { it.key })
            assertTrue(external.first() is ChatFeedItem.User)
            assertTrue(external.none { it is ChatFeedItem.StreamingMessage })
            val blocks = external.filterIsInstance<ChatFeedItem.AssistantBlock>()
            assertEquals(standard.filterIsInstance<ChatFeedItem.AssistantBlock>(), blocks)
            assertTrue(blocks.any { it.block is MarkdownBlock.Image })
            assertTrue(blocks.any { it.block is MarkdownBlock.Code })
            assertTrue(blocks.any { it.block is MarkdownBlock.InteractiveUi })
            assertEquals(!streaming, external.last() is ChatFeedItem.AssistantFooter)
        }
    }

    @Test fun toolStepsFollowTheSameGroupingPath() {
        val tools = listOf(ToolCall(id = "sample", name = "ACP", command = "Read sample",
            toolType = ToolType.UNKNOWN, status = "SUCCESS"))
        val nativeRows = rows(native, "Done", false, tools).filterIsInstance<ChatFeedItem.AssistantBlock>()
        val acpRows = rows(acp, "Done", false, tools).filterIsInstance<ChatFeedItem.AssistantBlock>()
        assertEquals(nativeRows, acpRows)
        assertEquals(1, acpRows.count { it.block is MarkdownBlock.AgentTool })
    }

    @Test fun attachmentChangeInvalidatesAnOtherwiseIdenticalReply() {
        val message = ChatMessage(id = "media", conversationId = acp, role = MessageRole.ASSISTANT, content = "")
        assertTrue(ChatFeedCache.getOrParse(message).isEmpty())
        val file = ChatAttachment(name = "image.png", path = "", isImage = true)
        val updated = message.copy(attachments = listOf(file))
        val footer = ChatFeedCache.getOrParse(updated).single() as ChatFeedItem.AssistantFooter
        assertEquals(listOf(file), footer.message.attachments)
    }
}
