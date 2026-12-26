package com.example.hoverlet.ai.oauth

import java.util.Locale

/**
 * Self-contained HTML pages served by the local loopback listener after the OAuth callback
 * has been validated. Pages never include tokens, authorization codes, account identifiers,
 * or raw server errors.
 */
data class OpenAiOssCallbackPage(val status: Int, val html: String)

data class OpenAiOssPageResult(
    val page: OpenAiOssCallbackPage,
    val failure: OpenAiOssPageFailure?,
    val errorCode: String? = null,
) {
    val isSuccess: Boolean get() = page.status == 200 && failure == null
}

enum class OpenAiOssPageFailure {
    USER_DENIED,
    CANCELLED,
    TIMEOUT,
    STATE_MISMATCH,
    TOKEN_EXCHANGE_FAILED,
    SECURITY_VALIDATION_FAILED,
    ACCOUNT_MISMATCH,
    PLAN_SCOPE_MISSING,
    REQUIRED_SCOPE_MISSING,
    CREDENTIAL_STORAGE_FAILED,
    NETWORK,
    BROWSER_UNAVAILABLE,
    REGISTRATION_INCOMPLETE,
    DUPLICATE_CALLBACK,
    OAUTH_ERROR,
    NO_MODELS,
    MODEL_DISCOVERY_FAILED,
    USER_NOT_ELIGIBLE,
    USAGE_LIMIT_EXCEEDED,
    USAGE_UNAVAILABLE,
    UNSUPPORTED_CAPABILITY,
    ROUTE_NOT_SUPPORTED,
    AUTHENTICATION_FAILED,
    INFERENCE_FAILED,
    NOT_CONNECTED,
    CONTENT_FILTERED,
    RESPONSE_TRUNCATED,
    PROVIDER_REJECTED,
    UNKNOWN,
}

/** Localized browser callback pages for the OpenAI OSS token-sharing flow. */
object OpenAiOssCallbackPages {
    const val RETURN_URI = "hoverlet://oauth/return"
    const val CONTENT_SECURITY_POLICY =
        "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src 'none'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"

    private data class Copy(
        val successTitle: String,
        val successDescription: String,
        val failureTitle: String,
        val failureDefault: String,
        val returnButton: String,
        val returnHint: String,
        val closeHint: String,
        val reasons: Map<OpenAiOssPageFailure, String>,
    )

