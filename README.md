# Memory Hub

A local-first Android application for capturing visible ChatGPT content, keeping it on-device, searching saved fragments, and exporting individual entries or the full local history to Markdown.

## Current status

This is an early, device-tested prototype. The current capture implementation stores a snapshot of visible ChatGPT accessibility text as a fragment. It does **not yet** reliably identify message roles or group fragments into complete conversations.

### Current features
- Android Accessibility Service scoped to the ChatGPT package.
- Local JSONL storage with SHA-256 deduplication.
- Local backup and previous-backup files.
- Search and browse captured fragments.
- Export a single fragment to Markdown.
- Export the full local history to Markdown.
- Light, warm-toned Jetpack Compose interface.

## Project setup

- Android application module: `:app`
- Kotlin + Jetpack Compose
- Gradle Kotlin DSL
- Application ID currently used for testing: `com.memoryhub.capture.test`
- Namespace: `com.memoryhub.capture`

Open the project in Android Studio or another Android Gradle environment. Build the debug variant with the Gradle task `:app:assembleDebug`.

The original signing material is intentionally excluded. Do not commit `release.keystore`, `release.properties`, passwords, local capture files, backups, or generated build output.

## Privacy and permissions

Captured text is stored locally in the app's private storage. The Accessibility Service is currently configured for the ChatGPT Android package. Review the service behavior and Android permissions before using or modifying it.

No cloud synchronization is implemented.

## Roadmap

1. Improve accessibility-node parsing.
2. Distinguish user and assistant messages only when the UI structure provides reliable evidence.
3. Introduce conversation IDs and ordered message records.
4. Add a conversation view and per-conversation Markdown export.
5. Preserve compatibility with existing fragment records during migration.

## Important limitations

- Existing fragments are not guaranteed to represent full conversations.
- The current role field is a provisional value and should not be treated as verified speaker attribution.
- This repository contains source code only; never add personal captured conversations or app-private data.
