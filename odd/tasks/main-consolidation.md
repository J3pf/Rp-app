# Feature: main consolidation + production onboarding (Rp-app)
Branch: starts from `feat/modo-directo` @ `b2686eb`; target `origin/main` @ `b3e9ce9`.
Phase 1 (discovery) is **closed**, and Phase 5 (production onboarding) plus the E2E channel repair work below are **authorized for implementation**. Third and last repo in the integration order (Rp-relay → Rp-plugin → Rp-app).

## Specs

S1 "debemos pararnos en main o la rama principal remota de cada proyecto y traer los cambios que no tengamos en el remoto" — work starts from `origin/main` of each repo, and every change that exists only outside `origin/main` in this repo is either brought into main or explicitly archived. Never the reverse (no main commits are moved onto a feature branch as the end state).

S2 "teniamos una funcionalidad en construccion pero nuestro equipo tuvo que subir ajustes y estas ramas de mejora y facilidad de conexion quedaron atras" — every branch with at least one commit outside `origin/main` receives a proven disposition: MERGE (real product work goes to main), SUPERSEDED (main already implements it; the main commit is named), or ARCHIVE (experiment/diagnostic; written reason why production must not take it). No branch is left unclassified. Branches with zero commits outside `origin/main` are recorded as already contained.

S3 "luego de que quede validado que todo quedo correcto" — a branch's work counts as landed only after the verification suite for the touched modules runs green on the integrated result: `./gradlew assembleDebug test` plus the per-module tasks in `AGENTS.md` (`:protocol:test`, `:relay-client:jvmTest`, `:shared-ui:jvmTest`, `:app:testDirectDebugUnitTest`, `:app:lintDirectDebug`). A green claim must quote real command output.

S4 "se debe mejorar el onbording de la app, para que este lista para salir a produccion" — after S1–S3 complete, the app gets a guided onboarding (welcome → pair via v2 QR → pick project → first chat) plus a production checklist. Owner scoped this as a later phase; it is planned here, not implemented in Phase 1.

S5 "Después de que Rp-relay aterrice un protocolo v2, los fixtures versionados de la app se re-sincronizan desde relay main" — the versioned relay contract copy under `protocol/src/test/resources/fixtures/relay/` is regenerated with `scripts/sync-fixtures.sh <rp-relay clone>` and committed in the same unit that consumes the new types. The enforcing CI job is `CI → protocol` (`.github/workflows/ci.yml`), step "Fixtures del relay (contrato)", which clones `j3pf/rp-relay` main, runs the script and fails on any diff in that directory.

S6 Phase 1 is discovery only: no source edits, no commits, no merges, no rebases, no pushes, no tags, no branch deletions, no releases. If a change looks necessary, it is reported as a finding instead.

S7 Technical artifacts (this document, code, commits, PR text) are written in English.

S8 ARCHIVE means documented and retained: the branch is never deleted, local or remote. Its written reason must state both halves honestly — capability parity with main, AND the engineering value that is lost — so a future reader sees a real loss, not a cleanup. The dispositions and their evidence live in §Dispositions.

S9 Nothing is discarded in Phase 1: the stash, the dirty `iosApp/iosApp.xcodeproj/project.pbxproj` and every archived branch stay where they are until the owner authorizes a specific action.

## Finding E2E-1 — the sealed channel is unreachable in production

Recorded 2026-12-03, verified independently at `aa16241`. This block exists because the finding
lived only in a chat message, and it outranks every task in this document.

**The one sentence.** `E2eContentHub.resolve(type, body, id)` is the only entry point that feeds the
machine and agent key directory — `E2eContentHub.kt:76-77` runs `active.observe(type, body)` and then
`active.unsealEnvelope(...)`. Nothing in production calls it. A grep for `resolve(` across
`app/src/main`, `shared-ui/src`, `relay-client/src` and `data-core/src/commonMain` returns only
`SlashCommandCatalogs.resolve(agent)`, an unrelated function; `unsealEnvelope(` appears only at
`E2eContentHub.kt:77` and in tests.

**Why that matters, consequence by consequence.**
- `sealForAgent` seals only when `agents[agentId]` and `machineKeys[...]` were populated by `observe`
  (`E2eContent.kt:205`). They never are, so it returns `TextOrSealed.Clear` **on Android too**, even
  though `ChatRepository.kt:401` passes the sealing lambda. The lambda is present; its precondition
  is unreachable.
- `advertisedCaps()` returns `["enc1"]` whenever `codec != null`, i.e. whenever an identity exists —
  so this app tells the relay it can open sealed content while it cannot. That is not only a false
  claim: the relay routes sealed prompts to a device that will drop them, so the user's own prompt
  disappears. **This does not ship.**
- `PushRouter.kt:79` decrypts push payloads through `current()?.contentKey(keyId)` against the same
  never-fed directory, so the sealed-push path cannot decrypt either.

**The surfaces that leak, none of which a fix scoped to `UserMessage.text` would cover.**
- `UserMessage.text` on the iOS surface: `MainViewController.kt:9` -> `RemotePiApp.kt:1155` ->
  `SharedAppController.kt:1475/1514` -> `ChatSession.kt:181/189` -> the policy at
  `SharedAppController.kt:484-493`, built without `sealText`, falling back to the `Clear` default at
  `ChatDeliveryPolicy.kt:39-40`. The same instance replays the outbox at `:673`.
- `UserMessage.text` on Android goes through the sealing lambda, but see above: it degrades to
  `Clear` for want of a directory.
- **Prompt free-text answers are plaintext on both platforms**: `Answer.text: String?`
  (`protocol/.../Models.kt:352-355`), sent from `SharedAppController.kt:1372` and `:1389-1396`, and
  by the Android `AnswerWorker`.
- **`AttachmentRef` metadata** (filename, MIME, blobId) travels unsealed inside the same
  `UserMessage`. Dormant on iOS only because its pickers are no-ops (`RemotePiApp.kt:1148-1150`).
- `PromptActionReceiver.kt:187` (Android notification reply) is the one path that attempts to seal,
  and it too degrades to `Clear` for want of a directory.

**What the outbox holds**, because it decides where a fix belongs: a built `UserMessage`, sealed or
`Clear` at enqueue time (`ChatDeliveryPolicy.kt:58-68`, `:109`). On iOS the outbox is an in-memory
map (`SharedAppController.kt:350`, written `:406`), so nothing persists across a restart and there
are no plaintext rows in an iOS database. Android writes real rows
(`data-core/.../db/Entities.kt:122-130`, written `ChatRepository.kt:144-152`); a row written `Clear`
replays `Clear`, and sealing before `putOutbox` is the only placement that covers new sends, the
queue and the replay at once.

**How this was verified, and a correction owed to the record.** An independent verifier audited the
whole claim from the code and returned CONFIRMED, hop by hop. I had written "Android seals" before
that audit; it was true of the wiring and false of the effect, because I verified the presence of a
call instead of the reachability of its precondition. The same error had already produced a wrong
claim earlier in this session, caught that time by a check that actually ran.

**Release consequences, in the two sentences the notes must carry.**
- The channel is **not** end-to-end today, on either surface, and the notes must not say otherwise.
- The app will not claim `enc1` until it can actually open sealed content; until then the honest
  advertisement is none.

**Status.** HOLD. `aa16241` does not land as it stands. The release-shape decision — wire the
directory and then seal as one gated unit, wire first and delay the tag, or ship the honest `enc1`
gate alone — belongs to the owner and is not decided here.

## Phase 5 — production onboarding (specs approved, implementation authorized)

Numbering note: the orchestrator asked for "S13+"; this document holds S1–S9, so the onboarding specs are **S10–S17**. No numbers are skipped.

S10 **Extend, never duplicate.** The guided flow lives inside the existing surface — `shared-ui/src/commonMain/kotlin/dev/j3pf/rp/ui/onboarding/OnboardingContent.kt` (`OnboardingContent`, `PairContent`), `OnboardingModels.kt` (`PairUiState` grows a step model), `QrScannerView.kt` with its `iosMain`/`androidMain`/`jvmMain` actuals, and the Android host `app/src/main/java/dev/j3pf/rp/ui/onboarding/OnboardingScreens.kt`. A second onboarding screen beside the existing one is a rejection, not a variant. Ordered steps: welcome → scan v2 QR → pair (direct or relay) → pick where to start → first chat.

S11 **The central step is direct-mode pairing, not a tour.** The QR is read with the shared `PairingQrParser` (`:data-core`); `k=direct` requires a 22-char base64url `f`, which is pinned as `Session.fingerprint`, and `endpointKind` travels with it into the session. A v1 QR pairs as relay. The pair screen shows the endpoint kind and the fingerprint it is about to pin, before pairing. **Capabilities are negotiated explicitly** (`enc1` in `caps`, per agent and per device) and never inferred: advertising `enc1` does NOT mean every frame received is openable, and the envelope `v` is **informational only** — it is never read as a feature set. Both facts come from an independent relay verification (L17) and are being corrected on the relay side; the app must be correct either way. The shipped relay contract (L18, relay main `1084145`) gives three distinct content shapes the pairing step must handle without a fourth guess: (i) a **sealed body** for a device that advertised `enc1`; (ii) a **content-free variant** of `prompt.opened` for a peer that did not — title only, `message` null, `options` empty, `redacted` true; (iii) **no `push[]` map at all**, on any connection. A `redacted` agent never receives a sealed body.