    private val english = Copy(
        successTitle = "Authorization successful",
        successDescription = "Your ChatGPT account is now connected to Hoverlet.",
        failureTitle = "Authorization failed",
        failureDefault = "Authorization could not be completed.",
        returnButton = "Return to Hoverlet",
        returnHint = "If the system does not return you automatically, tap Return to Hoverlet or close this page and return to Hoverlet.",
        closeHint = "You can safely close this page.",
        reasons = mapOf(
            OpenAiOssPageFailure.USER_DENIED to "You declined authorization.",
            OpenAiOssPageFailure.CANCELLED to "Authorization was cancelled.",
            OpenAiOssPageFailure.TIMEOUT to "Authorization timed out. Please try again.",
            OpenAiOssPageFailure.STATE_MISMATCH to "Authorization could not be verified. Please try again.",
            OpenAiOssPageFailure.TOKEN_EXCHANGE_FAILED to "Sign-in could not be completed. Please try again.",
            OpenAiOssPageFailure.SECURITY_VALIDATION_FAILED to "Sign-in could not be verified. Please try again.",
            OpenAiOssPageFailure.ACCOUNT_MISMATCH to "The signed-in account does not match the connected account.",
            OpenAiOssPageFailure.PLAN_SCOPE_MISSING to "ChatGPT plan usage is not enabled for this account.",
            OpenAiOssPageFailure.NETWORK to "Network unavailable. Check your connection and try again.",
            OpenAiOssPageFailure.BROWSER_UNAVAILABLE to "Could not open the browser for authorization.",
            OpenAiOssPageFailure.REGISTRATION_INCOMPLETE to "Authorization could not be completed. Please try again.",
            OpenAiOssPageFailure.DUPLICATE_CALLBACK to "This authorization link has already been used.",
            OpenAiOssPageFailure.REQUIRED_SCOPE_MISSING to "Required ChatGPT permissions were not granted.",
            OpenAiOssPageFailure.CREDENTIAL_STORAGE_FAILED to "Sign-in could not be saved securely. Please try again.",
            OpenAiOssPageFailure.NO_MODELS to "No available models were found for this account.",
            OpenAiOssPageFailure.MODEL_DISCOVERY_FAILED to "Could not load available models. Please try again.",
            OpenAiOssPageFailure.USER_NOT_ELIGIBLE to "ChatGPT plan usage is not available for this account.",
            OpenAiOssPageFailure.USAGE_LIMIT_EXCEEDED to "ChatGPT plan usage limit reached. Check your ChatGPT usage settings.",
            OpenAiOssPageFailure.USAGE_UNAVAILABLE to "ChatGPT plan usage is temporarily unavailable. Please try again later.",
            OpenAiOssPageFailure.UNSUPPORTED_CAPABILITY to "This request is not supported by ChatGPT plan usage.",
            OpenAiOssPageFailure.ROUTE_NOT_SUPPORTED to "This connection method is not supported.",
            OpenAiOssPageFailure.AUTHENTICATION_FAILED to "Authentication failed. Please reconnect your account.",
            OpenAiOssPageFailure.INFERENCE_FAILED to "Connection succeeded, but the model test failed. Please try again.",
            OpenAiOssPageFailure.NOT_CONNECTED to "Connect your ChatGPT account first.",
            OpenAiOssPageFailure.CONTENT_FILTERED to "The provider blocked the test request with its content filter.",
            OpenAiOssPageFailure.RESPONSE_TRUNCATED to "The provider response was cut off before completion.",
            OpenAiOssPageFailure.PROVIDER_REJECTED to "The provider rejected the test request.",
            OpenAiOssPageFailure.OAUTH_ERROR to "Authorization could not be completed. Please try again.",
            OpenAiOssPageFailure.UNKNOWN to "Authorization could not be completed. Please try again.",
        ),
    )

