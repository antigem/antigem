package ai.antigem.data.agent.acp

import ai.antigem.data.agent.queue.*
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.ChatAttachment
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.Conversation
import ai.antigem.domain.model.MessageRole
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class AcpIdentityTest {
    @get:Rule val tmp = TemporaryFolder()
    private val host = AcpHost("device-a", "ubuntu", "connection-1")
    private val account = AcpAccount(false, "account-a")
    private val target = AcpTarget(host, account, "a".repeat(64), 1)
    private val access = AcpAccess(true, host, setOf(1), "workspace", account, true)
    private fun open() = AcpIdentityStore.open(tmp.root) { 17L }
    private fun AcpIdentityStore.ready() = edit(create("Agent", target), enabled = true)
    private fun queue() = object : QueueFiles(tmp.root.resolve("queue")) {
        override fun settings() = QueueSettings()
        override fun configure(settings: QueueSettings) = Unit
    }

    @Test fun samePeerDifferentOwners() {
        open().use { store ->
            val primary = store.ready()
            val first = store.reserve(primary, access)
            val bound = store.bind(first, "session-1")
            assertEquals(first.queueKey, bound.queueKey)
            assertEquals(bound, store.bind(first, "session-1"))
            assertThrows(IllegalArgumentException::class.java) { store.bind(first, "other") }
            val clone = store.duplicate(primary, primary.label)
            assertFalse(clone.enabled)
            assertNotEquals(primary.id, clone.id)
            val other = AcpAccount(false, "account-b")
            val b = store.edit(clone, target = target.copy(account = other), enabled = true)
            val second = store.bind(store.reserve(b, access.copy(account = other)), "session-1")
            assertNotEquals(bound.chat, second.chat)
            assertNotEquals(bound.queueKey, second.queueKey)
            assertNull(store.resolve(second.queueKey, access))
            assertNull(store.resolve(bound.queueKey.copy(server = second.queueKey.server), access))
            assertEquals(bound, store.resolve(bound.queueKey, access))
            val renamed = store.edit(primary, label = "Renamed")
            assertEquals(primary.revision, renamed.revision)
            assertThrows(IllegalArgumentException::class.java) { store.remove(primary) }
            assertEquals(bound, store.resolve(bound.queueKey, access))
            store.remove(renamed)
            assertNull(store.resolve(bound.queueKey, access))
            assertTrue(bound.conversation("Old", store.availability(bound.chat, access)).readOnly)
            assertEquals(second, store.resolve(second.queueKey, access.copy(account = other)))
        }
    }

    @Test fun stableDraftAndCheckpointAcrossRestart() = runTest {
        val native = QueueKey(AgentKind.CODEX, "session-1", "local")
        val image = ChatAttachment(name = "a", path = "", isImage = true, base64 = "YWJj")
        val pending = PendingMessage("draft", listOf(image))
        val note = tmp.root.resolve("draft")
        val legacy = tmp.root.resolve("native")
        legacy.writeText("""{"id":"session-1","sessionId":"native"}""")
        val original = legacy.readBytes()
        val saved = open().use { store ->
            val draft = store.reserve(store.ready(), access)
            queue().save(listOf(
                ChatQueue(native, listOf(PendingMessage("native", emptyList()))),
                ChatQueue(draft.queueKey, listOf(pending)),
            ), true)
            val message = ChatMessage(id = "u", conversationId = draft.chat, role = MessageRole.USER,
                content = "draft", createdAt = 11, checkpointKey = "point")
            note.writeText(Json.encodeToString(message))
            store.bind(draft, "session-1")
        }
        open().use { store ->
            val restored = queue().load()
            assertEquals(native, restored.first().key)
            val item = restored.last()
            assertEquals(saved, store.resolve(item.key, access))
            val entry = queue().read(item.items.single())
            assertEquals(pending.id, entry.id)
            assertEquals(pending.attachments, entry.attachments)
            val message = Json.decodeFromString<ChatMessage>(note.readText())
            assertEquals(saved.chat, message.conversationId)
            assertEquals("point", message.checkpointKey)
            val c = saved.conversation("Session", AcpAvailability.READY)
            assertEquals(AgentKind.ACP, Json.decodeFromString<Conversation>(Json.encodeToString(c)).agent)
            assertEquals(AgentKind.AGY, Json.decodeFromString<Conversation>(legacy.readText()).agent)
            assertArrayEquals(original, legacy.readBytes())
            assertNull(store.resolve(native, access))
        }
    }

    @Test fun noImplicitRouteOrGrant() {
        open().use { store ->
            val p = store.ready()
            assertTrue(store.discover(AcpAccess()).isEmpty())
            assertEquals(AcpAvailability.READY, store.discover(access).single().second)
            val draft = store.reserve(p, access)
            for (a in listOf(access.copy(optedIn = false), access.copy(host = null),
                access.copy(host = host.copy(environment = "termux")), access.copy(workspace = "other"),
                access.copy(account = null), access.copy(account = AcpAccount(true)),
                access.copy(versions = setOf(2)), access.copy(canLaunch = false))) {
                assertNull(store.resolve(draft.queueKey, a))
            }
            val disabled = store.edit(p, enabled = false)
            assertEquals(AcpAvailability.DISABLED, store.availability(draft.chat, access))
            val restored = store.edit(disabled, enabled = true)
            assertTrue(restored.revision > disabled.revision)
            assertEquals(AcpAvailability.PROFILE_CHANGED, store.availability(draft.chat, access))
            assertNull(store.resolve(draft.queueKey, access))
            assertThrows(IllegalArgumentException::class.java) { AcpAccount(false) }
            assertThrows(IllegalArgumentException::class.java) { AcpAccount(true, "account-a") }
        }
    }

    @Test fun generationAndRollback() {
        val old = open()
        val binding = old.reserve(old.ready(), access)
        assertThrows(IOException::class.java) { open().close() }
        old.close()
        assertThrows(IllegalStateException::class.java) { old.profiles() }
        val file = tmp.root.resolve("acp/identity.json")
        val backup = tmp.root.resolve("backup")
        file.copyTo(backup)
        file.writeText("""{"schema":999}""")
        val newer = file.readBytes()
        assertThrows(IllegalArgumentException::class.java) { open().close() }
        assertArrayEquals(newer, file.readBytes())
        val recovery = tmp.newFolder("recovered")
        backup.copyTo(recovery.resolve("acp/identity.json"))
        AcpIdentityStore.open(recovery).use { assertEquals(binding, it.resolve(binding.queueKey, access)) }
        assertArrayEquals(newer, file.readBytes())
    }

    @Test fun childrenAreAlwaysReadOnly() {
        open().use { store ->
            val root = store.bind(store.reserve(store.ready(), access), "root")
            val child = store.child(root, "child")
            val other = store.child(root, "sibling")
            assertThrows(IllegalArgumentException::class.java) { store.child(other, "child") }
            assertEquals(child, store.child(root, "child"))
            assertThrows(IllegalArgumentException::class.java) { store.child(child, "root") }
            assertTrue(child.conversation("Child", AcpAvailability.READY).readOnly)
            assertNull(store.resolve(child.queueKey, access))
        }
    }

    @Test fun missingBackendPreservesUnsentWork() = runTest {
        val delivery = QueueDelivery(PendingMessage("pending", emptyList()))
        AcpUnavailable.sendMessage("pending", delivery)
        assertEquals(QueueDeliveryResult.DEFERRED, delivery.result.await())
        assertTrue(AcpUnavailable.conversations.value.isEmpty())
        assertFalse(AcpUnavailable.isStreaming.value)
        assertNull(AcpUnavailable.queueTurn.value)
    }
}
