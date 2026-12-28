package ai.antigem.data.agent.acp

import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.domain.model.MessageRole
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AcpAssignmentsTest {
    @get:Rule val temp=TemporaryFolder()
    private fun run(block:suspend(AcpChatBackend,AcpAssignments,String,File)->Unit){
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrEmpty())
        withAcpBridge(temp.newFolder()){api->
            val chat=AcpChatBackend(this,ChatSessionStore(),temp.newFolder(),{api})
            val project=temp.newFolder()
            try{
                openWork(chat,workDraft(requireNotNull(peer),project,2,"primary"))
                val work=requireNotNull(chat.assignments.value)
                withTimeout(15000){block(chat,work,peer,project)}
            }finally{chat.close()}
        }
    }

    @Test fun resultArrivesWithoutParentInferenceAndReturnsOnce()=run{chat,work,peer,project->
        val worker=work.newWorker()
        openWork(worker,workDraft(peer,project,1,"specialist"))
        assertNull(worker.assignments.value)
        val plan=work.review(AcpWorkRequest("review","one result",evidence=true,detail=true))
        assertEquals("review\n\nAcceptance criteria\none result",plan.prompt)
        assertTrue(runCatching{work.start(plan.copy(prompt="replacement"))}.isFailure)
        val task=work.start(plan)
        val report=work.waitFor(task.id)
        work.rows.first{list->list.any{it.id==task.id&&it.ready}}
        assertTrue(chat.messages.value.isEmpty())
        assertFalse(chat.isStreaming.value)
        assertTrue(report.text.startsWith("Public result specialist"))
        assertFalse(work.body(listOf(report)).contains("hidden-value"))
        assertFalse(work.body(listOf(report)).contains("raw-only"))
        assertFalse(work.body(listOf(report)).contains("private-only"))
        assertEquals("Progress",work.detail(task.id).first())
        assertEquals("worker",report.evidence.single().source)
        assertTrue(runCatching{work.claim(listOf(task.id),false)}.isFailure)
        work.send(listOf(report))
        chat.isStreaming.first{!it}
        assertEquals("delivered",work.get(task.id).stage)
        val delivered=chat.messages.value
        assertEquals(1,delivered.count{it.role==MessageRole.USER})
        assertEquals(2,delivered.count{it.role==MessageRole.ASSISTANT})
        assertTrue(delivered.first().content.startsWith("AntiGem assignment reports"))
        assertEquals("Progress",delivered[1].content)
        assertTrue(delivered.last().content.startsWith("Public result primary"))
        assertTrue(runCatching{work.send(listOf(report))}.isFailure)
        assertEquals(delivered,chat.messages.value)
        assertFalse(worker.submit("second"))
        work.release(task.id)
    }
    @Test fun backgroundDoesNotSettleUntilItemExits()=run{chat,work,peer,project->
        val worker=work.newWorker()
        openWork(worker,workDraft(peer,project,2,"slow"))
        val plan=work.review(AcpWorkRequest("background",policy="background",group="one"))
        val task=work.start(plan)
        worker.isStreaming.first{!it}
        while(work.get(task.id).stage!="waiting")delay(20)
        assertTrue(work.get(task.id).background>0)
        assertTrue(chat.messages.value.isEmpty())
        val jobs=requireNotNull(worker.decisions.value).jobs
        jobs.cancel(jobs.list().items.single{it.id=="delay"})
        val ready=work.waitFor(task.id)
        assertEquals(0,ready.background)
        assertFalse(ready.hasDetail)
        assertTrue(ready.evidence.isEmpty())
        assertTrue(runCatching{work.detail(task.id)}.isFailure)
        val delivery=work.claim(listOf(task.id),false)
        assertFalse(delivery.continuation)
        assertFalse(delivery.recovered)
        val recovered=work.claim(listOf(task.id),false)
        assertTrue(recovered.recovered)
        assertEquals(delivery.receipt,recovered.receipt)
        work.acknowledge(recovered)
        assertTrue(chat.messages.value.isEmpty())
    }
    @Test fun leavingParentPreservesDedicatedWork()=run{chat,work,peer,project->
        val worker=work.newWorker()
        openWork(worker,workDraft(peer,project,1,"pending"))
        val task=work.start(work.review(AcpWorkRequest("ask")))
        val inbox=requireNotNull(worker.decisions.value)
        val decision=inbox.inbox.first{it?.pending?.isNotEmpty()==true}!!.pending.single()
        openWork(chat,workDraft(peer,project,2,"unrelated"))
        assertTrue(worker.isStreaming.value)
        assertTrue(runCatching{work.get(task.id)}.isFailure)
        assertNull(chat.alerts.value)
        inbox.answer(decision,"select",decision.options.single())
        worker.isStreaming.first{!it}
        assertEquals("After decision",worker.messages.value.last().content)
        val other=requireNotNull(chat.assignments.value)
        other.refresh()
        assertTrue(other.rows.value.isEmpty())
        assertTrue(other.workers.value.isEmpty())
    }

    @Test fun stoppingWaitLeavesPendingApprovalOnWorker()=run{chat,work,peer,project->
        val worker=work.newWorker()
        openWork(worker,workDraft(peer,project,1,"approval"))
        val task=work.start(work.review(AcpWorkRequest("ask",policy="wait")))
        val inbox=requireNotNull(worker.decisions.value)
        val question=inbox.inbox.first{it?.pending?.isNotEmpty()==true}!!.pending.single()
        assertNull(chat.alerts.value)
        assertNull(withTimeoutOrNull(80){work.waitFor(task.id)})
        assertTrue(worker.isStreaming.value)
        assertEquals(1,work.get(task.id).pending)
        inbox.answer(question,"select",question.options.single())
        assertEquals("After decision",work.waitFor(task.id).text)
    }
}
