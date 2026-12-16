# Release Notes — v0.13.0

## Summary

Rp-app **v0.13.0** introduces the complete **Dark Precision** design system across the entire app, a new **2D Project Map** in Mesh for standalone AGY / Claude Code / Codex sessions, an in-app `file://` Markdown & code viewer, prioritized healthy quota strips, and chat/notification reliability fixes.

## Component minimums

| Component | Minimum | Where it is published |
| --- | --- | --- |
| Rp-relay | **v0.12.1** (tag `v0.12.1`, commit `a9cf244`) | GitHub release / GHCR |
| Rp-plugin (Pi) | **v0.9.0** (tag `v0.9.0`, commit `7b1d5fa`) | GitHub release |

*(Note: neither `@j3pf/rp-relay` nor `@j3pf/pi-rp` is published on npm; install/update from GitHub Releases or GHCR.)*

## What's new since v0.12.2

- **Dark Precision design system (full app)**:
  - Bundled **Plus Jakarta Sans** & **JetBrains Mono** typography across KMP, Android, and R8 release builds.
  - Obsidian surfaces (`#0A0C10`), top-specular 1dp hairline cards, ambient status glows, living `> ●` RemotePi brand header, and `PathMeasure` 360° perimeter orbits on active/recently completed agent cards (auto-retiring stale `DONE` orbits after 10 minutes to save GPU/battery).
  - Unified Dark Precision styling across Home, Chat (composer capsule, status-tinted TopBar, sapphire links, non-clipping bottom scroll fade), New Agent, Pending, Archived, Settings + all sub-screens, Onboarding, and every bottom sheet/overlay.
- **2D Project Map in Mesh (`Red`)**: Automatically groups standalone solo sessions (such as Antigravity/AGY) by project in a responsive 2D grid ordered by live activity, hiding redundant single-machine / empty-group chrome while preserving the full org-chart graph whenever Pi multi-agent groups or edges are present.
- **In-app `file://` Markdown & code viewer**: Tapping underlined `file://` links inside chat opens Markdown and source files directly in-app with syntax-friendly code formatting.
- **Prioritized healthy quotas**: Quota strips and micro-dots now surface healthy providers with active windows (e.g. `Antigravity (agy CLI)`) ahead of errored/expired entries.
- **Chat & push reliability**: Dispatches outgoing messages synchronously before navigating away from chat, and serializes foreground notification slot updates with settled-burst cooldown.

## Install / upgrade

- Download `rp-v0.13.0-direct.apk` from this release and install over your existing build (`versionCode` increments automatically from commit count).
- Upgrading preserves your paired session, URL, and encrypted keys.
