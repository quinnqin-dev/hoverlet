# Data flow and local data — implementation review

Review date: 2026-12-26
This document records behavior observed in source. It is not a privacy policy and does not describe Provider-side retention, training, subprocessors, or legal terms.

## User text and network flow

| Flow | Trigger | Data read or created | Destination / persistence |
|---|---|---|---|
| Accessibility service | User enables the service in Android settings | Accessibility events, window metadata, text and editor nodes as allowed by the service configuration | Read locally by Hoverlet for window, editor, selection, and reply-target decisions. Capture can occur while opening or preparing an action; captured text is held in memory for the current operation and does not itself send a Provider request. |
| AI action or connection check | User runs an AI action, or saves a changed complete Provider configuration | An AI action sends its source text and instructions; a connection check sends the fixed text `Reply with OK.` and no user text | Sent to the configured Provider endpoint. Reply context may include accessible chat messages. Normal Provider registry requests are non-streaming. A changed complete configuration can trigger one automatic connection check. |
| Generated result | Provider returns a response | Generated text and response status | Kept in the current action flow. It is written into the editor only after the user selects Use and the target/text checks pass, or copied only after the user selects Copy. Hoverlet does not automatically send a message. |
| Clipboard input | User selects the clipboard action and confirms the prompt | First clipboard item as text, trimmed and capped at 6,000 characters | Added as action context and used read-only; it does not replace editor contents. The pre-confirmation availability check reads clip metadata, not text. |
| Clipboard output | User selects Copy | Generated result text | Written to the system clipboard. This is a separate user action. |
| Provider credentials | User saves a Provider credential | API key | AES-GCM ciphertext under Android Keystore-backed keys in app-private SharedPreferences. Credentials are not placed in the settings DataStore, diagnostics, or backup. |
| Diagnostics | User starts an action/session that emits diagnostic events | Allowlisted status, timing, app/device metadata and bounded event counters; no accessible text or request body field | Local `files/diagnostics/reports.json`, maximum 10 reports and 2 MiB. The user can explicitly copy or export JSON. Clear deletes the local file after confirmation; exported/copied copies are outside that deletion. The file is excluded from configured cloud backup and device transfer. |

## Provider destinations

The registry contains built-in cloud endpoints, user-configured custom HTTPS endpoints, and loopback defaults for Ollama and LM Studio. Normal inference sends text to the selected endpoint; the provider-specific behavior and limitations are in [PROVIDERS.md](PROVIDERS.md). No live Provider request was made during this review.

The Gemini request builder places its API key in the request URL query. Other API-key flows use the configured auth header convention (Bearer or `x-api-key`). This document records the current implementation; no claim is made about Provider-side logging or URL retention.

## Local diagnostics and logs

The diagnostic schema has enum/status fields, timestamps, app and device metadata, scan counts, duration, and bounded events. Accessibility diagnostics may inspect text nodes to calculate counts, but the persisted schema has no field for the text itself, clipboard text, prompts, credentials, or request/response bodies. Reports can include package/app identity metadata and are not necessarily anonymous. The accessibility diagnostic traversal counts text nodes and characters without returning their contents. Debug logs contain report IDs and diagnostic enums; Provider failure logs contain status/error category.

Manual reports copied to the clipboard or exported through Android's document picker can leave app-private storage. The user controls those copies and their later deletion.

## Deletion and retention facts

- Diagnostic storage is bounded to 10 reports and 2 MiB; the in-app Clear action deletes the local diagnostic file.
- Provider API credentials have explicit store/clear lifecycle code and are stored encrypted at rest.
- This review did not establish a comprehensive retention period for every non-secret setting/action record, nor did it verify OS/OEM behavior for all backup and restore implementations.
- Provider-side processing, retention, deletion, training, region, and subprocessors depend on the selected Provider and account; code cannot establish those terms.
