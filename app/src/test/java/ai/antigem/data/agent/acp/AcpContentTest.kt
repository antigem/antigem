package ai.antigem.data.agent.acp

import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.MessageRole
import ai.antigem.ui.chat.acpMention
import ai.antigem.ui.chat.acpText
import java.io.File
import kotlin.io.encoding.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

internal fun richDraft(program:String,work:File,v:Int):AcpDraft{
    val template=authDraft(program,work,v)
    return template.copy(document=template.document.putValue("args",JsonArray(listOf(JsonPrimitive("--acp-media-peer")))))
}

internal fun richMedia():AcpPending{
    val png=Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")
    val wave=ByteArray(44)
    "RIFF".encodeToByteArray().copyInto(wave)
    "WAVE".encodeToByteArray().copyInto(wave,8)
    val items=listOf(
        AcpContent.selected("pixel","image/png",png),
        AcpContent.selected("sample","audio/wav",wave),
        AcpContent.selected("文.txt","text/plain","Text".encodeToByteArray()),
        AcpContent.selected("raw","application/octet-stream",byteArrayOf(2,5,42)),
        AcpContent.link("https://unreachable.example/untouched","Link"),
    )
    return AcpPending(items).note(items.first().id,0.5,"user")
}

class AcpContentTest {
    @get:Rule val temp=TemporaryFolder()
    private fun obj(text:String)=Json.parseToJsonElement(text).jsonObject

    @Test fun mixedContentV1()=chat(1)
    @Test fun mixedContentV2()=chat(2)

    @Test fun renderedMediaDoesNotRepeatTheMimeTypeAsReplyText() {
        val image = richMedia().items.first()
        val content = buildJsonObject {
            put("type", "image")
            put("mimeType", "image/png")
            put("data", requireNotNull(image.base64))
        }
        val reply = AcpContent.display(content, renderAttachments = true)
        assertEquals("", reply.text)
        assertEquals(image.base64, reply.files.single().base64)
        assertTrue(AcpContent.display(content).text.contains("[image/png]"))
        val broken = AcpContent.display(content.putText("data", "invalid"), renderAttachments = true)
        assertTrue(broken.truncated)
        assertTrue(broken.text.contains("[image/png]"))
    }

    @Test fun savedMediaOnlyReplyKeepsTheImageAndRealCaptions() {
        val chat = "acp-00000000-0000-4000-8000-000000000010"
        val history = AcpHistory(temp.newFolder())
        val image = richMedia().items.first().copy(name = "image/png")
        val legacy = ChatMessage(conversationId = chat, role = MessageRole.ASSISTANT,
            content = "\n[image/png]\n", attachments = listOf(image))
        val caption = legacy.copy(id = "caption", content = "Example\n[image/png]\n")
        history.save(chat, listOf(legacy, caption))
        val restored = history.load(chat)
        assertEquals("", restored.first().content)
        assertEquals(caption.content, restored.last().content)
        assertArrayEquals(AcpContent.bytes(requireNotNull(image.base64)),
            history.media.inline(chat, restored.first().attachments.single()))
    }

