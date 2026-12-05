package com.makhanovable.harness.data.llm

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Logs what is sent to the model and what comes back (tag [TAG]). The messages contain
 * the text of whatever is on screen, so this only runs in debuggable builds. The API key
 * is never logged: only the message list is.
 */
@Singleton
class LlmLog @Inject constructor(@ApplicationContext context: Context) {

    private val enabled = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    fun request(model: String, messages: JsonArray) {
        if (!enabled) return
        val text = buildString {
            append(">>> ЗАПРОС  модель=").append(model).append("  сообщений=").append(messages.size).append('\n')
            messages.forEach { element ->
                val message = element.jsonObject
                append("--- ").append(message["role"]?.jsonPrimitive?.content).append(" ---\n")
                message["content"]?.takeIf { it !is JsonNull }?.let { append(it.jsonPrimitive.content).append('\n') }
                (message["tool_calls"] as? JsonArray)?.forEach { call ->
                    val function = call.jsonObject["function"] as? JsonObject
                    append("вызов ").append(function?.get("name")?.jsonPrimitive?.content)
                        .append(' ').append(function?.get("arguments")?.jsonPrimitive?.content).append('\n')
                }
            }
        }
        print(Log.DEBUG, text)
    }

    fun text(title: String, body: String) {
        if (enabled) print(Log.DEBUG, "$title\n$body")
    }

    fun response(body: String) {
        if (enabled) print(Log.DEBUG, "<<< ОТВЕТ\n$body")
    }

    fun error(message: String) {
        if (enabled) print(Log.ERROR, "<<< ОШИБКА  $message")
    }

    /** Logcat cuts entries at about 4000 bytes, so long texts are split on line boundaries. */
    private fun print(priority: Int, text: String) {
        val chunk = StringBuilder()
        for (line in text.lineSequence()) {
            if (chunk.length + line.length > MAX_CHUNK && chunk.isNotEmpty()) {
                Log.println(priority, TAG, chunk.toString())
                chunk.clear()
            }
            line.chunked(MAX_CHUNK).forEach { part ->
                if (part.length == MAX_CHUNK) Log.println(priority, TAG, part) else chunk.append(part).append('\n')
            }
        }
        if (chunk.isNotEmpty()) Log.println(priority, TAG, chunk.toString())
    }

    private companion object {
        const val TAG = "HarnessLLM"
        const val MAX_CHUNK = 1500 // chars; Cyrillic takes 2 bytes each
    }
}
