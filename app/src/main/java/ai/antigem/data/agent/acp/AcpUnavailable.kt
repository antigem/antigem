package ai.antigem.data.agent.acp

import ai.antigem.data.agent.AgentChatBackend
import ai.antigem.data.agent.queue.PendingMessage
import ai.antigem.data.agent.queue.QueueDelivery
import ai.antigem.data.agent.queue.QueueTurn
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.Conversation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A detached or missing ACP binding cannot be routed to the user's default native backend. */
internal object AcpUnavailable : AgentChatBackend {
    override val kind = AgentKind.ACP
    override val conversations = MutableStateFlow(emptyList<Conversation>()).asStateFlow()
    override val currentConversation = MutableStateFlow<Conversation?>(null).asStateFlow()
    override val messages = MutableStateFlow(emptyList<ChatMessage>()).asStateFlow()
    override val isStreaming = MutableStateFlow(false).asStateFlow()
    override val isLoadingConversation = isStreaming
    override val queueTurn = MutableStateFlow<QueueTurn?>(null).asStateFlow()
    override val conversationError = MutableStateFlow<String?>("ACP profile unavailable").asStateFlow()
    override suspend fun interruptForQueue(turn: QueueTurn, message: PendingMessage) = false
    override fun sendMessage(content: String, delivery: QueueDelivery?) { delivery?.defer() }
    override fun startNewChat(draft: Conversation?) = Unit
    override fun selectConversation(id: String) = Unit
    override fun stopStreaming() = Unit
    override fun deleteConversation(id: String) = Unit
    override fun forkConversation(id: String) = Unit
    override fun retryConnections() = Unit
    override fun onAppForegrounded() = Unit
}
