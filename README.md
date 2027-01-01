# Memory Hub

A local-first Android application for capturing visible ChatGPT messages, storing them on-device, browsing and searching saved entries, and exporting them to Markdown.

## Current status

The current test implementation captures visible ChatGPT messages through an Android Accessibility Service and stores them locally as JSONL records. A live device test observed both `user` and `assistant` roles.

This remains an experimental prototype. Role detection and message matching depend on the ChatGPT Android accessibility tree and screen layout; they are not guaranteed identifiers supplied by ChatGPT.

## Current features

- Accessibility capture scoped to the ChatGPT Android package.
- Active-window checks to avoid saving content while another app is foregrounded.
- Initial `user` / `assistant` / `unknown` role classification using accessibility-node structure and screen geometry.
- Debounce and stability checks before saving.
- Exclusion of editable and password fields.
- Local JSONL records with SHA-256 hashes and `schemaVersion: 3`.
- Logical message identity through `messageKey`, with successive text changes stored as numbered revisions.
- Persistent active-message tracking to associate visible updates with an existing logical message.
- Backward compatibility: older records without `messageKey` remain separate entries.
- Library groups revisions into one logical message and displays its latest text.
- Detailed message view shows the saved revision history.
- Search across the latest text and role.
- Markdown export of the latest logical-message history and separate export of a message's revisions.
- Local primary and previous backup files with restoration on service startup.
- Light, warm-toned Jetpack Compose interface.

## Device validation and known issues

The test application has been built and run on the developer's Android device. A live capture test observed messages classified as both `user` and `assistant`, and the library loaded existing records.

A later live test exposed an important remaining issue: some ChatGPT interface controls or accessibility labels (for example, dictation or send-message labels) can still appear as captured text. The classifier and UI-label filtering therefore need more validation before this should be treated as a reliable conversation archive.

The current implementation uses temporary message keys and heuristic matching based on role, text similarity, and screen geometry. It can still split one message into multiple logical messages or incorrectly associate two nearby messages. Android does not expose a guaranteed permanent ChatGPT message ID through this accessibility flow.

## Project setup

- Android application module: `:app`
- Kotlin + Jetpack Compose
- Gradle Kotlin DSL
- Test application ID: `com.memoryhub.capture.test`
- Namespace: `com.memoryhub.capture`

Open the project in Android Studio or another Android Gradle environment. Build the debug variant with `:app:assembleDebug`.

Signing material is intentionally excluded. Never commit `release.keystore`, `release.properties`, passwords, local capture files, backups, exported conversations, or generated build output.

## Privacy and synchronization

Captured text is stored in the app's private local storage. The service is scoped to the ChatGPT Android package and checks the active window before saving. These safeguards reduce accidental capture from other apps but are not an absolute privacy guarantee.

No cloud synchronization is implemented. Personal captured conversations, JSONL archives, backups, and app-private data must never be committed to this repository.

## Roadmap

1. Improve filtering of ChatGPT interface controls and non-message accessibility labels.
2. Validate role classification against more ChatGPT layouts and languages.
3. Improve message-boundary detection and conservative revision matching.
4. Introduce conversation IDs and ordered conversation records.
5. Add conversation-level browsing and Markdown export.
6. Design optional secure archive synchronization as a separate feature, disabled by default.
7. Preserve compatibility with existing JSONL records during future schema changes.
