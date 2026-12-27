# Hoverlet Privacy Policy

**Effective date:** 2026-12-26 (UTC)

Quinn Build operates the Hoverlet Android app and the Hoverlet website. For privacy questions or requests, email [hello.quinnbuild@gmail.com](mailto:hello.quinnbuild@gmail.com).

## Accessibility and AI actions

Hoverlet uses Android’s Accessibility service to find editors and selections and prepare actions. When you open the menu or prepare an action, Hoverlet can inspect accessible screen and editor text on your device. Preparing an action does not by itself send that text to an AI provider. Hoverlet keeps captured text and AI results in memory for the current interaction and does not keep a transcript history.

When you run an AI action, Hoverlet sends the text used for the action and the action instructions directly to the provider endpoint you select. The text can include selected text, text from a screen region, text in an editor, or nearby chat messages used to generate a reply. Hoverlet checks clipboard availability and reads up to 6,000 characters of clipboard text only when you choose the clipboard action and confirm.

You decide whether to use or copy a result. When you choose Use, Hoverlet checks the target before inserting text. When you choose Copy, Hoverlet puts the result on the system clipboard. Hoverlet does not automatically send messages.

## AI providers

You can choose a built-in provider, configure a custom endpoint, or use a supported local endpoint. AI requests go to the selected endpoint without passing through a Hoverlet-operated AI server. A provider or gateway may route the request to another service. Processing, storage, model training, and deletion depend on the provider, endpoint, and account settings. Review the provider’s terms before sending sensitive or confidential text. Saving a changed, complete provider configuration can send a connection test containing fixed sample text and no chat, editor, or clipboard content.

In version 1.0.0, OpenAI connections use an API key. ChatGPT subscription sign-in is not available.

## Data stored on your device

- **Settings and credentials.** Hoverlet stores settings and custom actions on your device. It encrypts saved API keys using Android Keystore-backed keys in app-private storage and uses them when needed to authenticate requests. To remove Hoverlet’s stored settings, custom actions, diagnostic reports, and credentials from the device, clear its local app data in Android settings. This does not delete data held by your provider.
- **Diagnostics.** Hoverlet keeps up to 10 diagnostic reports, with a total limit of 2 MiB. Reports may include app and package information, device model, language, timing, and operational counters. Reports do not contain chat or clipboard text, prompts, provider credentials, or request and response bodies. You can clear the reports in Hoverlet or choose to copy or export them. Clearing reports in Hoverlet does not delete copies you previously exported or shared.
- **Backups.** Hoverlet configures Android backup and device-transfer rules to exclude its saved settings store, credential store, and diagnostic reports. Android and device manufacturers govern how those rules are applied.

## Website and support

The Hoverlet website is hosted on GitHub Pages and uses Cloudflare Web Analytics to measure website visits. Cloudflare Web Analytics does not use cookies or browser fingerprinting to identify individual visitors. GitHub and Cloudflare process technical information associated with requests to provide hosting and analytics; this policy does not claim that no visit data is collected. Their handling of that information is governed by their respective privacy statements: [GitHub General Privacy Statement](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement) and [Cloudflare Privacy Policy](https://www.cloudflare.com/privacypolicy/). The website does not include an AI input.

If you contact Quinn Build, the email address and information you send are used to respond and handle your request. Please omit credentials, sensitive chat content, or unrelated personal information from support messages.

## Your choices

You can disable Hoverlet’s Accessibility service in Android settings, change your provider configuration, remove local diagnostic reports, or clear the app’s local data. For information already sent to a provider, use that provider’s privacy controls or contact the provider directly. For information you have shared with Quinn Build, email the privacy contact to ask about access, correction, or deletion, subject to applicable law.

We will post updates to this policy on the Hoverlet website and identify when the updated policy takes effect.
