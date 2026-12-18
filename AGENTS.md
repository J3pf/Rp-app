# AGENTS.md — Rp-app

Android and Kotlin Multiplatform (KMP) client for RemotePi (`v0.14.2`). Provides Dark Precision streaming chat, Direct Mode (`/rp serve`) with fail-closed `enc1` E2E content sealing, agent inbox with collapsible project groups and 2×2 gallery, Agent Mesh topology, pending prompts/authorizations, Android Auto `MessagingStyle` notifications, Gentle Shell v0.1.37 integration (`/gentle-ui:event`, Canvas diagrams, sandboxed HTML WebView, `GentleServerSheet`, `ModelPickerSheet`, editable queued-message tray, expanded `GentleControlSheet`), file browser with persistent zoom, live terminal, Git diff review, and background push notifications.

## Tech Stack & Architecture

- **Language & Runtime**: Kotlin `2.4.21`, Java 17, AGP `9.4.1`, Compose Multiplatform `1.12.2`, Room KMP `2.8.5`, ktlint `14.2.0`.
- **Android Target**: `compileSdk = 37`, `targetSdk = 36`, `minSdk = 29` (`app/build.gradle.kts`).
- **Modular Architecture**:

| Module | Targets | Responsibilities |
|---|---|---|
| `:protocol` | JVM 17, `iosArm64`, `iosSimulatorArm64` | `@Serializable` wire models (v1 + v2 `TextOrSealed` / `ContentCodec`, `PairDeviceRequest.pubkey`, `AgentSummary.progress` `0..100` OSC 7501, typed `piquota` v0.17 quota telemetry, `HostGentleSessions*` / `HostGentleBots*`, `HostSpawn.continueLast`, expanded `AgentControlRequest` / `AgentControlResult` incl. `desktopRpcAvailable`, jobs, changes, subagent threads, background subagents, models, queue), `isManagedWorktreePath` (`.rp-worktrees/`), `ChatReducer` (tail pagination, `tool_execution_update` `gentle_ui` extraction, chronological subagent merging across history pages), `Ulid`, and platform random/logging helpers. |
| `:data-core` | JVM 17, `iosArm64`, `iosSimulatorArm64` | Room KMP database (`RpDatabase` **v4**, `MIGRATION_1_2` / `MIGRATION_2_3` / `MIGRATION_3_4`), **23 domain port interfaces** in `data/ports/` (`SecretStore`, `SecureCrypto`, `SettingsStore`, `PushEnvelopeCrypto`, `HostGateway`, `AgentsGate`, `PromptSheetGate`, `AttachmentsGate`, `ChatSession`, `ChatSessionGate`, `BiometricAuthorizer`, `NetworkMonitor`, `VoiceInputHost`, etc.), Protocol v2 `enc1` crypto & pairing (`Sha256`, `EndpointIdentity`, `HkdfSha256`, `P256`, `PlatformEcdh`, `DeviceIdentity`, `SealedContent`, `RelayLock`-synchronized `E2eContent`/`E2eContentHub` with fail-closed `SealResult.Refused`, canonical `"prompt.open"` AAD unsealing on `PROMPT_OPENED` & `APP_WELCOME.openPrompts[]`, `unsealFailuresFlow`, `MachineKeyCache`, `PairingQrParser`), pure-Kotlin AES-256-GCM (`Aes256Gcm`, `CommonPushEnvelopeCrypto`, `EncryptedKeyValueSecretStore`), and `SecretStoreIos` (`DeviceKeyStore`). |
| `:relay-client` | JVM 17, `iosArm64`, `iosSimulatorArm64` | Shared HTTP client (`RelayHttpClient`, `UrlSessionRelayTransport` on iOS), WebSocket correlation bus (`RelayWsClient`, `UrlSessionSocketDriver` on iOS), session/pairing policy, `DirectTunnelHint` (`*.trycloudflare.com`, >=3 consecutive failures), `PrivateLanHost` (`isRfc1918PrivateIpv4` RFC1918 allowlist), tail-first chat sync/pagination (`ChatSyncPolicy`, `ChatSession`), and retryable delivery. |
| `:shared-ui` | Android (`com.android.kotlin.multiplatform.library`), JVM 17, `iosArm64`, `iosSimulatorArm64` | Dark Precision theme/tokens, `RpModalBottomSheet` downward-clamped drag wrapper, 5-screen `RemotePiApp()` shell (adaptive tablet/foldable master-detail split pane), `SharedAppController`, `IosAppScope`, `MainViewController`, `QrScannerView`, `MeshCanvas` (with project-grouped view), `DiffSheet` (with hunk-by-hunk `"Comentar"` chip), `FileBrowserSheet` & `FileViewerSheet` (persisted `fileViewerFontScale` zoom + fullscreen `file://` raster image preview), `MemoryBrowserSheet` (Engram), `GentleServerSheet` (hibernated session wake/open-chat + Private Bots), `GentleControlSheet` (biometric-gated permissions/RDD/profiles/sessions/subagents + `desktop-rpc/v1` jobs, colored session diffs, subagent thread drilldown, background subagents 2-step policy, update status, gated by `desktopRpcAvailable`), `ModelPickerSheet` (searchable provider-grouped model switcher with pricing, accessible from `ChatTopBar` and `ChatToolsSheet`), `GentleUiCard` (all 12 `gentle_ui` surfaces with `/gentle-ui:event` actions, interactive hunk review, Canvas diagrams, and strict-CSP `SandboxedHtmlPreview`), `MessageQueueHelper` + `ChatComposer` editable queued-message tray (tap-to-edit + `"Enviar ahora"`), `NewAgentContent` (`continueLast` toggle + worktrees + `piquota` launcher recommendation), `LiveTerminalSheet`, `PromptSnippetsSheet`, `HandsFreeControlBar`, `AgentsContent` & `ProjectAgentGroups` (persisted `agents_group_by_project` collapsible groups + draw-phase `AgentGalleryTile` clock + 5h emerald breathing done glow), `MultitaskSwitcherOverlay`, `SettingsContent`, `ImagePreviewCropDialog`, `SlashCommandCatalog`, `PlatformTtsSpeaker`, `PlatformImageDecoder`, and iOS bridges in `PlatformAppScope.ios.kt`. |
| `:app` | Android | Jetpack Compose host, Hilt DI, Room Android driver, WorkManager background retries, OkHttp network adapters, CameraX/MLKit QR scanner, `DirectPushService` (in-place re-pair restart, stale `4001` ignore, cold-boot `caps: ["enc1"]`), `PushRouter` (`MachineKeyCache` `rp_machine_pubkeys` + `/v1/machines` fallback), optional FCM, Android 16 `ProgressStyle` Live Updates, and Android Auto `MessagingStyle` notifications (`automotive_app_desc.xml`, `NotificationFactory`, `PromptActionReceiver`). |
| `iosApp/` | iOS 16+ | Xcode project embedding `:shared-ui`'s `MainViewController` (`SharedUi.framework`), `CryptoKit` AEAD + `NWPathMonitor` + Keychain bridges in `iOSApp.swift`, `NSAllowsLocalNetworking` in `Info.plist` for LAN Direct Mode, and `NotificationService` APNs decrypt extension (`ServiceExtension.swift`). |

