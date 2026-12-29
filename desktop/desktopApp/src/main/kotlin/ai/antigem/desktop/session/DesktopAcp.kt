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
    private val drafts = linkedMapOf<String, DesktopComposer>()
    fun composer(id: String) = drafts.getOrPut(id) {
        if (drafts.size>=32) drafts.remove(drafts.keys.first())
        val saved = chat.drafts.current(id)
        DesktopComposer(Editor(id,message = saved?.let { PendingMessage(it.text,emptyList()) },
            anchor=saved?.anchor ?: 0,cursor=saved?.cursor ?: 0))
    }
    fun changed(id: String, editor: DesktopComposer, value: androidx.compose.ui.text.input.TextFieldValue) {
        if (editor.change(value)) chat.drafts.change(id,ai.antigem.data.agent.acp.AcpTextDraft(
            value.text,value.selection.start,value.selection.end))
    }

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
        chat.appVersion=ai.antigem.desktop.compatibleVersion()
        chat.queueHeld={chat.currentConversation.value?.id?.let(chat::key)?.let(queue::hasQueue)==true}
        scope.launch{chat.acceptedDraft.collect{sent->
            val current=store.currentConversation.value
            if(sent!=null&&current!=null){
                val draft=composer(current.id)
                if(draft.field.text==sent){draft.consumed();chat.drafts.change(current.id,ai.antigem.data.agent.acp.AcpTextDraft(""))}
                chat.acceptedDraft.compareAndSet(sent,null)
            }
        }}
        scope.launch{chat.linkedWriter.collect{queue.refresh()}}
        store.bindQueue(scope, { kind, id, failed, stopped -> queue.finished(kind, id, failed, stopped) }, { _, _, _ -> })
        scope.launch { combine(chat.isStreaming, store.currentConversation, chat.conversationError, chat.controls, chat.settingsBusy) { _, _, _, _, _ -> Unit }
            .collect { queue.refresh() } }
    }

    fun select(id: String) {
        chat.selectConversation(id)
        visible.value = true
    }
    fun send(draft: DesktopComposer) {
        if (chat.controls.value.held) { chat.showControls(); return }
        val text = draft.field.text
        if(chat.redirectDraft(text))return
        val media=chat.pendingMedia.value.items
        if ((text.isBlank()&&media.isEmpty()) || !target().let { it?.available == true }) return
        when (queue.enqueueIfNeeded(text, media)) {
            QueueDecision.FULL -> draft.error = ai.antigem.i18n.L.queue.full
            QueueDecision.QUEUED -> { draft.consumed(); if(media.isNotEmpty())chat.removeMedia(media.map{it.id}.toSet(),queued=true) }
            QueueDecision.SEND -> if (chat.submit(text)) draft.consumed()
        }
        if (draft.field.text.isEmpty()) target()?.let { chat.drafts.change(it.key.chat,ai.antigem.data.agent.acp.AcpTextDraft("")) }
    }
    fun stop() = store.stop(queue, chat)
    fun close() {
        chat.close()
        scope.cancel()
    }
}
