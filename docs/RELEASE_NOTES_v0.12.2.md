# Release Notes — v0.12.2

## Summary

Rp-app **v0.12.2** is a security, E2E (`enc1`), and resilience hardening release following the full 4R audit and Judgment Day dual review.

## Component minimums

| Component | Minimum | Where it is published |
| --- | --- | --- |
| Rp-relay | **v0.12.1** (tag `v0.12.1`, commit `a9cf244`) | GitHub release / GHCR |
| Rp-plugin (Pi) | **v0.8.1** (tag `v0.8.1`, commit `65ca4c7`) | GitHub release |

## What's improved since v0.12.1

- **End-to-end sealed prompt answers (`enc1`)**: Free-text `prompt.answer` payloads (`Answer.text` and `QuestionAnswer.text`) are now sealed fail-closed with canonical AAD `("prompt.answer", promptId)` across WebSocket, HTTP, Android RemoteInput notifications, `AnswerWorker`, and iOS `SharedAppController`, matching `Rp-plugin v0.8.1`.
- **Cold-start E2E negotiation & HTTP `openPrompts` resolution**: Cold-start connections reliably advertise `caps: ["enc1"]`, and `RelayHttpClient.openPrompts()` resolves sealed envelopes through `ContentCodec.resolve(...)`.
- **Redacted prompt safety**: Rejects spoofed `redacted: true` prompts carrying active payload fields and suppresses interactive approval controls in `PromptContent` whenever `prompt.redacted == true`.
- **Preview URL & DirectPush hardening**: `resolvePreviewUrl()` validates `rawUrl`'s own path before opening local dev-server previews, paired with `DirectPushService` lifecycle and iOS/KMP parity fixes.

## Install / upgrade

- Download `rp-v0.12.2-direct.apk` from this release and install over your existing build (`versionCode` increments automatically from commit count).
- Upgrading preserves your paired session, URL, and encrypted keys.