S12 **Every pairing failure has its own state, message and retry path**: relay unreachable, invalid/unreadable QR, fingerprint mismatch, expired or already-used pairing code. A fifth state covers content rather than pairing: **sealed content received without the capability to open it** (no device key, or a machine key not yet known) degrades to a defined, visible state with a clear message — never a blank screen, never a silent drop, never a crash. The content-free variant and the absent `push[]` map (S11) are **normal states, not failures**: they render as "this peer is not sealed" and a missing push block respectively. No failure may silently degrade a direct pairing to plaintext.

S13 **No dead ends after pairing.** With at least one visible agent the flow lands on that agent's chat; with none it lands on the "pick where to start" step fed by the first `app.welcome` snapshot (host dirs and agents), never on an empty shell. "Project" means the host directory / agent `cwd` the relay reports — it is derived, not invented. Orchestrator decision (L13) adds three constraints: (a) show the directory **basename** plus the machine/host, never a raw absolute path — a phone must not read `/Users/drift/Projects/...`; (b) **stable ordering**, so the same host does not reshuffle the list between visits; (c) **persist the last choice and preselect it**, while still requiring one tap to confirm.

S14 **Accessibility, dark mode and visual proof.** Every interactive element has a non-empty content description or an accessible label; touch targets are at least 48dp; text/background pairs of the flow meet WCAG AA contrast in both themes; the flow renders correctly in light and dark. The 6 Roborazzi baselines (`onboarding_*` × omarchy/sexy/cute × light/dark) are regenerated **on purpose** and reviewed in the same unit — "the screenshots changed" is a task, not an acceptance argument.

S15 **Permission gating stays explicit and skippable.** Android 13+ notification permission and battery-optimization state are shown with what each one costs, and skipping still persists onboarding completion (the existing `OB-5`/`OB-6` contract). The step states the direct-mode consequence in plain language: without notification permission no sealed push body is shown.

S16 **iOS parity, including the admitted gap.** The same flow runs from `RemotePiApp` on iOS with the `iosMain` `QrScannerView` actual (AVFoundation). The iOS gap already documented in `odd/tasks/modo-directo.md` L24 and in the v0.11.0 release notes — a sealed push body is not decrypted by the iOS notification extension — is stated in the onboarding permission step, not hidden.

S17 **The production checklist is a set of checks, not aspirations.** Each line below is verifiable and is either green with evidence or reported as not verified:
- Pairing: v1 QR → relay; v2 relay QR → relay + fingerprint shown; v2 direct QR → direct + fingerprint pinned; QR without `f` and `k=direct` → rejected.
- Failures: the four S12 states each produce their own message and a working retry.
- Session: a pre-v2 stored session still reads as relay with no fingerprint.
- Accessibility: labels present, 48dp targets, AA contrast in both themes.
- Dark mode: flow reviewed in light and dark; baselines regenerated.
- Permissions: granted, denied and skipped paths all persist completion.
- iOS: `ios.yml` compile-install-launch green; the sealed-push gap stated in the UI.
- Release: `CI` green (`protocol` job including the fixture drift step, `app` job), `:shared-ui:ktlintCheck` green after the hygiene unit.


## Tasks

- T1 (S2) Phase-1 inventory: branch table, conflict prediction, uncommitted classification, release mechanics. Route: inline + one explorer. Commit: — (documentation only).
- T2 (S1,S2) Land the connection work: integrate `feat/modo-directo` (16 commits) onto `origin/main` by the strategy chosen in §C. Route: parent/inline, one work unit. Commit: —
- T3 (S2) Execute dispositions: archive `feat/ios-real-ui` + `unify/*` program with written reasons, and close the small branches (docs, diag, ci-fix) per §B. Route: inline, one unit. Commit: —
- T4 (S5) Gate: after Rp-relay lands protocol v2, re-sync app fixtures from relay main and prove `CI → protocol` is green. Route: inline. Commit: — (depends on relay).
- T5 (S1) Uncommitted work: decide destination of `stash@{0}` and the dirty `iosApp/iosApp.xcodeproj/project.pbxproj` per §D. Route: inline. Commit: —.
- T6 (S3) Verification of the integrated main: `./gradlew assembleDebug test` + module tasks + `lintDirectDebug`. Route: inline/verify. Commit: —.
- T7 (S4) Guided onboarding (welcome → v2 QR → project → first chat). Route: ODD workers, later phase. Commit: —.
- T8 (S4) Production checklist + release (§E). Route: inline, later phase. Commit: —.
- T11 (S10) Add the ordered step model to `OnboardingModels` and rewire `OnboardingContent`/`PairContent`/`OnboardingScreens` to it; no new screen. Proof: `:shared-ui:jvmTest` (new step-machine test + `OnboardingModelsTest` green), `:app:testDirectDebugUnitTest` (`OnboardingParityTest` OB-5/OB-6 green), and a test asserting the shell exposes exactly one onboarding entry point. Commit: —.
- T12 (S11) Pair screen shows endpoint kind and fingerprint and pins it through `PairRoute` → `Session`. Proof: `:data-core:jvmTest` `EndpointIdentityTest`/pairing parser tests green; a `:shared-ui:jvmTest` test that `pair(url, code, kind, fingerprint)` receives the parsed values; `:relay-client:jvmTest` session round-trip keeps `endpointKind`/`fingerprint`. Commit: —.
- T13 (S12) Four failure states with distinct copy, retry and no-plaintext-degradation, plus the fifth "sealed but not openable" state. Proof: five tests, one per state, each asserting the exact message **and** the negative — after a pairing failure nothing was written: `secrets.current() == null`, no `session_v2` entry, no stale fingerprint (an assertion, not a sentence in a comment); and the sealed-not-openable test asserts the visible state rather than a dropped frame. Commit: —.
- T14 (S13) Post-pairing routing: one agent → chat; zero agents → "pick where to start"; never empty. Proof: three `:shared-ui:jvmTest` routing tests over a fake welcome snapshot. Commit: —.
- T15 (S14) Accessibility, dark mode, regenerated baselines. Proof: Compose semantics assertions (non-empty content description, ≥48dp targets) in `:app:testDirectDebugUnitTest`; contrast calculated for the flow's pairs; the 6 `onboarding_*` PNGs regenerated and reviewed; `:shared-ui:ktlintCheck` green. Commit: —.
- T16 (S15) Permission step extended with the direct-mode consequence, skippable and persisted. Proof: `OnboardingParityTest` OB-5/OB-6 still green plus one new test for the direct-mode copy path. Commit: —.
- T17 (S16) iOS parity and the stated gap. Proof: `ios.yml` green (compile-install-launch), `:shared-ui:compileKotlinIosSimulatorArm64` green, and the gap text asserted in the permission step's test. Commit: —.
- T18 (S11, G1) Add `caps` to `AppHello` and send `["enc1"]` once a device key exists, from every handshake site (shared-ui controller, DirectPushService, RelayConnection). Proof: wire-contract test asserting the encoded hello contains `caps:["enc1"]`; `:protocol:test`, `:relay-client:jvmTest`, `:app:testDirectDebugUnitTest` green; relay-side acceptance re-checked once relay confirms the filter. Commit: —.
- T19 (S12, G2) Parse the decrypted push payload as `PushPromptBody` with the authoritative field list, surfacing a missing `allowFreeText` or a non-`SealedText` `title` instead of defaulting, and rendering the `redacted:true / message:null / options:[]` shape as a state. Proof: three tests, one per consequence; plus a test that `aps` is never read from the decrypted content. Commit: —.
- T9 (S8) Follow-up, OUT OF SCOPE for this consolidation: decompose `SharedAppController` (2841 lines) into state holders, reusing the archived `feat/ios-real-ui` design (its `shared-ui/.../ui/app/*State` holders, `ChatHub`, `RpNavState` and their ~24 transition tests) as a reference, not as a merge source. Route: separate feature document. Commit: —.
- T10 (S8) Follow-up, OUT OF SCOPE: if iOS offline chat history matters, evaluate the archived branch's `DocumentStore` + `LocalChatPlatform` JSON persistence against main's model (Keychain secrets + NSUserDefaults settings + relay pagination, no on-disk chat history). Route: separate feature document. Commit: —.

- T20 — C1 of Finding E2E-1: assign `ContentCodec.unseal` in both composition roots, align
  `E2eContent.unsealEnvelope` keys with `MsgType` constants (`PROMPT_OPENED`, `PROMPT_RESOLVED`,
  `AGENT_EVENT`, `AGENT_HISTORY`, `AGENT_HISTORY_PAGE`; drop the machine-side `agent.snapshot`),
  count unseal failures, and prove each corrected key with a sealed body.
