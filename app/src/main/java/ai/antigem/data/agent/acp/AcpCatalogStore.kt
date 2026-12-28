package ai.antigem.data.agent.acp

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Writes are private, same-directory replacements. A failed replacement must
 * leave the previous pointer usable, including on Windows. */
internal fun File.acpReplace(bytes: ByteArray) {
    val dir = requireNotNull(parentFile)
    if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException()
    val temp = File.createTempFile("acp", ".tmp", dir)
    try {
        temp.outputStream().use { it.write(bytes); it.fd.sync() }
        if (File.separatorChar == '\\') {
            Files.move(temp.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } else if (!temp.renameTo(this)) throw IOException()
    } finally {
        temp.delete()
    }
}

internal data class AcpFeedView(
    val source: AcpSource, val active: Boolean, val restore: Boolean, val index: AcpIndex?,
)
internal data class AcpLibrary(
    val feeds: List<AcpFeedView>, val saved: Set<String>, val recent: List<String>,
    val unreadable: Boolean = false,
) {
    val catalogs = feeds.filter { it.active }.mapNotNull { it.index }
    val entries = catalogs.flatMap { it.agents }.associateBy { it.key }
}

/** Only explicit refresh and icon calls use a network client. A source is keyed
 * by its entire origin and release channel. There is no executable state here. */
internal class AcpCatalogStore(
    folder: File,
    private val network: AcpCatalogTransport = AcpCatalogHttp,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val root = folder.canonicalFile.resolve("acp/catalog")
    private val file = root.resolve("sources.json")
    private val failures = mutableMapOf<String, Pair<Int, Long>>()
    private val icons = LinkedHashMap<String, AcpIcon>()

    @Serializable private data class Blob(val digest: String, val time: Long, val etag: String? = null)
    @Serializable private data class Feed(
        val origin: String, val preview: Boolean, val active: Boolean = true,
        val current: Blob? = null, val previous: Blob? = null,
    ) {
        fun source() = AcpSource(origin, preview)
    }
    @Serializable private data class Manual(val id: String, val name: String, val url: String?)
    @Serializable private data class Book(
        val schema: Int = 1, val feeds: List<Feed> = listOf(Feed(ACP_PUBLIC, false)),
        val manual: List<Manual> = emptyList(), val saved: Set<String> = emptySet(),
        val recent: List<String> = emptyList(),
    ) {
        fun feed(s: AcpSource) = feeds.singleOrNull { it.source() == s }
        fun update(feed: Feed) = copy(feeds = feeds.filterNot { it.source() == feed.source() } + feed)
        fun check() {
            require(schema == 1 && feeds.size <= 16 && manual.size <= 1000 && saved.size <= 4096 && recent.size <= 30)
            require(feeds.distinctBy { it.source() }.size == feeds.size && manual.distinctBy { it.id }.size == manual.size)
        }
    }

    private fun read(): Book {
        require(root == root.canonicalFile && file == file.canonicalFile)
        if (!file.exists()) return Book()
        return Json.decodeFromString<Book>(file.inputStream().acpBounded(2 * 1024 * 1024)
            .decodeToString(throwOnInvalidSequence = true)).also { it.check() }
    }

    private fun change(block: (Book) -> Book) = synchronized(writer) {
        require(root == root.canonicalFile && root.resolve(".lock") == root.resolve(".lock").canonicalFile)
        require(root.isDirectory || root.mkdirs())
        RandomAccessFile(root.resolve(".lock"), "rw").use { lock ->
            lock.channel.lock().use {
                val book = block(read())
                book.check()
                val bytes = Json.encodeToString(book).encodeToByteArray()
                require(bytes.size <= 2 * 1024 * 1024)
                file.acpReplace(bytes)
            }
        }
    }

    private fun location(s: AcpSource, digest: String): File {
        require(digest.matches(Regex("[0-9a-f]{64}")))
        return root.resolve(s.disk).resolve("$digest.json").also { require(it.canonicalFile == it) }
    }

    private fun load(source: AcpSource, blob: Blob?): AcpIndex? {
        if (blob == null) return if (source == AcpSource(ACP_PUBLIC)) AcpCatalog.seed else null
        if (source == AcpSource(ACP_PUBLIC) && blob.digest == ACP_SEED_HASH) return AcpCatalog.seed.copy(checked = blob.time)
        val bytes = location(source, blob.digest).inputStream().acpBounded(ACP_INDEX_LIMIT)
        require(bytes.acpHash() == blob.digest)
        return AcpCatalog.decode(source, bytes, blob.time)
    }

    fun library(): AcpLibrary {
        // A broken pointer cannot erase or replace the user's state. Offer
        // read-only access to the bundled directory while recovery is pending.
        val result = runCatching { read() }
        val book = result.getOrDefault(Book())
        val feeds = book.feeds.map { f ->
            val source = f.source()
            val before = f.previous?.let { runCatching { load(source, it) }.getOrNull() }
            val current = runCatching { load(source, f.current) }.getOrNull()
            val index = if (current != null && before != null) {
                val after = current.agents.associateBy { it.id }
                val previous = before.agents.associateBy { it.id }
                current.copy(removed = (previous.keys - after.keys).sorted(),
                    changed = (previous.keys intersect after.keys).filter { after[it] != previous[it] }.sorted())
            } else current
            AcpFeedView(source, f.active, before != null, index)
        }.toMutableList()
        val local = AcpSource(ACP_MANUAL)
        val manual = book.manual.mapNotNull { runCatching { AcpCatalog.manual(it.id, it.name, it.url) }.getOrNull() }
        feeds += AcpFeedView(AcpCatalog.directory.source, true, false, AcpCatalog.directory)
        feeds += AcpFeedView(local, true, false, AcpIndex(local, "", "", 0, manual))
        return AcpLibrary(feeds, book.saved, book.recent, result.isFailure || manual.size != book.manual.size)
    }

    fun favorite(key: String) = change { it.copy(saved = if (key in it.saved) it.saved - key else it.saved + key) }
    fun recent(key: String) = change { it.copy(recent = (listOf(key) + (it.recent - key)).take(30)) }

    fun manual(id: String, label: String, url: String?) {
        val entry = AcpCatalog.manual(id.trim(), label.trim(), url?.trim()?.ifBlank { null })
        change { it.copy(manual = it.manual + Manual(entry.id, entry.name, entry.website)) }
    }
    fun removeManual(id: String) = change { book ->
        val key = AcpSource(ACP_MANUAL).disk + "/" + id
        book.copy(manual = book.manual.filterNot { it.id == id }, saved = book.saved - key, recent = book.recent - key)
    }
    fun enable(source: AcpSource, on: Boolean) = change { book ->
        book.update(requireNotNull(book.feed(source)).copy(active = on))
    }
    fun restore(source: AcpSource) = change { book ->
        val f = requireNotNull(book.feed(source))
        val prior = requireNotNull(f.previous)
        requireNotNull(load(source, prior))
        book.update(f.copy(current = prior, previous = f.current))
    }

    fun paste(name: String, bytes: ByteArray, preview: Boolean = false) {
        require(name.matches(Regex("[A-Za-z0-9._-]{1,64}")))
        val source = AcpSource("local/$name", preview)
        val before = read().feed(source)
        require(before?.active != false)
        install(source, before, AcpDownload(bytes, null))
    }

    @Synchronized fun refresh(url: String, preview: Boolean = false, bearer: String? = null) {
        val source = AcpSource(catalogUrl(url, strict = true), preview)
        require(source.origin != ACP_DIRECTORY && (source.origin != ACP_PUBLIC || !preview && bearer == null))
        val book = read()
        val before = book.feed(source)
        require(before?.active != false && (before != null || book.feeds.size < 16))
        val failed = failures[source.key]
        require(failed == null || now() >= failed.second)
        try {
            val reply = network.fetch(source.origin, before?.current?.etag, bearer, false)
            install(source, before, reply)
            failures.remove(source.key)
        } catch (e: Exception) {
            val count = ((failed?.first ?: 0) + 1).coerceAtMost(8)
            failures[source.key] = count to (now() + (1000L shl count))
            throw e
        }
    }

    private fun install(source: AcpSource, before: Feed?, reply: AcpDownload) {
        val current = before?.current
        val old = load(source, current)
        val time = now()
        val bytes = reply.bytes
        val new = if (bytes == null) {
            require(current?.etag != null)
            requireNotNull(old)
        } else AcpCatalog.decode(source, bytes, time)
        if (old != null) {
            require(!AcpCatalog.newer(old.format, new.format))
            val rows = old.agents.associateBy { it.id }
            require(new.agents.none { row ->
                val prior = rows[row.id]?.version
                prior != null && AcpCatalog.newer(prior, requireNotNull(row.version))
            })
        }
        val last = if (old?.digest == new.digest) before?.previous
            else current ?: old?.let { Blob(it.digest, it.checked) }
        val next = Feed(source.origin, source.preview, true, Blob(new.digest, time, reply.etag), last)
        change { book ->
            require(book.feed(source) == before)
            val updated = book.update(next)
            updated.check()
            if (bytes != null) location(source, new.digest).acpReplace(bytes)
            updated
        }
        // Keep at most the active copy and the recovery copy for this feed.
        synchronized(writer) {
            val active = runCatching { read().feed(source) }.getOrNull()
            if (active == next) before?.previous?.let {
                if (it != next.previous && it.digest != next.current?.digest &&
                    it.digest != next.previous?.digest) location(source, it.digest).delete()
            }
        }
    }

    @Synchronized fun icon(entry: AcpListing): AcpIcon {
        val url = catalogUrl(requireNotNull(entry.icon), strict = true)
        val key = entry.source.disk + "/" + url
        return icons[key] ?: AcpIcon.decode(requireNotNull(network.fetch(url, null, null, true).bytes)).also {
            if (icons.size >= 32) icons.remove(icons.keys.first())
            icons[key] = it
        }
    }

    private companion object { val writer = Any() }
}
