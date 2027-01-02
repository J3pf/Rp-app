package dev.j3pf.rp.push

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import dev.j3pf.rp.FakeSecretStore
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.crypto.EndpointIdentity
import dev.j3pf.rp.data.crypto.MachinePinStore
import dev.j3pf.rp.data.crypto.P256
import dev.j3pf.rp.data.crypto.PlatformEcdh
import dev.j3pf.rp.data.crypto.SealedContent
import dev.j3pf.rp.data.crypto.loadOrCreateDeviceIdentity
import dev.j3pf.rp.data.db.RpDatabase
import dev.j3pf.rp.data.net.ApiResult
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.net.MessageBus
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.data.net.RelayConnection
import dev.j3pf.rp.data.repo.AgentsRepository
import dev.j3pf.rp.data.repo.ChatRepository
import dev.j3pf.rp.data.repo.MachinesRepository
import dev.j3pf.rp.data.repo.PromptsRepository
import dev.j3pf.rp.data.repo.SettingsRepository
import dev.j3pf.rp.data.secure.SecretStore
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.data.secure.TransientSecretStoreException
import dev.j3pf.rp.domain.model.toEntity
import dev.j3pf.rp.inMemoryDb
import dev.j3pf.rp.platform.AndroidNetworkMonitor
import dev.j3pf.rp.platform.AndroidPushEnvelopeCrypto
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.AgentsUpdate
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.AnswerPromptRequest
import dev.j3pf.rp.protocol.AppWelcome
import dev.j3pf.rp.protocol.Danger
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MachineSummary
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptCategory
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.PushKind
import dev.j3pf.rp.protocol.PushPromptBody
import dev.j3pf.rp.protocol.PushSettledBody
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.testClient
import dev.j3pf.rp.testSession
import dev.j3pf.rp.util.stableId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ForjaT52PushSecurityTest {
    private lateinit var ctx: Application
    private lateinit var nm: NotificationManager
    private lateinit var server: MockWebServer
    private lateinit var db: RpDatabase
    private lateinit var secrets: FakeSecretStore
    private lateinit var settings: SettingsRepository
    private lateinit var factory: NotificationFactory
    private lateinit var router: PushRouter

    private val agentId = "M1:agent-1"

    @Before
    fun setUp() = runBlocking {
        ctx = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx, Configuration.Builder().build())
        shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        nm = ctx.getSystemService(NotificationManager::class.java)
        nm.cancelAll()
        PendingAnswerStore.clearAll(ctx)
        DirectPushService.clearFcmActive()
        server = MockWebServer().also { it.start() }
        db = inMemoryDb(ctx)
        secrets = FakeSecretStore(ctx, testSession(server.url("/").toString()))
        settings = SettingsRepository(ctx)
        settings.setAgentMuted(agentId, false)
        settings.setCriticalAlways(false)
        factory = NotificationFactory(ctx, NotificationChannels(ctx), settings, NotificationDeduper(db.dedup()))
        router =
            PushRouter(
                factory,
                NotificationDeduper(db.dedup()),
                AndroidPushEnvelopeCrypto(),
                secrets,
                settings,
                db.prompts(),
                RelayApi(testClient(), secrets),
            )
    }

    @After
    fun tearDown() {
        E2eContentHub.reset()
        PendingAnswerStore.clearAll(ctx)
        DirectPushService.clearFcmActive()
        if (::db.isInitialized) db.close()
        if (::server.isInitialized) runCatching { server.shutdown() }
        WorkManagerTestInitHelper.closeWorkDatabase()
    }

    // ───────────────────────────── SessionRecovery ─────────────────────────────

    @Test
    fun `ensureSessionAndE2eReady recovers via reloadIfNeeded and installs E2eContentHub`() {
        val recovered = testSession(server.url("/").toString(), relayId = "r-recovered")
        val coldSecrets =
            object : SecretStore(ctx) {
                private val keys = mutableMapOf<String, String>()
                var reloadCalls = 0

                init {
                    sessionState.value = null
                }

                override fun current(): Session? = sessionState.value

                override fun reloadIfNeeded(): Session? {
                    reloadCalls++
                    sessionState.value = recovered
                    return recovered
                }

                override fun readDeviceKey(tag: String): String? = keys[tag]

                override fun writeDeviceKey(
                    tag: String,
                    value: String,
                ) {
                    keys[tag] = value
                }

                override fun loadMachinePubkeys(): Map<String, String> = emptyMap()

                override fun loadMachinePins(): Map<String, String> = emptyMap()
            }

        E2eContentHub.reset()
        assertNull(E2eContentHub.current())

        val result = ensureSessionAndE2eReady(coldSecrets)
        assertIs<SessionRecoveryResult.Ready>(result)
        assertEquals("r-recovered", result.session.relayId)
        assertTrue(result.e2eReady)
        assertEquals(1, coldSecrets.reloadCalls)
        assertNotNull(E2eContentHub.current())
    }

    @Test
    fun `ensureSessionAndE2eReady distinguishes transient Keystore error from genuinely logged out`() {
        val transientThrowingSecrets =
            object : SecretStore(ctx) {
                init {
                    sessionState.value = null
                }

                override fun current(): Session? = null

                override fun reloadIfNeeded(): Session? = throw TransientSecretStoreException("Keystore locked")
            }
        assertIs<SessionRecoveryResult.TransientError>(ensureSessionAndE2eReady(transientThrowingSecrets))

        // Real SecretStore transient flag path (persisted session_v2 on disk + KeyStoreException from buildAead)
        val rawPrefs = ctx.getSharedPreferences(SecretStore.PREFS, Context.MODE_PRIVATE)
        rawPrefs.edit().putString(SecretStore.K_SESSION_V2, "dGVzdA==").commit()
        try {
            val keystoreLockedStore =
                object : SecretStore(ctx) {
                    override fun buildAead(): com.google.crypto.tink.Aead =
                        throw java.security.KeyStoreException("AndroidKeyStore temporarily unavailable")
                }
            assertNull(keystoreLockedStore.current())
            assertIs<SessionRecoveryResult.TransientError>(ensureSessionAndE2eReady(keystoreLockedStore))
        } finally {
            rawPrefs.edit().clear().commit()
        }

        // Genuinely logged-out store (no session, no transient error flag)
        val loggedOutSecrets = FakeSecretStore(ctx, null)
        assertEquals(SessionRecoveryResult.LoggedOut, ensureSessionAndE2eReady(loggedOutSecrets))
    }

    // ───────────────────────────── PushRouter ─────────────────────────────

    @Test
    fun `PushRouter drops already-expired prompts without posting a notification`() = runBlocking {
        val expiredPrompt =
            PushPromptBody(
                promptId = "01EXPIRED",
                agentId = agentId,
                agentLabel = "api",
                machineId = "M1",
                machineName = "PC",
                kind = PromptKind.CONFIRM,
                category = PromptCategory.PERMISSION,
                title = "Old prompt",
                danger = Danger.LOW,
                expiresAt = System.currentTimeMillis() - 5_000L,
            )
        val json = RpJson.encodeToJsonElement(PushPromptBody.serializer(), expiredPrompt) as JsonObject
        assertTrue(router.handleDirect(PushKind.PROMPT, json, pushId = "p-exp"))
        assertNull(
            shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId("01EXPIRED")),
            "Already-expired prompt must not post a notification",
        )
    }

    @Test
    fun `PushRouter enforces strict JSON boolean for redacted and blocks context tool placeholder and non-array options`() = runBlocking {
        secrets.save(
            testSession(server.url("/").toString()).copy(
                endpointKind = Session.ENDPOINT_DIRECT,
                fingerprint = "qLNV4haRjb3tLsm-JOmlOP",
            ),
        )
        E2eContentHub.install(secrets, secrets, secrets) { secrets.current()?.fingerprint }

        val stringRedacted =
            buildJsonObject {
                put("promptId", JsonPrimitive("01STR-RED"))
                put("agentId", JsonPrimitive(agentId))
                put("machineId", JsonPrimitive("M1"))
                put("kind", JsonPrimitive(PromptKind.CONFIRM))
                put("title", JsonPrimitive("Spoofed"))
                put("redacted", JsonPrimitive("true"))
            }
        val redactedWithTool =
            buildJsonObject {
                put("promptId", JsonPrimitive("01RED-TOOL"))
                put("agentId", JsonPrimitive(agentId))
                put("machineId", JsonPrimitive("M1"))
                put("kind", JsonPrimitive(PromptKind.CONFIRM))
                put("title", JsonPrimitive("PC · api"))
                put("redacted", JsonPrimitive(true))
                put("tool", JsonPrimitive("bash"))
            }
        val redactedWithContext =
            buildJsonObject {
                put("promptId", JsonPrimitive("01RED-CTX"))
                put("agentId", JsonPrimitive(agentId))
                put("machineId", JsonPrimitive("M1"))
                put("kind", JsonPrimitive(PromptKind.CONFIRM))
                put("title", JsonPrimitive("PC · api"))
                put("redacted", JsonPrimitive(true))
                put("context", buildJsonObject { put("risk", JsonPrimitive("high")) })
            }
        val redactedWithPlaceholder =
            buildJsonObject {
                put("promptId", JsonPrimitive("01RED-PH"))
                put("agentId", JsonPrimitive(agentId))
                put("machineId", JsonPrimitive("M1"))
                put("kind", JsonPrimitive(PromptKind.INPUT))
                put("title", JsonPrimitive("PC · api"))
                put("redacted", JsonPrimitive(true))
                put("placeholder", JsonPrimitive("secret hint"))
            }
        val redactedWithNonArrayOptions =
            buildJsonObject {
                put("promptId", JsonPrimitive("01RED-OPT-STR"))
                put("agentId", JsonPrimitive(agentId))
                put("machineId", JsonPrimitive("M1"))
                put("kind", JsonPrimitive(PromptKind.SELECT))
                put("title", JsonPrimitive("PC · api"))
                put("redacted", JsonPrimitive(true))
                put("options", JsonPrimitive("not-an-array"))
            }

        assertFalse(router.handleDirect(PushKind.PROMPT, stringRedacted, pushId = "s1"))
        assertFalse(router.handleDirect(PushKind.PROMPT, redactedWithTool, pushId = "s2"))
        assertFalse(router.handleDirect(PushKind.PROMPT, redactedWithContext, pushId = "s3"))
        assertFalse(router.handleDirect(PushKind.PROMPT, redactedWithPlaceholder, pushId = "s4"))
        assertFalse(router.handleDirect(PushKind.PROMPT, redactedWithNonArrayOptions, pushId = "s5"))
        assertTrue(shadowOf(nm).allNotifications.isEmpty())
    }

    @Test
    fun `PushRouter enforces strict E2E for TOFU-pinned machines and when pin store is unavailable`() = runBlocking {
        // 1. Non-direct relay session without QR fingerprint, but machine M1 is TOFU-pinned.
        val pair = PlatformEcdh.generate()!!
        val pubkey = P256.publicPointToSpkiBase64Url(pair.publicPoint)!!
        E2eContentHub.install(secrets, secrets, secrets) { secrets.current()?.fingerprint }
        E2eContentHub.observe(
            MsgType.MACHINES_UPDATE,
            RpJson.parseToJsonElement(
                """{"upsert":[{"machineId":"M1","name":"PC","online":true,"caps":["enc1"],"pubkey":"$pubkey"}]}""",
            ) as JsonObject,
        )
        assertTrue(E2eContentHub.isMachinePinned("M1"))

        val plaintextPrompt =
            PushPromptBody(
                promptId = "01TOFU-DOWNGRADE",
                agentId = agentId,
                agentLabel = "api",
                machineId = "M1",
                machineName = "PC",
                kind = PromptKind.CONFIRM,
                category = PromptCategory.PERMISSION,
                title = "Downgraded plaintext",
            )
        val json = RpJson.encodeToJsonElement(PushPromptBody.serializer(), plaintextPrompt) as JsonObject
        assertFalse(
            router.handleDirect(PushKind.PROMPT, json, pushId = "p-tofu"),
            "TOFU-pinned machine must reject unsealed non-redacted prompt push",
        )
        assertTrue(shadowOf(nm).allNotifications.isEmpty())

        // 2. Pin store unavailable -> fail closed even for unpinned machine M2 on plain relay session.
        val brokenPinStore =
            object : MachinePinStore {
                override fun loadMachinePins(): Map<String, String> = throw RuntimeException("Keystore unavailable")

                override fun saveMachinePins(pins: Map<String, String>) = Unit

                override fun clearMachinePins() = Unit
            }
        E2eContentHub.reset()
        E2eContentHub.install(secrets, secrets, brokenPinStore) { null }
        assertTrue(E2eContentHub.isPinStoreUnavailable)

        val unpinnedPrompt =
            RpJson.encodeToJsonElement(
                PushPromptBody.serializer(),
                plaintextPrompt.copy(promptId = "01PIN-UNAVAIL", machineId = "M2", agentId = "M2:agent-2"),
            ) as JsonObject
        assertFalse(
            router.handleDirect(PushKind.PROMPT, unpinnedPrompt, pushId = "p-unavail"),
            "Pin store unavailability must fail closed on unsealed prompts",
        )
        assertTrue(shadowOf(nm).allNotifications.isEmpty())
    }

    @Test
    fun `PushRouter blocks cross-machine sealed push impersonation via E2eContentHub openSealedPush`() = runBlocking {
        val m1Pair = PlatformEcdh.generate()!!
        val m1Pub = P256.publicPointToSpkiBase64Url(m1Pair.publicPoint)!!
        val m2Pair = PlatformEcdh.generate()!!
        val m2Pub = P256.publicPointToSpkiBase64Url(m2Pair.publicPoint)!!
        val m2KeyId = EndpointIdentity.keyIdOfPubkey(m2Pub)!!

        E2eContentHub.install(secrets, secrets, secrets) { secrets.current()?.fingerprint }
        val device = loadOrCreateDeviceIdentity(secrets)!!
        E2eContentHub.observe(
            MsgType.MACHINES_UPDATE,
            RpJson.parseToJsonElement(
                """{"upsert":[
                    {"machineId":"M1","name":"PC1","online":true,"caps":["enc1"],"pubkey":"$m1Pub"},
                    {"machineId":"M2","name":"PC2","online":true,"caps":["enc1"],"pubkey":"$m2Pub"}
                ]}""",
            ) as JsonObject,
        )

        // Machine M2 seals a prompt claiming to belong to Machine M1!
        val spoofed =
            PushPromptBody(
                promptId = "01IMPERSONATE",
                agentId = "M1:agent-1",
                agentLabel = "api",
                machineId = "M1",
                machineName = "PC1",
                kind = PromptKind.CONFIRM,
                category = PromptCategory.PERMISSION,
                title = "Impersonated prompt",
            )
        val shared = PlatformEcdh.sharedSecret(m2Pair.privateBlob, device.publicPoint)!!
        val key = SealedContent.deriveContentKey(m2KeyId, device.keyId, shared)
        val sealed = SealedContent.seal(key, m2KeyId, RpJson.encodeToString(PushPromptBody.serializer(), spoofed), "push")
        val enc =
            buildJsonObject {
                put("s", JsonPrimitive(1))
                put("k", JsonPrimitive(sealed.keyId))
                put("n", JsonPrimitive(sealed.nonce))
                put("c", JsonPrimitive(sealed.ciphertext))
            }

        assertFalse(
            router.handleDirect(PushKind.PROMPT, JsonObject(emptyMap()), pushId = "p-imp", enc = enc),
            "Cross-machine sealed push signed by M2 claiming M1 must be rejected",
        )
        assertTrue(shadowOf(nm).allNotifications.isEmpty())
    }

    @Test
    fun `PushRouter short-circuits v1 machines fetch on Direct Mode fingerprint mismatch and enforces single-flight cooldown`() = runBlocking {
        // 1. Direct Mode fingerprint mismatch -> 0 /v1/machines calls.
        secrets.save(
            testSession(server.url("/").toString()).copy(
                endpointKind = Session.ENDPOINT_DIRECT,
                fingerprint = "qLNV4haRjb3tLsm-JOmlOP",
            ),
        )
        E2eContentHub.install(secrets, secrets, secrets) { secrets.current()?.fingerprint }
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"machines":[]}"""))

        val mismatchedEnc =
            buildJsonObject {
                put("s", JsonPrimitive(1))
                put("k", JsonPrimitive("BBBBBBBBBBBBBBBBBBBBBB"))
                put("n", JsonPrimitive("AAAAAAAAAAAAAAAA"))
                put("c", JsonPrimitive("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
            }
        assertFalse(router.handleDirect(PushKind.PROMPT, JsonObject(emptyMap()), pushId = "p-mis", enc = mismatchedEnc))
        assertEquals(0, server.requestCount, "Fingerprint mismatch in Direct Mode must not call /v1/machines")

        // 2. Single-flight + cooldown gate for repeated unknown-key pushes on relay session.
        secrets.save(testSession(server.url("/").toString()))
        E2eContentHub.reset()
        E2eContentHub.install(secrets, secrets, secrets) { null }
        var now = 100_000L
        val fetchCount = AtomicInteger(0)
        val fetchStarted = CompletableDeferred<Unit>()
        val releaseFetch = CompletableDeferred<Unit>()
        val gatedRouter =
            PushRouter(
                factory = factory,
                deduper = NotificationDeduper(db.dedup()),
                pushEnvelopeCrypto = AndroidPushEnvelopeCrypto(),
                secrets = secrets,
                settings = settings,
                promptDao = db.prompts(),
                fetchMachines = {
                    if (fetchCount.incrementAndGet() == 1) {
                        fetchStarted.complete(Unit)
                        releaseFetch.await()
                    }
                    ApiResult.Ok(emptyList<MachineSummary>())
                },
                nowMs = { now },
                machinesRefreshCooldownMs = 30_000L,
            )

        val d1 = async { gatedRouter.handleDirect(PushKind.PROMPT, JsonObject(emptyMap()), pushId = "p-1", enc = mismatchedEnc) }
        fetchStarted.await()
        val d2 = async { gatedRouter.handleDirect(PushKind.PROMPT, JsonObject(emptyMap()), pushId = "p-2", enc = mismatchedEnc) }
        releaseFetch.complete(Unit)
        assertFalse(d1.await())
        assertFalse(d2.await())
        assertEquals(1, fetchCount.get(), "Concurrent unknown-key pushes must coalesce via single-flight + cooldown")

        // Within cooldown (t + 5s) -> still 1 fetch.
        now += 5_000L
        assertFalse(gatedRouter.handleDirect(PushKind.PROMPT, JsonObject(emptyMap()), pushId = "p-3", enc = mismatchedEnc))
        assertEquals(1, fetchCount.get(), "Unknown-key push within cooldown must not refetch /v1/machines")

        // After cooldown (t + 30s) -> allows a fresh retry.
        now += 30_000L
        assertFalse(gatedRouter.handleDirect(PushKind.PROMPT, JsonObject(emptyMap()), pushId = "p-4", enc = mismatchedEnc))
        assertEquals(2, fetchCount.get(), "Unknown-key push after cooldown expires may retry /v1/machines")
    }

    @Test
    fun `PushRouter does not collapse distinct redacted settled or error pushes missing pushId while deduping with pushId`() = runBlocking {
        val redactedSettled =
            RpJson.encodeToJsonElement(
                PushSettledBody.serializer(),
                PushSettledBody(
                    agentId = agentId,
                    agentLabel = "api",
                    machineId = "M1",
                    machineName = "PC",
                    redacted = true,
                ),
            ) as JsonObject
        assertTrue(router.handleDirect(PushKind.SETTLED, redactedSettled, pushId = null))
        assertNull(
            db.dedup().seenAt("settled:$agentId:0"),
            "Redacted settled push without pushId must not poison 24h dedup under hashCode(\"\")=0",
        )
        // With pushId present, dedup still engages normally.
        assertTrue(router.handleDirect(PushKind.SETTLED, redactedSettled, pushId = "red-settled-1"))
        assertNotNull(db.dedup().seenAt("settled:red-settled-1"))

        val redactedErr =
            buildJsonObject {
                put("agentId", JsonPrimitive(agentId))
                put("machineId", JsonPrimitive("M1"))
                put("redacted", JsonPrimitive(true))
            }
        assertTrue(router.handleDirect(PushKind.ERROR, redactedErr, pushId = null))
        assertNull(
            db.dedup().seenAt("error:$agentId:0"),
            "Redacted error push without pushId must not poison 24h dedup under hashCode(\"\")=0",
        )
    }

    // ───────────────────────────── PendingAnswerStore & AnswerWorker ─────────────────────────────

    private fun buildAnswerWorker(
        data: Data,
        workerSecrets: SecretStore = secrets,
        attempt: Int = 0,
    ): AnswerWorker {
        val wf =
            object : WorkerFactory() {
                override fun createWorker(
                    appContext: Context,
                    workerClassName: String,
                    workerParameters: WorkerParameters,
                ): ListenableWorker? =
                    if (workerClassName == AnswerWorker::class.java.name) {
                        AnswerWorker(
                            appContext,
                            workerParameters,
                            RelayApi(testClient(), workerSecrets),
                            db.prompts(),
                            workerSecrets,
                            factory,
                            NotificationChannels(ctx),
                        )
                    } else {
                        null
                    }
            }
        return TestListenableWorkerBuilder
            .from(ctx, AnswerWorker::class.java)
            .setInputData(data)
            .setRunAttemptCount(attempt)
            .setWorkerFactory(wf)
            .build()
    }

    @Test
    fun `PromptsRepository enqueueAnswer stores huge answer in PendingAnswerStore and AnswerWorker delivers and deletes it`() = runBlocking {
        val promptId = "01HUGE"
        val hugeText = "A".repeat(20_000)
        val session = secrets.current()!!
        PromptsRepository.enqueueAnswer(
            context = ctx,
            promptId = promptId,
            answer = Answer.text(hugeText),
            agentId = agentId,
            machineId = "M1",
            relayId = session.relayId,
            pushKey = session.pushKey,
        )
        val infos = WorkManager.getInstance(ctx).getWorkInfosForUniqueWork("answer-$promptId").get()
        assertEquals(1, infos.size)
        // Stored encrypted in noBackupFilesDir (plaintext must not appear raw on disk).
        val storedFiles = PendingAnswerStore.storeDir(ctx).listFiles().orEmpty()
        assertEquals(1, storedFiles.size)
        assertFalse(storedFiles.single().readText().contains(hugeText), "Pending answer file must be encrypted when pushKey is supplied")

        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        val idOnlyData =
            Data
                .Builder()
                .putString(AnswerWorker.KEY_PROMPT_ID, promptId)
                .putString(AnswerWorker.KEY_RELAY_ID, session.relayId)
                .putString(AnswerWorker.KEY_AGENT_ID, agentId)
                .putString(AnswerWorker.KEY_MACHINE_ID, "M1")
                .build()
        assertEquals(ListenableWorker.Result.success(), buildAnswerWorker(idOnlyData).doWork())
        val req = server.takeRequest()
        val decoded = RpJson.decodeFromString(AnswerPromptRequest.serializer(), req.body.readUtf8())
        assertEquals(Answer.text(hugeText), decoded.answer)
        assertNull(PendingAnswerStore.load(ctx, session.relayId, promptId, session.pushKey), "Delivered answer must be cleaned up")
    }

    @Test
    fun `AnswerWorker blocks cross-session replay enforces requiresStrictE2e and retries on transient Keystore error`() = runBlocking {
        val promptId = "01REPLAY"
        val oldSession = secrets.current()!!
        PendingAnswerStore.save(ctx, oldSession.relayId, promptId, Answer.confirm(true), oldSession.pushKey)

        // 1. Cross-session replay: session re-paired to relayId "r-other" while job carries KEY_RELAY_ID="r1".
        secrets.save(oldSession.copy(relayId = "r-other"))
        val replayData =
            Data
                .Builder()
                .putString(AnswerWorker.KEY_PROMPT_ID, promptId)
                .putString(AnswerWorker.KEY_RELAY_ID, oldSession.relayId)
                .build()
        assertEquals(ListenableWorker.Result.failure(), buildAnswerWorker(replayData).doWork())
        assertEquals(0, server.requestCount, "Cross-session replay must never hit the new relay")
        assertNull(PendingAnswerStore.load(ctx, oldSession.relayId, promptId, oldSession.pushKey))

        // 2. Direct Mode without fingerprint still enforces requiresStrictE2e.
        val directNoFp = oldSession.copy(endpointKind = Session.ENDPOINT_DIRECT, fingerprint = null)
        secrets.save(directNoFp)
        PendingAnswerStore.save(ctx, directNoFp.relayId, "01DIRECT-PLAIN", Answer.text("secret"), directNoFp.pushKey)
        E2eContentHub.reset()
        val directData =
            Data
                .Builder()
                .putString(AnswerWorker.KEY_PROMPT_ID, "01DIRECT-PLAIN")
                .putString(AnswerWorker.KEY_RELAY_ID, directNoFp.relayId)
                .build()
        assertEquals(ListenableWorker.Result.failure(), buildAnswerWorker(directData).doWork())
        assertEquals(0, server.requestCount, "Direct Mode without fingerprint must refuse plaintext free-text answer")

        // 3. Transient Keystore failure -> Result.retry() and preserves stored pending answer.
        PendingAnswerStore.save(ctx, oldSession.relayId, "01TRANSIENT", Answer.confirm(true), oldSession.pushKey)
        val transientSecrets =
            object : SecretStore(ctx) {
                init {
                    sessionState.value = null
                }

                override fun current(): Session? = null

                override fun reloadIfNeeded(): Session? = throw TransientSecretStoreException("Keystore busy")
            }
        val transientData =
            Data
                .Builder()
                .putString(AnswerWorker.KEY_PROMPT_ID, "01TRANSIENT")
                .putString(AnswerWorker.KEY_RELAY_ID, oldSession.relayId)
                .build()
        assertEquals(ListenableWorker.Result.retry(), buildAnswerWorker(transientData, workerSecrets = transientSecrets).doWork())
        assertNotNull(
            PendingAnswerStore.load(ctx, oldSession.relayId, "01TRANSIENT", oldSession.pushKey),
            "Pending answer must survive transient Keystore retry",
        )

        // 4. Genuinely logged out -> Result.failure() and deletes pending answer.
        val loggedOutSecrets = FakeSecretStore(ctx, null)
        assertEquals(ListenableWorker.Result.failure(), buildAnswerWorker(transientData, workerSecrets = loggedOutSecrets).doWork())
        assertNull(PendingAnswerStore.load(ctx, oldSession.relayId, "01TRANSIENT", oldSession.pushKey))
    }

    // ───────────────────────────── SendMessageWorker ─────────────────────────────

    @Test
    fun `SendMessageWorker retries on transient Keystore error and fails when logged out`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val bus = MessageBus()
            val client = testClient()
            val api = RelayApi(client, secrets)
            val connection = RelayConnection(secrets, bus, client, scope)
            val channels = NotificationChannels(ctx)
            val prompts = PromptsRepository(ctx, db.prompts(), secrets, bus, connection, api, factory, scope)
            val chat = ChatRepository(ctx, db.chat(), db.outbox(), connection, bus, secrets, prompts, api, scope, db.agents())

            fun makeWorker(workerSecrets: SecretStore): SendMessageWorker {
                val wf =
                    object : WorkerFactory() {
                        override fun createWorker(
                            appContext: Context,
                            workerClassName: String,
                            workerParameters: WorkerParameters,
                        ): ListenableWorker? =
                            if (workerClassName == SendMessageWorker::class.java.name) {
                                SendMessageWorker(appContext, workerParameters, chat, channels, workerSecrets)
                            } else {
                                null
                            }
                    }
                return TestListenableWorkerBuilder
                    .from(ctx, SendMessageWorker::class.java)
                    .setWorkerFactory(wf)
                    .build()
            }

            val transientSecrets =
                object : SecretStore(ctx) {
                    init {
                        sessionState.value = null
                    }

                    override fun current(): Session? = null

                    override fun reloadIfNeeded(): Session? = throw TransientSecretStoreException("Keystore locked")
                }
            assertEquals(ListenableWorker.Result.retry(), makeWorker(transientSecrets).doWork())

            val loggedOutSecrets = FakeSecretStore(ctx, null)
            assertEquals(ListenableWorker.Result.failure(), makeWorker(loggedOutSecrets).doWork())
        } finally {
            scope.cancel()
        }
    }

    // ───────────────────────────── DirectPushService ─────────────────────────────

    @Test
    fun `DirectPushService safe request build, stopSelf on logout, foreground connected state, and confirmed FCM gating`() {
        val badSecrets = FakeSecretStore(ctx, testSession("not a valid url").copy(relayUrl = "not a valid url"))
        val service = Robolectric.buildService(DirectPushService::class.java).get()
        service.javaClass.getDeclaredField("secrets").apply {
            isAccessible = true
            set(service, badSecrets)
        }

        assertNull(service.buildDirectSocketRequest(), "Malformed relayUrl must return null instead of throwing")

        val prev = with(DirectPushService) { testSession("https://relay.example").toDirectSessionIdentity() }
        assertTrue(service.handleSessionIdentityChange(prev, null))
        assertTrue(shadowOf(service).isStoppedBySelf, "Session clear (current == null) must call stopSelf()")

        // Foreground connected must reflect RelayConnection.state, not hardcoded true.
        assertFalse(
            DirectPushService.resolveServiceConnected(
                directState = ConnState.Disconnected,
                inForeground = true,
                foregroundState = ConnState.Connecting,
            ),
        )
        assertTrue(
            DirectPushService.resolveServiceConnected(
                directState = ConnState.Disconnected,
                inForeground = true,
                foregroundState = ConnState.Connected,
            ),
        )
        assertTrue(
            DirectPushService.resolveServiceConnected(
                directState = ConnState.Connected,
                inForeground = false,
                foregroundState = ConnState.Disconnected,
            ),
        )

        // Unconfirmed FCM must NOT mark alternate channel active (prevents Doze sleep on unconfigured VPS relays).
        assertFalse(
            DirectPushService.resolveHasAlternatePushChannel(
                flavor = "fcm",
                isDirectSession = false,
                fcmToken = "valid-token",
                fcmActiveForSession = false,
            ),
        )
        assertTrue(
            DirectPushService.resolveHasAlternatePushChannel(
                flavor = "fcm",
                isDirectSession = false,
                fcmToken = "valid-token",
                fcmActiveForSession = true,
            ),
        )
        assertFalse(
            DirectPushService.resolveHasAlternatePushChannel(
                flavor = "fcm",
                isDirectSession = true,
                fcmToken = "valid-token",
                fcmActiveForSession = true,
            ),
        )
    }

    @Test
    fun `DirectPushService APP_WELCOME reconciles finished working agents in Room and resolves missing openPrompts`() = runBlocking {
        val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val service = Robolectric.buildService(DirectPushService::class.java).get()
        try {
            val bus = MessageBus()
            val client = testClient()
            val channels = NotificationChannels(ctx)
            val connection = RelayConnection(secrets, bus, client, repoScope)
            val machines = MachinesRepository(db.machines(), secrets, bus, RelayApi(client, secrets), channels, repoScope)
            val agents = AgentsRepository(db.agents(), secrets, bus, connection, settings, repoScope)

            fun inject(
                name: String,
                dep: Any,
            ) {
                service.javaClass.getDeclaredField(name).apply {
                    isAccessible = true
                    set(service, dep)
                }
            }
            inject("secrets", secrets)
            inject("bus", bus)
            inject("router", router)
            inject("channels", channels)
            inject("machines", machines)
            inject("agents", agents)
            inject("factory", factory)
            inject("baseClient", client)
            inject("networkMonitor", AndroidNetworkMonitor(ctx))
            inject("promptDao", db.prompts())

            fun sendOnText(env: Envelope) {
                service.javaClass.getDeclaredMethod("onText", String::class.java).apply {
                    isAccessible = true
                    invoke(service, env.encode())
                }
            }

            // Seed a working agent in Room and an open prompt in Room + notification tray.
            val workingAgent =
                AgentSummary(
                    agentId = "M1:done-agent",
                    machineId = "M1",
                    machineName = "PC",
                    sessionName = "Proj",
                    status = AgentStatus.WORKING,
                    activeTask = "Building",
                )
            agents.applyAgentsUpdate(AgentsUpdate(upsert = listOf(workingAgent)))
            factory.reconcileWorkingAgents(listOf(workingAgent))
            assertTrue(factory.hasWorkingAgents())

            val stalePromptId = "01STALE-PROMPT"
            val keptPromptId = "01KEPT-PROMPT"
            val now = System.currentTimeMillis()
            db.prompts().upsert(
                listOf(
                    Prompt(promptId = stalePromptId, agentId = workingAgent.agentId, kind = PromptKind.CONFIRM).toEntity("r1", now),
                    Prompt(promptId = keptPromptId, agentId = workingAgent.agentId, kind = PromptKind.CONFIRM).toEntity("r1", now),
                ),
            )
            factory.showPrompt(
                PushPromptBody(
                    promptId = stalePromptId,
                    agentId = workingAgent.agentId,
                    agentLabel = "Proj",
                    machineId = "M1",
                    machineName = "PC",
                    kind = PromptKind.CONFIRM,
                    title = "Old prompt",
                ),
            )
            assertNotNull(shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId(stalePromptId)))

            // APP_WELCOME reports agent is now DONE and only keptPromptId remains open.
            sendOnText(
                Envelope.of(
                    MsgType.APP_WELCOME,
                    AppWelcome(
                        agents = listOf(workingAgent.copy(status = AgentStatus.DONE, activeTask = null)),
                        openPrompts = listOf(Prompt(promptId = keptPromptId, agentId = workingAgent.agentId, kind = PromptKind.CONFIRM)),
                    ),
                ),
            )

            withTimeout(5_000) {
                while (
                    db.agents().get("r1", workingAgent.agentId)?.status != AgentStatus.DONE ||
                    db.prompts().get("r1", stalePromptId)?.state != "resolved" ||
                    factory.hasWorkingAgents()
                ) {
                    shadowOf(Looper.getMainLooper()).idle()
                    delay(10)
                }
            }
            assertEquals(AgentStatus.DONE, db.agents().get("r1", workingAgent.agentId)?.status)
            assertEquals("resolved", db.prompts().get("r1", stalePromptId)?.state)
            assertEquals("open", db.prompts().get("r1", keptPromptId)?.state)
            assertNull(
                shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId(stalePromptId)),
                "Stale prompt missing from APP_WELCOME.openPrompts must be cancelled",
            )
        } finally {
            withTimeout(5_000) { service.lifecycleScope.coroutineContext[Job]?.cancelAndJoin() }
            repoScope.cancel()
            withTimeout(5_000) { repoScope.coroutineContext[Job]?.join() }
        }
    }

    // ───────────────────────────── BootReceiver ─────────────────────────────

    @Test
    fun `BootReceiver recovers cold-start session and bounds goAsync work with timeout`() = runBlocking {
        val settingsFile = File.createTempFile("boot-t52", ".preferences_pb").also { it.delete() }
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val receiver = BootReceiver()
        try {
            val bootSettings = SettingsRepository(PreferenceDataStoreFactory.create(scope = dsScope, produceFile = { settingsFile }))
            bootSettings.setDirectPush(false)
            bootSettings.current()
            var reloadCalled = false
            val coldSecrets =
                object : SecretStore(ctx) {
                    init {
                        sessionState.value = null
                    }

                    override fun current(): Session? = sessionState.value

                    override fun reloadIfNeeded(): Session? {
                        reloadCalled = true
                        return null
                    }
                }
            receiver.broadcastTimeoutMs = 200L
            // Prevent Hilt_BootReceiver bytecode hook from overwriting test-injected fields on receive.
            generateSequence<Class<*>>(receiver.javaClass) { it.superclass }
                .mapNotNull { cls -> runCatching { cls.getDeclaredField("injected") }.getOrNull() }
                .firstOrNull()
                ?.apply {
                    isAccessible = true
                    setBoolean(receiver, true)
                }
            receiver.javaClass.getDeclaredField("secrets").apply { isAccessible = true; set(receiver, coldSecrets) }
            receiver.javaClass.getDeclaredField("settings").apply { isAccessible = true; set(receiver, bootSettings) }
            receiver.javaClass.getDeclaredField("scope").apply { isAccessible = true; set(receiver, appScope) }

            shadowOf(ctx).clearRegisteredReceivers()
            ctx.registerReceiver(receiver, IntentFilter(Intent.ACTION_BOOT_COMPLETED), Context.RECEIVER_NOT_EXPORTED)
            ctx.sendBroadcast(Intent(Intent.ACTION_BOOT_COMPLETED).setPackage(ctx.packageName))
            shadowOf(Looper.getMainLooper()).idle()
            withTimeout(5_000) {
                appScope.coroutineContext[Job]?.children?.toList()?.forEach { it.join() }
            }
            assertTrue(reloadCalled, "BootReceiver must invoke ensureSessionAndE2eReady (reloadIfNeeded)")
            assertEquals(8_500L, BootReceiver.BROADCAST_TIMEOUT_MS)
        } finally {
            runCatching { ctx.unregisterReceiver(receiver) }
            appScope.cancel()
            dsScope.cancel()
            settingsFile.delete()
        }
    }

    @Test
    fun `handleDirect fails closed on transient Keystore error and logged-out state`() = runBlocking {
        val transientSecrets =
            object : SecretStore(ctx) {
                init {
                    sessionState.value = null
                }

                override fun current(): Session? = null

                override fun reloadIfNeeded(): Session? = throw TransientSecretStoreException("Keystore locked")
            }
        val transientRouter =
            PushRouter(
                factory = factory,
                deduper = NotificationDeduper(db.dedup()),
                pushEnvelopeCrypto = AndroidPushEnvelopeCrypto(),
                secrets = transientSecrets,
                settings = settings,
                promptDao = db.prompts(),
            )
        val plainPrompt =
            JsonObject(
                mapOf(
                    "promptId" to JsonPrimitive("01TRANSIENT-DIRECT"),
                    "agentId" to JsonPrimitive("M1:a1"),
                    "kind" to JsonPrimitive("confirm"),
                    "title" to JsonPrimitive("Leaked prompt"),
                ),
            )
        assertFalse(transientRouter.handleDirect(PushKind.PROMPT, plainPrompt, pushId = "p-transient"))
        assertEquals(0, shadowOf(nm).allNotifications.size)

        // Also fail closed when logged out.
        val loggedOutRouter =
            PushRouter(
                factory = factory,
                deduper = NotificationDeduper(db.dedup()),
                pushEnvelopeCrypto = AndroidPushEnvelopeCrypto(),
                secrets = FakeSecretStore(ctx, null),
                settings = settings,
                promptDao = db.prompts(),
            )
        assertFalse(loggedOutRouter.handleDirect(PushKind.PROMPT, plainPrompt, pushId = "p-logged-out"))
        assertEquals(0, shadowOf(nm).allNotifications.size)

        // Also fail closed when E2eContentHub.install throws TransientSecretStoreException for a VPS session.
        E2eContentHub.reset()
        val brokenE2eSecrets =
            object : SecretStore(ctx) {
                private val s = testSession(server.url("/").toString())

                init {
                    sessionState.value = s
                }

                override fun current(): Session = s

                override fun readDeviceKey(tag: String): String? = throw TransientSecretStoreException("Device key locked")
            }
        val brokenE2eRouter =
            PushRouter(
                factory = factory,
                deduper = NotificationDeduper(db.dedup()),
                pushEnvelopeCrypto = AndroidPushEnvelopeCrypto(),
                secrets = brokenE2eSecrets,
                settings = settings,
                promptDao = db.prompts(),
            )
        assertFalse(brokenE2eRouter.handleDirect(PushKind.PROMPT, plainPrompt, pushId = "p-e2e-err"))
        assertEquals(0, shadowOf(nm).allNotifications.size)
    }

    @Test
    fun `PushRouter rejects spoofed machineId when agentId belongs to TOFU-pinned machine`() = runBlocking {
        // VPS relay session (requiresStrictE2e == false) with M1 TOFU-pinned.
        val vpsSession = testSession(server.url("/").toString()).copy(endpointKind = Session.ENDPOINT_RELAY, fingerprint = null)
        secrets.save(vpsSession)
        E2eContentHub.reset()
        E2eContentHub.install(secrets, secrets, secrets) { secrets.current()?.fingerprint }
        val pair = PlatformEcdh.generate()!!
        val pubkey = P256.publicPointToSpkiBase64Url(pair.publicPoint)!!
        E2eContentHub.observe(
            MsgType.MACHINES_UPDATE,
            RpJson.parseToJsonElement(
                """{"upsert":[{"machineId":"M1","name":"PinnedPC","online":true,"caps":["enc1"],"pubkey":"$pubkey"}]}""",
            ) as JsonObject,
        )
        assertTrue(E2eContentHub.isMachinePinned("M1"))

        val beforeFailures = E2eContentHub.unsealFailures
        val spoofedPrompt =
            JsonObject(
                mapOf(
                    "promptId" to JsonPrimitive("01SPOOF-MACHINE"),
                    "agentId" to JsonPrimitive("M1:agent-1"),
                    "machineId" to JsonPrimitive("M-UNPINNED"),
                    "kind" to JsonPrimitive("confirm"),
                    "title" to JsonPrimitive("Spoofed plaintext"),
                ),
            )
        assertFalse(router.handleDirect(PushKind.PROMPT, spoofedPrompt, pushId = "p-spoof-direct"))
        assertTrue(E2eContentHub.unsealFailures > beforeFailures)
        assertEquals(0, shadowOf(nm).allNotifications.size)

        // Same spoof over FCM must also be rejected.
        val beforeFcmFailures = E2eContentHub.unsealFailures
        val nonce = ByteArray(12) { (it + 7).toByte() }
        val cipher = dev.j3pf.rp.protocol.PushCrypto.encrypt(vpsSession.pushKey, nonce, spoofedPrompt.toString())
        val fcmData =
            mapOf(
                "k" to PushKind.PROMPT,
                "n" to java.util.Base64.getEncoder().encodeToString(nonce),
                "c" to cipher,
            )
        assertFalse(router.handleFcm(fcmData))
        assertTrue(E2eContentHub.unsealFailures > beforeFcmFailures)
        assertEquals(0, shadowOf(nm).allNotifications.size)
    }

    @Test
    fun `ChatRepository enqueueSend chains work with APPEND_OR_REPLACE and PromptsRepository clear wipes PendingAnswerStore`() = runBlocking {
        ChatRepository.enqueueSend(ctx)
        val firstInfos = WorkManager.getInstance(ctx).getWorkInfosForUniqueWork("send-outbox").get()
        assertEquals(1, firstInfos.size)
        val firstId = firstInfos.single().id

        ChatRepository.enqueueSend(ctx)
        val secondInfos = WorkManager.getInstance(ctx).getWorkInfosForUniqueWork("send-outbox").get()
        assertEquals(2, secondInfos.size, "ChatRepository.enqueueSend must chain work with APPEND_OR_REPLACE")
        assertTrue(secondInfos.any { it.id == firstId }, "Original in-flight send-outbox work must be preserved")

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = secrets.current()!!
            PromptsRepository.enqueueAnswer(
                context = ctx,
                promptId = "01CLEAR-LOGOUT",
                answer = Answer.text("sensitive"),
                relayId = session.relayId,
                pushKey = session.pushKey,
            )
            assertTrue(PendingAnswerStore.storeDir(ctx).listFiles().orEmpty().isNotEmpty())
            val bus = MessageBus()
            val client = testClient()
            val api = RelayApi(client, secrets)
            val conn = RelayConnection(secrets, bus, client, scope)
            val prompts = PromptsRepository(ctx, db.prompts(), secrets, bus, conn, api, factory, scope)
            prompts.clear()
            assertTrue(
                PendingAnswerStore.storeDir(ctx).listFiles().orEmpty().isEmpty(),
                "PromptsRepository.clear() must wipe PendingAnswerStore on logout/re-pair",
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `DirectPushService onStartCommand stops cleanly without crashing when socket is uninitialized`() {
        val service = Robolectric.buildService(DirectPushService::class.java).get()
        service.javaClass.getDeclaredField("secrets").apply {
            isAccessible = true
            set(service, secrets)
        }
        val result = service.onStartCommand(Intent(), 0, 1)
        assertEquals(android.app.Service.START_NOT_STICKY, result)
        assertTrue(shadowOf(service).isStoppedBySelf)
    }
}
