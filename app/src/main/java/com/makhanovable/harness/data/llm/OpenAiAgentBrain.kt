package com.makhanovable.harness.data.llm

import com.makhanovable.harness.domain.model.AgentAction
import com.makhanovable.harness.domain.model.AgentDecision
import com.makhanovable.harness.domain.model.AgentStep
import com.makhanovable.harness.domain.model.LlmSettings
import com.makhanovable.harness.domain.model.ScreenSnapshot
import com.makhanovable.harness.domain.repository.AgentSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * [AgentBrain] over the OpenAI-compatible Chat Completions API with function calling.
 * Works with any provider exposing that API (the base URL is configurable).
 */
@Singleton
class OpenAiAgentBrain @Inject constructor(
    private val client: OkHttpClient,
    private val json: Json,
    private val log: LlmLog,
) {

    fun newSession(command: String, settings: LlmSettings): AgentSession = object : AgentSession {
        private val history = mutableListOf<AgentStep>()
        private var lastAction: AgentAction? = null

        override suspend fun decide(lastOutcome: String?, screen: ScreenSnapshot): AgentDecision {
            lastAction?.let { history += AgentStep(it, lastOutcome ?: "ok") }
            return decide(settings, command, history, screen).also { lastAction = it.action }
        }
    }

    private suspend fun decide(
        settings: LlmSettings,
        command: String,
        history: List<AgentStep>,
        screen: ScreenSnapshot,
    ): AgentDecision {

        val messages = buildMessages(command, history, screen)
        log.request(settings.model, messages)
        val body = buildJsonObject {
            put("model", settings.model)
            put("messages", messages)
            put("tools", AgentTools.openAiSchema)
            put("tool_choice", "required")
        }
        val request = Request.Builder()
            .url("${settings.baseUrl}/chat/completions")
            .header("Authorization", "Bearer ${settings.apiKey}")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val raw = try {
            execute(request)
        } catch (e: LlmException) {
            log.error(e.message.orEmpty())
            throw e
        }
        log.response(raw)
        val response = parse(raw)
        val message = runCatching { response.getValue("choices").jsonArray[0].jsonObject.getValue("message").jsonObject }
            .getOrElse { throw LlmException("Неожиданный ответ модели") }

        val toolCall = (message["tool_calls"] as? kotlinx.serialization.json.JsonArray)?.firstOrNull()?.jsonObject
        if (toolCall == null) {
            val text = message["content"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
            return AgentDecision(AgentAction.Finish(success = false, summary = text ?: "Модель не выбрала действие"), null)
        }
        val function = toolCall.getValue("function").jsonObject
        val args = runCatching {
            json.parseToJsonElement(function["arguments"]?.jsonPrimitive?.content.orEmpty().ifBlank { "{}" }).jsonObject
        }.getOrElse { throw LlmException("Модель вернула некорректные аргументы") }
        val action = AgentTools.fromToolCall(function.getValue("name").jsonPrimitive.content, args)
        val thought = (args["reason"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
        return AgentDecision(action, thought)
    }

    suspend fun validate(settings: LlmSettings) {
        val request = Request.Builder()
            .url("${settings.baseUrl.trim().trimEnd('/')}/models")
            .header("Authorization", "Bearer ${settings.apiKey.trim()}")
            .get()
            .build()
        execute(request)
    }

    /**
     * The conversation is rebuilt on every turn: past actions are replayed as tool calls with
     * their outcomes, and only the latest screen is included, which keeps the prompt small.
     */
    private fun buildMessages(command: String, history: List<AgentStep>, screen: ScreenSnapshot) = buildJsonArray {
        add(buildJsonObject {
            put("role", "system")
            put("content", AgentTools.SYSTEM_PROMPT.trim())
        })
        add(buildJsonObject {
            put("role", "user")
            put("content", "Команда: $command")
        })
        history.forEachIndexed { index, step ->
            val (name, args) = AgentTools.toToolCall(step.action)
            val callId = "call_$index"
            add(buildJsonObject {
                put("role", "assistant")
                put("content", JsonNull)
                putJsonArray("tool_calls") {
                    add(buildJsonObject {
                        put("id", callId)
                        put("type", "function")
                        putJsonObject("function") {
                            put("name", name)
                            put("arguments", args.toString())
                        }
                    })
                }
            })
            add(buildJsonObject {
                put("role", "tool")
                put("tool_call_id", callId)
                put("content", step.outcome)
            })
        }
        add(buildJsonObject {
            put("role", "user")
            put("content", "Текущий экран (приложение: ${screen.packageName ?: "неизвестно"}):\n${screen.description}")
        })
    }

    private fun parse(body: String): JsonObject =
        runCatching { json.parseToJsonElement(body).jsonObject }
            .getOrElse { throw LlmException("Неожиданный ответ сервера") }

    /** Returns the body of a successful response, or throws [LlmException] with the server's message. */
    private suspend fun execute(request: Request): String = withContext(Dispatchers.IO) {
        val response = try {
            client.newCall(request).await()
        } catch (e: IOException) {
            throw LlmException("Нет связи с сервером: ${e.message}")
        } catch (e: IllegalArgumentException) {
            throw LlmException("Некорректный адрес сервера")
        }
        response.use {
            val body = it.body.string()
            if (it.isSuccessful) return@withContext body
            val serverMessage = runCatching {
                json.parseToJsonElement(body).jsonObject.getValue("error").jsonObject.getValue("message").jsonPrimitive.content
            }.getOrNull()
            throw LlmException(
                when (it.code) {
                    401, 403 -> "Неверный API-ключ"
                    429 -> "Лимит запросов или закончился баланс${serverMessage?.let { m -> ": $m" }.orEmpty()}"
                    else -> "Ошибка ${it.code}${serverMessage?.let { m -> ": $m" }.orEmpty()}"
                }
            )
        }
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) cont.resume(response) else response.close()
            }
        })
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
