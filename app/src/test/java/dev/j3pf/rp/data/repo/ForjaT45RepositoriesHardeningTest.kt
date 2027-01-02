package dev.j3pf.rp.data.repo

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import dev.j3pf.rp.FakeSecretStore
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.crypto.EndpointIdentity
import dev.j3pf.rp.data.crypto.P256
import dev.j3pf.rp.data.crypto.PlatformEcdh
import dev.j3pf.rp.data.db.ChatRecordEntity
import dev.j3pf.rp.data.db.InMemoryAgentSeenStore
import dev.j3pf.rp.data.db.InMemoryChatQueueStore
import dev.j3pf.rp.data.db.InMemoryDraftStore
import dev.j3pf.rp.data.db.InMemoryHeldDraftStore
import dev.j3pf.rp.data.db.OutboxEntity
import dev.j3pf.rp.data.db.PromptEntity
import dev.j3pf.rp.data.db.PromptState
import dev.j3pf.rp.data.db.RecordKind
import dev.j3pf.rp.data.db.RoomAgentSeenStore
import dev.j3pf.rp.data.db.RoomChatQueueStore
import dev.j3pf.rp.data.db.RoomDraftStore
import dev.j3pf.rp.data.db.RoomHeldDraftStore
import dev.j3pf.rp.data.net.AnswerOutcome
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.net.MessageBus
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.data.net.RelayConnection
import dev.j3pf.rp.data.ports.CloseOutcome
import dev.j3pf.rp.data.ports.HeldDraftRecord
import dev.j3pf.rp.data.ports.HostResult
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.domain.model.toEntity
import dev.j3pf.rp.inMemoryDb
import dev.j3pf.rp.protocol.AgentEvent
import dev.j3pf.rp.protocol.AgentRef
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.ErrorBody
import dev.j3pf.rp.protocol.ErrorCodes
import dev.j3pf.rp.protocol.MachineSummary
import dev.j3pf.rp.protocol.MachinesUpdate
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.protocol.TextOrSealed
import dev.j3pf.rp.protocol.UserMessage
import dev.j3pf.rp.protocol.UserMessageAck
import dev.j3pf.rp.push.NotificationChannels
import dev.j3pf.rp.push.NotificationDeduper
import dev.j3pf.rp.push.NotificationFactory
import dev.j3pf.rp.testClient
import dev.j3pf.rp.testSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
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
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ForjaT45RepositoriesHardeningTest {
    private lateinit var ctx: Application
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private lateinit var db: dev.j3pf.rp.data.db.RpDatabase
    private lateinit var settingsFile: File

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx, Configuration.Builder().build())
        server = MockWebServer().also { it.start() }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        db = inMemoryDb(ctx)
        settingsFile = File.createTempFile("forja-t45-settings", ".preferences_pb")
        E2eContentHub.reset()
    }

    @After
    fun tearDown() {
        E2eContentHub.reset()
        scope.cancel()
        runBlocking { withTimeout(10_000) { scope.coroutineContext[Job]?.join() } }
        db.close()
        runCatching { server.shutdown() }
        settingsFile.delete()
    }

    private fun newSettings(): SettingsRepository =
        SettingsRepository(PreferenceDataStoreFactory.create(scope = scope, produceFile = { settingsFile }))

    @Test
    fun `unconditional clear wipes Room tables even when secrets current is null and discards buffered chat events`() =
        runBlocking {
            val secrets = FakeSecretStore(ctx, testSession(server.url("/").toString(), relayId = "r1"))
            val bus = MessageBus()
            val api = RelayApi(testClient(), secrets)
            val conn = RelayConnection(secrets, bus, testClient(), scope)
            val settings = newSettings()
            val channels = NotificationChannels(ctx)
            val factory = NotificationFactory(ctx, channels, settings, NotificationDeduper(db.dedup()))

            val machinesRepo = MachinesRepository(db.machines(), secrets, bus, api, channels, scope)
            val agentsRepo = AgentsRepository(db.agents(), secrets, bus, conn, settings, scope)
            val promptsRepo = PromptsRepository(ctx, db.prompts(), secrets, bus, conn, api, factory, scope, db.agents())
            val chatRepo = ChatRepository(ctx, db.chat(), db.outbox(), conn, bus, secrets, promptsRepo, api, scope, db.agents())

            // Seed rows across multiple relayIds
            db.machines().upsert(listOf(MachineSummary("m1", "PC").toEntity("r1"), MachineSummary("m2", "PC2").toEntity("r2")))
            db.agents().upsert(listOf(AgentSummary("m1:a1", "m1").toEntity("r1"), AgentSummary("m2:a2", "m2").toEntity("r2")))
            db.prompts().upsert(
                listOf(
                    Prompt("p1", "m1:a1", PromptKind.CONFIRM, "OK?").toEntity("r1", 100L),
                    Prompt("p2", "m2:a2", PromptKind.CONFIRM, "OK2?").toEntity("r2", 100L),
                ),
            )
            db.chat().insert(
                listOf(
                    ChatRecordEntity(relayId = "r1", agentId = "m1:a1", kind = RecordKind.EVENT, epoch = "e1", seq = 1, json = "{}"),
                    ChatRecordEntity(relayId = "r2", agentId = "m2:a2", kind = RecordKind.EVENT, epoch = "e1", seq = 1, json = "{}"),
                ),
            )
            // Buffer a non-immediate chat event (schedules delayed flushJob)
            chatRepo.persistEventDirect(
                "m1:a1",
                AgentEvent(
                    agentId = "m1:a1",
                    seq = 2,
                    ts = 200L,
                    e = buildJsonObject { put("type", JsonPrimitive("message_update")) },
                ),
            )

            // Clear session BEFORE calling repo.clear()
            secrets.clear()
            assertNull(secrets.current())

            machinesRepo.clear()
            agentsRepo.clear()
            promptsRepo.clear()
            chatRepo.clear()

            // Wait past EVENT_FLUSH_DELAY_MS to verify pendingEvents were discarded and flushJob was cancelled
            delay(ChatRepository.EVENT_FLUSH_DELAY_MS + 150L)

            assertTrue(db.machines().all("r1").isEmpty())
            assertTrue(db.machines().all("r2").isEmpty())
            assertNull(db.agents().get("r1", "m1:a1"))
            assertNull(db.agents().get("r2", "m2:a2"))
            assertNull(db.prompts().get("r1", "p1"))
            assertNull(db.prompts().get("r2", "p2"))
            assertEquals(0, db.chat().count("r1", "m1:a1"))
            assertEquals(0, db.chat().count("r2", "m2:a2"))
            conn.stop()
        }

    @Test
    fun `MachinesRepository refresh uses syncWelcome to remove revoked machines`() =
        runBlocking {
            val secrets = FakeSecretStore(ctx, testSession(server.url("/").toString(), relayId = "r1"))
            val bus = MessageBus()
            val api = RelayApi(testClient(), secrets)
            val channels = NotificationChannels(ctx)
            val repo = MachinesRepository(db.machines(), secrets, bus, api, channels, scope)

            db.machines().upsert(
                listOf(
                    MachineSummary("m-keep", "Keep").toEntity("r1"),
                    MachineSummary("m-revoked", "Revoked").toEntity("r1"),
                ),
            )

            server.enqueue(
                MockResponse().setBody(
                    """{"machines":[{"machineId":"m-keep","name":"Keep Updated","online":true}]}""",
                ),
            )
            repo.refresh()

            val remaining = db.machines().all("r1")
            assertEquals(listOf("m-keep"), remaining.map { it.machineId })
            assertEquals("Keep Updated", remaining.single().name)
        }

    @Test
    fun `PromptsRepository ignores corrupt PromptEntity rows via toModelOrNull and fails fast on 4xx WS errors`() =
        runBlocking {
            val secrets = FakeSecretStore(ctx, testSession(server.url("/").toString(), relayId = "r1"))
            val bus = MessageBus()
            val api = RelayApi(testClient(), secrets)
            val conn = RelayConnection(secrets, bus, testClient(), scope)
            val settings = newSettings()
            val factory = NotificationFactory(ctx, NotificationChannels(ctx), settings, NotificationDeduper(db.dedup()))
            val repo = PromptsRepository(ctx, db.prompts(), secrets, bus, conn, api, factory, scope, db.agents())

            // Insert one valid and one corrupted prompt row directly into Room
            val validPrompt = Prompt("p-valid", "m1:a1", PromptKind.CONFIRM, "Valid?")
            db.prompts().upsert(
                listOf(
                    validPrompt.toEntity("r1", 100L),
                    PromptEntity(
                        relayId = "r1",
                        promptId = "p-corrupt",
                        agentId = "m1:a1",
                        state = PromptState.OPEN,
                        dangerRank = 1,
                        openedAt = 101L,
                        json = "{not-valid-prompt-json",
                    ),
                ),
            )

            assertEquals(listOf("p-valid"), repo.open.first().map { it.promptId })
            assertEquals(listOf("p-valid"), repo.openFor("m1:a1").first().map { it.promptId })
            assertNull(repo.observe("p-corrupt").first())
            assertNull(repo.get("p-corrupt"))

            // Permanent 4xx WS error must fail fast without falling back to HTTP POST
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
                                    Envelope
                                        .of(
                                            MsgType.ERROR,
                                            ErrorBody(code = ErrorCodes.BAD_REQUEST, message = "Invalid answer payload"),
                                            re = env.id,
                                        ).encode(),
                                )
                            }
                        }
                    },
                ),
            )
            conn.start()
            withTimeout(5_000) { conn.state.first { it == ConnState.Connected } }

            val initialRequestCount = server.requestCount
            val outcome = repo.answer("p-valid", Answer.confirm(true))
            assertIs<AnswerOutcome.Failed>(outcome)
            assertEquals("Invalid answer payload", outcome.message)
            assertEquals(initialRequestCount, server.requestCount, "Permanent 4xx WS error must not issue a redundant HTTP POST")
            conn.stop()
        }

    @Test
    fun `Direct mode without fingerprint still enforces requiresEncryption in PromptsRepository and ChatRepository`() =
        runBlocking {
            val directSession =
                Session(
                    relayId = "r1",
                    relayUrl = server.url("/").toString().trimEnd('/'),
                    relayName = "Direct",
                    deviceId = "d1",
                    deviceToken = "tok",
                    pushKey = "pk",
                    endpointKind = Session.ENDPOINT_DIRECT,
                    fingerprint = null,
                )
            val secrets = FakeSecretStore(ctx, directSession)
            E2eContentHub.install(store = secrets, machineKeyCache = secrets, machinePinStore = secrets) { null }
            val bus = MessageBus()
            val api = RelayApi(testClient(), secrets)
            val conn = RelayConnection(secrets, bus, testClient(), scope)
            val settings = newSettings()
            val factory = NotificationFactory(ctx, NotificationChannels(ctx), settings, NotificationDeduper(db.dedup()))
            val promptsRepo = PromptsRepository(ctx, db.prompts(), secrets, bus, conn, api, factory, scope, db.agents())
            val chatRepo = ChatRepository(ctx, db.chat(), db.outbox(), conn, bus, secrets, promptsRepo, api, scope, db.agents())

            db.agents().upsert(listOf(AgentSummary("m1:a1", "m1").toEntity("r1")))
            db.prompts().upsert(listOf(Prompt("p1", "m1:a1", PromptKind.INPUT, "Secret?").toEntity("r1", 100L)))

            val promptOutcome = promptsRepo.answer("p1", Answer.text("sensitive"))
            assertIs<AnswerOutcome.Failed>(promptOutcome)

            val chatOutcome = chatRepo.sendQuickMessage("m1:a1", "sensitive message")
            assertIs<SendResult.Failed>(chatOutcome)
            assertEquals(0, server.requestCount, "Fail-closed E2E must refuse plaintext before touching network")
            conn.stop()
        }

    @Test
    fun `ChatRepository does not overwrite lastSeenAt, uses targeted outbox queries, caches machineId on retry, and bounds agentMachineIds`() =
        runBlocking {
            val machinePair = assertNotNull(PlatformEcdh.generate())
            val machinePub = assertNotNull(P256.publicPointToSpkiBase64Url(machinePair.publicPoint))
            val machineFp = assertNotNull(EndpointIdentity.keyIdOfPubkey(machinePub))
            val directSession =
                testSession(server.url("/").toString(), relayId = "r1").copy(
                    endpointKind = Session.ENDPOINT_DIRECT,
                    fingerprint = machineFp,
                )
            val secrets = FakeSecretStore(ctx, directSession)
            E2eContentHub.install(store = secrets, machineKeyCache = secrets, machinePinStore = secrets) { machineFp }
            E2eContentHub.observe(
                MsgType.MACHINES_UPDATE,
                RpJson.encodeToJsonElement(
                    MachinesUpdate.serializer(),
                    MachinesUpdate(upsert = listOf(MachineSummary("m1", "PC", pubkey = machinePub))),
                ).jsonObject,
            )

            val bus = MessageBus()
            val api = RelayApi(testClient(), secrets)
            val conn = RelayConnection(secrets, bus, testClient(), scope)
            val settings = newSettings()
            val factory = NotificationFactory(ctx, NotificationChannels(ctx), settings, NotificationDeduper(db.dedup()))
            val promptsRepo = PromptsRepository(ctx, db.prompts(), secrets, bus, conn, api, factory, scope, db.agents())
            val chatRepo = ChatRepository(ctx, db.chat(), db.outbox(), conn, bus, secrets, promptsRepo, api, scope, db.agents())

            val serverHeartbeat = 1_700_000_000_000L
            db.agents().upsert(listOf(AgentSummary("m1:a1", "m1", lastSeenAt = serverHeartbeat).toEntity("r1")))

            val receivedMsgs = LinkedBlockingQueue<UserMessage>()
            server.enqueue(
                MockResponse().withWebSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onMessage(
                            webSocket: WebSocket,
                            text: String,
                        ) {
                            val env = Envelope.parse(text)
                            if (env.t == MsgType.USER_MESSAGE) {
                                val msg = env.body<UserMessage>()
                                receivedMsgs.put(msg)
                                webSocket.send(
                                    Envelope
                                        .of(
                                            MsgType.USER_MESSAGE_ACK,
                                            UserMessageAck(clientMsgId = msg.clientMsgId, disposition = "delivered"),
                                            re = env.id,
                                        ).encode(),
                                )
                            }
                        }
                    },
                ),
            )
            conn.start()
            withTimeout(5_000) { conn.state.first { it == ConnState.Connected } }

            // First verify targeted outbox query helper scopes by agentId
            val outboxMsg = UserMessage(agentId = "m1:a1", clientMsgId = "01OUTBOX", text = TextOrSealed.Clear("pending"))
            db.outbox().put(
                OutboxEntity(
                    clientMsgId = "01OUTBOX",
                    relayId = "r1",
                    agentId = "m1:a1",
                    json = RpJson.encodeToString(UserMessage.serializer(), outboxMsg),
                    attempts = 1,
                    createdAt = 100L,
                ),
            )
            db.outbox().put(
                OutboxEntity(
                    clientMsgId = "01OTHER",
                    relayId = "r1",
                    agentId = "m1:other",
                    json = RpJson.encodeToString(UserMessage.serializer(), outboxMsg.copy(agentId = "m1:other", clientMsgId = "01OTHER")),
                    attempts = 0,
                    createdAt = 101L,
                ),
            )
            assertEquals(setOf("01OUTBOX"), chatRepo.pendingOutboxClientMsgIds("m1:a1"))

            // Open session, send a message that fails (creating a local failed item not in outbox),
            // clear agentMachineIds cache, then retry -> retry() MUST call cacheAgentMachineId(agentId)
            // before core.retry(clientMsgId) so sealing succeeds with machineId.
            val session = chatRepo.open("m1:a1")
            // Inject a local failed message by sending while E2E cannot seal? Better: send a valid message,
            // have server accept after retry by first seeding a failed local message via rejected ack or
            // simply testing retry of an outbox item populates cachedAgentMachineId AND testing send!
            chatRepo.forgetAgentMachineId("m1:a1")
            assertNull(chatRepo.cachedAgentMachineId("m1:a1"))
            val retryResult = session.retry("01OUTBOX")
            assertIs<SendResult.Delivered>(retryResult)
            assertEquals("m1", chatRepo.cachedAgentMachineId("m1:a1"), "retry() must call cacheAgentMachineId(agentId) before core.retry()")
            assertNotNull(receivedMsgs.poll(3, TimeUnit.SECONDS))

            // Sending a fresh message seals with the cached machineId and does NOT overwrite lastSeenAt!
            val sendResult = session.send("hi sealed")
            assertIs<SendResult.Delivered>(sendResult)
            val sentWire = receivedMsgs.poll(3, TimeUnit.SECONDS)
            assertNotNull(sentWire)
            assertIs<TextOrSealed.Sealed>(sentWire.text)
            assertEquals(serverHeartbeat, db.agents().get("r1", "m1:a1")?.lastSeenAt)

            // Releasing the agent prunes its cached machineId
            chatRepo.release("m1:a1")
            assertNull(chatRepo.cachedAgentMachineId("m1:a1"))
            conn.stop()
        }

    @Test
    fun `AgentsRepository cleans up per-agent orphans on close, forget, and purge`() =
        runBlocking {
            val secrets = FakeSecretStore(ctx, testSession(server.url("/").toString(), relayId = "r1"))
            val bus = MessageBus()
            val conn = RelayConnection(secrets, bus, testClient(), scope)
            val settings = newSettings()
            val draftStore = RoomDraftStore(db.agentDrafts())
            val heldDraftStore = RoomHeldDraftStore(db.heldDrafts())
            val agentSeenStore = RoomAgentSeenStore(db.agentSeen())
            val chatQueueStore = RoomChatQueueStore(db.agentQueuedMessages())

            val repo =
                AgentsRepository(
                    dao = db.agents(),
                    secrets = secrets,
                    bus = bus,
                    connection = conn,
                    settings = settings,
                    scope = scope,
                    chatDao = db.chat(),
                    draftStore = draftStore,
                    heldDraftStore = heldDraftStore,
                    agentSeenStore = agentSeenStore,
                    chatQueueStore = chatQueueStore,
                )

            suspend fun seedAgent(id: String) {
                db.agents().upsert(listOf(AgentSummary(id, "m1").toEntity("r1")))
                draftStore.put("r1", id, "draft-$id", 10L)
                heldDraftStore.put(HeldDraftRecord("r1", id, "msg-$id", "held-$id", 0, 10L))
                agentSeenStore.markSeen("r1", id, 5L, 5L, 10L)
                chatQueueStore.replace("r1", id, listOf("q-$id"), 10L)
                db.chat().insert(listOf(ChatRecordEntity(relayId = "r1", agentId = id, kind = RecordKind.EVENT, epoch = "e1", seq = 1, json = "{}")))
            }

            suspend fun assertCleaned(id: String) {
                assertNull(draftStore.get("r1", id), "draft for $id must be deleted")
                assertTrue(heldDraftStore.list("r1", id).isEmpty(), "heldDrafts for $id must be cleared")
                assertNull(agentSeenStore.get("r1", id), "agentSeen for $id must be deleted")
                assertTrue(chatQueueStore.list("r1", id).isEmpty(), "chatQueue for $id must be cleared")
                assertEquals(0, db.chat().count("r1", id), "chat records for $id must be cleared")
            }

            seedAgent("m1:close")
            seedAgent("m1:forget")
            seedAgent("m1:purge")
            seedAgent("m1:keep")

            server.enqueue(
                MockResponse().withWebSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onMessage(
                            webSocket: WebSocket,
                            text: String,
                        ) {
                            val env = Envelope.parse(text)
                            if (env.t in setOf(MsgType.AGENT_CLOSE, MsgType.AGENT_FORGET, MsgType.AGENT_PURGE)) {
                                webSocket.send(Envelope(t = "ack", re = env.id).encode())
                            }
                        }
                    },
                ),
            )
            conn.start()
            withTimeout(5_000) { conn.state.first { it == ConnState.Connected } }

            assertEquals(CloseOutcome.Closed, repo.close("m1:close"))
            assertCleaned("m1:close")

            assertTrue(repo.forget("m1:forget"))
            assertCleaned("m1:forget")

            assertTrue(repo.purge("m1:purge"))
            assertCleaned("m1:purge")

            // Unrelated agent remains intact
            assertNotNull(draftStore.get("r1", "m1:keep"))
            assertEquals(1, heldDraftStore.list("r1", "m1:keep").size)
            assertNotNull(agentSeenStore.get("r1", "m1:keep"))
            assertEquals(listOf("q-m1:keep"), chatQueueStore.list("r1", "m1:keep"))
            assertEquals(1, db.chat().count("r1", "m1:keep"))
            conn.stop()
        }

    @Test
    fun `HostRepository resumeAgent rejects blank cwd without sending HOST_SPAWN`() =
        runBlocking {
            val secrets = FakeSecretStore(ctx, testSession(server.url("/").toString(), relayId = "r1"))
            val bus = MessageBus()
            val conn = RelayConnection(secrets, bus, testClient(), scope)
            val hostRepo = HostRepository(conn, bus, scope)

            val received = LinkedBlockingQueue<Envelope>()
            server.enqueue(
                MockResponse().withWebSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onMessage(
                            webSocket: WebSocket,
                            text: String,
                        ) {
                            val env = Envelope.parse(text)
                            if (env.t == MsgType.HOST_SPAWN) received.put(env)
                        }
                    },
                ),
            )
            conn.start()
            withTimeout(5_000) { conn.state.first { it == ConnState.Connected } }

            val resNull = hostRepo.resumeAgent(AgentSummary(agentId = "m1:s1", machineId = "m1", cwd = null))
            val resBlank = hostRepo.resumeAgent(AgentSummary(agentId = "m1:s2", machineId = "m1", cwd = "   "))
            assertIs<HostResult.Failed>(resNull)
            assertIs<HostResult.Failed>(resBlank)
            assertNull(received.poll(200, TimeUnit.MILLISECONDS), "Blank cwd must not send HOST_SPAWN")
            conn.stop()
        }
}
