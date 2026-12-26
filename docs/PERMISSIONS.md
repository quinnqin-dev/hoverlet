# Android permissions and user-controlled access

Review date: 2026-12-26
This is a source-based implementation inventory, not a legal privacy policy.

| Manifest capability | Why the app declares it | User-visible behavior and limits |
|---|---|---|
| `INTERNET` | Send AI actions to the selected Provider/service endpoint | Normal Provider inference is initiated by a user action. Saving a changed complete Provider configuration can also trigger a fixed connection-check request without user text. The endpoint can be a built-in service, a user-configured HTTPS endpoint, or local Ollama/LM Studio. Provider-side retention and processing depend on that service. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Support a user-requested exemption for more reliable background operation | The app presents this as recommended, not required. The user decides whether to change the system setting. |
| Accessibility service binding | Android binds the exported service only with `android.permission.BIND_ACCESSIBILITY_SERVICE` | The user must enable Hoverlet in Android Accessibility settings. The service can retrieve window content, report view IDs, inspect interactive windows, include non-important views, and request filtered key events as configured in `accessibility_service_config.xml`. It handles window/content/text/focus/click events and uses the accessibility tree locally. Capture can occur while opening or preparing an action; reply actions can inspect nearby accessible chat text. Captured content is held in memory for the current operation. Local inspection alone does not send a Provider request; action source text and instructions are sent when the user runs an AI action. |
| Package visibility query | Discover launcher activities for app display-name/version metadata | The manifest uses a narrow launcher-activity query and does not request `QUERY_ALL_PACKAGES`. |

Hoverlet uses an Accessibility Overlay; it does not declare `SYSTEM_ALERT_WINDOW`. The UI explains that the separate “Display over other apps” permission is not required.

## Text, output, and clipboard controls

- Generated text is not automatically sent as a message. The user chooses Use to insert output into the validated current editor or Copy to put it on the clipboard.
- Clipboard availability is checked from clip metadata before consent. Clipboard text is read only after the user confirms the clipboard action; the confirmation warns that clipboard content may include passwords or private data. Clipboard context is not used to overwrite editor text.
- Reply, region-selection, and custom actions can include accessible text in the request when the user runs the corresponding action. The selected Provider endpoint receives the request.
- API keys are encrypted with AES-GCM and Android Keystore-backed keys. The credentials/settings/diagnostics paths are excluded from configured backup and device transfer rules.

## Review limitations

A source review cannot confirm Provider privacy terms, whether the user's account authorizes a given Provider mode, exact retention/deletion behavior outside Hoverlet, or identical backup behavior across all Android/OEM versions. The About screen includes a Privacy Policy label but its placeholder link/content is not a verified policy.