- T21 — C3 of Finding E2E-1: monotone directory retention, `advertisedCaps()` on last-known-good,
  re-announcement on the empty→usable transition (once per connection), HTTP-first directory feed.
- T22 **LANDED — C2 of Finding E2E-1:** `ChatDeliveryPolicy.sealText` is a required constructor
  parameter (no default, not nullable, no in-policy degrade); both composition roots pass the same
  `E2eContentHub.current()?.sealForAgent(agentId, text, "user.message", clientMsgId) ?: TextOrSealed.Clear(text)`
  expression (Android `ChatRepository.kt:398`, shared-ui/iOS `SharedAppController.kt:509`); and one wire
  test per path (WS, HTTP fallback, outbox replay) asserts the transport receives the sealed variant
  with the plain string absent from the serialized bytes. Proof: the compiler refuses a construction
  without the lambda (`No value passed for parameter 'sealText'`) and `:relay-client:jvmTest` 112,
  `:shared-ui:jvmTest` 190, `:data-core:jvmTest` 92 and `:app:testDirectDebugUnitTest` 556 tests are
  green with 0 failures. **What C2 does not do:** it does not stop iOS from sending clear text in the
  promised-but-unsealable state — that is G4 below, and G4 blocks the tag.

## Dispositions

Recorded 2026-12-03 from `git rev-list --left-right --count origin/main...<b>`, `git cherry -v origin/main <b>`, `git diff --stat origin/main...<b>` and targeted `git grep`/`git show` against `origin/main` @ `b3e9ce9`. Full table with per-branch evidence is in the Phase 1 report sent to the orchestrator; the decisions that change repository state are these.

- `feat/ios-real-ui` — **ARCHIVE / SUPERSEDED**, decided by the orchestrator. Capability parity: main ships onboarding + QR (`QrScannerView.ios.kt`, `OnboardingContent`, `OnboardingParityTest`), the 5-screen app (`RemotePiApp` 1352 lines behind `MainViewController`), Keychain (`SecretStoreIos`), APNs/NSE (`NotificationService/ServiceExtension.swift`), and its own screenshot suite (`RoborazziScreenshotTest` + baselines), with `ios.yml` proving compile-install-launch on macos-15 without `continue-on-error`. Engineering value lost, stated openly: the state-holder decomposition behind ~24 transition tests (`shared-ui/.../ui/app/*State`, `ChatHub`, `RpNavState` and their `commonTest`) and five iOS platform adapters (`KeychainSecureStore`, `NsUrlSessionRelayTransport`, `NsUrlSessionSocketDriver`, `IosDeviceIdentity`, `FileDocumentStore`) that main implements elsewhere. Its `FileDocumentStore` is **not** the file-export path — export in main runs through `SharedAppController.exportFile` (host.file_export → authenticated blob download → size + SHA-256 check → `onFileDownloaded`), guarded by `SharedAppControllerHardeningTest`; the branch's document store backs its own JSON persistence (`LocalChatPlatform`, `SettingsStore`), which main replaced. Follow-ups: T9, T10. Branch retained, not deleted.
- `feat/modo-directo` — **MERGE**: the connection work this consolidation exists for.

### Already-contained refs (closed, zero action)
Recorded so nothing looks skipped later: each has `git rev-list --count origin/main..<ref>` = 0 and `git merge-base --is-ancestor <ref> origin/main` = CONTAINED. No ref is deleted or pruned.
`unify/o1-ports` (LOCAL ONLY, `git rev-parse origin/unify/o1-ports` fails), `unify/o2-net`, `unify/o3-chat`, `feat/unified-kmp`, `slice/1-foundation`, `slice/2-ports-and-slices`, `slice/3-settings-and-auth`, `slice/4-fixture-and-docs`, `origin/feat/ui-refresh`, `origin/fix/v0.3.1`.

### Uncommitted work (retained, no discard)
Dirty `iosApp/iosApp.xcodeproj/project.pbxproj` before the rebase, exact minimal diff (`git diff -U0`):
```diff
@@ -273 +273 @@
-				MARKETING_VERSION = 0.5.0;
+				MARKETING_VERSION = 0.9.0;
@@ -300 +300 @@
-				MARKETING_VERSION = 0.5.0;
+				MARKETING_VERSION = 0.9.0;
@@ -451 +451 @@
-				MARKETING_VERSION = 0.5.0;
+				MARKETING_VERSION = 0.9.0;
@@ -480 +480 @@
-				MARKETING_VERSION = 0.5.0;
+				MARKETING_VERSION = 0.9.0;
```
- Downgrade, not work: `origin/main` carries `MARKETING_VERSION = 0.10.1` in those same four configurations, and `testflight.yml` passes `MARKETING_VERSION` as an archive-time input. Discarded after recording it here.
- `stash@{0}` (base `2fdc3f1`, tip of `feat/ios-real-ui`): RETAINED scratch of the archived iOS line. Do not apply, do not drop. Its `alwaysOutOfDate = 1` half already exists in `origin/main`; its unique half is throwaway `RPKEYCHAIN:` debug logging in `KeychainSecureStore.kt`.

## Log

