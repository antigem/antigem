package ai.antigem.data.dot

import ai.antigem.domain.model.AgentKind

/** Persisted, user-owned definition of the personal agent. */
data class DotProfile(
    val id: String = ID,
    val memberId: String? = null,
    val name: String = "Dot",
    val personality: String = "Thoughtful, practical and concise",
    val instructions: String = "Help the user plan, delegate and safely complete their work.",
    val goals: String = "",
    val communicationStyle: String = "Clear and concise",
    val memoryPreferences: String = "Use AntiGem memory for useful long-term context.",
    val operatingMode: String = DotMode.ASSISTANT,
    val defaultAgent: AgentKind = AgentKind.AGY,
    val model: String = "",
    val updatedAt: Long = System.currentTimeMillis()
) {
    companion object { const val ID = "dot" }
}

object DotMode {
    const val OBSERVER = "observer"
    const val ASSISTANT = "assistant"
    const val AUTONOMOUS = "autonomous"
    val all = listOf(OBSERVER, ASSISTANT, AUTONOMOUS)
}

/** An ongoing job Dot owns. Its scheduled execution is backed by Teams Routines. */
data class DotResponsibility(
    val id: String,
    val title: String,
    val instructions: String,
    val schedule: String?,
    val permissionMode: String,
    val agent: AgentKind?,
    val routineId: String? = null,
    val status: String = "active",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

object DotPolicy {
    /** Never keep a removed or disabled backend selected. */
    fun effectiveAgent(requested: AgentKind, enabled: Set<AgentKind>): AgentKind =
        requested.takeIf { it in enabled } ?: enabled.firstOrNull() ?: AgentKind.AGY

    /** Dot never receives a Team access level beyond the user-selected autonomy mode. */
    fun accessFor(mode: String): String = when (mode) {
        DotMode.OBSERVER -> "read"
        DotMode.AUTONOMOUS -> "auto"
        else -> "edit"
    }

    fun canSchedule(mode: String) = mode != DotMode.OBSERVER
}
