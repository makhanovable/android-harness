package com.makhanovable.harness.domain.usecase

import com.makhanovable.harness.domain.device.AgentTracer
import com.makhanovable.harness.domain.device.ScreenController
import com.makhanovable.harness.domain.device.UserConfirmer
import com.makhanovable.harness.domain.model.AgentAction
import com.makhanovable.harness.domain.model.AgentResult
import com.makhanovable.harness.domain.model.CommandStatus
import com.makhanovable.harness.domain.model.LearnedRoute
import com.makhanovable.harness.domain.model.ScreenSnapshot
import com.makhanovable.harness.domain.model.describe
import com.makhanovable.harness.domain.repository.AgentBrain
import com.makhanovable.harness.domain.repository.AgentSession
import com.makhanovable.harness.domain.repository.CommandRepository
import com.makhanovable.harness.domain.repository.RouteMemory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * The agent loop: look at the screen, ask the model for the next actions, perform them, repeat.
 * Routes of successful commands are remembered and offered to the model next time, so that a
 * familiar command takes a couple of model calls instead of one per screen.
 */
class RunCommandUseCase @Inject constructor(
    private val brain: AgentBrain,
    private val screen: ScreenController,
    private val confirmer: UserConfirmer,
    private val commands: CommandRepository,
    private val tracer: AgentTracer,
    private val memory: RouteMemory,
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
        // Memory only speeds things up: a problem with it must not fail the command.
        val experience = try {
            memory.recall(command)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        val session = brain.newSession(command, experience)
        val route = mutableListOf<String>()
        try {
            val result = runSession(session, route, onProgress)
            if (result.success) {
                try {
                    memory.remember(LearnedRoute(command, route))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // not remembered this time
                }
            }
            return result
        } finally {
            session.close()
        }
    }

    /** [route] collects the steps that worked, in a form the model can repeat later. */
    private suspend fun runSession(
        session: AgentSession,
        route: MutableList<String>,
        onProgress: (String) -> Unit,
    ): AgentResult {
        var outcomes = emptyList<String>()
        // True only right after the user said yes, so one "yes" covers exactly one sensitive tap.
        var justConfirmed = false
        var step = 0

        while (step < MAX_STEPS) {
            val shown = screen.snapshot()
            val decisions = session.decide(outcomes, shown)
            if (decisions.isEmpty()) return AgentResult(false, "Модель не выбрала действие")

            val results = ArrayList<String>(decisions.size)
            var skipRest = false
            for ((index, decision) in decisions.withIndex()) {
                if (skipRest) {
                    results += SKIPPED
                    continue
                }
                step++
                val planned = decision.action
                if (planned is AgentAction.Finish) {
                    if (index == 0) {
                        val description = planned.describe()
                        tracer.decision(step, decision.thought, description)
                        onProgress(description)
                        return AgentResult(planned.success, planned.summary)
                    }
                    // The model has not seen what its own actions led to: make it look first.
                    results += FINISH_NEEDS_A_LOOK
                    skipRest = true
                    continue
                }

                val (action, live) = locate(planned, shown, first = index == 0)
                val description = (action ?: planned).describe(live)
                tracer.decision(step, decision.thought, description)
                onProgress(decision.thought?.let { "$description\n$it" } ?: description)
                if (action == null) {
                    tracer.outcome(step, TARGET_MISSING)
                    results += TARGET_MISSING
                    skipRest = true
                    continue
                }

                val outcome = when (action) {
                    is AgentAction.AskConfirmation -> {
                        val confirmed = confirmer.confirm(action.question)
                        tracer.outcome(step, if (confirmed) "Пользователь подтвердил" else "Пользователь отказал")
                        if (!confirmed) return CANCELLED_BY_USER
                        justConfirmed = true
                        route += "ask_confirmation"
                        results += "Пользователь подтвердил"
                        continue
                    }

                    is AgentAction.Tap -> {
                        val label = live.labelOf(action.nodeId)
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
                results += outcome
                if (outcome.isSuccess()) routeStep(action, live)?.let(route::add) else skipRest = true
            }
            outcomes = results
        }
        return AgentResult(false, "Не удалось выполнить за $MAX_STEPS шагов")
    }

    /**
     * Binds [planned] to an element of the screen as it is right now. The first action of a
     * chain runs against the screen the model saw; later ones run after the screen may have
     * changed, so their target is looked up again, waiting a little for it to appear.
     * Returns null as the action when the target is not there.
     */
    private suspend fun locate(
        planned: AgentAction,
        shown: ScreenSnapshot,
        first: Boolean,
    ): Pair<AgentAction?, ScreenSnapshot> {
        var live = shown
        repeat(LOCATE_ATTEMPTS) { attempt ->
            if (attempt > 0) delay(LOCATE_RETRY_MS)
            if (!first || attempt > 0) live = screen.snapshot()
            resolve(planned, shown, live)?.let { return it to live }
        }
        return null to live
    }

    private fun resolve(planned: AgentAction, shown: ScreenSnapshot, live: ScreenSnapshot): AgentAction? = when (planned) {
        is AgentAction.Tap -> rebind(planned.nodeId, shown, live)?.let { AgentAction.Tap(it) }
        is AgentAction.TapText -> live.findByText(planned.text)?.let { AgentAction.Tap(it.id) }
        is AgentAction.TypeText ->
            if (planned.nodeId == AgentAction.CURRENT_FIELD) live.inputField()?.let { planned.copy(nodeId = it.id) }
            else rebind(planned.nodeId, shown, live)?.let { planned.copy(nodeId = it) }
        is AgentAction.Scroll -> rebind(planned.nodeId, shown, live)?.let { planned.copy(nodeId = it) }
        else -> planned
    }

    /** The id on [live] of the element that had [id] on [shown], or null when it is gone. */
    private fun rebind(id: Int, shown: ScreenSnapshot, live: ScreenSnapshot): Int? {
        if (live === shown) return id
        val label = shown.labelOf(id) ?: return null
        if (label.isEmpty()) {
            // Nothing to recognise it by: trust the id only if the screen kept its shape.
            return id.takeIf { live.labelOf(id) == "" && live.elements.size == shown.elements.size }
        }
        if (live.labelOf(id) == label) return id
        return live.elements.firstOrNull { it.label == label }?.id
    }

    private fun routeStep(action: AgentAction, live: ScreenSnapshot): String? {
        fun label(id: Int) = live.labelOf(id)?.takeIf { it.isNotEmpty() }
        return when (action) {
            is AgentAction.OpenApp -> "open_app \"${action.appName}\""
            is AgentAction.Tap -> label(action.nodeId)?.let { "tap \"$it\"" } ?: "tap (элемент без подписи)"
            is AgentAction.TypeText ->
                "type_text \"${action.text}\"" + label(action.nodeId)?.let { " в поле \"$it\"" }.orEmpty()
            is AgentAction.Scroll -> "scroll " + if (action.forward) "вниз" else "вверх"
            AgentAction.Back -> "back"
            AgentAction.Home -> "home"
            else -> null
        }
    }

    private fun String.isSuccess() = this == "ok" || startsWith("Открыто")

    private companion object {
        const val MAX_STEPS = 30
        const val LOCATE_ATTEMPTS = 3
        const val LOCATE_RETRY_MS = 700L
        const val TARGET_MISSING = "Ошибка: нужного элемента нет на экране"
        const val SKIPPED = "Не выполнено: предыдущий шаг цепочки не удался"
        const val FINISH_NEEDS_A_LOOK = "Не выполнено: сначала посмотри на экран, потом вызывай finish отдельно"
        val CANCELLED_BY_USER = AgentResult(false, "Отменено пользователем")
    }
}
