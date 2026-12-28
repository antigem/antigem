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

class AcpInstallTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun sourceUpdatesAreExplicitAndKeepPersonalizedDraftAvailable() {
        val entry = AcpCatalog.seed.agents.single { it.id == "codex-acp" }
        val doc = AcpDocuments.fromCatalog(entry,entry.routes.single())
            .putText("program","/old").putText("managed","previous").putText("account","work")
        val draft = AcpDraft(document=doc)
        assertNull(draft.updateFrom(entry))
        assertNull(draft.updateFrom(entry.copy(source=AcpSource("local/other"),version="2000.0.0")))
        val candidate = draft.updateFrom(entry.copy(version="2000.0.0"))!!
        assertEquals("work",candidate.field("account"))
        assertFalse(candidate.containsKey("managed"))
        assertEquals("",candidate.field("program"))
        assertEquals("previous",draft.document.field("managed"))
        assertFalse(draft.copyAsNew().document.containsKey("managed"))
    }

    @Test fun operatorSuppliedArtifactRunsOnlyAfterActivation() {
        withAcpBridge(temp.newFolder()) { endpoint ->
            var current = true
            val api = object : AcpBridge by endpoint { override fun isCurrent() = current }
            val home = temp.newFolder()
            val work = temp.newFolder("Private workspace")
            val binary = File(requireNotNull(System.getenv("ANTIGEM_ACP_TEST_BRIDGE"))).canonicalFile
            val hash = binary.readBytes().acpHash()
            val target = AcpHostFacts.local().copy(libc="glibc").target
            val route = AcpDistribution("binary", target, "https://example.invalid/no-network", hash, "bin/agent",
                args = listOf("--acp-fixture"))
            val entry = AcpListing(AcpSource("local/test"),"tester","Local tester","1.0.0",routes=listOf(route))
            val state = ChatSessionStore()
            val backend = AcpChatBackend(this,state,home,{ api })
            val actions = backend.profiles
            val storage = actions.storage
            val config = storage.save(AcpDraft(document=AcpDocuments.fromCatalog(entry,route),project=work.canonicalPath))
            val session = actions.installation(config)
            try {
                assertEquals(hash,session.locate(binary.path).text("digest"))
                assertTrue(session.state().list("versions").isEmpty())
                val v = session.preview(AcpInstallInputs(local=binary.path)).list("versions").single().jsonObject
                assertEquals("review",v.text("state"))
                assertTrue(runCatching { session.preview(AcpInstallInputs(digest="0".repeat(64))) }.isFailure)
                val acquired = session.perform(AcpInstallStep.ACQUIRE,v).list("versions").single().jsonObject
                assertEquals("acquired",acquired.text("state"))
                val staged = session.perform(AcpInstallStep.STAGE,v).list("versions").single().jsonObject
                assertEquals("staged",staged.text("state"))
                assertTrue(runCatching { session.perform(AcpInstallStep.ACTIVATE,v) }.isFailure)
                val selected = storage.save(config.copy(document=session.select(staged)))
                assertTrue(runCatching { session.perform(AcpInstallStep.REMOVE,v) }.isFailure)
                val next = actions.installation(selected)
                val check = actions.preflight(selected)
                assertTrue(check.report.toString(),check.passed)
                assertTrue(runCatching { actions.reviewTest(check,chat=true) }.isFailure)
                assertEquals(1,actions.test(actions.reviewTest(check)))
                assertFalse(actions.observations.value.getValue(entry.key).ready)
                next.perform(AcpInstallStep.ACTIVATE,staged)
                assertTrue(actions.observations.value.getValue(entry.key).ready)
                val approval = actions.reviewTest(actions.preflight(selected),chat=true)
                var opened: String? = null
                backend.startProfile(approval) { opened=it }
                assertEquals("Local tester",backend.agentLabel.value)
                assertFalse(backend.example.value)
                val id = requireNotNull(opened)
                assertTrue(backend.available(id))
                assertTrue(backend.key(id)!!.server.contains(selected.id))
                assertTrue(backend.submit("probe"))
                val question = withTimeout(5_000) { backend.question.first { it != null }!! }
                backend.answer(question.ticket,true)
                withTimeout(5000) { backend.isStreaming.first { !it } }
                assertEquals("end_turn",backend.outcome.value)
                assertTrue(backend.messages.value.any { it.content.contains("built-in sample") })
                next.perform(AcpInstallStep.DISABLE,staged)
                assertFalse(actions.observations.value.getValue(entry.key).ready)
                assertTrue(runCatching { next.perform(AcpInstallStep.REMOVE,staged) }.isFailure)
                assertTrue(backend.available(id))
                current = false
                assertFalse(actions.observationsCurrent())
                assertTrue(binary.isFile)
            } finally {
                backend.close()
            }
        }
    }
}