- L1 owner intent, verbatim: "Intencion: actualizar y mejorar la rama de conexion mas directa. Detalles: Tenemos 3 proyectos que juntos componen a RP y teniamos una funcionalidad en construccion pero nuestro equipo tuvo que subir ajustes y estas ramas de mejora y facilidad de conexion quedaron atras, debemos pararnos en main o la rama principal remota de cada proyecto y traer los cambios que no tengamos en el remoto pero con el plus de que luego de que quede validado que todo quedo correcto, se debe mejorar el onbording de la app, para que este lista para salir a produccion."
- L2 owner decisions, verbatim: "Scope: EVERY branch with commits outside origin/main must receive a proven disposition. Consolidate real product work into main; archive experiments with a written reason. Nothing left unclassified." / "The app also gets a full guided onboarding (welcome -> pair via v2 QR -> pick project -> first chat) plus a production checklist. That is a LATER phase, not yours now."
- L3 Phase-1 constraints: discovery only; the only permitted write is this document; every claim needs its command and real output; owner-supplied measurements must be re-derived and confirmed or corrected; reply in English.
- L4 Owner measurements to re-derive: branch `feat/modo-directo` @ `b2686eb`, no upstream, 16 ahead / 69 behind `origin/main`; dirty `iosApp/iosApp.xcodeproj/project.pbxproj`; one stash from `feat/ios-real-ui`; diff `origin/main...feat/modo-directo` +2686/−102 across 57 files; merge-base `12a864c` (2026-11-11); ahead counts per branch (ios-real-ui 20, agent-lifecycle-sync 8, backup/phase-c-prebase 6, notification-zombie 5, tmp/prove-detection 4, test-rebase-o4 3, logo-rebrand 3, integ/verify 3, o4-shell 2, mesh-subagent-nodes 2, phase-c2-contract 2, ci-fix-corrected 2, o1-data 1, spike/adaptive 1, black-screen 1, ci-protocol-fixtures 1, phase-f-release-notes 1, protocol-fixtures-relay-main 1, diag trio 1 each).
- L5 Phase-1 finding recorded in the reply (see §B/§C/§D/§E of the report): the numbers above were re-derived on 2026-12-03 and every discrepancy is stated with its command.
- L6 Orchestrator decision, verbatim: "DECISION on feat/ios-real-ui: ARCHIVE as SUPERSEDED. Recorded by me, not by you." Gate it demanded (resolve FileDocumentStore / file-export-on-iOS) resolved as COVERED by main: export is `SharedAppController.exportFile`; `FileDocumentStore` is persistence for the branch's own architecture. Branch retained per S8; T9 and T10 added as out-of-scope follow-ups.
- L7 Re-derived inventory (2026-12-03, `origin/main` @ `b3e9ce9`): 21 branches carry commits outside `origin/main`; 9 more are already contained (`merge-base --is-ancestor` → CONTAINED): `unify/o1-ports` (local-only, no remote), `unify/o2-net`, `unify/o3-chat`, `feat/unified-kmp`, `slice/1-foundation`..`slice/4-fixture-and-docs`, `origin/feat/ui-refresh`, `origin/fix/v0.3.1`. Confirmed owner numbers: 16 ahead / 69 behind for `feat/modo-directo`, 57 files +2686/−102, merge-base `12a864c`, per-branch ahead counts. Corrections: `git cherry` prints nothing for merge commits, so `fix/notification-zombie` shows 4 lines for 5 commits and `integ/verify` shows 0 for 3 merge commits; `chore/protocol-fixtures-relay-main` and `fix/ci-protocol-fixtures` are already patch-equivalent to main (`-`), not pending work.
- L8 Conflict prediction without touching a worktree (`git merge-tree --write-tree --name-only origin/main feat/modo-directo`): 14 content conflicts — CHANGELOG.md, README.md, app RpApp.kt, ChatRepository.kt, SecretStore.kt, PushRouter.kt, RpRoot.kt, SecretStoreScaffoldTest.kt, data-core EncryptedKeyValueSecretStore.kt, relay-client ChatDeliveryPolicy.kt, Session.kt, ChatDeliveryPolicyTest.kt, shared-ui SharedAppController.kt, PlatformAppScope.ios.kt. 30 of the branch's 57 files were also changed by main since `12a864c`. No rebase was run in this phase.
- L9 Uncommitted work classified, nothing discarded: `stash@{0}` (base `2fdc3f1` = tip of `feat/ios-real-ui`) holds `alwaysOutOfDate = 1` on the pbxproj KMP build phase — main already has it at line 228 — plus Keychain debug logging (`RPKEYCHAIN: copy status=…`, `kSecAttrSynchronizable` dropped) from the archived iOS line: scratch of an archived branch, keep the record, do not apply. Dirty `iosApp/iosApp.xcodeproj/project.pbxproj`: 4 lines, `MARKETING_VERSION 0.5.0 → 0.9.0` in four configurations, a stale manual bump on a v0.9.0-based checkout while main carries 0.10.1 and TestFlight passes `MARKETING_VERSION` at archive time: drop, it belongs nowhere.
- L10 Orchestrator Phase-2 decisions, verbatim: "F1 — REBASE THE APP NOW. Do not wait for relay, and do not land it yet." Sequence: paste the dirty diff here (done above), discard it, rebase onto `origin/main`, full verification, stop and report. "The stash stays untouched: do not apply it, do not drop it." "F2 — FIX release.yml IN THIS CONSOLIDATION, in the same unit as the v0.11.0 bump." "F3 — AUTHORIZE the hygiene unit … it lands BEFORE the tag." "F4 — CONFIRMED: MERGE for the docs trio … ARCHIVE for backup/phase-c-prebase, tmp/prove-detection and the diag/* trio, retained and documented. Do NOT delete or prune any ref." Merge commit is NOT authorized; if resolution becomes redesign, stop and ask before squashing.
- L11 Correction to my own Phase-1 §E finding, recorded because it changes the claim: the `body_path: docs/RELEASE_NOTES_v0.9.0.md` I reported was read from the `feat/modo-directo` working tree (v0.9.0 base). `origin/main`'s `release.yml` says `docs/RELEASE_NOTES_v0.10.1.md`. The defect is the same and one release newer: any tag after v0.10.1 would have published v0.10.1 notes. Fix: the `release` job now derives `docs/RELEASE_NOTES_${GITHUB_REF_NAME}.md`, fails loudly if the file is missing, and exports `NOTES_PATH` for `body_path`. Proof, run from the extracted step of the real file: `GITHUB_REF_NAME=v0.11.0` → "Notas del release: docs/RELEASE_NOTES_v0.11.0.md", `NOTES_PATH=docs/RELEASE_NOTES_v0.11.0.md`, exit 0; `GITHUB_REF_NAME=v0.99.0` → `::error::Falta docs/RELEASE_NOTES_v0.99.0.md …`, exit 1, `GITHUB_ENV` untouched.
- L12 `docs/RELEASE_NOTES_v0.11.0.md` written with two deliberate `PENDIENTE` markers (exact Rp-relay and Rp-plugin versions that speak protocol v2). They must be pinned in the tag commit; shipping the file with a PENDIENTE is a release error. The file also states the iOS direct-mode gap in plain language (sealed push body not decrypted by the iOS notification extension) and the two other sealed-mode limits.
- L13 Orchestrator decision on S13, verbatim: "S13 DECISION — 'project' means exactly what you proposed: the host working directory / agent cwd reported in the first app.welcome snapshot. Nobody should invent a second taxonomy." Constraints it added, verbatim: "(a) present it as the directory BASENAME plus the machine/host, not a raw absolute path — a phone should not read /Users/drift/Projects/...; (b) stable ordering, so the same host does not reshuffle the list between visits; (c) persist the last choice and preselect it, while still requiring a tap to confirm." S10–S12 and S14–S17 approved as written, with S12's negative assertion turned into a test assertion (see T13). Onboarding implementation starts only after the rebase lands, as its own reviewable unit.
- L14 Exit-code discipline, learned the hard way in this phase: attempt 1 piped gradle through `tail` and a FAILED build reported exit 0. Every later invocation prints `${PIPESTATUS[0]}` on its own line, and the report lists each attempt verbatim with its exit code and count line. Attempts 1–3 stay in the record as evidence that the fixes were real.
- L15 Orchestrator clearance and provenance rule, verbatim: "CLEARANCE GRANTED for the relay read… `git archive <sha>` extracts objects from a specific commit, so the provenance is exactly the SHA and you never depend on their working tree or a branch checkout." Relay main to sync from: **29f45193f9586eb7ae31257c67b73c7b22312a3d**. Fixtures committed with that SHA in the message. The plugin PENDIENTE stays PENDIENTE: no guessed version, no invented range.
- L16 Fixture re-sync (S5): `git -C Rp-relay archive 29f4519 packages/protocol/fixtures | tar -x -C /tmp/rp-relay-src2`, then `scripts/sync-fixtures.sh /tmp/rp-relay-src2` → **145 fixtures** (was 143). New: `appDown__machines.update__pubkey-enc1.valid.json`, `appDown__machines.update__pubkey-invalido.invalid.json`. The 145 files are byte-identical to the earlier `dc1ebf7f` extraction (`diff -rq` empty), so the only difference between the two relay SHAs is elsewhere in that repo. `:protocol:test` green with the new copy.
- L17 Orchestrator relay-contract warning, verbatim: "(1) the relay currently stamps `v: PROTOCOL_VERSION` on every outbound frame, contradicting its own spec that the envelope version stays 1 … (2) the relay broadcasts sealed prompt content to every app connection with no per-recipient capability filter, so a device that cannot decrypt can receive sealed content." Consequence recorded in S11 (explicit `enc1` capability negotiation, envelope `v` informational only) and S12 (fifth failure state: sealed content without the capability to open it).
- L18 Shipped contract from relay 0.10.0 (relay main `1084145`), recorded in S11/S12: a connection that did not advertise `enc1` receives a content-free `prompt.opened` (title only, `message` null, `options` empty, `redacted` true); no connection ever receives the per-device `push[]` map; a `redacted` agent never gets a sealed body.
- L19 Orchestrator requirement on the rewritten assertions, verbatim: "a rewritten assertion must be proven not to be weaker than the one it replaced. Add the adversarial case: write an unexpected extra key into the store and show the test FAILS." Added as `SecretStoreScaffoldTest.thePackedSessionAssertionIsNotVacuous`.
- L20 OB-5 status, stated once and honestly: `OnboardingParityTest :: OB-5` passed inside full run #6, timed out at 60000 ms inside full run #7, and passed alone in 18s. Three heavy builds were running concurrently on this host. It is **intermittent**, not green, and not skipped; the 60s timeout was not raised. If it recurs under a quiet host it becomes a task.

- L25 Handoff runbook. **`## Allowed edit surfaces` contains path lines only, until the next heading.**
  Any prose — a sentence, a label, a note, even a backticked path inside one — moves to another heading
  such as `## Notes`, because prose inside that section silently consumes the surfaces and the worker
  arrives without an allowlist. Both C1 attempts (`mx78eh8r`, `mx78lo7g`) stopped this way; the refusal
  is the behaviour we want and the defect is in the handoff. Applies to C3, C2 and the onboarding rebase.
- L26 A feature commit is never made on `main` in a worktree. `main` in a worktree is a loaded gun: a
  later `git checkout main` lands on whatever was last committed there, and the landing script then
  pushes a branch nobody meant to move. T18 (`aa16241`) reached `origin/main` alone this way.
- L27 A landing script's exit code must measure THE MERGE, not a pipe or a following command.
  `MERGE_EXIT=0` printed next to `fatal: Not possible to fast-forward` is the same class of error as a
  sealing lambda falling back to `Clear`: the check reported success about something it never checked.
  Note that the `--ff-only` guard itself was correct and refused; only the reporting lied.
- L28 When an instruction names a specific remedy, a safer-feeling alternative is still a different
  remedy. Ask, or execute the named one — never substitute a non-destructive variant and report it as
  compliance. Repair of T18: the owner chose at first the revert (published as `5aaced5`), then, with
  that outcome in view, the force-back that erases `aa16241` from `main`; the harness safety policy
  blocks a force push from an agent, so the force is executed by the owner. `aa16241` stays reachable
  on `integ/t18-caps` either way, so nothing is lost — only `main`'s line changes.

- L29 Authorization for implementation. Phase 1 discovery is closed. The owner authorized implementing
  the E2E channel repair (T20–T22) and Phase 5 onboarding in this repository; this supersedes the
  earlier "discovery only: the only write allowed is this file" state of this document. Any worker that
  reads an older copy and stops on the conflict is behaving correctly — update the document rather than
  overriding the worker.
