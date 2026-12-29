package ai.antigem.data.agent.acp

import ai.antigem.data.agent.queue.*
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.ChatAttachment
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.Conversation
import ai.antigem.domain.model.MessageRole
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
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

    @Test fun closedCopiesKeepNativeDraftsAndUnsettledWorkThroughPreviewRemoval()=runTest {
        val native=tmp.newFolder("before")
        val current=tmp.newFolder("current")
        val frozen=tmp.newFolder("backup")
        val restored=tmp.newFolder("restored")
        val original="""{"id":"legacy","sessionId":"native"}"""
        native.resolve("chat.json").writeText(original)
        native.resolve("draft").writeText("unsent native text")
        fun queues(folder:java.io.File)=object:QueueFiles(folder.resolve("queue")){
            override fun settings()=QueueSettings()
            override fun configure(settings:QueueSettings)=Unit
        }
        fun snapshot(folder:java.io.File)=folder.walkTopDown().filter{it.isFile}
            .associate{it.relativeTo(folder).path to it.readBytes().acpHash()}
        val nativeKey=QueueKey(AgentKind.CODEX,"native","local")
        val legacy=ChatQueue(nativeKey,listOf(PendingMessage("native queue",emptyList())))
        queues(native).save(listOf(legacy),true)
        val originalBytes=snapshot(native)
        assertFalse(native.resolve("acp").exists())
        assertTrue(native.copyRecursively(current))
        val profiles=AcpProfileStore(current)
        val v1=profiles.save(AcpDraft(document=AcpDocuments.template().putText("account","account-a"),project="workspace"))
        val bound=AcpIdentityStore.open(current).use { store ->
            val reserved=store.reserveProfile(v1,target,access,"acp-"+java.util.UUID.randomUUID())
            store.bind(reserved,"owner")
        }
        val message=ChatMessage(conversationId=bound.chat,role=MessageRole.USER,content="v1 question",checkpointKey="checkpoint")
        AcpHistory(current).save(bound.chat,listOf(message))
        val pending=PendingMessage("unsettled",emptyList())
        val queue=ChatQueue(bound.queueKey,listOf(pending),paused=QueuePause.UNCONFIRMED)
        queues(current).save(listOf(legacy,queue),true)
        AcpLocalIndex(current).pending(bound.chat,pending.id,"unsettled")
        assertTrue(current.copyRecursively(frozen))
        val backup=snapshot(frozen)
        val preview=profiles.save(v1.copyAsNew().copy(document=v1.document.putValue("protocol",buildJsonObject{
            put("preferred",2);putJsonArray("allowed"){add(2)}
        })))
        val previewTarget=target.copy(protocol=2)
        val previewAccess=access.copy(versions=setOf(1,2))
        val second=AcpIdentityStore.open(current).use { store ->
            val next=store.bind(store.reserveProfile(preview,previewTarget,previewAccess,
                "acp-"+java.util.UUID.randomUUID()),"owner")
            assertEquals(AcpAvailability.UNSUPPORTED_VERSION,store.availability(next.chat,access))
            assertEquals(bound,store.resolve(bound.queueKey,access))
            assertNotEquals(bound.queueKey,next.queueKey)
            store.remove(store.profiles().single{it.id==preview.id})
            assertEquals(AcpAvailability.MISSING_PROFILE,store.availability(next.chat,previewAccess))
            next
        }
        val newer=snapshot(current)
        assertTrue(frozen.copyRecursively(restored))
        AcpIdentityStore.open(restored).use{store->
            assertEquals(bound,store.resolve(bound.queueKey,access))
            assertNull(store.binding(second.chat))
            assertNull(store.resolve(nativeKey,access))
        }
        assertEquals(listOf(legacy,queue),queues(restored).load())
        assertEquals(pending.id,AcpLocalIndex(restored).nonce(bound.chat))
        assertEquals("checkpoint",AcpHistory(restored).load(bound.chat).single().checkpointKey)
        assertEquals(v1,AcpProfileStore(restored).current(v1.id))
        assertEquals(original,restored.resolve("chat.json").readText())
        assertEquals("unsent native text",restored.resolve("draft").readText())
        assertEquals(originalBytes,snapshot(native))
        assertEquals(backup,snapshot(frozen))
        assertEquals(newer,snapshot(current))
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
