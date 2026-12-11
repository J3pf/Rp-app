package dev.j3pf.rp.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import dev.j3pf.rp.FakeSecretStore
import dev.j3pf.rp.data.net.AnswerOutcome
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.net.MessageBus
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.data.net.RelayConnection
import dev.j3pf.rp.data.repo.PromptsRepository
import dev.j3pf.rp.data.repo.SettingsRepository
import dev.j3pf.rp.inMemoryDb
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptAnswerResult
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.PromptOption
import dev.j3pf.rp.push.NotificationChannels
import dev.j3pf.rp.push.NotificationDeduper
import dev.j3pf.rp.push.NotificationFactory
import dev.j3pf.rp.testClient
import dev.j3pf.rp.testSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PromptsRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var testScheduler: TestCoroutineScheduler
    private lateinit var scope: CoroutineScope
    private lateinit var bus: MessageBus
    private lateinit var conn: RelayConnection
    private lateinit var repo: PromptsRepository
    private lateinit var db: dev.j3pf.rp.data.db.RpDatabase
    private val prompt =
        Prompt(
            promptId = "01PROMPT",
            agentId = "m:s",
            kind = PromptKind.SELECT,
            title = "¿Permitir?",
            options = listOf(PromptOption("0", "Permitir"), PromptOption("2", "Denegar")),
        )

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx, Configuration.Builder().build())
        server = MockWebServer().also { it.start() }
        testScheduler = TestCoroutineScheduler()
        scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        bus = MessageBus()
        val secrets = FakeSecretStore(ctx, testSession(server.url("/").toString()))
        val api = RelayApi(testClient(), secrets)
        conn = RelayConnection(secrets, bus, testClient(), scope)
        db = inMemoryDb(ctx)
        val factory = NotificationFactory(ctx, NotificationChannels(ctx), SettingsRepository(ctx), NotificationDeduper(db.dedup()))
        repo = PromptsRepository(ctx, db.prompts(), secrets, bus, conn, api, factory, scope)
        repo.start()
    }

    @After
    fun tearDown() {
        conn.stop()
        scope.cancel()
        runCatching { server.shutdown() }
    }

    private suspend fun publishOpened() {
        bus.publish(Envelope.of(MsgType.PROMPT_OPENED, prompt))
        repo.open.first { it.isNotEmpty() }
    }

    @Test
    fun `prompt abierto llega al bandeja y se cierra con prompt resolved`() {
        runTest(testScheduler) {
            publishOpened()
            assertEquals(
                "01PROMPT",
                repo.open
                    .first()
                    .single()
                    .promptId,
            )
            bus.publish(
                Envelope.of(
                    MsgType.PROMPT_RESOLVED,
                    dev.j3pf.rp.protocol
                        .PromptResolved("01PROMPT", "local"),
                ),
            )
            repo.open.first { it.isEmpty() }
        }
    }

    @Test
    fun `sin websocket responde por HTTP y 409 se trata como ya respondido`() {
        runTest(testScheduler) {
            publishOpened()
            server.enqueue(MockResponse().setResponseCode(409))
            val r = repo.answer("01PROMPT", Answer.option("0"))
            assertEquals(AnswerOutcome.AlreadyResolved, r)
            assertEquals("/v1/prompts/01PROMPT/answer", server.takeRequest().path)
            assertTrue(repo.open.first { it.isEmpty() }.isEmpty()) // se retira de la bandeja
        }
    }

    @Test
    fun `sin red se encola el reintento`() {
        runTest(testScheduler) {
            publishOpened()
            server.shutdown()
            assertEquals(AnswerOutcome.Queued, repo.answer("01PROMPT", Answer.option("0")))
            val infos =
                androidx.work.WorkManager
                    .getInstance(ApplicationProvider.getApplicationContext<Application>())
                    .getWorkInfosForUniqueWork("answer-01PROMPT")
                    .get()
            assertEquals(1, infos.size)
            assertEquals(androidx.work.WorkInfo.State.ENQUEUED, infos.single().state)
        }
    }

    @Test
    fun `con websocket responde por WS`() {
        runTest(testScheduler) {
            server.enqueue(
                MockResponse().withWebSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onMessage(
                            webSocket: WebSocket,
                            text: String,
                        ) {
                            val env = Envelope.parse(text)
                            if (env.t == MsgType.PROMPT_ANSWER) {
                                webSocket.send(
                                    Envelope.of(MsgType.PROMPT_ANSWER_RESULT, PromptAnswerResult(ok = true), re = env.id).encode(),
                                )
                            }
                        }

                        override fun onClosing(
                            webSocket: WebSocket,
                            code: Int,
                            reason: String,
                        ) {
                            webSocket.close(code, reason)
                        }
                    },
                ),
            )
            conn.start()
            conn.state.first { it == ConnState.Connected }
            publishOpened()
            assertEquals(
                AnswerOutcome.Sent,
                withContext(Dispatchers.IO) { repo.answer("01PROMPT", Answer.option("0")) },
            )
            assertEquals(1, server.requestCount) // sólo el upgrade, ninguna petición HTTP
            assertNotNull(repo.get("01PROMPT"))
        }
    }


    /** Verdict rev-3 fix (2), PR-06: APP_WELCOME purges resolved prompts older than 24 h at the
     *  REPOSITORY level (the trigger lives in PromptsRepository.start(), PromptsRepository.kt:118). */
    @Test
    fun `app welcome purges resolved prompts older than 24h and keeps fresh ones`() {
        runTest(testScheduler) {
            // Seeds are RELATIVE to the real clock the repository uses for its 24h purge cutoff.
            val now = System.currentTimeMillis()
            fun promptEntity(id: String, state: String, resolvedAt: Long?) =
                dev.j3pf.rp.data.db.PromptEntity(
                    relayId = "r1",
                    promptId = id,
                    agentId = "m:s",
                    json = "{\"id\":\"$id\"}",
                    state = state,
                    dangerRank = 1,
                    openedAt = now - 3_600_000L,
                    resolvedBy = if (state == "resolved") "user" else null,
                    resolvedAt = resolvedAt,
                )
            db.prompts().upsert(
                listOf(
                    promptEntity("p-open", "open", null),
                    promptEntity("p-fresh-resolved", "resolved", now - 2 * 3_600_000L),
                    promptEntity("p-stale-resolved", "resolved", now - 25 * 3_600_000L),
                ),
            )

            // APP_WELCOME realises the purge trigger (repo listens on the bus): only p-open is open.
            bus.publish(
                Envelope.of(
                    MsgType.APP_WELCOME,
                    dev.j3pf.rp.protocol.AppWelcome(openPrompts = listOf(prompt.copy(promptId = "p-open"))),
                ),
            )

            // The bus re-dispatches asynchronously; poll until the purge effect lands.
            withContext(Dispatchers.IO) {
                val deadline = System.nanoTime() + 10_000_000_000L
                while (System.nanoTime() < deadline) {
                    if (db.prompts().get("r1", "p-stale-resolved") == null) return@withContext
                    runCatching { repo.open.first() } // yields the repo's coroutine
                }
            }

            // A stayed open (in welcome); B kept it resolved timestamps, but after the
            // of the purge trigger exactly the >24h resolved row is GONE:
            assertNull(db.prompts().get("r1", "p-stale-resolved"))
            assertEquals("open", db.prompts().get("r1", "p-open")?.state)
            val fresh = db.prompts().get("r1", "p-fresh-resolved")!!
            assertEquals("resolved", fresh.state)
            assertEquals(now - 2 * 3_600_000L, fresh.resolvedAt)
        }
    }

    @Test
    fun `pinned direct session seals free-text prompt answer over HTTP and refuses when key missing`() {
        runTest(testScheduler) {
            val ctx = ApplicationProvider.getApplicationContext<Application>()
            val machinePair = dev.j3pf.rp.data.crypto.PlatformEcdh.generate()!!
            val machinePubkey = dev.j3pf.rp.data.crypto.P256.publicPointToSpkiBase64Url(machinePair.publicPoint)!!
            val machineKeyId = dev.j3pf.rp.data.crypto.EndpointIdentity.keyIdOfPubkey(machinePubkey)!!

            val directSecrets =
                FakeSecretStore(
                    ctx,
                    testSession(server.url("/").toString()).copy(
                        endpointKind = dev.j3pf.rp.data.secure.Session.ENDPOINT_DIRECT,
                        fingerprint = machineKeyId,
                    ),
                )
            val directRepo =
                PromptsRepository(
                    ctx,
                    db.prompts(),
                    directSecrets,
                    bus,
                    conn,
                    RelayApi(testClient(), directSecrets),
                    NotificationFactory(ctx, NotificationChannels(ctx), SettingsRepository(ctx), NotificationDeduper(db.dedup())),
                    scope,
                    db.agents(),
                )
            directRepo.start()

            try {
                dev.j3pf.rp.data.crypto.E2eContentHub.install(directSecrets, machineKeyCache = directSecrets) {
                    directSecrets.current()?.fingerprint
                }
                bus.publish(Envelope.of(MsgType.PROMPT_OPENED, prompt))
                directRepo.open.first { it.isNotEmpty() }

                // Missing machine key -> fails closed without making HTTP call.
                val refused = directRepo.answer("01PROMPT", Answer.text("secreto"))
                assertTrue(refused is AnswerOutcome.Failed)
                assertEquals(0, server.requestCount)

                // Observe machine pubkey -> seals Answer.text with AAD ("prompt.answer", "01PROMPT").
                dev.j3pf.rp.data.crypto.E2eContentHub.observe(
                    MsgType.AGENTS_UPDATE,
                    dev.j3pf.rp.protocol.RpJson.parseToJsonElement(
                        """{"upsert":[{"agentId":"m:s","machineId":"M1","pubkey":"$machinePubkey"}]}""",
                    ) as kotlinx.serialization.json.JsonObject,
                )
                server.enqueue(MockResponse().setBody("""{"ok":true}"""))
                val sent = directRepo.answer("01PROMPT", Answer.text("aprobar solo staging"))
                assertEquals(AnswerOutcome.Sent, sent)

                val reqBody = server.takeRequest().body.readUtf8()
                val decoded = dev.j3pf.rp.protocol.RpJson.decodeFromString(dev.j3pf.rp.protocol.AnswerPromptRequest.serializer(), reqBody)
                val sealed = decoded.answer.text as? dev.j3pf.rp.protocol.TextOrSealed.Sealed
                assertNotNull(sealed)

                val deviceIdentity = dev.j3pf.rp.data.crypto.loadOrCreateDeviceIdentity(directSecrets)!!
                val shared = dev.j3pf.rp.data.crypto.PlatformEcdh.sharedSecret(machinePair.privateBlob, deviceIdentity.publicPoint)!!
                val machineKey = dev.j3pf.rp.data.crypto.SealedContent.deriveContentKey(machineKeyId, deviceIdentity.keyId, shared)
                assertEquals(
                    "aprobar solo staging",
                    dev.j3pf.rp.data.crypto.SealedContent.open(
                        machineKey,
                        dev.j3pf.rp.data.crypto.SealedContent.Field.Sealed(sealed.keyId, sealed.nonce, sealed.ciphertext),
                        MsgType.PROMPT_ANSWER,
                        "01PROMPT",
                    ),
                )
            } finally {
                dev.j3pf.rp.data.crypto.E2eContentHub.reset()
            }
        }
    }
}
