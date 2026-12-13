package com.makhanovable.harness.data.llm

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.core.jsonMapper
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.NotFoundException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaMessageParam
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaThinkingConfigAdaptive
import com.anthropic.models.beta.messages.BetaTool
import com.anthropic.models.beta.messages.BetaToolChoiceAuto
import com.anthropic.models.beta.messages.BetaToolResultBlockParam
import com.anthropic.models.beta.messages.MessageCreateParams
import com.makhanovable.harness.domain.model.AgentAction
import com.makhanovable.harness.domain.model.AgentDecision
import com.makhanovable.harness.domain.model.LearnedRoute
import com.makhanovable.harness.domain.model.LlmSettings
import com.makhanovable.harness.domain.model.ScreenSnapshot
import com.makhanovable.harness.domain.repository.AgentSession
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.time.Duration
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "HarnessLLM"

/** The agent's brain on the Claude Messages API, through the official Anthropic SDK. */
@Singleton
class ClaudeAgentBrain @Inject constructor(
    private val json: Json,
    private val log: LlmLog,
) {

    fun newSession(command: String, experience: List<LearnedRoute>, settings: LlmSettings): AgentSession =
        ClaudeAgentSession(client(settings), settings.model, AgentTools.commandMessage(command, experience), json, log)

    /** Looking the model up checks the key and the model id in one request, at no cost. */
    suspend fun validate(settings: LlmSettings) = withContext(Dispatchers.IO) {
        // Everything stays off the main thread: building and closing the client touch sockets.
        try {
            val client = client(settings)
            try {
                client.async().models().retrieve(settings.model.trim()).await()
            } finally {
                runCatching { client.close() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Проверка ключа не прошла", e)
            throw e.toLlmException(settings.model)
        }
        Unit
    }

    private fun client(settings: LlmSettings): AnthropicClient = AnthropicOkHttpClient.builder()
        .apiKey(settings.apiKey.trim())
        // One step of the most capable models can take minutes on a hard screen.
        .timeout(Duration.ofMinutes(5))
        .build()
}

/**
 * One command = one conversation that only ever grows: every screen and every model turn is
 * appended and sent back exactly as it was. Claude's thinking blocks are valid only against
 * the history that produced them, so earlier turns must never be edited or dropped; it also
 * lets the prompt cache cover everything except the newest screen.
 */
private class ClaudeAgentSession(
    private val client: AnthropicClient,
    private val model: String,
    /** The command with past experience attached. */
    private val commandMessage: String,
    private val json: Json,
    private val log: LlmLog,
) : AgentSession {

    private val messages = mutableListOf<BetaMessageParam>()
    /** Tool calls of the last model turn; each one must get a result in the next message. */
    private var pendingToolUseIds: List<String> = emptyList()

    override suspend fun decide(outcomes: List<String>, screen: ScreenSnapshot): List<AgentDecision> {
        val screenText = "Текущий экран (приложение: ${screen.packageName ?: "неизвестно"}):\n${screen.description}"
        if (pendingToolUseIds.isEmpty()) {
            messages += BetaMessageParam.ofUser("$commandMessage\n\n$screenText")
            log.text(">>> ЗАПРОС  модель=$model", "$commandMessage\n\n$screenText")
        } else {
            val results = pendingToolUseIds.mapIndexed { index, id -> id to (outcomes.getOrNull(index) ?: "ok") }
            messages += BetaMessageParam.ofUserOfContentBlockParams(
                results.map { (id, outcome) ->
                    BetaContentBlockParam.ofToolResult(
                        BetaToolResultBlockParam.builder().toolUseId(id).content(outcome).build()
                    )
                } + BetaContentBlockParam.ofText(screenText)
            )
            log.text(
                ">>> ЗАПРОС  модель=$model  сообщений=${messages.size}",
                results.joinToString("\n") { "результат: ${it.second}" } + "\n\n$screenText",
            )
        }

        val response = try {
            client.async().beta().messages().create(buildParams()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw e.toLlmException(model).also { log.error(it.message.orEmpty()) }
        }
        // Sent back untouched on the next turn, thinking blocks included.
        messages += response.toParam()

        val thinking = response.content().mapNotNull { it.thinking().orElse(null)?.thinking()?.takeIf(String::isNotBlank) }
        val text = response.content().mapNotNull { it.text().orElse(null)?.text()?.takeIf(String::isNotBlank) }
        val toolUses = response.content().mapNotNull { it.toolUse().orElse(null) }
        val stopReason = response.stopReason().orElse(null)

        log.text(
            "<<< ОТВЕТ  модель=${response.model().asString()}  stop=$stopReason",
            buildString {
                thinking.forEach { append("размышление: ").append(it).append('\n') }
                text.forEach { append("текст: ").append(it).append('\n') }
                toolUses.forEach { append("вызов ").append(it.name()).append(' ').append(it._input().toJson()).append('\n') }
            },
        )

        if (stopReason == BetaStopReason.REFUSAL) {
            val category = response.stopDetails().flatMap { it.category() }.map { " ($it)" }.orElse("")
            throw LlmException("Модель отказалась выполнять этот запрос$category")
        }
        if (toolUses.isEmpty()) {
            return listOf(
                AgentDecision(
                    AgentAction.Finish(success = false, summary = text.joinToString(" ").ifBlank { "Модель не выбрала действие" }),
                    thought = null,
                )
            )
        }

        pendingToolUseIds = toolUses.map { it.id() }
        return toolUses.map { toolUse ->
            val args = runCatching { json.parseToJsonElement(toolUse._input().toJson()).jsonObject }
                .getOrElse { throw LlmException("Модель вернула некорректные аргументы") }
            val reason = (args["reason"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
            AgentDecision(AgentTools.fromToolCall(toolUse.name(), args), reason)
        }
    }

    private fun buildParams(): MessageCreateParams {
        val builder = MessageCreateParams.builder()
            .model(model)
            .maxTokens(MAX_TOKENS)
            .system(AgentTools.SYSTEM_PROMPT.trim())
            // These models reject a forced tool choice, so the prompt asks for tool calls instead.
            // Several calls in one turn are welcome: that is how a known route runs in one go.
            .toolChoice(BetaToolChoiceAuto.builder().build())
            // Thinking is always on; "summarized" returns a readable summary for the debug log.
            .thinking(
                BetaThinkingConfigAdaptive.builder()
                    .display(BetaThinkingConfigAdaptive.Display.SUMMARIZED)
                    .build()
            )
            // Picking a button is routine work and the user is waiting: low keeps steps quick.
            .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.LOW).build())
            // Cache the prefix (tools, system, earlier turns): each step re-reads all of it.
            .cacheControl(BetaCacheControlEphemeral.builder().build())
            .messages(messages.toList())
        TOOLS.forEach(builder::addTool)
        if (FALLBACK_MODEL_PREFIXES.any(model::startsWith)) {
            // If a safety classifier declines a request, the server retries it on another model.
            builder.addBeta(FALLBACK_BETA).fallbacksDefault()
        }
        return builder.build()
    }

    override fun close() {
        runCatching { client.close() }
    }

    private companion object {
        const val MAX_TOKENS = 16_000L
        const val FALLBACK_BETA = "server-side-fallback-2026-07-01"
        val FALLBACK_MODEL_PREFIXES = listOf("claude-fable-5-2", "claude-fable-5-1", "claude-opus-5", "claude-sonnet-5-5")

        /** Strict tools: the arguments are guaranteed to match the schema. */
        val TOOLS: List<BetaTool> = AgentTools.specs.map { spec ->
            val properties = BetaTool.InputSchema.Properties.builder()
            spec.params.forEach { param ->
                properties.putAdditionalProperty(
                    param.name,
                    JsonValue.from(mapOf("type" to param.type, "description" to param.description)),
                )
            }
            BetaTool.builder()
                .name(spec.name)
                .description(spec.description)
                .strict(true)
                .inputSchema(
                    BetaTool.InputSchema.builder()
                        .properties(properties.build())
                        .required(spec.params.map { it.name })
                        .putAdditionalProperty("additionalProperties", JsonValue.from(false))
                        .build()
                )
                .build()
        }
    }
}

private fun JsonValue.toJson(): String = jsonMapper().writeValueAsString(this)

private fun Exception.toLlmException(model: String): LlmException = when (this) {
    is LlmException -> this
    is UnauthorizedException -> LlmException("Неверный API-ключ Claude")
    is PermissionDeniedException -> LlmException("У этого ключа нет доступа к модели «$model»")
    is NotFoundException -> LlmException("Модель «$model» не найдена")
    is RateLimitException -> LlmException("Превышен лимит запросов, попробуйте позже")
    is AnthropicServiceException -> LlmException("Ошибка Claude API ${statusCode()}: $message")
    is AnthropicIoException -> LlmException("Нет связи с сервером Claude")
    else -> LlmException("Ошибка Claude API: ${message ?: javaClass.simpleName}")
}
