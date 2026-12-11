# Release Notes — v0.12.0

## Summary

Rp-app **v0.12.0** cierra de punta a punta el **Modo Directo + cifrado E2E (`enc1`) fail-closed**, agrega soporte nativo para **Android Auto (`MessagingStyle`)**, suma el **Control Plane de Gentle Shell Desktop + navegador de memoria Engram**, progreso **OSC 7501**, y mejoras de UX en diffs, voz y multitarea.

## Component minimums

| Component | Minimum | Where it is published |
| --- | --- | --- |
| Rp-relay | **v0.12.0** (tag `v0.12.0`, commit `61615b1`) | GitHub release / GHCR |
| Rp-plugin (Pi) | **v0.8.0** (tag `v0.8.0`, commit `1fc1476`) | GitHub release |

Neither `@j3pf/rp-relay` nor `@j3pf/pi-rp` is published on npm; releases are distributed via GitHub Releases / GHCR and pinned by tag.

## What's new since v0.11.0

### Direct Mode & Bidirectional E2E (`enc1`) — Fail-Closed
- **Device `pubkey` sent on pairing**: Android (`SessionRepository`) and iOS (`SecretStoreIos` / `SharedAppController`) now transmit `PairDeviceRequest.pubkey`, enabling live E2E sealing immediately after scanning `/rp serve` QR v2.
- **Fail-closed outbound sealing (closes G4)**: `E2eContent.sealForAgentChecked` separates legitimate v1 peers (`Clear`) from pinned/`enc1` peers with missing keys or fingerprint mismatch (`Refused`), preventing silent plaintext downgrade across `ChatRepository`, `SharedAppController`, and `PromptActionReceiver`.
- **Canonical `"prompt.open"` AAD & `APP_WELCOME` unsealing**: fixes decryption of sealed prompts/questionnaires (`questions[].{question,header,options[].label}`) and open prompts received inside `app.welcome`.
- **Background DirectPush & cold-start FCM**: forces `hasAlternatePushChannel = false` in Direct Mode, reconnects `DirectPushService` cleanly on in-place re-pair (ignoring stale `4001`), re-announces `caps: ["enc1"]` after cold boot, and opens cold-start sealed FCM pushes via persisted `MachineKeyCache` (`rp_machine_pubkeys`) + `/v1/machines` fallback.
- **Direct Mode Settings & expired quick-tunnel UX**: shows **Modo Directo** badge, pinned fingerprint, live E2E unseal warning, one-tap **"Actualizar URL" / "Re-emparejar"** without logging out, and expired `*.trycloudflare.com` tunnel alerts across notifications, Settings, Agents, and Chat (Android & iOS).
- **LAN Direct Mode support**: strict RFC1918 IPv4 allowlist (`PrivateLanHost.kt`) in Android debug builds and iOS (`NSAllowsLocalNetworking`), while release Android preserves `cleartextTrafficPermitted="false"` strictly.

### Android Auto (`MessagingStyle` — Option A)
- Declares `automotive_app_desc.xml` (`<uses name="notification" />`) and formats settled/replyable prompt notifications with `NotificationCompat.MessagingStyle`, speech-sanitized bodies (`sanitizeForSpeech`), `SEMANTIC_ACTION_REPLY` (preserving strict `setAuthenticationRequired(true)` for use with Android Extend Unlock), and invisible `SEMANTIC_ACTION_MARK_AS_READ` (pruning orphan summaries locally).
- **Debug/sideload note**: Enable Android Auto Developer settings → **Unknown sources**, and pair car Bluetooth with **Extend Unlock** for hands-free replies while driving.

### Gentle Shell Desktop, Engram, OSC 7501 & UX Polish
- **Gentle Shell Desktop & Engram**: `MemoryBrowserSheet`, biometric-gated `GentleControlSheet`, interactive `gentle_ui` (`checklist` / `form`), `gentle-shell-server` support, and `gsd` workspaces.
- **OSC 7501 progress**: real 0–100% progress bars on `AgentCard`, 2×2 `AgentGalleryTile`, and Android 16 `ProgressStyle` Live Updates.
- **Productivity & stability**: Diff hunk-by-hunk `"Comentar"`, `.rp-worktrees/` badges/cleanup, editable *Thought-to-Prompt* voice draft buffer, local pinned agents, `PromptSnippetsSheet`, and `RpModalBottomSheet` fixing the Material 3 `1.4.0` drag bounce loop.

## Known limits

- **iOS Notification Service Extension**: sealed push payloads inside iOS `ServiceExtension.swift` remain pending; in-app E2E chat, prompts, and pairing work on iOS (`compileIosMainKotlinMetadata` verified).
- **Release Android LAN mode**: release APKs keep `cleartextTrafficPermitted="false"`, so `--tunnel lan` on release Android requires `--tls-cert`/`--tls-key` (or use `--tunnel tailscale-serve` / `--tunnel cloudflare-named`).

## Install / upgrade

- Download `rp-v0.12.0-direct.apk` from this release and install over your existing build (`versionCode` is derived from git commit count).
- Upgrading preserves your paired session, URL, and encrypted keys.
