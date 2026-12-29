package dev.j3pf.rp.ui.shared

import dev.j3pf.rp.data.chat.HeldDraftNotices
import dev.j3pf.rp.data.db.InMemoryHeldDraftStore
import dev.j3pf.rp.data.db.KeyValueAgentSeenStore
import dev.j3pf.rp.data.db.KeyValueChatQueueStore
import dev.j3pf.rp.data.db.KeyValueDraftStore
import dev.j3pf.rp.data.db.KeyValueHeldDraftStore
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.ports.BiometricAuthResult
import dev.j3pf.rp.data.ports.BiometricAuthorizer
import dev.j3pf.rp.data.ports.HeldDraftRecord
import dev.j3pf.rp.data.secure.EncryptedKeyValueSecretStore
import dev.j3pf.rp.data.secure.InMemorySecretKeyValueBacking
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.protocol.AgentHistory
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Delivery
import dev.j3pf.rp.protocol.Entry
import dev.j3pf.rp.protocol.EntryKind
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.UserMessage
import dev.j3pf.rp.protocol.UserMessageAck
import dev.j3pf.rp.ui.chat.DeliveryChoice
import dev.j3pf.rp.ui.chat.MessageQueueHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Phase1ResilienceTest {
    private fun sampleSession() =
        Session(
            relayId = "relay-1",
            relayUrl = "https://relay.example.com",
            relayName = "Test",
            deviceId = "dev-ios-1",
            deviceToken = "tok-1",
            pushKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        )

    private fun userEntry(
        eid: String,
        text: String,
    ) = Entry(
        eid = eid,
        kind = EntryKind.USER,
        msg = buildJsonObject { put("content", JsonPrimitive(text)) },
    )

    @Test
    fun failedSendRestoresDraftOnIosAndNeverAutoResends() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking()).apply { save(sampleSession()) }
        val sentMessages = mutableListOf<UserMessage>()
        lateinit var controller: SharedAppController
        controller =
            SharedAppController(
                scope = scope,
                secrets = secrets,
                isSocketConnected = { true },
                sendSocketText = { raw ->
                    val env = Envelope.parse(raw)
                    if (env.t == MsgType.USER_MESSAGE) {
                        val msg = env.body<UserMessage>()
                        sentMessages += msg
                        val ack =
                            UserMessageAck(
                                clientMsgId = msg.clientMsgId,
                                disposition = "rejected",
                                error = "server_rejected",
                            )
                        controller.wsClient.onText(Envelope.of(MsgType.USER_MESSAGE_ACK, ack, re = env.id).encode())
                    }
                    true
                },
                connState = MutableStateFlow(ConnState.Connected),
            )

        val session = controller.chatSessions.open("m1:a1")
        var restoredFromCallback: String? = null
        controller.setDraft("m1:a1", "Important prompt")
        controller.sendChatMessage(
            session = session,
            text = "Important prompt",
            choice = DeliveryChoice.AUTO,
            workingDelivery = Delivery.FOLLOW_UP,
            working = false,
            onSent = { controller.setDraft("m1:a1", "") },
            onRestoreDraft = { restoredFromCallback = it },
        )

        assertEquals(1, sentMessages.size, "Must never auto-resend after failure")
        assertEquals("Important prompt", controller.getDraft("m1:a1"))
        assertEquals("Important prompt", restoredFromCallback)
        assertTrue(controller.actionMessage.value?.contains(HeldDraftNotices.DELIVERY_FAILED) == true)
    }

    @Test
    fun reconnectHistoryReconcilesLostHeldDrafts() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking()).apply { save(sampleSession()) }
        val conn = MutableStateFlow<ConnState>(ConnState.Connected)
        val heldStore = InMemoryHeldDraftStore()
        val controller =
            SharedAppController(
                scope = scope,
                secrets = secrets,
                isSocketConnected = { false },
                sendSocketText = { false },
                connState = conn,
                heldDraftStore = heldStore,
            )

        val session = controller.chatSessions.open("m1:a1")
        // Send while transport is dropped -> SendResult.Queued keeps message in outbox and marks held draft lost = true.
        controller.sendChatMessage(
            session = session,
            text = "queued in outbox",
            choice = DeliveryChoice.AUTO,
            workingDelivery = Delivery.FOLLOW_UP,
            working = false,
            onSent = { controller.setDraft("m1:a1", "") },
        )

        // While the item is still pending in outbox, snapshot arrival defers restore to avoid duplicate sends.
        val missingSnapshot =
            AgentHistory(
                agentId = "m1:a1",
                epoch = "e1",
                entries = listOf(userEntry("u0", "older msg")),
            )
        controller.wsClient.onText(Envelope.of(MsgType.AGENT_HISTORY, missingSnapshot).encode())
        assertEquals("", controller.getDraft("m1:a1"))
        assertEquals(null, controller.actionMessage.value)

        // A lost held draft no longer in outbox (e.g. dropped mid-flight / outbox exhausted) restores on missing snapshot.
        runBlocking {
            heldStore.put(
                HeldDraftRecord(
                    relayId = "relay-1",
                    agentId = "m1:a1",
                    clientMsgId = "cm-dropped-midflight",
                    text = "check migrations",
                    baselineUserMsgCount = 0,
                    createdAt = 100L,
                    lost = true,
                ),
            )
        }
        controller.wsClient.onText(Envelope.of(MsgType.AGENT_HISTORY, missingSnapshot).encode())

        assertEquals("check migrations", controller.getDraft("m1:a1"))
        assertEquals(HeldDraftNotices.UNCONFIRMED_RESTORED, controller.actionMessage.value)

        // Send again while disconnected, then snapshot arrives WITH the message -> drop silently.
        controller.consumeActionMessage()
        controller.setDraft("m1:a1", "")
        controller.sendChatMessage(
            session = session,
            text = "confirmed msg",
            choice = DeliveryChoice.AUTO,
            workingDelivery = Delivery.FOLLOW_UP,
            working = false,
            onSent = { controller.setDraft("m1:a1", "") },
        )
        val arrivedSnapshot =
            AgentHistory(
                agentId = "m1:a1",
                epoch = "e1",
                entries =
                    listOf(
                        userEntry("u0", "older msg"),
                        userEntry("u1", "confirmed msg"),
                    ),
            )
        controller.wsClient.onText(Envelope.of(MsgType.AGENT_HISTORY, arrivedSnapshot).encode())

        assertEquals("", controller.getDraft("m1:a1"))
        assertEquals(null, controller.actionMessage.value)
    }

    @Test
    fun persistedQueueAndSafeStopRescueItemsInOrderAndSuppressAutoFlush() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking()).apply { save(sampleSession()) }
        val persistenceBacking = InMemorySecretKeyValueBacking()
        val sentTypes = mutableListOf<String>()

        val controller1 =
            SharedAppController(
                scope = scope,
                secrets = secrets,
                isSocketConnected = { true },
                sendSocketText = { raw ->
                    sentTypes += Envelope.parse(raw).t
                    true
                },
                connState = MutableStateFlow(ConnState.Connected),
                draftStore = KeyValueDraftStore(persistenceBacking),
                heldDraftStore = KeyValueHeldDraftStore(persistenceBacking),
                agentSeenStore = KeyValueAgentSeenStore(persistenceBacking),
                chatQueueStore = KeyValueChatQueueStore(persistenceBacking),
            )

        controller1.enqueueChatMessage("m1:a1", "step 1")
        controller1.enqueueChatMessage("m1:a1", "step 2")
        controller1.setDraft("m1:a1", "typing step 3")
        // Dispose flushes debounced draft writes immediately before process teardown.
        controller1.dispose()

        // Re-create controller over the same backing (simulates iOS restart or leaving ChatScreen).
        val controller2 =
            SharedAppController(
                scope = scope,
                secrets = secrets,
                isSocketConnected = { true },
                sendSocketText = { raw ->
                    sentTypes += Envelope.parse(raw).t
                    true
                },
                connState = MutableStateFlow(ConnState.Connected),
                draftStore = KeyValueDraftStore(persistenceBacking),
                heldDraftStore = KeyValueHeldDraftStore(persistenceBacking),
                agentSeenStore = KeyValueAgentSeenStore(persistenceBacking),
                chatQueueStore = KeyValueChatQueueStore(persistenceBacking),
            )

        val queueFlow = controller2.observeQueuedMessages("m1:a1")
        val draftFlow = controller2.observeDraft("m1:a1")
        assertEquals(listOf("step 1", "step 2"), queueFlow.value)
        assertEquals("typing step 3", draftFlow.value)

        // Safe Stop rescues queued messages in order ahead of current draft, clears queue, and aborts.
        val session = controller2.chatSessions.open("m1:a1")
        sentTypes.clear()
        controller2.safeStopChat(session)

        assertTrue(queueFlow.value.isEmpty())
        assertEquals("step 1\n\nstep 2\n\ntyping step 3", controller2.getDraft("m1:a1"))
        assertTrue(MsgType.AGENT_ABORT in sentTypes)

        // Auto-flush remains suppressed for the aborted turn even if an item were present.
        val idleAgent =
            AgentSummary(
                agentId = "m1:a1",
                machineId = "m1",
                machineName = "PC",
                machineContext = "work",
                machineColor = "#7AA2F7",
                status = "idle",
                online = true,
            )
        sentTypes.clear()
        controller2.flushNextQueuedIfIdle(session, DeliveryChoice.AUTO, idleAgent)
        assertFalse(MsgType.USER_MESSAGE in sentTypes)
    }

    @Test
    fun rescueAllAheadOfDraftPreservesOrderAndHandlesEmptyCases() {
        assertEquals("a\n\nb", MessageQueueHelper.rescueAllAheadOfDraft(listOf("a", "b"), ""))
        assertEquals("a\n\nb\n\nc", MessageQueueHelper.rescueAllAheadOfDraft(listOf("a", "b"), "c"))
        assertEquals("only draft", MessageQueueHelper.rescueAllAheadOfDraft(emptyList(), "only draft"))
    }

    @Test
    fun keyValueSettingsStorePersistsShowThinkingByDefault() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val backing = InMemorySecretKeyValueBacking()
        val store1 = KeyValueSettingsStore(backing)
        assertFalse(store1.state.value.showThinkingByDefault)

        scope.launch { store1.setShowThinkingByDefault(true) }
        assertTrue(store1.state.value.showThinkingByDefault)

        val store2 = KeyValueSettingsStore(backing)
        assertTrue(store2.state.value.showThinkingByDefault)

        scope.launch { store2.wipe() }
        assertFalse(store2.state.value.showThinkingByDefault)
        assertNotNull(store2.settings)
    }

    @Test
    fun queuedSendRespectsBiometricAuthAndPreservesItemOnFailureOrUnavailable() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking()).apply { save(sampleSession()) }
        val queueStore = KeyValueChatQueueStore(InMemorySecretKeyValueBacking())
        val sentEnvelopes = mutableListOf<Envelope>()
        var nextAuthResult = BiometricAuthResult.FAILED
        var authCalls = 0
        val fakeAuth =
            object : BiometricAuthorizer {
                override suspend fun authenticate(reason: String): BiometricAuthResult {
                    authCalls += 1
                    return nextAuthResult
                }

                override suspend fun authenticate(
                    title: String,
                    reason: String,
                ): BiometricAuthResult {
                    authCalls += 1
                    return nextAuthResult
                }
            }

        lateinit var controller: SharedAppController
        controller =
            SharedAppController(
                scope = scope,
                secrets = secrets,
                biometricAuthorizer = fakeAuth,
                isSocketConnected = { true },
                sendSocketText = { raw ->
                    val env = Envelope.parse(raw)
                    sentEnvelopes += env
                    if (env.t == MsgType.USER_MESSAGE) {
                        val msg = env.body<UserMessage>()
                        val ack = UserMessageAck(clientMsgId = msg.clientMsgId, disposition = "accepted")
                        controller.wsClient.onText(Envelope.of(MsgType.USER_MESSAGE_ACK, ack, re = env.id).encode())
                    }
                    true
                },
                connState = MutableStateFlow(ConnState.Connected),
                chatQueueStore = queueStore,
            )

        val autoIdleAgent =
            AgentSummary(
                agentId = "m1:auto",
                machineId = "m1",
                machineName = "PC",
                machineContext = "work",
                machineColor = "#7AA2F7",
                status = "idle",
                online = true,
                gentleMode = "auto",
            )
        val session = controller.chatSessions.open("m1:auto")
        val queueFlow = controller.observeQueuedMessages("m1:auto")
        controller.enqueueChatMessage("m1:auto", "deploy production")
        assertEquals(listOf("deploy production"), queueFlow.value)

        // 1) Auto-flush must NEVER pop or send when auth is required (Auto mode / TYPED).
        sentEnvelopes.clear()
        controller.flushNextQueuedIfIdle(session, DeliveryChoice.AUTO, autoIdleAgent)
        controller.flushNextQueuedIfIdle(session, DeliveryChoice.TYPED, autoIdleAgent.copy(gentleMode = "normal"))
        assertEquals(0, authCalls)
        assertEquals(listOf("deploy production"), queueFlow.value)
        assertEquals(listOf("deploy production"), runBlocking { queueStore.list("relay-1", "m1:auto") })
        assertTrue(sentEnvelopes.none { it.t == MsgType.USER_MESSAGE })

        // 2) sendQueuedMessageNow preserves queued item intact on FAILED and UNAVAILABLE.
        nextAuthResult = BiometricAuthResult.FAILED
        controller.sendQueuedMessageNow(session, 0, DeliveryChoice.AUTO, autoIdleAgent)
        assertEquals(1, authCalls)
        assertEquals(listOf("deploy production"), queueFlow.value)
        assertEquals(listOf("deploy production"), runBlocking { queueStore.list("relay-1", "m1:auto") })
        assertTrue(sentEnvelopes.none { it.t == MsgType.AGENT_ABORT || it.t == MsgType.USER_MESSAGE })

        nextAuthResult = BiometricAuthResult.UNAVAILABLE
        controller.sendQueuedMessageNow(session, 0, DeliveryChoice.AUTO, autoIdleAgent)
        assertEquals(2, authCalls)
        assertEquals(listOf("deploy production"), queueFlow.value)
        assertEquals(listOf("deploy production"), runBlocking { queueStore.list("relay-1", "m1:auto") })
        assertTrue(sentEnvelopes.none { it.t == MsgType.AGENT_ABORT || it.t == MsgType.USER_MESSAGE })

        // 3) When auth succeeds (OK), prompts ONCE (no duplicate prompt), pops queue, and sends.
        nextAuthResult = BiometricAuthResult.OK
        controller.sendQueuedMessageNow(session, 0, DeliveryChoice.AUTO, autoIdleAgent)
        runBlocking {
            withTimeout(5_000) {
                while (sentEnvelopes.none { it.t == MsgType.USER_MESSAGE }) {
                    delay(20)
                }
            }
        }
        assertEquals(3, authCalls, "Must prompt biometric auth exactly once for the OK send")
        assertTrue(queueFlow.value.isEmpty())
        assertTrue(runBlocking { queueStore.list("relay-1", "m1:auto") }.isEmpty())
        val sentMsg = sentEnvelopes.first { it.t == MsgType.USER_MESSAGE }.body<UserMessage>()
        assertEquals("deploy production", sentMsg.text.clearText)
    }
}
