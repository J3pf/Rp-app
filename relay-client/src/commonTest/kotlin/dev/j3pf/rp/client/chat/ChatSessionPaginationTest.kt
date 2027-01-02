package dev.j3pf.rp.client.chat

import dev.j3pf.rp.chat.ChatState
import dev.j3pf.rp.chat.UserMsg
import dev.j3pf.rp.data.net.ApiResult
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.net.WsReply
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.protocol.AgentEvent
import dev.j3pf.rp.protocol.AgentHistory
import dev.j3pf.rp.protocol.AgentHistoryOlder
import dev.j3pf.rp.protocol.AgentHistoryPage
import dev.j3pf.rp.protocol.Entry
import dev.j3pf.rp.protocol.EntryKind
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.UserMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ChatSessionPaginationTest {
    private fun entry(idx: Int): Entry =
        Entry(
            eid = "e-$idx",
            kind = EntryKind.USER,
            at = 1_700_000_000_000L + idx * 1000L,
            msg =
                JsonObject(
                    mapOf(
                        "role" to JsonPrimitive("user"),
                        "timestamp" to JsonPrimitive(1_700_000_000_000L + idx * 1000L),
                        "content" to
                            JsonArray(
                                listOf(
                                    JsonObject(
                                        mapOf(
                                            "type" to JsonPrimitive("text"),
                                            "text" to JsonPrimitive("msg-$idx"),
                                        ),
                                    ),
                                ),
                            ),
                    ),
                ),
        )

    private fun noopPlatform(): ChatPlatform =
        object : ChatPlatform {
            override fun currentSession(): Session? = null

            override suspend fun touchAgent(
                relayId: String,
                agentId: String,
                timestamp: Long,
            ) = Unit

            override suspend fun putOutbox(
                relayId: String,
                msg: UserMessage,
                createdAt: Long,
            ) = Unit

            override suspend fun deleteOutbox(clientMsgId: String) = Unit

            override suspend fun isOutboxPending(
                relayId: String,
                clientMsgId: String,
            ): Boolean = false

            override suspend fun findOutboxMessage(
                relayId: String,
                clientMsgId: String,
            ): UserMessage? = null

            override suspend fun allPendingOutbox(relayId: String): List<OutboxItem> = emptyList()

            override suspend fun clearOutbox() = Unit

            override suspend fun loadInitialState(agentId: String): ChatState? = null

            override suspend fun persistHistory(
                agentId: String,
                history: AgentHistory,
                epochChanged: Boolean,
            ) = Unit

            override suspend fun persistEvent(
                agentId: String,
                event: AgentEvent,
            ) = Unit

            override suspend fun clearChat(relayId: String) = Unit

            override fun enqueueBackgroundSend() = Unit
        }

    @Test
    fun loadOlderRequestsPageAndPrependsMessagesAndDegradesOnUnsupportedRelay() =
        runTest {
            val sentRequests = mutableListOf<Envelope>()
            var respondWithError = false
            val conn =
                object : ChatSocketConnection {
                    override val state: StateFlow<ConnState> = MutableStateFlow(ConnState.Connected)
                    override val messages: Flow<Envelope> = MutableSharedFlow()
                    override val isConnected: Boolean = true

                    override fun send(env: Envelope): Boolean = true

                    override suspend fun request(
                        env: Envelope,
                        timeoutMs: Long,
                    ): WsReply {
                        sentRequests.add(env)
                        if (respondWithError) {
                            return WsReply.Error("bad_request", "unknown message type")
                        }
                        val page =
                            AgentHistoryPage(
                                agentId = "m:a",
                                epoch = "ep-1",
                                entries = listOf(entry(0), entry(1)),
                                events = emptyList(),
                                hasMoreOlder = true,
                                oldestSeq = null,
                                oldestEntryIndex = 0,
                            )
                        return WsReply.Ok(Envelope.of(MsgType.AGENT_HISTORY_PAGE, page, re = env.id))
                    }
                }
            val delivery =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = noopPlatform(),
                    isWsConnected = { true },
                    requestWs = { WsReply.Timeout },
                    httpSendMessage = { ApiResult.Network(RuntimeException("noop")) },
                    newId = { "del-1" },
                    now = { 1000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )
            val session =
                ChatSession(
                    agentId = "m:a",
                    scope = this,
                    platform = noopPlatform(),
                    connection = conn,
                    deliveryPolicy = delivery,
                    newId = { "req-${sentRequests.size + 1}" },
                    now = { 1000L },
                )

            try {
                // Seed tail window via agent.history
                session.onMessage(
                    Envelope.of(
                        MsgType.AGENT_HISTORY,
                        AgentHistory(
                            agentId = "m:a",
                            epoch = "ep-1",
                            entries = listOf(entry(2), entry(3)),
                            liveFromSeq = 0,
                            hasMoreOlder = true,
                            oldestSeq = null,
                            oldestEntryIndex = 2,
                        ),
                    ),
                )
                assertEquals(2, session.state.value.items.size)
                assertTrue(session.state.value.hasMoreOlder)

                // Load older page
                session.loadOlder()
                assertFalse(session.loadingOlder.value)
                assertEquals(1, sentRequests.size)
                assertEquals(MsgType.AGENT_HISTORY_OLDER, sentRequests[0].t)
                val olderReq = sentRequests[0].body<AgentHistoryOlder>()
                assertEquals(2, olderReq.beforeEntryIndex)
                assertEquals(4, session.state.value.items.size)
                assertEquals("msg-0", (session.state.value.items[0] as UserMsg).text)

                // Simulate older relay rejecting agent.history.older -> gracefully disables hasMoreOlder
                session.onMessage(
                    Envelope.of(
                        MsgType.AGENT_HISTORY,
                        AgentHistory(
                            agentId = "m:a",
                            epoch = "ep-2",
                            entries = listOf(entry(10)),
                            liveFromSeq = 10,
                            hasMoreOlder = true,
                            oldestSeq = 10,
                        ),
                    ),
                )
                respondWithError = true
                session.loadOlder()
                assertFalse(session.state.value.hasMoreOlder)
                assertFalse(session.loadingOlder.value)
            } finally {
                session.stop()
            }
        }

    @Test
    fun loadOlderUsesBeforeCursorForPreCompactionEarlierHistoryOnceRelayEntriesAreExhausted() =
        runTest {
            val sentRequests = mutableListOf<Envelope>()
            var pageCall = 0
            val conn =
                object : ChatSocketConnection {
                    override val state: StateFlow<ConnState> = MutableStateFlow(ConnState.Connected)
                    override val messages: Flow<Envelope> = MutableSharedFlow()
                    override val isConnected: Boolean = true

                    override fun send(env: Envelope): Boolean = true

                    override suspend fun request(
                        env: Envelope,
                        timeoutMs: Long,
                    ): WsReply {
                        sentRequests.add(env)
                        pageCall += 1
                        val page =
                            when (pageCall) {
                                1 ->
                                    AgentHistoryPage(
                                        agentId = "m:a",
                                        epoch = "ep-1",
                                        entries = listOf(entry(2)),
                                        events = emptyList(),
                                        hasMoreOlder = false,
                                        oldestSeq = null,
                                        oldestEntryIndex = 0,
                                        hasEarlierHistory = true,
                                        historyBefore = "cursor-1",
                                    )

                                2 ->
                                    AgentHistoryPage(
                                        agentId = "m:a",
                                        epoch = "ep-1",
                                        entries = listOf(entry(1)),
                                        events = emptyList(),
                                        hasMoreOlder = false,
                                        oldestSeq = null,
                                        oldestEntryIndex = 0,
                                        hasEarlierHistory = true,
                                        historyBefore = "cursor-0",
                                    )

                                else ->
                                    AgentHistoryPage(
                                        agentId = "m:a",
                                        epoch = "ep-1",
                                        entries = listOf(entry(0)),
                                        events = emptyList(),
                                        hasMoreOlder = false,
                                        oldestSeq = null,
                                        oldestEntryIndex = 0,
                                        hasEarlierHistory = false,
                                        historyBefore = null,
                                    )
                            }
                        return WsReply.Ok(Envelope.of(MsgType.AGENT_HISTORY_PAGE, page, re = env.id))
                    }
                }
            val delivery =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = noopPlatform(),
                    isWsConnected = { true },
                    requestWs = { WsReply.Timeout },
                    httpSendMessage = { ApiResult.Network(RuntimeException("noop")) },
                    newId = { "del-1" },
                    now = { 1000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )
            val session =
                ChatSession(
                    agentId = "m:a",
                    scope = this,
                    platform = noopPlatform(),
                    connection = conn,
                    deliveryPolicy = delivery,
                    newId = { "req-${sentRequests.size + 1}" },
                    now = { 1000L },
                )

            try {
                session.onMessage(
                    Envelope.of(
                        MsgType.AGENT_HISTORY,
                        AgentHistory(
                            agentId = "m:a",
                            epoch = "ep-1",
                            entries = listOf(entry(3)),
                            liveFromSeq = 0,
                            hasMoreOlder = true,
                            oldestEntryIndex = 1,
                            hasEarlierHistory = true,
                            historyBefore = "cursor-1",
                        ),
                    ),
                )
                assertTrue(session.state.value.canLoadOlder)

                // 1. Relay SQLite page first (uses beforeEntryIndex, not beforeCursor)
                session.loadOlder()
                val req1 = sentRequests[0].body<AgentHistoryOlder>()
                assertEquals(1, req1.beforeEntryIndex)
                assertEquals(null, req1.beforeCursor)
                assertFalse(session.state.value.hasMoreOlder)
                assertTrue(session.state.value.hasEarlierHistory)
                assertEquals("cursor-1", session.state.value.historyBefore)
                assertTrue(session.state.value.canLoadOlder)

                // 2. First pre-compaction earlier-history page (uses beforeCursor only)
                session.loadOlder()
                val req2 = sentRequests[1].body<AgentHistoryOlder>()
                assertEquals(null, req2.beforeSeq)
                assertEquals(null, req2.beforeEntryIndex)
                assertEquals("cursor-1", req2.beforeCursor)
                assertEquals("cursor-0", session.state.value.historyBefore)
                assertEquals(listOf("msg-1", "msg-2", "msg-3"), session.state.value.items.map { (it as UserMsg).text })

                // 3. Final earlier-history page reaches beginning
                session.loadOlder()
                val req3 = sentRequests[2].body<AgentHistoryOlder>()
                assertEquals("cursor-0", req3.beforeCursor)
                assertFalse(session.state.value.hasEarlierHistory)
                assertFalse(session.state.value.canLoadOlder)
                assertEquals(listOf("msg-0", "msg-1", "msg-2", "msg-3"), session.state.value.items.map { (it as UserMsg).text })

                // 4. Subsequent loadOlder is a no-op
                session.loadOlder()
                assertEquals(3, sentRequests.size)
            } finally {
                session.stop()
            }
        }

    @Test
    fun loadOlderIgnoresStaleOkAndErrorRepliesAfterMidFetchEpochChange() =
        runTest {
            var pendingReply = CompletableDeferred<WsReply>()
            val conn =
                object : ChatSocketConnection {
                    override val state: StateFlow<ConnState> = MutableStateFlow(ConnState.Connected)
                    override val messages: Flow<Envelope> = MutableSharedFlow()
                    override val isConnected: Boolean = true

                    override fun send(env: Envelope): Boolean = true

                    override suspend fun request(
                        env: Envelope,
                        timeoutMs: Long,
                    ): WsReply = pendingReply.await()
                }
            val delivery =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = noopPlatform(),
                    isWsConnected = { true },
                    requestWs = { WsReply.Timeout },
                    httpSendMessage = { ApiResult.Network(RuntimeException("noop")) },
                    newId = { "del-1" },
                    now = { 1000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )
            val session =
                ChatSession(
                    agentId = "m:a",
                    scope = this,
                    platform = noopPlatform(),
                    connection = conn,
                    deliveryPolicy = delivery,
                    newId = { "req-1" },
                    now = { 1000L },
                )

            try {
                // 1. Stale WsReply.Ok after epoch moves ep-1 -> ep-2 must not prepend ep-1 or clear ep-2 pagination.
                session.onMessage(
                    Envelope.of(
                        MsgType.AGENT_HISTORY,
                        AgentHistory(
                            agentId = "m:a",
                            epoch = "ep-1",
                            entries = listOf(entry(2)),
                            liveFromSeq = 0,
                            hasMoreOlder = true,
                            oldestEntryIndex = 2,
                        ),
                    ),
                )
                val firstLoad = launch { session.loadOlder() }
                runCurrent()
                assertTrue(session.loadingOlder.value)

                session.onMessage(
                    Envelope.of(
                        MsgType.AGENT_HISTORY,
                        AgentHistory(
                            agentId = "m:a",
                            epoch = "ep-2",
                            entries = listOf(entry(20)),
                            liveFromSeq = 0,
                            hasMoreOlder = true,
                            oldestEntryIndex = 5,
                            hasEarlierHistory = true,
                            historyBefore = "ep2-cursor",
                        ),
                    ),
                )
                pendingReply.complete(
                    WsReply.Ok(
                        Envelope.of(
                            MsgType.AGENT_HISTORY_PAGE,
                            AgentHistoryPage(
                                agentId = "m:a",
                                epoch = "ep-1",
                                entries = listOf(entry(0), entry(1)),
                                hasMoreOlder = false,
                            ),
                            re = "req-1",
                        ),
                    ),
                )
                firstLoad.join()

                assertEquals("ep-2", session.state.value.epoch)
                assertEquals(listOf("msg-20"), session.state.value.items.map { (it as UserMsg).text })
                assertTrue(session.state.value.hasMoreOlder)
                assertTrue(session.state.value.hasEarlierHistory)
                assertEquals("ep2-cursor", session.state.value.historyBefore)

                // 2. Stale WsReply.Error after epoch moves ep-2 -> ep-3 must not wipe ep-3 pagination.
                pendingReply = CompletableDeferred()
                val secondLoad = launch { session.loadOlder() }
                runCurrent()
                session.onMessage(
                    Envelope.of(
                        MsgType.AGENT_HISTORY,
                        AgentHistory(
                            agentId = "m:a",
                            epoch = "ep-3",
                            entries = listOf(entry(30)),
                            liveFromSeq = 0,
                            hasMoreOlder = true,
                            oldestEntryIndex = 8,
                            hasEarlierHistory = true,
                            historyBefore = "ep3-cursor",
                        ),
                    ),
                )
                pendingReply.complete(WsReply.Error("bad_request", "stale epoch"))
                secondLoad.join()

                assertEquals("ep-3", session.state.value.epoch)
                assertTrue(session.state.value.hasMoreOlder)
                assertTrue(session.state.value.hasEarlierHistory)
                assertEquals("ep3-cursor", session.state.value.historyBefore)
            } finally {
                session.stop()
            }
        }

    @Test
    fun loadOlderIgnoresStaleEarlierHistoryRepliesWhenCursorChangesInSameEpoch() =
        runTest {
            var pendingReply = CompletableDeferred<WsReply>()
            val conn =
                object : ChatSocketConnection {
                    override val state: StateFlow<ConnState> = MutableStateFlow(ConnState.Connected)
                    override val messages: Flow<Envelope> = MutableSharedFlow()
                    override val isConnected: Boolean = true

                    override fun send(env: Envelope): Boolean = true

                    override suspend fun request(
                        env: Envelope,
                        timeoutMs: Long,
                    ): WsReply = pendingReply.await()
                }
            val delivery =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = noopPlatform(),
                    isWsConnected = { true },
                    requestWs = { WsReply.Timeout },
                    httpSendMessage = { ApiResult.Network(RuntimeException("noop")) },
                    newId = { "del-1" },
                    now = { 1000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )
            val session =
                ChatSession(
                    agentId = "m:a",
                    scope = this,
                    platform = noopPlatform(),
                    connection = conn,
                    deliveryPolicy = delivery,
                    newId = { "req-1" },
                    now = { 1000L },
                )

            try {
                session.onMessage(
                    Envelope.of(
                        MsgType.AGENT_HISTORY,
                        AgentHistory(
                            agentId = "m:a",
                            epoch = "ep-1",
                            entries = listOf(entry(5)),
                            liveFromSeq = 0,
                            hasMoreOlder = false,
                            hasEarlierHistory = true,
                            historyBefore = "cursor-old",
                        ),
                    ),
                )
                val load = launch { session.loadOlder() }
                runCurrent()

                // Same epoch, refreshed cursor from full history resync
                session.onMessage(
                    Envelope.of(
                        MsgType.AGENT_HISTORY,
                        AgentHistory(
                            agentId = "m:a",
                            epoch = "ep-1",
                            entries = listOf(entry(5), entry(6)),
                            liveFromSeq = 0,
                            hasMoreOlder = false,
                            hasEarlierHistory = true,
                            historyBefore = "cursor-new",
                        ),
                    ),
                )
                pendingReply.complete(WsReply.Error("not_found", "old cursor expired"))
                load.join()

                assertTrue(session.state.value.hasEarlierHistory)
                assertEquals("cursor-new", session.state.value.historyBefore)
            } finally {
                session.stop()
            }
        }

    @Test
    fun loadOlderIgnoresStaleEventOrEntryRepliesWhenOldestBoundariesChangeInSameEpoch() =
        runTest {
            var pendingReply = CompletableDeferred<WsReply>()
            val conn =
                object : ChatSocketConnection {
                    override val state: StateFlow<ConnState> = MutableStateFlow(ConnState.Connected)
                    override val messages: Flow<Envelope> = MutableSharedFlow()
                    override val isConnected: Boolean = true

                    override fun send(env: Envelope): Boolean = true

                    override suspend fun request(
                        env: Envelope,
                        timeoutMs: Long,
                    ): WsReply = pendingReply.await()
                }
            val delivery =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = noopPlatform(),
                    isWsConnected = { true },
                    requestWs = { WsReply.Timeout },
                    httpSendMessage = { ApiResult.Network(RuntimeException("noop")) },
                    newId = { "del-1" },
                    now = { 1000L },
                )
            val session =
                ChatSession(
                    agentId = "m:a",
                    scope = this,
                    platform = noopPlatform(),
                    connection = conn,
                    deliveryPolicy = delivery,
                    newId = { "req-1" },
                    now = { 1000L },
                )

            try {
                // 1. Mid-fetch history resync shifts oldestEntryIndex in same epoch -> stale Ok must be ignored
                session.onMessage(
                    Envelope.of(
                        MsgType.AGENT_HISTORY,
                        AgentHistory(
                            agentId = "m:a",
                            epoch = "ep-1",
                            entries = listOf(entry(5)),
                            liveFromSeq = 0,
                            hasMoreOlder = true,
                            oldestEntryIndex = 5,
                        ),
                    ),
                )
                val okLoad = launch { session.loadOlder() }
                runCurrent()
                session.onMessage(
                    Envelope.of(
                        MsgType.AGENT_HISTORY,
                        AgentHistory(
                            agentId = "m:a",
                            epoch = "ep-1",
                            entries = listOf(entry(10)),
                            liveFromSeq = 0,
                            hasMoreOlder = true,
                            oldestEntryIndex = 10,
                        ),
                    ),
                )
                pendingReply.complete(
                    WsReply.Ok(
                        Envelope.of(
                            MsgType.AGENT_HISTORY_PAGE,
                            AgentHistoryPage(
                                agentId = "m:a",
                                epoch = "ep-1",
                                entries = listOf(entry(3), entry(4)),
                                hasMoreOlder = false,
                                oldestEntryIndex = 3,
                            ),
                            re = "req-1",
                        ),
                    ),
                )
                okLoad.join()

                assertEquals(listOf("msg-10"), session.state.value.items.map { (it as UserMsg).text })
                assertEquals(10, session.state.value.oldestEntryIndex)
                assertTrue(session.state.value.hasMoreOlder)

                // 2. Mid-fetch history resync shifts oldestSeq in same epoch -> stale Error must not clear hasMoreOlder
                pendingReply = CompletableDeferred()
                session.onMessage(
                    Envelope.of(
                        MsgType.AGENT_HISTORY,
                        AgentHistory(
                            agentId = "m:a",
                            epoch = "ep-1",
                            entries = listOf(entry(10)),
                            liveFromSeq = 10,
                            hasMoreOlder = true,
                            oldestSeq = 10L,
                        ),
                    ),
                )
                val errLoad = launch { session.loadOlder() }
                runCurrent()
                session.onMessage(
                    Envelope.of(
                        MsgType.AGENT_HISTORY,
                        AgentHistory(
                            agentId = "m:a",
                            epoch = "ep-1",
                            entries = listOf(entry(10)),
                            liveFromSeq = 20,
                            hasMoreOlder = true,
                            oldestSeq = 20L,
                        ),
                    ),
                )
                pendingReply.complete(WsReply.Error("bad_request", "stale oldestSeq"))
                errLoad.join()

                assertTrue(session.state.value.hasMoreOlder)
                assertEquals(20L, session.state.value.oldestSeq)
            } finally {
                session.stop()
            }
        }

    @Test
    fun loadOlderFallsThroughToEarlierCursorWhenHasMoreOlderTrueButCannotPageEventsOrEntries() =
        runTest {
            val sentRequests = mutableListOf<Envelope>()
            val conn =
                object : ChatSocketConnection {
                    override val state: StateFlow<ConnState> = MutableStateFlow(ConnState.Connected)
                    override val messages: Flow<Envelope> = MutableSharedFlow()
                    override val isConnected: Boolean = true

                    override fun send(env: Envelope): Boolean = true

                    override suspend fun request(
                        env: Envelope,
                        timeoutMs: Long,
                    ): WsReply {
                        sentRequests.add(env)
                        return WsReply.Ok(
                            Envelope.of(
                                MsgType.AGENT_HISTORY_PAGE,
                                AgentHistoryPage(
                                    agentId = "m:a",
                                    epoch = "ep-1",
                                    entries = listOf(entry(0)),
                                    hasMoreOlder = false,
                                    oldestSeq = null,
                                    oldestEntryIndex = 0,
                                    hasEarlierHistory = false,
                                    historyBefore = null,
                                ),
                                re = env.id,
                            ),
                        )
                    }
                }
            val delivery =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = noopPlatform(),
                    isWsConnected = { true },
                    requestWs = { WsReply.Timeout },
                    httpSendMessage = { ApiResult.Network(RuntimeException("noop")) },
                    newId = { "del-1" },
                    now = { 1000L },
                )
            val session =
                ChatSession(
                    agentId = "m:a",
                    scope = this,
                    platform = noopPlatform(),
                    connection = conn,
                    deliveryPolicy = delivery,
                    newId = { "req-1" },
                    now = { 1000L },
                )

            try {
                // hasMoreOlder = true, but oldestSeq = null and oldestEntryIndex = 0 -> neither event nor entry paging can run
                session.onMessage(
                    Envelope.of(
                        MsgType.AGENT_HISTORY,
                        AgentHistory(
                            agentId = "m:a",
                            epoch = "ep-1",
                            entries = listOf(entry(1)),
                            liveFromSeq = 0,
                            hasMoreOlder = true,
                            oldestSeq = null,
                            oldestEntryIndex = 0,
                            hasEarlierHistory = true,
                            historyBefore = "cursor-pre",
                        ),
                    ),
                )
                session.loadOlder()

                assertEquals(1, sentRequests.size)
                val req = sentRequests.single().body<AgentHistoryOlder>()
                assertEquals("cursor-pre", req.beforeCursor)
                assertEquals(null, req.beforeSeq)
                assertEquals(null, req.beforeEntryIndex)
                assertEquals(listOf("msg-0", "msg-1"), session.state.value.items.map { (it as UserMsg).text })
            } finally {
                session.stop()
            }
        }
}
