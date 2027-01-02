package ai.antigem.data.agent.acp

import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

/** Draft IDs stay independent of chat identity until an actual host launch
 * pins a binary, account and protocol. Imported and cloned drafts get new IDs. */
@Serializable
internal data class AcpDraft(
    val id: String = UUID.randomUUID().toString(),
    val revision: Long = 0,
    val document: JsonObject = AcpDocuments.template(),
    val project: String = "",
) {
    val label get() = document.field("label")
    val account get() = document.field("account").ifBlank { "no-login" }
    fun copyAsNew(): AcpDraft {
        val copy = if ("managed" in document) document.putValue("managed",null).putText("program","") else document
        return AcpDraft(document = copy.putValue("enabled", JsonPrimitive(false)), project = project)
    }
    fun input(once: JsonObject = JsonObject(emptyMap()), inputs: JsonObject = JsonObject(emptyMap())) = buildJsonObject {
        put("id", id); put("revision", revision.coerceAtLeast(1)); put("project", project)
        put("document", AcpDocuments.parse(document.toString()))
        put("once", AcpDocuments.oneUse(once.toString()))
        put("inputs", AcpDocuments.inputs(inputs.toString()))
    }
}

internal class AcpConflict(val latest: AcpDraft) : Exception()
internal data class AcpDraftList(
    val entries: List<AcpDraft>, val corrupt: List<String>,
    val incompatible: List<String> = emptyList(),
)

internal class AcpProfileStore(private val base: File) {
    // Refresh visible local lists after an atomic save, including restores.
    private val generation = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val changes: kotlinx.coroutines.flow.StateFlow<Long> get() = generation

    @Serializable private data class FileData(val revisions: List<AcpDraft>, val version: Int = 1)

    private val root get() = base.canonicalFile.resolve("acp/profiles").also { require(it == it.canonicalFile) }
    private fun path(id: String, backup: Boolean = false): File {
        require(id.length == 36 && UUID.fromString(id).toString() == id)
        return root.resolve(id + if (backup) ".previous" else ".json").also { require(it.canonicalFile == it) }
    }

    private fun read(id: String, backup: Boolean = false): List<AcpDraft> {
        val file = path(id, backup)
        if (!file.exists()) return emptyList()
        val text = file.inputStream().acpBounded(LIMIT).decodeToString(throwOnInvalidSequence = true)
        // Decode the envelope before attempting any repair. A newer file is
        // not corruption, even if there is a readable .previous revision.
        val envelope=Json.parseToJsonElement(text).jsonObject
        if (envelope["version"]?.let{it!=JsonPrimitive(1)}==true ||
            envelope.keys.any{it!="version" && it!="revisions"})throw AcpFailure("release_changed")
        for(entry in envelope.list("revisions")){
            val doc=entry.jsonObject.obj("document")
            if(doc["formatVersion"]?.let{it!=JsonPrimitive(1)}==true ||
                entry.jsonObject.keys.any{it !in setOf("id","revision","project","document")})
                throw AcpFailure("release_changed")
        }
        val data = Json.decodeFromJsonElement<FileData>(envelope)
        require(data.version == 1 && data.revisions.size in 1..HISTORY)
        var last = 0L
        return data.revisions.onEach { d ->
            require(d.id == id && d.revision > last && d.project.length <= 4096)
            require(AcpDocuments.parse(d.document.toString()) == d.document)
            last = d.revision
        }
    }

    private fun <T> write(block: () -> T): T = synchronized(mutex) {
        val dir = root
        require(dir.isDirectory || dir.mkdirs())
        val owner = dir.resolve(".lock")
        require(owner.canonicalFile == owner)
        RandomAccessFile(owner, "rw").use { file -> file.channel.lock().use { block() } }
    }

    fun list(): AcpDraftList {
        val dir = root
        if (!dir.exists()) return AcpDraftList(emptyList(), emptyList())
        val files = requireNotNull(dir.listFiles()).filter { it.extension == "json" }
        require(files.size <= 512)
        val errors = mutableListOf<String>()
        val incompatible = mutableListOf<String>()
        val drafts = files.mapNotNull { file ->
            val id = file.nameWithoutExtension
            try { read(id).last() } catch (e: Exception) {
                if ((e as? AcpFailure)?.reason=="release_changed")incompatible+=id else errors+=id
                null
            }
        }
        return AcpDraftList(drafts.sortedWith(compareBy({ it.label.lowercase() }, { it.id })), errors, incompatible)
    }

    fun revisions(id: String) = read(id)
    fun current(id: String): AcpDraft? = read(id).lastOrNull()
    fun recover(id: String) = write {
        val old = read(id, true)
        val failure=runCatching { read(id) }.exceptionOrNull()
        if(failure is AcpFailure && failure.reason=="release_changed")throw failure
        require(old.isNotEmpty() && failure!=null)
        val file = path(id)
        root.resolve(id + ".damaged").acpReplace(file.inputStream().acpBounded(LIMIT))
        file.acpReplace(path(id, true).readBytes())
        generation.value++
        old.last()
    }
    fun save(draft: AcpDraft): AcpDraft = write {
        val entries = read(draft.id)
        if (entries.isEmpty()) {
            require(draft.revision == 0L)
            require(requireNotNull(root.listFiles()).count { it.extension == "json" } < 512)
        } else if (entries.last().revision != draft.revision) throw AcpConflict(entries.last())
        require(draft.revision in 0 until Long.MAX_VALUE && draft.project.length <= 4096 &&
            draft.project.none(Char::isISOControl) && !AcpDocuments.sensitive("", draft.project))
        val doc = AcpDocuments.parse(draft.document.toString())
        val saved = draft.copy(document = doc, revision = draft.revision + 1)
        val bytes = Json.encodeToString(FileData((entries + saved).takeLast(HISTORY))).encodeToByteArray()
        require(bytes.size <= LIMIT)
        val file = path(draft.id)
        if (entries.isNotEmpty()) path(draft.id, true).acpReplace(file.inputStream().acpBounded(LIMIT))
        file.acpReplace(bytes)
        generation.value++
        saved
    }

    private companion object {
        const val HISTORY = 10
        const val LIMIT = 4 * 1024 * 1024
        val mutex = Any()
    }
}