    private val simplifiedChinese = Copy(
        successTitle = "授权成功",
        successDescription = "你的 ChatGPT 账号现已连接到 Hoverlet。",
        failureTitle = "授权失败",
        failureDefault = "无法完成授权。",
        returnButton = "返回 Hoverlet",
        returnHint = "如果系统未能自动返回，请点击“返回 Hoverlet”，或关闭此页面并返回 Hoverlet。",
        closeHint = "你可以安全关闭此页面。",
        reasons = mapOf(
            OpenAiOssPageFailure.USER_DENIED to "你拒绝了授权。",
            OpenAiOssPageFailure.CANCELLED to "授权已取消。",
            OpenAiOssPageFailure.TIMEOUT to "授权超时，请重试。",
            OpenAiOssPageFailure.STATE_MISMATCH to "无法验证授权结果，请重试。",
            OpenAiOssPageFailure.TOKEN_EXCHANGE_FAILED to "无法完成登录，请重试。",
            OpenAiOssPageFailure.SECURITY_VALIDATION_FAILED to "无法验证登录信息，请重试。",
            OpenAiOssPageFailure.ACCOUNT_MISMATCH to "登录的账号与已连接的账号不一致。",
            OpenAiOssPageFailure.PLAN_SCOPE_MISSING to "此账号未启用 ChatGPT 套餐用量。",
            OpenAiOssPageFailure.NETWORK to "网络不可用，请检查连接后重试。",
            OpenAiOssPageFailure.BROWSER_UNAVAILABLE to "无法打开浏览器进行授权。",
            OpenAiOssPageFailure.REGISTRATION_INCOMPLETE to "无法完成授权，请重试。",
            OpenAiOssPageFailure.DUPLICATE_CALLBACK to "此授权链接已被使用。",
            OpenAiOssPageFailure.REQUIRED_SCOPE_MISSING to "未授予所需的 ChatGPT 权限。",
            OpenAiOssPageFailure.CREDENTIAL_STORAGE_FAILED to "无法安全保存登录信息，请重试。",
            OpenAiOssPageFailure.NO_MODELS to "此账号没有可用模型。",
            OpenAiOssPageFailure.MODEL_DISCOVERY_FAILED to "无法获取可用模型，请重试。",
            OpenAiOssPageFailure.USER_NOT_ELIGIBLE to "此账号无法使用 ChatGPT 套餐用量。",
            OpenAiOssPageFailure.USAGE_LIMIT_EXCEEDED to "已达到 ChatGPT 套餐用量限制，请查看 ChatGPT 用量设置。",
            OpenAiOssPageFailure.USAGE_UNAVAILABLE to "ChatGPT 套餐用量暂时不可用，请稍后重试。",
            OpenAiOssPageFailure.UNSUPPORTED_CAPABILITY to "ChatGPT 套餐用量不支持此请求。",
            OpenAiOssPageFailure.ROUTE_NOT_SUPPORTED to "不支持此连接方式。",
            OpenAiOssPageFailure.AUTHENTICATION_FAILED to "身份验证失败，请重新连接账号。",
            OpenAiOssPageFailure.INFERENCE_FAILED to "连接成功，但模型测试失败，请重试。",
            OpenAiOssPageFailure.NOT_CONNECTED to "请先连接 ChatGPT 账号。",
            OpenAiOssPageFailure.CONTENT_FILTERED to "服务商的内容过滤拦截了测试请求。",
            OpenAiOssPageFailure.RESPONSE_TRUNCATED to "服务商响应在完成前被截断。",
            OpenAiOssPageFailure.PROVIDER_REJECTED to "服务商拒绝了测试请求。",
            OpenAiOssPageFailure.OAUTH_ERROR to "无法完成授权，请重试。",
            OpenAiOssPageFailure.UNKNOWN to "无法完成授权，请重试。",
        ),
    )

