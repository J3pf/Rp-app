# Release Notes — v0.12.1

## Summary

Rp-app **v0.12.1** is a focused polish release improving **Android Auto and Android `MessagingStyle` notifications** introduced in `v0.12.0`.

## Component minimums

| Component | Minimum | Where it is published |
| --- | --- | --- |
| Rp-relay | **v0.12.0** (tag `v0.12.0`, commit `61615b1`) | GitHub release / GHCR |
| Rp-plugin (Pi) | **v0.8.0** (tag `v0.8.0`, commit `1fc1476`) | GitHub release |

## What's improved since v0.12.0

- **Project monogram avatars on notifications**: `MessagingStyle` notifications now render a crisp circular avatar with 2-letter project initials (e.g., `CF`, `HA`, `RP`) on a deterministic palette instead of Android/One UI's generic blank profile silhouette.
- **Cleaner notification titles**: The project/agent label is now the bold sender name and the PC name moves discreetly to `subText`, preventing host names from truncating agent titles on phones and avoiding repeated PC names in Android Auto speech.
- **Natural paragraph/heading pauses in speech previews**: `sanitizeForSpeech` now inserts sentence boundaries between unpunctuated lines and Markdown headings so notification summaries and Android Auto / TTS playback pause naturally.

## Install / upgrade

- Download `rp-v0.12.1-direct.apk` from this release and install over your existing build (`versionCode` increments automatically from commit count).
- Upgrading preserves your paired session, URL, and encrypted keys.
