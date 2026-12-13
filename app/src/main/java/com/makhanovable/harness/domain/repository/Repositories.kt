package com.makhanovable.harness.domain.repository

import com.makhanovable.harness.domain.model.AgentDecision
import com.makhanovable.harness.domain.model.AppSettings
import com.makhanovable.harness.domain.model.CommandRecord
import com.makhanovable.harness.domain.model.CommandStatus
import com.makhanovable.harness.domain.model.LearnedRoute
import com.makhanovable.harness.domain.model.LlmProvider
import com.makhanovable.harness.domain.model.LlmSettings
import com.makhanovable.harness.domain.model.ScreenSnapshot
import kotlinx.coroutines.flow.Flow

interface CommandRepository {
    fun observeRecent(limit: Int = 100): Flow<List<CommandRecord>>
    suspend fun create(text: String): Long
    suspend fun finish(id: Long, status: CommandStatus, result: String)
    suspend fun clear()
}

interface SettingsRepository {
    val settings: Flow<AppSettings>

    /** Starting values for [provider], including a developer-supplied key when the build has one. */
    fun defaults(provider: LlmProvider): LlmSettings
    suspend fun updateLlm(llm: LlmSettings)
    suspend fun setWakeWord(wakeWord: String)
    suspend fun setOnboardingCompleted(completed: Boolean)
}

/** The model that decides what to do next. */
interface AgentBrain {
    /**
     * Starts a conversation for one command. [experience] are routes that worked for similar
     * commands. Nothing is sent until the first [AgentSession.decide].
     */
    fun newSession(command: String, experience: List<LearnedRoute>): AgentSession

    /** Checks that the credentials work; throws with a readable message otherwise. */
    suspend fun validate(settings: LlmSettings)
}

interface AgentSession {
    /**
     * Asks for the next actions, to be run in order. [outcomes] are the results of the actions
     * returned by the previous call, one per action (empty on the first call); [screen] is
     * what is on screen now.
     */
    suspend fun decide(outcomes: List<String>, screen: ScreenSnapshot): List<AgentDecision>

    fun close() {}
}

/** What the agent has learned: routes of commands that succeeded. */
interface RouteMemory {
    /** Routes of the commands most similar to [command], best first. */
    suspend fun recall(command: String, limit: Int = 2): List<LearnedRoute>
    suspend fun remember(route: LearnedRoute)
    suspend fun clear()
}
