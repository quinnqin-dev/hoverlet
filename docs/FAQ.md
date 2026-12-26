# Frequently asked questions

## What does Hoverlet do?

Hoverlet provides a floating Android assistant for editing text, drafting replies, translation, grammar actions, and custom actions. It uses Android accessibility data to identify the current editor and, for selected actions, relevant text context.

## Does Hoverlet send messages automatically?

No. A user must run an AI action to send its relevant text to a configured Provider. Generated output is inserted only after the user chooses Use and the editor-target checks pass. Copy is a separate user action.

## Which AI service does Hoverlet use?

The user selects and configures a Provider. Hoverlet does not assume a Hoverlet-hosted AI server. The app contains source-implemented paths for several Providers, but no live Provider call was made for this release audit. Availability depends on the Provider, account, model, endpoint, and credentials. See [Provider implementation status](PROVIDERS.md).

## Can I use a local model?

The source includes loopback defaults for Ollama and LM Studio. A reachable local service and model still need to be configured and tested on the user's device/network.

## Why does the app need Accessibility access?

The service reads accessible windows and editor nodes locally to find the current input, target a reply or selection, and validate writeback. Opening the floating menu can locally inspect the current editor text. Text is sent to a Provider only when the user runs an AI action. See [Permissions](PERMISSIONS.md) and [Data flow](DATA_FLOW.md).

## Does Hoverlet read my clipboard?

The app checks clipboard metadata first. Clipboard text is read only after the user confirms the clipboard action. The confirmation warns that clipboard contents can include passwords or private data. Copying a generated result is also an explicit action.

## Where are Provider credentials stored?

API credentials are encrypted with AES-GCM and keys held in Android Keystore. The app excludes the secret store from configured backup and device-transfer rules. Diagnostic reports do not contain credential or chat text.

## What Android version is required?

The current build sets `minSdk` to 31 (Android 12). Device and OEM-specific accessibility behavior still requires real-device testing.

## How do I build and test from source?

Use JDK 25 and an Android SDK that includes API 37. Build with `./gradlew :app:assembleDebug`; run the local unit suite with `./gradlew :app:testDebugUnitTest`.

## Where is the privacy policy?

A local source-based draft is in [PRIVACY.md](../PRIVACY.md), but it is not published or legally approved. The About screen's placeholder privacy link is still not wired to a verified URL. The policy lists the project’s privacy contact and explains how to reach your provider about data it receives.

## Is `1.0.0` published?

No. The local first-release configuration uses `versionName` 1.0.0 and `versionCode` 1. No tag, APK upload, or GitHub Release has been created.
