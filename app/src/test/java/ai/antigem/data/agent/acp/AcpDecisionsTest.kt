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

internal fun decisionDraft(peer:String,project:File,dialect:Int):AcpDraft{
    val seed=authDraft(peer,project,dialect)
    return seed.copy(document=seed.document.putValue("args",JsonArray(listOf(JsonPrimitive("--acp-decision-peer"))))
        .putValue("policies",buildJsonObject { put("questions",true);put("children",true) }))
}

class AcpDecisionsTest {
    @get:Rule val temp=TemporaryFolder()
    @Test fun v1FormAndChildUrl()=exercise(1)
    @Test fun v2FormAndChildUrl()=exercise(2)
    private fun exercise(version:Int){
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrEmpty())
        withAcpBridge(temp.newFolder()){api->
            val home=temp.newFolder()
            // Await the final event batch and its atomic snapshot rename
            // before enumerating every file for private data.
            val externalUrl=coroutineScope {
                val backend=AcpChatBackend(this,ChatSessionStore(),home,{api})
                val profiles=backend.profiles
                try {
                    val d=profiles.storage.save(decisionDraft(requireNotNull(peer),temp.newFolder(),version))
                    backend.startProfile(profiles.reviewTest(profiles.preflight(d),chat=true),backend::selectConversation)
                    val inbox=requireNotNull(backend.decisions.value)
                    assertTrue(backend.submit("one"))
                    val data=withTimeout(5000){inbox.inbox.first{it?.pending?.size==2}!!}
                    assertEquals("main",data.root)
                    assertEquals(d.id,data.profile)
                    assertEquals(2,backend.alerts.value?.pending?.size)
                    val form=data.pending.single { it.kind=="form" }
                    val external=data.pending.single {it.kind=="url"}
                    assertEquals("child",external.session)
                    assertEquals("agent.example",external.host)
                    assertNotEquals(form.ticket,external.ticket)
                    val values=AcpAnswers.defaults(form)
                    assertEquals(JsonPrimitive(false),values["safe"])
                    assertTrue(runCatching{AcpAnswers.review(form,values)}.isFailure)
                    val chosen=values.putText("count","2").putText("one","a")
                        .putValue("many",JsonArray(listOf(JsonPrimitive("y")))).putText("project","Canary")
                    inbox.edit(form,chosen)
                    inbox.select(data.pending.indexOf(external))
                    inbox.open.value=false
                    inbox.refresh()
                    backend.openDecisions(data.chat)
                    assertTrue(inbox.open.value)
                    assertEquals(chosen,inbox.answers.value[form.ticket])
                    assertTrue(runCatching {inbox.answer(form.copy(proof="wrong"),"decline")}.isFailure)
                    var opened=0
                    if (version==1) inbox.answer(external,"decline")
                    else inbox.answer(external,"accept",opener={uri->assertEquals(external.url,uri);opened++})
                    assertEquals(if(version==1)0 else 1,opened)
                    val answer=AcpAnswers.review(form,chosen)
                    assertEquals(JsonPrimitive(2),answer["count"])
                    assertFalse("date" in answer)
                    assertEquals(JsonPrimitive(false),answer["safe"])
                    val bad=answer.putText("date","2025-02-30")
                    assertTrue(runCatching {inbox.answer(form,"accept",form=bad)}.isFailure)
                    assertEquals(1,inbox.inbox.value!!.pending.size)
                    inbox.answer(form,"accept",form=answer)
                    assertTrue(runCatching {inbox.answer(form,"accept",form=answer)}.isFailure)
                    withTimeout(5000){backend.isStreaming.first{!it}}
                    assertNull(backend.alerts.value)
                    assertTrue(inbox.answers.value.isEmpty())
                    external.url
                } finally { backend.close() }
            }
            assertTrue(home.walk().filter{it.isFile}.none{file ->
                val text=file.readText()
                text.contains("Canary") || text.contains(externalUrl)
            })
        }
    }

    @Test fun consentRequiresBothAnOfferedOptionAndPolicy()=runBlocking {
        var attempts=0
        val offered=AcpDecisionChoice("a","Always","allow_always")
        val decision=AcpDecision("ticket","proof","permission","Approve?",1,2,options=listOf(offered))
        val api=object:AcpBridge{
            override val connection="fake"
            override suspend fun post(action:String,body:JsonObject):JsonElement{
                attempts++
                error("unexpected approval")
            }
        }
        val service=AcpDecisions(api,{JsonObject(emptyMap())})
        service.inbox.value=AcpInbox("chat","one","s","profile","a","/tmp","host",false,listOf(decision))
        assertTrue(runCatching{service.answer(decision,"select",offered,true)}.isFailure)
        assertTrue(runCatching{service.answer(decision,"select",offered.copy(optionId="forged"))}.isFailure)
        service.inbox.value=service.inbox.value!!.copy(persistent=true)
        assertTrue(runCatching{service.answer(decision,"select",offered)}.isFailure)
        assertEquals(0,attempts)
    }
}
