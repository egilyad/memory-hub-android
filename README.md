# Memory Hub

A local-first Android application for capturing visible ChatGPT messages, storing them on-device, browsing and searching saved entries, and exporting them to Markdown.

## Current status

The Android test build now includes an initial accessibility-based speaker classifier. In a live test on the developer's device, newly captured messages were observed with both `user` and `assistant` roles.

This is an early prototype: role detection uses the current ChatGPT Android accessibility-tree structure and layout heuristics. It is not a universal or guaranteed classifier. When evidence is insufficient, the implementation can label a candidate as `unknown`.

### Current features

- Android Accessibility Service scoped to the ChatGPT package.
- Candidate extraction from the active ChatGPT accessibility window.
- Initial `user` / `assistant` / `unknown` role classification using node structure and screen geometry.
- Stability checks before saving a snapshot.
- Editable and password fields are excluded from text collection.
- Local JSONL storage with SHA-256-based duplicate suppression and schema version 2 records.
- Local backup and previous-backup files.
- Search and browse captured entries.
- Export an individual entry or the full local history to Markdown.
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

Captured text is stored locally in the app's private storage. The Accessibility Service is configured for the ChatGPT Android package and checks that ChatGPT is the active window before saving. These checks reduce accidental capture from other apps but are not an absolute privacy guarantee.

No cloud synchronization is implemented. Personal captured conversations and app-private data must never be committed to this repository.

## Roadmap

1. Continue validating role classification against different ChatGPT message layouts.
2. Improve message-boundary detection and updates to an existing message while its text changes.
3. Review duplicate suppression so intentionally repeated messages are not lost.
4. Introduce conversation IDs and ordered message records.
5. Add a conversation view and per-conversation Markdown export.
6. Design optional, secure GitHub/archive synchronization as a separate feature, disabled by default.
7. Preserve compatibility with existing JSONL records during future migrations.

## Important limitations

- The classifier depends on the ChatGPT Android accessibility UI and may need adjustment when that UI changes.
- A successful live test of `user` and `assistant` labels does not prove correct classification for every message or layout.
- `unknown` is preferable to guessing when the available accessibility evidence is ambiguous.
- The current storage model is still based on captured message fragments; complete conversation boundaries and conversation IDs are not implemented.
- Duplicate suppression currently uses a bounded set of role-and-text hashes. Identical repeated text may therefore be suppressed.
- This repository contains source code only; never add personal captured conversations or app-private data.
