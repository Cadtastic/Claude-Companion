package dev.companion.data.anthropic

import com.anthropic.core.http.StreamResponse
import com.anthropic.errors.AnthropicException
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.BadRequestException
import com.anthropic.errors.OverloadedException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.SseException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.ErrorType
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaBase64ImageSource
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaImageBlockParam
import com.anthropic.models.beta.messages.BetaMessageParam
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaRawMessageStreamEvent
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.MessageCreateParams
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.ChatRequest
import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.Effort
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.Message
import dev.companion.domain.model.Role
import dev.companion.domain.model.StopReason
import dev.companion.domain.model.TokenUsage
import dev.companion.domain.port.LlmGateway
import dev.companion.domain.port.SecretStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.util.Base64

/**
 * [LlmGateway] backed by the official Anthropic Java SDK (ADR-0004).
 *
 * - Streams with the Messages API so the first words reach the screen quickly.
 * - Thinking is left at the model default (adaptive on current models); depth is
 *   controlled through the mode's effort.
 * - When the mode allows it, refused requests are retried server-side on a
 *   fallback model (`fallbacks: "default"`).
 * - Never throws for API failures; emits a terminal [ChatDelta.Failed] instead.
 */
public class AnthropicLlmGateway(
    private val secrets: SecretStore,
    private val baseUrl: suspend () -> String? = { null },
    private val clients: AnthropicClientProvider = CachingAnthropicClientProvider(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : LlmGateway {
    override fun stream(request: ChatRequest): Flow<ChatDelta> = flow {
        val apiKey = secrets.apiKey()?.takeIf { it.isNotBlank() }
        if (apiKey == null) {
            emit(ChatDelta.Failed(LlmError.MissingApiKey))
            return@flow
        }
        val failure =
            try {
                val client = clients.client(apiKey, baseUrl()?.takeIf { it.isNotBlank() })
                client.beta().messages().createStreaming(request.toParams()).use { response ->
                    // Reading the stream blocks on the socket; closing it unblocks the read when the collector cancels.
                    val closeOnCancel = currentCoroutineContext()[Job]?.invokeOnCompletion { response.close() }
                    try {
                        emitStream(response)
                    } finally {
                        closeOnCancel?.dispose()
                    }
                }
                null
            } catch (e: AnthropicServiceException) {
                e.toLlmError()
            } catch (e: AnthropicIoException) {
                LlmError.Network
            } catch (e: java.io.IOException) {
                LlmError.Network
            } catch (e: AnthropicException) {
                // Malformed stream data or other SDK failures: never let them escape the flow.
                LlmError.Unknown(e.message ?: e.javaClass.simpleName)
            }
        if (failure != null) emit(ChatDelta.Failed(failure))
    }.flowOn(ioDispatcher)

    private suspend fun FlowCollector<ChatDelta>.emitStream(response: StreamResponse<BetaRawMessageStreamEvent>) {
        var inputTokens: Long? = null
        var outputTokens: Long? = null
        var stopReason: BetaStopReason? = null
        var refusalCategory: String? = null

        for (event in response.stream().iterator()) {
            currentCoroutineContext().ensureActive()
            event.messageStart().ifPresent { start -> inputTokens = start.message().usage().inputTokens() }
            val text =
                event
                    .contentBlockDelta()
                    .flatMap { it.delta().text() }
                    .map { it.text() }
                    .orElse("")
            if (text.isNotEmpty()) emit(ChatDelta.Text(text))
            event.messageDelta().ifPresent { delta ->
                delta.delta().stopReason().ifPresent { stopReason = it }
                delta
                    .delta()
                    .stopDetails()
                    .flatMap { it.category() }
                    .ifPresent { refusalCategory = it.asString() }
                outputTokens = delta.usage().outputTokens()
                delta.usage().inputTokens().ifPresent { inputTokens = it }
            }
        }

        val usage = outputTokens?.let { TokenUsage(inputTokens ?: 0, it) }
        when (stopReason) {
            BetaStopReason.REFUSAL -> emit(ChatDelta.Refused(refusalCategory))
            null -> emit(ChatDelta.Failed(LlmError.Unknown("stream ended without a stop reason")))
            else -> emit(ChatDelta.Completed(stopReason.toDomain(), usage))
        }
    }
}

internal fun ChatRequest.toParams(): MessageCreateParams {
    val builder =
        MessageCreateParams
            .builder()
            .model(model)
            .maxTokens(maxTokens)
            .messages(messages.map { it.toParam() })
    systemPrompt?.let(builder::system)
    effort?.let { builder.outputConfig(BetaOutputConfig.builder().effort(it.toSdk()).build()) }
    if (refusalFallback) {
        builder.fallbacksDefault()
        builder.addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
    }
    return builder.build()
}

private fun Message.toParam(): BetaMessageParam {
    val blocks = content.map { it.toParam() }
    return when (role) {
        Role.USER -> BetaMessageParam.ofUserOfContentBlockParams(blocks)
        Role.ASSISTANT -> BetaMessageParam.ofAssistantOfContentBlockParams(blocks)
    }
}

private fun ContentPart.toParam(): BetaContentBlockParam = when (this) {
    is ContentPart.Text -> BetaContentBlockParam.ofText(text)
    is ContentPart.Image ->
        BetaContentBlockParam.ofImage(
            BetaImageBlockParam
                .builder()
                .source(
                    BetaBase64ImageSource
                        .builder()
                        .data(Base64.getEncoder().encodeToString(image.bytes))
                        .mediaType(BetaBase64ImageSource.MediaType.of(image.mediaType))
                        .build(),
                ).build(),
        )
}

private fun Effort.toSdk(): BetaOutputConfig.Effort = when (this) {
    Effort.LOW -> BetaOutputConfig.Effort.LOW
    Effort.MEDIUM -> BetaOutputConfig.Effort.MEDIUM
    Effort.HIGH -> BetaOutputConfig.Effort.HIGH
    Effort.XHIGH -> BetaOutputConfig.Effort.XHIGH
    Effort.MAX -> BetaOutputConfig.Effort.MAX
}

private fun BetaStopReason.toDomain(): StopReason = when (this) {
    BetaStopReason.END_TURN -> StopReason.END_TURN
    BetaStopReason.MAX_TOKENS -> StopReason.MAX_TOKENS
    BetaStopReason.STOP_SEQUENCE -> StopReason.STOP_SEQUENCE
    else -> StopReason.OTHER
}

private fun AnthropicServiceException.toLlmError(): LlmError = when (this) {
    // Errors sent inside an HTTP 200 event stream carry only their error type.
    is SseException -> errorType().map { it.toLlmError(this) }.orElse(LlmError.Unknown(message ?: "stream error"))
    is UnauthorizedException, is PermissionDeniedException -> LlmError.Unauthorized
    is RateLimitException -> LlmError.RateLimited
    is OverloadedException -> LlmError.Overloaded
    is BadRequestException -> LlmError.InvalidRequest(apiMessage().orElse("bad request"))
    else -> LlmError.Unknown("HTTP ${statusCode()}: ${apiMessage().orElse("unexpected error")}")
}

private fun ErrorType.toLlmError(source: AnthropicServiceException): LlmError = when (this) {
    ErrorType.OVERLOADED_ERROR -> LlmError.Overloaded
    ErrorType.RATE_LIMIT_ERROR -> LlmError.RateLimited
    ErrorType.AUTHENTICATION_ERROR, ErrorType.PERMISSION_ERROR -> LlmError.Unauthorized
    ErrorType.INVALID_REQUEST_ERROR -> LlmError.InvalidRequest(source.apiMessage().orElse("invalid request"))
    else -> LlmError.Unknown(source.apiMessage().orElse(asString()))
}
