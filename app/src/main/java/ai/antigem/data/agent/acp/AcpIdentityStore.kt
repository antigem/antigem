package ai.antigem.data.agent.acp

import ai.antigem.data.agent.queue.QueueKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.util.UUID

/** A separate private index leaves pre-ACP chat and queue formats intact.
 * Use only an app-private, non-backed-up directory on the file IO dispatcher.
 * Share a single writer across windows. No absent index is created by discovery.
 */
class AcpIdentityStore private constructor(
    private val file: File,
    private val guard: RandomAccessFile,
    private val lock: FileLock,
    private val now: () -> Long,
    private var book: Index,
) : Closeable {
    @Serializable
    private data class Index(
        val schema: Int,
        val profiles: Map<String, AcpProfile> = emptyMap(),
        val chats: Map<String, AcpBinding> = emptyMap(),
    ) {
        init {
            require(schema == VERSION) { "Unsupported ACP identity schema" }
            require(profiles.size <= 512 && chats.size <= 50_000)
            require(profiles.all { (id, profile) -> profile.id == id })
            require(chats.all { (id, chat) ->
                chat.chat == id && (chat.parent == null || chats[chat.parent]?.let {
                    it.profile == chat.profile && it.revision == chat.revision &&
                        it.target == chat.target && it.workspace == chat.workspace && it.peer != null
                } == true)
            })
            val roots = hashMapOf<String, String>()
            val childIds = hashSetOf<Pair<String, String>>()
            for (item in chats.values) {
                var entry = item
                val chain = hashSetOf<String>()
                while (entry.chat !in roots) {
                    require(chain.add(entry.chat)) { "Cyclic child relationship" }
                    entry = chats[entry.parent ?: break] ?: error("Missing parent")
                }
                val root = roots[entry.chat] ?: entry.chat
                chain.forEach { roots[it] = root }
                if (item.peer != null) require(childIds.add(root to item.peer)) { "Duplicate ACP peer" }
            }
        }
    }

    private fun current(): Index {
        check(lock.isValid) { "ACP owner closed" }
        return book
    }

    private fun commit(index: Index) {
        current()
        val bytes = Json.encodeToString(index).encodeToByteArray()
        require(bytes.size <= LIMIT)
        // Atomic same-directory replacement. Fail rather than deleting the previous file.
        val temp = File.createTempFile("acp-", ".tmp", file.parentFile)
        try {
            temp.outputStream().use { it.write(bytes); it.fd.sync() }
            if (!temp.renameTo(file)) throw IOException("Cannot replace ACP identity index")
            book = index
        } finally {
            temp.delete()
        }
    }

    @Synchronized fun profiles() = current().profiles.values.toList()
    @Synchronized fun bindings() = current().chats.values.toList()
    @Synchronized fun binding(chat: String) = current().chats[chat]
    @Synchronized fun discover(access: AcpAccess) =
        if (!access.optedIn) emptyList() else profiles().map { it to access.availability(it) }

    @Synchronized fun create(label: String, target: AcpTarget): AcpProfile {
        val profile = AcpProfile(UUID.randomUUID().toString(), label, 1, target, enabled = false)
        commit(current().copy(profiles = book.profiles + (profile.id to profile)))
        return profile
    }

    @Synchronized fun duplicate(expected: AcpProfile, label: String): AcpProfile {
        require(current().profiles[expected.id] == expected)
        return create(label, expected.target)
    }

    /** Disabling, re-enabling or changing execution settings invalidates every older send grant. */
    @Synchronized fun edit(
        expected: AcpProfile,
        label: String = expected.label,
        target: AcpTarget = expected.target,
        enabled: Boolean = expected.enabled,
    ): AcpProfile {
        require(current().profiles[expected.id] == expected) { "Stale ACP profile" }
        val changed = target != expected.target || enabled != expected.enabled
        val profile = expected.copy(
            label = label, target = target, enabled = enabled,
            revision = if (changed) Math.addExact(expected.revision, 1L) else expected.revision,
        )
        commit(book.copy(profiles = book.profiles + (profile.id to profile)))
        return profile
    }

    @Synchronized fun remove(expected: AcpProfile) {
        require(current().profiles[expected.id] == expected)
        commit(book.copy(profiles = book.profiles - expected.id))
    }

    @Synchronized fun reserve(expected: AcpProfile, access: AcpAccess, chat: String = "acp-" + UUID.randomUUID()): AcpBinding {
        require(current().profiles[expected.id] == expected)
        require(access.availability(expected) == AcpAvailability.READY)
        require(chat !in book.chats)
        val binding = AcpBinding(
            chat, expected.id, expected.revision, expected.target,
            requireNotNull(access.workspace), createdAt = now(),
        )
        commit(book.copy(chats = book.chats + (binding.chat to binding)))
        return binding
    }

    /** Pin the selected draft and its public launch fingerprint atomically
     * before handing work to the host. A later revision cannot retarget it. */
    @Synchronized internal fun reserveProfile(
        selected: AcpDraft, target: AcpTarget, access: AcpAccess, chat: String,
    ): AcpBinding {
        val old = current().profiles[selected.id]
        require(selected.revision > 0 && (old == null || old.revision <= selected.revision))
        val next = AcpProfile(selected.id, selected.label, selected.revision, target, true)
        require(access.availability(next) == AcpAvailability.READY && chat !in book.chats)
        val binding = AcpBinding(chat, next.id, next.revision, target, requireNotNull(access.workspace), createdAt = now())
        commit(book.copy(profiles = book.profiles + (next.id to next), chats = book.chats + (chat to binding)))
        return binding
    }

    @Synchronized fun bind(
        draft: AcpBinding, peer: String, dialect: Int = draft.target.protocol, account: AcpAccount = draft.target.account,
    ): AcpBinding {
        require(draft.target.account == account || (draft.target.account.accountless && account.id == "profile-" + draft.profile))
        val stored = current().chats[draft.chat]
        val bound = draft.copy(peer = peer, target = draft.target.copy(protocol = dialect, account = account))
        if (stored == bound) return bound
        require(stored == draft && draft.peer == null && draft.parent == null)
        val profile = book.profiles[draft.profile]
        val updated = if (bound.target != draft.target && profile?.revision == draft.revision && profile.target == draft.target) {
            book.profiles + (profile.id to profile.copy(target = bound.target))
        } else book.profiles
        commit(book.copy(chats = book.chats + (draft.chat to bound), profiles = updated))
        return bound
    }

    @Synchronized fun child(parent: AcpBinding, peer: String): AcpBinding {
        require(current().chats[parent.chat] == parent && parent.peer != null)
        book.chats.values.firstOrNull { it.parent == parent.chat && it.peer == peer }?.let { return it }
        val child = parent.copy(chat = "acp-" + UUID.randomUUID(), parent = parent.chat, peer = peer, createdAt = now())
        commit(book.copy(chats = book.chats + (child.chat to child)))
        return child
    }

    /** Batch materialization gives each announced child a stable app ID,
     * including nested children, without rewriting the index on each chunk. */
    @Synchronized internal fun children(root:AcpBinding,tree:AcpBranches){
        if(tree.nodes.isEmpty())return
        val index=current()
        require(root.peer==tree.root && index.chats[root.chat]==root)
        val known=mutableMapOf(tree.root to root)
        val next=index.chats.toMutableMap()
        for(item in tree.nodes.values.sortedBy{tree.depth(it)}){
            val parent=known[item.parent]?:continue
            val child=index.chats.values.firstOrNull{it.parent==parent.chat&&it.peer==item.id}
                ?:parent.copy(chat="acp-"+UUID.randomUUID(),parent=parent.chat,peer=item.id,createdAt=now())
            next[child.chat]=child
            known[item.id]=child
        }
        if(next.size!=index.chats.size)commit(index.copy(chats=next))
    }

    @Synchronized fun availability(chat: String, access: AcpAccess): AcpAvailability {
        val b = binding(chat) ?: return AcpAvailability.MISSING_PROFILE
        return access.availability(book.profiles[b.profile], b)
    }

    /** A caller must also check the live execution host lease at the actual write. */
    @Synchronized fun resolve(key: QueueKey, access: AcpAccess): AcpBinding? {
        val b = binding(key.chat) ?: return null
        return b.takeIf { it.parent == null && it.queueKey == key &&
            availability(it.chat, access) == AcpAvailability.READY }
    }

    @Synchronized override fun close() {
        if (!guard.channel.isOpen) return
        try { guard.close() } finally { synchronized(writers) { writers.remove(file) } }
    }

    companion object {
        private const val VERSION = 1
        private const val LIMIT = 16 * 1024 * 1024
        // Avoid opening a second descriptor. On POSIX closing that descriptor can
        // drop the process's existing file lock even when tryLock did not succeed.
        private val writers = mutableSetOf<File>()
        fun open(privateDir: File, now: () -> Long = System::currentTimeMillis): AcpIdentityStore {
            val dir = File(privateDir.canonicalFile, "acp")
            require(dir == dir.canonicalFile)
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("No private ACP directory")
            val file = File(dir, "identity.json")
            val owner = File(dir, "owner.lock")
            require(file == file.canonicalFile && owner == owner.canonicalFile)
            synchronized(writers) {
                if (!writers.add(file)) throw IOException("ACP identity store is already open")
            }
            var opened: RandomAccessFile? = null
            try {
                val guard = RandomAccessFile(owner, "rw").also { opened = it }
                val lock = try { guard.channel.tryLock() } catch (_: OverlappingFileLockException) { null }
                    ?: throw IOException("ACP identity store is already open")
                val book = if (!file.exists()) Index(VERSION) else {
                    val bytes = file.inputStream().use { input ->
                        val size = input.channel.size()
                        require(size in 1..LIMIT.toLong())
                        ByteArray(size.toInt()).also { java.io.DataInputStream(input).readFully(it) }
                    }
                    Json.decodeFromString<Index>(bytes.decodeToString(throwOnInvalidSequence = true))
                }
                return AcpIdentityStore(file, guard, lock, now, book)
            } catch (e: Throwable) {
                try { opened?.close() } finally { synchronized(writers) { writers.remove(file) } }
                throw e
            }
        }
    }
}
