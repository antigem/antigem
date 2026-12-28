package ai.antigem.data.agent.acp

import ai.antigem.data.agent.ChatSessionStore
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

internal fun workDraft(peer:String,work:File,version:Int,name:String):AcpDraft{
    val seed=authDraft(peer,work,version)
    return seed.copy(document=seed.document.putText("label",name)
        .putValue("args",JsonArray(listOf(JsonPrimitive("--acp-work-peer"))))
        .putValue("environment",buildJsonObject{putJsonObject("set"){put("WORKER_ID",name)}})
        .putValue("policies",buildJsonObject{put("children",true);put("delegate",true)}))
}
internal suspend fun openWork(chat:AcpChatBackend,draft:AcpDraft){
    val current=chat.profiles.storage.save(draft)
    chat.startProfile(chat.profiles.reviewTest(chat.profiles.preflight(current),chat=true),chat::selectConversation)
}

class AcpBranchesTest {
    @get:Rule val temp=TemporaryFolder()
    @Test fun v1OwnershipAndCancellation()=exercise(1)
    @Test fun v2OwnershipAndCancellation()=exercise(2)
    private fun exercise(dialect:Int){
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrEmpty())
        withAcpBridge(temp.newFolder()){api->
            val home=temp.newFolder()
            val backend=AcpChatBackend(this,ChatSessionStore(),home,{api})
            var root=""
            try{
                openWork(backend,workDraft(requireNotNull(peer),temp.newFolder(),dialect,"primary"))
                root=requireNotNull(backend.currentConversation.value).id
                assertTrue(backend.submit("branches"))
                withTimeout(6000){backend.isStreaming.first{!it}}
                assertEquals("Parent answer",backend.messages.value.last().content)
                val snapshot=backend.activity.value.branches
                assertEquals(2,snapshot.nodes.size)
                assertEquals(1,snapshot.depth(snapshot.nodes.getValue("nested")))
                assertEquals("investigate",snapshot.messages.single().content)
                assertEquals("primary",snapshot.messages.single().sender)
                val child=snapshot.nodes.getValue("research")
                assertEquals("branch text",child.messages.values.single())
                assertTrue(child.usage.contains("20"))
                assertEquals("Project scan",child.tools.getValue("check").name)
                assertFalse(snapshot.toString().contains("private-only"))
                val actions=requireNotNull(backend.decisions.value).children
                actions.fetch()
                val ctrl=actions.controls.value!!.children.single{it.id=="nested"}
                assertTrue(ctrl.review.isNotBlank())
                actions.fetch(ctrl.id,ctrl.review)
                withTimeout(5000){backend.activity.first{it.branches.nodes["nested"]?.reason=="cancelled"}}
                assertEquals("running",backend.activity.value.branches.nodes["research"]?.phase)
                assertTrue(runCatching{actions.fetch(ctrl.id,ctrl.review)}.isFailure)
                assertEquals(2,backend.messages.value.size)
                assertNull(backend.queueTurn.value)
            }finally{backend.close()}
            AcpIdentityStore.open(home).use{db->
                val children=db.bindings().filter{it.parent!=null}
                assertEquals(2,children.size)
                val child=children.single{it.peer=="research"}
                assertEquals(root,child.parent)
                assertEquals(child.chat,children.single{it.peer=="nested"}.parent)
            }
            val saved=AcpMediaStore(home).activity(root)
            assertTrue(saved.branches.stale)
            assertFalse(home.walk().filter{it.isFile}.any{it.readText().contains("private-only")})
        }
    }
    @Test fun crossReferencesDoNotInferIdentity() {
        val book=AcpBranchBook()
        fun update(who:String,data:String)=book.observe(who,"root",Json.parseToJsonElement(data).jsonObject,false)
        update("child","""{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"unowned"}}""")
        assertTrue(book.value.missing)
        assertTrue(book.value.nodes.isEmpty())
        update("root","""{"sessionUpdate":"subagent_update","sessionId":"child"}""")
        update("child","""{"sessionUpdate":"session_message_chunk","messageId":"a","content":{"type":"text","text":"same"}}""")
        assertEquals("",book.value.messages.single().sender)
        update("root","""{"sessionUpdate":"session_message","messageId":"a","senderSessionId":"root","recipientSessionId":"child","content":[{"type":"text","text":"same"}]}""")
        assertEquals(2,book.value.messages.size)
        update("child","""{"sessionUpdate":"session_message","messageId":"a","senderSessionId":"root","recipientSessionId":"child","senderMessageId":"a"}""")
        assertEquals(1,book.value.messages.size)
        update("root","""{"sessionUpdate":"session_message","messageId":"a","recipientMessageId":"other"}""")
        assertEquals(2,book.value.messages.size)
        update("child","""{"sessionUpdate":"session_message","messageId":"a","senderSessionId":null,"content":null}""")
        assertTrue(book.value.messages.first().content.isEmpty())
        assertTrue(book.value.messages.first().sender.isEmpty())
    }
}
