# Pending work — handoff after the 2026-12-03/04 session

Written at the owner's request to close the session with the remaining work named, so it can be picked up
later without re-deriving it. Everything below was verified in this session unless it says otherwise.

**This worktree is the live tree.** `Rp-app/.worktrees/onboarding` on `fix/t27-jvm-hang` @ `b6ba3a3` carries
the current document and code. The copy of `odd/tasks/main-consolidation.md` in the root clone is **stale**
— do not read or edit that one.

## What is already done and verified

| Unit | Commit | Evidence |
| --- | --- | --- |
| T27 measurement (the 30 min JVM hang never reproduced) | `317b686` | docs only; XML sum 100 suites / 556 tests / 0 failures, forced `--rerun` |
| A2 test-hang probe | `7bb8e84` | 3 files, **+144/−4** (`scripts/test-hang-probe.sh`, `AGENTS.md`, doc), no production code |
| T27b closed as capture (three hypotheses refuted) | `2a3d9fd` | docs only; refutations measured, not argued |
| C2 sealing lambda + iOS stub removed | `b6ba3a3` | 6 files, +187/−6; `:relay-client:jvmTest` 112/112; app suite 556 tests, 0 failures, 8 m 18 s |

C2 passed a native review: lineage `review-f4831884f91517f1`, tier `high`, lenses `risk` + `reliability`,
state `approved`, authority burned. Its two findings are advisory and belong to R3 below, not to C2.

**C2 does not close the `enc1` promise.** It makes the sealing decision mandatory (compile-time) and removes
the iOS stub. The fail-open described in G4-1 is still open, so release notes must not claim "no plaintext".

## G4-1 — `sealForAgent` conflates two states and returns `Clear` for both (blocking for the tag)

`E2eContent.kt:227-236` returns `TextOrSealed.Clear(text)` both when the peer never announced `enc1`
(honest clear text) and when it did announce it but the key is missing or the fingerprint no longer matches
the pin (a real breach: the user believes the message is encrypted).

Required behaviour:

1. Split the two states. Never announce E2E in the UI for the first one; never send clear text for the second.
2. On the second, **fail closed**: visible error and a re-pair path. Never a silent drop, never a swallowed
   exception. The two sub-cases ("no key for this device" / "the key changed") deserve different messages if
   the code can tell them apart; if it cannot, say why in the doc.
3. Wire assertion: in the second state no clear text leaves, on WS, HTTP fallback and outbox replay.

Surfaces: `E2eContent.kt`, its tests, `ChatRepositoryTest.kt`, one controller test for the visible error.
No persisted settings shape change, no screenshot baselines, no `withTimeout(60_000)` edits.

## G4-2 — the same fallback in the push path (not covered by any C2 test)

`PromptActionReceiver.kt:187` carries the same `?: TextOrSealed.Clear(text)` and writes the push answer to the
outbox. It has no wire test.

**Answered, and the answer is yes — it reaches the wire.** `ChatDeliveryPolicy.retry()` does not re-seal: it
fetches the persisted message (`platform.findOutboxMessage(s.relayId, clientMsgId)`) and hands it to
`deliver(msg, updateState)` unchanged. Sealing happens only in `send()` (`ChatDeliveryPolicy.kt:60`), before
the message is queued. So a `Clear` written by `PromptActionReceiver` is replayed in clear on the next retry.
The test for this path must assert on the byte of the **replay**, not on the first send — an assertion on the
first send passes while the leak survives.

## G4 — a design constraint that will decide the shape of the fix

`relay-client` depends only on `:protocol` (`relay-client/build.gradle.kts:18`), so the delivery policy cannot
name a type from `data-core`. Separating "honest clear text" from "refuse to send" therefore has two routes:

- **(a) A small type in `:protocol`** (e.g. a sealed result instead of `TextOrSealed`). Cleaner, but it touches
a contract module shared with the relay — a larger surface that must be justified on its own.
- **(b) A message channel**: a second required lambda next to `sealText`, e.g.
  `sealingRefusal: (agentId: String) -> String?`, with the per-case text worded in `data-core`, surfaced as
  `SendResult.Failed(message)` — which the UI already renders (`handleSendErrorCode` / `ChatViewModel`).

Route (b) fits the surfaces listed above; route (a) is better engineering if the owner accepts the contract
change. Decide deliberately, and write the reason in the doc — the two routes give different error copy and
different blast radius.

**Read this before delegating G4 to a worker.** Three worker attempts produced zero writes: one timed out, two
waited for a handoff that never arrived, and the third burned 96 turns and 483 tool calls in 70 minutes without
writing a single byte. G4 was stopped at that point and its partial edits reverted. A worker handed "G4" alone
will do the same. Give it the file, the two exact states, the chosen route from above, and the name of the test
that must go red first — or write it inline.

## R3-001 / R3-002 — the probe installed in A2 is not trustworthy yet

Both come from the native review (`reliability` lens), verbatim:

