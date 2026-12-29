package ai.antigem.data.agent.acp

import ai.antigem.data.agent.ChatSessionStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AcpIntegrationsTest {
    @get:Rule val temp=TemporaryFolder()
    @Test fun scopedCallersUseOneReviewedReceiptWithoutParentInference(){
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        withAcpBridge(temp.newFolder()){api->
            val chat=AcpChatBackend(this,ChatSessionStore(),temp.newFolder(),{api})
            val project=temp.newFolder()
            val integrations=chat.integrations
            integrations.installed=AcpCaller.entries.toSet()
            val fake:AcpWorkService=integrations
            try{
                openWork(chat,workDraft(requireNotNull(peer),project,2,"primary"))
                for((i,kind) in AcpCaller.entries.withIndex()){
                    assertNull(fake.route(kind))
                    integrations.enable(kind,true)
                    val route=requireNotNull(fake.route(kind))
                    val request=AcpCallRequest(kind,"owner-$i",route.key,"public task",route.project)
                    for(bad in listOf(request.copy(project="/wrong"),request.copy(route="renamed"),request.copy(trace=listOf(route.key)))){
                        assertTrue(runCatching{fake.request(bad)}.isFailure)
                    }
                    val ticket=fake.request(request)
                    assertTrue(runCatching{fake.request(request)}.isFailure)
                    assertTrue(runCatching{fake.receive(ticket,kind,"wrong")}.isFailure)
                    assertFalse(ticket.result.isCompleted)
                    val worker=integrations.choose(ticket)
                    openWork(worker,workDraft(peer,project,if(i%2==0)1 else 2,"worker$i"))
                    val plan=integrations.review(ticket)
                    assertTrue(runCatching{integrations.approve(ticket,plan.copy(account="wrong"))}.isFailure)
                    integrations.approve(ticket,plan)
                    val result=withTimeout(6000){fake.receive(ticket,kind,request.owner)}
                    assertEquals("Public answer by worker$i",result.text)
                    assertFalse(result.uncertain)
                    assertTrue(runCatching{fake.receive(ticket,kind,request.owner)}.isFailure)
                    assertTrue(chat.messages.value.isEmpty())
                    requireNotNull(chat.assignments.value).refresh()
                    assertTrue(requireNotNull(chat.assignments.value).rows.value.isEmpty())
                    val held=fake.request(request.copy(id="held_$i"))
                    integrations.enable(kind,false)
                    assertTrue(held.result.isCompleted)
                    assertTrue(runCatching{fake.receive(held,kind,request.owner)}.isFailure)
                }
                integrations.enable(AcpCaller.JARVIS,true)
                val target=requireNotNull(fake.route(AcpCaller.JARVIS))
                val request=AcpCallRequest(AcpCaller.JARVIS,"jarvis",target.key,"task",target.project)
                val pending=fake.request(request)
                chat.quotaBlocked.value=true
                assertNull(fake.route(AcpCaller.JARVIS))
                assertTrue(runCatching{integrations.choose(pending)}.isFailure)
                assertTrue(chat.messages.value.isEmpty())
            }finally{chat.close()}
        }
    }
}
