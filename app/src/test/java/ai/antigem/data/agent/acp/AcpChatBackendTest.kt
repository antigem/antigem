package ai.antigem.data.agent.acp

import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.data.agent.queue.*
import ai.antigem.domain.model.AgentKind
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AcpChatBackendTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun onlyLoopbackAndNoRedirects() {
        for (url in listOf("http://192.0.2.3", "http://127.0.0.1/bad", "http://example.invalid", "http://me@127.0.0.1")) {
            assertThrows(IllegalArgumentException::class.java) { AcpHttp(url, "phone", OkHttpClient()) { true } }
        }
    }

    @Test fun missingLibraryLeavesNativeChatIntact() = runBlocking {
        val state = ChatSessionStore()
        val old = ai.antigem.domain.model.Conversation(agent = AgentKind.CODEX)
        state.currentConversation.value = old
        val backend = AcpChatBackend(this, state, temp.root, { throw AcpFailure("unavailable") })
        backend.startNewChat()
        withTimeout(5000) { backend.connecting.first { !it } }
        assertNotNull(backend.launchError.value)
        assertEquals(old, state.currentConversation.value)
        assertTrue(backend.conversations.value.isEmpty())
        backend.close()
    }

    @Test fun realLocalBridge() {
        withAcpBridge(temp.newFolder()) {
            exercise(it, temp.newFolder(), 1)
            exercise(it, temp.newFolder(), 2)
        }
    }

    private suspend fun CoroutineScope.exercise(api: AcpBridge, root: File, dialect: Int) {
        val state = ChatSessionStore()
        val terminal = Channel<Pair<Boolean, Boolean>>(8)
        state.onTurnEnded = { kind, id, failed, stopped ->
            check(kind == AgentKind.ACP && id == state.currentConversation.value?.id)
            terminal.trySend(failed to stopped)
        }
        var interrupt = true
        val transient = object : AcpBridge by api {
            override suspend fun post(action: String, body: JsonObject) = when {
                interrupt && action == "events" -> {
                    interrupt = false
                    api.post("detach", buildJsonObject {
                        put("contract", 1)
                        put("viewer", body.getValue("viewer"))
                    })
                    throw AcpFailure("offline")
                }
                else -> api.post(action, body)
            }
        }
        val backend = AcpChatBackend(this, state, root, { transient })
        var chat: String
        try {
            backend.reviewExample(dialect)
            backend.connecting.first { !it }
            assertEquals(dialect, backend.review.value?.dialect)
            assertNull(state.currentConversation.value)
            backend.approveLaunch(backend::selectConversation)
            backend.connecting.first { !it }
            chat = requireNotNull(state.currentConversation.value).id
            assertEquals(AgentKind.ACP, state.currentConversation.value!!.agent)
            backend.conversationError.first { it != null }
            backend.retryConnections()
            backend.conversationError.first { it == null }
            assertEquals(chat, state.currentConversation.value!!.id)
            for (choice in listOf(true, false, null)) {
                val delivery = QueueDelivery(PendingMessage("Test", emptyList()))
                assertTrue(backend.submit("Test", delivery))
                assertEquals(QueueDeliveryResult.ACCEPTED, delivery.result.await())
                val ticket = backend.question.first { it != null }!!.ticket
                if (choice == null) backend.stopStreaming() else backend.answer(ticket, choice)
                assertEquals(false to (choice == null), terminal.receive())
                assertNull(backend.question.value)
                assertFalse(backend.isStreaming.value)
                val last = backend.messages.value.last()
                assertFalse(last.isStreaming)
                if (choice != null) {
                    assertTrue(last.content.endsWith("No project files were accessed."))
                    assertEquals(if (choice) "SUCCESS" else "FAILED", last.toolCalls.single().status)
                } else assertEquals("cancelled", backend.outcome.value)
                backend.answer(ticket, true)
            }
            assertEquals(6, backend.messages.value.size)
            assertTrue(terminal.tryReceive().isFailure)
        } finally { backend.close() }

        val restored = AcpChatBackend(this, state, root, { api })
        try {
            restored.startNewChat()
            restored.connecting.first { !it }
            assertEquals(chat, restored.conversations.value.single().id)
            restored.selectConversation(chat)
            restored.isLoadingConversation.first { !it }
            assertTrue(restored.currentConversation.value!!.readOnly)
            assertEquals(6, restored.messages.value.size)
            assertFalse(restored.submit("Never"))
        } finally { restored.close() }
    }
}

internal fun withAcpBridge(home: File, block: suspend CoroutineScope.(AcpBridge) -> Unit) {
    val binary = System.getenv("ANTIGEM_ACP_TEST_BRIDGE")
    assumeTrue("Set ANTIGEM_ACP_TEST_BRIDGE to a trusted local bridge build", !binary.isNullOrBlank())
    val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
    val process = ProcessBuilder(requireNotNull(binary), "--bind", "127.0.0.1", "--port", port.toString(),
        "--no-hub", "--no-codex", "--no-claude", "--no-opencode", "--no-dsh", "--no-agy-patch")
        .directory(home).apply {
            environment().clear()
            environment()["HOME"] = home.absolutePath
        }.start()
    try {
        runBlocking {
            withTimeout(25_000) {
                val file = File(home, ".antigem_bridge/csrf_token.txt")
                while (!file.isFile || file.length() < 12) delay(30)
                val header = "x-ag" + file.readText().trim() + "_9qx"
                val client = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).addInterceptor { chain ->
                    chain.proceed(chain.request().newBuilder().header(header, "true").build())
                }.build()
                val api = AcpHttp("http://127.0.0.1:$port", "local", client) { process.isAlive }
                while (true) {
                    try { api.request("inspect"); break } catch (_: AcpFailure) { delay(35) }
                }
                block(api)
            }
        }
    } finally {
        process.destroy()
        if (!process.waitFor(5, TimeUnit.SECONDS)) process.destroyForcibly().waitFor()
    }
}
