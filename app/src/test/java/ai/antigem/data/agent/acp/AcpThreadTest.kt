package ai.antigem.data.agent.acp

import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.MessageRole
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AcpThreadTest{
    @get:Rule val temp=TemporaryFolder()
    @Test fun missingMessagesRetainGapsAndExcludePrivateData(){
        val first=AcpParticipant("first","First","one",1,"host","account","root","",1)
        val second=first.copy(chat="second",label="Second",profile="two")
        val index=AcpThreadIndex(first.chat,listOf(first,second))
        fun line(text:String)=AcpThreadLine(first,ChatMessage(conversationId=first.chat,role=MessageRole.ASSISTANT,
            content=text,thoughtText="private",rawPayload="private"))
        val lines=listOf(line("one"),line("two"),line("three"),line("api_key=private"))
        val marked=index.copy(transfers=listOf(
            AcpTransferMark("first","second","id","previous",listOf(lines[0].position,lines[2].position),true)))
        val next=AcpThreadProjection.plan(marked,lines,second,"go","missing",emptySet(),"",true)
        assertEquals(listOf(lines[1].position),next.positions)
        assertFalse(next.outgoing.contains("private"))
        val edited=lines[0].copy(message=lines[0].message.copy(content="edit"))
        val fresh=AcpThreadProjection.plan(marked,listOf(edited),second,"now","missing",emptySet(),"",false)
        assertTrue(fresh.outgoing.contains("edit"))
        assertTrue(runCatching{AcpThreadProjection.plan(index,lines,second,"go","selected",setOf(lines.last().position),"",false)}.isFailure)
    }

    @Test fun directThenSwitchReturnAndReadOnlyReopen() {
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        val home=temp.newFolder()
        withAcpBridge(temp.newFolder()){api->
            val owner=AcpChatBackend(this,ChatSessionStore(),home,{api})
            var root=""
            var names=emptyList<String>()
            try{
                openWork(owner,workDraft(requireNotNull(peer),temp.newFolder(),2,"original"))
                val thread=requireNotNull(owner.thread.value)
                root=thread.index.value.root
                val worker=thread.create()
                openWork(worker,workDraft(peer,temp.newFolder(),1,"expert"))
                thread.attach(worker)
                val target=worker.participant().chat
                assertNotEquals(owner.key(root),worker.key(target))
                val plan=thread.prepare(target,"public direct","fresh")
                assertEquals("public direct",plan.outgoing)
                assertTrue(runCatching{thread.send(plan.copy(outgoing="changed"))}.isFailure)
                thread.send(plan)
                withTimeout(5000){worker.isStreaming.first{!it}}
                assertTrue(owner.messages.value.isEmpty())
                assertEquals(root,thread.primary.value)
                val switch=thread.prepare(target,"public second","fresh",switch=true)
                thread.send(switch)
                assertEquals(target,thread.primary.value)
                withTimeout(5000){worker.isStreaming.first{!it}}
                assertTrue(owner.redirectDraft("public third"))
                assertEquals(target,thread.input.value?.target)
                thread.input.value=null
                val back=thread.prepare(root,"review","missing",switch=true)
                assertTrue(back.outgoing.contains("public direct"))
                assertTrue(back.outgoing.contains("public second"))
                assertFalse(back.outgoing.contains("raw-only"))
                thread.send(back)
                withTimeout(5000){owner.isStreaming.first{!it}}
                assertEquals(root,thread.primary.value)
                assertTrue(thread.prepare(root,"follow","missing").positions.isEmpty())
                val details=thread.lines.value
                names=details.map{it.actor.label}
                assertTrue("expert" in names && "original" in names)
                assertEquals("review",details.first{it.actor.chat==root}.message.content)
                owner.queueHeld={true}
                assertTrue(runCatching{thread.prepare(target,"next","fresh",switch=true)}.isFailure)
                owner.queueHeld={false}
                worker.conversationError.value="offline"
                assertTrue(runCatching{thread.prepare(target,"next","fresh")}.isFailure)
                assertFalse(owner.redirectDraft("unchanged"))
            }finally{owner.close()}
            val reader=AcpChatBackend(this,ChatSessionStore(),home,{error("read-only used the bridge")})
            try{
                assertTrue(reader.outside(root))
                reader.selectConversation(root)
                withTimeout(5000){reader.isLoadingConversation.first{!it}}
                val restored=requireNotNull(reader.thread.value)
                assertTrue(restored.readOnly)
                assertEquals(names,restored.lines.value.map{it.actor.label})
                assertNull(reader.key(root))
                assertTrue(runCatching{restored.prepare(root,"do not send","fresh")}.isFailure)
            }finally{reader.close()}
        }
    }
}
