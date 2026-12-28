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

internal fun mcpDraft(peer:String,work:File,version:Int):AcpDraft{
    val seed=authDraft(peer,work,version)
    return seed.copy(document=seed.document.putValue("args",JsonArray(listOf(JsonPrimitive("--acp-mcp-peer"))))
        .putValue("policies",buildJsonObject{put("mcp",true);put("filesRead",true)}))
}
class AcpMcpTest {
    @get:Rule val temp=TemporaryFolder()
    private fun exercise(version:Int,block:suspend(AcpChatBackend,AcpMcpSetup,File)->Unit) {
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrBlank())
        val state=temp.newFolder()
        val project=temp.newFolder()
        val disk=temp.newFolder()
        val config=state.resolve(".gemini/config/mcp_config.json")
        requireNotNull(config.parentFile).mkdirs()
        val cli=File(requireNotNull(peer)).copyTo(project.resolve("server"))
        check(cli.setExecutable(true,true))
        config.writeText(buildJsonObject{
            putJsonObject("mcpServers"){
                putJsonObject("local_echo"){
                    put("command",cli.absolutePath)
                    putJsonArray("args"){add("--acp-mcp-stdio")}
                    putJsonObject("env"){put("MCP_API_KEY","stored-private-value")}
                }
                putJsonObject("not_chosen"){
                    put("command","/missing/tool")
                    put("disabled",true)
                }
            }
        }.toString())
        withAcpBridge(state){api->
            val chat=AcpChatBackend(this,ChatSessionStore(),disk,{api})
            try{
                val profiles=chat.profiles
                val draft=profiles.storage.save(mcpDraft(peer,project,version))
                chat.startProfile(profiles.reviewTest(profiles.preflight(draft),chat=true),chat::selectConversation)
                assertNull(chat.currentConversation.value)
                val dialog=requireNotNull(chat.mcpSetup.value)
                block(chat,dialog,project)
                assertTrue(disk.walk().filter{it.isFile}.none{it.readText().contains("private-value")})
                assertTrue(config.readText().contains("stored-private-value"))
                assertFalse(config.readText().contains("session-private-value"))
            }finally{chat.close()}
        }
    }
    @Test fun stdioWithDedicatedCredential()=exercise(1){chat,dialog,_->
        val source=JsonObject(emptyMap())
        val listing=dialog.catalog()
        val entry=listing.servers.single{it.name=="local_echo"}
        assertEquals("disabled",listing.servers.single{it.name=="not_chosen"}.issue)
        assertEquals("permission",listing.servers.single{it.name=="antigem-command"}.issue)
        assertEquals(listOf("MCP_API_KEY"),entry.privateFields)
        assertFalse(listing.toString().contains("stored-private-value"))
        val missing=dialog.review(source,listOf(AcpMcpChoice(entry)),15)
        assertEquals("credential",missing.servers.single().issue)
        val choice=AcpMcpChoice(entry,listOf("echo"),mapOf("MCP_API_KEY" to "session-private-value"))
        for(value in listOf("é".repeat(4097),"bad\nvalue")){
            val invalid=choice.copy(credentials=mapOf("MCP_API_KEY" to value))
            val problem=runCatching{dialog.review(source,listOf(invalid),15)}.exceptionOrNull()
            assertEquals("credential",(problem as? AcpFailure)?.reason)
        }
        val approval=dialog.review(source,listOf(choice),15)
        val wire=requireNotNull(approval.servers.single().transfer)
        assertFalse("type" in wire)
        assertEquals("--acp-mcp",wire.list("args").single().jsonPrimitive.content)
        assertFalse(approval.toString().contains("private-value"))
        assertTrue(runCatching{dialog.submit(approval.copy(minutes=120))}.isFailure)
        chat.continueAfterMcp(dialog,approval,chat::selectConversation)
        assertTrue(chat.submit("go"))
        withTimeout(10000){chat.isStreaming.first{!it}}
        assertEquals("1 services",chat.messages.value.last().content)
        val service=requireNotNull(chat.decisions.value).mcp
        val server=service.status().single()
        assertTrue(server.initialized && server.declared)
        assertEquals(1,server.calls)
        assertEquals(listOf("echo"),server.tools)
        assertTrue(service.status(server).single().revoked)
    }

    @Test fun v2ReadThroughSeparateTool()=exercise(2){chat,dialog,project->
        project.resolve("selected.txt").writeText("selected text\n")
        val entry=dialog.catalog().servers.single {it.name=="antigem-read"}
        val review=dialog.review(JsonObject(emptyMap()),listOf(AcpMcpChoice(entry)),5)
        assertEquals("http",review.servers.single().transfer?.field("type"))
        chat.continueAfterMcp(dialog,review,chat::selectConversation)
        val requests=requireNotNull(chat.decisions.value)
        assertEquals(0,requests.mcp.status().single().calls)
        assertTrue(chat.submit("go"))
        val d=withTimeout(5000){requests.inbox.first{it?.pending?.isNotEmpty()==true}!!.pending.single()}
        assertEquals("file_read",d.kind)
        assertEquals("MCP · antigem-read",d.description)
        val preview=requests.files.preview(d)
        assertEquals("selected text\n",preview.view.read)
        requests.files.apply(preview)
        withTimeout(5000){chat.isStreaming.first{!it}}
        assertEquals("end_turn",chat.outcome.value)
        assertEquals(1,requests.mcp.status().single().calls)
    }

    @Test fun noImplicitService()=exercise(2){chat,dialog,_->
        val review=dialog.review(JsonObject(emptyMap()),emptyList(),1)
        chat.continueAfterMcp(dialog,review,chat::selectConversation)
        assertTrue(requireNotNull(chat.decisions.value).mcp.status().isEmpty())
        assertTrue(chat.submit("go"))
        withTimeout(5000){chat.isStreaming.first{!it}}
        assertEquals("0 services",chat.messages.value.last().content)
    }
}