## Sibling Repositories & Cross-Repo Contracts

`Rp-app` consumes the wire protocol owned by `Rp-relay` and host/agent streams produced by `Rp-plugin` (neither package is published on npm; releases live on GitHub Releases):

- **Relay & Canonical Protocol ([`J3pf/Rp-relay`](https://github.com/J3pf/Rp-relay), sibling `../Rp-relay`)**: Owns `docs/PROTOCOLO.md`, `docs/PROTOCOLO-V2.md` (`enc1` E2E sealing and Direct Mode QR format), and `packages/protocol/fixtures/`. After protocol updates, run `./scripts/sync-fixtures.sh [../Rp-relay]` and validate with `:protocol:test`.
- **Host Daemon & Pi Extension ([`J3pf/Rp-plugin`](https://github.com/J3pf/Rp-plugin), sibling `../Rp-plugin`)**: Supports `herdr`, `rex` (Superlogical Rex), and `tmux` backends; emits `activeTask`, `gitDirty`, `devPorts`, context telemetry (`contextTokens`/`contextWindow`/`contextPercent`), subagent trees (Pi, Antigravity, Claude Code), and `piquota` quotas; executes `host.*` RPCs (`list_dirs`, `herdr_layout`, `spawn`, `kill`, `herdr_close`, `git_diff`, `git_discard`, `file_export`, `files.list`, `file.read`, `term.snapshot`, `term.input`, `preview.open`, `worktree.remove`).

## Commands

```bash
# Shared protocol & data-core tests (JVM)
./gradlew :protocol:test :data-core:jvmTest

# Shared relay-client tests & metadata
./gradlew :relay-client:compileCommonMainKotlinMetadata :relay-client:jvmTest

# Compose Multiplatform shared-ui (Linux-safe: Android, JVM tests, iOS metadata & ktlint)
./gradlew :shared-ui:compileCommonMainKotlinMetadata :shared-ui:compileAndroidMain :shared-ui:compileIosMainKotlinMetadata :shared-ui:jvmTest :shared-ui:ktlintCheck

# Optional macOS-only iOS simulator native binary verification
# ./gradlew :shared-ui:compileKotlinIosSimulatorArm64

# All unit and Compose tests for Android direct flavor
./gradlew :app:testDirectDebugUnitTest

# Diagnose a suite that passes and then never exits (detector, not a gate)
./scripts/test-hang-probe.sh :app:testDirectDebugUnitTest

# Verify (or record) Roborazzi screenshot goldens when UI changes
./gradlew :app:verifyRoborazziDirectDebug

# Assemble direct-debug APK
./gradlew :app:assembleDirectDebug

# Static analysis / Android lint
./gradlew :app:lintDirectDebug

# Full Linux-safe verification suite
./gradlew :protocol:test :data-core:jvmTest :relay-client:compileCommonMainKotlinMetadata :relay-client:jvmTest :shared-ui:compileIosMainKotlinMetadata :shared-ui:jvmTest :app:testDirectDebugUnitTest :app:lintDirectDebug
```

## Boundaries & Non-Obvious Conventions

1. **KMP Purity**:
   - Never import Android/JVM-only packages (`android.*`, `androidx.*`, `javax.crypto.*`) inside `:protocol`, `:data-core` `commonMain`, `:relay-client` `commonMain`, or `:shared-ui` `commonMain`.
   - Platform adapters stay in `:app`, `androidMain`, `jvmMain`, or `iosMain` (e.g., `OkHttpRelayTransport`, `OkHttpSocketDriver`, `PlatformEcdh`, `PlatformTtsSpeaker`, `PlatformImageDecoder`).
2. **Push, Android Auto & Background Lifecycle**:
   - Two build flavors exist: `direct` (Google-free persistent `DirectPushService`) and `fcm` (optional Firebase Cloud Messaging). Never break the `direct` flavor fallback; it must operate independently of Google Play Services.
   - In Direct Mode (`isDirect == true`), `DirectPushService` forces `hasAlternatePushChannel = false`, restarts its socket cleanly on in-place re-pair while ignoring stale `4001` fatal closures from superseded sockets, and re-announces `caps: ["enc1"]` on cold boot.
   - Cold-start sealed FCM pushes resolve machine pubkeys from persisted `MachineKeyCache` (`rp_machine_pubkeys` SharedPreferences, cleared on logout) and fall back to fetching `/v1/machines` once in `PushRouter.handleFcm`.
   - **Android Auto (`MessagingStyle`)**: `app/src/main/res/xml/automotive_app_desc.xml` (`<uses name="notification" />`) + `NotificationCompat.MessagingStyle` on `showSettled` and replyable `showPrompt` (`PromptKind.INPUT` / `allowFreeText`, excluding questionnaires), speech-sanitized via `sanitizeForSpeech`. `SEMANTIC_ACTION_REPLY` keeps strict `setAuthenticationRequired(true)` (API 31+). Invisible `SEMANTIC_ACTION_MARK_AS_READ` (`PromptActionReceiver.ACTION_MARK_READ`) is allowlisted to `SETTLED_TAG`/`PROMPT_TAG`, accepts valid notification ID `0` via `-1` sentinel, and prunes orphan `SUMMARY_TAG` group summaries.
3. **Security, E2E (`enc1`) & Network**:
   - Session keys, device ECDH P-256 identity keys, and tokens are stored encrypted via Android Keystore/Tink (`EncryptedKeyValueSecretStore`) or iOS Keychain (`SecretStoreIos` + `IosAeadBridge`). Never persist credentials in plaintext or Room tables.
   - Device `pubkey` is sent during pairing (`PairDeviceRequest.pubkey` via Android `SessionRepository` and iOS `SecretStoreIos`/`SharedAppController`).
   - Outbound sealing is **fail-closed**: `ChatRepository`, `SharedAppController`, and `PromptActionReceiver` refuse to send plaintext on `SealResult.Refused` (`MISSING_KEY` or `FINGERPRINT_MISMATCH`). `E2eContent`/`E2eContentHub` synchronize access via `RelayLock`, guard against stale codecs, reset completely on `pair()`/`logout()`, expose `unsealFailuresFlow`, and bind `PROMPT_OPENED` (including `questions[].{question,header,options[].label}`) and `APP_WELCOME.openPrompts[]` to canonical `"prompt.open"` AAD.
   - `PairingQrParser` rejects `k=direct` QRs without a valid 22-char fingerprint (`EndpointIdentity.KEY_ID_LENGTH`) and rejects unknown `k` values instead of downgrading to clear relay mode.
   - **Direct Mode UX**: `DirectTunnelHint` (`*.trycloudflare.com`, >=3 consecutive failures) surfaces expired-tunnel hints across `DirectPushService`, `SettingsContent`, `AgentsScreen`, Android `ChatScreen`, and iOS `SharedChatScreen`, alongside quick `"Actualizar URL"` / `"Re-emparejar"` without logout.
   - **LAN Direct Mode transport**: Strict RFC1918 IPv4 allowlist (`PrivateLanHost.kt` / `isRfc1918PrivateIpv4`) is permitted in Android debug builds (`app/src/debug/res/xml/network_security_config.xml`) and iOS (`NSAllowsLocalNetworking` in `iosApp/iosApp/Info.plist`), while Android release builds strictly enforce `cleartextTrafficPermitted="false"` (`app/src/main/res/xml/network_security_config.xml`).
   - Never commit `app/google-services.json` or `keystore.properties`.
4. **Destructive, Privileged & Modal UI Conventions**:
   - Use `RpModalBottomSheet` (downward-clamped drag wrapper) instead of raw Material 3 `ModalBottomSheet` so Material 3 `1.4.0` `AnchoredDraggable` cannot enter an upward-overshoot bounce loop.
   - `DiffSheet` requires explicit user confirmation before invoking `host.git_discard`.
   - `LiveTerminalSheet` gates `host.term.input` behind a 60-second in-memory biometric `TermUnlockWindow` scoped to `(agentId, paneId)`.
   - `GentleControlSheet` (`SharedAppController.sendGentleControl` / `runGentleControlAction` and `ChatViewModel.runGentleControlAction`) gates any non-`normal` permission mode (`auto`/`yolo`/`super-yolo`), disabling RDD review mode, changing the default profile (`profileMode = "default"`), and enabling `set_background_subagents` (`policy != "off"`) behind fail-closed biometric authentication (`FAILED` and `UNAVAILABLE` both block sending `agent.control`).
   - `SandboxedHtmlPreview` (`SandboxedHtmlPreview.kt` / `SandboxedHtmlPreview.android.kt`) enforces `javaScriptEnabled = false`, `blockNetworkLoads = true`, `allowFileAccess/allowContentAccess = false`, `about:blank` base URL, strict CSP (`default-src 'none'; base-uri 'none'; form-action 'none'; object-src 'none'; frame-src 'none'; style-src 'unsafe-inline'; img-src data:; font-src data:;`), `<script>`/`<meta>`/`</style` stripping, blocked navigation, and `onRelease = { stopLoading(); destroy() }`.
   - Worktree removal (`host.worktree.remove`) on close or via `.rp-worktrees/` cleanup UI requires explicit opt-in/confirmation.
5. **Test Hang Diagnosis**:
   - `scripts/test-hang-probe.sh` is a detector, not a fix: when a suite finishes while the JVM stays alive, it dumps `jps`/`jstack` into `build/hang-probe/` and exits 3. It never raises timeouts, never turns a hang into a green run, and is not part of CI (`--self-check` validates the detector).

## Verification Before Turn End

Run `./gradlew :protocol:test :data-core:jvmTest :relay-client:compileCommonMainKotlinMetadata :relay-client:jvmTest :shared-ui:compileIosMainKotlinMetadata :shared-ui:jvmTest :app:testDirectDebugUnitTest` (plus `:app:verifyRoborazziDirectDebug` / `:shared-ui:ktlintCheck` when UI or `:shared-ui` changed) and confirm zero failures before marking any task complete.
