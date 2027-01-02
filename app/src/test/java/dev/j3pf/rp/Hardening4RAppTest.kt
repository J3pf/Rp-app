package dev.j3pf.rp

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import dev.j3pf.rp.client.http.RelayHttpRequest
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.crypto.EndpointIdentity
import dev.j3pf.rp.data.crypto.P256
import dev.j3pf.rp.data.crypto.PlatformEcdh
import dev.j3pf.rp.data.db.InMemoryAgentSeenStore
import dev.j3pf.rp.data.db.InMemoryChatQueueStore
import dev.j3pf.rp.data.db.InMemoryDraftStore
import dev.j3pf.rp.data.db.InMemoryHeldDraftStore
import dev.j3pf.rp.data.db.RpDatabase
import dev.j3pf.rp.data.net.ApiResult
import dev.j3pf.rp.data.net.MAX_TEXT_RESPONSE_BYTES
import dev.j3pf.rp.data.net.MessageBus
import dev.j3pf.rp.data.net.OkHttpRelayTransport
import dev.j3pf.rp.data.net.RESPONSE_TOO_LARGE_MESSAGE
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.data.net.RelayConnection
import dev.j3pf.rp.data.ports.AppLifecycleMonitor
import dev.j3pf.rp.data.ports.BiometricAuthResult
import dev.j3pf.rp.data.ports.BiometricAuthorizer
import dev.j3pf.rp.data.ports.HeldDraftRecord
import dev.j3pf.rp.data.ports.NetworkMonitor
import dev.j3pf.rp.data.ports.NetworkObserver
import dev.j3pf.rp.data.ports.VoiceListener
import dev.j3pf.rp.data.repo.AgentsRepository
import dev.j3pf.rp.data.repo.AttachmentsRepository
import dev.j3pf.rp.data.repo.ChatRepository
import dev.j3pf.rp.data.repo.HostRepository
import dev.j3pf.rp.data.repo.MachinesRepository
import dev.j3pf.rp.data.repo.PromptsRepository
import dev.j3pf.rp.data.repo.SettingsRepository
import dev.j3pf.rp.data.secure.SecretStore
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.di.AppModule
import dev.j3pf.rp.domain.model.toEntity
import dev.j3pf.rp.platform.AndroidVoiceInputHost
import dev.j3pf.rp.platform.SpeechRecognitionEvents
import dev.j3pf.rp.platform.SpeechRecognizerEngine
import dev.j3pf.rp.platform.SpeechRecognizerEngineFactory
import dev.j3pf.rp.protocol.AgentControlResult
import dev.j3pf.rp.protocol.AgentEvent
import dev.j3pf.rp.protocol.AgentHistory
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.Danger
import dev.j3pf.rp.protocol.Entry
import dev.j3pf.rp.protocol.EntryKind
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MachineSummary
import dev.j3pf.rp.protocol.MachinesUpdate
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptCategory
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.PromptOption
import dev.j3pf.rp.protocol.PushKind
import dev.j3pf.rp.protocol.PushPromptBody
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.protocol.TextOrSealed
import dev.j3pf.rp.protocol.UserMessage
import dev.j3pf.rp.push.NotificationChannels
import dev.j3pf.rp.push.NotificationDeduper
import dev.j3pf.rp.push.NotificationFactory
import dev.j3pf.rp.push.PromptActionHandler
import dev.j3pf.rp.push.PromptActionReceiver
import dev.j3pf.rp.push.PushRouter
import dev.j3pf.rp.ui.agents.AgentsViewModel
import dev.j3pf.rp.ui.chat.ChatViewModel
import dev.j3pf.rp.ui.chat.MediaThumbnailBudgetTracker
import dev.j3pf.rp.ui.chat.mediaThumbnailCacheKey
import dev.j3pf.rp.ui.settings.copySensitive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Hardening4RAppTest {
    private lateinit var ctx: Application
    private lateinit var testScheduler: TestCoroutineScheduler
    private var db: RpDatabase? = null
    private var server: MockWebServer? = null
    private var scope: CoroutineScope? = null

    @Before
    fun setUp() {
        testScheduler = TestCoroutineScheduler()
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        ctx = ApplicationProvider.getApplicationContext()
        shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx, Configuration.Builder().build())
        E2eContentHub.reset()
        ChatViewModel.clearDrafts()
    }

    @After
    fun tearDown() {
        E2eContentHub.reset()
        ChatViewModel.clearDrafts()
        scope?.cancel()
        runCatching { server?.shutdown() }
        runCatching { db?.close() }
        Dispatchers.resetMain()
    }

    private fun isolatedSettings(testScope: CoroutineScope): SettingsRepository {
        val file = File(ctx.cacheDir, "ds-4r-${System.nanoTime()}.preferences_pb")
        val ds = PreferenceDataStoreFactory.create(scope = testScope, produceFile = { file })
        return SettingsRepository(ds)
    }

    private fun promptBody(
        promptId: String,
        kind: String,
        category: String,
        danger: String,
        allowFreeText: Boolean = false,
        options: List<PromptOption> = emptyList(),
    ) = PushPromptBody(
        promptId = promptId,
        agentId = "m1:a1",
        agentLabel = "api-gateway",
        machineId = "M1",
        machineName = "Workstation",
        kind = kind,
        category = category,
        title = "Approve action?",
        message = "rm -rf /tmp/demo",
        options = options,
        allowFreeText = allowFreeText,
        danger = danger,
    )

    // ─────────────────────────── C-01: NotificationFactory & PromptActionReceiver ───────────────────────────

    @Test
    fun `C-01 NotificationFactory emits only openAction without MessagingStyle or RemoteInput for HIGH, review_consent, and editable PERMISSION`() =
        runBlocking {
            val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
            val database = inMemoryDb(ctx).also { db = it }
            val nm = ctx.getSystemService(NotificationManager::class.java)
            val factory = NotificationFactory(ctx, NotificationChannels(ctx), isolatedSettings(testScope), NotificationDeduper(database.dedup()))

            val cases =
                listOf(
                    promptBody(
                        promptId = "01HIGH",
                        kind = PromptKind.CONFIRM,
                        category = PromptCategory.PERMISSION,
                        danger = Danger.HIGH,
                    ),
                    promptBody(
                        promptId = "01REVIEW",
                        kind = PromptKind.SELECT,
                        category = PromptCategory.PERMISSION,
                        danger = Danger.MEDIUM,
                        allowFreeText = false,
                        options = listOf(PromptOption("yes", "Permitir"), PromptOption("no", "Denegar")),
                    ),
                    promptBody(
                        promptId = "01EDITPERM",
                        kind = PromptKind.SELECT,
                        category = PromptCategory.PERMISSION,
                        danger = Danger.MEDIUM,
                        allowFreeText = true,
                        options = listOf(PromptOption("yes", "Permitir"), PromptOption("no", "Denegar")),
                    ),
                    promptBody(
                        promptId = "01INPUTPERM",
                        kind = PromptKind.INPUT,
                        category = PromptCategory.PERMISSION,
                        danger = Danger.LOW,
                        allowFreeText = true,
                    ),
                )

            for (c in cases) {
                factory.showPrompt(c)
                val n = shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId(c.promptId))
                assertNotNull(n, "notification must be posted for ${c.promptId}")
                assertEquals(
                    listOf("Abrir"),
                    n.actions.orEmpty().map { it.title.toString() },
                    "Only openAction allowed for ${c.promptId}",
                )
                assertTrue(n.actions.orEmpty().all { it.remoteInputs.isNullOrEmpty() }, "No RemoteInput allowed for ${c.promptId}")
                assertNull(
                    NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n),
                    "No MessagingStyle allowed for ${c.promptId}",
                )
            }
        }

    @Test
    fun `C-01 PromptActionHandler refuses unlocked background approval for HIGH, review_consent, editable PERMISSION and auto-mode reply`() =
        runBlocking {
            val srv = MockWebServer().also { it.start(); server = it }
            val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
            val database = inMemoryDb(ctx).also { db = it }
            val secrets = FakeSecretStore(ctx, testSession(srv.url("/").toString()))
            val settings = isolatedSettings(testScope).apply { setRequireUnlock(true) }
            val factory = NotificationFactory(ctx, NotificationChannels(ctx), settings, NotificationDeduper(database.dedup()))
            val handler = PromptActionHandler(RelayApi(testClient(), secrets), factory, database.prompts(), database.outbox(), secrets, database.agents())

            // Seed HIGH, review_consent, and editable permission prompts + auto-mode agent.
            val now = System.currentTimeMillis()
            database.prompts().upsert(
                listOf(
                    Prompt(
                        promptId = "01HIGH_BG",
                        agentId = "m1:a1",
                        kind = PromptKind.CONFIRM,
                        category = PromptCategory.PERMISSION,
                        danger = Danger.HIGH,
                        title = "Danger",
                    ).toEntity("r1", now),
                    Prompt(
                        promptId = "01REVIEW_BG",
                        agentId = "m1:a1",
                        kind = PromptKind.SELECT,
                        category = PromptCategory.PERMISSION,
                        danger = Danger.MEDIUM,
                        allowFreeText = false,
                        title = "Review consent",
                    ).toEntity("r1", now),
                    Prompt(
                        promptId = "01EDIT_BG",
                        agentId = "m1:a1",
                        kind = PromptKind.SELECT,
                        category = PromptCategory.PERMISSION,
                        danger = Danger.MEDIUM,
                        allowFreeText = true,
                        title = "Edit bash",
                    ).toEntity("r1", now),
                ),
            )
            database.agents().upsert(
                listOf(
                    AgentSummary(
                        agentId = "m1:auto",
                        machineId = "M1",
                        machineName = "PC",
                        status = AgentStatus.IDLE,
                        gentleMode = "auto",
                    ).toEntity("r1"),
                ),
            )

            val nm = ctx.getSystemService(NotificationManager::class.java)

            // 1. Unlocked HIGH prompt -> posts in-app approval notification with MainActivity contentIntent, no trampoline, 0 HTTP calls.
            handler.handle(
                ctx,
                Intent(PromptActionReceiver.ACTION_ANSWER).apply {
                    putExtra(PromptActionReceiver.EXTRA_PROMPT_ID, "01HIGH_BG")
                    putExtra(PromptActionReceiver.EXTRA_ANSWER_KIND, PromptActionReceiver.ANSWER_CONFIRM_YES)
                },
            )
            assertNull(shadowOf(ctx).nextStartedActivity, "BroadcastReceiver must not trampoline startActivity on Android 12+")
            val highNotif = shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId("01HIGH_BG"))
            assertNotNull(highNotif)
            val highOpen = shadowOf(highNotif.contentIntent).savedIntent
            assertEquals(MainActivity.ACTION_OPEN, highOpen.action)
            assertEquals("01HIGH_BG", highOpen.getStringExtra(MainActivity.EXTRA_PROMPT_ID))

            // 2. Unlocked review_consent -> posts in-app approval notification with MainActivity contentIntent, 0 HTTP calls.
            handler.handle(
                ctx,
                Intent(PromptActionReceiver.ACTION_ANSWER).apply {
                    putExtra(PromptActionReceiver.EXTRA_PROMPT_ID, "01REVIEW_BG")
                    putExtra(PromptActionReceiver.EXTRA_ANSWER_KIND, PromptActionReceiver.ANSWER_OPTION)
                    putExtra(PromptActionReceiver.EXTRA_OPTION_ID, "yes")
                },
            )
            assertNull(shadowOf(ctx).nextStartedActivity)
            val reviewNotif = shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId("01REVIEW_BG"))
            assertNotNull(reviewNotif)
            val reviewOpen = shadowOf(reviewNotif.contentIntent).savedIntent
            assertEquals(MainActivity.ACTION_OPEN, reviewOpen.action)
            assertEquals("01REVIEW_BG", reviewOpen.getStringExtra(MainActivity.EXTRA_PROMPT_ID))

            // 3. Unlocked editable permission -> posts in-app approval notification with MainActivity contentIntent, 0 HTTP calls.
            val editIntent =
                Intent(PromptActionReceiver.ACTION_ANSWER).apply {
                    putExtra(PromptActionReceiver.EXTRA_PROMPT_ID, "01EDIT_BG")
                    putExtra(PromptActionReceiver.EXTRA_ANSWER_KIND, PromptActionReceiver.ANSWER_TEXT)
                }
            RemoteInput.addResultsToIntent(
                arrayOf(RemoteInput.Builder(PromptActionReceiver.KEY_TEXT).build()),
                editIntent,
                Bundle().apply { putCharSequence(PromptActionReceiver.KEY_TEXT, "ls -la") },
            )
            handler.handle(ctx, editIntent)
            assertNull(shadowOf(ctx).nextStartedActivity)
            val editNotif = shadowOf(nm).getNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId("01EDIT_BG"))
            assertNotNull(editNotif)
            val editOpen = shadowOf(editNotif.contentIntent).savedIntent
            assertEquals(MainActivity.ACTION_OPEN, editOpen.action)
            assertEquals("01EDIT_BG", editOpen.getStringExtra(MainActivity.EXTRA_PROMPT_ID))

            // 4. Unlocked reply to gentleMode == "auto" agent -> posts status notification opening chat screen, 0 HTTP calls.
            val autoReply =
                Intent(PromptActionReceiver.ACTION_REPLY_AGENT).apply {
                    putExtra(PromptActionReceiver.EXTRA_AGENT_ID, "m1:auto")
                    putExtra(PromptActionReceiver.EXTRA_NOTIF_ID, 77)
                }
            RemoteInput.addResultsToIntent(
                arrayOf(RemoteInput.Builder(PromptActionReceiver.KEY_TEXT).build()),
                autoReply,
                Bundle().apply { putCharSequence(PromptActionReceiver.KEY_TEXT, "run it") },
            )
            handler.handle(ctx, autoReply)
            assertNull(shadowOf(ctx).nextStartedActivity)
            val autoNotif = shadowOf(nm).getNotification(NotificationFactory.SETTLED_TAG, 77)
            assertNotNull(autoNotif)
            val autoOpen = shadowOf(autoNotif.contentIntent).savedIntent
            assertEquals(MainActivity.ACTION_OPEN, autoOpen.action)
            assertEquals("m1:auto", autoOpen.getStringExtra(MainActivity.EXTRA_AGENT_ID))

            assertEquals(0, srv.requestCount, "None of the gated prompts/replies may hit the relay in background")
        }

    // ─────────────────────────── C-02: SecretStore MachinePinStore ───────────────────────────

    @Test
    fun `C-02 SecretStore persists encrypted TOFU machine pins across instances and wipes them on clear`() {
        val store1 = SecretStore(ctx)
        val pins = mapOf("mach-1" to "qLNV4haRjb3tLsm-JOmlOP", "mach-2" to "AbCdEfGhIjKlMnOpQrStUv")
        store1.saveMachinePins(pins)

        val prefs = ctx.getSharedPreferences(SecretStore.PREFS, Context.MODE_PRIVATE)
        val rawStored = prefs.getString(SecretStore.K_MACHINE_PINS, null)
        assertNotNull(rawStored, "Machine pins must be persisted in rp_secrets")
        assertFalse(rawStored.contains("mach-1"), "Machine pins must be encrypted at rest")
        assertFalse(rawStored.contains("qLNV4haRjb3tLsm-JOmlOP"), "Key IDs must be encrypted at rest")

        val store2 = SecretStore(ctx)
        assertEquals(pins, store2.loadMachinePins())

        store2.clear()
        assertEquals(emptyMap(), SecretStore(ctx).loadMachinePins())
    }

    // ─────────────────────────── W-04: OkHttp redirect hardening ───────────────────────────

    @Test
    fun `W-04 AppModule okHttp disables HTTP and SSL redirects`() {
        val client = AppModule.okHttp()
        assertFalse(client.followRedirects, "followRedirects must be false")
        assertFalse(client.followSslRedirects, "followSslRedirects must be false")
    }

    // ─────────────────────────── W-13: Bounded HTTP response body ───────────────────────────

    @Test
    fun `W-13 OkHttpRelayTransport returns HTTP 413 when text response exceeds max byte cap`() =
        runBlocking {
            val srv = MockWebServer().also { it.start(); server = it }
            assertEquals(16L * 1024L * 1024L, MAX_TEXT_RESPONSE_BYTES)

            // 1. Declared Content-Length > cap.
            srv.enqueue(MockResponse().setResponseCode(200).setBody("x".repeat(256)))
            val transport = OkHttpRelayTransport(testClient(), maxTextResponseBytes = 64L)
            val declaredOverflow = transport.execute(RelayHttpRequest(url = srv.url("/v1/big").toString(), method = "GET"))
            val http1 = assertIs<ApiResult.Http>(declaredOverflow)
            assertEquals(413, http1.code)
            assertEquals(RESPONSE_TOO_LARGE_MESSAGE, http1.body)

            // 2. Chunked stream (unknown Content-Length) > cap.
            srv.enqueue(MockResponse().setResponseCode(200).setChunkedBody("y".repeat(256), 32))
            val chunkedOverflow = transport.execute(RelayHttpRequest(url = srv.url("/v1/chunked").toString(), method = "GET"))
            val http2 = assertIs<ApiResult.Http>(chunkedOverflow)
            assertEquals(413, http2.code)
            assertEquals(RESPONSE_TOO_LARGE_MESSAGE, http2.body)

            // 3. Within cap succeeds normally.
            srv.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
            val ok = assertIs<ApiResult.Ok<*>>(transport.execute(RelayHttpRequest(url = srv.url("/v1/small").toString(), method = "GET")))
            assertNotNull(ok.value)
            Unit
        }

    // ─────────────────────────── W-07, S-01, C-10: ChatRepository ───────────────────────────

    @Test
    fun `W-07 ChatRepository loadInitialState preserves hasEarlierHistory and historyBefore when Room history is truncated`() =
        runBlocking {
            val srv = MockWebServer().also { it.start(); server = it }
            val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
            val database = inMemoryDb(ctx).also { db = it }
            val secrets = FakeSecretStore(ctx, testSession(srv.url("/").toString()))
            val bus = MessageBus()
            val conn = RelayConnection(secrets, bus, testClient(), testScope)
            val api = RelayApi(testClient(), secrets)
            val factory = NotificationFactory(ctx, NotificationChannels(ctx), isolatedSettings(testScope), NotificationDeduper(database.dedup()))
            val prompts = PromptsRepository(ctx, database.prompts(), secrets, bus, conn, api, factory, testScope)
            val repo =
                ChatRepository(
                    ctx,
                    database.chat(),
                    database.outbox(),
                    conn,
                    bus,
                    secrets,
                    prompts,
                    api,
                    testScope,
                    database.agents(),
                )

            // Branch 1: roomTruncated with events (>200 events).
            val manyEvents =
                (1..205).map { i ->
                    AgentEvent(
                        agentId = "m1:ev",
                        seq = i.toLong(),
                        epoch = "ep-1",
                        e =
                            buildJsonObject {
                                put("type", "message_end")
                                put("id", "m-$i")
                                put("role", "user")
                                put("text", "msg $i")
                            },
                    )
                }
            database.chat().replaceHistory(
                relayId = "r1",
                agentId = "m1:ev",
                epoch = "ep-1",
                epochChanged = true,
                entryRows = emptyList(),
                liveFromSeq = 1L,
                eventRows =
                    manyEvents.map { ev ->
                        dev.j3pf.rp.data.db.ChatRecordEntity(
                            relayId = "r1",
                            agentId = "m1:ev",
                            kind = dev.j3pf.rp.data.db.RecordKind.EVENT,
                            epoch = "ep-1",
                            seq = ev.seq,
                            json = RpJson.encodeToString(AgentEvent.serializer(), ev),
                        )
                    },
                keep = 1000,
                paginationRow =
                    dev.j3pf.rp.data.db.ChatRecordEntity(
                        relayId = "r1",
                        agentId = "m1:ev",
                        kind = dev.j3pf.rp.data.db.RecordKind.PAGINATION,
                        epoch = "ep-1",
                        seq = 0L,
                        json = """{"hasMoreOlder":false,"hasEarlierHistory":true,"historyBefore":"off:512:e1"}""",
                    ),
            )
            val stateWithEvents = assertNotNull(repo.loadInitialStateDirect("m1:ev"))
            assertTrue(stateWithEvents.hasMoreOlder)
            assertTrue(stateWithEvents.hasEarlierHistory, "hasEarlierHistory must be preserved when truncated with events")
            assertEquals("off:512:e1", stateWithEvents.historyBefore)

            // Branch 2: roomTruncated with entries only (>200 entries).
            val manyEntries =
                (1..205).map { i ->
                    Entry(
                        eid = "e-$i",
                        kind = EntryKind.USER,
                        at = i.toLong(),
                        msg =
                            buildJsonObject {
                                put("role", "user")
                                put("content", "entry $i")
                            },
                    )
                }
            database.chat().replaceHistory(
                relayId = "r1",
                agentId = "m1:en",
                epoch = "ep-2",
                epochChanged = true,
                entryRows =
                    manyEntries.map { entry ->
                        dev.j3pf.rp.data.db.ChatRecordEntity(
                            relayId = "r1",
                            agentId = "m1:en",
                            kind = dev.j3pf.rp.data.db.RecordKind.ENTRY,
                            epoch = "ep-2",
                            seq = 0L,
                            json = RpJson.encodeToString(Entry.serializer(), entry),
                        )
                    },
                liveFromSeq = 0L,
                eventRows = emptyList(),
                keep = 1000,
                paginationRow =
                    dev.j3pf.rp.data.db.ChatRecordEntity(
                        relayId = "r1",
                        agentId = "m1:en",
                        kind = dev.j3pf.rp.data.db.RecordKind.PAGINATION,
                        epoch = "ep-2",
                        seq = 0L,
                        json = """{"hasMoreOlder":false,"oldestEntryIndex":10,"hasEarlierHistory":true,"historyBefore":"off:999:e2"}""",
                    ),
            )
            val stateWithEntries = assertNotNull(repo.loadInitialStateDirect("m1:en"))
            assertTrue(stateWithEntries.hasMoreOlder)
            assertTrue(stateWithEntries.hasEarlierHistory, "hasEarlierHistory must be preserved when truncated with entries")
            assertEquals("off:999:e2", stateWithEntries.historyBefore)
        }

    @Test
    fun `S-01 and C-10 ChatRepository passes resolved machineId to E2eContentHub and restores draft on rejected outbox ack`() =
        runBlocking {
            val srv = MockWebServer().also { it.start(); server = it }
            val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
            val database = inMemoryDb(ctx).also { db = it }
            val kp = PlatformEcdh.generate()!!
            val machinePubkey = P256.publicPointToSpkiBase64Url(kp.publicPoint)!!
            val machineFingerprint = EndpointIdentity.keyIdOfPubkey(machinePubkey)!!
            val secrets =
                FakeSecretStore(
                    ctx,
                    testSession(srv.url("/").toString()).copy(
                        endpointKind = Session.ENDPOINT_DIRECT,
                        fingerprint = machineFingerprint,
                    ),
                )
            E2eContentHub.install(secrets, machineKeyCache = secrets, machinePinStore = secrets) { secrets.current()?.fingerprint }
            // Register ONLY machine pubkey (NO agentId -> machineId mapping in E2eContent).
            val machinesBody =
                RpJson.encodeToJsonElement(
                    MachinesUpdate.serializer(),
                    MachinesUpdate(
                        upsert =
                            listOf(
                                MachineSummary(
                                    machineId = "mach-custom",
                                    name = "Box",
                                    pubkey = machinePubkey,
                                    caps = listOf("enc1"),
                                ),
                            ),
                    ),
                ).jsonObject
            E2eContentHub.observe(MsgType.MACHINES_UPDATE, machinesBody)

            // Agent ID does NOT contain "mach-custom"; only AgentDao knows machineId = "mach-custom".
            database.agents().upsert(
                listOf(
                    AgentSummary(
                        agentId = "opaque-agent-id",
                        machineId = "mach-custom",
                        machineName = "Box",
                        status = AgentStatus.IDLE,
                    ).toEntity("r1"),
                ),
            )

            val heldStore = InMemoryHeldDraftStore()
            val draftStore = InMemoryDraftStore()
            val bus = MessageBus()
            val conn = RelayConnection(secrets, bus, testClient(), testScope)
            val api = RelayApi(testClient(), secrets)
            val factory = NotificationFactory(ctx, NotificationChannels(ctx), isolatedSettings(testScope), NotificationDeduper(database.dedup()))
            val prompts = PromptsRepository(ctx, database.prompts(), secrets, bus, conn, api, factory, testScope)
            val repo =
                ChatRepository(
                    ctx,
                    database.chat(),
                    database.outbox(),
                    conn,
                    bus,
                    secrets,
                    prompts,
                    api,
                    testScope,
                    database.agents(),
                    heldStore,
                    draftStore,
                )

            // Sending via sendQuickMessage (HTTP fallback since WS isn't connected) must seal using machineId from AgentDao.
            srv.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"disposition":"delivered"}"""))
            val result = repo.sendQuickMessage("opaque-agent-id", "secret payload", heldStore)
            assertIs<dev.j3pf.rp.data.repo.SendResult.Delivered>(result)
            val req = srv.takeRequest(5, TimeUnit.SECONDS)!!
            val sent = RpJson.decodeFromString(UserMessage.serializer(), req.body.readUtf8())
            assertIs<TextOrSealed.Sealed>(sent.text, "Outbound message must be sealed using machineId from AgentDao")

            // C-10: Outbox flush receiving a rejected HTTP UserMessageAck restores held draft into draftStore.
            val rejectedMsg =
                UserMessage(
                    agentId = "opaque-agent-id",
                    clientMsgId = "c-rej-1",
                    text = TextOrSealed.Clear("needs retry"),
                    deviceId = "01DEVICE",
                )
            database.outbox().put(
                dev.j3pf.rp.data.db.OutboxEntity(
                    clientMsgId = "c-rej-1",
                    relayId = "r1",
                    agentId = "opaque-agent-id",
                    json = RpJson.encodeToString(UserMessage.serializer(), rejectedMsg),
                    attempts = 0,
                    createdAt = 1_000L,
                ),
            )
            heldStore.put(
                HeldDraftRecord(
                    relayId = "r1",
                    agentId = "opaque-agent-id",
                    clientMsgId = "c-rej-1",
                    text = "needs retry",
                    baselineUserMsgCount = 0,
                    createdAt = 1_000L,
                    lost = true,
                ),
            )
            srv.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"clientMsgId":"c-rej-1","disposition":"rejected","error":"agent_offline"}"""),
            )
            assertTrue(repo.flushOutbox())
            assertNull(heldStore.get("c-rej-1"))
            assertEquals("needs retry", draftStore.get("r1", "opaque-agent-id")?.text)
            assertTrue(database.outbox().all("r1").isEmpty())
        }

    // ─────────────────────────── W-12: AndroidVoiceInputHost ───────────────────────────

    @Test
    fun `W-12 AndroidVoiceInputHost destroys SpeechRecognizer inside onFinal and onError before invoking callback`() {
        class TrackingEngine : SpeechRecognizerEngine {
            lateinit var events: SpeechRecognitionEvents
            var destroyCount = 0

            override fun start(events: SpeechRecognitionEvents) {
                this.events = events
            }

            override fun stop() = Unit

            override fun destroy() {
                destroyCount++
            }
        }

        val engines = ArrayDeque(listOf(TrackingEngine(), TrackingEngine()))
        val host = AndroidVoiceInputHost(ctx, { true }, SpeechRecognizerEngineFactory { engines.removeFirst() })

        // 1. onFinal destroys engine BEFORE callback runs.
        val e1 = engines.first()
        var destroyedBeforeFinal = false
        host.start(
            object : VoiceListener {
                override fun onPartial(text: String) = Unit

                override fun onFinal(text: String) {
                    destroyedBeforeFinal = (e1.destroyCount == 1)
                }

                override fun onError(code: Int) = Unit
            },
        )
        e1.events.onFinal("hello")
        assertTrue(destroyedBeforeFinal, "Engine must be destroyed before onFinal callback")
        assertEquals(1, e1.destroyCount)

        // 2. onError destroys engine BEFORE callback runs.
        val e2 = engines.first()
        var destroyedBeforeError = false
        host.start(
            object : VoiceListener {
                override fun onPartial(text: String) = Unit

                override fun onFinal(text: String) = Unit

                override fun onError(code: Int) {
                    destroyedBeforeError = (e2.destroyCount == 1)
                }
            },
        )
        e2.events.onError(android.speech.SpeechRecognizer.ERROR_NETWORK)
        assertTrue(destroyedBeforeError, "Engine must be destroyed before onError callback")
        assertEquals(1, e2.destroyCount)
    }

    // ─────────────────────────── W-02: Sensitive clipboard ───────────────────────────

    @Test
    fun `W-02 copySensitive sets EXTRA_IS_SENSITIVE on API 33+`() {
        copySensitive(ctx, "rp host pair ABCD-1234")
        val clip = ctx.getSystemService(ClipboardManager::class.java).primaryClip
        assertNotNull(clip)
        assertEquals("rp host pair ABCD-1234", clip.getItemAt(0).text.toString())
        assertTrue(
            clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true,
            "Pairing command clip must set EXTRA_IS_SENSITIVE on API 33+",
        )
    }

    // ─────────────────────────── C-12: PushRouter CancellationException ───────────────────────────

    @Test
    fun `C-12 PushRouter rethrows CancellationException from fetchMachines instead of swallowing`() =
        runBlocking {
            val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
            val database = inMemoryDb(ctx).also { db = it }
            val secrets = FakeSecretStore(ctx, testSession("https://relay.example"))
            E2eContentHub.install(secrets, machineKeyCache = secrets, machinePinStore = secrets)
            val factory = NotificationFactory(ctx, NotificationChannels(ctx), isolatedSettings(testScope), NotificationDeduper(database.dedup()))
            val router =
                PushRouter(
                    factory = factory,
                    deduper = NotificationDeduper(database.dedup()),
                    pushEnvelopeCrypto = dev.j3pf.rp.data.crypto.CommonPushEnvelopeCrypto,
                    secrets = secrets,
                    settings = isolatedSettings(testScope),
                    promptDao = database.prompts(),
                    fetchMachines = { throw CancellationException("cancelled") },
                )

            val enc =
                buildJsonObject {
                    put("k", "unknownKeyId1234567890")
                    put("n", "AAAAAAAAAAAAAAAA")
                    put("c", "BBBBBBBBBBBBBBBBBBBBBB")
                }
            assertFailsWith<CancellationException> {
                router.handleDirect(PushKind.PROMPT, JsonObject(emptyMap()), pushId = "p1", enc = enc)
            }
            Unit
        }

    // ─────────────────────────── C-15: MediaThumbnailBudgetTracker ───────────────────────────

    @Test
    fun `C-15 MediaThumbnailBudgetTracker keys per agent and enforces byte budget eviction`() {
        assertNotEquals(mediaThumbnailCacheKey("agent-a", "blob-1"), mediaThumbnailCacheKey("agent-b", "blob-1"))

        val tracker = MediaThumbnailBudgetTracker(maxBytes = 100L, maxEntries = 10)
        assertEquals(emptyList(), tracker.record("a:1", 40L))
        assertEquals(emptyList(), tracker.record("a:2", 40L))
        assertEquals(80L, tracker.totalBytes)

        // Adding 40 bytes pushes total to 120 > 100 -> evicts oldest ("a:1").
        val evicted = tracker.record("a:3", 40L)
        assertEquals(listOf("a:1"), evicted)
        assertEquals(80L, tracker.totalBytes)

        // Entry larger than total budget is rejected without evicting valid items.
        assertEquals(emptyList(), tracker.record("a:huge", 200L))
        assertEquals(80L, tracker.totalBytes)

        tracker.clear()
        assertEquals(0L, tracker.totalBytes)
    }

    // ─────────────────────────── S-03: RelayConnection avoid double stop/start ───────────────────────────

    @Test
    fun `S-03 RelayConnection attach does not tear down socket already started for same session identity`() =
        runBlocking {
            val srv = MockWebServer().also { it.start(); server = it }
            val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
            val secrets = FakeSecretStore(ctx, null)
            val bus = MessageBus()
            val foregroundFlow = MutableStateFlow(true)
            val lifecycle =
                object : AppLifecycleMonitor {
                    override val isForeground: StateFlow<Boolean> = foregroundFlow

                    override fun observe(
                        onForeground: () -> Unit,
                        onBackground: () -> Unit,
                    ) = Unit
                }
            val network =
                object : NetworkMonitor {
                    override val isOnline: StateFlow<Boolean> = MutableStateFlow(true)

                    override fun register(observer: NetworkObserver) = Unit

                    override fun unregister() = Unit
                }
            val openedSockets = AtomicInteger(0)
            repeat(2) {
                srv.enqueue(
                    MockResponse().withWebSocketUpgrade(
                        object : WebSocketListener() {
                            override fun onOpen(
                                webSocket: WebSocket,
                                response: Response,
                            ) {
                                openedSockets.incrementAndGet()
                            }
                        },
                    ),
                )
            }

            val conn = RelayConnection(secrets, bus, testClient(), testScope, network, lifecycle)
            conn.attach()

            // Simulate SessionPolicy.pair(): save session and immediately call start().
            val paired = testSession(srv.url("/").toString())
            secrets.save(paired)
            conn.start()

            withTimeout(5_000) {
                while (openedSockets.get() < 1) delay(20)
            }
            // Give the session collector time to settle; it must NOT open a second socket.
            delay(250)
            assertEquals(1, openedSockets.get(), "RelayConnection must not tear down and reopen WS for same session identity")
            conn.stop()
        }

    // ─────────────────────────── S-03: AgentsViewModel double-tap guard ───────────────────────────

    @Test
    fun `S-03 AgentsViewModel guards answerPrompt and sendQuickMessage before biometric authenticate`() =
        runBlocking {
            val srv = MockWebServer().also { it.start(); server = it }
            val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
            val database = inMemoryDb(ctx).also { db = it }
            val secrets = FakeSecretStore(ctx, testSession(srv.url("/").toString()))
            val settings = isolatedSettings(testScope).apply { setRequireUnlock(true) }
            val bus = MessageBus()
            val conn = RelayConnection(secrets, bus, testClient(), testScope)
            val api = RelayApi(testClient(), secrets)
            val channels = NotificationChannels(ctx)
            val factory = NotificationFactory(ctx, channels, settings, NotificationDeduper(database.dedup()))
            val machines = MachinesRepository(database.machines(), secrets, bus, api, channels, testScope)
            val agents = AgentsRepository(database.agents(), secrets, bus, conn, settings, testScope)
            val prompts = PromptsRepository(ctx, database.prompts(), secrets, bus, conn, api, factory, testScope)
            val hosts = HostRepository(conn, bus, testScope)
            val chats = ChatRepository(ctx, database.chat(), database.outbox(), conn, bus, secrets, prompts, api, testScope, database.agents())

            database.agents().upsert(
                listOf(
                    AgentSummary(
                        agentId = "m1:auto",
                        machineId = "M1",
                        machineName = "PC",
                        status = AgentStatus.IDLE,
                        gentleMode = "auto",
                    ).toEntity("r1"),
                ),
            )

            val authCalls = AtomicInteger(0)
            val gateRelease = CompletableDeferred<BiometricAuthResult>()
            val suspendingGate =
                object : BiometricAuthorizer {
                    override suspend fun authenticate(reason: String): BiometricAuthResult {
                        authCalls.incrementAndGet()
                        return gateRelease.await()
                    }
                }

            val vm =
                AgentsViewModel(
                    machines = machines,
                    agents = agents,
                    settings = settings,
                    connection = conn,
                    hostRepo = hosts,
                    promptsRepo = prompts,
                    chats = chats,
                    gate = suspendingGate,
                )
            withTimeout(5_000) {
                vm.state.first { st -> st.allAgents.any { it.agentId == "m1:auto" } }
            }

            // Double-tap answerPrompt while biometric prompt is in-flight.
            val prompt =
                Prompt(
                    promptId = "01DOUBLE",
                    agentId = "m1:auto",
                    kind = PromptKind.CONFIRM,
                    category = PromptCategory.PERMISSION,
                    danger = Danger.HIGH,
                    title = "Confirm?",
                )
            vm.quickAnswerPrompt(prompt, Answer.confirm(true), hasActivity = true, onOpenPrompt = {})
            vm.quickAnswerPrompt(prompt, Answer.confirm(true), hasActivity = true, onOpenPrompt = {})
            assertEquals(1, authCalls.get(), "Second quickAnswerPrompt tap must be ignored while biometric prompt is active")
            assertEquals("01DOUBLE", vm.busyPromptId.value)
            gateRelease.complete(BiometricAuthResult.FAILED)
            delay(50)
            assertNull(vm.busyPromptId.value)

            // Double-tap sendQuickMessage while biometric prompt is in-flight.
            val quickGateRelease = CompletableDeferred<BiometricAuthResult>()
            val quickAuthCalls = AtomicInteger(0)
            val vm2 =
                AgentsViewModel(
                    machines = machines,
                    agents = agents,
                    settings = settings,
                    connection = conn,
                    hostRepo = hosts,
                    promptsRepo = prompts,
                    chats = chats,
                    gate =
                        object : BiometricAuthorizer {
                            override suspend fun authenticate(reason: String): BiometricAuthResult {
                                quickAuthCalls.incrementAndGet()
                                return quickGateRelease.await()
                            }
                        },
                )
            withTimeout(5_000) {
                vm2.state.first { st -> st.allAgents.any { it.agentId == "m1:auto" } }
            }
            var secondDoneResult: Boolean? = null
            vm2.sendQuickMessage("m1:auto", "go", hasActivity = true, onDone = {})
            vm2.sendQuickMessage("m1:auto", "go", hasActivity = true, onDone = { secondDoneResult = it })
            assertEquals(1, quickAuthCalls.get(), "Second sendQuickMessage tap must be ignored while biometric prompt is active")
            assertEquals(false, secondDoneResult)
            assertTrue(vm2.quickSendBusy.value)
            quickGateRelease.complete(BiometricAuthResult.FAILED)
            delay(50)
            assertFalse(vm2.quickSendBusy.value)
        }

    // ─────────────────────────── C-08, W-06, W-16: ChatViewModel ───────────────────────────

    @Test
    fun `C-08, W-06, W-16 ChatViewModel queued send preserves draft, switchGentleSession avoids race, and setDraft debounces`() =
        runBlocking {
            val srv = MockWebServer().also { it.start(); server = it }
            val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
            val database = inMemoryDb(ctx).also { db = it }
            val secrets = FakeSecretStore(ctx, testSession(srv.url("/").toString()))
            val settings = isolatedSettings(testScope)
            val bus = MessageBus()
            val conn = RelayConnection(secrets, bus, testClient(), testScope)
            val api = RelayApi(testClient(), secrets)
            val factory = NotificationFactory(ctx, NotificationChannels(ctx), settings, NotificationDeduper(database.dedup()))
            val agents = AgentsRepository(database.agents(), secrets, bus, conn, settings, testScope)
            val prompts = PromptsRepository(ctx, database.prompts(), secrets, bus, conn, api, factory, testScope)
            val hosts = HostRepository(conn, bus, testScope)
            val attachments = AttachmentsRepository(ctx, api)
            val draftStore = InMemoryDraftStore()
            val heldStore = InMemoryHeldDraftStore()
            val queueStore = InMemoryChatQueueStore()
            val seenStore = InMemoryAgentSeenStore()
            val chats =
                ChatRepository(
                    ctx,
                    database.chat(),
                    database.outbox(),
                    conn,
                    bus,
                    secrets,
                    prompts,
                    api,
                    testScope,
                    database.agents(),
                    heldStore,
                    draftStore,
                )

            database.agents().upsert(
                listOf(
                    AgentSummary(
                        agentId = "m1:chat",
                        machineId = "M1",
                        machineName = "PC",
                        status = AgentStatus.IDLE,
                        online = true,
                    ).toEntity("r1"),
                ),
            )
            queueStore.replace("r1", "m1:chat", listOf("queued follow-up"), 1_000L)

            val vm =
                ChatViewModel(
                    savedStateHandle = SavedStateHandle(mapOf("agentId" to "m1:chat", "readOnly" to false)),
                    chats = chats,
                    agentsRepo = agents,
                    settingsRepo = settings,
                    attachmentsRepo = attachments,
                    hostRepo = hosts,
                    connection = conn,
                    gate =
                        object : BiometricAuthorizer {
                            override suspend fun authenticate(reason: String) = BiometricAuthResult.OK
                        },
                    draftStore = draftStore,
                    heldDraftStore = heldStore,
                    chatQueueStore = queueStore,
                    agentSeenStore = seenStore,
                )
            withTimeout(5_000) {
                vm.state.first { it.agent?.agentId == "m1:chat" && it.queuedMessages == listOf("queued follow-up") }
            }

            // W-16: setDraft updates in-memory immediately, debounces Room writes (~300ms), and coalesces rapid typing.
            vm.draftPersistDebounceMs = 150L
            vm.setDraft("h")
            vm.setDraft("he")
            vm.setDraft("hello draft")
            assertEquals("hello draft", vm.getDraft())
            assertNull(draftStore.get("r1", "m1:chat"), "Debounced write must not hit store synchronously")
            testScheduler.advanceTimeBy(200)
            testScheduler.runCurrent()
            withTimeout(5_000) {
                while (draftStore.get("r1", "m1:chat") == null) delay(10)
            }
            assertEquals("hello draft", draftStore.get("r1", "m1:chat")?.text)

            // C-08: flushNextQueuedIfIdle sends queued follow-up WITHOUT clearing the active composer draft.
            srv.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"disposition":"delivered"}"""))
            vm.flushNextQueuedIfIdle()
            val queuedReq = srv.takeRequest(5, TimeUnit.SECONDS)!!
            val sentMsg = RpJson.decodeFromString(UserMessage.serializer(), queuedReq.body.readUtf8())
            assertEquals("queued follow-up", sentMsg.text.clearText)
            assertEquals("hello draft", vm.getDraft(), "Queued follow-up dispatch must NOT wipe active composer draft")
            assertEquals("hello draft", draftStore.get("r1", "m1:chat")?.text)

            // W-06: switchGentleSession clears switchingSession when RPC fails (not connected -> immediate failure).
            val switchRes = vm.switchGentleSession("sess-2")
            assertTrue(switchRes.isFailure)
            assertFalse(vm.state.value.switchingSession, "Failed switchGentleSession must not stick switchingSession = true")

            // W-16: onCleared flushes pending debounced draft immediately.
            vm.setDraft("unsaved before exit")
            assertEquals("hello draft", draftStore.get("r1", "m1:chat")?.text)
            val store = ViewModelStore()
            ViewModelProvider(
                store,
                object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T = vm as T
                },
            )[ChatViewModel::class.java]
            store.clear()
            delay(100)
            assertEquals("unsaved before exit", draftStore.get("r1", "m1:chat")?.text)
            conn.stop()
        }
}
