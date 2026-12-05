package com.makhanovable.harness.domain.usecase

import com.makhanovable.harness.domain.device.AgentTracer
import com.makhanovable.harness.domain.device.ScreenController
import com.makhanovable.harness.domain.device.UserConfirmer
import com.makhanovable.harness.domain.model.AgentAction
import com.makhanovable.harness.domain.model.AgentResult
import com.makhanovable.harness.domain.model.CommandStatus
import com.makhanovable.harness.domain.model.describe
import com.makhanovable.harness.domain.repository.AgentBrain
import com.makhanovable.harness.domain.repository.AgentSession
import com.makhanovable.harness.domain.repository.CommandRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** The agent loop: look at the screen, ask the model for one action, perform it, repeat. */
class RunCommandUseCase @Inject constructor(
    private val brain: AgentBrain,
    private val screen: ScreenController,
    private val confirmer: UserConfirmer,
    private val commands: CommandRepository,
    private val tracer: AgentTracer,
) {
    suspend operator fun invoke(command: String, onProgress: (String) -> Unit = {}): AgentResult {
        val id = commands.create(command)
        tracer.commandStarted(command)
        return try {
            val result = runLoop(command, onProgress)
            commands.finish(id, if (result.success) CommandStatus.SUCCESS else CommandStatus.FAILED, result.summary)
            tracer.commandFinished(command, result)
            result
        } catch (e: CancellationException) {
            withContext(NonCancellable) { commands.finish(id, CommandStatus.CANCELLED, "Остановлено") }
            tracer.commandFinished(command, AgentResult(false, "Остановлено"))
            throw e
        } catch (e: Exception) {
            val result = AgentResult(false, e.message ?: "Неизвестная ошибка")
            commands.finish(id, CommandStatus.FAILED, result.summary)
            tracer.commandFinished(command, result)
            result
        }
    }

    private suspend fun runLoop(command: String, onProgress: (String) -> Unit): AgentResult {
        if (!screen.isAvailable) {
            return AgentResult(false, "Служба специальных возможностей выключена")
        }
        val session = brain.newSession(command)
        try {
            return runSession(session, onProgress)
        } finally {
            session.close()
        }
    }

    private suspend fun runSession(session: AgentSession, onProgress: (String) -> Unit): AgentResult {
        var lastOutcome: String? = null
        // True only right after the user said yes, so one "yes" covers exactly one sensitive tap.
        var justConfirmed = false

        repeat(MAX_STEPS) { index ->
            val step = index + 1
            val snapshot = screen.snapshot()
            val decision = session.decide(lastOutcome, snapshot)
            val action = decision.action
            val description = action.describe(snapshot)
            tracer.decision(step, decision.thought, description)
            onProgress(decision.thought?.let { "$description\n$it" } ?: description)

            val outcome = when (action) {
                is AgentAction.Finish -> return AgentResult(action.success, action.summary)

                is AgentAction.AskConfirmation -> {
                    val confirmed = confirmer.confirm(action.question)
                    tracer.outcome(step, if (confirmed) "Пользователь подтвердил" else "Пользователь отказал")
                    if (!confirmed) return CANCELLED_BY_USER
                    justConfirmed = true
                    lastOutcome = "Пользователь подтвердил"
                    return@repeat
                }

                is AgentAction.Tap -> {
                    val label = snapshot.labelOf(action.nodeId)
                    if (!justConfirmed && SensitiveActionPolicy.requiresConfirmation(label)) {
                        if (!confirmer.confirm("Нажать «$label»?")) {
                            tracer.outcome(step, "Пользователь отказал")
                            return CANCELLED_BY_USER
                        }
                    }
                    screen.perform(action)
                }

                else -> screen.perform(action)
            }
            tracer.outcome(step, outcome)
            justConfirmed = false
            lastOutcome = outcome
        }
        return AgentResult(false, "Не удалось выполнить за $MAX_STEPS шагов")
    }

    private companion object {
        const val MAX_STEPS = 30
        val CANCELLED_BY_USER = AgentResult(false, "Отменено пользователем")
    }
}
