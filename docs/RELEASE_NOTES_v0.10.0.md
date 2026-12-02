# Release Notes — v0.10.0

## Summary

Rp-app **v0.10.0** brings Superlogical Rex backend support, a persisted List ↔ 2×2 dark mini-terminal Gallery view, an in-chat 2×2 Multitask Switcher, adaptive master-detail split layout for tablets/foldables, WhatsApp/VS Code-style search match highlighting with `1/N` prev/next navigation, quick `/term` key bar, live dev-server port chips, and verified PC-to-mobile file export alongside `Rp-relay` **v0.9.0** and `Rp-plugin` **v0.6.0**.

## Component minimums

| Component | Minimum | Where it is published |
| --- | --- | --- |
| Rp-relay | **0.8.0** (tag `v0.8.0`, recommended **0.9.0**) | GitHub release |
| Rp-plugin (Pi) | **0.4.0** (tag `v0.4.0`, recommended **0.6.0**) | GitHub release |

Neither package exists on npm: `@j3pf/rp-relay` and `@j3pf/pi-rp` both return 404. The minimums are **GitHub release versions**, never registry versions.

## What's new since v0.9.7

- **List ↔ Gallery 2×2 View & UI Polish**:
  - Toggle between the classic List and a 2×2 Rex-style dark mini-terminal Gallery (`agents_view_mode`, persisted across restarts) with inline Markdown previews, project-first footers with launcher glyphs, smoother `4.2s` neon border orbits, slimmer control deck chrome, and a collapsible `QuotaDynamicIsland`.
  - Inline open-prompt alerts on `AgentCard` jump directly to `PromptSheet`.
- **In-Chat Multitask Switcher & Quick `/term` Key Bar**:
  - Switch between active sessions directly from chat using the 2×2 `MultitaskSwitcherOverlay` (with persisted grouping preference) and send common terminal control keys via the collapsible `/term` key bar in `ChatComposer`.
- **Search Highlighting & Match Navigation**:
  - Chat search highlights matching terms across the full thread, tracks the active match (`1/N`), and auto-scrolls with `↑`/`↓` arrows. Agents search highlights matches across both List and Gallery cards.
- **Adaptive Master-Detail Layout**:
  - Tablets, foldables, and landscape wide screens render a split-pane agents + chat layout with a `NavigationRail`.
- **Superlogical Rex, Dev Server Ports & PC-to-Mobile File Export**:
  - Launch and monitor `rex` sessions alongside `herdr`/`tmux`, view and open live `devPorts` chips in chat, and export/download files directly from `DiffSheet` or `ChatTopBar` with SHA-256 verification.

## Install / upgrade

- Download `rp-v0.10.0-direct.apk` from this release and sideload it over the installed build; it upgrades in place (`versionCode` is derived from the commit count, so it always increases).
- Upgrading does not touch your pairing: the machine token, relay URL, and encrypted session keys stay in place.