- L30 Handoff rule, sharpened once and only once: the `## Allowed edit surfaces` section ends at a
  Markdown heading, so the next thing after the path list is `## Something`, never a sentence. Prose
  immediately after the list invalidates it and every line after it. This cost three stopped worker
  launches, and the harness had already printed the rule in its error message each time: the failure was
  reading past a complete diagnostic in favour of a more interesting theory, which no better
  instrumentation fixes.
- L31 A worker that stops on a stale document is right, and the fix is the document. When the scope line
  and the delegated task disagree, the task does not win by fiat; the scope line is corrected first and
  the task is re-issued unchanged.

- T27 OPEN — measured 2026-12-03, **not reproduced** (see the measurement block below). **The next
  session's FIRST unit, ahead of any feature work.** A suite that passes and
  then refuses to exit. Observed on this tree: `:app:testDirectDebugUnitTest` recorded all 556 tests,
  `OnboardingParityTest` 6/6, no `<failure>` element in any XML — and the worker JVM never terminated,
  so Gradle killed the task at its configured 30m timeout (`OnboardingParityTest` local run, 31m28s).
  Consequence: a green run and a hung run are indistinguishable until half an hour passes, the whole
  suite's evidence is lost to one blocked thread, and the blame lands on whatever change is nearby.
  Hypothesis to TEST, not to assume: per-test DataStore instances created on the harness's shared
  `Dispatchers.IO` scope (non-daemon threads) are never closed, so the tests finish and the JVM does
  not. The first act is a measurement — thread dump at the end of the run, or a single-test run that
  exits — not a fix.
  **Measurement, 2026-12-03, branch `fix/t27-jvm-hang` @ `857108a`** (the same code the observation
  came from: `origin/main` already contains every commit of `feat/onboarding-production`). JDK
  Temurin 21.0.13, macOS 26.7.3, Gradle 9.8.2, `--rerun` on every run, one run at a time, each
  wrapped in a sampler that dumps `jstack` for every JVM as soon as the XML test count stops moving
  while the Gradle process is still alive:
  - M1 `:app:testDirectDebugUnitTest --tests '*OnboardingParityTest*'` — 6 tests, 0 failures, 13.296 s
    of test time, `BUILD SUCCESSFUL in 49s`, process exited, rc 0.
  - M2 `:app:testDirectDebugUnitTest` — 100 suites, 556 tests, 0 failures, 0 errors, 2 skipped,
    `BUILD SUCCESSFUL in 8m 15s` (501 s wall), process exited, rc 0.
  - M3, the probe's own smoke run (`:app:testDirectDebugUnitTest --rerun --tests
    '*OnboardingParityTest*'`), did **not** hang either and **failed**: `OB-5 permissions screen exposes
    notification and battery state and Continue persists completion` blocked **60.815 s** inside
    `androidx.datastore.core`'s flow collection, the test's own 60 s `withTimeout` fired, and the JVM
    exited on its own. Two of five class runs today hit that block; the other three took 13.296 s,
    11.566 s and 11.177 s. The same test failed again on the immediate re-run (70.914 s), then passed
    twice.
  No run hung, so no thread dump exists and the DataStore / `Dispatchers.IO` hypothesis is **untested as
  a hang — neither confirmed nor refuted** by M1 or M2. M3 is the first empirical support for the
  mechanism T27 named: a DataStore collector can stay silent for 60 s on this tree, roughly two runs in
  five, and the guard added in L35 is what turns that silence into a named failure instead of a lost
  half hour. Whether that block and the 30-minute non-exit share one cause is **unproven**; what is
  proven is that the silent collector exists and that it costs 60 s each time it appears. What this does establish: the hang
  is not deterministic on this tree, with this JDK and this load, and the earlier 31m28s observation
  was not a property of the code alone. Two green runs are not proof of absence.
  **T27b, 2026-12-03 — the write completes and the subscriber still misses it.** Three things were
  measured, and three candidate causes died:
  - *Divergent caches across two DataStore instances on one file (the last proposed cause): refuted,
    by construction and by instrumentation.* `PairViewModel(sessionRepo, settings)` is built with the
    harness's own `SettingsRepository`; the harness creates exactly one
    `PreferenceDataStoreFactory.create` over one temp file; and a temporary trace printed
    `System.identityHashCode` of the store on every subscription and every write — **the reading and
    the writing store are the same object in every run** (0 of 6 runs crossed instances).
  - *A write that never lands: refuted.* In failing runs the trace reads, in order,
    `launch-scheduled -> launch-body -> edit-enter store=X -> read-subscribe store=X -> edit-exit
    store=X -> write-returned -> job-complete cause=null`. The edit finished normally on the same
    instance the reader had already subscribed to.
  - *A late subscriber losing the emission: refuted as a fix.* A pre-subscription barrier (collect,
    await the first emission, then click) was proposed with a claim of 5/5 green; an independent
    five-run gate on that diff produced **2 failures** (122 s and 105 s) and 3 passes.
  What is left is narrower and less comfortable: a collector subscribed to `store.data` on instance X,
  with the write on X completing after that subscription, never observes the new value for 60 s, and
  no thread is ever inside DataStore. Measured rates today: instrumented and isolated, `OB-5` fails
  **6 of 6**; uninstrumented and isolated, **2 of 3** (92 s, 70 s, then one 10 s pass); at class level
  about 1 run in 3; and the whole suite (556 tests) passed twice. The rate depends on run context, so
  the honest word is *order-sensitive*, not *random*.
  **T27b stays OPEN as a capture task, and its next step is the library's source, not another timing
  probe:** read `DataStoreImpl.data`, `readAndInit` and `inMemoryCache` in the resolved DataStore
  version and show where a write that completed can leave a StateFlow collector without an emission.
  Until that is answered no fix is written, and `withTimeout(60_000)` stays exactly as it is.

  **The detector is an artefact now, not scratch:** `scripts/test-hang-probe.sh <gradle task> [args]`
  runs the module, watches only the result files it wrote after its own start (a stamp file plus
  `find -newer`, so a previous run's 556 XMLs cannot fake a frozen count), dumps `jps` + `jstack` for
  every JVM the moment the count freezes while Gradle is still alive, and exits `3` naming the artefact
  directory. It is a detector: it raises no timeout, hides no hang, and is deliberately **not** in CI.
  `--self-check` proves the detector itself with a fake Gradle that writes its XML and never exits.
  **Next step is capture, not fix:** when it recurs, run the probe and read the `jstack` it leaves in
  `build/hang-probe/`; that artifact names the blocked thread, and only then does a fix get written. Do not
  remove the load-bearing guard in L35 while waiting.
- L35 The 60s ceiling in `OnboardingParityTest` is a DIAGNOSTIC, not a fix: it fails fast and names the
  store. `556f143` removed it on sound reasoning and was a net loss, reverted in `b18a176`. The lesson
  recorded with the revert: a guard that looks like a workaround can be load-bearing for a problem
  nobody has named yet, and removing it is only safe once that problem is understood.

- L24 Phase advance. The owner authorized implementing T11–T17 in a separate worktree, after the
  landing and the release-notes pinning. A worker correctly refused to implement while the header still
  said "discovery only"; the header is the authority and was corrected, not overridden.
- L25 Handoff rule. `## Allowed edit surfaces` contains path lines only, until the next heading; the next
  thing after the list must be `## Something`, never a sentence, or the list and every line after it are
  discarded.
- L26 A feature commit is never made on `main` in a worktree: a later `git checkout main` lands on
  whatever was last committed there and the landing script pushes a branch nobody meant to move.
- L27 A landing script's exit code must measure THE MERGE, not a pipe or a following command.
- L28 Never substitute a different remedy for the named one: ask, or execute the named one.
- L29 Authorization for implementation: Phase 1 discovery is closed; Phase 5 onboarding and the E2E
  channel repair (T20–T22) are authorized. A worker that stops on an older copy is right.
- L30 (see L25) the paths section ends at a Markdown heading.
- L31 A worker that stops on a stale document is right, and the fix is the document.
- L32 The latest-caught partial-evidence error arrived before a commit message: the "sixth break" that
  never existed. Read the diagnostic the tool already printed before forming a theory about the tool.
- L33 Authorised extension for S12/T13 and S13/T14: six source surfaces plus two test files; ADDITIVE
  settings only — a key, default or shape change is a migration with its own unit.
- L34 Landing is not releasing: S12/T13 and S13/T14 not implemented, S14's six baselines not regenerated
  on purpose, S16/S17's iOS flow unproven through the real workflow.
- L35 The 60s ceiling in `OnboardingParityTest` is a DIAGNOSTIC, not a fix; `556f143` removed it on sound
  reasoning and was reverted in `b18a176`/`25598e0`.
- L36 `main` is shared. A second developer merged `feat/remote-control-suite` (eight commits) during this
  session; the non-fast-forward refusal is what prevented a push from erasing their work. A bare
  `--force` is permanently off the table — as fact, not policy.
- L37 C2 (iOS `sealText`, required sealing parameter) is NOT done. The app advertises `enc1` because it
  can open sealed inbound content; iOS uploads remain clear. Report it as not done.

