package ai.antigem.data.agent.acp

import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.domain.model.MessageRole
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import kotlinx.serialization.encodeToString
import kotlin.io.encoding.Base64
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Only unmodified, locally built, model-free examples from scripts/acp/probe.
 * No environment inheritance, setup commands or provider login. */
class AcpInteroperabilityTest {
    @get:Rule val temp=TemporaryFolder()

    private fun draft(binary:String,project:File,version:Int):AcpDraft{
        val document=AcpDocuments.template("existing","SDK example")
            .putText("program",File(binary).canonicalPath)
            .putValue("protocol",buildJsonObject{
                put("preferred",version)
                putJsonArray("allowed"){add(version)}
            })
        return AcpDraft(document=document,project=project.canonicalPath)
    }

    @Test fun largeActivityWindowIsBoundedAndPrivate(){
        val book=AcpActivityBook()
        val opaque=buildJsonObject{
            put("sessionUpdate","_future")
            put("hidden","opaque-canary")
        }
        val usage=buildJsonObject{
            put("sessionUpdate","usage_update")
            put("size",100000)
            put("used",42)
        }
        val notice=buildJsonObject{
            put("sessionUpdate","notice")
            put("title","notice-canary")
        }
        val terminal=buildJsonObject{
            put("sessionUpdate","terminal_output_chunk")
            put("terminalId","tty")
            put("data",Base64.encode(ByteArray(8192){65}))
        }
        repeat(100000){i->
            val event=when{
                i<550 -> buildJsonObject{
                    put("sessionUpdate","tool_call_update")
                    put("toolCallId","tool-$i")
                    put("title","Test")
                    put("rawInput","private-canary")
                }
                i%2500==0 -> terminal
                i%4==0 -> notice
                i%3==0 -> usage
                else -> opaque
            }
            book.observe("root","root",event,i+1L)
        }
        val snapshot=book.snapshot
        assertEquals(100000L,snapshot.position)
        assertEquals(512,snapshot.tools.size)
        assertEquals(128,snapshot.raw.size)
        assertEquals(64,snapshot.unknown.size)
        assertEquals(12,snapshot.notices.size)
        assertEquals("42",snapshot.usage.field("used"))
        assertTrue(snapshot.truncated)
        assertTrue(snapshot.terminals.getValue("tty").field("text").length<=131072)
        val persisted=Json.encodeToString(snapshot)
        assertFalse(persisted.contains("canary"))
        assertTrue(persisted.length<512*1024)
    }

    @Test fun independentV1AndV2RepliesRetainTheirOwnSessions(){
        val echo=System.getenv("ANTIGEM_ACP_IRONPARK")
        assumeTrue("Build the pinned dual-agent example",!echo.isNullOrBlank())
        withAcpBridge(temp.newFolder()){ endpoint->
            val project=temp.newFolder()
            val api=AcpSendCounts(endpoint)
            val chat=AcpChatBackend(this,ChatSessionStore(),temp.newFolder(),{api})
            try {
                openWork(chat,draft(requireNotNull(echo),project,1))
                val thread=chat.thread.value!!
                val other=thread.create()
                openWork(other,draft(echo,project,2))
                thread.attach(other)
                val first=chat.participant()
                val second=other.participant()
                assertEquals(1,first.dialect)
                assertEquals(2,second.dialect)
                assertFalse("session/list" in chat.compatibility(first.chat).capabilities)
                assertTrue("session/list" in other.compatibility(second.chat).capabilities)
                repeat(3){round->
                    val text="synthetic-$round"
                    assertTrue(chat.submit(text))
                    thread.send(thread.prepare(second.chat,text,"fresh"))
                    withTimeout(5000){
                        chat.isStreaming.first{!it}
                        other.isStreaming.first{!it}
                    }
                    for((v,backend) in listOf(1 to chat,2 to other)){
                        assertEquals("end_turn",backend.outcome.value)
                        assertEquals("v$v echo: $text",backend.messages.value.last().content)
                        assertEquals(round+1,backend.messages.value.count{it.role==MessageRole.USER})
                        assertTrue(backend.messages.value.none{it.isStreaming})
                    }
                }
                assertEquals(mapOf(first.chat to 3,second.chat to 3),api.prompts.groupingBy{it}.eachCount())
                assertTrue(api.starts.isEmpty())
                assertTrue(project.listFiles()!!.isEmpty())
            }finally{chat.close()}
        }
    }

    @Test fun independentV1PermissionRejectionAndCancellation(){
        val example=System.getenv("ANTIGEM_ACP_CODER")
        assumeTrue("Build the pinned Coder example",!example.isNullOrBlank())
        withAcpBridge(temp.newFolder()){endpoint->
            val project=temp.newFolder()
            val api=AcpSendCounts(endpoint)
            val chat=AcpChatBackend(this,ChatSessionStore(),temp.newFolder(),{api})
            try{
                openWork(chat,draft(requireNotNull(example),project,1))
                val owner=chat.participant().chat
                val inbox=chat.decisions.value!!
                assertTrue(chat.submit("synthetic denial"))
                val first=withTimeout(10000){chat.alerts.first{it!=null}!!.pending.single()}
                assertEquals("permission",first.kind)
                inbox.answer(first,"select",first.options.single{it.kind=="reject_once"})
                withTimeout(5000){chat.isStreaming.first{!it}}
                assertEquals("end_turn",chat.outcome.value)
                assertTrue(chat.messages.value.any{it.toolCalls.isNotEmpty()})
                assertTrue(chat.submit("synthetic cancel"))
                val second=withTimeout(10000){chat.alerts.first{it!=null}!!.pending.single()}
                assertNotEquals(first.ticket,second.ticket)
                assertTrue(runCatching{inbox.answer(first,"cancel")}.isFailure)
                chat.stopStreaming()
                withTimeout(5000){chat.isStreaming.first{!it}}
                assertNull(chat.alerts.value)
                assertTrue(chat.outcome.value in setOf("cancelled","end_turn"))
                assertEquals(listOf(owner,owner),api.prompts.toList())
                assertTrue(project.listFiles()!!.isEmpty())
            }finally{chat.close()}
        }
    }
}
