package dev.j3pf.rp.data.repo

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.j3pf.rp.FakeSecretStore
import dev.j3pf.rp.chat.UserMsg
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.net.MessageBus
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.data.net.RelayConnection
import dev.j3pf.rp.domain.model.toEntity
import dev.j3pf.rp.inMemoryDb
import dev.j3pf.rp.protocol.AgentHistory
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.TextOrSealed
import dev.j3pf.rp.protocol.UserMessageAck
import dev.j3pf.rp.testClient
import dev.j3pf.rp.testSession
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withTimeout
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatRepositoryTest {
    @get:org.junit.Rule
    val testWatchdog =
        dev.j3pf.rp.WatchdogTimeout
            .seconds(90)

    private lateinit var server: MockWebServer
    private lateinit var testScheduler: TestCoroutineScheduler
    private lateinit var repoScope: CoroutineScope
    private lateinit var ioScope: CoroutineScope
    private lateinit var connection: RelayConnection
    private lateinit var bus: MessageBus
    private lateinit var repository: ChatRepository
    private lateinit var db: dev.j3pf.rp.data.db.RpDatabase

    private val sockets = LinkedBlockingQueue<WebSocket>()
    private val outgoing = LinkedBlockingQueue<String>()
    private val receivedClientMsgIds = mutableListOf<String>()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        testScheduler = TestCoroutineScheduler()
        val testDispatcher = UnconfinedTestDispatcher(testScheduler)
        repoScope = CoroutineScope(SupervisorJob() + testDispatcher)
        val context = ApplicationProvider.getApplicationContext<Application>()
        val secrets = FakeSecretStore(context, testSession(server.url("/").toString()))
        bus = MessageBus()
        connection = RelayConnection(secrets, bus, testClient(), repoScope)
        db = inMemoryDb(context)
        val settingsRepo = SettingsRepository(context)
        val factory =
            dev.j3pf.rp.push
                .NotificationFactory(
                    context,
                    dev.j3pf.rp.push
                        .NotificationChannels(context),
                    settingsRepo,
                    dev.j3pf.rp.push
                        .NotificationDeduper(db.dedup()),
                )
        val promptsRepo =
            PromptsRepository(
                context,
                db.prompts(),
                secrets,
                bus,
                connection,
                RelayApi(testClient(), secrets),
                factory,
                repoScope,
            )
        repository =
            ChatRepository(
                context = context,
                chatDao = db.chat(),
                outboxDao = db.outbox(),
                connection = connection,
                bus = bus,
                secrets = secrets,
                prompts = promptsRepo,
                api = RelayApi(testClient(), secrets),
                scope = repoScope,
                agentDao = db.agents(),
            )
    }

    @After
    fun tearDown() {
        connection.stop()
        sockets.forEach { runCatching { it.close(1000, "done") } }
        repoScope.cancel()
        runBlocking { withTimeout(5_000) { repoScope.coroutineContext[kotlinx.coroutines.Job]?.join() } }
        if (::db.isInitialized) db.close()
        server.shutdown()
    }

    private fun acceptSocket(sendHistory: Boolean = true) {
        server.enqueue(
            MockResponse().withWebSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(
                        webSocket: WebSocket,
                        response: okhttp3.Response,
                    ) {
                        sockets.add(webSocket)
                        webSocket.send(
                            Envelope
                                .of(
                                    MsgType.APP_WELCOME,
                                    dev.j3pf.rp.protocol
                                        .AppWelcome(),
                                ).encode(),
                        )
                    }

                    override fun onMessage(
                        webSocket: WebSocket,
                        text: String,
                    ) {
                        outgoing.add(text)
                        val env = runCatching { Envelope.parse(text) }.getOrNull()
                        if (env?.t == MsgType.AGENT_SUBSCRIBE) {
                            webSocket.send(Envelope(t = "ok", re = env.id).encode())
                            if (sendHistory) {
                                val msgJson =
                                    kotlinx.serialization.json.JsonObject(
                                        mapOf(
                                            "content" to
                                                kotlinx.serialization.json.JsonArray(
                                                    listOf(
                                                        kotlinx.serialization.json.JsonObject(
                                                            mapOf(
                                                                "type" to kotlinx.serialization.json.JsonPrimitive("text"),
                                                                "text" to kotlinx.serialization.json.JsonPrimitive("hello"),
                                                            ),
                                                        ),
                                                    ),
                                                ),
                                        ),
                                    )
                                val history =
                                    AgentHistory(
                                        agentId = "test-agent",
                                        epoch = "E1",
                                        entries =
                                            listOf(
                                                dev.j3pf.rp.protocol
                                                    .Entry(eid = "1", kind = dev.j3pf.rp.protocol.EntryKind.USER, msg = msgJson),
                                            ),
                                    )
                                webSocket.send(Envelope.of(MsgType.AGENT_HISTORY, history).encode())
                            }
                        } else if (env?.t == MsgType.USER_MESSAGE) {
                            val userMsg = runCatching { env.body<dev.j3pf.rp.protocol.UserMessage>() }.getOrNull()
                            userMsg?.clientMsgId?.let { receivedClientMsgIds.add(it) }
                            val ack =
                                UserMessageAck(
                                    clientMsgId = userMsg?.clientMsgId ?: "unknown",
                                    disposition = "rejected",
                                    error = "agent_blocked",
                                )
                            webSocket.send(
                                Envelope
                                    .of(
                                        MsgType.USER_MESSAGE_ACK,
                                        ack,
                                        re = env.id,
                                    ).encode(),
                            )
                        }
                    }
                },
            ),
        )
    }

    private suspend fun connect() {
        connection.start()
        withTimeout(5_000) { connection.state.first { it == ConnState.Connected } }
    }

    @Test
    fun `resync cancels previous timeout timer so stale timer cannot clear syncing during newer resync`() =
        runBlocking {
            acceptSocket(sendHistory = false)
            connect()

            val session = repository.open("test-agent")

            // Wait for session.start()'s async loadPersisted() + initial auto-subscribe to fire
            // before exercising explicit resyncs, so a slow Room IO load cannot emit a late subscribe()
            // that resets the 6s timeout timer mid-test.
            withTimeout(5_000) {
                while (true) {
                    val frame = outgoing.poll(20, TimeUnit.MILLISECONDS)
                    if (frame != null && Envelope.parseOrNull(frame)?.t == MsgType.AGENT_SUBSCRIBE) {
                        break
                    }
                }
            }

            // First explicit subscribe establishes a deterministic generation and 6s timeout timer.
            session.subscribe()
            testScheduler.runCurrent()
            assertTrue(session.syncing.value)

            // Advance 4 seconds in virtual time (less than 6s timeout)
            testScheduler.advanceTimeBy(4_000)
            testScheduler.runCurrent()
            assertTrue(session.syncing.value, "Syncing should still be true at 4s")

            // Re-subscribe (newer resync) cancels previous 6s timer and starts fresh 6s timer
            session.subscribe()
            testScheduler.runCurrent()
            assertTrue(session.syncing.value, "Syncing remains true on new subscribe")

            // Advance 3 more seconds in virtual time (total 7s from first, 3s from second)
            testScheduler.advanceTimeBy(3_000)
            testScheduler.runCurrent()
            // If stale timer wasn't cancelled, it would have fired at 6s and cleared syncing!
            assertTrue(session.syncing.value, "Stale timer must NOT have cleared syncing at 7s total")

            // Advance another 3.5 seconds (6.5s from second subscribe)
            testScheduler.advanceTimeBy(3_500)
            testScheduler.runCurrent()
            assertFalse(session.syncing.value, "New timer expires after its full 6s duration")
        }

    @Test
    fun `agent history clears syncing immediately and cancels timeout timer`() =
        runBlocking {
            acceptSocket()
            connect()

            val session = repository.open("test-agent")

            // Await syncing becoming false when history arrives
            withTimeout(5_000) {
                session.syncing.first { !it }
            }
            assertFalse(session.syncing.value, "Syncing should be false once history arrives")
        }

    @Test
    fun `user message ack updates state to rejected failed and removeLocal cleans it up`() =
        runBlocking {
            acceptSocket()
            connect()

            val session = repository.open("test-agent")
            withTimeout(5_000) { session.syncing.first { !it } }

            val result = session.send("Hello world")
            assertTrue(result is SendResult.Failed, "Rejected ack should produce SendResult.Failed")

            val failedItem =
                session
                    .state
                    .value
                    .items
                    .filterIsInstance<UserMsg>()
                    .firstOrNull { it.key.startsWith("local:") }
            assertTrue(failedItem != null, "Failed optimistic bubble should be present in state")
            assertTrue(failedItem.failed, "Optimistic bubble must be marked as failed")

            val cId = failedItem.clientMsgId ?: failedItem.key.removePrefix("local:")
            session.removeLocal(cId)

            val hasItem =
                session
                    .state
                    .value
                    .items
                    .any { it is UserMsg && (it.clientMsgId == cId || it.key == "local:$cId") }
            assertFalse(hasItem, "removeLocal must remove the failed item from state")
        }

    @Test
    fun `retry re-sends with identical clientMsgId preserving idempotency`() =
        runBlocking {
            acceptSocket()
            connect()

            val session = repository.open("test-agent")
            withTimeout(5_000) { session.syncing.first { !it } }

            session.send("Message to retry")
            assertEquals(1, receivedClientMsgIds.size)
            val originalId = receivedClientMsgIds[0]

            // Now call retry with that same clientMsgId
            session.retry(originalId)
            assertEquals(2, receivedClientMsgIds.size)
            assertEquals(originalId, receivedClientMsgIds[1], "Retry MUST send the exact same clientMsgId")
        }


    /** Verdict rev-3 fix (2), CH-09: the Worker contract `flushOutbox(): true when nothing pending`. */
    @Test
    fun `flushOutbox returns true when the outbox is empty`() =
        runBlocking {
            assertTrue(repository.flushOutbox())
        }

    /** CH-09b: a transient failure (HTTP 5xx) keeps the retry key pending -> flushOutbox false. */
    @Test
    fun `flushOutbox returns false when the delivery fails`() =
        runBlocking {
            // flushOutbox uses the HTTP path (ChatDeliveryPolicy.flushOutbox, ChatDeliveryPolicy.kt:221-253);
            // a 5xx keeps the item and reports pending work. No websocket is needed.
            server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(500))

            val message =
                dev.j3pf.rp.protocol.UserMessage(
                    agentId = "test-agent",
                    clientMsgId = "01FLUSHFAIL",
                    text = TextOrSealed.Clear("se cae"),
                )
            db.outbox().put(
                dev.j3pf.rp.data.db.OutboxEntity(
                    clientMsgId = message.clientMsgId,
                    relayId = "r1",
                    agentId = message.agentId,
                    json = dev.j3pf.rp.protocol.RpJson
                        .encodeToString(dev.j3pf.rp.protocol.UserMessage.serializer(), message),
                    attempts = 0,
                    createdAt = System.currentTimeMillis(),
                ),
            )

            assertFalse(repository.flushOutbox())
            assertEquals(1, server.requestCount)
            // The retry key stays available (outbox item not silently dropped):
            assertTrue(db.outbox().all("r1").any { it.clientMsgId == "01FLUSHFAIL" })
        }

    @Test
    fun `repeated agent history resync does not duplicate Room event rows`() =
        runBlocking {
            acceptSocket(sendHistory = false)
            connect()

            val agentId = "dup-agent"
            val session = repository.open(agentId)
            withTimeout(5_000) {
                while (true) {
                    val sent = outgoing.poll(50, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                    if (runCatching { Envelope.parse(sent).t }.getOrNull() == MsgType.AGENT_SUBSCRIBE) break
                }
            }
            val msgJson =
                kotlinx.serialization.json.JsonObject(
                    mapOf(
                        "content" to
                            kotlinx.serialization.json.JsonArray(
                                listOf(
                                    kotlinx.serialization.json.JsonObject(
                                        mapOf(
                                            "type" to kotlinx.serialization.json.JsonPrimitive("text"),
                                            "text" to kotlinx.serialization.json.JsonPrimitive("hi"),
                                        ),
                                    ),
                                ),
                            ),
                    ),
                )
            val liveEvent =
                dev.j3pf.rp.protocol.AgentEvent(
                    agentId = agentId,
                    epoch = "E1",
                    seq = 10L,
                    e =
                        kotlinx.serialization.json.JsonObject(
                            mapOf(
                                "type" to kotlinx.serialization.json.JsonPrimitive("message_end"),
                                "message" to
                                    kotlinx.serialization.json.JsonObject(
                                        mapOf(
                                            "role" to kotlinx.serialization.json.JsonPrimitive("assistant"),
                                            "content" to
                                                kotlinx.serialization.json.JsonArray(
                                                    listOf(
                                                        kotlinx.serialization.json.JsonObject(
                                                            mapOf(
                                                                "type" to kotlinx.serialization.json.JsonPrimitive("text"),
                                                                "text" to kotlinx.serialization.json.JsonPrimitive("reply"),
                                                            ),
                                                        ),
                                                    ),
                                                ),
                                        ),
                                    ),
                            ),
                        ),
                )
            val history =
                AgentHistory(
                    agentId = agentId,
                    epoch = "E1",
                    entries =
                        listOf(
                            dev.j3pf.rp.protocol.Entry(eid = "1", kind = dev.j3pf.rp.protocol.EntryKind.USER, msg = msgJson),
                        ),
                    events = listOf(liveEvent),
                    liveFromSeq = 10L,
                )

            bus.publish(Envelope.of(MsgType.AGENT_HISTORY, history))
            withTimeout(5_000) { session.syncing.first { !it } }
            withTimeout(5_000) {
                while (db.chat().records("r1", agentId).isEmpty()) kotlinx.coroutines.delay(20)
            }
            val countAfterFirst = db.chat().records("r1", agentId).count { it.kind == dev.j3pf.rp.data.db.RecordKind.EVENT }
            assertEquals(1, countAfterFirst)

            // Re-deliver identical history on reconnect/resync
            bus.publish(Envelope.of(MsgType.AGENT_HISTORY, history))
            kotlinx.coroutines.delay(250)
            val countAfterSecond = db.chat().records("r1", agentId).count { it.kind == dev.j3pf.rp.data.db.RecordKind.EVENT }
            assertEquals(1, countAfterSecond, "Repeated history must not duplicate overlapping EVENT rows")
        }

    @Test
    fun `opening chat does not wipe existing agent telemetry with initial empty ChatState`() =
        runBlocking {
            val agentId = "telemetry-agent"
            db.agents().upsert(
                listOf(
                    dev.j3pf.rp.protocol.AgentSummary(
                        agentId = agentId,
                        machineId = "m1",
                        machineName = "PC",
                        machineContext = "personal",
                        cwd = "/tmp",
                        sessionName = "Work",
                        status = "working",
                        online = true,
                        lastSeenAt = 1000L,
                        todoCompleted = 3,
                        todoTotal = 5,
                        activeTask = "Building APK",
                    ).toEntity("r1"),
                ),
            )

            repository.open(agentId)
            kotlinx.coroutines.delay(200)

            val saved = db.agents().get("r1", agentId)!!
            assertEquals(3, saved.todoCompleted, "Initial empty ChatState must not overwrite todoCompleted")
            assertEquals(5, saved.todoTotal, "Initial empty ChatState must not overwrite todoTotal")
            assertEquals("Building APK", saved.activeTask, "Initial empty ChatState must not overwrite activeTask")
        }

    @Test
    fun `flushOutbox increments persisted attempts and prunes poisoned row after max attempts`() =
        runBlocking {
            val message =
                dev.j3pf.rp.protocol.UserMessage(
                    agentId = "test-agent",
                    clientMsgId = "01POISON",
                    text = dev.j3pf.rp.protocol.TextOrSealed.of("stuck"),
                )
            db.outbox().put(
                dev.j3pf.rp.data.db.OutboxEntity(
                    clientMsgId = message.clientMsgId,
                    relayId = "r1",
                    agentId = message.agentId,
                    json = dev.j3pf.rp.protocol.RpJson
                        .encodeToString(dev.j3pf.rp.protocol.UserMessage.serializer(), message),
                    attempts = 0,
                    createdAt = System.currentTimeMillis(),
                ),
            )

            repeat(7) {
                server.enqueue(MockResponse().setResponseCode(500))
                assertFalse(repository.flushOutbox())
            }
            assertEquals(7, db.outbox().get("01POISON")?.attempts, "Persisted attempts must be incremented via OutboxDao.bump")

            server.enqueue(MockResponse().setResponseCode(500))
            assertTrue(repository.flushOutbox(), "8th attempt must prune poisoned row and return true")
            assertEquals(null, db.outbox().get("01POISON"))
        }

    @Test
    fun `persistHistory and loadInitialState preserve all events between snapshot and liveFromSeq and survive empty resume`() =
        runBlocking {
            acceptSocket(sendHistory = false)
            connect()

            val agentId = "resync-persist-agent"
            val snapMsg =
                dev.j3pf.rp.protocol.RpJson.parseToJsonElement(
                    """{"role":"assistant","timestamp":1000,"content":[{"type":"text","text":"Ronda 2 en verde"}]}""",
                ) as kotlinx.serialization.json.JsonObject
            val step130Event =
                dev.j3pf.rp.protocol.AgentEvent(
                    agentId = agentId,
                    epoch = "E1",
                    seq = 11L,
                    e =
                        dev.j3pf.rp.protocol.RpJson.parseToJsonElement(
                            """{"type":"message_end","message":{"role":"assistant","timestamp":2000,"content":[{"type":"text","text":"Cerró la Oleada 1 completa"}]}}""",
                        ) as kotlinx.serialization.json.JsonObject,
                )
            val settledEvent =
                dev.j3pf.rp.protocol.AgentEvent(
                    agentId = agentId,
                    epoch = "E1",
                    seq = 12L,
                    e =
                        dev.j3pf.rp.protocol.RpJson.parseToJsonElement(
                            """{"type":"agent_settled","aborted":false}""",
                        ) as kotlinx.serialization.json.JsonObject,
                )

            val session = repository.open(agentId)
            withTimeout(5_000) {
                while (true) {
                    val sent = outgoing.poll(50, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                    if (runCatching { Envelope.parse(sent).t }.getOrNull() == MsgType.AGENT_SUBSCRIBE) break
                }
            }
            bus.publish(
                Envelope.of(
                    MsgType.AGENT_HISTORY,
                    AgentHistory(
                        agentId = agentId,
                        epoch = "E1",
                        entries =
                            listOf(
                                dev.j3pf.rp.protocol.Entry(
                                    eid = "e1",
                                    kind = dev.j3pf.rp.protocol.EntryKind.ASSISTANT,
                                    at = 1000L,
                                    msg = snapMsg,
                                ),
                            ),
                        events = listOf(step130Event, settledEvent),
                        liveFromSeq = 12L,
                    ),
                ),
            )
            withTimeout(5_000) {
                while (db.chat().records("r1", agentId).count { it.kind == dev.j3pf.rp.data.db.RecordKind.EVENT } < 2) {
                    kotlinx.coroutines.delay(20)
                }
            }

            // Re-open from Room: both snapshot entry and seq 11 message_end must survive
            val reloaded1 = repository.loadInitialStateDirect(agentId)!!
            val texts1 = reloaded1.items.filterIsInstance<dev.j3pf.rp.chat.AssistantMsg>().map { it.plainText }
            assertEquals(listOf("Ronda 2 en verde", "Cerró la Oleada 1 completa"), texts1)
            assertEquals(12L, reloaded1.lastSeq)

            // Incremental empty resume at liveFromSeq=12 must not delete seq=12 (or seq=11)
            bus.publish(
                Envelope.of(
                    MsgType.AGENT_HISTORY,
                    AgentHistory(
                        agentId = agentId,
                        epoch = "E1",
                        entries = emptyList(),
                        events = emptyList(),
                        liveFromSeq = 12L,
                    ),
                ),
            )
            kotlinx.coroutines.delay(200)

            val reloaded2 = repository.loadInitialStateDirect(agentId)!!
            val texts2 = reloaded2.items.filterIsInstance<dev.j3pf.rp.chat.AssistantMsg>().map { it.plainText }
            assertEquals(listOf("Ronda 2 en verde", "Cerró la Oleada 1 completa"), texts2)
            assertEquals(12L, reloaded2.lastSeq)

            session.stop()
        }

    @Test
    fun `pagination cursors survive Room reopen and truncated gap resume clears stale pre-gap records (Blocker 2 regression)`() =
        runBlocking {
            acceptSocket(sendHistory = false)
            connect()

            val agentId = "m1:s-paginated-room"
            val session = repository.open(agentId)
            withTimeout(5_000) {
                while (true) {
                    val sent = outgoing.poll(50, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                    if (runCatching { Envelope.parse(sent).t }.getOrNull() == MsgType.AGENT_SUBSCRIBE) break
                }
            }

            val tailEntry =
                dev.j3pf.rp.protocol.Entry(
                    eid = "e-150",
                    kind = dev.j3pf.rp.protocol.EntryKind.USER,
                    at = 1_700_000_000_000L,
                    msg =
                        kotlinx.serialization.json.buildJsonObject {
                            put("role", kotlinx.serialization.json.JsonPrimitive("user"))
                            put("timestamp", kotlinx.serialization.json.JsonPrimitive(1_700_000_000_000L))
                            put(
                                "content",
                                kotlinx.serialization.json.buildJsonArray {
                                    add(
                                        kotlinx.serialization.json.buildJsonObject {
                                            put("type", kotlinx.serialization.json.JsonPrimitive("text"))
                                            put("text", kotlinx.serialization.json.JsonPrimitive("tail-entry-150"))
                                        },
                                    )
                                },
                            )
                        },
                )
            // 1) Initial paginated snapshot tail -> Room persists pagination metadata
            bus.publish(
                Envelope.of(
                    MsgType.AGENT_HISTORY,
                    AgentHistory(
                        agentId = agentId,
                        epoch = "E-PAG",
                        entries = listOf(tailEntry),
                        events = emptyList(),
                        liveFromSeq = 2L,
                        hasMoreOlder = true,
                        oldestSeq = null,
                        oldestEntryIndex = 150,
                    ),
                ),
            )
            withTimeout(5_000) {
                while (db.chat().paginationMeta("r1", agentId) == null) {
                    kotlinx.coroutines.delay(20)
                }
            }

            // Reopen from Room -> pagination cursors must survive!
            val reloaded1 = repository.loadInitialStateDirect(agentId)!!
            assertTrue(reloaded1.hasMoreOlder)
            assertEquals(null, reloaded1.oldestSeq)
            assertEquals(150, reloaded1.oldestEntryIndex)

            // 2) Incremental empty resume must keep persisted pagination metadata intact
            bus.publish(
                Envelope.of(
                    MsgType.AGENT_HISTORY,
                    AgentHistory(
                        agentId = agentId,
                        epoch = "E-PAG",
                        entries = emptyList(),
                        events = emptyList(),
                        liveFromSeq = 2L,
                        hasMoreOlder = false,
                    ),
                ),
            )
            kotlinx.coroutines.delay(150)
            val reloaded2 = repository.loadInitialStateDirect(agentId)!!
            assertTrue(reloaded2.hasMoreOlder)
            assertEquals(150, reloaded2.oldestEntryIndex)

            // 3) Truncated resume with a seq gap (liveFromSeq jumped from 2 to 15, returning only 14..15)
            // must clear stale pre-gap Room rows and update pagination metadata to oldestSeq=14
            fun msgEnd(
                seq: Long,
                text: String,
            ) = dev.j3pf.rp.protocol.AgentEvent(
                agentId = agentId,
                epoch = "E-PAG",
                seq = seq,
                ts = 1_700_000_010_000L + seq * 1000L,
                e =
                    kotlinx.serialization.json.buildJsonObject {
                        put("type", kotlinx.serialization.json.JsonPrimitive("message_end"))
                        put(
                            "message",
                            kotlinx.serialization.json.buildJsonObject {
                                put("role", kotlinx.serialization.json.JsonPrimitive("assistant"))
                                put("timestamp", kotlinx.serialization.json.JsonPrimitive(1_700_000_010_000L + seq * 1000L))
                                put(
                                    "content",
                                    kotlinx.serialization.json.buildJsonArray {
                                        add(
                                            kotlinx.serialization.json.buildJsonObject {
                                                put("type", kotlinx.serialization.json.JsonPrimitive("text"))
                                                put("text", kotlinx.serialization.json.JsonPrimitive(text))
                                            },
                                        )
                                    },
                                )
                            },
                        )
                    },
            )
            bus.publish(
                Envelope.of(
                    MsgType.AGENT_HISTORY,
                    AgentHistory(
                        agentId = agentId,
                        epoch = "E-PAG",
                        entries = emptyList(),
                        events = listOf(msgEnd(14L, "msg-14"), msgEnd(15L, "msg-15")),
                        liveFromSeq = 15L,
                        truncated = true,
                        hasMoreOlder = true,
                        oldestSeq = 14L,
                        oldestEntryIndex = null,
                    ),
                ),
            )
            withTimeout(5_000) {
                while (db.chat().records("r1", agentId).none { it.seq == 15L }) {
                    kotlinx.coroutines.delay(20)
                }
            }

            val stored = db.chat().records("r1", agentId)
            assertTrue(stored.none { it.kind == dev.j3pf.rp.data.db.RecordKind.ENTRY }, "Stale pre-gap entry must be cleared")
            assertEquals(listOf(14L, 15L), stored.filter { it.kind == dev.j3pf.rp.data.db.RecordKind.EVENT }.map { it.seq })

            val reloaded3 = repository.loadInitialStateDirect(agentId)!!
            assertTrue(reloaded3.hasMoreOlder)
            assertEquals(14L, reloaded3.oldestSeq)
            assertEquals(null, reloaded3.oldestEntryIndex)
            assertEquals(15L, reloaded3.lastSeq)

            session.stop()
        }

    @Test
    fun `direct mode session fails closed on missing key or pin mismatch without enqueueing outbox or sending plaintext`() =
        runBlocking {
            val appCtx = ApplicationProvider.getApplicationContext<Application>()
            val baseUrl = server.url("/").toString()
            val pinnedFingerprint = "qLNV4haRjb3tLsm-JOmlOP"
            val directSecrets =
                FakeSecretStore(
                    appCtx,
                    testSession(baseUrl).copy(
                        endpointKind = dev.j3pf.rp.data.secure.Session.ENDPOINT_DIRECT,
                        fingerprint = pinnedFingerprint,
                    ),
                )
            val directApi = RelayApi(testClient(), directSecrets)
            val directSettings = SettingsRepository(appCtx)
            val directFactory =
                dev.j3pf.rp.push.NotificationFactory(
                    appCtx,
                    dev.j3pf.rp.push.NotificationChannels(appCtx),
                    directSettings,
                    dev.j3pf.rp.push.NotificationDeduper(db.dedup()),
                )
            val directPrompts =
                PromptsRepository(
                    appCtx,
                    db.prompts(),
                    directSecrets,
                    bus,
                    connection,
                    directApi,
                    directFactory,
                    repoScope,
                )
            val directRepo =
                ChatRepository(
                    appCtx,
                    db.chat(),
                    db.outbox(),
                    connection,
                    bus,
                    directSecrets,
                    directPrompts,
                    directApi,
                    repoScope,
                    db.agents(),
                )
            try {
                // Case 1: Hub installed with pinned fingerprint, no machine key learned yet -> refuse
                dev.j3pf.rp.data.crypto.E2eContentHub.install(directSecrets) { directSecrets.current()?.fingerprint }
                val chatSession = directRepo.open("m:secret-agent")
                val missingKeyResult = chatSession.send("never send in clear")
                assertTrue(missingKeyResult is SendResult.Failed, "Missing key on pinned session must fail closed")
                assertTrue(db.outbox().all("r1").isEmpty(), "Refused send must not write plaintext to outbox")
                assertEquals(0, server.requestCount, "Refused send must not issue HTTP fallback requests")
                assertEquals(0, receivedClientMsgIds.size, "Refused send must not send over WS")

                // Case 2: Pin mismatch (MITM key swap) -> refuse
                val wrongPubkey =
                    "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEdSiuop9zlQ75KkgLJGa9BxJg-1cQZNWzDgGBS-cgW5qOkAXT6SYq0aQliM9YN-NobvqUEkzQE_Kfj0fKWxRMxw"
                dev.j3pf.rp.data.crypto.E2eContentHub.observe(
                    MsgType.AGENTS_UPDATE,
                    dev.j3pf.rp.protocol.RpJson.parseToJsonElement(
                        """{"upsert":[{"agentId":"m:secret-agent","machineId":"m","pubkey":"$wrongPubkey"}]}""",
                    ) as kotlinx.serialization.json.JsonObject,
                )
                val mismatchResult = chatSession.send("still never send in clear")
                assertTrue(mismatchResult is SendResult.Failed, "Pin mismatch must fail closed")
                assertTrue(
                    (mismatchResult as SendResult.Failed).reason.contains("huella"),
                    "Failure reason should explain fingerprint mismatch: ${mismatchResult.reason}",
                )
                assertTrue(db.outbox().all("r1").isEmpty(), "Pin mismatch must not write plaintext to outbox")
                assertEquals(0, server.requestCount, "Pin mismatch must not send HTTP requests")
                chatSession.stop()
            } finally {
                dev.j3pf.rp.data.crypto.E2eContentHub.reset()
            }
        }
}
