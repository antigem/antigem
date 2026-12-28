package ai.antigem.data.agent.acp

import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.MessageRole
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class AcpTimelineTest {
    private fun packet(s: String) = Json.parseToJsonElement(s).jsonObject
    private val first = ChatMessage("client", "chat", MessageRole.USER, "draft")
    private val empty = ChatMessage("local", "chat", MessageRole.ASSISTANT, "", isStreaming = true)

    @Test fun reversedAcknowledgmentsAndContentReplacement() {
        for (early in listOf(false, true)) {
            val t = AcpTimeline("root", "chat")
            var rows = listOf(first, empty)
            if (early) rows = t.inserted("u1", first.id, rows)
            rows = t.apply("root", packet("""{"sessionUpdate":"user_message","messageId":"u1","content":[{"type":"text","text":"sent"}]}"""), rows)
            if (!early) rows = t.inserted("u1", first.id, rows)
            assertEquals("sent", rows.first().content)
            for (id in listOf("A", "B", "A")) rows = t.apply("root",
                packet("""{"sessionUpdate":"agent_message_chunk","messageId":"$id","content":{"type":"text","text":"$id"}}"""), rows)
            assertEquals(listOf("sent","AA","B"), rows.map { it.content })
            rows = t.apply("root", packet("""{"sessionUpdate":"agent_message","messageId":"A","content":null}"""), rows)
            assertEquals(listOf("sent","","B"), rows.map { it.content })
        }
    }

    @Test fun childActivityCannotEndParent() {
        val t = AcpTimeline("root", "chat")
        val row = listOf(first)
        t.apply("root", packet("""{"sessionUpdate":"state_update","state":"running"}"""), row)
        t.apply("root", packet("""{"sessionUpdate":"subagent_update","sessionId":"child","capabilities":{"cancel":{}}}"""), row)
        assertTrue(t.children.getValue("child").canCancel)
        t.apply("child", packet("""{"sessionUpdate":"state_update","state":"idle"}"""), row)
        assertEquals("running", t.state)
        t.apply("root", packet("""{"sessionUpdate":"subagent_update","sessionId":"child","capabilities":null}"""), row)
        assertFalse(t.children.getValue("child").canCancel)
        t.apply("root", packet("""{"sessionUpdate":"state_update","state":"idle","background":[]}"""), row)
        assertEquals(emptyList<Any>(), t.background)
        t.apply("root", packet("""{"sessionUpdate":"state_update","state":"idle"}"""), row)
        assertNull(t.background)
        assertEquals(1L, t.epoch)
    }
}