    private fun chat(v:Int){
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        withAcpBridge(temp.newFolder()){ api ->
            val home=temp.newFolder()
            val backend=AcpChatBackend(this,ChatSessionStore(),home,{api})
            try{
                val d=backend.profiles.storage.save(richDraft(requireNotNull(peer),temp.newFolder(),v))
                val ready=backend.profiles.preflight(d)
                backend.startProfile(backend.profiles.reviewTest(ready,chat=true),backend::selectConversation)
                val chat=backend.currentConversation.value!!.id
                assertEquals(AcpPromptCaps(true,true,true),backend.promptCaps.value)
                val pending=richMedia()
                backend.editMedia(chat){pending}
                assertEquals(pending,AcpMediaStore(home).pending(chat))
                assertTrue(backend.submit("Review"))
                withTimeout(8000){backend.isStreaming.first{!it}}
                assertEquals("end_turn",backend.outcome.value)
                val messages=backend.messages.value
                val reply=messages.last()
                assertTrue(reply.content,reply.content.startsWith("Same Same"))
                assertEquals(1,reply.attachments.size)
                assertEquals("SUCCESS",reply.toolCalls.single().status)
                val live=backend.activity.value
                assertTrue(live.thoughts.values.any{it=="private-thought"})
                assertEquals(1,live.notices.size)
                assertEquals("Replacement",live.plans.getValue("a").field("content"))
                assertEquals("1.75",live.usage.obj("cost").field("amount"))
                assertTrue(live.unknown.any{it.contains("_future")})
                if(v==2)assertEquals("€",live.terminals.getValue("term").field("text"))
                val saved=AcpHistory(home).load(chat)
                val file=saved.last().attachments.single()
                assertNull(file.base64)
                val data=backend.inline(chat,file)
                assertNull(reply.attachments.single().base64)
                assertTrue(data.size>16 && data.acpHash()==file.localUri!!.substringAfter(':'))
                assertEquals(saved,AcpHistory(home).save(chat,saved))
                assertNull(backend.question.value)
                withTimeout(5000){backend.pendingMedia.first { it.items.isEmpty() }}
                val persistent=AcpMediaStore(home).activity(chat)
                assertTrue(persistent.notices.isEmpty()&&persistent.raw.isEmpty()&&persistent.thoughts.isEmpty())
                for (name in listOf("private-thought","tool-canary","ephemeral-notice")){
                    assertTrue(home.walk().filter{it.isFile}.none{it.readText().contains(name)})
                    assertFalse(AcpContent.export(messages,d.label).contains(name))
                }
            } finally {backend.close()}
        }
    }

    @Test fun validationAndRecoveryStayLocal() {
        val sample=richMedia()
        val data=sample.note(sample.items.first().id,0.5,"user","2025-01-01T10:30:00Z")
        val all=AcpContent.blocks(data.items,AcpPromptCaps(true,true,true),data.annotations)
        assertEquals(listOf("image","audio","resource","resource","resource_link"),all.map{it.jsonObject.field("type")})
        assertEquals("user",all.first().jsonObject.obj("annotations").list("audience").first().jsonPrimitive.content)
        assertEquals("2025-01-01T10:30:00Z",all.first().jsonObject.obj("annotations").field("lastModified"))
        val folder=temp.newFolder()
        val cache=AcpMediaStore(folder)
        val chat="acp-"+java.util.UUID.randomUUID()
        cache.savePending(chat,data)
        assertEquals(data,AcpMediaStore(folder).pending(chat))
        assertTrue(runCatching{AcpContent.blocks(data.items,AcpPromptCaps())}.isFailure)
        assertTrue(runCatching{AcpContent.selected("x",null,ByteArray(AcpContent.MAX_ITEM+1))}.isFailure)
        assertTrue(runCatching{AcpContent.bytes("broken")}.isFailure)
        assertTrue(runCatching{AcpContent.link("file:///../secret","unsafe")}.isFailure)
        assertTrue(runCatching{AcpContent.link("https://user:pass@other.test","unsafe")}.isFailure)
        val malicious=data.items.first().copy(base64=null,localUri="file:///should/not/open")
        assertTrue(runCatching{cache.inline(chat,malicious)}.isFailure)
        cache.clear(chat)
        assertTrue(cache.pending(chat).items.isEmpty())
    }

    @Test fun repeatedTextPatchRemovalAndLateEcho() {
        val t=AcpTimeline("s","chat")
        var rows=listOf(ChatMessage("a","chat",MessageRole.USER,"original"))
        rows=t.inserted("u","a",rows)
        rows=t.apply("s",obj("""{"messageId":"u","sessionUpdate":"user_message_chunk","content":{"type":"text","text":"original"}}"""),rows)
        assertEquals("original",rows.single().content)
        rows=t.apply("s",obj("""{"messageId":"a","sessionUpdate":"agent_message","content":[{"type":"text","text":"Hello"},{"type":"text","text":"Hello"}]}"""),rows)
        assertEquals("HelloHello",rows.last().content)
        rows=t.apply("s",obj("""{"messageId":"a","sessionUpdate":"agent_message","content":null}"""),rows)
        assertEquals("",rows.last().content)
    }

