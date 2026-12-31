# Changelog

All notable changes to **Rp-app** are documented in this file.
Format follows [Keep a Changelog](https://keepachangelog.com/en/1.0.0/) and adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.16.2] - 2026-12-30

### Added & Improved
- **Non-image Document Attachment Chips in Chat**: `ChatReducer` now reconstructs non-image mobile document attachments (cleaning inbox timestamp prefixes and parsing MIME/size from history tags while preserving live-sent local attachments and mixed image+document messages), and `UserBubble` renders compact file chips (`UserFileAttachmentChip`) with document icon, filename, extension, and size across Android and iOS.
- **Message Timestamps in Chat**: Displays localized send/completion timestamps (`formatMessageTimestamp`: time only for today, short date + time for earlier days) below user bubbles and beside Copy/Select on assistant responses.

## [0.16.1] - 2026-12-29

### Fixed & Improved
- **Compact Chat Header & `TodoBanner`**: Keeps the git branch chip and header badges strictly single-line with ellipsis in `ChatTopBar` (avoiding vertical header expansion and hiding duplicate `activeTask` text when a branch or todo list is shown), and slims `TodoBanner` into a single-line clickable bar with a semantic `1dp` border (primary while in progress, emerald when all tasks complete) and `18dp` expand/collapse chevron.
- **Test Reliability**: Awaits `session.start()`'s initial auto-subscribe before exercising resync timers in `ChatRepositoryTest` and drains `repoScope` before closing the in-memory DB.

## [0.16.0] - 2026-12-29

### Added
- **Antigravity (`agy` v1.6.4+) Integration**: Adds `AgyControlSheet` (effort, thinking, execution mode, rename, conversation compact, Brain artifacts `.md`/image viewer), `AgySpawnOptionsCard` (including opt-in `acp` backend, resume, and `--add-dir`), editable `bash`/`run_command` approval (`"Editar y permitir"`), `swarmRole`/`workflowPhase` subagent badges, updated AGY slash catalog, and persisted error notes.
- **Gentle Shell v0.1.39+ & Profiles v2**: Adds `GentleServerSheet` (`undo`, wake-free expandable `details` + `hold`, per-machine `close_asleep`, `restart_if_idle`), `ProfileQuickSwitchSheet` and `GentleProfileEditorPanel` (Job tabs, `thinkingLevelMap` clamping, parked unsaved drafts, `stale` rebase), session-switch loading banner, and sandboxed iOS `WKWebView` HTML preview alongside Android `WebView`.
- **Home Triage, Room v5 Resilience & Pre-Compaction Earlier History**: Adds pinned Home Triage ("Te necesitan" + "Con error") with `HomeQuickSendBar`, `FreshInteractionGuard` anti-misclick shield, Room v5 persisted drafts / `HeldDraft` reconnect reconciliation / KMP follow-up queue + Safe Stop / `AgentSeenStore` (`DoneUnseen` with emerald breathing glow), 2-up subagent mini-chips, momentum-safe pre-compaction `agent.history.earlier`, `PromptContext` E2E sealing, `unlimited` `piquota` windows, and live-thinking auto-fold.

### Improved
- **Android 16/17 (One UI 8/9) Notifications**: Gates `ProgressStyle` with task milestone points strictly on determinate progress (preventing frozen 0% dot bars), adds chronometer title spacing on API 35+, introduces circular project monogram badges on active notifications and an activity-dot counter badge for multi-agent cards with bold per-project lines, compacts `MessagingStyle` sender labels and avatar margins, adds `InboxStyle` stacked settled summaries, and strips flattened inline Markdown headings and truncated links in both `NotificationFactory` and `SpeechTextFormatter`.

### Security & Hardening (4R Audit)
- Syncs 254 relay protocol fixtures, enforces TOFU pins and fail-closed key reads, hardens iOS storage/biometrics/NSE `enc1`, adds atomic queued-send claims and biometric gates on queued/notification approvals, enforces direct fingerprints and cancel-safe quick revoke, and pins CI workflow SHAs + SHA-256 Android SDK verification.

## [0.15.1] - 2026-12-23

### Improved
- **Relay Connecting & Reconnecting UX**: Adds an indeterminate 2dp progress bar and one-tap `"Reintentar"` action to `ConnectionBanner`, surfaces `ConnectionComposerHint` above the chat composer when offline or reconnecting, displays a Dark Precision connecting shimmer skeleton (or dimmed stale-cache syncing cue) in `AgentsContent`, and provides an explicit disconnected empty state in `ChatComponents`.

### Fixed
- **Notification Rate-Limit Shedding & Teardown Safety (`DirectPushService`, `NotificationFactory`)**: Moves tray (`350ms`) and working-agent (`250ms`) notification collectors off the main thread onto `Dispatchers.Default` with debounced coalescing (staying well below Android's `5.0/s` `NotificationManager` ceiling during burst reconnects) while keeping `lastTrayState` immediately current, and guards `NotificationFactory.postForegroundIdleIfNeeded` under `workingLock` so an in-flight update cannot recreate an `ongoing` notification after `onDestroy()` calls `unbindForegroundSlot()`.

## [0.15.0] - 2026-12-17

### Added
- **Gentle Shell v0.1.37 Deep Integration**:
  - Structured `/gentle-ui:event` actions in `GentleUiCard` (interactive per-hunk `review` unblocking `wait: true`, `checklist` Run/Stop, `kanban` dispatch, `form` submit), Compose `Canvas` visual diagrams (`diagram`, `sequence`, `erd`, `state`), and strict-CSP `SandboxedHtmlPreview` Android `WebView` with pinch-to-zoom when expanded.
  - `GentleServerSheet` for waking/hibernating/closing `gentle-shell-server` sessions (with direct `"Abrir chat"` handoff) and managing Private Bots, assignments, replies, and daily schedules.
  - Expanded `GentleControlSheet` (`desktop-rpc/v1` gated by `desktopRpcAvailable` and fail-closed biometric auth): background jobs with scrollable output + cancel, session-scoped changes with color-coded `+`/`-`/`@@` diffs, subagent thread drilldown, 2-step background subagent policy, and update status.
  - Editable queued-message tray above `ChatComposer` (`MessageQueueHelper`) with tap-to-edit and `"Enviar ahora"` (abort + immediate send).
  - Searchable, provider-grouped `ModelPickerSheet` with reasoning badges and per-1M pricing (accessible from `ChatTopBar` even on turn 0 and from `ChatToolsSheet`).
  - `"Continuar última sesión"` (`continueLast`) toggle in `NewAgentContent` and persisted collapsible Project Groups (`agents_group_by_project`) in `AgentsContent`.
- **Typed `piquota v0.17` UI & File Viewer Upgrades**: Renders sparklines, burn rate, pace, spend, `resetCredits`, and launcher recommendations; adds persisted `A-`/`A+` zoom (`fileViewerFontScale`) in `FileViewerSheet` / `FileBrowserSheet` and fullscreen preview for `file://` raster image links.

### Fixed & Improved
- Preserves open `PromptCard` items across chat history replays.
- Defers `AgentGalleryTile` animation clock reads to draw phase (`onDrawWithContent`) to prevent per-tick recomposition in 2×2 Gallery and Multitask Switcher.
- Enforces biometric authorization on `runGentleControlAction` (including `set_background_subagents`) and hardens WebView CSP (`base-uri`, `form-action`, `object-src`, `frame-src`, `onRelease` cleanup).

## [0.14.2] - 2026-12-16

### Added
- **Live Voice Recording Waveform & Feedback**: Exposes real-time normalized microphone amplitude (`VoiceInputHost.amplitude`) from Android `SpeechRecognizer.onRmsChanged(rmsdB)`, driving a 7-bar reactive Dark Precision spectrum strip, voice-reactive composer border glow, concentric stop-button pulse halo, and actionable snackbar messages for microphone permissions/network/busy errors.
- **Dark Precision Hands-Free, Speaking Wave & Working Pulse**: Restyled `HandsFreeControlBar` in Obsidian Dark Precision surfaces with an animated 4-bar `SpeakingWaveBars` indicator in both the bar and `ChatTopBar` while TTS is speaking, and replaced the chat working spinner with a 3-bar Dark Precision pulsing pill (`Pensando…` / `Ejecutando…`).

### Changed
- **Calm Emerald Breathing for `DONE` Agent Cards**: Replaced the spinning perimeter orbit on recently completed `DONE` cards with a serene emerald breathing glow (`5.2s` inhale/exhale cycle, active for 5 hours before settling to a static emerald border), keeping the 360° perimeter orbit exclusive to active running agents.

## [0.14.1] - 2026-12-16

### Fixed
- **Chat Composer IME focus on Android**: Replaced `movableContentOf` reparenting in `ChatComposer` with a fixed-slot `AdaptiveComposerLayout` so `BasicTextField` never detaches its focus node or dismisses the soft keyboard when transitioning between the 1-row idle pill and the 2-row expanded composer.

## [0.14.0] - 2026-12-16

### Added
- **Adaptive 1-row / 2-row Dark Precision Chat Composer**: Starts as a compact vertically centered single-row pill when idle and smoothly expands into a full-width multiline composer + bottom contextual toolbar (`+`, `Plantillas`, `/`, `>_`, mic, send/stop) using `movableContentOf` so IME focus never drops on transition.
- **Refined Chat Chrome & Quota UI**:
  - Single live `1.5dp` context progress bar in `ChatTopBar` (removing redundant mini bar), Dark Precision inline search and quick-terminal pills, rounded image thumbnail attachment cards with overlaid `×` dismiss, minimal icon-only copy/select message actions with haptic feedback, and `RpModalBottomSheet` text selection sheet.
  - Home limits strip (`HostQuotasInlineStrip`) expanded by default inside the Host Command Card with compact provider labels (`Agy`, `Claude`, `Codex`, `Copilot`), JetBrains Mono metrics, `piQuota v0.16` deficit pace indicator (`⚡`), dimmed error pills, and a scrollable Dark Precision `QuotaDetailSheet` with day/hour reset formatting and actionable pace/cache/incident badges.
- **Live E2E (`enc1`) Negotiation & Direct Mode `e2e: false` Support**:
  - `AgentSummary.caps` + `E2eContent` live per-agent capability negotiation (pruned on `app.welcome`, `agents.update.remove`, and omitted `caps`; persists non-`enc1` online machine state cleanly without breaking cold-start quick replies while preserving strict fail-closed sealing on pinned sessions).
  - Supports Direct Mode QR codes and `SessionPolicy.pair()` without `f=` when paired against `Rp-plugin` `e2e: false`, while continuing to reject empty or malformed fingerprints.
  - Surfaces `"e2e_unseal_failed"` rejection acks with clear user-facing guidance in `ChatViewModel` and `SharedAppController`.

### Improved
- **CI & Release Speed**: Parallelized Gradle unit test forks, warm daemon builds, fail-fast release notes validation, and manual-only iOS workflows.

## [0.13.0] - 2026-12-15

### Added
- **Dark Precision design system (full app)**:
  - Bundled **Plus Jakarta Sans** and **JetBrains Mono** fonts across KMP, Android, and R8 release builds.
  - Obsidian surfaces (`#0A0C10`), top-specular 1dp hairline cards, living `> ●` RemotePi brand header, `PathMeasure` 360° perimeter orbits on active/recently completed agent cards (retiring stale `DONE` orbits after 10 minutes), unified composer capsule, and Dark Precision alignment across Home, Chat, New Agent, Pending, Archived, Settings, Onboarding, and every sheet/overlay.
- **2D Project Map in Mesh (`Red`)**: Groups standalone solo sessions (Antigravity/AGY, Claude Code, Codex) by project in a responsive 2D grid ordered by live activity, hiding redundant single-machine / empty-group chrome while keeping the org-chart canvas when Pi groups or edges exist.
- **In-app `file://` Markdown & code viewer**: Opens tapped `file://` links directly in-app with formatted Markdown and code rendering.

### Fixed
- **Prioritized healthy quotas**: Orders healthy providers with active windows ahead of errored/expired providers in `QuotaDynamicIsland`, `HostQuotasInlineStrip`, and `HostQuotaMicroDots`.
- **Chat bottom fade & synchronous message send**: Hides the bottom scroll fade when pinned at the latest message so `"Copiar / Seleccionar"` stays sharp, dispatches outgoing messages synchronously before leaving chat, and serializes foreground push slot updates.

## [0.12.2] - 2026-12-11

### Security & Fixed
- **Bidirectional E2E (`enc1`) sealing & fail-closed hardening**:
  - Cold-start `caps: ["enc1"]` negotiation and strict E2E sealing of free-text `prompt.answer` (`Answer.text` / `QuestionAnswer.text`) with canonical AAD `("prompt.answer", promptId)` across WebSocket, HTTP, RemoteInput notifications, `AnswerWorker`, and iOS `SharedAppController`.
  - `RelayHttpClient.openPrompts()` now resolves sealed envelopes via `ContentCodec.resolve(...)` instead of raw decoding.
  - Spoof protection against `redacted: true` prompts carrying active payload fields, and interactive approval controls suppressed in `PromptContent` when `prompt.redacted == true`.
- **Preview URL & resilience hardening**:
  - `resolvePreviewUrl()` validates `rawUrl`'s own path before opening local dev-server previews.
  - Hardened `DirectPushService` lifecycle, iOS/KMP parity, and 4R/Judgment Day audit remediation across `:protocol`, `:data-core`, `:relay-client`, `:shared-ui`, and `:app`.

## [0.12.1] - 2026-12-10

### Improved
- **Android Auto & One UI `MessagingStyle` notifications**:
  - Generated circular monogram avatars (`NotificationFactory.agentMonogram`) with deterministic dark-friendly project colors on `Person.Builder.setIcon(...)`, replacing the generic blank contact silhouette.
  - Promoted the project/agent label as the bold `MessagingStyle` sender name and moved the machine name to `setSubText(...)` so titles are no longer truncated by the host name and Android Auto reads agent names cleanly.
  - Added automatic sentence-boundary punctuation between unpunctuated lines/headings in `sanitizeForSpeech` (`SpeechTextFormatter.kt`) for cleaner notification previews and natural TTS pauses.

## [0.12.0] - 2026-12-10

### Added
- **Android Auto (`MessagingStyle` — Opción A)**:
  - `automotive_app_desc.xml` (`<uses name="notification" />`) y `NotificationCompat.MessagingStyle` en `showSettled` y prompts respondibles (`INPUT` / `allowFreeText`), con texto sanitizado para lectura por voz (`sanitizeForSpeech`), `SEMANTIC_ACTION_REPLY` conservando `setAuthenticationRequired(true)` (compatible con Android Extend Unlock), y acción invisible `SEMANTIC_ACTION_MARK_AS_READ` (`ACTION_MARK_READ` restringido a `SETTLED_TAG`/`PROMPT_TAG`, poda de resúmenes huérfanos `SUMMARY_TAG` y soporte de ID `0`).
- **E2E (`enc1`) completo y Modo Directo operativo de punta a punta**:
  - `PairDeviceRequest.pubkey` transmitido al emparejar en Android (`SessionRepository`) e iOS (`SecretStoreIos` / `SharedAppController`).
  - Sellado saliente **fail-closed** (`SealResult.Refused` ante `MISSING_KEY` o `FINGERPRINT_MISMATCH`, cerrando G4-1/G4-2) en `ChatRepository`, `SharedAppController` y `PromptActionReceiver`.
  - Descifrado con AAD canónico `"prompt.open"` en `PROMPT_OPENED` (incluyendo `questions[].question`, `header` y `options[].label`) y en `APP_WELCOME.openPrompts[]`.
  - Caché persistida de claves públicas de máquina (`MachineKeyCache` / `rp_machine_pubkeys`, limpiada al cerrar sesión) + fallback `/v1/machines` en `PushRouter.handleFcm` para abrir notificaciones FCM selladas en arranque en frío.
  - UX de Modo Directo en Ajustes y banners: badge **Modo Directo**, huella E2E pinneada, indicador reactivo `unsealFailuresFlow`, acción rápida **"Actualizar URL" / "Re-emparejar"** sin cerrar sesión, y detección de túnel efímero `*.trycloudflare.com` vencido (`DirectTunnelHint`) en `DirectPushService`, `SettingsContent`, `AgentsScreen`, `ChatScreen` (Android) y `SharedChatScreen` (iOS).
  - Compatibilidad con `--tunnel lan` (IPs privadas RFC1918 vía `PrivateLanHost.kt` en debug Android e iOS `NSAllowsLocalNetworking`, manteniendo `cleartextTrafficPermitted="false"` estricto en release Android).
- **Gentle Shell Desktop, Engram, OSC 7501 y mejoras UX**:
  - `MemoryBrowserSheet` (Engram), `GentleControlSheet` con gate biométrico, `gentle_ui` interactivo (`checklist` y `form`), detección de `gentle-shell-server` y workspaces `gsd`.
  - Progreso numérico OSC 7501 (`AgentSummary.progress` 0–100) en `AgentCard`, galería 2×2 y Android 16 `ProgressStyle` Live Updates.
  - Comentarios por hunk (`Comentar`) en `DiffSheet`, badges y limpieza de `.rp-worktrees/`, borrador editable *Thought-to-Prompt* en `HandsFreeControlBar`, agentes fijados localmente y `PromptSnippetsSheet` en el composer `+`.

### Fixed
- **`RpModalBottomSheet`**: wrapper compartido con arrastre acotado hacia abajo que elimina el bucle de rebote de Material 3 `1.4.0` en todos los sheets modales.
- **Concurrencia y ciclo de vida E2E**: `E2eContent` y `E2eContentHub` sincronizados con `RelayLock` (con guarda `codec === active`), invalidación de caché en `harvestAgents`/`harvestMachines` y reinicio completo del hub en `pair()` y `logout()`.
- **`DirectPushService` en Modo Directo y re-emparejamiento en sitio**: fuerza `hasAlternatePushChannel = false` cuando `isDirect == true`, reconecta el socket directo al nuevo URL/token al re-emparejar sin logout (ignorando `4001` de la sesión previa) y re-anuncia `caps: ["enc1"]` tras arranque en frío.
- **Pruebas**: corregido el flake de `PerfRepoTest` y acotado `readTimeout` en `TestSupport.kt`.

## [0.11.0] - 2026-12-04

### Delivered by the E2E and sealing workstream

- **Cifrado activo de extremo a extremo (`enc1`)**: el teléfono crea su par P-256 con la criptografía de la plataforma (JCA en Android, `Security.framework` en iOS) y lo guarda en el almacén cifrado del dispositivo. El identidad de la máquina se aprende de `machines.update`/`agents.update`, y `contentKey` sólo deriva la clave si el `pubkey` de esa máquina reproduce **la huella fijada por el QR**: una clave sustituida no puede leer ni escribir.
- **Contenido entrante descifrado en un solo punto**: `ContentCodec` en `:protocol` es un gancho sin claves; `Envelope.parse` lo aplica y `E2eContent` abre `prompt.open` (título, mensaje, etiquetas y preguntas), `prompt.settled`, `agent.event` y los previews de `agent.snapshot`, con el AAD (`tipo`, `id`) que fija el contrato. Lo que no se puede autenticar se deja tal cual: nunca se muestra texto inventado.
- **Contenido saliente sellado**: `user.message.text` pasa a `TextOrSealed` (cadena en claro o `{s,k,n,c}`, exactamente lo que define el contrato) y `ChatDeliveryPolicy` recibe un gancho de sellado, así que el chat y la respuesta desde la notificación salen cifrados cuando el par tiene claves. Un cliente v1 sigue leyendo una cadena.
- **Push sellado en Android**: `push.notify` acepta `enc` (cuerpo sellado por la máquina para ese dispositivo) y `PushRouter` lo abre antes de publicar; si no se puede abrir se descarta en silencio. La notificación conserva título, agente, máquina y opciones.
- **Motores de cifrado del lado móvil**: `HkdfSha256` (RFC 5869, sobre `Sha256`) y `SealedContent` (derivación de la clave del par y sellado/apertura con AES-256-GCM). El AAD se construye con el `keyId` que viaja dentro del valor sellado, así que un emisor suplantado, otro tipo u otro id fallan la autenticación en vez de devolver texto. Verificado contra los vectores RFC 5869 y RFC 4231, contra JCA y contra el mismo vector de interoperabilidad que produce la máquina.
- **Emparejamiento con QR v2 y pinning del endpoint**: la app lee `rp://pair?u=&c=[&k=relay|direct][&f=<huella>][&n=<nombre>]`. Un QR v1 sigue funcionando y se lee como relay; un `k=direct` **exige** `f` (22 caracteres base64url) y, si falta o no cuadra, el emparejamiento se rechaza en vez de degradar a claro. `Session` gana `endpointKind` y `fingerprint`, persistidos en los almacenes seguros de Android e iOS (una sesión escrita antes de v2 se lee como relay sin huella).
- **`Sha256` y `EndpointIdentity` en `:data-core`**: SHA-256 en Kotlin puro (misma regla que `Aes256Gcm`: sin criptografía nativa propia en commonMain) y la huella `keyId` = 22 caracteres de base64url(SHA-256(SPKI DER)), verificada contra el mismo vector que la máquina y el relay.
- **Un solo parser de QR** (`PairingQrParser` en `:data-core`) para Android, iOS y deep links, en lugar de dos implementaciones divergentes.

### Delivered by other contributors on `main` (merged before this tag)

- **Voz manos libres**: control de velocidad del TTS y cuenta atrás opcional de 2 s para enviar la transcripción, con el envío pendiente limpiado cuando el guardián de auto-envío salta a mitad de cuenta.
- **Terminal**: sondeo por `ETag` sin cambios y ventana biométrica de 60 s con alcance.
- **Agentes y protocolo**: limpieza opcional del worktree de git al cerrar un agente.
- **WebSocket**: se evitan sockets de primer plano duplicados al volver la red durante el arranque, con su prueba de concurrencia.

### Known limits in this release

- **`enc1` no se promete completo.** El sellado saliente exige ya una decisión explícita (el compilador no deja construir el envío sin ella) y el stub de iOS desapareció, pero `E2eContent.sealForAgent` todavía confunde "el par nunca anunció `enc1`" con "lo anunció y falta la clave o cambió la huella": en ese segundo estado el texto puede salir en claro. Es el bloqueante de la unidad G4, anotado en `odd/tasks/pending-handoff.md`.
- **iOS no está verificado en ejecución**, sólo compilado; el flujo real por `ios.yml` no se ha probado con este tag.
- **La suite de pruebas de Android tiene un fallo intermitente conocido y sin causa**: `OnboardingParityTest.OB-5` falla aproximadamente 1 de cada 3 corridas con un bloqueo de 60 s dentro de DataStore, y la tasa depende del orden de ejecución. Esta etiqueta se verificó con dos corridas completas (556 pruebas, 0 fallos) más dos corridas de módulos, no con una sola.

## [0.10.1] - 2026-12-02

### Added
- **Tail-First Chat History Pagination (`agent.subscribe.limit` + `agent.history.older`)**:
  - Chats now subscribe with an initial tail window (`limit = 50`) and fast Room startup (`INITIAL_ROOM_RECORDS = 200`), dramatically reducing first-paint latency on long sessions.
  - Scrolling near the top of a conversation displays `"Cargando mensajes antiguos…"` and fetches older pages on demand via `agent.history.older` (`ChatSession.loadOlder`, `ChatReducer.prependOlderHistory`), preserving scroll position in `reverseLayout`, keeping unread counters accurate, guarding against retry loops on transient errors, and degrading cleanly on older relays.
  - Persists pagination cursors in Room (`RecordKind.PAGINATION`, zero SQL migration) across chat reopens/restarts and clears stale pre-gap Room records on truncated gap resumes.
- **Live `"Sincronizando mensajes…"` Banner on Cached Chats**:
  - Updated `ChatSyncPolicy.subscribe()` to mark `syncing = true` even when cached items are already visible and added a debounced floating `SyncingBanner` pill (`220ms` delay) to both Android `ChatScreen` and KMP `RemotePiApp`.

## [0.10.0] - 2026-12-02

### Added
- **Superlogical Rex Backend Support**: Added `rex` backend protocol models, fixtures, selector chip in `NewAgentSheet`, neutral close copy, and per-multiplexer stale agent pruning on `welcome`.
- **Persisted List ↔ Gallery 2×2 Agents View & Multitask Switcher**:
  - Added a persisted `agents_view_mode` toggle between List and a 2×2 Rex-style dark mini-terminal Gallery (`AgentGalleryTile`) with inline Markdown preview formatting, project-first footers with launcher glyphs, slower silky neon orbits (`4.2s`), slimmer `AgentsControlDeck`, compact Gallery FAB, and collapsible `QuotaDynamicIsland`.
  - Added an in-chat 2×2 `MultitaskSwitcherOverlay` with persisted grouping preference (`multitask_grouping`) and inline open prompt alerts on `AgentCard` that jump directly to `PromptSheet`.
- **Chat & Agents Search Highlighting & Navigation**:
  - Full-thread chat search now highlights matching text in amber/yellow (`LocalSearchHighlight`), displays a live `1/N` match counter, and provides `↑`/`↓` previous/next navigation with auto-scroll; Agents search highlights matches across both List and Gallery cards.
- **Quick `/term` Key Bar**: Added a collapsible quick terminal key bar in `ChatComposer` for external terminal agents.
- **Adaptive Tablet & Foldable Master-Detail Layout**: Added split-pane master-detail navigation and `NavigationRail` for wide viewports with synchronized selection cleanup on agent forget and session switches.
- **Live Dev Server Ports (`devPorts`)**: Displays active dev server port chips in chat with quick copy and open actions.
- **PC-to-Mobile File Export (`host.file_export`)**: Added file export and download actions in `DiffSheet` and `ChatTopBar`, KMP binary blob download (`RelayHttpClient.downloadBlob` via OkHttp and `NSURLSession`), off-main zero-copy SHA-256 integrity verification, and gating on redacted, offline, and read-only agents.

### Fixed
- **Split-Pane & Navigation Safety**: Cleared stale split-pane selections when forgetting agents from both split and compact `AgentsScreen`, when switching paired sessions, and guarded blank launchers on `supportsQuickTerminalBar`.

## [0.9.7] - 2026-11-26

### Fixed
- **Lossless Chat History Resync & Room Persistence**:
  - Updated `ChatSyncPolicy.subscribe` to request a full history replay (`sinceSeq = null`, `epoch = null`) when `needsResync` is set after a sequence gap instead of sending the post-gap `lastSeq`.
  - Updated `ChatReducer.applyHistory` to reset `lastSeq` on full snapshot/resync replays so events filling a gap are never dropped, and aligned `liveFromSeq` handling with the relay's inclusive semantics.
  - Fixed `ChatDao.replaceHistory` so empty incremental resumes no longer delete the last persisted event at `seq == liveFromSeq`, and computed `snapshotSeq` in `ChatRepository.persistHistory` strictly before the earliest event so reopening a chat preserves all events between snapshot and `liveFromSeq`.

### Improved
- **Low-Power Multiplatform Agent Card Animations (Android & iOS)**:
  - Restored the `working` orbiting comet, `waiting` amber pulse, and slow `done` emerald breathing glow using a single shared draw-only throttled clock (`33 ms` / ~30 fps for active states, `66 ms` / ~15 fps for `done` slow breath), `Modifier.preferredFrameRate`, zero per-frame allocations via `drawWithCache`, and automatic foreground/lifecycle pause across Android and iOS.
  - Kept animations active under Battery Saver / Low Power Mode while continuing to respect system Reduce Motion (`animator_duration_scale == 0` / `UIAccessibilityIsReduceMotionEnabled`) and severe thermal throttling.

## [0.9.6] - 2026-11-25

### Added
- **Image Attachment Preview, Optional Free-Form Crop, 90° Rotation & Sent Image Thumbnails**:
  - Opening an image from the picker now shows an interactive `ImagePreviewCropDialog` with an optional free-form crop box, corner drag handles, 90° clockwise rotation, and direct send-without-crop option; staged thumbnails in the composer can also be tapped to preview, rotate, or re-crop before sending.
  - Sent user chat bubbles now render cached inline image thumbnails with tap-to-inspect preview and on-demand blob download fallback.
- **iOS Native Networking & Crypto Bridges**:
  - Bridged Apple `CryptoKit` AEAD encryption and `NWPathMonitor` reachability in iOS targets, plus App Lock, `loadArchived`, push/redaction/QR parity, and NSE Keychain isolation.

### Improved & Fixed
- **Performance & Battery Optimization**:
  - Eliminated unnecessary background radio wakeups, aligned WebSocket heartbeats, fixed network ping-pong, released 120Hz LTPO frame locks when idle, optimized cold-start crypto, Room v4 batching, `ImageDecoder` attachments, markdown rendering, recompositions, and off-main mesh layout synchronization.
- **4R Hardening & Reliability**:
  - Moved HTTP body reads off the Main thread, hardened cold-start biometrics, attachment crop job ownership/cancellation temp cleanup, atomic blob downloads, stream key settlement, and dispatcher locking.

## [0.9.5] - 2026-11-15

### Added
- **Home Control Deck, Compact Agent Cards & Floating Quota Island**:
  - Redesigned the Home header into a compact `AgentsControlDeck` with an elevated single-line machine selector/stats block and compact `QuotaDynamicIsland` pill bar.
  - Refined `AgentCard` density and visual polish (`RpShapes.card` at `14.dp` with `20.dp` kept for the floating quota island, compacted Row 1 controls, unified single `FlowRow` with model/mode alongside status chips, and removed `herdr` card tags while keeping `herdr` details in `InfoDialog`).

### Fixed
- **Chat Header, Composer Ergonomics & Bottom-Anchor Scroll**:
  - Displayed **`Proyecto · <topic>`** prominently in `ChatTopBar` without repeating the folder name in the secondary subtitle row.
  - Moved the quick slash-command (`>_`) toggle into the chat overflow menu (`Comandos rápidos (/)`) and placed `Interrupt` directly in the composer action button while active (keeping mic access inline inside the input field).
  - Kept bottom-anchor auto-scroll pinned reliably on incoming chat updates and localized tool labels.

## [0.9.4] - 2026-11-14

### Added
- **Interactive Synthetic Subagent Node Detail in Mesh**: Wired both `SharedAppController.selectMeshNode` and Android `MeshViewModel.onNodeClick` through `resolveMeshNodeDetailTarget` so tapping synthetic `"sub:..."` child nodes opens `MeshNodeDetailSheet` with focused subagent telemetry (`agent`, `status`, `model`, `duration`, `tokens`, `toolCalls`, `turns`, `tools`, `thinking`, `result`, `error`), hides parent TODOs/recent-comms noise without firing invalid `/comms` fetches, preserves `subagente.model` on synthetic layout nodes, and routes `"Abrir chat"` directly to the parent agent chat.
- **Enriched Parent Subagent Cards**: Displayed `model`, `turns`, `toolCalls`, and formatted/truncated `result`/`error` details cleanly across subagent cards in normal parent detail sheets.

## [0.9.3] - 2026-11-14

### Fixed
- **iOS Build & Multiplatform ULID**: Replaced unresolved `QOS_CLASS_UTILITY` with `DISPATCH_QUEUE_PRIORITY_DEFAULT` in `UrlSessionSocketDriver` and moved `Ulid` into `:protocol` `commonMain` backed by `expect`/`actual` `platformRandomBytes` across JVM and iOS.
- **Mesh Wire-Order Test Determinism**: Awaited initial `ConnState.Connected` observation in `MeshRepositoryWireOrderTest` so startup observer callbacks do not race test assertions.

## [0.9.2] - 2026-11-14

### Security
- **Biometric & Lock Enforcement**:
  - Implemented `IosBiometricAuthorizer` using `LocalAuthentication` (`LAContext`) with a 5-minute grace window invalidated on backgrounding, and wired `appLock` (`LockScreen`) gating into `SharedAppController` and `RemotePiApp`.
  - Required biometric confirmation unconditionally for `Delivery.TYPED` in `SharedAppController`, guarded background quick-action broadcasts when locked (`KeyguardManager.isDeviceLocked`) and `terminalWait` commands on Android, and attached `VISIBILITY_PRIVATE` `publicVersion` redaction.
  - Hardened `normalizeRelayUrl` against public cleartext `http://`, replaced non-CSPRNG IDs with `Ulid.new()`, hardened `SecretStore` error handling + corrupted-keyset recovery, set `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` + `rp_nse_muted_agents` clearing on iOS Keychain, and sanitized attachment filenames.

### Fixed
- **Optimistic Reconciliation, Delivery & Shared UI Parity**:
  - Preserved unreconciled `UserMsg` items (`local:`, `ack:`, `failed`) across non-epoch-changing snapshot updates in `ChatReducer`, bounded short suffix matches, pruned `localSent`, transitioned HTTP/WS `Ok` sends cleanly to `ack:`, cleared `working` on offline `Queued`, and buffered `(AgentEvent, Long)` updates without clobbering concurrent state.
  - Updated `SharedChatScreen` to consume `chatState.display`, preserve/normalize `AGENTS_UPDATE` fields, show connection/`terminalWait`/`readOnly` banners, wire `ArchivedAgentsRoute`, keep `"Pensando…"` visible across `ack:` transitions until settled, and fix `MeshCanvas` gesture bounds and draw-scope animations.
- **iOS APNs Extension & Android Push Lifecycle**:
  - Embedded `NotificationService.appex` in `iosApp/project.pbxproj`, added `criticalAlways` and `isRawJsonOrCode` filtering in `ServiceExtension.swift`, and added dynamic APNs environment + ping/close handling in `UrlSessionSocketDriver`.
  - Reconciled `workingNotifIds` across `DirectPushService` and Room, cancelled stale working notifications on disappear/`PushKind.ERROR`, scoped staged attachment cleanup to `toUpload`, and cleared drafts/cache on sign-out.

## [0.9.1] - 2026-11-12

### Added
- **Terminal (Azul y Oscuro) Theme**:
  - Added `TERMINAL_BLUE` (`Terminal (Azul y Oscuro)`) theme alongside `Terminal (Verde y Oscuro)` (renamed from `Moshi (Verde y Oscuro)`).

### Fixed
- **Chat Delivery & Optimistic Reconciliation**:
  - Transitioned positively ACKed optimistic messages from `local:` to `ack:` so `expireOptimisticSends` never marks delivered messages as failed after 30 seconds.
  - Reconciled optimistic mobile bubbles with incoming transcript messages that have a pre-existing PC terminal draft prefix, replacing the bubble in place instead of leaving a duplicate.
- **Done State & Archived Pill UX**:
  - Cleared stuck `working` / `"Pensando..."` indicator when an agent settles into `done` (`Completado`).
  - Integrated the `"Archivados"` pill into `AppHeader`'s trailing slot for cleaner hierarchy.
- **iOS Relay & Layout**:
  - Removed the diagnostic red box, fixed `/ws/app` WebSocket URL construction, and respected status bar insets on iOS.

## [0.9.0] - 2026-11-11

### Added
- **Agent State Visual Language (working / done / blocked / idle / waiting)**:
  - Each agent state renders its own card treatment instead of one generic border: electric-cyan animated border for `working`, emerald breathing glow for `done`, amber warning pulse for blocked or prompted agents.
  - Working agents also render an orbiting comet border, and a newly invoked agent auto-scrolls into view in the agents list.
  - Animations stay enabled under battery saver (`Motion.android.kt`), which previously froze the working border into a static outline.
- **Session Context & Model Telemetry**:
  - `AgentSummary` and Herdr tab metadata carry `contextTokens`, `contextWindow`, and `contextPercent`, parsed from the Herdr tab id format `#NNNN[~done][@tokens/window]|tabId` (`parseHerdrTabMeta`).
  - The chat header renders a compact telemetry strip: context percentage chip, `LinearProgressIndicator` bar (warning at 60%, error at 85%), and compact token counts via `formatCompactTokens` (`1.2M`, `45k`, `999`).
  - Model label and thinking level stay in the strip only when no context telemetry is available, so the header never shows a redundant row.
  - Top-bar session progress indicator plus a tappable info breakdown.

### Changed
- **Stable Herdr Agent Ordering**:
  - With Herdr-provided agents the list preserves Herdr's exact visual order (`#NNNN|tabId`) instead of re-sorting on `lastSeenAt` or state changes; agents with pending prompts (`openPromptCount > 0` / `waiting_input`) are pinned above that order so they never scroll out of reach.
  - Non-Herdr setups (Pi standalone, tmux) keep attention-first ordering: prompt > working > idle, tie-broken by the most recent `lastSeenAt`.

### Fixed
- **Notification Previews No Longer Leak Raw Payloads**:
  - `NotificationFactory` drops `activeTask` previews that are raw JSON or fenced code blocks (`isRawJsonOrCode`) and filters those lines out of multi-line previews, falling back to topic/project text instead of printing `{"..."}` in the shade.
  - Herdr tab ids are stripped of their metadata prefix before they reach the UI (`cleanHerdrTabId`).

### Requires
- **Rp-relay >= 0.8.0** and **Rp-plugin >= 0.4.0** (unchanged). Context telemetry is additive: a relay or plugin that does not emit it simply renders no telemetry strip.

## [0.8.0] - 2026-11-09

### Added
- **Android 16 / One UI 8 Promoted Live Activity (`ProgressStyle`) Notifications**:
  - Full 3-line rich ongoing notification layout (`title` assistant output preview, `subText` project/branch/machine, `text` user prompt & task completion) with segmented progress bar using `android.app.Notification$ProgressStyle` and `FLAG_PROMOTED_ONGOING`.
  - Unified multi-agent working notification aggregating multiple simultaneous agents into one Live Activity card (`⚡ N agentes activos · <Project>: <task>`) with bullet summaries.
  - Mutual exclusion between `WORKING_TAG` and `SETTLED_TAG`, preventing stale notification stacks.
  - Reused `DirectPushService` slot (`id=4200`) as the Live Activity host to eliminate duplicate ongoing notification cards in One UI.
- **Competitor Battery & Thermal Optimizations**:
  - Smart Pocket Standby / Auto-Sleep detecting `ACTION_SCREEN_OFF` and sleeping direct WebSockets during inactive periods.
  - Single-socket foreground multiplexing suspending `DirectPushService` WebSocket while in the interactive foreground.
  - No-op `AgentSummary` upsert elision in Room DAO.
  - Capped background `MeshCanvas` at 30 FPS, replaced 120Hz continuous card rotation with 1Hz pulsing, and added `graphicsLayer` isolation.
- **Chat UX, Slash Commands & Telemetry**:
  - Full launcher-aware slash command catalog with descriptions and automated trailing space insertion.
  - In-chat search and tool-type filters.
  - Active agent quick-switcher in chat screen header.
  - Live Git dirty (`*`) state tracking and `activeTask` real-time tool telemetry.

### Requires
- **Rp-relay >= 0.8.0** and **Rp-plugin >= 0.4.0**.

## [0.7.0] - 2026-11-08

### Added
- **Unified KMP/CMP Architecture (`:data-core` & 17 Shared Ports)**:
  - Extracted `:data-core` multiplatform module with Room KMP (`RpDatabase`, `MIGRATION_2_3`), `SettingsStore` (`DataStoreSettingsStore` / `KeyValueSettingsStore`), `SecretStore` (`EncryptedKeyValueSecretStore` + `SecretStoreIos`), `PushEnvelopeCrypto` (`CommonPushEnvelopeCrypto` + pure-Kotlin `Aes256Gcm`), `HostGateway`, `AgentsGate`, `PromptSheetGate`, `AttachmentsGate`, `ChatSessionGate`, and `BiometricAuthorizer`.
  - Preserved in-place Android upgrade compatibility from v0.6.1 (Room v2→v3, Tink Keystore encrypted session credentials, and DataStore settings).
- **Full 5-Screen iOS & Multiplatform Application Shell (`RemotePiApp`)**:
  - Wired `IosAppScope` and `SharedAppController` in `:shared-ui` to drive Onboarding/Pairing, QR Scanner (`QrScannerView` via AVFoundation on iOS and CameraX/MLKit on Android), Agents, Agent Mesh, Pending Prompts, Settings (Machines, Devices, Notifications, Security, About), Live Chat (`ChatSession` + `ChatSessionRegistry`), New Agent creation, Prompt Bottom Sheet, and Git Diff Sheet.
  - Added `IosKeychainStoreBridge` and Swift `Security.framework` backing in `iOSApp.swift` with shared Keychain access group (`$(AppIdentifierPrefix)$(CFBundleIdentifier)`) and automatic fallback on unsigned simulator runs (`errSecMissingEntitlement`).
- **iOS Native Networking & Encrypted APNs Push Extension**:
  - Added `UrlSessionRelayTransport` and `UrlSessionSocketDriver` in `:relay-client/iosMain`.
  - Added `IosPushRegistrationBridge` with lowercase hex APNs device token formatting and `DEFAULT_APNS_ENVIRONMENT` validation.
  - Added `NotificationService` app extension (`ServiceExtension.swift`) decrypting `{k,n,c}` push payloads using `CryptoKit.AES.GCM` (AAD `rp1`), reading `pushKey` and `mutedAgents` from the shared Keychain access group, and deduplicating by `promptId`.
- **Adaptive Window-Size Layouts**:
  - Added `org.jetbrains.compose.material3.adaptive:adaptive:1.3.0` to `:shared-ui` for phone, tablet, foldable, and iPad layouts.
- **Chat UX, Moshi Theme & Unified Text Selection**:
  - Added `Moshi (Verde y Oscuro)` (`moshi-dark`) theme option alongside the existing Cute, Sexy, and Dynamic themes, with theme-tinted tool pill borders, icons, and inline code badges.
  - Opened `🧠 Razonamiento` blocks by default in inline italic style for immediate reasoning visibility.
  - Unified chat text selection under a single `SelectionContainer` in `MessageList`, added a code block header bar with language label and one-tap `Copiar` button, and added a `Seleccionar` modal dialog next to `Copiar` on assistant messages.

### Fixed
- **Mesh Subscription Deadlock & Wire-Order Inversion (`D-2`)**:
  - Decoupled `MeshRepository.subscriptionLock` from `RelayConnection.send` and added a monotonic `decisionSeq` + `sendLock` gate so reconnect observer resubscribes never deadlock or overtake newer subscribe/unsubscribe decisions.
- **Archived Agents Route Accessibility (`D-1`)**:
  - Promoted `ArchivedAgentsRoute` to public `@Serializable` in shared `Routes.kt` and verified round-trip serialization across all 18 route types.
- **Robolectric Cross-Test `SQLiteConnectionPool` Teardown Leak (`L36`)**:
  - Cancelled and joined `viewModelScope` and repository/harness `CoroutineScope` jobs before closing in-memory Room instances in unit tests.

### Requires
- **Rp-relay >= 0.7.0** (for iOS APNs push support; **>= 0.6.1** for Android) and **Rp-plugin >= 0.3.0**.

## [0.6.1] - 2026-10-29

### Fixed
- **A failed close now says why.** Every close error that was neither `not_found` nor
  `agent_close_unsupported` collapsed into the same mute banner and discarded the reason the relay had
  already sent. The banner now carries it: `No se pudo cerrar el agente: herdr no pudo cerrar el panel:
  pane_not_found`. The archive fallback is deliberately not widened: `herdr_unavailable` still fails,
  because the pane may still be alive and archiving then creates the ghost agent this lifecycle work
  exists to prevent. A failed close leaves the local row untouched.
- **Forgetting an agent whose pane is already gone succeeds.** This is what unlocks it for the user,
  and it needs **Rp-relay >= 0.6.1**: against relay 0.6.0 the relay turns `pane_not_found` into
  `conflict`, so the agent stays impossible to forget.

### Requires
- **Rp-relay >= 0.6.1** and **Rp-plugin >= 0.3.0**, both as GitHub releases. Neither package exists on
  npm (`@j3pf/rp-relay` and `@j3pf/pi-rp` return 404), so pointing anyone at npm sends them to a 404.

## [0.6.0] - 2026-10-29

### Added
- **Subagent Nodes in the Agent Mesh**: A subagent that is `running` or `working` is now a real diagram
  node, one level below its agent, positioned by the existing tidy-tree engine. Finished subagents
  (`done`, `completed`, `error`, `stopped`) stay as compact pills on the card, and any unrecognised
  status also stays a pill instead of inventing activity. Node ids are a stable hash of the task id, so
  no raw id ever reaches the diagram.
- **Review Consent Surface**: Provider review prompts with `danger: high` get their own surface: the
  terminal body is rendered verbatim in monospace with horizontal scroll (no reflow, no truncation),
  the three options keep their declared `Effect:` text in provider order, the session-wide option is
  labelled as such, and dismissing sends `{cancelled:true}` instead of a silent rejection.
- **Archived Agents**: Agents closed in Herdr are archived in the app and listed in their own screen;
  purging is only ever an explicit human action, and a failed fetch renders an explicit error with
  retry rather than an empty list.
- **iOS CI and TestFlight Workflow**: A macOS job pins a minimum Xcode version, fails loudly when none
  qualifies, and proves compile, install and launch on an arm64 simulator. A manual TestFlight workflow
  documents its eight secrets and refuses to archive when one is missing.

### Changed
- **Notification lifecycle**: answering a prompt from a push removes the notification instead of
  leaving a copy that reappears when the app opens.
- **Identity**: new launcher and status-bar icon, a caret with a node.
- **Agent lifecycle sync**: closing an agent in Herdr closes it in the app, because the app now
  consumes the relay's lifecycle frames and not only snapshots.

### Fixed
- iOS simulator builds aborted with `Unknown iOS simulator arch: 'x86_64'` on every destination that has
  no active architecture. The project now excludes the x86_64 simulator slice it never had, instead of
  relying on arch flags per command.

### Removed
- Five unused string resources (`chat_msg_failed`, `chat_msg_retry`, `action_abort`, `diff_no_changes`,
  `diff_request_adjustment`). `lintDirectDebug` goes from 8 issues to 3; the remaining three are the
  AGP 9.4.1 to 9.5.0 notices, documented rather than silenced.

### Requires
- **Rp-relay >= 0.6.0** and **Rp-plugin >= 0.3.0**, both as GitHub releases. Neither package exists on
  npm (`@j3pf/rp-relay` and `@j3pf/pi-rp` return 404), so pointing anyone at npm sends them to a 404.

## [0.5.0] - 2026-10-21

### Added
- **Corporate Org-Chart Layout ("Organigrama Mixto")**:
  - Implemented pure Reingold–Tilford / Walker tidy-tree algorithm in `MeshLayoutEngine`: parent centered horizontally above children, same depth = same horizontal row, mathematical collision avoidance.
  - Multi-root support displaying unparented peer orchestrators and solo agents side by side on row 0 without floating orphan nodes.
  - Compact vertical bullet lists for leaf children hanging under their manager node when exceeding the leaf threshold or available row width.
  - Orthogonal connectors with horizontal bus routing in inter-row channels and single vertical spine for leaf lists.
  - Sane pan/zoom with auto-fit scale down to 0.4x and a visible floating "Recentrar" action button with refresh icon in the viewport.
  - TalkBack accessibility hierarchy semantics announcing reporting structure (e.g. `"X, reporta a Y"`).
  - Roborazzi visual golden screenshots for multi-root and 4-level deep corporate tree scenarios, and contact sheet generation.
- **Dynamic Slash Command Catalogs** (contributed by Luis Eduardo Chacón Wilches):
  - Added launcher-aware slash command catalog for Pi, Antigravity, Claude, Gentle Shell, and generic Shell with argument sub-suggestions.
- **Floating Connection Banner** (contributed by Luis Eduardo Chacón Wilches):
  - Elevated floating pill banner for relay connection states with pulsing status dot.
- **Navigation Transitions & Predictive Back** (contributed by Luis Eduardo Chacón Wilches):
  - Smooth tab-switching and detail slide transitions; enabled Android 13+ predictive back callback.
- **Chat Density & Spacing Controls** (contributed by Luis Eduardo Chacón Wilches):
  - Chat message spacing preferences (`Compact`, `Normal`, `Relaxed`), chat font scale, full-width thinking blocks, and docked quota bar.



### Fixed
- **Test Determinism (no user-facing changes)**:
  - Made `PromptsRepositoryTest`, `RelayConnectionTest`, and `MeshRepositoryTest` coroutine scopes deterministic with `UnconfinedTestDispatcher` and `runTest`.
  - Eliminated wall-clock polling timeouts (`withTimeout(5000)`) under CPU contention, awaiting exact flow state conditions.

## [0.4.0] - 2026-10-18

### Added
- **Modern Agent Cards (Spec S2)**: Replaced bare circle nodes with rich agent cards featuring:
  - Avatar showing the first alphanumeric character of the display name in uppercase (or `A` if none), tinted with machine color.
  - Human display names and secondary context line (`machine · branch/model`).
  - A role badge on the orchestrator card only; subordinate and solo-agent cards have no role badge. `Subagente` is a role label, and subagents render as attached chips on their parent card.
  - Status dot with live state label (`Trabajando`, `Inactivo`, `Desconectado`, etc.).
  - Single-line current activity preview (`node.activity` or `node.todos.current`).
  - TODO progress indicator showing completed and total tasks.
  - Attached subagent chips with real-time running spinners and status tags.
- **Hierarchical Top-Down Layout (Spec S2, S3)**:
  - Redesigned `MeshLayoutEngine` from radial rings to top-down hierarchical flow: Orchestrators at top, subordinates below.
  - Strict bounding-box collision avoidance ensuring cards never overlap for 1..12 agents.
  - Viewport-aware layout adapting dynamically to measured viewport width and height across 360dp, 411dp, landscape, and tablet screens.
  - Mesh viewport recomputation is skipped when the size is unchanged (contributed by Luis Eduardo Chacón Wilches); changed measured card heights still trigger recomputation.
  - Cards have a minimum readable width of 180dp; heights are measured at runtime with an estimate fallback.
  - Auto-fit uses scale 1.0 in landscape viewports at least 600dp wide, otherwise fits when possible with a 0.65 scale floor. If the graph still exceeds the viewport, it is top-anchored with 16dp padding and can be reached by pan/zoom.
  - In landscape layouts below 500dp height, `Máquinas` and `Grupos` filters share one horizontally scrolling row.
  - Viewport clipping keeps the canvas below filters and above the live strip.
- **Real-State Motion System (Spec S2)**:
  - Shimmering border glow and typing activity dots on working agents.
  - Animated spinners on running subagents.
  - Orthogonal bus connectors routed through row gaps; particles travel along the connector for in-flight communications, with dashed styling for pending asks. A quadratic curve is used only as a fallback for non-hierarchical edges.
  - Quiet idle state with no redundant frame redraw loops when no agents are active.
  - Full respect for `LocalReducedMotion` and system `ANIMATOR_DURATION_SCALE == 0`.
- **Display Name Formatting & ID Sanitization (Spec S1)**:
  - Centralized pure display-name engine resolving `node.name` → `basename(cwd)` → `"Agente"` fallback.
  - Treats raw UUIDs, truncated UUIDs with ellipsis, and `subagent-chat-<hex>` identifiers as missing in UI views.
  - Disambiguates duplicate agent names with machine names or sequential numbering.
  - Sanitizes group chips, machine chips, live strip, conversation headers, and accessibility descriptions.
  - Mesh group filter chips prefer human relay group labels with orchestrator fallback and precomputed label lookups (contributed by Luis Eduardo Chacón Wilches).
  - Added collapsed "Detalles técnicos" section in node detail bottom sheet with one-tap copy action for raw agent, machine, group, and parent IDs.
- **Comprehensive Visual & Functional Tests (Spec S5)**:
  - Roborazzi screenshots covering 1 agent, 4 agents (Omarchy + Croma scenario), and 12 agents across themes (Cute, Sexy, Omarchy × Light/Dark) on 360dp, 411dp, and tablet viewports.
  - Pure layout engine unit tests asserting zero bounding-box overlaps and viewport containment.
- **Chat Active Thinking Level & Slash Commands**: Show active thinking level in chat header and agent info dialog (`model · thinkingLevel`), and support uppercase slash command prefixes (e.g. `/Thinking`).
- **Localized Mesh Timestamps**: Conversation date/time formatting follows the device locale and time zone (for example, Spanish formatting on Spanish-language devices).
- **Chat Code Highlighting**: Syntax highlighting runs asynchronously off the main thread and selects its dark-mode palette from the app theme surface luminance.
- **Kotlin Formatting**: Added the ktlint Gradle plugin 14.2.0; `./gradlew ktlintCheck` verifies formatting.
- **Deprecated API Migrations**: Migrated deprecated APIs across app and test code:
  - `hiltViewModel()` to `androidx.hilt.lifecycle.viewmodel.compose`.
  - `LocalClipboardManager` to `LocalClipboard`.
  - Room `fallbackToDestructiveMigration(dropAllTables = true)`.
  - Compose tests from `createComposeRule()` to `junit4.v2`.
  - Tink keyset serialization/parsing from `CleartextKeysetHandle.read` to `TinkJsonProtoKeysetFormat.parseKeyset`.
- **Lint Configuration**: `OldTargetApi` is disabled because target SDK 36 is intentionally retained to avoid Android 17 behavior changes; `ObsoleteSdkInt` is disabled because `mipmap-anydpi-v26` is required by AGP for adaptive icon packaging.
- **Notification Permission Guards**: `NotificationFactory.canNotify()` checks the Android 13+ notification permission and whether notifications are enabled before posting.

### Removed
- Dead legacy circle drawing code in `MeshCanvas.kt` (`drawNode`, `drawTodos`, `wrapText`, `ellipsize`).

---

## [0.3.4] - 2026-10-16
### Added
- Contextual suggestions and autocomplete for slash commands (`/model`, `/thinking`).
- Interactive select bottom sheets for parameterless model and thinking commands.

## [0.3.3] - 2026-10-16
### Added
- Room v2→v3 database migration preserving theme and agent task states.
- Direct peer conversation history opening from agent detail sheets.
- Intelligent group filtering based on selected machine.

## [0.3.2] - 2026-10-16
### Fixed
- `LenientLongSerializer` supporting decimal numbers and timestamps from relay.
- Tolerant list deserialization for mesh nodes, edges, groups, and subagents.

## [0.3.1] - 2026-10-16
### Fixed
- Object wrapper unwrapping in `RelayApi` for devices, machines, and open prompts.
- Explicit null serialization for `MeshSubscribe` on "Todas" machine filter.
- Timeout (10s) and HTTP fallback for websocket mesh subscription.

## [0.3.0] - 2026-10-16
### Added
- Complete UI refresh with centralized design tokens (`RpSpacing`, `RpShapes`, `RpGlows`, `RpGradients`).
- Bottom-anchored chat reverse layout with floating jump-to-latest button.
- Initial Roborazzi screenshot test suite.

## [0.2.0] - 2026-10-16
### Added
- Initial Agent Mesh screen with topology diagram, live strip, and bottom sheets.