    private val traditionalChinese = Copy(
        successTitle = "授權成功",
        successDescription = "你的 ChatGPT 帳號現已連接到 Hoverlet。",
        failureTitle = "授權失敗",
        failureDefault = "無法完成授權。",
        returnButton = "返回 Hoverlet",
        returnHint = "如果系統未能自動返回，請點擊「返回 Hoverlet」，或關閉此頁面並返回 Hoverlet。",
        closeHint = "你可以安全關閉此頁面。",
        reasons = mapOf(
            OpenAiOssPageFailure.USER_DENIED to "你拒絕了授權。",
            OpenAiOssPageFailure.CANCELLED to "授權已取消。",
            OpenAiOssPageFailure.TIMEOUT to "授權逾時，請重試。",
            OpenAiOssPageFailure.STATE_MISMATCH to "無法驗證授權結果，請重試。",
            OpenAiOssPageFailure.TOKEN_EXCHANGE_FAILED to "無法完成登入，請重試。",
            OpenAiOssPageFailure.SECURITY_VALIDATION_FAILED to "無法驗證登入資訊，請重試。",
            OpenAiOssPageFailure.ACCOUNT_MISMATCH to "登入的帳號與已連接的帳號不一致。",
            OpenAiOssPageFailure.PLAN_SCOPE_MISSING to "此帳號未啟用 ChatGPT 方案用量。",
            OpenAiOssPageFailure.NETWORK to "網路不可用，請檢查連線後重試。",
            OpenAiOssPageFailure.BROWSER_UNAVAILABLE to "無法開啟瀏覽器進行授權。",
            OpenAiOssPageFailure.REGISTRATION_INCOMPLETE to "無法完成授權，請重試。",
            OpenAiOssPageFailure.DUPLICATE_CALLBACK to "此授權連結已被使用。",
            OpenAiOssPageFailure.REQUIRED_SCOPE_MISSING to "未授予所需的 ChatGPT 權限。",
            OpenAiOssPageFailure.CREDENTIAL_STORAGE_FAILED to "無法安全儲存登入資訊，請重試。",
            OpenAiOssPageFailure.NO_MODELS to "此帳號沒有可用模型。",
            OpenAiOssPageFailure.MODEL_DISCOVERY_FAILED to "無法取得可用模型，請重試。",
            OpenAiOssPageFailure.USER_NOT_ELIGIBLE to "此帳號無法使用 ChatGPT 方案用量。",
            OpenAiOssPageFailure.USAGE_LIMIT_EXCEEDED to "已達到 ChatGPT 方案用量限制，請查看 ChatGPT 用量設定。",
            OpenAiOssPageFailure.USAGE_UNAVAILABLE to "ChatGPT 方案用量暫時無法使用，請稍後重試。",
            OpenAiOssPageFailure.UNSUPPORTED_CAPABILITY to "ChatGPT 方案用量不支援此請求。",
            OpenAiOssPageFailure.ROUTE_NOT_SUPPORTED to "不支援此連線方式。",
            OpenAiOssPageFailure.AUTHENTICATION_FAILED to "身分驗證失敗，請重新連接帳號。",
            OpenAiOssPageFailure.INFERENCE_FAILED to "連線成功，但模型測試失敗，請重試。",
            OpenAiOssPageFailure.NOT_CONNECTED to "請先連接 ChatGPT 帳號。",
            OpenAiOssPageFailure.CONTENT_FILTERED to "服務商的內容過濾攔截了測試請求。",
            OpenAiOssPageFailure.RESPONSE_TRUNCATED to "服務商回應在完成前被截斷。",
            OpenAiOssPageFailure.PROVIDER_REJECTED to "服務商拒絕了測試請求。",
            OpenAiOssPageFailure.OAUTH_ERROR to "無法完成授權，請重試。",
            OpenAiOssPageFailure.UNKNOWN to "無法完成授權，請重試。",
        ),
    )

    fun success(languageTag: String?): OpenAiOssCallbackPage =
        page(languageTag, success = true, failure = null)

    fun failure(languageTag: String?, reason: OpenAiOssPageFailure): OpenAiOssCallbackPage =
        page(languageTag, success = false, failure = reason)

    private fun copyFor(languageTag: String?): Copy {
        val normalized = languageTag.orEmpty().trim().lowercase(Locale.ROOT).replace('_', '-')
        return when {
            normalized.startsWith("zh-tw") || normalized.startsWith("zh-hant") ||
                normalized.startsWith("zh-hk") -> traditionalChinese
            normalized.startsWith("zh-cn") || normalized.startsWith("zh-hans") ||
                normalized.startsWith("zh-sg") -> simplifiedChinese
            else -> english
        }
    }

