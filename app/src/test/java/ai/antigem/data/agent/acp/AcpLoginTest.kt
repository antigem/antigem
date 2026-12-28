package ai.antigem.data.agent.acp

import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.i18n.L
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

internal fun authDraft(executable: String, project: File, dialect: Int): AcpDraft {
    val doc = AcpDocuments.template("existing","Account lab")
        .putText("program",executable).putText("account","my-account")
        .putValue("args",JsonArray(listOf(JsonPrimitive("--acp-auth-peer"))))
        .putValue("protocol",buildJsonObject { put("preferred",dialect);putJsonArray("allowed") { add(dialect) } })
    return AcpDraft(document=doc,project=project.canonicalPath)
}

class AcpLoginTest {
    @get:Rule val temp = TemporaryFolder()

    private fun run(dialect: Int, test: suspend CoroutineScope.(AcpChatBackend,AcpLogin,File) -> Unit) {
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        withAcpBridge(temp.newFolder()) { api ->
            val home=temp.newFolder()
            val backend=AcpChatBackend(this,ChatSessionStore(),home,{api})
            try {
                val account=backend.profiles
                val draft=account.storage.save(authDraft(requireNotNull(peer),temp.newFolder(),dialect))
                val preview=account.preflight(draft)
                val approval=account.reviewTest(preview,chat=true)
                backend.startProfile(approval) { error("Session opened without login decision") }
                val pending=requireNotNull(backend.login.value)
                assertEquals("unauthenticated",pending.view.value.field("state"))
                assertEquals(4,pending.view.value.list("methods").size)
                test(backend,pending,home)
            } finally { backend.close() }
        }
    }

    @Test fun lateBrowserInspectionCannotRestoreBusyAfterLogin()=runBlocking {
        val started=CompletableDeferred<Unit>()
        val resume=CompletableDeferred<Unit>()
        val api=object:AcpBridge{
            override val connection="synthetic"
            override suspend fun post(action:String,body:JsonObject):JsonElement{
                val inspect=action=="account_inspect"
                if(inspect){started.complete(Unit);resume.await()}
                return buildJsonObject{
                    put("epoch",4);put("snapshot",if(inspect)10 else 11)
                    put("state","authenticated");put("busy",inspect)
                }
            }
        }
        val dialog=AcpLogin(api,JsonObject(emptyMap()),"fixture")
        val delayed=async{dialog.refresh()}
        started.await()
        dialog.refresh("login","browser")
        resume.complete(Unit)
        delayed.await()
        assertEquals("false",dialog.view.value.field("busy"))
        assertEquals("11",dialog.view.value.field("snapshot"))
    }

    @Test fun v1SignsInAndLogsOut() = run(1) { backend,dialog,home ->
        assertTrue(runCatching { dialog.openSession() }.isFailure)
        assertTrue(runCatching { dialog.refresh("login","terminal") }.isFailure)
        dialog.refresh("login","direct")
        assertEquals("Test user",dialog.view.value.list("accounts").single().jsonObject.field("label"))
        var id:String?=null
        backend.continueAfterLogin(dialog){id=it}
        assertTrue(dialog.view.value.isEmpty())
        assertTrue(backend.available(requireNotNull(id)))
        backend.manageAccount()
        val manager=requireNotNull(backend.login.value)
        manager.refresh()
        manager.refresh("logout")
        assertTrue(manager.view.value.list("accounts").isEmpty())
        withTimeout(5000){backend.conversationError.first{it==L.acp.authChanged}}
        assertFalse(backend.available(requireNotNull(id)))
        assertFalse(backend.submit("no automatic resend"))
        assertTrue(home.walk().filter{it.isFile}.none{it.readText().contains("PRIVATE@")})
    }

    @Test fun v2BrowserApprovalAndExpiryAreBoundToConnection() = run(2) { backend,dialog,home ->
        val flow=async{dialog.refresh("login","browser")}
        val req=withTimeout(5000){
            while(dialog.view.value.obj("browser").isEmpty()){delay(30);dialog.refresh()}
            dialog.view.value.obj("browser")
        }
        var opens=0
        assertEquals("agent.example.org",req.text("host"))
        assertTrue(runCatching{dialog.browser("wrong","accept"){opens++}}.isFailure)
        assertEquals(0,opens)
        dialog.browser(req.text("ticket"),"accept") { url ->
            assertEquals("https://agent.example.org/login?challenge=URL_CANARY",url)
            opens++
        }
        flow.await()
        assertEquals(1,opens)
        assertTrue(runCatching{dialog.browser(req.text("ticket"),"accept"){opens++}}.isFailure)
        var id:String?=null
        backend.continueAfterLogin(dialog){id=it}
        assertTrue(backend.submit("one accepted message"))
        withTimeout(5000){backend.conversationError.first { it==L.acp.authChanged }}
        assertFalse(backend.available(requireNotNull(id)))
        assertFalse(backend.submit("one accepted message"))
        assertEquals(1,backend.messages.value.count{it.content=="one accepted message"})
        assertTrue(home.walk().filter{it.isFile}.none{it.readText().contains("URL_CANARY")})
    }

    @Test fun terminalExitRequiresReinitialization() = run(2) { backend,dialog,home ->
        val review=dialog.reviewTerminal("terminal")
        assertFalse(review.toString().contains("interactive"))
        dialog.startTerminal(review)
        withTimeout(5000){
            while(!dialog.view.value.obj("terminal").field("output").contains("Private login")){
                delay(30);dialog.refresh()
            }
        }
        dialog.write("yes\n")
        withTimeout(5000){
            while(dialog.view.value.obj("terminal").field("exit")!="0"){delay(30);dialog.refresh()}
        }
        assertTrue(runCatching { dialog.openSession() }.isFailure)
        backend.reconnectAfterTerminal(dialog){error("A process exit is not an account assertion")}
        val second=requireNotNull(backend.login.value)
        assertNotEquals(dialog.viewer,second.viewer)
        assertEquals("unauthenticated",second.view.value.field("state"))
        assertTrue(home.walk().filter{it.isFile}.none{it.readText().contains("Private login")})
        backend.dismissAccount(second)
        assertNull(backend.login.value)
    }

    @Test fun cancelledBrowserNeverOpens() = run(1) { backend,dialog,_ ->
        val flow=async {runCatching {dialog.refresh("login","browser")}}
        withTimeout(5000){while(dialog.view.value.obj("browser").isEmpty()){delay(30);dialog.refresh()}}
        dialog.refresh("cancel")
        assertTrue(flow.await().isFailure)
        backend.dismissAccount(dialog)
        assertTrue(dialog.view.value.isEmpty())
    }
}
