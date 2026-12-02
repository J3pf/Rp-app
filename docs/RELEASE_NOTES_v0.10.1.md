# Release Notes — v0.10.1

## Summary

Rp-app **v0.10.1** introduces **tail-first chat history pagination** (fast initial load of only the latest messages + on-demand `"Cargando mensajes antiguos…"` when scrolling up) and a live debounced **`"Sincronizando mensajes…"`** indicator when reopening or reconnecting cached chats, paired with `Rp-relay` **v0.9.1**.

## Component minimums

| Component | Minimum | Where it is published |
| --- | --- | --- |
| Rp-relay | **0.8.0** (tag `v0.8.0`, recommended **0.9.1**) | GitHub release |
| Rp-plugin (Pi) | **0.4.0** (tag `v0.4.0`, recommended **0.6.0**) | GitHub release |

Neither package exists on npm: `@j3pf/rp-relay` and `@j3pf/pi-rp` both return 404. The minimums are **GitHub release versions**, never registry versions.

## What's new since v0.10.0

- **Tail-First History Loading & Scroll-Up Pagination**:
  - Opening or resuming a chat now fetches only the latest tail window (`limit = 50`, ~180 KB relay cap) and loads a fast Room window (`200` records) so the newest messages appear much faster on mobile networks.
  - Scrolling up automatically shows `"Cargando mensajes antiguos…"` and fetches older pages (`agent.history.older` → `agent.history.page`) without losing your scroll position or inflating unread badges, with seamless fallback on older relays.
  - Pagination cursors survive chat reopens and app restarts via zero-migration Room metadata (`RecordKind.PAGINATION`), and truncated gap resumes clean stale pre-gap Room rows cleanly.
- **Live `"Sincronizando mensajes…"` Indicator**:
  - Cached chats now show a subtle floating `"Sincronizando mensajes…"` capsule (with a 220 ms anti-flicker delay) across Android and iOS/KMP while waiting for fresh history after opening or reconnecting.

## Install / upgrade

- Download `rp-v0.10.1-direct.apk` from this release and sideload it over the installed build; it upgrades in place (`versionCode` is derived from the commit count, so it always increases).
- Upgrading does not touch your pairing: the machine token, relay URL, and encrypted session keys stay in place.
