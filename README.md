# Rp-app

Kotlin Multiplatform + Compose Multiplatform (KMP/CMP) mobile client for **Android and iOS** (phones, tablets, foldables, and iPads) to monitor and control [Pi](https://github.com/earendil-works/pi) and bridged coding agents (Antigravity, Claude Code, Codex, OpenCode, and shell sessions) via a central **RP** relay or zero-infrastructure **Direct Mode** (`/rp serve`).

> **Release**: **`v0.16.1`** · Recommended siblings (GitHub Releases; neither package is published on npm): [`Rp-relay` `v0.15.0`](https://github.com/J3pf/Rp-relay) · [`Rp-plugin` `v0.12.0`](https://github.com/J3pf/Rp-plugin).

## Documentation

| Document | Contents |
|---|---|
| [docs/INSTALACION.md](docs/INSTALACION.md) | Android & iOS installation, relay/direct pairing, and troubleshooting |
| [docs/PLAN-APP.md](docs/PLAN-APP.md) | App design and implementation plan |
| [docs/MESH.md](docs/MESH.md) | Agent Mesh layout engine, motion legend, and name-resolution rules |
| [docs/QA.md](docs/QA.md) | Manual E2E test plan (notifications, offline retries, Agent Mesh) |
| [docs/RESILIENCIA.md](docs/RESILIENCIA.md) | Resilience and Google-free push architecture |
| [docs/COMPATIBILIDAD.md](docs/COMPATIBILIDAD.md) | Compatibility matrix (`herdr`, `rex`, `gentle-ai`, `gentle-shell`/`gentle-pi`) |
| [docs/ARQUITECTURA.md](docs/ARQUITECTURA.md) | Global architecture overview (canonical copy in `Rp-relay`) |
| [`Rp-relay/docs/PROTOCOLO.md`](https://github.com/J3pf/Rp-relay/blob/main/docs/PROTOCOLO.md) | Wire protocol v1 contract |
| [`Rp-relay/docs/PROTOCOLO-V2.md`](https://github.com/J3pf/Rp-relay/blob/main/docs/PROTOCOLO-V2.md) | Protocol v2 `enc1` E2E sealing & Direct Mode QR contract |

## Key Features

### Direct Mode & E2E Encryption (`enc1`)
- **Zero-infrastructure pairing (`/rp serve`)**: Run `/rp serve` in Pi to spin up an embedded relay behind an automatic tunnel (Cloudflare Quick Tunnel, named tunnel, Tailscale Funnel/Serve, or LAN) and scan the terminal QR code—no DNS, open ports, Docker, or systemd required. Relay mode continues to work alongside Direct Mode, and v1 QR codes remain supported.
- **Pinned identity & fail-closed `enc1` sealing**: Direct Mode QRs use `rp://pair?u=…&c=…&k=direct&f=<fingerprint>` (invalid or unknown `k` kinds are rejected rather than downgraded). Both Android and iOS register their ECDH P-256 device `pubkey` during pairing (`PairDeviceRequest.pubkey`). Prompt titles, messages, `questions[]`, option labels, previews, streaming text, `APP_WELCOME.openPrompts[]`, and push bodies are sealed with **ECDH P-256 + HKDF-SHA256 + AES-256-GCM** (`enc1`, binding `PROMPT_OPENED` and `openPrompts[]` to canonical `"prompt.open"` AAD). Outbound sends fail closed (`SealResult.Refused` on `MISSING_KEY` / `FINGERPRINT_MISMATCH`), and `E2eContent`/`E2eContentHub` synchronize via `RelayLock` with stale-codec guards and full reset on `pair()`/`logout()`.
- **Direct Mode UX & expired tunnel recovery**: Settings displays a `Modo Directo` badge, pinned E2E fingerprint, live `unsealFailuresFlow` warning, and one-tap `"Actualizar URL"` / `"Re-emparejar"` without logging out. When a `*.trycloudflare.com` tunnel fails >=3 consecutive reconnects, `DirectTunnelHint` surfaces an expired-tunnel banner across `DirectPushService`, Settings, Agents, Android `ChatScreen`, and iOS `SharedChatScreen`.
- **Reliable Direct & LAN transport**: In Direct Mode (`isDirect == true`), `DirectPushService` stays active (`hasAlternatePushChannel = false`), restarts its socket cleanly on in-place re-pair while ignoring stale `4001` closures, and re-announces `caps: ["enc1"]` on cold boot. Cold-start sealed FCM pushes resolve machine keys from persisted `MachineKeyCache` (`rp_machine_pubkeys`, cleared on logout) with a `/v1/machines` fallback. LAN Direct Mode allows strict RFC1918 private IPv4 literals (`PrivateLanHost.kt`) in Android debug builds and iOS (`NSAllowsLocalNetworking` in `Info.plist`), while Android release builds keep `cleartextTrafficPermitted="false"`.
- **Current platform note**: In-app `enc1` encryption/decryption works on both Android and iOS. Android also decrypts sealed Direct Mode push bodies in its notification service; iOS NSE decryption of `enc1` Direct Mode push bodies is still pending (standard relay `{k,n,c}` APNs decryption works on iOS).

### Live Chat, Resilience, Pagination & Media
- **Mobile resilience (`HeldDraft` + Room v5 + Safe Stop)**: Per-agent drafts, queued follow-ups, `DoneUnseen` cursors, and in-flight `HeldDraft` records persist in Room **v5** on Android (`NSUserDefaults` JSON stores on iOS). Failed/rejected sends restore back to the composer (never auto-resending); dropped sends reconcile against post-reconnect `agent.history` snapshots (deferring restore while still pending in `outbox` to prevent duplicate delivery). Stopping an active turn (**Safe Stop**) rescues queued items into the composer instead of silently dispatching them.
- **Tail-first & pre-compaction earlier history**: Opening or resuming a chat fetches only the latest tail window (`limit = 50`) for fast startup, loads older relay pages (`agent.history.older`), and seamlessly pages pre-`/compact` turns via `beforeCursor` (`agent.history.earlier`) with a `150ms` scroll momentum-settle debounce so chat position never jumps.
- **Live thinking auto-fold & sync indicator**: Streaming thoughts stay open while active and auto-fold on completion (preserving manual toggles, with a global `showThinkingByDefault` toggle in Settings); reopened cached chats show a debounced `SyncingBanner`.
- **In-chat search, filters & inline media**: Full-thread search with match highlighting, `1/N` counter, `↑`/`↓` navigation, tool-call filtering, `ImagePreviewCropDialog` free-form crop/rotate, inline thumbnails, and on-demand blob download.
- **Hands-free voice & Thought-to-Prompt**: Text-to-speech playback (`PlatformTtsSpeaker`) with adjustable speech rate, live capture waveform animation, optional auto-send, and an editable *Thought-to-Prompt* voice draft buffer in `HandsFreeControlBar`.
- **Persisted KMP queue, Quick-Switch & Model Picker**: Queue follow-up/steer messages in a persisted tray across Android & iOS with tap-to-edit, biometric-gated `"Enviar ahora"`, and no silent auto-flush under `Auto`/`TYPED` mode; switch models live for Pi and AGY via `ModelPickerSheet` or switch Gentle Shell profiles in one tap via `ProfileQuickSwitchSheet` from `ChatTopBar`.
- **Saved prompt snippets & launcher-aware slash commands**: Insert reusable prompt snippets via `PromptSnippetsSheet` (with downward-clamped `RpModalBottomSheet`), and use `SlashCommandCatalog` tailored for `PI`, `ANTIGRAVITY` (v1.6.4+), `CLAUDE`, `GENTLE_SHELL`, `CODEX`, and `TERMINAL`.
- **Native Generative UI (`gentle_ui`) & Sandboxed HTML (Android & iOS)**: `GentleUiCard` renders all 12 `gentle_ui` surfaces natively with `/gentle-ui:event` dispatch, Compose `Canvas` diagrams (`diagram`, `sequence`, `erd`, `state`), and strict-CSP read-only `SandboxedHtmlPreview` on **both** Android (`WebView`) and iOS (`WKWebView`, JS/network/navigation blocked).

### Host Workspace Control & File Operations
- **PC-to-mobile file export (`host.file_export`)**: Export and download workspace files directly from `DiffSheet` or `ChatTopBar`, verified with SHA-256 (`sha256Hex`) before saving or handing off to the native iOS ShareSheet (`UIActivityViewController`).
- **Remote file browser, Persistent Zoom, Diff commenting & Engram memory (`FileBrowserSheet`, `FileViewerSheet`, `DiffSheet`, `MemoryBrowserSheet`)**: Browse and read repository files (`host.files.list`, `host.file.read`) with persisted `A-`/`A+` text zoom (`fileViewerFontScale`) and fullscreen `file://` raster image preview, query persistent **Engram** observations (`host.memory.query` — available on any online unredacted agent when the PC runs `engram run -d` / `engram serve 7437`) and cite them in chat, and review structured Git diffs (`DiffSheet`) with a hunk-by-hunk `"Comentar"` chip and explicit confirmation before `host.git_discard`.
- **Gentle Control Plane (`GentleControlSheet`), Profiles v2 & `gentle-shell-server` v0.1.39+ (`GentleServerSheet`)**: One-tap header mode badge or menu entry for Gentle Shell sessions: switch permission modes, toggle RDD review mode (`clone`/`global`), browse/search/edit **Profiles v2** by Job (`Orchestrator`/`Explore`/`Build`/`Verify`/`Review`/`Judges`/`All agents`) with `thinkingLevelMap` effort clamping, live diff preview, parked unsaved drafts, and `stale` rebase (`GentleProfileEditorPanel` + `ProfileQuickSwitchSheet`), switch recent sessions, inspect subagent threads, view background jobs, inspect color-coded session diffs, toggle 2-step background subagent policy, and check update status (fail-closed biometric auth). From Agents, `GentleServerSheet` adds `"Deshacer cierre"` (`undo`), expandable wake-free preview cards (`details` + `hold`), per-machine `"Auto-cerrar dormidas"` (`close_asleep`), safe idle restart (`restart_if_idle`), and Private Bots management.
- **Antigravity (`agy` v1.6.4+) Controls, Spawn & Brain Artifacts**: `AgyControlSheet` (effort, thinking, execution mode, rename, conversation compact, Brain artifacts `.md`/image viewer), `AgySpawnOptionsCard` (mode, agent, model, effort, resume conversation, `--add-dir`, opt-in `acp` backend), `"Editar y permitir"` command editor for `bash`/`run_command`, and `swarmRole`/`workflowPhase` badges on `SubagentCard`.
- **Gentle Shell Desktop workspaces & "Continue Last Session"**: `NewAgentContent` surfaces named Gentle Shell Desktop workspaces (`host.dirs.workspaces`), a `"Continuar última sesión"` toggle (`continueLast` → `--continue` / `resume --last`), `piquota` launcher headroom recommendations, and isolated `.rp-worktrees/` git worktrees across `herdr`, **Superlogical Rex** (`rex`), and `tmux`.
- **Live terminal (`LiveTerminalSheet`)**: Stream terminal snapshots (`host.term.snapshot` with ETag `ifNoneMatch` polling), send quick keys (`Ctrl+C`, `Esc`, `Tab`, arrows, `Enter`) and input (`host.term.input`) protected by a 60-second in-memory biometric unlock window (`TermUnlockWindow`), or use the collapsible `/term` quick-key bar in the composer.
- **Dev server ports & localhost preview**: Live `devPorts` chips in chat and multitask cards trigger `host.preview.open` to inspect local dev servers from the phone.
- **Worktree lifecycle & backends**: Spawn agents in isolated `.rp-worktrees/` git worktrees, surface worktree badges and dedicated cleanup UI (`host.worktree.remove`) on `AgentCard`, `ChatTopBar`, and `ChatToolsSheet`, and manage sessions across `herdr`, **Superlogical Rex** (`rex`), and `tmux`.

### Home Triage, Agent Inbox, Gallery & Adaptive Layouts
- **Home Triage ("Te necesitan") & Quick-Send**: Pinned triage banner above collapsible project groups surfacing oldest-first E2E-unsealed open prompts (inline actions protected by `FreshInteractionGuard` & biometrics, `"Más tarde"` defer, auto-advance) plus a **"Con error"** strip with `lastError`, paired with `HomeQuickSendBar` to send directly to any online agent or launch a new session preserving draft text.
- **List ↔ 2×2 Gallery, Collapsible Project Groups, `DoneUnseen`, Subagent Mini-Chips & Multitask Switcher**: Toggle between List view, persisted collapsible **Project Groups** (`agents_group_by_project`), and 2×2 Gallery (`AGENTS_VIEW_GALLERY`); distinguish unread completed turns via real persisted **`DoneUnseen`** (`NeedsYou > Failed > Working > DoneUnseen`) alongside up to 3 active subagent mini-chips directly on `AgentCard`, pin favorite agents, and jump between sessions from chat.
- **Quick filters & launcher badges**: Separated `SessionQuickFilter` chips (`ALL`, `ACTIVE`, `AGY`, `PI`, `CLAUDE`, `CODEX`) alongside external launcher recognition (`opencode`, `gemini`, `copilot`, `gentle-shell-server`), preserving Herdr visual tab order while pinning open prompts first.
- **Adaptive master-detail layout**: Tablets, foldables, and wide landscape viewports render a split-pane Agents + Chat view with a `NavigationRail` (`isMasterDetailWidth`).
- **Agent State Visuals & Telemetry**: Dark Precision state-driven animated borders (`working` cyan comet, `done` 5h emerald breathing glow, `waiting` amber pulse), OSC 7501 / OSC 9;4 progress (`AgentSummary.progress` `0..100`), model/context progress strip, `activeTask`, `gitDirty`, and typed `piquota` v0.17 quota cards (sparklines, burn rate, pace, spend, `resetCredits`, provenance, recommendation, and `unlimited` window handling without fake `0%` bars).

### Agent Mesh & Subagents
- **Hierarchical org-chart topology**: Reingold–Tilford tidy-tree layout (`MeshLayoutEngine`) with orthogonal bus connectors, live `mesh.comm` particles, compact leaf lists, pan/pinch-zoom, recentering, and an accessible list view.
- **Cross-agent subagent tracking**: Subagents reported by **Pi**, **Antigravity (`agy`)**, and **Claude Code** appear chronologically across paginated chat history and as nodes/chips in Agent Mesh, with detail sheets (`model`, `toolCalls`, `turns`, `result`, `error`) and full terminal status formatting (`done`, `failed`, `timed_out`, `cancelled`, `aborted`).

### Notifications, Android Auto & Security
- **Interactive approvals, rich context & anti-misclick guard**: Answer questions and authorize actions directly from notifications or Home Triage (with WorkManager offline retries, `promptId` deduplication, `FreshInteractionGuard` `500ms` arming, fail-closed `PromptContextCard` displaying *Qué está pasando / Qué se hizo / Riesgo / Recomendación / Si no respondes*, and inline approval blocked for `redacted` or `ReviewConsent` prompts in `PendingRow`). High-danger prompts render verbatim monospace bodies with explicit option effects.
- **Android Auto (`MessagingStyle`)**: Declares `automotive_app_desc.xml` (`<uses name="notification" />`) and posts `NotificationCompat.MessagingStyle` notifications for settled turns (`showSettled`) and replyable prompts (`INPUT` / `allowFreeText`), speech-sanitized via `sanitizeForSpeech`. Voice replies (`SEMANTIC_ACTION_REPLY`) preserve strict `setAuthenticationRequired(true)` (API 31+), and invisible `SEMANTIC_ACTION_MARK_AS_READ` (`ACTION_MARK_READ`, allowlisted to `SETTLED_TAG`/`PROMPT_TAG`) dismisses notifications and prunes orphan `SUMMARY_TAG` group summaries.
  - **Using Android Auto with debug APKs (2 steps)**:
    1. On your phone, open **Android Auto settings → Developer settings** (tap *Version* 10 times if hidden) and enable **Unknown sources**.
    2. Enable Android **Extend Unlock** (formerly Smart Lock) with your car's Bluetooth device so voice replies work smoothly while preserving lock-screen authentication.
- **Android 16 live updates & battery hardening**: Consolidated ongoing `ProgressStyle` working notifications (reflecting OSC 7501 `AgentSummary.progress`), Pocket Standby (`SCREEN_OFF` sleep), single-socket foreground multiplexing, and biometric `appLock`.
- **Google-free by default**: The `direct` flavor uses a first-party persistent service (`DirectPushService`) without Google Play Services; the `fcm` flavor optionally adds Firebase Cloud Messaging.

## Download and Install

1. **Download the APK (`v0.16.1`)**:
   - Release page: **[RP App v0.16.1 — GitHub Releases](https://github.com/J3pf/Rp-app/releases/tag/v0.16.1)**
   - Direct-channel APK (no Google services): **[rp-v0.16.1-direct.apk](https://github.com/J3pf/Rp-app/releases/download/v0.16.1/rp-v0.16.1-direct.apk)**
2. **Install on Android**:
   - **On device**: Open the downloaded APK and allow unknown-app installation if prompted.
   - **Via ADB**:
     ```bash
     adb install -r rp-v0.16.1-direct.apk
     ```
3. **Pair your phone**:
   - **Direct Mode (no relay server)**: Run `/rp serve` inside Pi and scan the QR code.
   - **Relay Mode**: Run `rp-relay pair device` on your relay server, open **RP**, tap **Scan QR code**, and point the camera at the terminal (or enter the URL and 8-character code manually).
4. **Troubleshooting**: See [docs/INSTALACION.md](docs/INSTALACION.md) for Android 13+ notification permissions, battery optimization exemptions, TLS/HTTP notes, and iOS setup.

## Build from Source

**Quick Android debug build**: `./scripts/build-apk.sh` installs missing SDK components if needed and writes `dist/rp-direct-debug.apk` (supports `--install`, `--fcm`, `--test`, and `--release`).

**Requirements**: JDK 17, Android SDK **`compileSdk = 37`** (`targetSdk = 36`, `minSdk = 29`) configured via `ANDROID_HOME`, and access to Google Maven and Maven Central.

```bash
# Shared KMP protocol & data-core
./gradlew :protocol:compileCommonMainKotlinMetadata :protocol:test
./gradlew :data-core:compileIosMainKotlinMetadata :data-core:jvmTest

# Shared HTTP/WS/session/chat client
./gradlew :relay-client:compileCommonMainKotlinMetadata :relay-client:jvmTest

# Shared Compose Multiplatform UI (Linux-safe iOS metadata + JVM tests + ktlint)
./gradlew :shared-ui:compileCommonMainKotlinMetadata :shared-ui:compileIosMainKotlinMetadata :shared-ui:jvmTest :shared-ui:ktlintCheck

# Android unit, Robolectric, MockWebServer & Compose tests
./gradlew :app:testDirectDebugUnitTest

# Build APKs
./gradlew :app:assembleDirectDebug   # Google-free direct channel
./gradlew :app:assembleFcmDebug      # Optional FCM (requires app/google-services.json)

# Code formatting (ktlint Gradle plugin 14.2.0)
./gradlew ktlintCheck                # or ./gradlew ktlintFormat
```

- **Secrets & signing**: `app/google-services.json` and `keystore.properties` are never committed. `versionCode` is derived from `git rev-list --count HEAD`; `versionName` is set in `app/build.gradle.kts`.
- **Protocol fixtures**: Run `./scripts/sync-fixtures.sh [../Rp-relay]` after updating `Rp-relay` fixtures, then run `./gradlew :protocol:test`.
- **Visual regression**: Run `./gradlew :app:verifyRoborazziDirectDebug` (Roborazzi `1.76.0`).

## Repository Structure & Multiplatform Architecture

```text
protocol/     KMP: wire protocol v1/v2 models (PairDeviceRequest.pubkey, AgentSummary.progress), ChatReducer, Ulid
relay-client/ KMP: RelayHttpClient, RelayWsClient, DirectTunnelHint, PrivateLanHost, ChatSession/ChatSyncPolicy, URLSession iOS drivers
data-core/    KMP: Room KMP DB (v5), 27 domain ports, HeldDraftReconciler, fail-closed enc1 E2E crypto & PairingQrParser, SecretStore/SettingsStore (22 keys)
shared-ui/    CMP: theme/tokens, RpModalBottomSheet, 5-screen RemotePiApp(), SharedAppController, sheets/overlays, IosAppScope & MainViewController
app/          Android host shell: Compose + Hilt, OkHttp, CameraX/MLKit QR, WorkManager, DirectPushService, Android Auto MessagingStyle, optional FCM
iosApp/       Xcode iOS 16+ host app (NSAllowsLocalNetworking) + NotificationService APNs extension embedding SharedUi.framework
```

### Multiplatform & iOS Details

`protocol`, `relay-client`, `data-core`, and `shared-ui` target JVM/Android, `iosArm64`, and `iosSimulatorArm64`:

- **`:data-core`**: Room KMP `RpDatabase` **v5** (`MIGRATION_1_2`..`MIGRATION_4_5`), **27 domain port interfaces** (including `DraftStore`, `HeldDraftStore`, `AgentSeenStore`, `ChatQueueStore`), `HeldDraftReconciler`, Protocol v2 `enc1` crypto (`Sha256`, `EndpointIdentity`, `HkdfSha256`, `P256`, `PlatformEcdh`, `DeviceIdentity`, `SealedContent`, `E2eContent`, `E2eContentHub`), `PairingQrParser`, pure-Kotlin `Aes256Gcm` / `CommonPushEnvelopeCrypto`, `EncryptedKeyValueSecretStore`, and `SecretStoreIos`.
- **`:shared-ui` (`iosMain`)**:
  - `PlatformAppScope.ios.kt`: Native ShareSheet export (`UIActivityViewController`), `IosKeychainStoreBridge` (`Security.framework`), `IosAeadBridge` (Apple `CryptoKit` `AES.GCM`), `IosNetworkMonitorBridge` / `IosNetworkMonitor` (`Network.NWPathMonitor`), `LocalAuthentication` biometric `appLock`, `NSUserDefaults`-backed JSON persistence stores (drafts, held drafts, seen cursors, follow-up queue), and `CFBundleShortVersionString` app version resolution.
  - `SandboxedHtmlPreview.ios.kt` (real JS/network-disabled `WKWebView` with `WKNavigationDelegate`), `PlatformTtsSpeaker.ios.kt`, `PlatformImageDecoder.ios.kt`, `QrScannerView.ios.kt` (`AVFoundation`), `IosPushRegistrationBridge.ios.kt`, and `MainViewController.kt`.
- **`iosApp/`**: SwiftUI entry point (`iOSApp.swift`) wiring `KeychainStoreHelper`, `CryptoKitAeadHelper`, `NWPathMonitor`, privacy cover (`flagSecure`), and APNs token registration, plus `NotificationService` (`ServiceExtension.swift`) decrypting `{k,n,c}` relay push envelopes with `CryptoKit.AES.GCM` (AAD `rp1`) and `promptId` deduplication.

On Linux, `:protocol:compileIosMainKotlinMetadata`, `:relay-client:compileIosMainKotlinMetadata`, `:data-core:compileIosMainKotlinMetadata`, and `:shared-ui:compileIosMainKotlinMetadata` verify `iosMain` compilation against Apple platform metadata alongside JVM/Android tests. Full Xcode framework linking and arm64 Simulator tests run on macOS via manual `workflow_dispatch` on `.github/workflows/ios.yml` and `.github/workflows/testflight.yml`.

## Related Projects

- **Sibling repositories**: [`J3pf/Rp-relay`](https://github.com/J3pf/Rp-relay) · [`J3pf/Rp-plugin`](https://github.com/J3pf/Rp-plugin).
- **Ecosystem**: [Pi](https://github.com/earendil-works/pi), [gentle-shell / gentle-pi](https://github.com/Gentleman-Programming/gentle-shell), [gentle-ai](https://github.com/Gentleman-Programming/gentle-ai), [herdr](https://github.com/herdrdev/herdr), and Superlogical Rex.
