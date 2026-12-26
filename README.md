# Hoverlet

Hoverlet is an Android floating assistant for polishing text, drafting chat replies, translating input, and running user-defined actions. AI requests use a provider configured by the user in the app.

GitHub: [quinnqin-dev/hoverlet](https://github.com/quinnqin-dev/hoverlet) · Planned website: [quinnqin-dev.github.io/hoverlet/](https://quinnqin-dev.github.io/hoverlet/) · Android application ID: `io.github.quinnqindev.hoverlet`.

## Requirements and setup

- Android 12 (API 31) or later.
- Enable Hoverlet's Accessibility service from Android Settings when prompted. It reads accessible editor and window text locally to identify the target and build context for actions.
- Configure a Provider and its credentials in the app. Hoverlet does not provide its own AI server. Provider entries are not evidence of live compatibility; see [Provider implementation status](docs/PROVIDERS.md).
- Run an AI action explicitly before relevant text is sent to the configured Provider. Generated output is inserted only after choosing Use and passing target checks, or copied after choosing Copy. Hoverlet does not automatically send a chat message.

See [Permissions](docs/PERMISSIONS.md), [Data flow](docs/DATA_FLOW.md), and [FAQ](docs/FAQ.md) for implementation details. The local [privacy notice draft](PRIVACY.md) is not published or legally approved; Provider-side retention and legal terms depend on the configured service.

## Contact

Hoverlet is maintained under Quinn Build, an independent developer brand. For project, privacy, or contribution questions, contact [hello.quinnbuild@gmail.com](mailto:hello.quinnbuild@gmail.com). A public privacy-policy URL has not yet been established.

## Build and test

Use JDK 25 and an Android SDK with API 37 installed. From the repository root:

```sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

The repository defines a GitHub Actions workflow for pull requests and pushes to `main`. Workflow run [51832032456](https://github.com/quinnqin-dev/hoverlet/actions/runs/51832032456) completed successfully on commit `027678c`.

## License

Hoverlet client source code is distributed under the MIT License in [LICENSE](LICENSE). Third-party libraries and bundled resources retain their own licenses and notices. See [CONTRIBUTING.md](CONTRIBUTING.md) for contribution terms and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for dependency notices.
