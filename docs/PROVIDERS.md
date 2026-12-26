# Provider implementation status

Audit date: 2026-12-25  
Evidence: `ProviderRegistry`, `UnifiedAiClient`, the normal inference callers, and local request-contract tests. No live Provider request or paid API call was made.

## Provider matrix

“Source implemented” means the app constructs a request for that protocol. It does not mean the service was live-tested, the default model is currently available, or a Provider account accepts every parameter. Registry BETA/EXPERIMENTAL labels are app metadata, not an external verification result.

| Provider entry | Request protocol | Default endpoint | Auth | Model selection | App status / live verification |
|---|---|---|---|---|---|
| Custom OpenAI-compatible | Chat Completions compatible | User configured | Bearer API key | User configured | BETA; not live verified |
| OpenAI API | OpenAI Chat Completions | `https://api.openai.com/v1` | Bearer API key | Registry default; availability unverified | BETA; not live verified |
| DeepSeek | OpenAI Chat Completions | `https://api.deepseek.com` | Bearer API key | Registry default; availability unverified | BETA; not live verified |
| OpenRouter | OpenAI Chat Completions | `https://openrouter.ai/api/v1` | Bearer API key | User configured | BETA; not live verified |
| Anthropic | Messages | `https://api.anthropic.com` | `x-api-key` | Registry default; availability unverified | EXPERIMENTAL; not live verified |
| Google Gemini | Native `generateContent` | `https://generativelanguage.googleapis.com` | API key in request URL query | Registry default; availability unverified | EXPERIMENTAL; not live verified |
| NVIDIA NIM | OpenAI Chat Completions | `https://integrate.api.nvidia.com/v1` | Bearer API key | Registry default; availability unverified | EXPERIMENTAL; not live verified |
| Groq | OpenAI Chat Completions | `https://api.groq.com/openai/v1` | Bearer API key | Registry default; availability unverified | EXPERIMENTAL; not live verified |
| xAI | OpenAI Chat Completions | `https://api.x.ai/v1` | Bearer API key | Registry default; availability unverified | EXPERIMENTAL; not live verified |
| Kilo Gateway | OpenAI Chat Completions | `https://api.kilo.ai/api/gateway` | Bearer API key | User configured | EXPERIMENTAL; not live verified |
| Ollama | Local OpenAI-style chat request | `http://127.0.0.1:11434/v1` | None | Registry default; availability unverified | EXPERIMENTAL; not live verified |
| LM Studio | OpenAI Chat Completions compatible | `http://127.0.0.1:1234/v1` | None | User configured | EXPERIMENTAL; not live verified |

## Request and endpoint behavior

- Normal registry inference is one-shot and non-streaming. The chat request explicitly sets `stream: false` and parses a complete response body.
- OpenAI-style requests append `/chat/completions` when needed. OpenAI uses `max_completion_tokens`; the other OpenAI-style providers use `max_tokens`.
- Anthropic uses `POST /v1/messages`, `x-api-key`, and `anthropic-version: 2023-06-01`. Gemini uses `POST /v1beta/models/{model}:generateContent` and currently puts the API key in the URL query.
- Built-in endpoints resolve to the registry defaults. The custom Provider accepts a configured endpoint. Endpoint validation requires HTTPS except for loopback and `.local` hosts, where HTTP is allowed.
- Normal inference call timeout defaults to 60 seconds and is configurable from 1 to 600 seconds. Connection checks use 15 seconds. Transport failures and provider error envelopes are mapped to typed error categories.
- Provider keys are stored through the encrypted Android Keystore-backed credential store. Do not include real keys in bug reports or test output.

## What local tests establish

`ApiContractTest` uses a fake/captured-request transport. It verifies locally constructed endpoint, auth-header, model, request-body, reasoning-gating, and response-parser behavior for representative protocols. The suite does not make live Provider calls and cannot establish current service availability, model access, account quotas, provider-side parameter compatibility, or retention terms.

`OpenAiCompatibleProvider` is a separate implementation and is not called by application inference source. The shipped action and connection-check path constructs `UnifiedAiClient`; this document describes that path.

## ChatGPT subscription mode

ChatGPT subscription sign-in is unavailable in version 1.0.0. OpenAI connections use API keys.

## Safe user-facing wording

“Hoverlet includes source-implemented request paths for the Providers listed in Settings. OpenAI-style Providers use chat-completions requests; Anthropic and Gemini use their respective request formats. Compatibility and access depend on the selected model, credentials, and Provider account. Normal Provider inference is non-streaming. The connection check sends a short test request. Registry entries and local request-contract tests do not guarantee live Provider availability.”
