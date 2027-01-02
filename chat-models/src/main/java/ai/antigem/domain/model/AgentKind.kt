package ai.antigem.domain.model

/** Which coding agent owns a conversation. Fixed when the conversation is created. */
enum class AgentKind {
    AGY,
    CLAUDE,
    OPENCODE,
    CODEX,
    /** DeepSeek Harness (npm @deepseek-ai/dsh), run by the bridge: any provider, custom ones included (data/agent/dsh). */
    DSH,
    /** Kilo Free AI (https://api.kilo.ai/api/gateway/chat/completions, upstage/solar-mini-4-5-free): built-in free chat with shared AgentMemory (data/agent/kilo). */
    KILO,
    /** On-device models run by the app itself (LiteRT-LM): plain chat, no tools (data/agent/local). Last in every list. */
    LOCAL
}
