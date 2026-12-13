package com.makhanovable.harness.data.llm

import com.makhanovable.harness.domain.model.AgentDecision
import com.makhanovable.harness.domain.model.LearnedRoute
import com.makhanovable.harness.domain.model.LlmProvider
import com.makhanovable.harness.domain.model.LlmSettings
import com.makhanovable.harness.domain.model.ScreenSnapshot
import com.makhanovable.harness.domain.repository.AgentBrain
import com.makhanovable.harness.domain.repository.AgentSession
import com.makhanovable.harness.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** Picks the provider from the saved settings. */
@Singleton
class RoutingAgentBrain @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val claude: ClaudeAgentBrain,
    private val openAi: OpenAiAgentBrain,
) : AgentBrain {

    override fun newSession(command: String, experience: List<LearnedRoute>): AgentSession = object : AgentSession {
        private var delegate: AgentSession? = null

        override suspend fun decide(outcomes: List<String>, screen: ScreenSnapshot): List<AgentDecision> {
            val session = delegate ?: create().also { delegate = it }
            return session.decide(outcomes, screen)
        }

        private suspend fun create(): AgentSession {
            val settings = settingsRepository.settings.first().llm
            if (!settings.isConfigured) throw LlmException("Не указан API-ключ. Откройте «Настройки».")
            return when (settings.provider) {
                LlmProvider.CLAUDE -> claude.newSession(command, experience, settings)
                LlmProvider.OPENAI_COMPATIBLE -> openAi.newSession(command, experience, settings)
            }
        }

        override fun close() {
            delegate?.close()
        }
    }

    override suspend fun validate(settings: LlmSettings) = when (settings.provider) {
        LlmProvider.CLAUDE -> claude.validate(settings)
        LlmProvider.OPENAI_COMPATIBLE -> openAi.validate(settings)
    }
}