- L33 Authorised extension, 2026-12-03, for S12/T13 and S13/T14. Reason, in the owner's words: the
  request was a complete guided flow with a production checklist, and an onboarding without failure
  states, project selection, persistence and first-chat routing is not a complete flow with named
  gaps, it is half a feature whose gaps the user meets in the first ninety seconds. Surfaces added:
  `RemotePiApp.kt`, `SharedAppController.kt`, `AppSettings.kt`, `SettingsPort.kt`,
  `DataStoreSettingsStore.kt`, `KeyValueSettingsStore.kt` and the two named test files.
  **Boundary of the grant:** an ADDITIVE settings change is authorised; changing a persisted key, a
  default, or the stored shape is a migration, which is high-risk item 1 and needs its own unit,
  its own tests and its own story. `SettingsKeys` pins the production key names verbatim and
  `SettingsContractIdentityTest` is the guard, so any rename is a defect, not a choice.

- T26 OPEN — next session's first unit: **S12/T13 failure states and S13/T14 project selection**, on
  `feat/onboarding-production`'s landing. Everything needed is already decided:
  scope granted in L33 (six source surfaces plus two test files, additive settings only), and the
  persistence question is **answered**: `AppSettings.selectedContext` plus
  `SettingsStore.setSelectedContext` already cover the picker's persisted preselection, so the unit
  needs **no** persisted key, default or shape change and the migration stop condition never fires.
  What remains is implementation: five failure states with honest labels and an action where one
  exists (sealed-content-unavailable included; where the cause is unknown, say what the app can see),
  and a picker proving basename+host, stable ordering, persisted preselection, explicit confirm and
  routing to the first chat.
- L34 Landing, not releasing. The onboarding branch lands on `main` as an additive, gated partial.
  **Not implemented** and carried in the release notes with that weight: S12/T13, S13/T14. **Not
  regenerated** on purpose: S14's six screenshot baselines. **Unproven**: S16/S17's iOS flow through
  the real `ios.yml` workflow — "compiles for the simulator" is not "installs and launches". The
  v0.11.0 decision waits until S12/T13 and S13/T14 exist; onboarding is not described as complete.

- T29 OPEN — **the lint standard is not enforced in CI.** `grep -n ktlint .github/workflows/ci.yml` returns
  nothing: the workflow has no ktlint task. So `main` did not "go bad on lint"; it was never checked, and
  the violations below are only visible because a local gate happens to run the task. One merge's worth
  of debt is a fixed amount; an unenforced standard means every future merge accrues the same and nobody
  finds out. Fix: add the ktlint tasks to the workflow (or a `lint` job that runs them), and decide
  whether existing debt is fixed or baselined.
- T30 OPEN — lint debt that arrived with `Merge branch 'feat/remote-control-suite'` (`53825cc`, Luis
  Eduardo Chacón Wilches). Not ours and **not touched**: another developer's files, another developer's
  decision. `:shared-ui:ktlintCommonMainSourceSetCheck` fails on:
  `shared-ui/src/commonMain/kotlin/dev/j3pf/rp/ui/chat/ChatComposer.kt:3:1` (imports must be ordered);
  `shared-ui/src/commonMain/kotlin/dev/j3pf/rp/ui/chat/LiveTerminalSheet.kt:68:29`, `:68:37`, `:68:45`
  (expected newline before `?.`); `shared-ui/src/commonMain/kotlin/dev/j3pf/rp/ui/newagent/NewAgentContent.kt:217:38`,
  `:217:71` (argument should be on a separate line).
- L38 Gate exclusion, written down rather than silent: the onboarding landing ran **without**
  `:shared-ui:ktlintCheck`, because that task is red on `main` **before** this branch existed, on the
  files listed in T30. The exclusion is scoped to that one command; every other check ran.
