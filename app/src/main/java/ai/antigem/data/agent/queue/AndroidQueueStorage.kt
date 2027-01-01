package ai.antigem.data.agent.queue

import android.content.Context
import ai.antigem.domain.model.AgentKind
import kotlinx.serialization.encodeToString
import java.io.File

/** Private to this device. Only the small index is rewritten on edits and reordering. */
class AndroidQueueStorage(context: Context, private val prepareOffline: suspend (PendingMessage) -> PendingMessage = { throw OfflineUnavailable() }) : QueueFiles(File(context.noBackupFilesDir, "message-queue")) {
    private val prefs = context.getSharedPreferences("message_queue", Context.MODE_PRIVATE)
    // Older app versions cannot deserialize an ACP enum in the native index.
    // Example messages contain text only and never use native attachment sidecars.
    private val external = object : QueueFiles(File(context.noBackupFilesDir, "acp/queue")) {
        override fun settings() = this@AndroidQueueStorage.settings()
        override fun configure(settings: QueueSettings) = this@AndroidQueueStorage.configure(settings)
    }

    override suspend fun load(): List<ChatQueue> {
        val native = super.load()
        val saved = external.load()
        require(saved.all { it.key.agent == AgentKind.ACP && it.items.all { item -> item.attachments.isEmpty() } })
        return native + saved
    }

    override suspend fun save(queues: List<ChatQueue>, persist: Boolean): List<PendingMessage> {
        val (acp, native) = queues.partition { it.key.agent == AgentKind.ACP }
        require(acp.all { it.items.all { item -> item.attachments.isEmpty() } })
        external.save(acp, persist)
        return super.save(native, persist)
    }

    override suspend fun read(item: PendingMessage): PendingMessage {
        val restored = super.read(item)
        return if (restored.offline != null) prepareOffline(restored) else restored
    }

    override fun settings() = runCatching {
        json.decodeFromString<QueueSettings>(prefs.getString("settings", "{}")!!)
    }.getOrDefault(QueueSettings())

    override fun configure(settings: QueueSettings) {
        prefs.edit().putString("settings", json.encodeToString(settings)).apply()
    }
}
