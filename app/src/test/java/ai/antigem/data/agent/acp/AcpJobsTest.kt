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

internal fun jobDraft(peer:String,project:File,version:Int):AcpDraft{
    val seed=authDraft(peer,project,version)
    return seed.copy(document=seed.document.putValue("args",JsonArray(listOf(JsonPrimitive("--acp-terminal-peer"))))
        .putValue("policies",buildJsonObject{put("terminal",true)}))
}

class AcpJobsTest {
    @get:Rule val temp=TemporaryFolder()
    private fun run(version:Int,action:suspend (AcpChatBackend,AcpDecisions,File)->Unit) {
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrEmpty())
        withAcpBridge(temp.newFolder()){api->
            val home=temp.newFolder()
            val backend=AcpChatBackend(this,ChatSessionStore(),home,{api})
            val project=temp.newFolder()
            try{
                val profiles=backend.profiles
                val draft=profiles.storage.save(jobDraft(requireNotNull(peer),project,version))
                backend.startProfile(profiles.reviewTest(profiles.preflight(draft),chat=true),backend::selectConversation)
                val requests=requireNotNull(backend.decisions.value)
                assertTrue(backend.submit("do work"))
                withTimeout(10000){ action(backend,requests,project) }
                assertFalse(home.walk().filter{it.isFile}.any{it.readText().contains("literal value")})
            }finally{backend.close()}
        }
    }

    @Test fun reviewedCommandAndRetainedTail()=run(1){chat,requests,project->
        val decision=requests.inbox.first{it?.pending?.any{d->d.kind=="terminal"}==true}!!.pending.single()
        val jobs=requests.jobs
        val command=jobs.review(decision)
        assertEquals(project.canonicalPath,command.cwd)
        assertEquals("one argument",command.args.last())
        assertEquals("literal value",command.environment["TEST_ACP_NAME"])
        assertEquals(9,command.limit)
        assertTrue(runCatching{jobs.start(decision,command,false,true)}.isFailure)
        assertTrue(jobs.list().jobs.isEmpty())
        val row=jobs.start(decision,command,true,true)
        assertTrue(row.pid>0)
        chat.isStreaming.first{!it}
        assertEquals("end_turn",chat.outcome.value)
        val released=jobs.list().jobs.single()
        assertEquals(row.terminalId,released.terminalId)
        assertTrue(released.released)
        assertEquals(0L,released.exitStatus?.exitCode)
        val tail=jobs.read(released.sessionId,row.terminalId)
        assertTrue(tail.truncated)
        assertEquals("😁done",tail.output)
        assertTrue(runCatching{jobs.signal(released,"kill")}.isFailure)
        assertTrue(runCatching{jobs.start(decision,command,true,true)}.isFailure)
        jobs.withdraw()
        assertFalse(jobs.list().enabled)
    }

    @Test fun displayOnlyAfterIdleAndCancellation()=run(2){chat,requests,_->
        chat.isStreaming.first{!it}
        val jobs=requests.jobs
        val state=chat.activity.value
        assertEquals("paused",state.tools["task"]?.field("status"))
        val terminal=state.terminals.getValue("tty")
        assertEquals("hello 😇",terminal.field("text"))
        assertEquals("100",terminal.obj("size").field("cols"))
        assertEquals(2,state.background.size)
        val initial=jobs.list()
        assertFalse(initial.enabled)
        assertTrue(initial.jobs.isEmpty())
        val process=initial.items.single{it.kind=="terminal"}
        val tool=initial.items.single{it.kind=="tool_call"}
        assertTrue(process.cancellable&&tool.cancellable)
        assertTrue(runCatching{jobs.read(process.sessionId,process.id)}.isFailure)
        assertTrue(runCatching{jobs.cancel(process.copy(review="forged"))}.isFailure)
        jobs.cancel(process)
        assertTrue(runCatching{jobs.cancel(process)}.isFailure)
        chat.activity.first{it.terminals["tty"]?.obj("exitStatus")?.field("signal")=="SIGTERM"}
        assertEquals("paused",chat.activity.value.tools.getValue("task").field("status"))
        jobs.cancel(tool)
        chat.activity.first{it.tools["task"]?.field("status")=="cancelled"}
        assertTrue(jobs.list().items.all{it.final&&!it.cancellable})
        assertFalse(chat.isStreaming.value)
        assertEquals("hello 😇",chat.activity.value.terminals["tty"]?.field("text"))
    }

    @Test fun neutralizesEscapesAndNeverEvaluatesControlStrings(){
        assertEquals("one two",acpTerminalText("one\u001b]52;c;clip\u0007 \u001b[31mtwo\u001b[0m"))
        assertEquals("label",acpTerminalText("\u001b]8;;https://invalid.example\u001b\\label\u001b]8;;\u001b\\"))
        assertEquals("plain",acpTerminalText("plain\u001bPpartial"))
        assertEquals("ok",acpTerminalText("\u009dhidden\u009cok"))
    }
}
