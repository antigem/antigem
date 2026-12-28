package ai.antigem.desktop.session

import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.data.agent.acp.AcpBridge
import ai.antigem.data.agent.acp.AcpChatBackend
import ai.antigem.data.agent.queue.*
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** One opt-in session owner per local workspace window. Lifetime follows the
 * bridge generation. Recomposition never owns a process or an approval. */
internal class DesktopAcp(parent: CoroutineScope, directory: File, endpoint: () -> AcpBridge) {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))
    private val store = ChatSessionStore()
    val chat = AcpChatBackend(scope, store, directory, endpoint)
    val visible = MutableStateFlow(false)
    private val drafts = mutableMapOf<String, DesktopComposer>()
    fun composer(id: String) = drafts.getOrPut(id) { DesktopComposer(Editor(id)) }

    private val storage = object : QueueFiles(directory.resolve("queue")) {
        private var prefs = QueueSettings()
        override fun settings() = prefs
        override fun configure(settings: QueueSettings) { prefs = settings }
    }
    private fun target(): QueueTarget? {
        val current = store.currentConversation.value ?: return null
        val key = chat.key(current.id) ?: return null
        return QueueTarget(key, chat.isStreaming.value, chat.available(current.id),
            failed = chat.conversationError.value != null)
    }
    val queue = MessageQueueManager(scope, storage, ::target, deliver = { key, delivery ->
        if (target()?.key == key) chat.submit(delivery.message.text, delivery) else delivery.defer()
    }, storageError = { chat.conversationError.value = ai.antigem.i18n.L.acp.storage })

    init {
        store.bindQueue(scope, { kind, id, failed, stopped -> queue.finished(kind, id, failed, stopped) }, { _, _, _ -> })
        scope.launch { combine(chat.isStreaming, store.currentConversation, chat.conversationError) { _, _, _ -> Unit }
            .collect { queue.refresh() } }
    }

    fun select(id: String) {
        chat.selectConversation(id)
        visible.value = true
    }
    fun send(draft: DesktopComposer) {
        val text = draft.field.text
        if (text.isBlank() || !target().let { it?.available == true }) return
        when (queue.enqueueIfNeeded(text, emptyList())) {
            QueueDecision.FULL -> draft.error = ai.antigem.i18n.L.queue.full
            QueueDecision.QUEUED -> draft.consumed()
            QueueDecision.SEND -> if (chat.submit(text)) draft.consumed()
        }
    }
    fun stop() = store.stop(queue, chat)
    fun close() {
        chat.close()
        scope.cancel()
    }
}