    private fun page(languageTag: String?, success: Boolean, failure: OpenAiOssPageFailure?): OpenAiOssCallbackPage {
        val copy = copyFor(languageTag)
        val title = if (success) copy.successTitle else copy.failureTitle
        val description = if (success) copy.successDescription else {
            copy.reasons[failure] ?: copy.failureDefault
        }
        val icon = if (success) successIcon() else failureIcon()
        val autoReturn = if (success) autoReturnScript() else ""
        val html = buildString {
            append("<!doctype html><html lang=\"")
            append(htmlLanguage(languageTag))
            append("\"><head><meta charset=\"utf-8\">")
            append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, viewport-fit=cover\">")
            append("<meta name=\"referrer\" content=\"no-referrer\">")
            append("<script>try{history.replaceState(null,\"\",\"/auth/callback\");}catch(e){}</script>")
            append("<title>").append(escape(title)).append(" — Hoverlet</title>")
            append("<style>").append(STYLE).append("</style></head><body><main>")
            append("<div class=\"logo\">").append(LOGO_SVG).append("</div>")
            append("<div class=\"icon\">").append(icon).append("</div>")
            append("<h1>").append(escape(title)).append("</h1>")
            append("<p class=\"description\">").append(escape(description)).append("</p>")
            append("<a class=\"button\" href=\"").append(RETURN_URI).append("\">")
            append(escape(copy.returnButton)).append("</a>")
            append("<p class=\"hint\">").append(escape(copy.returnHint)).append("</p>")
            append("<p class=\"footer\">").append(escape(copy.closeHint)).append("</p>")
            append("</main>").append(autoReturn).append("</body></html>")
        }
        return OpenAiOssCallbackPage(status = if (success) 200 else 400, html = html)
    }

    private fun htmlLanguage(languageTag: String?): String {
        val normalized = languageTag.orEmpty().lowercase(Locale.ROOT)
        return when {
            normalized.startsWith("zh-tw") || normalized.startsWith("zh-hant") ||
                normalized.startsWith("zh-hk") -> "zh-TW"
            normalized.startsWith("zh-cn") || normalized.startsWith("zh-hans") ||
                normalized.startsWith("zh-sg") -> "zh-CN"
            else -> "en"
        }
    }

    private fun autoReturnScript(): String =
        "<script>(function(){var target=\"" + RETURN_URI + "\";window.setTimeout(function(){try{window.location.href=target;}catch(e){}},2200);})();</script>"

    private fun successIcon(): String =
        "<svg viewBox=\"0 0 64 64\" width=\"64\" height=\"64\" role=\"img\" aria-label=\"Success\">" +
            "<circle cx=\"32\" cy=\"32\" r=\"30\" class=\"success-bg\"/>" +
            "<path d=\"M19 33.5l8.5 8.5L45 23.5\" fill=\"none\" class=\"check\" stroke-width=\"5.5\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/>" +
            "</svg>"

    private fun failureIcon(): String =
        "<svg viewBox=\"0 0 64 64\" width=\"64\" height=\"64\" role=\"img\" aria-label=\"Failed\">" +
            "<circle cx=\"32\" cy=\"32\" r=\"30\" class=\"failure-bg\"/>" +
            "<path d=\"M22 22l20 20M42 22L22 42\" fill=\"none\" class=\"cross\" stroke-width=\"5.5\" stroke-linecap=\"round\"/>" +
            "</svg>"

    private fun escape(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    private val STYLE = """
:root{color-scheme:light dark;--bg:#FCFAFF;--card:#FFFFFF;--text:#1D1A20;--muted:#514957;--primary:#6941A5;--on-primary:#FFFFFF;--border:#D2C8D7;--success:#15803D;--success-soft:#DCFCE7;--error:#B91C1C;--error-soft:#FEE2E2;--shadow:0 18px 48px rgba(105,65,165,.14)}
@media (prefers-color-scheme:dark){:root{--bg:#151217;--card:#19151B;--text:#EAE0E8;--muted:#D0C3D1;--primary:#FF8CC8;--on-primary:#4B1235;--border:#504652;--success:#4ADE80;--success-soft:#143A26;--error:#FFB4AB;--error-soft:#4A1515;--shadow:0 18px 48px rgba(0,0,0,.42)}}
*{box-sizing:border-box}
html,body{margin:0;min-height:100%;background:var(--bg);color:var(--text)}
body{font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,"Helvetica Neue",Arial,sans-serif;display:flex;align-items:center;justify-content:center;min-height:100vh;min-height:100dvh;padding:24px}
main{width:100%;max-width:420px;background:var(--card);border:1px solid var(--border);border-radius:28px;padding:32px 24px 26px;text-align:center;box-shadow:var(--shadow)}
.logo{display:flex;justify-content:center;margin-bottom:18px}
.logo svg{width:84px;height:84px;display:block}
.icon{display:flex;justify-content:center;margin-bottom:14px}
.success-bg{fill:var(--success-soft)}
.check{stroke:var(--success)}
.failure-bg{fill:var(--error-soft)}
.cross{stroke:var(--error)}
h1{margin:0 0 10px;font-size:1.55rem;line-height:1.25;font-weight:700;letter-spacing:-.01em}
.description{margin:0 0 24px;font-size:1rem;line-height:1.55;color:var(--muted)}
.button{display:flex;align-items:center;justify-content:center;width:100%;min-height:52px;padding:0 20px;border-radius:999px;background:var(--primary);color:var(--on-primary);font-weight:700;font-size:1rem;text-decoration:none}
.button:active{opacity:.88}
.hint{margin:14px 0 0;font-size:.86rem;line-height:1.45;color:var(--muted)}
.footer{margin:18px 0 0;font-size:.82rem;line-height:1.45;color:var(--muted);opacity:.9}
@media (max-width:360px){main{padding:26px 18px 22px;border-radius:24px}.logo svg{width:72px;height:72px}h1{font-size:1.35rem}}
""".trimIndent()

    // Hoverlet brand mark, inlined as SVG so the page never loads external images or fonts.
    private const val LOGO_SVG =
        "<svg viewBox=\"0 0 512 512\" role=\"img\" aria-label=\"Hoverlet\" xmlns=\"http://www.w3.org/2000/svg\">" +
            "<defs>" +
            "<linearGradient id=\"h-logo-a\" x1=\"95\" y1=\"105\" x2=\"203\" y2=\"413\" gradientUnits=\"userSpaceOnUse\">" +
            "<stop offset=\"0\" stop-color=\"#72F7F0\"/><stop offset=\"0.48\" stop-color=\"#00C9E7\"/><stop offset=\"1\" stop-color=\"#12A9F4\"/></linearGradient>" +
            "<linearGradient id=\"h-logo-b\" x1=\"302\" y1=\"405\" x2=\"424\" y2=\"97\" gradientUnits=\"userSpaceOnUse\">" +
            "<stop offset=\"0\" stop-color=\"#C77CF5\"/><stop offset=\"0.48\" stop-color=\"#8247F2\"/><stop offset=\"1\" stop-color=\"#D979F5\"/></linearGradient>" +
            "<linearGradient id=\"h-logo-c\" x1=\"94\" y1=\"340\" x2=\"415\" y2=\"194\" gradientUnits=\"userSpaceOnUse\">" +
            "<stop offset=\"0\" stop-color=\"#D8FFFF\"/><stop offset=\"0.36\" stop-color=\"#83E9FF\"/><stop offset=\"0.7\" stop-color=\"#BCE6FF\"/><stop offset=\"1\" stop-color=\"#F4C9FF\"/></linearGradient>" +
            "</defs>" +
            "<path fill=\"url(#h-logo-a)\" d=\"M57,344 C74,273 96,179 113,119 C124,80 151,70 181,77 C218,86 255,108 249,150 C239,211 215,308 197,373 C186,417 167,439 136,438 C101,437 68,416 58,383 C54,371 54,357 57,344 Z\"/>" +
            "<path fill=\"url(#h-logo-b)\" d=\"M267,350 C280,288 301,190 317,132 C330,88 359,71 390,75 C426,80 458,102 455,137 C451,178 430,259 413,330 C401,379 391,414 368,431 C341,451 300,434 280,410 C265,393 262,373 267,350 Z\"/>" +
            "<path fill=\"url(#h-logo-c)\" d=\"M59,335 C91,285 128,247 183,226 C224,210 270,215 316,208 C365,200 405,177 442,149 C450,143 455,146 454,155 C451,188 434,225 401,250 C363,279 323,294 276,299 C226,304 181,296 143,312 C108,326 80,352 59,377 C55,363 55,349 59,335 Z\"/>" +
            "</svg>"
}
