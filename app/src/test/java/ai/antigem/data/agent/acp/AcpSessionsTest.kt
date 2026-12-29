package ai.antigem.data.agent.acp

import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.domain.model.MessageRole
import ai.antigem.i18n.L
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AcpSessionsTest {
    @get:Rule val temp=TemporaryFolder()

    @Test fun explicitV1LoadAndLocalReopen()=history(1,true)
    @Test fun explicitV2ReplayAndChildIsolation()=history(2,true)
    @Test fun noReplayMeansNoHistory()=history(2,false)
    @Test fun noMarkerFreezesTheResult()=history(2,true,missing=true)

    private fun history(dialect:Int,replay:Boolean,missing:Boolean=false) {
        val exe=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!exe.isNullOrBlank())
        val home=temp.newFolder()
        withAcpBridge(temp.newFolder()) { api ->
            val seed=authDraft(requireNotNull(exe),temp.newFolder(),dialect)
            val doc=seed.document.putValue("args",JsonArray(listOf(JsonPrimitive("--acp-history-peer"))))
                .putValue("environment",buildJsonObject { putJsonObject("set"){
                    put("LOOP","1")
                    if(missing) put("MARKER","missing")
                } })
            val backend=AcpChatBackend(this,ChatSessionStore(),home,{api})
            val actions=backend.profiles
            val draft=actions.storage.save(seed.copy(document=doc))
            val review=actions.reviewTest(actions.preflight(draft),chat=true,history=true)
            var opened:String?=null
            try {
                backend.startProfile(review){error("opened without choosing")}
                val shelf=requireNotNull(backend.agentSessions.value)
                shelf.refresh()
                assertTrue(shelf.page.value.entries.isEmpty())
                assertTrue(shelf.page.value.more)
                shelf.refresh(true)
                assertTrue(shelf.page.value.loop)
                assertTrue(shelf.supports("replay")&&shelf.supports("resume"))
                val row=shelf.page.value.entries.first()
                assertTrue(shelf.compatible(row))
                assertFalse(shelf.compatible(row.putText("cwd","/elsewhere")))
                shelf.rename("old","New name")
                assertEquals("New name",shelf.page.value.entries.last().text("title"))
                shelf.delete("old")
                assertEquals(1,shelf.page.value.entries.size)
                backend.restoreSession(shelf,"saved",replay){opened=it}
                val chat=requireNotNull(opened)
                assertEquals(!missing,backend.available(chat))
                if(missing) assertEquals(L.acp.replayWarning,backend.conversationError.value)
                if (replay) {
                    assertEquals(listOf("request","history only"),backend.messages.value.map { it.content })
                    assertEquals(listOf(MessageRole.USER,MessageRole.ASSISTANT),backend.messages.value.map { it.role })
                } else assertTrue(backend.messages.value.isEmpty())
                assertNull(backend.question.value)
                if(!missing) backend.closeSession()
                assertFalse(backend.available(chat))
            } finally {backend.close()}
            val reader=AcpChatBackend(this,ChatSessionStore(),home,{error("local history called a bridge")})
            try {
                reader.refreshLocal()
                val item=reader.localItems.value.single()
                assertEquals(opened,item.binding.chat)
                reader.editLocal(item,name="Private title")
                assertEquals("Private title",reader.conversations.value.single().title)
                reader.selectConversation(requireNotNull(opened))
                withTimeout(5000) { reader.isLoadingConversation.first { !it } }
                assertEquals(if(replay)2 else 0,reader.messages.value.size)
                assertTrue(reader.currentConversation.value!!.readOnly)
                assertEquals(reader.messages.value,reader.savedTranscript(item.binding.chat))
                if (replay) assertEquals("request\n\nhistory only",reader.freshContext(item).second)
                reader.editLocal(item,hidden=true)
                assertTrue(reader.conversations.value.isEmpty())
                reader.editLocal(item,hidden=false)
                assertEquals(1,reader.conversations.value.size)
                reader.clearLocal(item)
                assertTrue(reader.messages.value.isEmpty())
                assertTrue(reader.localItems.value.single().hidden)
            } finally {reader.close()}
        }
    }

    @Test fun freshDraftDoesNotSendOrLoseFocusPosition() = runBlocking {
        val folder = temp.newFolder()
        val id = "acp-" + java.util.UUID.randomUUID()
        val drafts = AcpDraftCache(folder,this,Dispatchers.IO) { fail("draft persistence failed") }
        drafts.change(id,AcpTextDraft("initial"))
        val value = AcpTextDraft("new text",1,3)
        drafts.change(id,value)
        assertEquals(value,drafts.current(id))
        val reopened = AcpDraftCache(folder,this,Dispatchers.IO) { fail("draft read failed") }
        withTimeout(5000) { while (reopened.read(id) != value) delay(15) }
        assertNull(reopened.read("acp-"+java.util.UUID.randomUUID()))
        assertTrue(runCatching { AcpTextDraft("x".repeat(100001)) }.isFailure)
        assertTrue(runCatching { drafts.change("../test",value) }.isFailure)
        drafts.change(id,AcpTextDraft(""))
        withTimeout(5000) { while (reopened.read(id)!=null) delay(15) }
        drafts.close()
        reopened.close()
    }

    @Test fun concurrentDraftClearIsAbsenceButDamageIsNot()=runBlocking {
        val root=temp.newFolder()
        val chat="acp-"+java.util.UUID.randomUUID()
        val path=root.resolve("acp/composer/$chat.json")
        val cache=AcpDraftCache(root,this,Dispatchers.IO){fail("draft reader must not write")}
        val value=AcpTextDraft("retained",2,5)
        val bytes=Json.encodeToString(AcpTextDraft.serializer(),value).encodeToByteArray()
        path.acpReplace(bytes)
        try{
            assertEquals(value,cache.read(chat))
            val writer=launch(Dispatchers.IO){
                repeat(120){
                    java.nio.file.Files.deleteIfExists(path.toPath())
                    path.acpReplace(bytes)
                }
            }
            do {
                val observed=cache.read(chat)
                assertTrue(observed==null || observed==value)
            }while(writer.isActive)
            writer.join()
            assertEquals(value,cache.read(chat))
            path.acpReplace("broken".encodeToByteArray())
            assertTrue(runCatching{cache.read(chat)}.isFailure)
            assertEquals("broken",path.readText())
            java.nio.file.Files.delete(path.toPath())
            assertNull(cache.read(chat))
        }finally{cache.close()}
    }

    @Test fun immediateSnapshotsIncludeEveryOriginalTimestamp() {
        val root=temp.newFolder()
        val sink=AcpHistory(root)
        val id="acp-"+java.util.UUID.randomUUID()
        val messages=List(12){ ai.antigem.domain.model.ChatMessage(conversationId=id,role=MessageRole.USER,content="text") }
        sink.save(id,messages)
        val file=root.resolve("acp/history/$id.json")
        assertTrue(Json.parseToJsonElement(file.readText()).jsonArray.all { "createdAt" in it.jsonObject })
        assertEquals(messages,AcpHistory(root).load(id))
    }

    @Test fun recoveryMarkerDoesNotSettleADifferentAttempt() {
        val home=temp.newFolder()
        val db=AcpLocalIndex(home)
        val chat="acp-"+java.util.UUID.randomUUID()
        db.pending(chat,"first","Request")
        db.pending(chat,"second","Request")
        db.settle(chat,"first")
        assertEquals("second",AcpLocalIndex(home).nonce(chat))
        db.settle(chat,"second")
        assertNull(db.nonce(chat))
        assertTrue(runCatching {db.title("../untrusted","bad")}.isFailure)
    }
}