- **R3-001** (`scripts/test-hang-probe.sh:87`) — *"`self_check` requires at least one jstack dump file to
  exist, but `dump` only writes those files for PIDs returned by `jps`. The fake 'Gradle' used by the
  self-check is a bash/sleep process (not a JVM), so on a machine with no other JVM running (for example
  after `./gradlew --stop`, or a fresh CI container) `dump` writes only the jps listing and `compgen -G` over
  the expected jstack glob finds nothing, making `--self-check` print SELF_CHECK_FAILED even though the
  detector itself works. The check is therefore not hermetic and succeeds only because of an unrelated JVM
  that happens to be running."*
- **R3-002** (`scripts/test-hang-probe.sh:52-62`) — *"Once the XML test count stays unchanged for
  `STABLE_SECONDS`, the probe dumps, sleeps `DWELL_SECONDS`, and then declares HANG_DETECTED purely from the
  Gradle process still being alive. It never re-reads `count_tests` between the dwell and the verdict, so any
  legitimate pause in XML emission longer than `STABLE_SECONDS` that is followed by continued progress is
  misreported as a hang and the run is killed with exit 3. The measured 60 s OB-5 DataStore block exceeds the
  default 45 s stable threshold, so a mid-suite occurrence of that known flake would false-positive, and the
  journal records only a single-class smoke run for the probe, leaving this full-suite path unverified."*

R3-002 is the one that matters: the detector false-positives on exactly the phenomenon it was built to
measure. A detector that cries wolf on the known case is worse than none. Fix the self-check so it passes
**without** a foreign JVM, and make the verdict re-read the count after the dwell window.

## T27b — open as a capture task, cause unknown

Measured, not explained: the write **completes** in the same `DataStore` instance the reader is already
subscribed to, and the value still does not arrive within 60 s, with no thread inside DataStore. `jstack`
cannot name it because nothing is blocked: it is a suspended coroutine in `StateFlowImpl.collect`.

Refuted already (do not re-test these): cross-instance reads/writes (0 of 6 runs), divergent in-memory cache
(one `PreferenceDataStoreFactory.create` in the harness), late subscriber losing the emission (its own gate:
2 red of 5).

Rate is context-dependent, not random: isolated and instrumented `OB-5` fails 6/6, isolated uninstrumented
2/3, class level ~1 of 3, full app suite passed twice. Next step: read `DataStoreImpl.data` / `readAndInit` /
`inMemoryCache` in the resolved version — not another timing probe. The isolation recipe is in
`main-consolidation.md`.

## Still open from before this session

- **T28** — `ChatRepositoryTest > resync cancels previous timeout timer` failed once in CI, cause unknown,
  unreproduced. Do not invent a cause; measure on a loaded runner.
- **T29/T30** — `ci.yml` has no ktlint task, so the lint standard is unenforced; five violations arrived with
  a foreign merge and were deliberately left alone.
- **Contract gate is not immutable — fixed in `13fd059`.** The `protocol` job of `ci.yml` used to clone
  relay **main**; it now clones the contract tag (`v0.11.0` by default, `RELAY_CONTRACT_TAG` overrides it)
  and the synced fixtures were verified byte-identical against that tag (171 files, no diff). Nothing
  pending here.
- **`release.yml` published the wrong notes for any tag after v0.9.0 — fixed in `b831abf`.** It used to
  hardcode `body_path: docs/RELEASE_NOTES_v0.9.0.md`; today the file is derived from the tag
  (`docs/RELEASE_NOTES_${GITHUB_REF_NAME}.md`, lines 105-122) and the step fails if that file does not
  exist, so a newer tag cannot silently publish older notes. Nothing pending here.
- **Onboarding partials** — S12/T13 failure states and S13/T14 project selection not implemented; six
  screenshot baselines not regenerated. `ios.yml` **did** pass in full on the v0.11.0 tag
  (`187cea4`, run 47380982019, 43 m 47 s: compile, install, launch, screenshot), so the gate is proven;
  what is not proven is walking the onboarding flow by hand on an iPhone and sealing in runtime on a
  device. Do not turn the CI green into more than it is.

## Release state

- **Rp-plugin `v0.7.0`**: code complete and verified, nothing pending but the owner's tag decision. Its
  native review lineage `review-9ac111fa457e1a57` is stopped (`escalated`, invalidator rejected the
  correction) and stays stopped — resuming it is an owner decision using the binding the stop itself prints,
  never a fresh lineage over its successor. `assess` says `reviewDue: false`.
- **Rp-app `v0.11.0`**: blocked on G4-1, then release notes that state the limits honestly (no "no plaintext"
  claim, no "CI green at tag time" without re-verifying the exact sha).
- **Rp-relay**: v0.10.0 published on tag `d1bb912`, nothing pending. Production container version was never
  verified (SSH denied): `ssh drift@192.168.18.138 'docker inspect rp-relay --format "{{.Config.Image}}"'`.

Risk for G4-1: **item 2** (a confidentiality boundary: today a promise of encryption is made without
encryption) and **item 3** (wire behaviour the relay retransmits).
