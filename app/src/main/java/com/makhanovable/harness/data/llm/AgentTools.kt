package com.makhanovable.harness.data.llm

import com.makhanovable.harness.domain.model.AgentAction
import com.makhanovable.harness.domain.model.LearnedRoute
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Tool definitions the model can call, and the mapping between tool calls and [AgentAction]. */
internal object AgentTools {

    const val SYSTEM_PROMPT = """
You are a voice assistant that operates the user's Android phone through an accessibility service.
The user gives a command in natural language (usually Russian or Kazakh). On every turn you get the
current screen as a list of UI elements: `[id] Class "text" flags`. Answer every turn with tool calls
and no plain text: the phone only understands tool calls.

Speed matters: the user is waiting, and every turn of yours costs seconds. When you are confident
about the next steps, call several tools in one turn. They run in order, and the chain stops at the
first step that fails; then you see the new screen. Good reasons to chain: past experience for a
similar command is given below the command, or several steps happen on the screen you see (fill a
field, then press the button). When you do not know what the next screen looks like, take one step
and look.

Rules:
- Element ids are valid only for the screen shown in the latest message. For an element of a screen
  that will appear later in the chain, use tap_text with its visible text, and type_text with id 0.
- Past experience is a hint, not a guarantee: the app may look different today. Take names, amounts
  and other details from the current command, never from the old one.
- Never put finish in the same turn as other calls: look at the resulting screen first.
- To start, usually open the right app with open_app. If the name is not found, pick from the returned list.
- If the screen has not changed after an action, try another way (scroll, different element, wait).
- When the task is done, or cannot be done, call finish. The summary must be one short sentence in
  the user's language: it is spoken aloud.
"""

    /** The first message of a command: the command itself plus what worked for similar ones. */
    fun commandMessage(command: String, experience: List<LearnedRoute>): String = buildString {
        append("Команда: ").append(command)
        if (experience.isNotEmpty()) {
            append("\n\nПрошлый опыт (похожие команды, которые уже удалось выполнить):")
            experience.forEach { route ->
                append("\n«").append(route.command).append("»:")
                route.steps.forEachIndexed { index, step -> append("\n  ").append(index + 1).append(". ").append(step) }
            }
        }
    }

    data class Param(val name: String, val type: String, val description: String)
    data class Spec(val name: String, val description: String, val params: List<Param>)

    private val reason = Param("reason", "string", "One short sentence in Russian: what you see and why this step")

    /** Provider-neutral tool list; every provider's schema is derived from it. All params are required. */
    val specs: List<Spec> = listOf(
        Spec("open_app", "Launch an installed app by its name.", listOf(
            Param("app_name", "string", "App name as shown in the launcher, e.g. Kaspi.kz"),
        )),
        Spec("tap", "Tap a UI element.", listOf(Param("id", "integer", "Element id from the current screen"))),
        Spec("tap_text", "Tap the element showing this text on the screen as it is when the step runs. " +
            "For elements of screens later in a chain that you have not seen yet.", listOf(
            Param("text", "string", "Visible text of the element, exactly as the app shows it"),
        )),
        Spec("type_text", "Replace the content of an editable field with text.", listOf(
            Param("id", "integer", "Id of an editable element, or 0 for the focused (or only) input field at that moment"),
            Param("text", "string", "Text to enter"),
        )),
        Spec("scroll", "Scroll a scrollable element.", listOf(
            Param("id", "integer", "Id of a scrollable element"),
            Param("forward", "boolean", "true = down/forward, false = up/back"),
        )),
        Spec("back", "Press the system Back button.", emptyList()),
        Spec("home", "Go to the home screen.", emptyList()),
        Spec("wait", "Wait for the screen to load.", listOf(Param("millis", "integer", "100..5000"))),
        Spec("ask_confirmation", "Ask the user to confirm an irreversible step by voice.", listOf(
            Param("question", "string", "Short yes/no question with exact details, in the user's language"),
        )),
        Spec("finish", "End the task.", listOf(
            Param("success", "boolean", "Whether the task was completed"),
            Param("summary", "string", "One short sentence for the user"),
        )),
    ).map { it.copy(params = listOf(reason) + it.params) }

    /** [specs] in the OpenAI function-calling format. */
    val openAiSchema: JsonArray = buildJsonArray {
        specs.forEach { spec ->
            add(buildJsonObject {
                put("type", "function")
                putJsonObject("function") {
                    put("name", spec.name)
                    put("description", spec.description)
                    putJsonObject("parameters") {
                        put("type", "object")
                        putJsonObject("properties") {
                            spec.params.forEach { param ->
                                putJsonObject(param.name) {
                                    put("type", param.type)
                                    put("description", param.description)
                                }
                            }
                        }
                        putJsonArray("required") { spec.params.forEach { add(JsonPrimitive(it.name)) } }
                    }
                }
            })
        }
    }

    fun toToolCall(action: AgentAction): Pair<String, JsonObject> = when (action) {
        is AgentAction.OpenApp -> "open_app" to buildJsonObject { put("app_name", action.appName) }
        is AgentAction.Tap -> "tap" to buildJsonObject { put("id", action.nodeId) }
        is AgentAction.TapText -> "tap_text" to buildJsonObject { put("text", action.text) }
        is AgentAction.TypeText -> "type_text" to buildJsonObject {
            put("id", action.nodeId)
            put("text", action.text)
        }
        is AgentAction.Scroll -> "scroll" to buildJsonObject {
            put("id", action.nodeId)
            put("forward", action.forward)
        }
        AgentAction.Back -> "back" to JsonObject(emptyMap())
        AgentAction.Home -> "home" to JsonObject(emptyMap())
        is AgentAction.Wait -> "wait" to buildJsonObject { put("millis", action.millis) }
        is AgentAction.AskConfirmation -> "ask_confirmation" to buildJsonObject { put("question", action.question) }
        is AgentAction.Finish -> "finish" to buildJsonObject {
            put("success", action.success)
            put("summary", action.summary)
        }
    }

    fun fromToolCall(name: String, args: JsonObject): AgentAction {
        fun str(key: String) = args[key]?.jsonPrimitive?.content ?: throw LlmException("Модель не передала «$key» для $name")
        fun int(key: String) = runCatching { args.getValue(key).jsonPrimitive.int }
            .getOrElse { throw LlmException("Модель не передала «$key» для $name") }
        return when (name) {
            "open_app" -> AgentAction.OpenApp(str("app_name"))
            "tap" -> AgentAction.Tap(int("id"))
            "tap_text" -> AgentAction.TapText(str("text"))
            "type_text" -> AgentAction.TypeText(int("id"), str("text"))
            "scroll" -> AgentAction.Scroll(
                int("id"),
                runCatching { args.getValue("forward").jsonPrimitive.boolean }.getOrDefault(true),
            )
            "back" -> AgentAction.Back
            "home" -> AgentAction.Home
            "wait" -> AgentAction.Wait(
                runCatching { args.getValue("millis").jsonPrimitive.long }.getOrDefault(1000).coerceIn(100, 5000)
            )
            "ask_confirmation" -> AgentAction.AskConfirmation(str("question"))
            "finish" -> AgentAction.Finish(
                runCatching { args.getValue("success").jsonPrimitive.boolean }.getOrDefault(false),
                str("summary"),
            )
            else -> throw LlmException("Модель вызвала неизвестный инструмент: $name")
        }
    }
}

class LlmException(message: String) : Exception(message)
