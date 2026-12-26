package com.example.hoverlet.ai.oauth

import com.example.hoverlet.R

/**
 * UI-facing state for the OpenAI ChatGPT subscription connection. It carries only non-secret
 * render state (status, model slugs) and never tokens, authorization codes, account identifiers,
 * or raw server error bodies.
 */
data class OpenAiOssUiState(
    val flow: OpenAiOssFlowState = OpenAiOssFlowState(),
    val hasSavedAuthorization: Boolean = false,
    val models: List<OpenAiOssApi.ModelOption> = emptyList(),
    val selectedModel: String? = null,
) {
    val isRunning: Boolean get() = flow.status == OpenAiOssStatus.AUTHORIZING || flow.status == OpenAiOssStatus.CONNECTING
}

fun OpenAiOssPageFailure.reasonStringRes(): Int = when (this) {
    OpenAiOssPageFailure.USER_DENIED -> R.string.openai_reason_user_denied
    OpenAiOssPageFailure.CANCELLED -> R.string.openai_reason_cancelled
    OpenAiOssPageFailure.TIMEOUT -> R.string.openai_reason_timeout
    OpenAiOssPageFailure.STATE_MISMATCH, OpenAiOssPageFailure.SECURITY_VALIDATION_FAILED -> R.string.openai_reason_verification_failed
    OpenAiOssPageFailure.TOKEN_EXCHANGE_FAILED -> R.string.openai_reason_sign_in_failed
    OpenAiOssPageFailure.ACCOUNT_MISMATCH -> R.string.openai_reason_account_mismatch
    OpenAiOssPageFailure.PLAN_SCOPE_MISSING, OpenAiOssPageFailure.USER_NOT_ELIGIBLE -> R.string.openai_reason_not_eligible
    OpenAiOssPageFailure.REQUIRED_SCOPE_MISSING -> R.string.openai_reason_scope_missing
    OpenAiOssPageFailure.CREDENTIAL_STORAGE_FAILED -> R.string.openai_reason_storage_failed
    OpenAiOssPageFailure.NETWORK -> R.string.provider_verify_error_network
    OpenAiOssPageFailure.BROWSER_UNAVAILABLE -> R.string.openai_reason_browser_unavailable
    OpenAiOssPageFailure.REGISTRATION_INCOMPLETE, OpenAiOssPageFailure.OAUTH_ERROR, OpenAiOssPageFailure.UNKNOWN -> R.string.openai_reason_sign_in_failed
    OpenAiOssPageFailure.DUPLICATE_CALLBACK -> R.string.openai_reason_duplicate
    OpenAiOssPageFailure.NO_MODELS -> R.string.openai_reason_no_models
    OpenAiOssPageFailure.MODEL_DISCOVERY_FAILED -> R.string.openai_reason_model_discovery
    OpenAiOssPageFailure.USAGE_LIMIT_EXCEEDED -> R.string.openai_reason_usage_limit
    OpenAiOssPageFailure.USAGE_UNAVAILABLE -> R.string.openai_reason_usage_unavailable
    OpenAiOssPageFailure.UNSUPPORTED_CAPABILITY, OpenAiOssPageFailure.ROUTE_NOT_SUPPORTED -> R.string.openai_reason_unsupported
    OpenAiOssPageFailure.AUTHENTICATION_FAILED -> R.string.openai_reason_auth_failed
    OpenAiOssPageFailure.INFERENCE_FAILED -> R.string.openai_reason_inference_failed
    OpenAiOssPageFailure.NOT_CONNECTED -> R.string.openai_reason_not_connected
    OpenAiOssPageFailure.CONTENT_FILTERED -> R.string.provider_verify_error_content
    OpenAiOssPageFailure.RESPONSE_TRUNCATED -> R.string.provider_verify_error_truncated
    OpenAiOssPageFailure.PROVIDER_REJECTED -> R.string.provider_verify_error_provider
}
