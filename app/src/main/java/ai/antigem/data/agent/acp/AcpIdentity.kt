package ai.antigem.data.agent.acp

import ai.antigem.data.agent.queue.QueueKey
import ai.antigem.domain.model.AgentKind
import ai.antigem.domain.model.Conversation
import kotlinx.serialization.Serializable
import java.util.UUID

private fun String.opaque(max: Int = 512) = isNotBlank() && length <= max && none(Char::isISOControl)
private fun String.canonicalId() = length == 36 && UUID.fromString(this).toString() == this

/** Identifiers supplied by the authenticated host. No names, URLs, secrets or path-derived handles. */
@Serializable
data class AcpHost(val installation: String, val environment: String, val connection: String) {
    init { require(installation.opaque() && environment.opaque() && connection.opaque()) }
}

/** Accountless is deliberate. An unknown account cannot create a binding. */
@Serializable
data class AcpAccount(val accountless: Boolean, val id: String? = null) {
    init { require(if (accountless) id == null else id?.opaque() == true) }
}

/** A display rename does not modify this launch identity. */
@Serializable
data class AcpTarget(
    val host: AcpHost,
    val account: AcpAccount,
    val fingerprint: String,
    val protocol: Int,
) {
    init {
        require(protocol == 1 || protocol == 2)
        require(fingerprint.length == 64 && fingerprint.all { it in 'a'..'f' || it in '0'..'9' })
    }
}

@Serializable
data class AcpProfile(
    val id: String,
    val label: String,
    val revision: Long,
    val target: AcpTarget,
    val enabled: Boolean,
) {
    init { require(id.canonicalId() && label.opaque(128) && revision > 0) }
}

@Serializable
data class AcpBinding(
    val chat: String,
    val profile: String,
    val revision: Long,
    val target: AcpTarget,
    val workspace: String,
    val peer: String? = null,
    val parent: String? = null,
    val createdAt: Long,
) {
    init {
        require(isAppId(chat) && profile.canonicalId() && revision > 0 && workspace.opaque())
        require(peer == null || peer.opaque(1024))
        require(parent == null || (parent != chat && isAppId(parent) && peer != null))
    }

    // The app id is assigned before launch and never changes when a native ID arrives.
    val queueKey get() = QueueKey(AgentKind.ACP, chat, "acp/$profile/$revision")

    fun conversation(title: String, availability: AcpAvailability) = Conversation(
        id = chat, sessionId = chat, title = title, agent = AgentKind.ACP,
        createdAt = createdAt, updatedAt = createdAt, parentConversationId = parent,
        readOnly = parent != null || availability != AcpAvailability.READY,
        runStatus = "ACP_UNKNOWN",
    )

    companion object {
        fun isAppId(value: String): Boolean = value.startsWith("acp-") &&
            runCatching { value.removePrefix("acp-").canonicalId() }.getOrDefault(false)
    }
}

enum class AcpAvailability {
    OFF, NO_SERVICE, HOST_CHANGED, UNSUPPORTED_VERSION, MISSING_PROFILE, DISABLED,
    PROFILE_CHANGED, WORKSPACE_CHANGED, ACCOUNT_CHANGED, NO_GRANT, READY,
}

/** Discovery is a pure projection of current facts. Opening a picker makes no network requests. */
data class AcpAccess(
    val optedIn: Boolean = false,
    val host: AcpHost? = null,
    val versions: Set<Int> = emptySet(),
    val workspace: String? = null,
    val account: AcpAccount? = null,
    val canLaunch: Boolean = false,
) {
    fun availability(profile: AcpProfile?, binding: AcpBinding? = null): AcpAvailability = when {
        !optedIn -> AcpAvailability.OFF
        host == null -> AcpAvailability.NO_SERVICE
        profile == null -> AcpAvailability.MISSING_PROFILE
        !profile.enabled -> AcpAvailability.DISABLED
        profile.target.host != host -> AcpAvailability.HOST_CHANGED
        account != profile.target.account -> AcpAvailability.ACCOUNT_CHANGED
        binding != null && (binding.profile != profile.id || binding.revision != profile.revision ||
            binding.target != profile.target) -> AcpAvailability.PROFILE_CHANGED
        workspace.isNullOrBlank() || (binding != null && binding.workspace != workspace) ->
            AcpAvailability.WORKSPACE_CHANGED
        profile.target.protocol !in versions -> AcpAvailability.UNSUPPORTED_VERSION
        !canLaunch -> AcpAvailability.NO_GRANT
        else -> AcpAvailability.READY
    }
}
