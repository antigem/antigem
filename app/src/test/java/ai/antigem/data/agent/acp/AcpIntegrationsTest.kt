package ai.antigem.data.agent.acp

import ai.antigem.data.agent.ChatSessionStore
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Count sends at the real client boundary, including unsuccessful attempts.
 * Never retain the prompt text or the viewer credential. */
internal class AcpSendCounts(private val delegate:AcpBridge):AcpBridge by delegate {
    val prompts=CopyOnWriteArrayList<String>()
    val starts=CopyOnWriteArrayList<String>()
    override suspend fun post(action:String,body:JsonObject):JsonElement {
        when(action){
            "prompt" -> prompts.add(body.obj("viewer").text("chat"))
            "assignment_start" -> starts.add(body.obj("assignment").obj("worker").text("chat"))
        }
        return delegate.post(action,body)
    }
}

class AcpIntegrationsTest {
    @get:Rule val temp=TemporaryFolder()
    @Test fun claimedReportSurvivesRevocationAndAdapterRestart(){
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        val home=temp.newFolder()
        withAcpBridge(temp.newFolder()){endpoint->
            val api=AcpSendCounts(endpoint)
            val chat=AcpChatBackend(this,ChatSessionStore(),home,{api})
            val project=temp.newFolder()
            val kind=AcpCaller.JARVIS
            val service=chat.integrations
            try{
                openWork(chat,workDraft(requireNotNull(peer),project,2,"parent"))
                service.installed=setOf(kind)
                service.enable(kind,true)
                val route=requireNotNull(service.route(kind))
                val request=AcpCallRequest(kind,"manager",route.key,"public private-task",route.project)
                val call=service.request(request)
                openWork(service.choose(call),workDraft(peer,project,1,"worker"))
                service.approve(call,service.review(call))
                val report=call.result.await()
                assertEquals("Public answer by worker",report.text)
                service.enable(kind,false)
                assertTrue(runCatching{service.receive(call,kind,request.owner)}.isFailure)
                service.listUnread()
                assertTrue(service.unread.value.isEmpty())
                val recovered=AcpIntegrations(this,home)
                recovered.installed=setOf(kind)
                recovered.bind(route,chat.assignments.value!!){true}
                recovered.enable(kind,true)
                recovered.listUnread()
                val key=recovered.unread.value.single()
                assertTrue(runCatching{recovered.inspect(key,kind,"wrong")}.isFailure)
                assertTrue(runCatching{recovered.inspect(key,AcpCaller.TEAMS,request.owner)}.isFailure)
                assertEquals(report.text,recovered.inspect(key,kind,request.owner).text)
                assertFalse(home.resolve("acp/app-returns.json").readText().contains("private-task"))
                recovered.inspect(key,kind,request.owner,ack=true)
                recovered.listUnread()
                assertTrue(recovered.unread.value.isEmpty())
                assertTrue(chat.messages.value.isEmpty())
                assertEquals(listOf(call.review!!.worker),api.starts.toList())
                assertTrue(api.prompts.isEmpty())
                recovered.clear()
            }finally{chat.close()}
        }
    }

    @Test fun scopedCallersUseOneReviewedReceiptWithoutParentInference(){
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        withAcpBridge(temp.newFolder()){endpoint->
            val api=AcpSendCounts(endpoint)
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
                    assertEquals(i+1,api.starts.size)
                    assertEquals(plan.worker,api.starts.last())
                    assertTrue(api.prompts.isEmpty())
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