- L39 T28 is not ours. `main`'s own CI is RED on `ChatRepositoryTest > resync cancels previous timeout
  timer…` at their merge `53825cc` (496 → `494 tests completed, 1 failed, 3 skipped`), while our branch
  run on the same code passed and my re-run of our earlier failure passed too. Two failures and three
  passes of one test across three trees is a real unknown-cause flake sitting on the shared branch.
  Note also the count difference: 494 Android tests on their tree versus 552 on the merged line —
  explainable or not, it should be explained rather than noticed later.

- L40 T27 measured, **not reproduced** (branch `fix/t27-jvm-hang` @ `857108a`, JDK 21.0.13, Gradle
  9.8.2, `--rerun`, sampler armed): M1 single class 6/6 in 13.296 s, `BUILD SUCCESSFUL in 49s`, rc 0;
  M2 full suite 100 suites / 556 tests / 0 failures / 0 errors / 2 skipped, `BUILD SUCCESSFUL in
  8m 15s`, rc 0. Both processes exited on their own; no `jstack` was needed because nothing hung.
  Recorded as evidence of absence of a *deterministic* hang, nothing more: the DataStore /
  `Dispatchers.IO` hypothesis never got exercised, so it is untested rather than disproven, and T27
  stays open as a capture task. No source was changed by this unit.
- L41 Relay contract facts, verified in relay source by the relay agent and recorded here before C2
  leans on them (no app code touched). (a) `caps` is read **only** on `app.hello`:
  `Rp-relay/src/ws/appGateway.ts:133` sets `this.conn.enc1 = (d.caps ?? []).includes("enc1")`, kept in
  connection memory at `src/ws/conn.ts:49` and never persisted; `AgentHello` does not declare it
  (`packages/protocol/src/agent.ts:20`). T18 already targets `AppHello`
  (`packages/protocol/src/app.ts:86,91`; validator `Capability = "enc1" | string(1..32)`, `Caps`
  `maxItems 16` at `packages/protocol/src/e2e.ts:33-35`), so T18 needs no correction. (b) With
  `sealedFor` declared, only the targeted device's connection **with** `enc1` receives the sealed body;
  every other connection receives `title: agentLabel ?? ""`, `message: null`, `options: []`,
  `questions: null`, `redacted: true` (`src/domain/prompts.ts:239-241`) — an empty shape, not silence.
  Sealed without `sealedFor`: nobody can open it and everyone gets that shape. Push ignores `caps`; the
  sealed body travels per device in `payload.push` (`src/push/dispatcher.ts:455-464`). That is the wire
  contract T22/C2 must assert on. (c) Pinning: relay `git diff v0.10.0..main` is one file and one line,
  its ODD doc; `packages/protocol/fixtures` (146 files) is byte-identical between tag and `main`, so
  what must be pinned is the immutable tag `v0.10.0` (`d1bb912`), not `main`. Path correction:
  `protocol/src/test/resources/fixtures/relay` and `scripts/sync-fixtures.sh` live in Rp-app and copy
  from relay's `packages/protocol/fixtures/`. **Open risk, not fixed here:** the `protocol` job in
  `.github/workflows/ci.yml` clones relay `main`, so the contract gate is not immutable — a push to
  relay `main` changes the reference without anyone deciding it. Pinning the tag is its own unit.

- L42 T27's detector is promoted from scratch to the repository: `scripts/test-hang-probe.sh`, with
  `--self-check` inside the script and the invariants stated in the script, in `AGENTS.md` and here —
  detector only, no timeout raised, no hang masked, never a CI gate. `--self-check` passes (a fake
  Gradle writes its XML and never exits; the probe dumps `jstack` and exits 3). The real smoke run
  against `:app:testDirectDebugUnitTest --rerun --tests '*OnboardingParityTest*'` reported
  `EXITED rc=1` and no false positive — the stamp file is what removes that risk, because the previous
  run had left 556 XMLs behind and a naive counter would have declared a hang 45 s into compilation.
  The `rc=1` was real and is recorded in T27's M3: `OB-5` blocked 60.815 s in DataStore's flow collection,
  the test's 60 s guard fired, and the JVM exited — twice in five class runs today. So the detector's
  first real outing distinguished a failing-but-exiting run from a hang, which is the distinction T27
  exists to make.
- L43 T27b, the narrowed facts (temporary instrumentation, reverted; only this document changed).
  (a) The reading and the writing DataStore are the same object over the same temp file in every run
  (`System.identityHashCode` traced on subscribe and on edit; 0 of 6 runs crossed instances), so the
  divergent-cache hypothesis is dead. (b) The write completes: `edit-exit`, `write-returned` and a
  normal `job-complete` all appear in failing runs, so "the write never landed" is dead. (c) A
  pre-subscription barrier did not fix it: an independent five-run gate gave 2 failures (122 s, 105 s).
  (d) Rates: instrumented isolated `OB-5` 6/6 red; uninstrumented isolated 2/3 red (92 s, 70 s, 10 s);
  class level about 1 in 3; the full suite green twice (556 tests, 0 failures, 0 errors, 2 skipped).
  (e) Isolation recipe for the next session: `./gradlew --console=plain :app:testDirectDebugUnitTest
  --rerun --tests 'dev.j3pf.rp.ui.onboarding.OnboardingParityTest.OB-5*'` turns the class-level 1-in-3
  into 2-of-3 (and 6-of-6 with instrumentation), which is how this was measured.
  Nothing speculative was committed; the only change is this entry and the T27b block above.

- L44 C2 landed as a compile-time guarantee plus a wire proof, with its limit stated instead of implied.
  RED first: the three new wire tests failed on the old policy — `22 tests completed, 3 failed`, rc 1 in
  3 s (`websocketWireSealsUserText`, `httpFallbackWireSealsUserText`,
  `outboxReplayWirePreservesSealedUserText`) — and rule 1's RED is the compiler: deleting one argument
  produced `e: ...ChatDeliveryPolicyTest.kt:240:17 No value passed for parameter 'sealText'`, compile
  rc 1. Green: relay-client 112 tests (15 suites), shared-ui 190 (29), data-core 92 (19), app 556 (100
  suites, 2 skipped), 0 failures and 0 errors everywhere. The app suite ran **once**, 8 m 18 s, and the
  known OB-5 flake did not appear, so this unit has one clean app run and not two. The sealing lambda
  kept its three-argument shape: the worker drafted a fourth `purpose` parameter and it was reverted,
  because a policy that hardcodes "user.message" for every caller is indirection with no behaviour
  behind it. iOS: `SharedAppController` now passes the expression Android passes, over `E2eContentHub`
  from data-core commonMain, so the stub is gone and the module compiles only with a sealing lambda.
  **Not** proven: iOS runtime behaviour, because no iOS test runs here, and the sealed branch needs a
  populated hub that the shared module cannot install (`E2eContentHub.installForTest` is data-core
  internal). No differential check was needed: the only shared signature touched is the policy
  constructor, and its call sites are the two roots and the three test files named above.
- G4 — **tag blocker, its own unit, approved by the owner after C2.** `E2eContent.sealForAgent` collapses
  two different states into the same `TextOrSealed.Clear(plain)`: "the machine never announced `enc1`"
  (where clear text is honest and the UI must not claim E2E) and "the machine announced `enc1` but we
  have no key for it, or the pinned fingerprint changed" (where clear text is a confidentiality breach
  with no signal). The unit must separate those two states, fail closed in the second with a visible,
  truthful error and a re-pair path — "no key for this device, pair again" is not "the key changed" —
  and assert on the wire that no plaintext leaves in that state on any of the three paths.

## Native review of the integration slice (gate verdict: one blocker, disproven)

DUE, not self-initiated: `assess` returned `reviewDue: true` with `reviewDueReason: high_risk`, native `risk: high`, and the escalated Task Size item 2 (security) applied. So this one counts as a gate verdict, and its outcome is **one blocker, disproven**.

- Whole-branch attempt: START over `origin/main..HEAD` (3067 authored lines, 64 paths) was stopped by native `lens_context_budget_exceeded` — "no review authority was created", so nothing had to be abandoned. This is the second independent confirmation (after the sibling repos) that the split into smaller reviewable slices is the right shape.
- Reviewed slice: lineage `review-006413a91a629515`, base `c22f59de4be5b951a8354084777a434b5ceebc1a`, candidate `80730d2` (9 files, 65 changed lines), lenses `risk` + `reliability`, tier medium, correction budget 33.
- Reviewers ran on `opencode-go/deepseek-v4.1-flash` (2 host-relay runs) and the refuter on `opencode-go/glm-5.3-flash` (20 s, no provider 400). State: `correction_required`, `fix_finding_ids: ["R3-001"]`.
- Finding `R3-001`, verbatim: lens `reliability`, severity `BLOCKER`, `evidence_class: deterministic`, `causal_disposition: introduced`, location `relay-client/src/commonTest/kotlin/dev/j3pf/rp/client/chat/ChatDeliveryPolicyTest.kt:644` (proof also `:839`), claim: "The candidate removes the kotlinx.coroutines.test.runTest import, but the changed test body containing this line (and another changed test body at line 839) still calls runTest, so the test source no longer compiles."
- Counter-evidence, mine: `grep -n "import kotlinx.coroutines.test" …/ChatDeliveryPolicyTest.kt` → `26: advanceTimeBy, 27: advanceUntilIdle, 28: runCurrent, 29: runTest`; `grep "^import" … | sort | uniq -d` → empty; `grep -c "runTest {"` → 19; `./gradlew :relay-client:compileTestKotlinJvm` → BUILD SUCCESSFUL, `GRADLE_EXIT=0`.
- Independent verification by the orchestrator, same four commands, same result: import present at line 29, no duplicate imports, 19 `runTest {` bodies, `GRADLE_EXIT=0`.
- Cause: the commit deletes ONE of two **duplicated** `runTest` import lines (both sides' import blocks had been concatenated during the rebase), and a diff-only reading of that hunk concluded the import was removed.
- Resolution, verbatim from the orchestrator: **"false positive: the import is present; the module compiles; no code change made because none was needed"**. No correction plan was submitted (a plan claims the finding, and the finding is false), and the lineage was neither abandoned nor closed: `review-006413a91a629515` stays OPEN and its worktree stays parked at `80730d2` until the owner decides.
- Harness-quality observation (not a code defect), to carry to the owner: a `reliability` reviewer marked a compile-level claim `deterministic` while the module compiles. Adjacent to the sibling repos' T23/T24 observations; this document's task ids stop at T17, so it is recorded here rather than inventing a T23.

### Pre-existing reds found while verifying (both approved as separate units)
- `AndroidPlatformInfoTest.reportsDirectFlavorBuildConfigValues` asserted `"direct"` as a literal, is byte-identical to `origin/main` (`git diff --stat origin/main -- <file>` → empty), so `./gradlew test` was un-greenable on main: the `fcm` test task always failed. Fixed on main as commit `d673cef` by asserting `BuildConfig.FLAVOR`, the flavour the task was compiled for; not a skip, because a skip hides the next breakage in the file.
- `:shared-ui:ktlintCheck`: **30 violations, all in `SharedAppControllerHardeningTest.kt`, none on the lines this consolidation changed** (its own edits are lines 265-268 and 387-391; the violations sit on 3, 113, 114, 142, 143, 193). Correction to my own first claim ("all 30 in the test file"): `ktlintFormat` also re-sorted two import lines in `SharedAppController.kt`, so the hygiene commit `4986b87` touches that one production file too — imports only, no statement changed. Correction to the earlier premise: the 8 violations named for `AgentCard.kt`/`AgentsContent.kt`/`ChatTopBar.kt`/`StatusChip.kt` are **gone from main** (`grep` count 0). Hygiene unit lands on main as its own commit before the tag.
- `OnboardingParityTest :: OB-5` is **intermittent, not green**: `TimeoutCancellationException: Timed out waiting for 60000 ms` inside `DataStoreSettingsStore.first()` in one full run, passing inside the next full run and alone in 18 s. Historical hypothesis: three concurrent heavy builds on this host (unconfirmed; T27b does not establish this cause). The timeout was not raised and the test was not skipped.

## Direct-mode contract gaps found after landing (not yet fixed)

### G1 — the app never advertises `enc1`, so the socket only ever sends it the content-free variant
Relay filters websocket delivery of sealed content to connections whose `deviceId` equals the prompt's `sealedFor` **and** that advertised `enc1` (relay main `42a7317`). The app's hello carries no capabilities:
- `protocol/src/commonMain/kotlin/dev/j3pf/rp/protocol/Models.kt:469-474` — `AppHello(deviceId, app, subscriptions)`; there is no `caps` field.
- The only `caps` in the protocol belongs to another model (`Models.kt:69`), not to the app handshake.
- Every sender passes exactly that shape: `shared-ui/.../SharedAppController.kt:718` and `:1126`, `app/.../push/DirectPushService.kt:174`, `app/.../data/net/RelayConnection.kt:87`.
Consequence: with a sealed-capable device the relay still classifies this app as a non-`enc1` peer, so over the websocket it receives the content-free `prompt.opened` (title only, `message` null, `options` empty, `redacted` true) and **never** the sealed prompt body. The sealing work in `:protocol`/`:data-core` therefore cannot be exercised end-to-end over WS until the handshake advertises the capability. The push path is separate and does receive `enc`.
This is a contract gap, not a regression from the rebase: the branch implemented sealing without ever adding `caps` to `AppHello`. It must be fixed before the direct-mode feature is called working, and it needs its own unit (wire contract change) — not a silent edit inside this consolidation.

### G2 — authoritative `PushPromptBody` field list (relay main `42a7317`)
Files: `packages/protocol/src/push.ts`, `src/domain/prompts.ts`, `src/push/dispatcher.ts`. After decryption the inner payload is a full `PushPromptBody`: `pushId?`, `promptId`, `agentId`, `agentLabel`, `machineId`, `machineName`, `machineContext`, `kind`, `category`, `title` (SealedText), `message` (plain string maxLength 500 **or** Sealed, nullable), `options[]` of `{ id, label: SealedText }`, `allowFreeText`, `danger?`, `redacted?`.
Two layers, and mixing them up is a silent failure: (1) `enc` carries the machine-sealed `PushPromptBody` — that is what the app opens; (2) the whole `{ pushId, enc }` is then encrypted again by the relay to the device push key, with `aps` attached outside by `wrapApnsPayload`. `aps` is never inside the encrypted content and nothing travels in plaintext beside the sealed payload.
Three consequences, each a test shape: a missing `allowFreeText` or a `title` that is not `SealedText` is a contract violation to surface, never a default; `redacted: true` with `message: null` and `options: []` is the EXPECTED shape for a peer that cannot open sealed content (this is the S12 fifth state) and must render a real state, not a blank screen; the app never receives `push[]` over the websocket at all, because the relay deletes it from the broadcast `prompt.opened` — so the three-shape handling covers the WS path and this list covers the push path.

### G5 — second pre-existing flake in the same class as OB-5
`app/src/test/java/dev/j3pf/rp/data/repo/HostGatewayWireContractTest.kt::sequentialGatewayCallsInOneDefaultCoroutinePreserveSendOrder` asserted `assertEquals(callerThread, Thread.currentThread().name)` inside `withContext(Dispatchers.Default)`. A coroutine may resume on any worker of the same pool, so the equality fails under load (`DefaultDispatcher-worker-8` vs `-1`) while the invariant holds. File byte-identical to `origin/main`. Fixed as its own unit by asserting `ContinuationInterceptor` identity — the actual invariant, "no dispatcher hop" — and dropping the worker-name equality; the order and body assertions already cover the real behaviour. Not a skip, not a retry, not a raised timeout.

### G3 — two "redacted" situations look identical on the wire; only one is distinguishable today
Rp-plugin is implementing TOFU device-key pinning: the machine pins `deviceId + pubkey` at first pairing and a **changed** key is a hard reject needing an explicit re-pair on the machine. The relay then simply stops sending sealed content, so the app receives the content-free variant — the same bytes it receives when it does not advertise `enc1` at all.
What the app can distinguish **today**: a direct session pins the machine fingerprint at pairing (`Session.fingerprint`), and `E2eContent` keeps the machine keys it observes in `app.welcome`/`machines.update`. So *announced pubkey ≠ pinned fingerprint* **is** observable and is a real, actionable signal: "this machine's key changed — re-pair required".
What it **cannot** distinguish: the relay is still delivering content-free variants while the announced key still matches the pinned one. There is no reason code and no trust event on the wire; `prompt.opened` says `redacted: true` and nothing more. A capability state and a trust rejection are byte-identical in that case.
Decision (orchestrator, L21): **no new relay field in this release.** Implement the fingerprint-mismatch case as actionable; where the key still matches, show "contenido oculto por la PC" **and always offer the re-pair action**, with a label that does not claim to know why. The missing signal is recorded as a **named cross-repo follow-up** with the three options so a later release can close it: (a) a reason field on the content-free `prompt.opened` (`redactedReason: "no-cap" | "untrusted"`), (b) a `pair.revoked`/trust event from the machine, (c) the relay echoing the connection's own `enc1` classification back to the client. Documenting the gap is not faking the UX.

### G4 — the send path fails open to plaintext where the plugin's review called the same shape a defect
`data-core/.../crypto/E2eContent.kt:196-210` (`sealForAgent`) returns `TextOrSealed.Clear(plain)` when there is no pair key, when `contentKey(keyId)` is null (fingerprint mismatch or no machine key), and when the machine did not announce `enc1`. The KDoc states this deliberately. For a **direct** pairing with a pinned fingerprint the user believes the content is sealed, so falling back to plaintext because the key is missing or changed sends cleartext on a channel the user believes is sealed. Rp-plugin's native review flagged the equivalent fail-open as a real defect and it was fixed there. **Decision (orchestrator, L21): fail closed, but only in the state where a sealed channel was actually promised.** Two states hide behind that one `Clear(plain)` and they get opposite treatment:
1. **The machine never announced `enc1`.** No sealed channel ever existed for this peer, so clear text is the honest path and the UI must say "sin cifrado para esta PC". Failing closed here would break messaging with every older plugin for no security gain; what must never happen is the UI claiming E2E in this state.
2. **The machine announced `enc1` and we lack a key, or `contentKey(keyId)` is null because the fingerprint no longer matches.** The user's belief in a sealed channel is correct by intent, so clear text is a privacy breach with no signal: do not send, surface a visible error, offer re-pair.
Rule: sealing is mandatory whenever a sealed channel was advertised and the peer was trusted; clear text is permitted only where no sealed channel was ever promised, and then the UI must not promise one. Unit scope: the two-state split, the visible failure path for state 2, one test per direction asserting the **absence of plaintext on the wire** in state 2 (not merely a thrown error — the plugin's lesson), a test that state 1 never renders an E2E claim, and the copy in the repository's Spanish voice. Lands before the app tag, its own unit.

## Rebase record (F1)
`git rebase origin/main` from `b2686eb` onto `b3e9ce9`: 16 commits replayed, new head **`aaad291`**, `git rev-list --left-right --count origin/main...HEAD` → `0 16`. Four conflict rounds, 14 paths, every one an adaptation rather than a redesign:
- **4/16 `4eb8029`** — `Session.kt`: kept main's wrapped `wsBase` formatting and added `isDirect` + the `ENDPOINT_*` companion. `EncryptedKeyValueSecretStore.kt`: main's packed `K_SESSION_V2` JSON wins over the branch's per-key writes, so `endpointKind`/`fingerprint` moved *into* `encodeSessionJson`/`decodeSessionJson` (absent fields decode as relay / null). The legacy per-key path still reads both keys, which is what migrates a pre-v2 store.
- **5/16 `91e1ecc`** — `app/…/SecretStore.kt`: same pattern on the Android side (packed `session_v2` + `remove(K_ENDPOINT_KIND)`/`remove(K_FINGERPRINT)` as legacy cleanup). `RpRoot.kt`: took main's master-detail structure and re-applied the branch's four pairing edits (deep link, `ScanScreen.onResult`, `PairScreen`, pending-pair dialog). `SharedAppController.kt`: kept main's `if (secrets.current() == null)` guard and passed the v2 fields through it. `SecretStoreScaffoldTest.kt`: the per-key counts (7/8) were wrong under the packed model; now asserts one `session_v2` entry.
- **8/16 `c3185d0`** — `README.md`: main's feature bullets kept, the direct-mode bullet moved to the top and relabelled `v0.11.0` (it ships now, not in v0.10.0).
- **11/16 `39163cf`** — `RpApp.kt`: kept both imports/injections (`SecretStore` + `AppScope`/`biometricAuthorizer`). `EncryptedKeyValueSecretStore.kt`: kept main's `cryptoFactory` parameter and added the `DeviceKeyStore` supertype. `PlatformAppScope.ios.kt`: `DEVICE_KEY_TAG` added to the known-keys list.
- **12/16 `0468d59`** — `ChatRepository.kt`: kept main's `bumpOutboxAttempt` **and** the branch's `sealText`. `ChatDeliveryPolicy.kt`: kept `bumpOutboxAttempt`/`maxOutboxAttempts` and `sealText`, both imports. `ChatDeliveryPolicyTest.kt`: kept main's import block.
- **13/16 `cf4e69f`** — `PushRouter.kt`: merged the three imports (`Log`, `E2eContentHub`, `SealedContent`).
- No commit dropped, skipped or reworded by the rebase itself. Two content adaptations: the README version label, and the test counts above.

### First verification attempt: real red, and why it was red
`assembleDebug test` (attempt 1) failed at `relay-client/…/ChatDeliveryPolicy.kt:236` — `msg.text.trim()` after `UserMessage.text` became `TextOrSealed`: main added the `localSent` optimistic-echo bookkeeping *after* the branch point, and it assumed `String`. Attempt 2 failed on my own partial fix: I put the parameter on `deliver()` when the bookkeeping actually lives in `retry()`. Final fix: `retry()` records the echo with `msg.text.clearText?.trim().orEmpty()`; with sealing active the outbox message carries no plaintext, so nothing is recorded there (documented, not hidden). `deliver()` was left unchanged.
Attempt 3 and 4 then exposed three **renamed-helper** errors that no conflict marker shows, because they only appear where branch code and main code live side by side: `getDecrypted(...)` (branch) does not exist in main's `EncryptedKeyValueSecretStore` — replaced by `decryptValue(crypto, key, raw)` at `readDeviceKey` and the two legacy reads; and the Android `SecretStore.readDeviceKey` called `get(tag)`, a branch-only helper main does not have — now `decryptField(tag)`. A compile sweep of all modules including `:shared-ui:compileKotlinIosSimulatorArm64` is green (attempt 5 in the report's numbering is the full suite).
Also: the first run was launched as `./gradlew … 2>&1 | tail -80`, so the shell reported exit 0 while gradle had failed. Every later run prints `${PIPESTATUS[0]}` on its own line.
