package ai.antigem.domain.model

/** Which coding agent owns a conversation. Fixed when the conversation is created. */
enum class AgentKind {
    AGY,
    CLAUDE,
    OPENCODE,
    CODEX,
    /** DeepSeek Harness (npm @deepseek-ai/dsh), run by the bridge: any provider, custom ones included (data/agent/dsh). */
    DSH,
    /** On-device models run by the app itself (LiteRT-LM): plain chat, no tools (data/agent/local). Last in the built-in picker. */
    LOCAL,
    /** External profile. A kind alone cannot identify a launch target. */
    ACP;

    companion object {
        /** Persisted native defaults and setup screens stay independent of external profile discovery. */
        val builtIns: List<AgentKind> = entries.filterNot { it == ACP }
    }
}
