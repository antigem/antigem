package ai.antigem.data.agent.acp

import ai.antigem.data.agent.ChatSessionStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

internal fun fileDraft(peer:String,work:java.io.File):AcpDraft{
    val seed=authDraft(peer,work,1)
    return seed.copy(document=seed.document
        .putValue("args",JsonArray(listOf(JsonPrimitive("--acp-file-peer"))))
        .putValue("policies",buildJsonObject{put("filesRead",true);put("filesWrite",true)}))
}

class AcpFilesTest {
    @get:Rule val temp=TemporaryFolder()

    @Test fun reviewedRangeWriteAndUndo(){
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrEmpty())
        withAcpBridge(temp.newFolder()){api->
            val home=temp.newFolder()
            val work=temp.newFolder()
            val file=work.resolve("test.txt")
            val original="private-first\ntwo\nprivate-last\n"
            file.writeText(original)
            val backend=AcpChatBackend(this,ChatSessionStore(),home,{api})
            try{
                val profiles=backend.profiles
                val draft=profiles.storage.save(fileDraft(requireNotNull(peer),work))
                backend.startProfile(profiles.reviewTest(profiles.preflight(draft),chat=true),backend::selectConversation)
                val requests=requireNotNull(backend.decisions.value)
                val service=requests.files
                assertTrue(backend.submit("apply"))
                suspend fun waitFor(kind:String)=withTimeout(7000){
                    requests.inbox.first{box->box?.pending?.any{it.kind==kind}==true}!!.pending.single{it.kind==kind}
                }
                val read=waitFor("file_read")
                assertTrue(requests.inbox.value!!.filesRead && requests.inbox.value!!.filesWrite)
                assertEquals(file.absolutePath,read.path)
                assertEquals(2L,read.start)
                assertEquals(1L,read.limit)
                val sample=service.preview(read)
                assertEquals("two\n",sample.view.read)
                assertEquals("",sample.view.before)
                assertTrue(runCatching{service.preview(read.copy(path="elsewhere"))}.isFailure)
                service.apply(sample)
                val write=waitFor("file_write")
                val stale=service.preview(write)
                file.writeText("local edit\n")
                assertTrue(runCatching{service.apply(stale)}.isFailure)
                assertEquals("local edit\n",file.readText())
                file.writeText(original)
                val change=service.preview(write)
                assertEquals(original,change.view.before)
                assertEquals("updated\n",change.view.after)
                assertTrue(service.apply(change).receipt.isNotBlank())
                assertTrue(runCatching{service.apply(change)}.isFailure)
                withTimeout(7000){backend.isStreaming.first{!it}}
                assertEquals("updated\n",file.readText())
                assertEquals(listOf(file.absolutePath),service.changes())
                service.withdraw("read")
                assertFalse(requests.inbox.value!!.filesRead)
                assertTrue(requests.inbox.value!!.filesWrite)
                val undo=service.checkpoint(file.absolutePath)
                assertEquals(original,undo.view.after)
                assertEquals("applied",service.apply(undo).outcome)
                assertEquals(original,file.readText())
                assertTrue(service.changes().isEmpty())
                service.withdraw("write")
                assertTrue(runCatching{service.checkpoint(file.absolutePath)}.isFailure)
                assertTrue(home.walk().filter{it.isFile}.none{it.readText().contains("private-first")})
            }finally{backend.close()}
        }
    }

    @Test fun bufferChoiceAndConcurrentEditing()=runBlocking {
        val ticket=AcpDecision("t","p","file_read","f",1,2,path="/root/file")
        val box=AcpInbox("chat","one","s","p","a","/root","h",false,listOf(ticket))
        var tab=AcpBuffer(ticket.path,"saved","unsaved",true)
        var sends=0
        val api=object:AcpBridge{
            override val connection="local"
            override suspend fun post(action:String,body:JsonObject):JsonElement{
                sends++
                val b=body.obj("file").obj("editor")
                val result=AcpFileView(ticket.path,b.text("source"),"UTF-8","none","","",
                    b.field("content").ifEmpty{"saved"},"revision","token",false,false)
                return Json.encodeToJsonElement(result)
            }
        }
        val files=AcpFiles(api,{JsonObject(emptyMap())},{box},{},object:AcpEditorFiles{
            override fun get(path:String)=tab
        })
        assertEquals("saved",files.preview(ticket).view.read)
        val draft=files.preview(ticket,true)
        assertEquals("unsaved",draft.view.read)
        tab=tab.copy(text="different")
        assertTrue(runCatching{files.apply(draft)}.isFailure)
        assertTrue(runCatching{files.checkpoint(tab.path)}.isFailure)
        tab=tab.copy(external=true)
        assertTrue(runCatching{files.preview(ticket,true)}.isFailure)
        assertEquals(2,sends)
    }

    @Test fun diffAndUnicodePaging(){
        val data="123😎\r\n\u202e\u0007\\r\n"
        val pages=AcpFileDiff.pages(data,4)
        assertEquals(data,pages.joinToString(""))
        assertTrue(pages.none{it.last().isHighSurrogate()})
        val safe=AcpFileDiff.visible(data)
        assertTrue(safe.contains("\\u202e\\u0007"))
        assertTrue(safe.contains("\\r\\n"))
        val diff=AcpFileDiff.hunk("old\nsame\n","new\nsame\n")
        assertTrue(diff.contains("- old\\n\n+ new\\n"))
        assertFalse(diff.contains("same"))
    }
}
