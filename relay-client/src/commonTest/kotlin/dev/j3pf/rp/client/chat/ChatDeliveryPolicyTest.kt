package dev.j3pf.rp.client.chat

import dev.j3pf.rp.chat.ChatState
import dev.j3pf.rp.chat.UserMsg
import dev.j3pf.rp.data.net.ApiResult
import dev.j3pf.rp.data.net.WsReply
import dev.j3pf.rp.data.repo.SendResult
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.protocol.AgentEvent
import dev.j3pf.rp.protocol.AgentHistory
import dev.j3pf.rp.protocol.AttachmentRef
import dev.j3pf.rp.protocol.Delivery
import dev.j3pf.rp.protocol.DeliveryMethod
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.ErrorCodes
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.protocol.TextOrSealed
import dev.j3pf.rp.protocol.UserMessage
import dev.j3pf.rp.protocol.UserMessageAck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatDeliveryPolicyTest {
    private class TestChatPlatform(
        var session: Session? =
            Session(
                relayId = "relay-1",
                relayUrl = "https://relay.test",
                relayName = "Test Relay",
                deviceId = "dev-1",
                deviceToken = "tok-1",
                pushKey = "pk-1",
            ),
    ) : ChatPlatform {
        val outbox = mutableMapOf<String, UserMessage>()
        val touchedAgents = mutableListOf<String>()
        var backgroundEnqueued = false

        override fun currentSession(): Session? = session

        override suspend fun touchAgent(
            relayId: String,
            agentId: String,
            timestamp: Long,
        ) {
            touchedAgents.add("$relayId:$agentId")
        }

        override suspend fun putOutbox(
            relayId: String,
            msg: UserMessage,
            createdAt: Long,
        ) {
            outbox[msg.clientMsgId] = msg
        }

        override suspend fun deleteOutbox(clientMsgId: String) {
            outbox.remove(clientMsgId)
        }

        override suspend fun isOutboxPending(
            relayId: String,
            clientMsgId: String,
        ): Boolean = outbox.containsKey(clientMsgId)

        override suspend fun findOutboxMessage(
            relayId: String,
            clientMsgId: String,
        ): UserMessage? = outbox[clientMsgId]

        override suspend fun allPendingOutbox(relayId: String): List<OutboxItem> = outbox.map { OutboxItem(it.key, it.value) }

        override suspend fun clearOutbox() {
            outbox.clear()
        }

        override suspend fun loadInitialState(agentId: String): ChatState? = null

        override suspend fun persistHistory(
            agentId: String,
            history: AgentHistory,
            epochChanged: Boolean,
        ) {}

        override suspend fun persistEvent(
            agentId: String,
            event: AgentEvent,
        ) {}

        override suspend fun clearChat(relayId: String) {}

        override fun enqueueBackgroundSend() {
            backgroundEnqueued = true
        }
    }

    @Test
    fun websocketWireSealsUserText() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())
            val plaintext = "ws plaintext marker"
            var wire: String? = null
            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { true },
                    requestWs = { env ->
                        wire = env.encode()
                        val ack = UserMessageAck(clientMsgId = "msg-1", disposition = "accepted")
                        WsReply.Ok(Envelope.of("ack", ack, re = env.id))
                    },
                    httpSendMessage = { ApiResult.Ok(JsonObject(emptyMap())) },
                    newId = { "msg-1" },
                    now = { 1000L },
                    sealText = { _, _, _ -> dev.j3pf.rp.protocol.TextOrSealed.Sealed("key-1", "nonce-1", "ciphertext-1") },
                )

            val result =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = plaintext,
                )

            assertTrue(result is SendResult.Delivered)
            assertSealedWireContainsNoPlaintext(wire.orEmpty(), "WebSocket", plaintext)
        }

    @Test
    fun httpFallbackWireSealsUserText() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())
            val plaintext = "http plaintext marker"
            var wire: String? = null
            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { false },
                    requestWs = { WsReply.NotConnected },
                    httpSendMessage = { msg ->
                        wire = RpJson.encodeToString(UserMessage.serializer(), msg)
                        ApiResult.Ok(JsonObject(emptyMap()))
                    },
                    newId = { "msg-1" },
                    now = { 1000L },
                    sealText = { _, _, _ -> dev.j3pf.rp.protocol.TextOrSealed.Sealed("key-1", "nonce-1", "ciphertext-1") },
                )

            val result =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = plaintext,
                )

            assertTrue(result is SendResult.Delivered)
            assertSealedWireContainsNoPlaintext(wire.orEmpty(), "HTTP fallback", plaintext)
        }

    @Test
    fun outboxReplayWirePreservesSealedUserText() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())
            val plaintext = "outbox plaintext marker"
            val wires = mutableListOf<String>()
            var attempts = 0
            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { false },
                    requestWs = { WsReply.NotConnected },
                    httpSendMessage = { msg ->
                        wires += RpJson.encodeToString(UserMessage.serializer(), msg)
                        attempts += 1
                        if (attempts == 1) ApiResult.Network(IllegalStateException("offline")) else ApiResult.Ok(JsonObject(emptyMap()))
                    },
                    newId = { "msg-1" },
                    now = { 1000L },
                    sealText = { _, _, _ -> dev.j3pf.rp.protocol.TextOrSealed.Sealed("key-1", "nonce-1", "ciphertext-1") },
                )

            val result =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = plaintext,
                )

            assertEquals(SendResult.Queued, result)
            assertTrue(policy.flushOutbox())
            assertEquals(2, wires.size)
            assertEquals(wires.first(), wires.last())
            assertSealedWireContainsNoPlaintext(wires.last(), "Outbox replay", plaintext)
            assertTrue(platform.outbox.isEmpty())
        }

    private fun assertSealedWireContainsNoPlaintext(
        wire: String,
        route: String,
        plaintext: String,
    ) {
        assertTrue(
            wire.contains("\"s\":1") && wire.contains("\"c\":\"ciphertext-1\"") && !wire.contains(plaintext),
            "$route wire must contain sealed ciphertext and omit plaintext; wire=$wire",
        )
    }

    @Test
    fun failsSendIfNoActiveSession() =
        runTest {
            val platform = TestChatPlatform(session = null)
            val state = MutableStateFlow(ChatState())

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { true },
                    requestWs = { WsReply.NotConnected },
                    httpSendMessage = { ApiResult.Ok(JsonObject(emptyMap())) },
                    newId = { "msg-1" },
                    now = { 1000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )

            val result =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "hello",
                )

            assertTrue(result is SendResult.Failed)
            assertEquals("sin sesión", result.reason)
        }

    @Test
    fun successfulWsDeliveryDeletesOutboxAndReturnsDelivered() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { true },
                    requestWs = { env ->
                        val ack = UserMessageAck(clientMsgId = "msg-1", disposition = "accepted")
                        WsReply.Ok(Envelope.of("ack", ack, re = env.id))
                    },
                    httpSendMessage = { ApiResult.Ok(JsonObject(emptyMap())) },
                    newId = { "msg-1" },
                    now = { 1000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )

            val result =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "hello",
                )

            assertTrue(result is SendResult.Delivered)
            assertFalse(platform.outbox.containsKey("msg-1"), "Outbox must be deleted upon delivery")
        }

    @Test
    fun wsDeliveryWithAckFailureReturnsFailedAndDeletesOutbox() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { true },
                    requestWs = { env ->
                        val ack = UserMessageAck(clientMsgId = "msg-1", disposition = "rejected", error = "agent_blocked")
                        WsReply.Ok(Envelope.of("ack", ack, re = env.id))
                    },
                    httpSendMessage = { ApiResult.Ok(JsonObject(emptyMap())) },
                    newId = { "msg-1" },
                    now = { 1000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )

            val result =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "hello",
                )

            assertTrue(result is SendResult.Failed)
            assertEquals("agent_blocked", result.reason)
            assertFalse(platform.outbox.containsKey("msg-1"), "Outbox must be deleted on rejection ack")
        }

    @Test
    fun wsErrorAgentOfflineDeletesOutboxMarksLocalFailedAndReturnsFailed() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { true },
                    requestWs = { WsReply.Error(ErrorCodes.AGENT_OFFLINE, "agent offline") },
                    httpSendMessage = { ApiResult.Ok(JsonObject(emptyMap())) },
                    newId = { "msg-1" },
                    now = { 1000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )

            val result =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "hello",
                )

            assertTrue(result is SendResult.Failed)
            assertEquals("El agente está desconectado", result.reason)
            assertFalse(platform.outbox.containsKey("msg-1"))
            val failedItem =
                state.value.items
                    .filterIsInstance<UserMsg>()
                    .firstOrNull()
            assertTrue(failedItem?.failed == true, "Local message should be marked failed")
        }

    @Test
    fun wsErrorBadRequestDeletesOutboxMarksLocalFailedAndReturnsFailed() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { true },
                    requestWs = { WsReply.Error(ErrorCodes.BAD_REQUEST, "invalid payload") },
                    httpSendMessage = { ApiResult.Ok(JsonObject(emptyMap())) },
                    newId = { "msg-1" },
                    now = { 1000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )

            val result =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "hello",
                )

            assertTrue(result is SendResult.Failed)
            assertEquals("invalid payload", result.reason)
            assertFalse(platform.outbox.containsKey("msg-1"))
        }

    @Test
    fun wsFailureFallsBackToHttpAndDeliversOnOk() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())
            var httpCalled = false

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { false }, // WS disconnected
                    requestWs = { WsReply.NotConnected },
                    httpSendMessage = {
                        httpCalled = true
                        ApiResult.Ok(JsonObject(emptyMap()))
                    },
                    newId = { "msg-1" },
                    now = { 1000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )

            val result =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "hello",
                )

            assertTrue(httpCalled, "HTTP fallback must be called when WS is not connected")
            assertTrue(result is SendResult.Delivered)
            assertFalse(platform.outbox.containsKey("msg-1"), "Outbox deleted after HTTP 200")
        }

    @Test
    fun httpFallback404DeletesOutboxMarksLocalFailedAndReturnsFailed() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { false },
                    requestWs = { WsReply.NotConnected },
                    httpSendMessage = { ApiResult.Http(404, "not found") },
                    newId = { "msg-1" },
                    now = { 1000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )

            val result =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "hello",
                )

            assertTrue(result is SendResult.Failed)
            assertEquals("El agente ya no existe", result.reason)
            assertFalse(platform.outbox.containsKey("msg-1"))
        }

    @Test
    fun httpFallback500OrNetworkEnqueuesBackgroundAndReturnsQueued() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { false },
                    requestWs = { WsReply.NotConnected },
                    httpSendMessage = { ApiResult.Http(500, "server error") },
                    newId = { "msg-1" },
                    now = { 1000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )

            val result =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "hello",
                )

            assertTrue(result is SendResult.Queued)
            assertTrue(platform.backgroundEnqueued, "Should enqueue background work on 500")
            assertTrue(platform.outbox.containsKey("msg-1"), "Outbox must NOT be deleted on 500")
        }

    @Test
    fun retryReusesStableClientMsgIdFromOutbox() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())
            val sentIds = mutableListOf<String>()

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { true },
                    requestWs = { env ->
                        val userMsg = env.body<UserMessage>()
                        sentIds.add(userMsg.clientMsgId)
                        val ack = UserMessageAck(clientMsgId = userMsg.clientMsgId, disposition = "accepted")
                        WsReply.Ok(Envelope.of("ack", ack, re = env.id))
                    },
                    httpSendMessage = { ApiResult.Ok(JsonObject(emptyMap())) },
                    newId = { "original-id" },
                    now = { 1000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )

            // Seed outbox
            val origMsg = UserMessage(agentId = "agent-1", clientMsgId = "original-id", text = TextOrSealed.Clear("retry me"))
            platform.putOutbox("relay-1", origMsg, 1000L)

            val result =
                policy.retry(
                    agentId = "agent-1",
                    clientMsgId = "original-id",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                )

            assertTrue(result is SendResult.Delivered)
            assertEquals(listOf("original-id"), sentIds, "Retry must reuse original clientMsgId")
        }

    @Test
    fun flushOutboxDeletesSucceededMessagesAndLeavesFailedOnes() =
        runTest {
            val platform = TestChatPlatform()
            val msg1 = UserMessage(agentId = "agent-1", clientMsgId = "m-1", text = TextOrSealed.Clear("ok"))
            val msg2 = UserMessage(agentId = "agent-1", clientMsgId = "m-2", text = TextOrSealed.Clear("fail-500"))
            platform.putOutbox("relay-1", msg1, 1000L)
            platform.putOutbox("relay-1", msg2, 2000L)

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { false },
                    requestWs = { WsReply.NotConnected },
                    httpSendMessage = { msg ->
                        if (msg.clientMsgId == "m-1") {
                            ApiResult.Ok(JsonObject(emptyMap()))
                        } else {
                            ApiResult.Http(500, "error")
                        }
                    },
                    newId = { "id" },
                    now = { 1000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )

            val allDone = policy.flushOutbox("relay-1")

            assertFalse(allDone, "flushOutbox returns false if any message failed to send")
            assertFalse(platform.outbox.containsKey("m-1"), "Succeeded message m-1 must be deleted")
            assertTrue(platform.outbox.containsKey("m-2"), "Failed message m-2 must remain in outbox")
        }

    @Test
    fun retryAfterFailedSendPreservesAttachmentsAndDeliveryOptions() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())
            val sentMessages = mutableListOf<UserMessage>()
            var failFirst = true

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { true },
                    requestWs = { env ->
                        val userMsg = env.body<UserMessage>()
                        sentMessages.add(userMsg)
                        if (failFirst) {
                            failFirst = false
                            WsReply.Error(ErrorCodes.AGENT_OFFLINE, "offline")
                        } else {
                            val ack = UserMessageAck(clientMsgId = userMsg.clientMsgId, disposition = "accepted")
                            WsReply.Ok(Envelope.of("ack", ack, re = env.id))
                        }
                    },
                    httpSendMessage = { ApiResult.Ok(JsonObject(emptyMap())) },
                    newId = { "retry-att-id" },
                    now = { 1000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )

            val att = AttachmentRef(blobId = "b-1", name = "photo.png", mime = "image/png", size = 1234L)
            val firstRes =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "/deploy",
                    attachments = listOf(att),
                    delivery = Delivery.STEER,
                    method = DeliveryMethod.INTERACTIVE,
                    asCommand = true,
                )
            assertTrue(firstRes is SendResult.Failed)
            assertFalse(platform.outbox.containsKey("retry-att-id"))

            val retryRes =
                policy.retry(
                    agentId = "agent-1",
                    clientMsgId = "retry-att-id",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                )
            assertTrue(retryRes is SendResult.Delivered)
            assertEquals(2, sentMessages.size)
            val retried = sentMessages.last()
            assertEquals("retry-att-id", retried.clientMsgId)
            assertEquals(listOf(att), retried.attachments)
            assertEquals(Delivery.STEER, retried.delivery)
            assertEquals(DeliveryMethod.INTERACTIVE, retried.method)
            assertTrue(retried.asCommand)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun httpOkTransitionsLocalBubbleToAckSoExpiryDoesNotMarkFailed() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())
            var fakeNow = 1_000L

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { false },
                    requestWs = { WsReply.NotConnected },
                    httpSendMessage = { ApiResult.Ok(JsonObject(emptyMap())) },
                    newId = { "msg-http-ok" },
                    now = { fakeNow },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )

            val result =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "hello http",
                )

            assertTrue(result is SendResult.Delivered)
            val bubble = state.value.items.filterIsInstance<UserMsg>().single()
            assertEquals("ack:msg-http-ok", bubble.key)
            assertFalse(bubble.failed)

            fakeNow = 35_000L
            advanceTimeBy(31_000L)
            advanceUntilIdle()

            val afterTimeout = state.value.items.filterIsInstance<UserMsg>().single()
            assertEquals("ack:msg-http-ok", afterTimeout.key)
            assertFalse(afterTimeout.failed, "Acked HTTP message must not expire as failed after 30s")
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun wsOkWithNullAckTransitionsLocalBubbleToAckSoExpiryDoesNotMarkFailed() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())
            var fakeNow = 1_000L

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { true },
                    requestWs = { env ->
                        // Empty payload cannot decode as UserMessageAck -> ack == null branch.
                        WsReply.Ok(Envelope.of("ack", JsonObject(emptyMap()), re = env.id))
                    },
                    httpSendMessage = { ApiResult.Ok(JsonObject(emptyMap())) },
                    newId = { "msg-ws-null-ack" },
                    now = { fakeNow },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )

            val result =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "hello ws",
                )

            assertTrue(result is SendResult.Delivered)
            assertEquals(null, result.ack)
            val bubble = state.value.items.filterIsInstance<UserMsg>().single()
            assertEquals("ack:msg-ws-null-ack", bubble.key)
            assertFalse(bubble.failed)

            fakeNow = 35_000L
            advanceTimeBy(31_000L)
            advanceUntilIdle()

            val afterTimeout = state.value.items.filterIsInstance<UserMsg>().single()
            assertEquals("ack:msg-ws-null-ack", afterTimeout.key)
            assertFalse(afterTimeout.failed, "Acked WS message with null body must not expire as failed after 30s")
        }

    @Test
    fun queuedSendClearsWorkingUnlessOtherAckedPendingMessagesExist() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { false },
                    requestWs = { WsReply.NotConnected },
                    httpSendMessage = { ApiResult.Network(RuntimeException("offline")) },
                    newId = { "msg-queued-1" },
                    now = { 1_000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )

            val firstRes =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "queued alone",
                )

            assertEquals(SendResult.Queued, firstRes)
            assertFalse(state.value.working, "Queued send without acked bubbles must clear working")

            // When another non-failed ack: message is already pending, working stays true.
            state.value =
                ChatState(
                    items =
                        listOf(
                            UserMsg(
                                key = "ack:prior-msg",
                                text = "prior",
                                at = 500L,
                                clientMsgId = "prior-msg",
                                failed = false,
                            ),
                        ),
                    working = true,
                )
            val secondRes =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "queued alongside acked",
                )

            assertEquals(SendResult.Queued, secondRes)
            assertTrue(state.value.working, "Queued send should preserve working when another ack: bubble is pending")
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun retryRefreshesTimestampAndRestoresLocalKey() =
        runTest {
            val platform = TestChatPlatform()
            var fakeNow = 1_000L
            val origMsg = UserMessage(agentId = "agent-1", clientMsgId = "msg-retry-1", text = dev.j3pf.rp.protocol.TextOrSealed.of("retry me"))
            platform.putOutbox("relay-1", origMsg, fakeNow)

            val state =
                MutableStateFlow(
                    ChatState(
                        items =
                            listOf(
                                UserMsg(
                                    key = "ack:msg-retry-1",
                                    text = "retry me",
                                    at = 1_000L,
                                    clientMsgId = "msg-retry-1",
                                    failed = true,
                                ),
                            ),
                        working = false,
                    ),
                )

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { false },
                    requestWs = { WsReply.NotConnected },
                    httpSendMessage = { ApiResult.Http(500, "temporary") },
                    newId = { "unused" },
                    now = { fakeNow },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )

            fakeNow = 50_000L
            val retryResult =
                policy.retry(
                    agentId = "agent-1",
                    clientMsgId = "msg-retry-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                )

            assertEquals(SendResult.Queued, retryResult)
            val refreshed = state.value.items.filterIsInstance<UserMsg>().single()
            assertEquals("local:msg-retry-1", refreshed.key)
            assertEquals(50_000L, refreshed.at)
            assertFalse(refreshed.failed)
            assertTrue("retry me" in state.value.localSent)

            // Advancing 10s (total 60s from original send, 10s from retry) must NOT expire the refreshed bubble.
            fakeNow = 60_000L
            advanceTimeBy(10_000L)
            assertFalse(state.value.items.filterIsInstance<UserMsg>().single().failed)

            // Once 30s elapses from the retry timestamp, it expires cleanly.
            fakeNow = 81_000L
            advanceTimeBy(21_000L)
            advanceUntilIdle()
            assertTrue(state.value.items.filterIsInstance<UserMsg>().single().failed)
        }

    @Test
    fun httpOkWithRejectedAckDeletesOutboxMarksLocalFailedAndReturnsFailed() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { false },
                    requestWs = { WsReply.NotConnected },
                    httpSendMessage = { msg ->
                        ApiResult.Ok(
                            JsonObject(
                                mapOf(
                                    "clientMsgId" to JsonPrimitive(msg.clientMsgId),
                                    "disposition" to JsonPrimitive("rejected"),
                                    "error" to JsonPrimitive("agent_blocked"),
                                ),
                            ),
                        )
                    },
                    newId = { "msg-http-rej" },
                    now = { 1_000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )

            val result =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "hello",
                )

            assertTrue(result is SendResult.Failed, "HTTP 200 rejected ack must return SendResult.Failed, got $result")
            assertEquals("agent_blocked", result.reason)
            assertFalse(platform.outbox.containsKey("msg-http-rej"), "Outbox must be deleted on HTTP rejected ack")
            val bubble = state.value.items.filterIsInstance<UserMsg>().single()
            assertTrue(bubble.failed, "Local bubble must be marked failed on HTTP rejected ack")
            assertFalse(state.value.working)
        }

    @Test
    fun httpOkWithAcceptedAckReturnsDecodedAck() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { false },
                    requestWs = { WsReply.NotConnected },
                    httpSendMessage = { msg ->
                        ApiResult.Ok(
                            JsonObject(
                                mapOf(
                                    "clientMsgId" to JsonPrimitive(msg.clientMsgId),
                                    "disposition" to JsonPrimitive("queued"),
                                    "method" to JsonPrimitive("api"),
                                ),
                            ),
                        )
                    },
                    newId = { "msg-http-ack" },
                    now = { 1_000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )

            val result =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "hello",
                )

            assertTrue(result is SendResult.Delivered)
            assertEquals("queued", result.ack?.disposition)
            assertEquals("api", result.ack?.method)
            assertFalse(platform.outbox.containsKey("msg-http-ack"))
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun sendCancellationAfterPutOutboxEnqueuesBackgroundSendAndRethrows() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())
            val httpStarted = CompletableDeferred<Unit>()
            val neverCompletes = CompletableDeferred<ApiResult<JsonObject>>()

            val policy =
                ChatDeliveryPolicy(
                    scope = backgroundScope,
                    platform = platform,
                    isWsConnected = { false },
                    requestWs = { WsReply.NotConnected },
                    httpSendMessage = {
                        httpStarted.complete(Unit)
                        neverCompletes.await()
                    },
                    newId = { "msg-cancelled" },
                    now = { 1_000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                )

            var caughtCancellation = false
            val sendJob =
                launch {
                    try {
                        policy.send(
                            agentId = "agent-1",
                            getState = { state.value },
                            updateState = { transform -> state.update(transform) },
                            text = "leaving mid-send",
                        )
                    } catch (e: CancellationException) {
                        caughtCancellation = true
                        throw e
                    }
                }

            httpStarted.await()
            runCurrent()
            sendJob.cancelAndJoin()

            assertTrue(caughtCancellation, "CancellationException must propagate")
            assertTrue(platform.outbox.containsKey("msg-cancelled"), "Outbox item must still exist")
            assertTrue(platform.backgroundEnqueued, "Leaving mid-send must enqueue background send so outbox is not stranded")
        }

    @Test
    fun flushOutboxPrunesPoisonedItemAfterMaxAttempts() =
        runTest {
            val platform = TestChatPlatform()
            val msg = UserMessage(agentId = "agent-1", clientMsgId = "poison-1", text = dev.j3pf.rp.protocol.TextOrSealed.of("stuck"))
            platform.putOutbox("relay-1", msg, 1_000L)
            var bumpCalls = 0

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { false },
                    requestWs = { WsReply.NotConnected },
                    httpSendMessage = { ApiResult.Http(500, "permanent server blowup") },
                    newId = { "id" },
                    now = { 1_000L },
                    sealText = { _, text, _ -> dev.j3pf.rp.protocol.TextOrSealed.Clear(text) },
                    bumpOutboxAttempt = {
                        bumpCalls++
                        bumpCalls
                    },
                )

            repeat(7) { attempt ->
                assertFalse(policy.flushOutbox("relay-1"), "Attempt ${attempt + 1} should remain pending")
                assertTrue(platform.outbox.containsKey("poison-1"))
            }
            // 8th attempt reaches cap and prunes the poisoned outbox row
            assertTrue(policy.flushOutbox("relay-1"), "8th attempt must prune poisoned item and return allDone=true")
            assertFalse(platform.outbox.containsKey("poison-1"), "Poisoned item must be pruned after 8 attempts")
            assertEquals(8, bumpCalls)
        }

    @Test
    fun sendFailsClosedWhenSealTextResultRefusesWithoutWritingOutboxOrSending() =
        runTest {
            val platform = TestChatPlatform()
            var wsCalls = 0
            var httpCalls = 0
            var state = ChatState()
            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { true },
                    requestWs = {
                        wsCalls++
                        WsReply.NotConnected
                    },
                    httpSendMessage = {
                        httpCalls++
                        ApiResult.Ok(Unit)
                    },
                    newId = { "c-refused" },
                    now = { 1_000L },
                    sealTextResult = { _, _, _ -> TextSealResult.Refused("fingerprint mismatch") },
                )

            val result =
                policy.send(
                    agentId = "agent-1",
                    getState = { state },
                    updateState = { transform -> state = transform(state) },
                    text = "top secret",
                )

            assertEquals(SendResult.Failed("fingerprint mismatch"), result)
            assertTrue(platform.outbox.isEmpty(), "Refused send must never persist plaintext to outbox")
            assertEquals(0, wsCalls, "Refused send must never transmit over WebSocket")
            assertEquals(0, httpCalls, "Refused send must never transmit over HTTP")
            assertTrue(state.items.isEmpty(), "Refused send must not insert an optimistic local message")
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun flushOutboxRetainsRejectedAckWithoutHandlerEmitsRejectionAndPrunesAtMaxAttempts() =
        runTest {
            val platform = TestChatPlatform()
            val msg = UserMessage(agentId = "agent-1", clientMsgId = "rej-1", text = TextOrSealed.Clear("hello"))
            platform.putOutbox("relay-1", msg, 1_000L)
            val observedRejections = mutableListOf<UserMessageAck>()

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { false },
                    requestWs = { WsReply.NotConnected },
                    httpSendMessage = { m ->
                        ApiResult.Ok(
                            JsonObject(
                                mapOf(
                                    "clientMsgId" to JsonPrimitive(m.clientMsgId),
                                    "disposition" to JsonPrimitive("rejected"),
                                    "error" to JsonPrimitive("agent_busy"),
                                ),
                            ),
                        )
                    },
                    newId = { "id" },
                    now = { 1_000L },
                    maxOutboxAttempts = 3,
                )

            val collector = launch { policy.rejectedOutboxAcks.collect { observedRejections += it } }
            runCurrent()
            try {
                // Attempts 1 & 2: must NOT silently delete outbox entry or report allDone=true
                assertFalse(policy.flushOutbox("relay-1"))
                assertTrue(platform.outbox.containsKey("rej-1"))
                assertFalse(policy.flushOutbox("relay-1"))
                assertTrue(platform.outbox.containsKey("rej-1"))

                // Attempt 3 reaches maxOutboxAttempts and prunes the entry
                assertTrue(policy.flushOutbox("relay-1"))
                assertFalse(platform.outbox.containsKey("rej-1"))

                runCurrent()
                assertEquals(3, observedRejections.size)
                assertTrue(observedRejections.all { it.clientMsgId == "rej-1" && it.isFailure && it.error == "agent_busy" })
            } finally {
                collector.cancelAndJoin()
            }
        }

    @Test
    fun flushOutboxNotifiesOnOutboxRejectedBeforeRemovingAndDeletesAcceptedAcksNormally() =
        runTest {
            val platform = TestChatPlatform()
            val rejectedMsg = UserMessage(agentId = "agent-1", clientMsgId = "rej-2", text = TextOrSealed.Clear("bad"))
            val acceptedMsg = UserMessage(agentId = "agent-1", clientMsgId = "ok-2", text = TextOrSealed.Clear("good"))
            platform.putOutbox("relay-1", rejectedMsg, 1_000L)
            platform.putOutbox("relay-1", acceptedMsg, 2_000L)

            val callbacks = mutableListOf<Pair<UserMessage, UserMessageAck>>()
            var stillInOutboxDuringCallback = false

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { false },
                    requestWs = { WsReply.NotConnected },
                    httpSendMessage = { m ->
                        if (m.clientMsgId == "rej-2") {
                            ApiResult.Ok(
                                JsonObject(
                                    mapOf(
                                        "clientMsgId" to JsonPrimitive(m.clientMsgId),
                                        "disposition" to JsonPrimitive("rejected"),
                                        "error" to JsonPrimitive("interactive_unavailable"),
                                    ),
                                ),
                            )
                        } else {
                            ApiResult.Ok(
                                JsonObject(
                                    mapOf(
                                        "clientMsgId" to JsonPrimitive(m.clientMsgId),
                                        "disposition" to JsonPrimitive("accepted"),
                                    ),
                                ),
                            )
                        }
                    },
                    newId = { "id" },
                    now = { 1_000L },
                    onOutboxRejected = { msg, ack ->
                        stillInOutboxDuringCallback = platform.outbox.containsKey(msg.clientMsgId)
                        callbacks += msg to ack
                    },
                )

            assertTrue(policy.flushOutbox("relay-1"))
            assertTrue(stillInOutboxDuringCallback, "Outbox entry must be deleted only after onOutboxRejected completes")
            assertEquals(1, callbacks.size)
            assertEquals("rej-2", callbacks.single().first.clientMsgId)
            assertEquals("interactive_unavailable", callbacks.single().second.error)
            assertTrue(platform.outbox.isEmpty())
        }

    @Test
    fun wsNotFoundFailsFastWithoutRetryOrHttpFallback() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())
            var wsCalls = 0
            var httpCalls = 0
            val delays = mutableListOf<Long>()

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { true },
                    requestWs = {
                        wsCalls++
                        WsReply.Error(ErrorCodes.NOT_FOUND, "agent gone")
                    },
                    httpSendMessage = {
                        httpCalls++
                        ApiResult.Ok(JsonObject(emptyMap()))
                    },
                    newId = { "msg-nf" },
                    now = { 1_000L },
                    delayMs = { delays += it },
                )

            val result =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "hello",
                )

            assertTrue(result is SendResult.Failed)
            assertEquals("agent gone", result.reason)
            assertEquals(1, wsCalls, "WS NOT_FOUND must fail fast without retrying 3 times")
            assertEquals(0, httpCalls, "WS NOT_FOUND must not fall back to HTTP")
            assertFalse(platform.outbox.containsKey("msg-nf"))
            assertTrue(delays.none { it == 1000L }, "Must not sleep on terminal NOT_FOUND")
        }

    @Test
    fun wsDeliverySkipsTrailingDelayAfterFinalAttemptBeforeHttpFallback() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())
            var wsCalls = 0
            var httpCalls = 0
            val retryDelays = mutableListOf<Long>()

            val policy =
                ChatDeliveryPolicy(
                    scope = backgroundScope,
                    platform = platform,
                    isWsConnected = { true },
                    requestWs = {
                        wsCalls++
                        WsReply.Timeout
                    },
                    httpSendMessage = {
                        httpCalls++
                        ApiResult.Ok(JsonObject(emptyMap()))
                    },
                    newId = { "msg-delay" },
                    now = { 1_000L },
                    delayMs = { ms ->
                        if (ms == 1000L) retryDelays += ms
                    },
                )

            val result =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "hello",
                )

            assertTrue(result is SendResult.Delivered)
            assertEquals(3, wsCalls)
            assertEquals(1, httpCalls)
            assertEquals(listOf(1000L, 1000L), retryDelays, "Should sleep only between WS attempts, not after final attempt")
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun optimisticExpiryTimerUses30001MsMatchingStrictGreaterThanBoundary() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())
            val startNow = 10_000L

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { false },
                    requestWs = { WsReply.NotConnected },
                    httpSendMessage = { ApiResult.Network(RuntimeException("offline")) },
                    newId = { "msg-boundary" },
                    now = { startNow + testScheduler.currentTime },
                )

            val res =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "boundary",
                )
            assertEquals(SendResult.Queued, res)
            assertFalse(state.value.items.filterIsInstance<UserMsg>().single().failed)

            advanceUntilIdle()
            assertTrue(
                state.value.items.filterIsInstance<UserMsg>().single().failed,
                "Optimistic send must expire when its scheduled timer fires past strict > 30_000ms boundary",
            )
        }

    @Test
    fun http408IsRetryableInDeliverAndFlushOutbox() =
        runTest {
            val platform = TestChatPlatform()
            val state = MutableStateFlow(ChatState())

            val policy =
                ChatDeliveryPolicy(
                    scope = backgroundScope,
                    platform = platform,
                    isWsConnected = { false },
                    requestWs = { WsReply.NotConnected },
                    httpSendMessage = { ApiResult.Http(408, "request timeout") },
                    newId = { "msg-408" },
                    now = { 1_000L },
                    maxOutboxAttempts = 3,
                )

            val res =
                policy.send(
                    agentId = "agent-1",
                    getState = { state.value },
                    updateState = { transform -> state.update(transform) },
                    text = "timeout test",
                )
            assertEquals(SendResult.Queued, res, "HTTP 408 must queue instead of failing permanently")
            assertTrue(platform.outbox.containsKey("msg-408"), "Outbox must retain message on HTTP 408")

            assertFalse(policy.flushOutbox("relay-1"), "HTTP 408 in flushOutbox must remain pending until max attempts")
            assertTrue(platform.outbox.containsKey("msg-408"))
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun outboxAttemptCounterIsClearedOnWsOkWsErrorHttp4xxAndRemoveLocal() =
        runTest {
            val platform = TestChatPlatform()
            var wsReply: WsReply = WsReply.NotConnected
            var wsConnected = false
            var httpReply: ApiResult<*> = ApiResult.Http(500, "err")

            val policy =
                ChatDeliveryPolicy(
                    scope = this,
                    platform = platform,
                    isWsConnected = { wsConnected },
                    requestWs = { wsReply },
                    httpSendMessage = { httpReply },
                    newId = { "id" },
                    now = { 1_000L },
                    maxOutboxAttempts = 2,
                )

            suspend fun seedWithOnePriorFailure(id: String) {
                val msg = UserMessage(agentId = "agent-1", clientMsgId = id, text = TextOrSealed.Clear("hi"))
                platform.putOutbox("relay-1", msg, 1_000L)
                httpReply = ApiResult.Http(500, "err")
                assertFalse(policy.flushOutbox("relay-1")) // in-memory attempts[id] = 1
            }

            suspend fun assertFreshAttemptBudget(id: String) {
                val msg = UserMessage(agentId = "agent-1", clientMsgId = id, text = TextOrSealed.Clear("hi"))
                platform.putOutbox("relay-1", msg, 2_000L)
                httpReply = ApiResult.Http(500, "err")
                // If attempts[id] was NOT cleared, this 1st failure would hit maxOutboxAttempts=2 and prune immediately!
                assertFalse(policy.flushOutbox("relay-1"), "Cleared attempt counter for $id must allow fresh budget")
                assertTrue(platform.outbox.containsKey(id))
                platform.deleteOutbox(id)
            }

            // 1. WS Ok deletion clears attempt counter
            seedWithOnePriorFailure("id-ws-ok")
            wsConnected = true
            wsReply = WsReply.Ok(Envelope.of("ack", UserMessageAck("id-ws-ok", "accepted"), re = "id"))
            policy.deliver(platform.outbox["id-ws-ok"]!!) {}
            wsConnected = false
            assertFreshAttemptBudget("id-ws-ok")

            // 2. WS permanent error deletion clears attempt counter
            seedWithOnePriorFailure("id-ws-err")
            wsConnected = true
            wsReply = WsReply.Error(ErrorCodes.AGENT_OFFLINE, "offline")
            policy.deliver(platform.outbox["id-ws-err"]!!) {}
            wsConnected = false
            assertFreshAttemptBudget("id-ws-err")

            // 3. HTTP 4xx deletion clears attempt counter
            seedWithOnePriorFailure("id-http-4xx")
            httpReply = ApiResult.Http(404, "gone")
            policy.deliver(platform.outbox["id-http-4xx"]!!) {}
            assertFreshAttemptBudget("id-http-4xx")

            // 4. removeLocal clears attempt counter
            seedWithOnePriorFailure("id-remove")
            policy.removeLocal("id-remove") {}
            advanceUntilIdle()
            assertFreshAttemptBudget("id-remove")
        }
}
