package com.makhanovable.harness.domain.model

enum class LlmProvider { CLAUDE, OPENAI_COMPATIBLE }

data class LlmSettings(
    val provider: LlmProvider = LlmProvider.CLAUDE,
    val apiKey: String = "",
    /** Only used by [LlmProvider.OPENAI_COMPATIBLE]. */
    val baseUrl: String = "",
    val model: String = CLAUDE_DEFAULT_MODEL,
) {
    val isConfigured: Boolean get() = apiKey.isNotBlank()

    companion object {
        /** Anthropic's most capable model. */
        const val CLAUDE_DEFAULT_MODEL = "claude-fable-5-2"
        const val OPENAI_DEFAULT_BASE_URL = "https://api.openai.com/v1"
        const val OPENAI_DEFAULT_MODEL = "gpt-5-mini"

        fun defaults(provider: LlmProvider) = when (provider) {
            LlmProvider.CLAUDE -> LlmSettings(provider, model = CLAUDE_DEFAULT_MODEL)
            LlmProvider.OPENAI_COMPATIBLE ->
                LlmSettings(provider, baseUrl = OPENAI_DEFAULT_BASE_URL, model = OPENAI_DEFAULT_MODEL)
        }
    }
}

data class AppSettings(
    val llm: LlmSettings = LlmSettings(),
    val wakeWord: String = DEFAULT_WAKE_WORD,
    val onboardingCompleted: Boolean = false,
) {
    companion object {
        const val DEFAULT_WAKE_WORD = "агент"
    }
}

data class PermissionStatus(
    val microphone: Boolean,
    val notifications: Boolean,
    val accessibility: Boolean,
) {
    val allRequired: Boolean get() = microphone && accessibility
}

sealed interface AgentState {
    data object Idle : AgentState
    data class Running(val command: String, val step: String) : AgentState
}
