package ai.antigem.data.agent.acp

import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.Conversation
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.util.UUID

class AcpRecoveryTest{
    @get:Rule val temp=TemporaryFolder()

    @Test fun everyRepairHasAStableSearchResultAndSafeAdvice(){
        val inputs=listOf(
            "catalog_offline","catalog_invalid","source_changed","unsupported_target","installation_runtime",
            "installation_space","installation_integrity","installation_policy","installation_stale","installation_busy",
            "executable_unavailable","invalid_index","bad_reference","workspace_unavailable","launch","invalid_result",
            "extension_required","method_not_found","auth_required","login_terminal","login_url","account_changed",
            "settings","content","stale","cursor","unconfirmed","working","stop_pending","conflict","expired",
            "invalid_form","quota_exceeded","limit","file_scope","file_uncertain","terminal_gone","mcp_changed",
            "peer_offline","snapshot_required","reviewer_changed","unavailable_session","assignment_workspace",
            "assignment_ready","refusal","storage","release_changed","sensitive","stale_link","unrecognized-canary"
        )
        assertEquals(50,inputs.size)
        assertEquals(AcpRepair.entries,inputs.map{AcpRepair.forCode(it)})
        val scope=CoroutineScope(Dispatchers.Unconfined)
        val home=temp.newFolder()
        val actions=AcpProfileActions(AcpProfileStore(home)){error("recovery must not probe a bridge")}
        val editor=ai.antigem.ui.chat.AcpEditor(actions)
        val working=AcpDraft(project="/private-workspace")
        editor.open(working)
        editor.contextDraft="private prompt"
        inputs.forEachIndexed{i,code->
            editor.run(scope){throw AcpFailure(code)}
            assertEquals(AcpRepair.entries[i],editor.repair)
            assertSame(working,editor.draft)
            assertEquals("private prompt",editor.contextDraft)
            assertNull(editor.pending)
            assertFalse(editor.busy)
            val id="R"+(i+1).toString().padStart(2,'0')
            val case=AcpRepair.forCode(code)
            assertEquals(case,AcpRepair.entries.single{it.matches(id)})
            assertTrue(case.problem().isNotBlank())
            assertTrue(case.fix().isNotBlank())
            assertFalse(case.fix().contains("canary"))
            assertTrue(case.matches(case.problem()))
            val safe=AcpHealth(AcpStage.HELD,AcpSubmission.UNKNOWN,case,
                app="SECRET@CANARY",bridge="https://private.invalid",platform="/secret/phone")
                .summary(case,true,true,emptyList())
            assertTrue(safe.contains("observed=$id"))
            assertFalse(safe.contains("SECRET"))
            assertFalse(safe.contains("/secret"))
            assertFalse(safe.contains("private"))
        }
        scope.cancel()
    }

    @Test fun diagnosticsNeverContactAnOwnerOrChangeDrafts()=runBlocking {
        val store=ChatSessionStore()
        val original=Conversation(agent=AgentKind.LOCAL)
        store.currentConversation.value=original
        val home=temp.newFolder()
        val backend=AcpChatBackend(this,store,home,{error("unexpected connection")})
        try{
            val id="acp-"+UUID.randomUUID()
            val draft=AcpTextDraft("private prompt and api_key=secret")
            backend.drafts.change(id,draft)
            backend.launchError.value="private server"
            backend.conversationError.value="/private/account"
            backend.agentLabel.value="private name"
            backend.appVersion="3.1.0-beta.2"
            backend.quotaBlocked.value=true
            val health=backend.health()
            assertEquals(AcpRepair.R33,health.issue)
            assertEquals(AcpStage.HELD,health.stage)
            val safe=health.summary(null,false,false,emptyList())
            assertFalse(safe.contains("3.1.0"))
            assertFalse(safe.contains("cursor="))
            val extended=health.summary(AcpRepair.R33,true,true,emptyList())
            assertTrue(extended.contains("3.1.0-beta.2"))
            assertFalse(extended.contains("private"))
            assertFalse(extended.contains(id))
            assertEquals(original,store.currentConversation.value)
            assertEquals(draft,backend.drafts.read(id))
            assertTrue(backend.trace.changes.value.isEmpty())
            assertTrue(backend.integrations.allowed.value.isEmpty())
        }finally{backend.close()}
    }