    @Test fun replacementNullAndUnknownSemantics() {
        val state=AcpActivityBook()
        var n=0L
        fun send(json:String){state.observe("s","s",obj(json),++n)}
        send("""{"sessionUpdate":"tool_call_update","toolCallId":"1","title":"One","content":[],"rawInput":{"x":"SECRET"}}""")
        send("""{"sessionUpdate":"tool_call_update","toolCallId":"2","title":"Two","status":"paused"}""")
        send("""{"sessionUpdate":"tool_call_content_chunk","toolCallId":"1","content":{"type":"diff","path":"never-open","newText":"a"}}""")
        assertEquals(1,state.snapshot.tools.getValue("1").list("content").size)
        send("""{"sessionUpdate":"tool_call_update","toolCallId":"1","content":[],"rawInput":null}""")
        assertEquals("One",state.snapshot.tools.getValue("1").field("title"))
        assertTrue(state.snapshot.tools.getValue("1").list("content").isEmpty())
        assertFalse("1" in state.snapshot.raw)
        send("""{"sessionUpdate":"tool_call_update","toolCallId":"1","_meta":{"a":1,"b":2}}""")
        send("""{"sessionUpdate":"tool_call_update","toolCallId":"1","_meta":{"a":null,"c":3}}""")
        assertEquals(setOf("b","c"),state.snapshot.raw.getValue("1").obj("_meta").keys)
        assertEquals("paused",state.snapshot.tools.getValue("2").field("status"))
        send("""{"sessionUpdate":"terminal_output_chunk","terminalId":"x","data":"4g=="}""")
        assertEquals("",state.snapshot.terminals.getValue("x").field("text"))
        send("""{"sessionUpdate":"terminal_output_chunk","terminalId":"x","data":"gqw="}""")
        assertEquals("€",state.snapshot.terminals.getValue("x").field("text"))
        send("""{"sessionUpdate":"terminal_update","terminalId":"x","output":{"data":"WA=="},"exitStatus":{"exitCode":3}}""")
        assertEquals("X",state.snapshot.terminals.getValue("x").field("text"))
        send("""{"sessionUpdate":"usage_update","used":1,"size":5,"cost":{"amount":2.1,"currency":"USD"}}""")
        send("""{"sessionUpdate":"usage_update","used":4}""")
        assertEquals("5",state.snapshot.usage.field("size"))
        assertEquals("2.1",state.snapshot.usage.obj("cost").field("amount"))
        send("""{"sessionUpdate":"usage_update","cost":null}""")
        assertFalse("cost" in state.snapshot.usage)
        send("""{"sessionUpdate":"plan_update","plan":{"planId":"p","entries":[]}}""")
        send("""{"sessionUpdate":"plan_removed","planId":"p"}""")
        assertTrue(state.snapshot.plans.isEmpty())
        send("""{"sessionUpdate":"compaction_summary_chunk","compactionId":"c","content":{"type":"text","text":"1"}}""")
        send("""{"sessionUpdate":"compaction_summary_chunk","compactionId":"c","content":{"type":"text","text":"2"}}""")
        assertEquals("12",state.snapshot.compactions.getValue("c").field("summary"))
        send("""{"sessionUpdate":"compaction_update","compactionId":"c","status":"completed","summary":null}""")
        assertEquals("",state.snapshot.compactions.getValue("c").field("summary"))
        repeat(70){send("""{"sessionUpdate":"_future"}""")}
        assertEquals(64,state.snapshot.unknown.size)
        assertEquals(n,state.snapshot.position)
        state.observe("s","s",obj("""{"sessionUpdate":"notice","title":"do not replay"}"""),0,true)
        assertTrue(state.snapshot.notices.isEmpty())
        send("""{"sessionUpdate":"terminal_output_chunk","terminalId":"x","data":"invalid"}""")
        assertTrue(state.snapshot.truncated)
    }

    @Test fun renderingIsInertAndMentionsStayText() {
        val prompt="Review @joe"
        assertEquals("joe",acpMention(prompt))
        assertNull(acpMention("mail@example.com"))
        assertNull(acpMention("```\n@someone"))
        val content="**Important** [look](file:///must/not/open) <script>alert(1)</script>"
        assertTrue(acpText(content).text.contains("file:///must/not/open"))
        val rows=listOf(ChatMessage(conversationId="chat",role=MessageRole.ASSISTANT,content="authorization=CANARY\npublic",thoughtText="THOUGHT"))
        val out=AcpContent.export(rows,"Bot")
        assertTrue(out.contains("public"))
        assertFalse(out.contains("CANARY")||out.contains("THOUGHT"))
    }
}
