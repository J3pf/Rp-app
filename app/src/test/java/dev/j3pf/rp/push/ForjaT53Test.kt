package dev.j3pf.rp.push

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Bundle
import androidx.core.app.RemoteInput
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
import dev.j3pf.rp.MainActivity
import dev.j3pf.rp.R
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.crypto.EndpointIdentity
import dev.j3pf.rp.data.crypto.P256
import dev.j3pf.rp.data.crypto.PlatformEcdh
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.data.repo.NotifyCategory
import dev.j3pf.rp.data.repo.SettingsRepository
import dev.j3pf.rp.data.secure.SecretStore
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.data.secure.TransientSecretStoreException
import dev.j3pf.rp.domain.model.toEntity
import dev.j3pf.rp.inMemoryDb
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.AnswerPromptRequest
import dev.j3pf.rp.protocol.Danger
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptCategory
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.PromptOption
import dev.j3pf.rp.protocol.PushKind
import dev.j3pf.rp.protocol.PushPromptBody
import dev.j3pf.rp.protocol.PushSettledBody
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.protocol.TextOrSealed
import dev.j3pf.rp.testClient
import dev.j3pf.rp.testSession
import dev.j3pf.rp.util.stableId
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ForjaT53Test {
    private lateinit var ctx: Application
    private lateinit var nm: NotificationManager
    private lateinit var server: MockWebServer
    private lateinit var settings: SettingsRepository
    private lateinit var channels: NotificationChannels
    private lateinit var factory: NotificationFactory
    private var clockMs: Long = 100_000L

    @Before
    fun setUp() {
        clockMs = 100_000L
        ctx = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx, Configuration.Builder().build())
        shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        nm = ctx.getSystemService(NotificationManager::class.java)
        nm.cancelAll()
        server = MockWebServer().also { it.start() }
        settings = SettingsRepository(ctx)
        channels = NotificationChannels(ctx)
        factory =
            NotificationFactory(
                context = ctx,
                channels = channels,
                settings = settings,
                deduper = NotificationDeduper(inMemoryDb(ctx).dedup()),
                nowMs = { clockMs },
            )
    }

    @After
    fun tearDown() {
        E2eContentHub.reset()
        runCatching { server.shutdown() }
    }

    private fun withRemoteInput(
        intent: Intent,
        text: String,
    ): Intent =
        intent.also {
            val results = Bundle().apply { putCharSequence(PromptActionReceiver.KEY_TEXT, text) }
            RemoteInput.addResultsToIntent(
                arrayOf(RemoteInput.Builder(PromptActionReceiver.KEY_TEXT).build()),
                it,
                results,
            )
        }

    // ─────────────────────────── S5: PromptActionReceiver ───────────────────────────

    @Test
    fun `S5 cold-start reloads session installs E2E and enforces requiresStrictE2e in direct mode without fingerprint`() {
        runBlocking {
            val db = inMemoryDb(ctx)
            val directSessionWithoutFp =
                testSession(server.url("/").toString()).copy(
                    endpointKind = Session.ENDPOINT_DIRECT,
                    fingerprint = null,
                )
            var reloadCalls = 0
            val coldSecrets =
                object : SecretStore(ctx) {
                    private val deviceKeys = mutableMapOf<String, String>()
                    private val machinePubkeys = mutableMapOf<String, String>()
                    private val machinePins = mutableMapOf<String, String>()

                    init {
                        sessionState.value = null
                    }

                    override fun current(): Session? = sessionState.value

                    override fun reloadIfNeeded(): Session? {
                        reloadCalls++
                        sessionState.value = directSessionWithoutFp
                        return directSessionWithoutFp
                    }

                    override fun save(session: Session) {
                        sessionState.value = session
                    }

                    override fun readDeviceKey(tag: String): String? = deviceKeys[tag]

                    override fun writeDeviceKey(
                        tag: String,
                        value: String,
                    ) {
                        deviceKeys[tag] = value
                    }

                    override fun loadMachinePubkeys(): Map<String, String> = machinePubkeys.toMap()

                    override fun saveMachinePubkeys(pubkeys: Map<String, String>) {
                        machinePubkeys.clear()
                        machinePubkeys.putAll(pubkeys)
                    }

                    override fun loadMachinePins(): Map<String, String> = machinePins.toMap()

                    override fun saveMachinePins(pins: Map<String, String>) {
                        machinePins.clear()
                        machinePins.putAll(pins)
                    }

                    fun set(s: Session?) {
                        sessionState.value = s
                    }
                }
            val handler =
                PromptActionHandler(
                    RelayApi(testClient(), coldSecrets),
                    factory,
                    db.prompts(),
                    db.outbox(),
                    coldSecrets,
                    db.agents(),
                )
            E2eContentHub.reset()

            // 1. Missing machine key on direct session (fingerprint == null, requiresStrictE2e == true)
            // MUST refuse plaintext in handleAnswer.
            val answerIntent =
                withRemoteInput(
                    Intent(PromptActionReceiver.ACTION_ANSWER).apply {
                        putExtra(PromptActionReceiver.EXTRA_PROMPT_ID, "01COLD_ANS")
                        putExtra(PromptActionReceiver.EXTRA_AGENT_ID, "m:a1")
                        putExtra(PromptActionReceiver.EXTRA_MACHINE_ID, "M1")
                        putExtra(PromptActionReceiver.EXTRA_AGENT_LABEL, "api")
                        putExtra(PromptActionReceiver.EXTRA_ANSWER_KIND, PromptActionReceiver.ANSWER_TEXT)
                    },
                    "secret direct answer",
                )
            handler.handle(ctx, answerIntent)
            assertTrue(reloadCalls >= 1, "reloadIfNeeded() must be called on cold start")
            assertNotNull(E2eContentHub.current(), "E2eContentHub must be installed on cold start")
            assertEquals(0, server.requestCount, "Direct mode without machine key must fail closed")

            // 2. Missing machine key MUST also refuse plaintext in handleReply.
            E2eContentHub.reset()
            coldSecrets.set(null)
            val replyIntent =
                withRemoteInput(
                    Intent(PromptActionReceiver.ACTION_REPLY_AGENT).apply {
                        putExtra(PromptActionReceiver.EXTRA_AGENT_ID, "m:a1")
                        putExtra(PromptActionReceiver.EXTRA_MACHINE_ID, "M1")
                        putExtra(PromptActionReceiver.EXTRA_AGENT_LABEL, "api")
                    },
                    "secret direct reply",
                )
            handler.handle(ctx, replyIntent)
            assertEquals(0, server.requestCount, "Direct mode reply without machine key must fail closed")
            assertEquals(0, db.outbox().all("r1").size, "Refused direct reply must not enqueue plaintext")
            // Also verifies missing EXTRA_NOTIF_ID defaulted to stableId("settled:m:a1"), not 0.
            assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:a1")))
            assertNull(shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, 0))

            // 3. With cached machine pubkey on cold start, E2eContentHub installs + preloads and seals outbound answer.
            val machinePair = PlatformEcdh.generate()!!
            val machinePubkey = P256.publicPointToSpkiBase64Url(machinePair.publicPoint)!!
            coldSecrets.saveMachinePubkeys(mapOf("M1" to machinePubkey))
            E2eContentHub.reset()
            coldSecrets.set(null)
            server.enqueue(MockResponse().setBody("""{"ok":true}"""))

            handler.handle(ctx, answerIntent)
            val req = server.takeRequest(2, TimeUnit.SECONDS)
            assertNotNull(req)
            val decoded = RpJson.decodeFromString(AnswerPromptRequest.serializer(), req.body.readUtf8())
            assertTrue(decoded.answer.text is TextOrSealed.Sealed, "Direct mode answer must be E2E sealed even when fingerprint is null")
            assertNotNull(EndpointIdentity.keyIdOfPubkey(machinePubkey))
        }
    }

    @Test
    fun `S5 enforces requiresInAppApproval unconditionally including redacted and questionnaire without startActivity trampoline`() {
        runBlocking {
            val db = inMemoryDb(ctx)
            val secrets = FakeSecretStore(ctx, testSession(server.url("/").toString()))
            settings.setRequireUnlock(false)
            val handler = PromptActionHandler(RelayApi(testClient(), secrets), factory, db.prompts(), db.outbox(), secrets, db.agents())
            val now = System.currentTimeMillis()
            db.prompts().upsert(
                listOf(
                    Prompt(
                        promptId = "01HIGH_UNCOND",
                        agentId = "m:a1",
                        kind = PromptKind.CONFIRM,
                        category = PromptCategory.PERMISSION,
                        danger = Danger.HIGH,
                        title = "rm -rf /",
                    ).toEntity("r1", now),
                    Prompt(
                        promptId = "01REDACT_UNCOND",
                        agentId = "m:a1",
                        kind = PromptKind.CONFIRM,
                        category = PromptCategory.QUESTION,
                        danger = Danger.LOW,
                        title = "Redacted",
                        redacted = true,
                    ).toEntity("r1", now),
                    Prompt(
                        promptId = "01QUEST_UNCOND",
                        agentId = "m:a1",
                        kind = PromptKind.QUESTIONNAIRE,
                        category = PromptCategory.QUESTION,
                        danger = Danger.LOW,
                        title = "Survey",
                    ).toEntity("r1", now),
                ),
            )

            for (pid in listOf("01HIGH_UNCOND", "01REDACT_UNCOND", "01QUEST_UNCOND")) {
                val intent =
                    Intent(PromptActionReceiver.ACTION_ANSWER).apply {
                        putExtra(PromptActionReceiver.EXTRA_PROMPT_ID, pid)
                        putExtra(PromptActionReceiver.EXTRA_AGENT_ID, "m:a1")
                        putExtra(PromptActionReceiver.EXTRA_AGENT_LABEL, "api")
                        putExtra(PromptActionReceiver.EXTRA_ANSWER_KIND, PromptActionReceiver.ANSWER_CONFIRM_YES)
                    }
                handler.handle(ctx, intent)
                assertNull(shadowOf(ctx).nextStartedActivity, "Must NOT call context.startActivity trampoline for $pid")
                val notif = shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId(pid))
                assertNotNull(notif, "Must post status notification with contentIntent for $pid")
                val savedIntent = shadowOf(notif.contentIntent).savedIntent
                assertEquals(MainActivity.ACTION_OPEN, savedIntent.action)
                assertEquals(pid, savedIntent.getStringExtra(MainActivity.EXTRA_PROMPT_ID))
                assertEquals("m:a1", savedIntent.getStringExtra(MainActivity.EXTRA_AGENT_ID))
                assertEquals(0, notif.flags and Notification.FLAG_ONGOING_EVENT)
            }
            assertEquals(0, server.requestCount, "None of the in-app-only prompts may be approved in background")
        }
    }

    @Test
    fun `S5 auto-mode reply replaces startActivity trampoline with status notification carrying contentIntent`() {
        runBlocking {
            val db = inMemoryDb(ctx)
            val secrets = FakeSecretStore(ctx, testSession(server.url("/").toString()))
            settings.setRequireUnlock(true)
            db.agents().upsert(
                listOf(
                    AgentSummary(
                        agentId = "m:auto",
                        machineId = "M1",
                        machineName = "PC",
                        status = AgentStatus.IDLE,
                        gentleMode = "auto",
                    ).toEntity("r1"),
                ),
            )
            val handler = PromptActionHandler(RelayApi(testClient(), secrets), factory, db.prompts(), db.outbox(), secrets, db.agents())
            val replyIntent =
                withRemoteInput(
                    Intent(PromptActionReceiver.ACTION_REPLY_AGENT).apply {
                        putExtra(PromptActionReceiver.EXTRA_AGENT_ID, "m:auto")
                        putExtra(PromptActionReceiver.EXTRA_AGENT_LABEL, "auto-agent")
                    },
                    "run tests",
                )

            handler.handle(ctx, replyIntent)
            assertNull(shadowOf(ctx).nextStartedActivity, "Must NOT trampoline via startActivity on auto-mode reply")
            assertEquals(0, server.requestCount)
            val notif = shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:auto"))
            assertNotNull(notif)
            val savedIntent = shadowOf(notif.contentIntent).savedIntent
            assertEquals(MainActivity.ACTION_OPEN, savedIntent.action)
            assertEquals("m:auto", savedIntent.getStringExtra(MainActivity.EXTRA_AGENT_ID))
        }
    }

    @Test
    fun `S5 inner HTTP timeout falls cleanly into Queued retry path in handleAnswer and handleReply`() {
        runBlocking {
            assertTrue(PromptActionHandler.HTTP_TIMEOUT_MS <= 6_500L, "Default inner HTTP timeout must be <= 6500ms")
            val db = inMemoryDb(ctx)
            val secrets = FakeSecretStore(ctx, testSession(server.url("/").toString()))
            val fastTimeoutHandler =
                PromptActionHandler(
                    api = RelayApi(testClient(), secrets),
                    factory = factory,
                    promptDao = db.prompts(),
                    outboxDao = db.outbox(),
                    secrets = secrets,
                    agentDao = db.agents(),
                    httpTimeoutMs = 150L,
                )

            // Slow answer -> Queued (showRetrying + WorkManager enqueueAnswer)
            server.enqueue(MockResponse().setHeadersDelay(3, TimeUnit.SECONDS).setBody("""{"ok":true}"""))
            val answerIntent =
                Intent(PromptActionReceiver.ACTION_ANSWER).apply {
                    putExtra(PromptActionReceiver.EXTRA_PROMPT_ID, "01SLOW_ANS")
                    putExtra(PromptActionReceiver.EXTRA_AGENT_ID, "m:a1")
                    putExtra(PromptActionReceiver.EXTRA_AGENT_LABEL, "api")
                    putExtra(PromptActionReceiver.EXTRA_ANSWER_KIND, PromptActionReceiver.ANSWER_CONFIRM_YES)
                }
            fastTimeoutHandler.handle(ctx, answerIntent)
            val ansNotif = shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId("01SLOW_ANS"))
            assertNotNull(ansNotif)
            assertEquals(ctx.getString(R.string.notif_retrying), ansNotif.extras.getString(Notification.EXTRA_TEXT))
            assertEquals(1, WorkManager.getInstance(ctx).getWorkInfosForUniqueWork("answer-01SLOW_ANS").get().size)

            // Slow reply -> showRetrying + outbox preserved + WorkManager enqueueSend
            server.enqueue(MockResponse().setHeadersDelay(3, TimeUnit.SECONDS).setBody("""{"ok":true}"""))
            val replyIntent =
                withRemoteInput(
                    Intent(PromptActionReceiver.ACTION_REPLY_AGENT).apply {
                        putExtra(PromptActionReceiver.EXTRA_AGENT_ID, "m:slow-reply")
                        putExtra(PromptActionReceiver.EXTRA_AGENT_LABEL, "api")
                    },
                    "ping",
                )
            fastTimeoutHandler.handle(ctx, replyIntent)
            val replyNotif = shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:slow-reply"))
            assertNotNull(replyNotif)
            assertEquals(ctx.getString(R.string.notif_retrying), replyNotif.extras.getString(Notification.EXTRA_TEXT))
            assertEquals(1, db.outbox().all("r1").size)
        }
    }

    @Test
    fun `S5 surfaces user feedback on permanent answer failure, permanent 4xx reply failure, and locked-screen rejection`() {
        runBlocking {
            val db = inMemoryDb(ctx)
            val secrets = FakeSecretStore(ctx, testSession(server.url("/").toString()))
            val handler = PromptActionHandler(RelayApi(testClient(), secrets), factory, db.prompts(), db.outbox(), secrets, db.agents())

            // 1. AnswerOutcome.Failed (400) -> showAnswerFailed (not silent cancel)
            factory.showPrompt(
                PushPromptBody(
                    promptId = "01FAIL_ANS",
                    agentId = "m:a1",
                    agentLabel = "api",
                    machineId = "M1",
                    machineName = "PC",
                    kind = PromptKind.CONFIRM,
                    category = PromptCategory.QUESTION,
                    title = "Continue?",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"bad_request"}"""))
            handler.handle(
                ctx,
                Intent(PromptActionReceiver.ACTION_ANSWER).apply {
                    putExtra(PromptActionReceiver.EXTRA_PROMPT_ID, "01FAIL_ANS")
                    putExtra(PromptActionReceiver.EXTRA_AGENT_LABEL, "api")
                    putExtra(PromptActionReceiver.EXTRA_ANSWER_KIND, PromptActionReceiver.ANSWER_CONFIRM_YES)
                },
            )
            val failedAnsNotif =
                shadowOf(nm).getNotification(
                    NotificationFactory.PROMPT_TAG,
                    NotificationFactory.notificationId("01FAIL_ANS"),
                )
            assertNotNull(failedAnsNotif, "Failed answer must show failure feedback notification instead of silently disappearing")
            assertEquals("No se pudo enviar la respuesta", failedAnsNotif.extras.getString(Notification.EXTRA_TEXT))
            assertNotNull(failedAnsNotif.contentIntent)
            assertEquals(0, failedAnsNotif.flags and Notification.FLAG_ONGOING_EVENT)

            // 2. Permanent HTTP 404 reply failure -> outbox deleted + status notification with contentIntent
            server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"agent_not_found"}"""))
            handler.handle(
                ctx,
                withRemoteInput(
                    Intent(PromptActionReceiver.ACTION_REPLY_AGENT).apply {
                        putExtra(PromptActionReceiver.EXTRA_AGENT_ID, "m:gone")
                        putExtra(PromptActionReceiver.EXTRA_AGENT_LABEL, "gone-agent")
                    },
                    "hello",
                ),
            )
            assertEquals(0, db.outbox().all("r1").size)
            val failedReplyNotif = shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:gone"))
            assertNotNull(failedReplyNotif, "Permanent 4xx reply failure must show status notification")
            assertNotNull(failedReplyNotif.contentIntent)
            assertEquals(0, failedReplyNotif.flags and Notification.FLAG_ONGOING_EVENT)

            // 3. Locked device rejection (API 29-30 style) -> shows "Desbloquea para responder" and unsticks RemoteInput
            settings.setRequireUnlock(true)
            val km = ctx.getSystemService(KeyguardManager::class.java)
            shadowOf(km).setIsDeviceLocked(true)
            val lockedReply =
                withRemoteInput(
                    Intent(PromptActionReceiver.ACTION_REPLY_AGENT).apply {
                        putExtra(PromptActionReceiver.EXTRA_AGENT_ID, "m:locked")
                        putExtra(PromptActionReceiver.EXTRA_AGENT_LABEL, "api")
                    },
                    "locked reply",
                )
            handler.handle(ctx, lockedReply)
            val lockedReplyNotif = shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:locked"))
            assertNotNull(lockedReplyNotif, "Locked reply rejection must post unlock status to clear RemoteInput spinner")
            assertEquals("Desbloquea para responder", lockedReplyNotif.extras.getString(Notification.EXTRA_TEXT))
            assertNotNull(lockedReplyNotif.contentIntent)

            val lockedAnswer =
                withRemoteInput(
                    Intent(PromptActionReceiver.ACTION_ANSWER).apply {
                        putExtra(PromptActionReceiver.EXTRA_PROMPT_ID, "01LOCKED_TXT")
                        putExtra(PromptActionReceiver.EXTRA_AGENT_ID, "m:locked")
                        putExtra(PromptActionReceiver.EXTRA_AGENT_LABEL, "api")
                        putExtra(PromptActionReceiver.EXTRA_ANSWER_KIND, PromptActionReceiver.ANSWER_TEXT)
                    },
                    "locked answer",
                )
            handler.handle(ctx, lockedAnswer)
            val lockedAnsNotif =
                shadowOf(nm).getNotification(
                    NotificationFactory.PROMPT_TAG,
                    NotificationFactory.notificationId("01LOCKED_TXT"),
                )
            assertNotNull(lockedAnsNotif)
            assertEquals("Desbloquea para responder", lockedAnsNotif.extras.getString(Notification.EXTRA_TEXT))
            assertNotNull(lockedAnsNotif.contentIntent)
        }
    }

    // ─────────────────────────── S6: NotificationFactory, Channels & XML ───────────────────────────

    @Test
    fun `S6 settled summary cancels below 2 active refreshes on 3 to 2 and updates when summary lines change`() {
        runBlocking {
            fun settled(
                agentId: String,
                label: String,
                preview: String,
            ) = PushSettledBody(
                agentId = agentId,
                agentLabel = label,
                preview = preview,
                machineId = "M1",
                machineName = "PC",
            )

            factory.showSettled(settled("m:1", "Alpha", "Done A"))
            clockMs += 15_000L
            factory.showSettled(settled("m:2", "Beta", "Done B"))
            val summaryId = stableId("summary:settled")
            val summary2 = assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SUMMARY_TAG, summaryId))
            val linesBefore = summary2.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.map { it.toString() }.orEmpty()
            assertTrue(linesBefore.any { it.contains("Done A") })

            // Updating preview text while count stays 2 MUST refresh summary:settled because lines are part of signature.
            clockMs += 15_000L
            factory.showSettled(settled("m:1", "Alpha", "Updated A"))
            val summary2Updated = assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SUMMARY_TAG, summaryId))
            val linesAfterUpdate =
                summary2Updated.extras
                    .getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                    ?.map { it.toString() }
                    .orEmpty()
            assertTrue(linesAfterUpdate.any { it.contains("Updated A") }, "Summary lines must refresh when preview changes")
            assertFalse(linesAfterUpdate.any { it.contains("Done A") })

            // Add 3rd settled -> count 3; cancel 1 -> count 2 refreshes summary without the cancelled agent.
            clockMs += 15_000L
            factory.showSettled(settled("m:3", "Gamma", "Done G"))
            factory.cancelNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:3"))
            val summaryAfter3To2 = assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SUMMARY_TAG, summaryId))
            val linesAfter3To2 =
                summaryAfter3To2.extras
                    .getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                    ?.map { it.toString() }
                    .orEmpty()
            assertEquals("2 agentes terminaron", summaryAfter3To2.extras.getString(Notification.EXTRA_TITLE))
            assertFalse(linesAfter3To2.any { it.contains("Gamma") })

            // Cancel 1 more -> active settled count drops to 1 (< 2) -> summary:settled MUST be cancelled.
            factory.cancelNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:2"))
            assertNull(
                shadowOf(nm).getNotification(NotificationFactory.SUMMARY_TAG, summaryId),
                "summary:settled must cancel when active count < 2",
            )
        }
    }

    @Test
    fun `S6 truncates BigTextStyle payloads to 2000 chars`() {
        runBlocking {
            val huge = "X".repeat(5_000)
            factory.showPrompt(
                PushPromptBody(
                    promptId = "01HUGE",
                    agentId = "m:h",
                    agentLabel = "api",
                    machineId = "M1",
                    machineName = "PC",
                    kind = PromptKind.CONFIRM,
                    category = PromptCategory.PERMISSION,
                    title = "Run command",
                    message = huge,
                ),
            )
            val promptNotif =
                assertNotNull(
                    shadowOf(nm).getNotification(
                        NotificationFactory.PROMPT_TAG,
                        NotificationFactory.notificationId("01HUGE"),
                    ),
                )
            val promptBig = promptNotif.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
            assertTrue(promptBig.length <= 2_000, "Prompt BigText exceeded 2000 chars: ${promptBig.length}")

            factory.showSimple(
                PushKind.ERROR,
                JsonObject(
                    mapOf(
                        "agentId" to JsonPrimitive("m:h"),
                        "machineId" to JsonPrimitive("M1"),
                        "detail" to JsonPrimitive(huge),
                    ),
                ),
            )
            val simpleNotif = assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SIMPLE_TAG, stableId("${PushKind.ERROR}:m:h")))
            val simpleBig = simpleNotif.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
            assertTrue(simpleBig.length <= 2_000, "Simple BigText exceeded 2000 chars: ${simpleBig.length}")

            factory.showTest(JsonObject(mapOf("title" to JsonPrimitive("Test"), "message" to JsonPrimitive(huge))))
            val testNotif = assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SIMPLE_TAG, stableId("test")))
            val testBig = testNotif.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
            assertTrue(testBig.length <= 2_000, "Test BigText exceeded 2000 chars: ${testBig.length}")
        }
    }

    @Test
    @Config(sdk = [35])
    fun `S6 gates Android 16 ProgressStyle to API 36 preserving BigTextStyle on AOSP API 35`() {
        runBlocking {
            val agent =
                AgentSummary(
                    agentId = "m:api35",
                    machineId = "M1",
                    machineName = "PC",
                    sessionName = "Repo · Build",
                    status = AgentStatus.WORKING,
                    activeTask = "Running tests",
                    todoCompleted = 2,
                    todoTotal = 5,
                )
            factory.showWorking(agent)
            val n = assertNotNull(shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, stableId("working:m:api35")))
            assertEquals("android.app.Notification\$BigTextStyle", n.extras.getString(Notification.EXTRA_TEMPLATE))
            assertFalse(n.extras.getBoolean("android.styledByProgress"))
            assertEquals(2, n.extras.getInt(Notification.EXTRA_PROGRESS))
            assertEquals(5, n.extras.getInt(Notification.EXTRA_PROGRESS_MAX))
        }
    }

    @Test
    fun `S6 scrubs machine and agent names from publicVersion and protects summaries and status notifications`() {
        runBlocking {
            val appName = ctx.getString(R.string.app_name)
            factory.showPrompt(
                PushPromptBody(
                    promptId = "01PRIV",
                    agentId = "m:priv",
                    agentLabel = "SecretRepo",
                    machineId = "M1",
                    machineName = "CorpLaptop",
                    kind = PromptKind.CONFIRM,
                    category = PromptCategory.PERMISSION,
                    title = "Secret prompt",
                ),
            )
            val prompt =
                assertNotNull(
                    shadowOf(nm).getNotification(
                        NotificationFactory.PROMPT_TAG,
                        NotificationFactory.notificationId("01PRIV"),
                    ),
                )
            assertEquals(appName, prompt.publicVersion?.extras?.getString(Notification.EXTRA_TITLE))
            assertFalse(prompt.publicVersion?.extras?.getString(Notification.EXTRA_TITLE).orEmpty().contains("CorpLaptop"))
            assertFalse(prompt.publicVersion?.extras?.getString(Notification.EXTRA_TITLE).orEmpty().contains("SecretRepo"))

            val agentSummary = assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SUMMARY_TAG, stableId("summary:m:priv")))
            assertEquals(Notification.VISIBILITY_PRIVATE, agentSummary.visibility)
            assertNotNull(agentSummary.publicVersion)
            assertEquals(appName, agentSummary.publicVersion.extras.getString(Notification.EXTRA_TITLE))

            factory.showSettled(
                PushSettledBody(
                    agentId = "m:priv1",
                    agentLabel = "SecretRepo1",
                    preview = "Done 1",
                    machineId = "M1",
                    machineName = "CorpLaptop",
                ),
            )
            clockMs += 15_000L
            factory.showSettled(
                PushSettledBody(
                    agentId = "m:priv2",
                    agentLabel = "SecretRepo2",
                    preview = "Done 2",
                    machineId = "M1",
                    machineName = "CorpLaptop",
                ),
            )
            val settled = assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:priv1")))
            assertEquals(appName, settled.publicVersion?.extras?.getString(Notification.EXTRA_TITLE))

            val settledSummary = assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SUMMARY_TAG, stableId("summary:settled")))
            assertEquals(Notification.VISIBILITY_PRIVATE, settledSummary.visibility)
            assertNotNull(settledSummary.publicVersion)
            assertEquals(appName, settledSummary.publicVersion.extras.getString(Notification.EXTRA_TITLE))

            factory.showSimple(
                PushKind.ERROR,
                JsonObject(
                    mapOf(
                        "agentId" to JsonPrimitive("m:priv1"),
                        "agentLabel" to JsonPrimitive("SecretRepo1"),
                        "machineId" to JsonPrimitive("M1"),
                        "machineName" to JsonPrimitive("CorpLaptop"),
                        "detail" to JsonPrimitive("Crash"),
                    ),
                ),
            )
            val simple = assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SIMPLE_TAG, stableId("${PushKind.ERROR}:m:priv1")))
            assertEquals(appName, simple.publicVersion?.extras?.getString(Notification.EXTRA_TITLE))

            factory.showStatus(NotificationFactory.PROMPT_TAG, 999, "SecretRepo", "Private status")
            val status = assertNotNull(shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, 999))
            assertEquals(Notification.VISIBILITY_PRIVATE, status.visibility)
            assertNotNull(status.publicVersion)
            assertEquals(appName, status.publicVersion.extras.getString(Notification.EXTRA_TITLE))
        }
    }

    @Test
    fun `S6 showTest uses high or default importance channel instead of SERVICE_CHANNEL`() {
        factory.showTest(JsonObject(mapOf("title" to JsonPrimitive("Diag"), "message" to JsonPrimitive("OK"))))
        val n = assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SIMPLE_TAG, stableId("test")))
        assertNotEquals(NotificationChannels.SERVICE_CHANNEL, n.channelId)
        val ch = assertNotNull(nm.getNotificationChannel(n.channelId))
        assertTrue(ch.importance >= NotificationManager.IMPORTANCE_DEFAULT, "Test channel importance was ${ch.importance}")
    }

    @Test
    fun `S6 caps visible option actions to at most 2 when prompt is replyable`() {
        runBlocking {
            factory.showPrompt(
                PushPromptBody(
                    promptId = "01CAP3",
                    agentId = "m:cap",
                    agentLabel = "api",
                    machineId = "M1",
                    machineName = "PC",
                    kind = PromptKind.SELECT,
                    category = PromptCategory.QUESTION,
                    danger = Danger.LOW,
                    title = "Pick one or reply",
                    options =
                        listOf(
                            PromptOption("0", "Op A"),
                            PromptOption("1", "Op B"),
                            PromptOption("2", "Op C"),
                        ),
                    allowFreeText = true,
                ),
            )
            val n =
                assertNotNull(
                    shadowOf(nm).getNotification(
                        NotificationFactory.PROMPT_TAG,
                        NotificationFactory.notificationId("01CAP3"),
                    ),
                )
            val actions = n.actions.orEmpty()
            assertTrue(actions.size <= 3, "Android drops actions beyond 3; got ${actions.size}")
            val replyActions = actions.filter { it.remoteInputs?.isNotEmpty() == true }
            assertEquals(1, replyActions.size, "RemoteInput reply action must stay visible within 3 actions")
            val openTitle = ctx.getString(R.string.action_open)
            val optionActions = actions.filter { it.remoteInputs.isNullOrEmpty() && it.title.toString() != openTitle }
            assertTrue(optionActions.size <= 2, "Visible option actions must be <= 2 when replyable; got ${optionActions.size}")
        }
    }

    @Test
    fun `S6 reconcileWorkingAgents invokes idleCallback when canNotify becomes false`() {
        runBlocking {
            var idleCalls = 0
            factory.bindForegroundSlot(4200) { idleCalls++ }
            val agent =
                AgentSummary(
                    agentId = "m:w1",
                    machineId = "M1",
                    machineName = "PC",
                    sessionName = "Proj",
                    status = AgentStatus.WORKING,
                    activeTask = "Working",
                )
            factory.reconcileWorkingAgents(listOf(agent))
            assertTrue(factory.hasWorkingAgents())
            assertEquals(0, idleCalls)

            shadowOf(ctx).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            factory.reconcileWorkingAgents(listOf(agent))
            assertFalse(factory.hasWorkingAgents())
            assertEquals(1, idleCalls, "idleCallback must fire when !canNotify() clears active working state")
        }
    }

    @Test
    fun `S6 live working notifications use dedicated silent working channel instead of TERMINAL`() {
        runBlocking {
            val agent =
                AgentSummary(
                    agentId = "m:chan",
                    machineId = "M1",
                    machineName = "PC",
                    sessionName = "Proj",
                    status = AgentStatus.WORKING,
                    activeTask = "Compiling",
                )
            factory.showWorking(agent)
            val n = assertNotNull(shadowOf(nm).getNotification(NotificationFactory.WORKING_TAG, stableId("working:m:chan")))
            assertNotEquals(channels.channelId("M1", NotifyCategory.TERMINAL), n.channelId)
            val ch = assertNotNull(nm.getNotificationChannel(n.channelId))
            assertEquals(NotificationManager.IMPORTANCE_LOW, ch.importance)
            assertNull(ch.sound)
        }
    }

    @Test
    fun `S6 backup_rules and data_extraction_rules exclude root and external domains`() {
        val backupXml = File("src/main/res/xml/backup_rules.xml").readText()
        assertTrue(backupXml.contains("""<exclude domain="root" path="." />"""), "backup_rules.xml must exclude root")
        assertTrue(backupXml.contains("""<exclude domain="external" path="." />"""), "backup_rules.xml must exclude external")

        val extractionXml = File("src/main/res/xml/data_extraction_rules.xml").readText()
        val cloudBlock = extractionXml.substringAfter("<cloud-backup>").substringBefore("</cloud-backup>")
        val transferBlock = extractionXml.substringAfter("<device-transfer>").substringBefore("</device-transfer>")
        assertTrue(cloudBlock.contains("""<exclude domain="root" path="." />"""), "cloud-backup must exclude root")
        assertTrue(cloudBlock.contains("""<exclude domain="external" path="." />"""), "cloud-backup must exclude external")
        assertTrue(transferBlock.contains("""<exclude domain="root" path="." />"""), "device-transfer must exclude root")
        assertTrue(transferBlock.contains("""<exclude domain="external" path="." />"""), "device-transfer must exclude external")
    }

    @Test
    fun `S5 queued prompt answer encrypts PendingAnswerStore with relayId and blocks cross-session replay`() {
        runBlocking {
            val db = inMemoryDb(ctx)
            try {
                PendingAnswerStore.clearAll(ctx)
                val secretText = "super-secret-queued-answer"
                val session1 = testSession(server.url("/").toString()).copy(relayId = "r1")
                val secrets = FakeSecretStore(ctx, session1)
                // Slow response forces PromptActionHandler inner HTTP timeout -> AnswerOutcome.Queued
                server.enqueue(MockResponse().setBodyDelay(500, TimeUnit.MILLISECONDS).setBody("""{"ok":true}"""))
                val handler =
                    PromptActionHandler(
                        api = RelayApi(testClient(), secrets),
                        factory = factory,
                        promptDao = db.prompts(),
                        outboxDao = db.outbox(),
                        secrets = secrets,
                        agentDao = db.agents(),
                        httpTimeoutMs = 50L,
                    )
                val intent =
                    Intent(PromptActionReceiver.ACTION_ANSWER).apply {
                        putExtra(PromptActionReceiver.EXTRA_PROMPT_ID, "01Q-ENC")
                        putExtra(PromptActionReceiver.EXTRA_AGENT_ID, "M1:a1")
                        putExtra(PromptActionReceiver.EXTRA_MACHINE_ID, "M1")
                        putExtra(PromptActionReceiver.EXTRA_ANSWER_KIND, PromptActionReceiver.ANSWER_TEXT)
                    }
                withRemoteInput(intent, secretText)
                handler.handle(ctx, intent)

                // Stored file must be v=1 encrypted and never contain raw plaintext.
                val files = PendingAnswerStore.storeDir(ctx).listFiles().orEmpty()
                assertEquals(1, files.size)
                val rawDisk = files.single().readText()
                assertTrue(rawDisk.contains("\"v\":1"), "Queued answer must be encrypted v=1; got $rawDisk")
                assertFalse(rawDisk.contains(secretText), "Queued answer plaintext must not be stored on disk")

                // Re-pair to relayId "r2" and run AnswerWorker with KEY_RELAY_ID="r1" -> must fail with 0 new HTTP calls.
                val requestsBeforeWorker = server.requestCount
                secrets.save(session1.copy(relayId = "r2"))
                val workerData =
                    Data
                        .Builder()
                        .putString(AnswerWorker.KEY_PROMPT_ID, "01Q-ENC")
                        .putString(AnswerWorker.KEY_RELAY_ID, "r1")
                        .putString(AnswerWorker.KEY_AGENT_ID, "M1:a1")
                        .putString(AnswerWorker.KEY_MACHINE_ID, "M1")
                        .build()
                val wf =
                    object : WorkerFactory() {
                        override fun createWorker(
                            appContext: android.content.Context,
                            workerClassName: String,
                            workerParameters: WorkerParameters,
                        ): ListenableWorker? =
                            if (workerClassName == AnswerWorker::class.java.name) {
                                AnswerWorker(
                                    appContext,
                                    workerParameters,
                                    RelayApi(testClient(), secrets),
                                    db.prompts(),
                                    secrets,
                                    factory,
                                    channels,
                                )
                            } else {
                                null
                            }
                    }
                val worker =
                    TestListenableWorkerBuilder
                        .from(ctx, AnswerWorker::class.java)
                        .setInputData(workerData)
                        .setWorkerFactory(wf)
                        .build()
                assertEquals(ListenableWorker.Result.failure(), worker.doWork())
                assertEquals(requestsBeforeWorker, server.requestCount, "Cross-session replay to r2 must make 0 HTTP calls")
            } finally {
                PendingAnswerStore.clearAll(ctx)
                db.close()
            }
        }
    }

    @Test
    fun `S5 PromptActionHandler fails closed when E2eContentHub install hits transient Keystore error`() {
        runBlocking {
            val db = inMemoryDb(ctx)
            try {
                E2eContentHub.reset()
                val vpsSession =
                    testSession(server.url("/").toString()).copy(
                        endpointKind = Session.ENDPOINT_RELAY,
                        fingerprint = null,
                    )
                val transientKeystoreSecrets =
                    object : SecretStore(ctx) {
                        init {
                            sessionState.value = vpsSession
                        }

                        override fun current(): Session = vpsSession

                        override fun readDeviceKey(tag: String): String? = throw TransientSecretStoreException("Keystore locked")
                    }
                val handler =
                    PromptActionHandler(
                        api = RelayApi(testClient(), transientKeystoreSecrets),
                        factory = factory,
                        promptDao = db.prompts(),
                        outboxDao = db.outbox(),
                        secrets = transientKeystoreSecrets,
                        agentDao = db.agents(),
                    )

                // 1. Reply to agent must fail closed (0 HTTP, 0 outbox, non-ongoing error status notification).
                val replyIntent =
                    Intent(PromptActionReceiver.ACTION_REPLY_AGENT).apply {
                        putExtra(PromptActionReceiver.EXTRA_AGENT_ID, "M1:a1")
                        putExtra(PromptActionReceiver.EXTRA_NOTIF_ID, 88)
                        putExtra(PromptActionReceiver.EXTRA_AGENT_LABEL, "Repo")
                    }
                withRemoteInput(replyIntent, "secret reply")
                handler.handle(ctx, replyIntent)
                assertEquals(0, server.requestCount)
                assertTrue(db.outbox().all(vpsSession.relayId).isEmpty())
                val replyStatus = assertNotNull(shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, 88))
                assertEquals(0, replyStatus.flags and Notification.FLAG_ONGOING_EVENT)

                // 2. Answer prompt must also fail closed (0 HTTP, non-ongoing error status notification).
                val answerIntent =
                    Intent(PromptActionReceiver.ACTION_ANSWER).apply {
                        putExtra(PromptActionReceiver.EXTRA_PROMPT_ID, "01E2E-FAIL")
                        putExtra(PromptActionReceiver.EXTRA_AGENT_ID, "M1:a1")
                        putExtra(PromptActionReceiver.EXTRA_ANSWER_KIND, PromptActionReceiver.ANSWER_TEXT)
                    }
                withRemoteInput(answerIntent, "secret answer")
                handler.handle(ctx, answerIntent)
                assertEquals(0, server.requestCount)
                val answerStatus =
                    assertNotNull(
                        shadowOf(nm).getNotification(
                            NotificationFactory.PROMPT_TAG,
                            NotificationFactory.notificationId("01E2E-FAIL"),
                        ),
                    )
                assertEquals(0, answerStatus.flags and Notification.FLAG_ONGOING_EVENT)
            } finally {
                db.close()
            }
        }
    }
}
