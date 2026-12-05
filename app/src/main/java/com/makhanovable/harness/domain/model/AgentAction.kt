package com.makhanovable.harness.domain.model

/** One step the agent can take on the device. */
sealed interface AgentAction {
    data class OpenApp(val appName: String) : AgentAction
    data class Tap(val nodeId: Int) : AgentAction
    data class TypeText(val nodeId: Int, val text: String) : AgentAction
    data class Scroll(val nodeId: Int, val forward: Boolean) : AgentAction
    data object Back : AgentAction
    data object Home : AgentAction
    data class Wait(val millis: Long) : AgentAction
    data class AskConfirmation(val question: String) : AgentAction
    data class Finish(val success: Boolean, val summary: String) : AgentAction
}

/** An action already taken, together with what happened. */
data class AgentStep(val action: AgentAction, val outcome: String)

data class AgentResult(val success: Boolean, val summary: String)

/** What the model chose, and its one-line explanation of why. */
data class AgentDecision(val action: AgentAction, val thought: String?)

fun AgentAction.describe(screen: ScreenSnapshot? = null): String {
    fun element(id: Int) = screen?.labelOf(id)?.takeIf { it.isNotEmpty() }?.let { "«$it»" } ?: "элемент $id"
    return when (this) {
        is AgentAction.OpenApp -> "Открываю «$appName»"
        is AgentAction.Tap -> "Нажимаю ${element(nodeId)}"
        is AgentAction.TypeText -> "Ввожу «$text» в ${element(nodeId)}"
        is AgentAction.Scroll -> "Прокручиваю ${if (forward) "вниз" else "вверх"}"
        AgentAction.Back -> "Назад"
        AgentAction.Home -> "Домой"
        is AgentAction.Wait -> "Жду $millis мс"
        is AgentAction.AskConfirmation -> "Спрашиваю: $question"
        is AgentAction.Finish -> "Завершаю: $summary"
    }
}
