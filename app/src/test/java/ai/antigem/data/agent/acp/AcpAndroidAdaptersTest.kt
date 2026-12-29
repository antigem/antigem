package ai.antigem.data.agent.acp

import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.data.homescreen.HomeAction
import ai.antigem.data.homescreen.HomeLinks
import ai.antigem.data.jarvis.JarvisAcp
import ai.antigem.data.jarvis.JarvisTasks.State
import ai.antigem.data.jarvis.JarvisTasks.Task
import ai.antigem.data.teams.*
import ai.antigem.data.teams.engine.AcpTeamSession
import ai.antigem.data.teams.health.MemberHealth
import ai.antigem.data.teams.run.TurnRunner
import ai.antigem.domain.model.AgentKind
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AcpAndroidAdaptersTest {
    @get:Rule val temp=TemporaryFolder()

    @Test fun widgetAndLinksOnlyOpenAReviewedDestination(){
        val chat="acp-"+UUID.randomUUID()
        assertTrue(HomeAction.NEW_ACP.availableFor(setOf(AgentKind.LOCAL)))
        assertFalse(HomeAction.NEW_CODEX.availableFor(setOf(AgentKind.LOCAL)))
        assertEquals(HomeAction.NEW_ACP.target,HomeLinks.chatTarget("new",listOf("acp"),false))
        assertEquals(HomeLinks.Target.Chat(AgentKind.ACP,chat),HomeLinks.chatTarget("chat",listOf("ACP",chat),false))
        assertEquals(HomeLinks.Target.Chat(AgentKind.LOCAL,"local"),HomeLinks.chatTarget("chat",listOf("local","local"),false))
        for(agent in listOf("ACP","acp","local","agy","codex")){
            assertNull(HomeLinks.chatTarget("reply",listOf(agent,chat),false))
            assertNull(HomeLinks.chatTarget("chat",listOf(agent,chat),true))
        }
        for(parts in listOf(listOf("acp",chat,"reply"),listOf("acp","bad"),listOf("acp")))
            assertNull(HomeLinks.chatTarget("chat",parts,false))
    }

    private fun fixture(block:suspend CoroutineScope.(AcpChatBackend,String,File)->Unit){
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        val project=temp.newFolder()
        withAcpBridge(temp.newFolder()){ endpoint ->
            val api=AcpSendCounts(endpoint)
            val chat=AcpChatBackend(this,ChatSessionStore(),temp.newFolder(),{api})
            try {
                chat.integrations.installed=setOf(AcpCaller.TEAMS,AcpCaller.JARVIS)
                openWork(chat,workDraft(requireNotNull(peer),project,2,"parent"))
                block(chat,peer,project)
                assertTrue(chat.messages.value.isEmpty())
                assertFalse(chat.participant().chat in api.prompts)
                assertFalse(chat.participant().chat in api.starts)
            } finally { chat.close() }
        }
    }

    @Test fun teamTurnUsesOneWorkerAndNoPrivateTeamSetup()=fixture { chat,peer,project ->
        val service=chat.integrations
        service.enable(AcpCaller.TEAMS,true)
        val route=requireNotNull(service.route(AcpCaller.TEAMS))
        val member=Member("m","Reviewer","review","brief",agent="ACP",talk=ModelChoice(route.key),
            access=Access.TALK,folder=route.project,teams=listOf("private-team"),mcpServers=listOf("private-server"))
        val setup=AcpTeamSession.setup(member,"owner",MemberHealth.Status(true,model=route.key))
        assertEquals("Reviewer\nreview\nbrief",setup.persona)
        assertEquals("",setup.token)
        assertTrue(runCatching{AcpTeamSession(service,setup.copy(token="private"))}.isFailure)
        val session=AcpTeamSession(service,setup)
        assertTrue(runCatching{session.sendForDisplay("DM")}.isFailure)
        assertEquals("failed",TurnRunner.run(session,"DM",onSent={error("unexpected handoff")}).status)
        assertTrue(service.active.value.isEmpty())
        val result=async { TurnRunner.run(session,"public task") }
        val request=service.active.first{it.isNotEmpty()}.single()
        assertTrue(session.snapshot().needsApproval)
        assertEquals(setup.persona,request.input.context)
        openWork(service.choose(request),workDraft(peer,project,1,"reviewer"))
        val plan=service.review(request)
        assertFalse(plan.prompt.contains("private"))
        service.approve(request,plan)
        val outcome=result.await()
        assertEquals("done",outcome.status)
        assertEquals("Public answer by reviewer",outcome.text)
        assertEquals(2,session.messages().size)
        assertEquals("timeout",TurnRunner.run(session,"public timeout",TurnRunner.Timing(maxMs=40)).status)
        assertFalse(session.snapshot().running)
        assertEquals(AcpCallStage.STOPPED,service.active.value.single().stage.value)
        service.enable(AcpCaller.TEAMS,false)
        assertEquals("failed",TurnRunner.run(session,"no retry").status)
        assertFalse(session.snapshot().running)
    }

    @Test fun jarvisStopsFollowsAndNeverAdoptsAnotherManagersTask()=fixture { chat,peer,project ->
        val service=chat.integrations
        val tasks=MutableStateFlow<Map<String,Task>>(emptyMap())
        fun adapter()=JarvisAcp(this,service,{it=="manager"},{tasks.value[it]},{tasks.value=tasks.value+(it.id to it)})
        service.enable(AcpCaller.JARVIS,true)
        val route=requireNotNull(service.route(AcpCaller.JARVIS))
        val manager=adapter()
        fun start(owner:String)=manager.start("public test","task",owner,route,route.project,"","")
        assertTrue(runCatching{start("other")}.isFailure)
        val first=start("manager")
        val call=service.active.value.single()
        assertFalse(service.show(call,"other"))
        assertTrue(service.show(call,"manager"))
        assertTrue(runCatching{manager.stop(first.copy(owner="other"))}.isFailure)
        assertTrue(runCatching{manager.follow(first,"replacement",false)}.isFailure)
        openWork(service.choose(call),workDraft(peer,project,1,"jarvisworker"))
        service.approve(call,service.review(call))
        val done=tasks.first{it[first.id]?.state==State.DONE}.getValue(first.id)
        assertEquals("Public answer by jarvisworker",done.result)
        assertTrue(runCatching{adapter().follow(done,"stale",false)}.isFailure)
        val next=manager.follow(done,"another question",false)
        assertEquals(1,next.followUps)
        assertEquals(first.id,next.id)
        assertEquals(State.FAILED,JarvisAcp.restored(AgentKind.ACP,next.state))
        manager.stop(next)
        assertFalse(manager.running(next.id))
        assertEquals(AcpCallStage.STOPPED,service.active.value.single().stage.value)
        val interrupted=start("manager")
        assertTrue(runCatching{manager.follow(interrupted,"",true)}.isFailure)
        assertEquals(State.STOPPED,tasks.value.getValue(interrupted.id).state)
        assertFalse(manager.running(interrupted.id))
        val other=start("manager")
        assertNull(JarvisAcp.resolve(listOf(next,other),"jarvis-acp-"))
        assertEquals(other,JarvisAcp.resolve(listOf(next,other),other.id))
        service.enable(AcpCaller.JARVIS,false)
        tasks.first{it[other.id]?.state==State.FAILED}
    }

    @Test fun notificationsOpenTheOwningPanelAndExposeNoQuestion()=fixture { chat,peer,project ->
        val root=chat.participant().chat
        suspend fun checkNotice(){
            val notice=chat.attention().first{it.isNotEmpty()}.single()
            assertEquals(root,notice.chat)
            assertEquals(64,notice.key.length)
            assertFalse(notice.toString().contains("private"))
            chat.openDecisions(root)
        }
        val thread=requireNotNull(chat.thread.value)
        val child=thread.create()
        openWork(child,workDraft(peer,project,1,"private"))
        thread.attach(child)
        thread.send(thread.prepare(child.participant().chat,"ask","fresh"))
        checkNotice()
        assertTrue(thread.open.value)
        assertTrue(child.decisions.value!!.open.value)
        assertNull(chat.alerts.value)
        child.answer(child.alerts.value!!.pending.single().ticket,true)
        child.isStreaming.first{!it}
        thread.open.value=false
        val work=requireNotNull(chat.assignments.value)
        val worker=work.newWorker()
        openWork(worker,workDraft(peer,project,1,"private-worker"))
        val report=work.start(work.review(AcpWorkRequest("ask")))
        worker.alerts.first{it!=null}
        checkNotice()
        assertTrue(work.open.value)
        assertTrue(worker.decisions.value!!.open.value)
        worker.answer(worker.alerts.value!!.pending.single().ticket,true)
        work.rows.first{rows->rows.any{it.ready}}
        work.open.value=false
        work.selected.value=null
        checkNotice()
        assertEquals(report.id,work.selected.value)
        work.acknowledge(work.claim(listOf(report.id),true))
        val service=chat.integrations
        service.enable(AcpCaller.JARVIS,true)
        val route=service.route(AcpCaller.JARVIS)!!
        val call=service.request(AcpCallRequest(AcpCaller.JARVIS,"private-owner",route.key,"ask private-task",route.project))
        service.selected.value=null
        service.panel.value=false
        chat.openDecisions("stale")
        assertFalse(service.panel.value)
        checkNotice()
        assertSame(call,service.selected.value)
        val callerWorker=service.choose(call)
        openWork(callerWorker,workDraft(peer,project,2,"caller-worker"))
        service.approve(call,service.review(call))
        service.selected.value=null
        service.panel.value=false
        val waiting=callerWorker.alerts.first{it!=null}!!.pending.single()
        checkNotice()
        assertTrue(service.panel.value)
        assertSame(call,service.selected.value)
        assertTrue(callerWorker.decisions.value!!.open.value)
        assertNull(chat.alerts.value)
        callerWorker.answer(waiting.ticket,true)
        val response=call.result.await()
        assertEquals("After decision",response.text)
        assertEquals(response.assignment,call.assignment)
        checkNotice()
        service.receive(call,AcpCaller.JARVIS,"private-owner")
        assertTrue(chat.attention().first().isEmpty())
    }
}
