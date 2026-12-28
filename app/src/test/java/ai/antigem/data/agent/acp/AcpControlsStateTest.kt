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

internal fun optionsDraft(peer:String, project:File, version:Int):AcpDraft {
    val seed=authDraft(peer,project,version)
    val doc=seed.document.putValue("args",JsonArray(listOf(JsonPrimitive("--acp-options-peer"))))
        .putValue("options",Json.parseToJsonElement("""[
            {"configId":"new-feature","value":true},
            {"configId":"new-engine","choice":"turbo","required":true}
        ]"""))
        .putValue("environment",Json.parseToJsonElement("""{"set":{"EXPECT_CONTEXT":"yes"}}"""))
        .putValue("systemPrompt",Json.parseToJsonElement("""{"mode":"append","blocks":["Review changes"]}"""))
        .putValue("context",Json.parseToJsonElement("""[{"name":"note","text":"Hand-picked note"}]"""))
    return seed.copy(document=doc)
}

class AcpControlsStateTest {
    @get:Rule val temp=TemporaryFolder()

    @Test fun v1CommandAndBoolean() = runSettings(1)
    @Test fun v2SetupOverwritesEarlierCommands() = runSettings(2)

    private fun runSettings(version:Int) {
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        withAcpBridge(temp.newFolder()) { api ->
            val backend=AcpChatBackend(this,ChatSessionStore(),temp.newFolder(),{api})
            val actions=backend.profiles
            try {
                val d=actions.storage.save(optionsDraft(requireNotNull(peer),temp.newFolder(),version))
                val info=actions.preflight(d)
                assertTrue(info.report.toString(),info.passed)
                assertEquals("append",info.report.obj("systemPrompt").field("mode"))
                assertEquals(64,info.report.list("context").single().jsonObject.text("revision").length)
                val opts=actions.inspectOptions(actions.reviewTest(info,options=true))
                assertEquals(listOf("new-engine","new-feature","intensity"),opts.map { it.id })
                assertEquals("group-a",opts.first().choices.first().group)
                assertFalse(opts[1].value!!.boolean)
                assertNull(backend.currentConversation.value)
                val open=actions.reviewTest(actions.preflight(d),chat=true)
                backend.startProfile(open,backend::selectConversation)
                val state=backend.controls.value
                assertTrue(state.held)
                assertEquals("Standard",state.model)
                assertEquals(1,state.ignored.size)
                assertTrue(state.options[1].value!!.boolean)
                assertFalse(backend.submit("blocked"))
                assertEquals(if(version==1)"earlier" else "new-command",state.commands.single().name)
                val first=state.options.first()
                assertTrue(runCatching {backend.changeSetting(state.revision,first,JsonPrimitive("Fastest"))}.isFailure)
                backend.saveSetting(state.revision,first,JsonPrimitive("basic"),false)
                assertEquals(2L,actions.storage.current(d.id)!!.revision)
                assertTrue(backend.controls.value.held)
                backend.changeSetting(state.revision,first,JsonPrimitive("turbo"))
                val confirmed=withTimeout(5000){backend.controls.first { it.commands.isEmpty() && !it.held }}
                assertEquals("Fastest",confirmed.model)
                assertEquals(listOf("intensity"),confirmed.missing)
                assertFalse(backend.runCommand(state.commands.first(),"bad",state.revision))
                assertTrue(runCatching{backend.changeSetting(state.revision)}.isFailure)
                val second=confirmed.options.single { it.type=="boolean" }
                backend.changeSetting(confirmed.revision,second,JsonPrimitive(false))
                assertFalse(backend.controls.value.options[1].value!!.boolean)
                assertTrue(backend.submit("/fresh  file name"))
                val during=withTimeout(5000){backend.controls.first { it.commands.any { it.name=="mid-turn" } }}
                withTimeout(5000){backend.isStreaming.first{!it}}
                assertEquals("end_turn",backend.outcome.value)
                assertEquals("File or folder",during.commands.single().hint)
            } finally {backend.close()}
        }
    }

    @Test fun commandsHonorWhitespaceCaseAndBoundaries() {
        val command=AcpCommand("review","Check",true,"task")
        val view=AcpControlsState(commands=listOf(command,AcpCommand("review-more","Check more")))
        assertEquals("/review   A B",command.text("  A B"))
        assertEquals(command,view.findCommand("/review\tok"))
        assertNull(view.findCommand("/Review ok"))
        assertNull(view.findCommand("/reviewed"))
        assertNull(view.findCommand(" /review"))
        assertEquals(2,view.complete("/rev").size)
        assertTrue(view.complete("/review ").isEmpty())
        assertEquals("/review",command.item().command)
        assertTrue(view.collides("/review help",listOf("REVIEW")))
        assertFalse(view.collides("/review-more help",listOf("review")))
        assertFalse(view.collides("text /review",listOf("review")))
    }

    @Test fun unknownControlCannotBeCastToAnEditableType() {
        val model=AcpSetting("future","other","Future",value=JsonPrimitive("1"))
        assertFalse(model.writable)
        assertFalse(model.allows(JsonPrimitive("1")))
        val selector=AcpSetting("precision","select","Precise",choices=listOf(AcpChoice("01","One")))
        assertFalse(selector.allows(JsonPrimitive(1)))
        assertFalse(selector.allows(JsonPrimitive("One")))
        assertEquals("01",selector.preference(JsonPrimitive("01")).field("choice"))
        val doc=AcpDocuments.template().putValue("systemPrompt",Json.parseToJsonElement("""{"mode":"append","blocks":[""]}"""))
        assertTrue(runCatching { AcpDocuments.parse(doc.toString()) }.isFailure)
    }
}
