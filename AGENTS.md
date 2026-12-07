# AGENTS.md — Rp-app

Android and Kotlin Multiplatform (KMP) client for RemotePi (`v0.11.0`). Provides real-time streaming chat, Direct Mode (`/rp serve`) with `enc1` E2E content sealing, agent inbox and 2×2 gallery, Agent Mesh topology, pending prompts/authorizations, file browser, live terminal, Git diff review, and background push notifications.

## Tech Stack & Architecture

- **Language & Runtime**: Kotlin `2.4.21`, Java 17, AGP `9.4.1`, Compose Multiplatform `1.12.2`, Room KMP `2.8.5`, ktlint `14.2.0`.
- **Android Target**: `compileSdk = 37`, `targetSdk = 36`, `minSdk = 29` (`app/build.gradle.kts`).
- **Modular Architecture**:

| Module | Targets | Responsibilities |
|---|---|---|
| `:protocol` | JVM 17, `iosArm64`, `iosSimulatorArm64` | `@Serializable` wire models (v1 + v2 `TextOrSealed` / `ContentCodec`), `ChatReducer` (tail pagination, chronological subagent merging across history pages), `Ulid`, and platform random/logging helpers. |
| `:data-core` | JVM 17, `iosArm64`, `iosSimulatorArm64` | Room KMP database (`RpDatabase` **v4**, `MIGRATION_1_2` / `MIGRATION_2_3` / `MIGRATION_3_4`), **23 domain port interfaces** in `data/ports/` (`SecretStore`, `SecureCrypto`, `SettingsStore`, `PushEnvelopeCrypto`, `HostGateway`, `AgentsGate`, `PromptSheetGate`, `AttachmentsGate`, `ChatSession`, `ChatSessionGate`, `BiometricAuthorizer`, `NetworkMonitor`, `VoiceInputHost`, etc.), Protocol v2 `enc1` crypto & pairing (`Sha256`, `EndpointIdentity`, `HkdfSha256`, `P256`, `PlatformEcdh`, `DeviceIdentity`, `SealedContent`, `E2eContent`, `E2eContentHub`, `PairingQrParser`), pure-Kotlin AES-256-GCM (`Aes256Gcm`, `CommonPushEnvelopeCrypto`, `EncryptedKeyValueSecretStore`), and `SecretStoreIos`. |
| `:relay-client` | JVM 17, `iosArm64`, `iosSimulatorArm64` | Shared HTTP client (`RelayHttpClient`, `UrlSessionRelayTransport` on iOS), WebSocket correlation bus (`RelayWsClient`, `UrlSessionSocketDriver` on iOS), session/pairing policy, tail-first chat sync/pagination (`ChatSyncPolicy`, `ChatSession`), and retryable delivery. |
| `:shared-ui` | Android (`com.android.kotlin.multiplatform.library`), JVM 17, `iosArm64`, `iosSimulatorArm64` | Shared theme/tokens, 5-screen `RemotePiApp()` shell (adaptive tablet/foldable master-detail split pane), `SharedAppController`, `IosAppScope`, `MainViewController`, `QrScannerView`, `MeshCanvas`, `DiffSheet`, `FileBrowserSheet`, `MemoryBrowserSheet` (Engram), `GentleControlSheet` (biometric-gated permissions/RDD/profiles/sessions/subagents), `GentleUiCard` (all 12 `gentle_ui` surfaces with interactive `checklist`/`form`), `LiveTerminalSheet`, `MultitaskSwitcherOverlay`, `ImagePreviewCropDialog`, `SlashCommandCatalog`, `PlatformTtsSpeaker`, `PlatformImageDecoder`, and iOS bridges in `PlatformAppScope.ios.kt`. |
| `:app` | Android | Jetpack Compose host, Hilt DI, Room Android driver, WorkManager background retries, OkHttp network adapters, CameraX/MLKit QR scanner, `DirectPushService`, optional FCM, and Android notification channels. |
| `iosApp/` | iOS 16+ | Xcode project embedding `:shared-ui`'s `MainViewController` (`SharedUi.framework`), `CryptoKit` AEAD + `NWPathMonitor` + Keychain bridges in `iOSApp.swift`, and `NotificationService` APNs decrypt extension (`ServiceExtension.swift`). |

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
2. **Push & Background Lifecycle**:
   - Two build flavors exist: `direct` (Google-free persistent `DirectPushService`) and `fcm` (optional Firebase Cloud Messaging).
   - Never break the `direct` flavor fallback; it must operate independently of Google Play Services.
3. **Security & Credentials**:
   - Session keys, device P-256 identity keys, and tokens are stored encrypted via Android Keystore/Tink (`EncryptedKeyValueSecretStore`) or iOS Keychain (`SecretStoreIos` + `IosAeadBridge`). Never persist credentials in plaintext or Room tables.
   - `PairingQrParser` rejects `k=direct` QRs without a valid 22-char fingerprint (`EndpointIdentity.KEY_ID_LENGTH`) and rejects unknown `k` values instead of downgrading to clear relay mode.
   - Never commit `app/google-services.json` or `keystore.properties`.
4. **Destructive & Privileged Actions**:
   - `DiffSheet` requires explicit user confirmation before invoking `host.git_discard`.
   - `LiveTerminalSheet` gates `host.term.input` behind a 60-second in-memory biometric `TermUnlockWindow` scoped to `(agentId, paneId)`.
   - `GentleControlSheet` (`SharedAppController.sendGentleControl`) gates any non-`normal` permission mode (`auto`/`yolo`/`super-yolo`), disabling RDD review mode, and changing the default profile (`profileMode = "default"`) behind fail-closed biometric authentication (`FAILED` and `UNAVAILABLE` both block sending `agent.control`).
   - Worktree removal on close (`host.worktree.remove`) is opt-in per close action.
5. **Test Hang Diagnosis**:
   - `scripts/test-hang-probe.sh` is a detector, not a fix: when a suite finishes while the JVM stays alive, it dumps `jps`/`jstack` into `build/hang-probe/` and exits 3. It never raises timeouts, never turns a hang into a green run, and is not part of CI (`--self-check` validates the detector).

## Verification Before Turn End

Run `./gradlew :protocol:test :data-core:jvmTest :relay-client:compileCommonMainKotlinMetadata :relay-client:jvmTest :shared-ui:compileIosMainKotlinMetadata :shared-ui:jvmTest :app:testDirectDebugUnitTest` (plus `:app:verifyRoborazziDirectDebug` / `:shared-ui:ktlintCheck` when UI or `:shared-ui` changed) and confirm zero failures before marking any task complete.
