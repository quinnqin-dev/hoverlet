package com.example.hoverlet.actions

import com.example.hoverlet.accessibility.DirectedReplyContext
import com.example.hoverlet.accessibility.ReplyContext
import com.example.hoverlet.accessibility.ReplyContextResolver
import com.example.hoverlet.ai.ChatCompletionRequest
import com.example.hoverlet.ai.TypedApiException
import com.example.hoverlet.ai.UnifiedAiClient
import com.example.hoverlet.ai.provider.ApiErrorKind
import com.example.hoverlet.ai.provider.ProviderId
import com.example.hoverlet.ai.provider.ProviderRegistry
import com.example.hoverlet.ai.oauth.OpenAiOssSubscriptionClient
import com.example.hoverlet.settings.ApiKeyStore
import com.example.hoverlet.settings.AppSettings

/** Pure request construction for the unified execution engine. */
object ActionRequestBuilder {
    data class BuiltRequest(val systemPrompt: String, val temperature: Double)

    fun build(
        actionId: ActionId?,
        custom: CustomAction?,
        parameters: ActionParameters,
        source: String,
        replyStyle: ReplyStyle = ReplyStyleCatalog.byId("auto"),
        translateTarget: String? = null,
        previousReply: String? = null,
        replyContext: ReplyContext? = null,
        directedReplyContext: DirectedReplyContext? = null,
        translationPlan: TranslationPlan? = null,
    ): BuiltRequest = when {
        custom != null -> BuiltRequest(ActionPrompts.custom(custom.prompt), 0.4)
        actionId == ActionId.POLISH -> BuiltRequest(ActionPrompts.polish(parameters.polishLevel), 0.3)
        actionId == ActionId.TRANSLATE -> BuiltRequest(
            ActionPrompts.translate(
                translationPlan ?: TranslationPlanner.plan(parameters.translateMode, translateTarget, parameters, source),
                parameters.translateSelectionMode,
            ),
            0.2,
        )
        actionId == ActionId.GENERATE_REPLY && directedReplyContext != null -> BuiltRequest(
            ActionPrompts.generateDirectedReply(
                replyStyle,
                parameters.replyPersonalStyle,
                parameters.replyLength,
                directedReplyContext,
                previousReply,
            ),
            0.8,
        )
        actionId == ActionId.GENERATE_REPLY -> BuiltRequest(
            ActionPrompts.generateReply(
                replyStyle,
                parameters.replyPersonalStyle,
                parameters.replyLength,
                previousReply,
                ReplyContextResolver.evidenceSummary(replyContext),
            ),
            0.8,
        )
        else -> BuiltRequest(ActionPrompts.polish(parameters.polishLevel), 0.3)
    }
}

/** Result of a single action execution. */
sealed interface ActionResult {
    data class Text(val text: String) : ActionResult
    data class Failure(val kind: ApiErrorKind, val message: String) : ActionResult
    data class Cancelled(val reason: String = "Cancelled") : ActionResult
}

/** Executes every action through one shared pipeline: build request -> call AI -> parse result. */
class ActionExecutor(
    private val client: UnifiedAiClient = UnifiedAiClient(),
    private val subscriptionClient: OpenAiOssSubscriptionClient? = null,
) {
    suspend fun execute(
        actionId: ActionId?,
        custom: CustomAction?,
        parameters: ActionParameters,
        source: String,
        settings: AppSettings,
        apiKeyStore: ApiKeyStore?,
        replyStyle: ReplyStyle = ReplyStyleCatalog.byId("auto"),
        translateTarget: String? = null,
        previousReply: String? = null,
        replyContext: ReplyContext? = null,
        directedReplyContext: DirectedReplyContext? = null,
        useChatGptSubscription: Boolean = false,
        translationPlan: TranslationPlan? = null,
        readApiKey: (ProviderId, String) -> String? = { providerId, profileId ->
            apiKeyStore?.read(providerId, profileId)
        },
    ): ActionResult {
        val sourceText = source.trim()
        if (sourceText.isEmpty()) return ActionResult.Failure(ApiErrorKind.CONFIGURATION, "Input is empty")
        val subscription = useChatGptSubscription && settings.providerId == ProviderId.OPENAI
        val config = try {
            ProviderRegistry.resolve(settings, useSubscriptionModel = subscription)
        } catch (_: com.example.hoverlet.ai.provider.ProviderConfigurationException) {
            return ActionResult.Failure(ApiErrorKind.CONFIGURATION, "Select a ChatGPT model in Settings")
        }
        val definition = ProviderRegistry.definition(settings.providerId)
        val endpoint = config.endpoint
        val model = config.model
        val apiKey = if (subscription) "" else readApiKey(settings.providerId, "default").orEmpty()
        if (subscription) {
            if (subscriptionClient == null || !subscriptionClient.isConnected()) {
                return ActionResult.Failure(ApiErrorKind.CONFIGURATION, "Connect ChatGPT in Settings")
            }
        } else if (ProviderRegistry.requiresCredentials(definition) && apiKey.isBlank()) {
            return ActionResult.Failure(ApiErrorKind.CONFIGURATION, "Configure API key in Settings")
        }
        val built = ActionRequestBuilder.build(
            actionId = actionId, custom = custom, parameters = parameters, source = sourceText,
            replyStyle = replyStyle, translateTarget = translateTarget, previousReply = previousReply,
            replyContext = replyContext, directedReplyContext = directedReplyContext,
            translationPlan = translationPlan,
        )
        val request = ChatCompletionRequest(
            endpoint = endpoint, apiKey = apiKey, model = model.ifBlank { definition.defaultModel },
            systemPrompt = built.systemPrompt, userContent = sourceText,
            temperature = built.temperature, timeoutSeconds = settings.timeoutSeconds,
            reasoningEffort = settings.reasoningEffort, providerId = settings.providerId,
        )
        return runRequest(request, subscription)
    }

    private suspend fun runRequest(request: ChatCompletionRequest, subscription: Boolean = false): ActionResult {
        return try {
            val raw = if (subscription) {
                subscriptionClient?.complete(request)
                    ?: throw TypedApiException(ApiErrorKind.CONFIGURATION, "Connect ChatGPT in Settings")
            } else {
                client.complete(request)
            }
            ActionResult.Text(raw.trim())
        } catch (e: TypedApiException) {
            if (e.kind == ApiErrorKind.CANCELLED) ActionResult.Cancelled() else ActionResult.Failure(e.kind, e.message.orEmpty())
        } catch (e: java.util.concurrent.CancellationException) {
            ActionResult.Cancelled()
        } catch (e: java.io.IOException) {
            // Transport-level failures (DNS, timeout, refused connection) are genuinely network errors.
            ActionResult.Failure(ApiErrorKind.NETWORK, e.message ?: "Network request failed")
        } catch (e: Exception) {
            // Keep unexpected failures inside the action pipeline so a provider or parsing issue
            // cannot cancel the service coroutine and leave the overlay stuck in GENERATING.
            ActionResult.Failure(ApiErrorKind.INVALID_RESPONSE, e.message ?: "Unexpected API failure")
        }
    }
}