    @Test fun traceIsOptInBoundedAndExpires()=runBlocking {
        var now=0L
        val trace=AcpTrace(this){now}
        trace.add(AcpStage.WORKING)
        assertTrue(trace.changes.value.isEmpty())
        trace.begin(AcpStage.LIVE)
        repeat(100){
            now+=1000000
            trace.add(if(it%2==0)AcpStage.WORKING else AcpStage.LIVE)
        }
        assertEquals(32,trace.changes.value.size)
        assertEquals(100L,trace.changes.value.last().ms)
        now=300000000000L
        trace.add(AcpStage.DECISION)
        assertTrue(trace.changes.value.isEmpty())
        trace.begin(AcpStage.HELD)
        trace.clear()
        assertTrue(trace.changes.value.isEmpty())
    }

    @Test fun storageCountsOnlyOwnedFiles(){
        val root=temp.newFolder()
        val owned=root.resolve("acp").also{it.mkdir()}
        owned.resolve("sample").writeBytes(ByteArray(8))
        val outside=temp.newFile().also{it.writeBytes(ByteArray(40))}
        assertEquals(AcpSpace(8,false),acpSpace(root))
        if(!System.getProperty("os.name").orEmpty().startsWith("Windows")){
            Files.createSymbolicLink(owned.resolve("external").toPath(),outside.toPath())
            assertEquals(AcpSpace(8,true),acpSpace(root))
        }
        assertEquals(40L,outside.length())
    }

    @Test fun clearingTranscriptKeepsUnsentTextMediaAndUnknownReceipts(){
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        val home=temp.newFolder()
        withAcpBridge(temp.newFolder()){api->
            val live=AcpChatBackend(this,ChatSessionStore(),home,{api})
            try{
                openWork(live,workDraft(requireNotNull(peer),temp.newFolder(),1,"private"))
                assertTrue(live.submit("public test"))
                live.isStreaming.first{!it}
            }finally{live.close()}
            val local=AcpChatBackend(this,ChatSessionStore(),home,{error("unexpected connection")})
            try{
                local.refreshLocal()
                val item=local.localItems.value.single()
                val id=item.binding.chat
                val text=AcpTextDraft("unsent")
                val files=AcpPending(listOf(AcpContent.link("file:///project/example","example")))
                local.drafts.change(id,text)
                AcpMediaStore(home).savePending(id,files)
                local.localIndex.pending(id,"receipt","pending")
                assertTrue(runCatching{local.clearLocal(item)}.isFailure)
                assertTrue(local.savedTranscript(id).isNotEmpty())
                assertEquals("receipt",local.localIndex.nonce(id))
                local.localIndex.settle(id,"receipt")
                local.clearLocal(item)
                assertTrue(local.savedTranscript(id).isEmpty())
                assertEquals(text,local.drafts.read(id))
                assertEquals(files,local.savedMedia(id))
                assertEquals("unsent",local.freshContext(item).second)
            }finally{local.close()}
        }
    }

    @Test fun diagnosticStagesReflectActualHostAndRemainScoped(){
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        withAcpBridge(temp.newFolder()){api->
            val chat=AcpChatBackend(this,ChatSessionStore(),temp.newFolder(),{api})
            try{
                openWork(chat,workDraft(requireNotNull(peer),temp.newFolder(),1,"private-one"))
                assertNotEquals("?",chat.health().bridge)
                chat.trace.begin(chat.health().stage)
                assertTrue(chat.submit("ask secret question"))
                chat.alerts.first{it!=null}
                val state=chat.health()
                assertEquals(AcpStage.DECISION,state.stage)
                assertEquals(1,state.pending)
                assertTrue(chat.trace.changes.value.any{it.stage==AcpStage.WORKING})
                val report=state.summary(null,true,true,chat.trace.changes.value)
                assertFalse(report.contains("private-one"))
                assertFalse(report.contains("secret question"))
                chat.answer(chat.alerts.value!!.pending.single().ticket,true)
                chat.isStreaming.first{!it}
                assertEquals(AcpSubmission.SETTLED,chat.health().delivery)
                openWork(chat,workDraft(peer,temp.newFolder(),2,"private-two"))
                assertTrue(chat.trace.changes.value.isEmpty())
                assertEquals(AcpSubmission.NONE,chat.health().delivery)
            }finally{chat.close()}
        }
    }
}
