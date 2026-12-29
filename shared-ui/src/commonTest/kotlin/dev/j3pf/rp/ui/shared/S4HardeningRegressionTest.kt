package dev.j3pf.rp.ui.shared

import dev.j3pf.rp.chat.ChatState
import dev.j3pf.rp.chat.UserMsg
import dev.j3pf.rp.client.http.RelayHttpBinaryResponse
import dev.j3pf.rp.client.http.RelayHttpRequest
import dev.j3pf.rp.client.http.RelayHttpResponse
import dev.j3pf.rp.client.http.RelayHttpTransport
import dev.j3pf.rp.data.crypto.DeviceKeyStore
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.crypto.MachinePinStore
import dev.j3pf.rp.data.db.InMemoryChatQueueStore
import dev.j3pf.rp.data.db.InMemoryDraftStore
import dev.j3pf.rp.data.db.InMemoryHeldDraftStore
import dev.j3pf.rp.data.net.ApiResult
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.ports.BiometricAuthResult
import dev.j3pf.rp.data.ports.HeldDraftRecord
import dev.j3pf.rp.data.ports.SecretStore
import dev.j3pf.rp.data.secure.EncryptedKeyValueSecretStore
import dev.j3pf.rp.data.secure.InMemorySecretKeyValueBacking
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Delivery
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.HostFileExportResult
import dev.j3pf.rp.protocol.HostInfo
import dev.j3pf.rp.protocol.HostSpawn
import dev.j3pf.rp.protocol.HostsUpdate
import dev.j3pf.rp.protocol.MachineSummary
import dev.j3pf.rp.protocol.MachinesUpdate
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.protocol.UserMessage
import dev.j3pf.rp.protocol.UserMessageAck
import dev.j3pf.rp.ui.chat.DeliveryChoice
import dev.j3pf.rp.ui.chat.isEffectivelyWorking
import dev.j3pf.rp.ui.util.sha256Hex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class S4HardeningRegressionTest {
    private fun sampleSession(relayId: String = "r-s4") =
        Session(
            relayId = relayId,
            relayUrl = "https://relay.example.com",
            relayName = "Test",
            deviceId = "dev-1",
            deviceToken = "tok-1",
            pushKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
        )

    @Test
    fun defaultBiometricAuthorizerIsFailClosedUnavailable() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val controller = SharedAppController(scope = scope)
            assertEquals(UnavailableBiometricAuthorizer, controller.biometricAuthorizer)
            assertEquals(BiometricAuthResult.UNAVAILABLE, controller.biometricAuthorizer.authenticate("test"))

            val inMemory = createInMemorySocketController(scope = scope)
            assertEquals(UnavailableBiometricAuthorizer, inMemory.biometricAuthorizer)
            controller.dispose()
            inMemory.dispose()
        }

    @Test
    fun appLockUsesMonotonicTimeSourceAndCannotBeBypassedByWallClock() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking()).apply { save(sampleSession()) }
            val settings = KeyValueSettingsStore().apply { setAppLock(true) }
            val testClock = TestTimeSource()
            val controller =
                SharedAppController(
                    scope = scope,
                    secrets = secrets,
                    settingsStore = settings,
                    biometricAuthorizer = PermissiveBiometricAuthorizer,
                    monotonicTimeSource = testClock,
                )
            // Unlock initial cold-start app lock before testing background/foreground timeout.
            controller.unlockApp()
            assertFalse(controller.isAppLocked.value)

            controller.onAppBackgrounded()
            testClock += 10.seconds
            controller.onAppForegrounded()
            assertFalse(controller.isAppLocked.value)

            controller.onAppBackgrounded()
            testClock += 31.seconds
            controller.onAppForegrounded()
            assertTrue(controller.isAppLocked.value)
            controller.dispose()
        }

    @Test
    fun coldStartupMarksUnconfirmedHeldDraftsAsLostForReconnectReconciliation() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking()).apply { save(sampleSession("r-cold")) }
            val heldStore = InMemoryHeldDraftStore()
            heldStore.put(
                HeldDraftRecord(
                    relayId = "r-cold",
                    agentId = "m1:a1",
                    clientMsgId = "c-orphan",
                    text = "survive crash",
                    baselineUserMsgCount = 0,
                    createdAt = 100L,
                    lost = false,
                ),
            )

            val controller =
                SharedAppController(
                    scope = scope,
                    secrets = secrets,
                    heldDraftStore = heldStore,
                )

            val loaded = heldStore.get("c-orphan")
            assertEquals(true, loaded?.lost)
            controller.dispose()
        }

    @Test
    fun setDraftDebouncesRapidEditsAndFlushesOnBackgroundAndDispose() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking()).apply { save(sampleSession("r-deb")) }
            val draftStore = InMemoryDraftStore()
            val controller =
                SharedAppController(
                    scope = scope,
                    secrets = secrets,
                    draftStore = draftStore,
                )
            controller.draftPersistDebounceMs = 80L

            controller.setDraft("m1:a1", "a")
            controller.setDraft("m1:a1", "ab")
            controller.setDraft("m1:a1", "abc")
            // Still inside debounce window -> not persisted yet.
            assertNull(draftStore.get("r-deb", "m1:a1"))

            delay(140L)
            assertEquals("abc", draftStore.get("r-deb", "m1:a1")?.text)

            // Typing then backgrounding flushes immediately without waiting for debounce.
            controller.setDraft("m1:a1", "abcd")
            controller.onAppBackgrounded()
            assertEquals("abcd", draftStore.get("r-deb", "m1:a1")?.text)

            // Typing then disposing flushes immediately.
            controller.setDraft("m1:a1", "abcde")
            controller.dispose()
            assertEquals("abcde", draftStore.get("r-deb", "m1:a1")?.text)
        }

    @Test
    fun sendingAgentsPreventsConcurrentDoubleSendAndReleasesOnCompletion() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking()).apply { save(sampleSession()) }
            val sentPayloads = mutableListOf<String>()
            val controller =
                SharedAppController(
                    scope = scope,
                    secrets = secrets,
                    biometricAuthorizer = PermissiveBiometricAuthorizer,
                    isSocketConnected = { true },
                    sendSocketText = { raw ->
                        val env = Envelope.parse(raw)
                        if (env.t == MsgType.USER_MESSAGE) {
                            sentPayloads += raw
                        }
                        true
                    },
                    connState = MutableStateFlow(ConnState.Connected),
                )
            val session = controller.chatSessions.open("m1:a1")

            controller.sendChatMessage(
                session = session,
                text = "first send",
                choice = DeliveryChoice.AUTO,
                workingDelivery = Delivery.FOLLOW_UP,
                working = false,
            )
            assertTrue("m1:a1" in controller.sendingAgents.value)
            // Concurrent second send while first is in flight is ignored.
            controller.sendChatMessage(
                session = session,
                text = "duplicate send",
                choice = DeliveryChoice.AUTO,
                workingDelivery = Delivery.FOLLOW_UP,
                working = false,
            )
            assertEquals(1, sentPayloads.size)

            // Ack the first message -> sending flag clears.
            val reqEnv = Envelope.parse(sentPayloads.single())
            controller.wsClient.onText(
                Envelope
                    .of(
                        MsgType.USER_MESSAGE_ACK,
                        UserMessageAck(clientMsgId = "c1", disposition = "delivered"),
                        re = reqEnv.id,
                    ).encode(),
            )
            assertFalse("m1:a1" in controller.sendingAgents.value)
            controller.chatSessions.release(session.agentId)
            controller.dispose()
        }

    @Test
    fun exportFileSurfacesErrorWhenPlatformPersistReturnsFalseAndSensitiveClipboardDelegates() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking()).apply { save(sampleSession()) }
            val payloadBytes = "hello export".encodeToByteArray()
            val expectedSha = sha256Hex(payloadBytes)
            var copiedText: String? = null

            val transport =
                object : RelayHttpTransport {
                    override suspend fun execute(request: RelayHttpRequest): ApiResult<RelayHttpResponse> =
                        ApiResult.Ok(RelayHttpResponse(code = 200, body = payloadBytes.decodeToString()))

                    override suspend fun executeBinary(
                        request: RelayHttpRequest,
                        maxBytes: Long,
                    ): ApiResult<RelayHttpBinaryResponse> =
                        ApiResult.Ok(RelayHttpBinaryResponse(code = 200, bytes = payloadBytes, contentType = "text/plain"))
                }

            lateinit var controller: SharedAppController
            controller =
                SharedAppController(
                    scope = scope,
                    secrets = secrets,
                    httpTransport = transport,
                    isSocketConnected = { true },
                    sendSocketText = { raw ->
                        val env = Envelope.parse(raw)
                        if (env.t == MsgType.HOST_FILE_EXPORT && env.id != null) {
                            controller.wsClient.onText(
                                Envelope
                                    .of(
                                        MsgType.HOST_FILE_EXPORT_RESULT,
                                        HostFileExportResult(
                                            blobId = "01JABC1234567890ABCDEFGHJK",
                                            name = "report.txt",
                                            mime = "text/plain",
                                            size = payloadBytes.size.toLong(),
                                            sha256 = expectedSha,
                                        ),
                                        re = env.id,
                                    ).encode(),
                            )
                        }
                        true
                    },
                    connState = MutableStateFlow(ConnState.Connected),
                    onFileDownloadedSuspend = { _, _ -> false },
                    onCopySensitiveTextPlatform = { copiedText = it },
                    computeDispatcher = Dispatchers.Unconfined,
                )

            val agent =
                AgentSummary(
                    agentId = "m1:a1",
                    machineId = "m1",
                    machineName = "PC",
                    cwd = "/repo",
                    status = AgentStatus.IDLE,
                    online = true,
                )
            controller.exportFile(agent, "report.txt")
            assertEquals("No se pudo guardar report.txt en el dispositivo", controller.actionMessage.value)

            assertTrue(controller.copySensitiveText("rp host pair --code ABC123"))
            assertEquals("rp host pair --code ABC123", copiedText)
            controller.dispose()
        }

    @Test
    fun spawnAgentOmitsContinueLastWhenAgyResumeConversationIdIsSelected() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking()).apply { save(sampleSession()) }
            var capturedSpawn: HostSpawn? = null
            lateinit var controller: SharedAppController
            controller =
                SharedAppController(
                    scope = scope,
                    secrets = secrets,
                    isSocketConnected = { true },
                    sendSocketText = { raw ->
                        val env = Envelope.parse(raw)
                        if (env.t == MsgType.HOST_SPAWN && env.id != null) {
                            capturedSpawn = env.body<HostSpawn>()
                            controller.wsClient.onText(
                                Envelope.of(MsgType.HOST_SPAWNED, RpJson.parseToJsonElement("{}"), re = env.id).encode(),
                            )
                        }
                        true
                    },
                    connState = MutableStateFlow(ConnState.Connected),
                )

            controller.wsClient.onText(
                Envelope
                    .of(
                        MsgType.MACHINES_UPDATE,
                        MachinesUpdate(listOf(MachineSummary(machineId = "m1", name = "PC", hostOnline = true))),
                    ).encode(),
            )
            controller.wsClient.onText(
                Envelope
                    .of(
                        MsgType.HOSTS_UPDATE,
                        HostsUpdate(
                            listOf(
                                HostInfo(
                                    machineId = "m1",
                                    online = true,
                                    roots = listOf("/repo"),
                                    launchers = listOf("agy"),
                                    defaultLauncher = "agy",
                                ),
                            ),
                        ),
                    ).encode(),
            )
            controller.pickNewAgentMachine("m1")
            controller.updateNewAgentForm {
                it.copy(
                    path = "/repo",
                    launcher = "agy",
                    continueLast = true,
                    agyResumeConversationId = "conv-42",
                )
            }
            controller.createNewAgent()

            assertNull(capturedSpawn?.continueLast)
            assertEquals("conv-42", capturedSpawn?.resumeConversationId)
            controller.dispose()
        }

    @Test
    fun logoutClearsPersistedMachinePinsInSecretStore() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val delegate = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking()).apply { save(sampleSession()) }
            val deviceKeys = mutableMapOf<String, String>()
            val secrets =
                object : SecretStore by delegate, MachinePinStore by delegate, DeviceKeyStore {
                    override fun readDeviceKey(tag: String): String? = deviceKeys[tag]

                    override fun writeDeviceKey(
                        tag: String,
                        value: String,
                    ) {
                        deviceKeys[tag] = value
                    }
                }
            val validKeyId = "0123456789abcdefABCDEF"
            secrets.saveMachinePins(mapOf("m1" to validKeyId))
            val controller =
                SharedAppController(
                    scope = scope,
                    secrets = secrets,
                )
            try {
                assertEquals(mapOf("m1" to validKeyId), E2eContentHub.pinnedMachineKeys())

                controller.logout()
                delay(10)
                assertTrue(secrets.loadMachinePins().isEmpty())
                assertTrue(E2eContentHub.pinnedMachineKeys().isEmpty())
            } finally {
                controller.dispose()
                E2eContentHub.reset()
            }
        }

    @Test
    fun isEffectivelyWorkingReconcilesStatusSendingAndPendingLocalMessages() {
        assertTrue(isEffectivelyWorking(AgentStatus.WORKING, hasActiveWork = false))
        assertTrue(isEffectivelyWorking(AgentStatus.IDLE, hasActiveWork = true))
        assertFalse(isEffectivelyWorking(AgentStatus.IDLE, hasActiveWork = false))

        val idleAgent =
            AgentSummary(
                agentId = "m1:a1",
                machineId = "m1",
                machineName = "PC",
                status = AgentStatus.IDLE,
                online = true,
            )
        assertTrue(isEffectivelyWorking(idleAgent, ChatState(working = false), sending = true))
        assertFalse(isEffectivelyWorking(idleAgent, ChatState(working = true), sending = false))
        val pendingChat =
            ChatState(
                working = true,
                items = listOf(UserMsg(key = "local:1", text = "hi", at = 1L, failed = false)),
            )
        assertTrue(isEffectivelyWorking(idleAgent, pendingChat, sending = false))
    }

    @Test
    fun queuedFollowUpIsNotLostWhenSendIsAlreadyInFlight() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking()).apply { save(sampleSession("r-q")) }
            val queueStore = InMemoryChatQueueStore()
            val sentPayloads = mutableListOf<String>()
            val controller =
                SharedAppController(
                    scope = scope,
                    secrets = secrets,
                    chatQueueStore = queueStore,
                    biometricAuthorizer = PermissiveBiometricAuthorizer,
                    isSocketConnected = { true },
                    sendSocketText = { raw ->
                        val env = Envelope.parse(raw)
                        if (env.t == MsgType.USER_MESSAGE) {
                            sentPayloads += raw
                        }
                        true
                    },
                    connState = MutableStateFlow(ConnState.Connected),
                )
            val session = controller.chatSessions.open("m1:a1")
            val idleAgent =
                AgentSummary(
                    agentId = "m1:a1",
                    machineId = "m1",
                    machineName = "PC",
                    status = AgentStatus.IDLE,
                    online = true,
                )
            val queuedFlow = controller.observeQueuedMessages("m1:a1")

            // Start first send so m1:a1 is actively claimed in sendingAgents.
            controller.sendChatMessage(
                session = session,
                text = "first-in-flight",
                choice = DeliveryChoice.AUTO,
                workingDelivery = Delivery.FOLLOW_UP,
                working = false,
                agent = idleAgent,
            )
            assertTrue("m1:a1" in controller.sendingAgents.value)

            // Queue follow-up while first send is still in flight.
            controller.enqueueChatMessage("m1:a1", "queued-follow-up")
            assertEquals(listOf("queued-follow-up"), queuedFlow.value)

            // Neither flushNextQueuedIfIdle nor sendQueuedMessageNow may pop/lose the item while sending!
            controller.flushNextQueuedIfIdle(session, DeliveryChoice.AUTO, idleAgent)
            assertEquals(listOf("queued-follow-up"), queuedFlow.value)
            assertEquals(listOf("queued-follow-up"), queueStore.list("r-q", "m1:a1"))

            controller.sendQueuedMessageNow(session, 0, DeliveryChoice.AUTO, idleAgent)
            delay(250)
            assertEquals(listOf("queued-follow-up"), queuedFlow.value)
            assertEquals(listOf("queued-follow-up"), queueStore.list("r-q", "m1:a1"))
            assertEquals(1, sentPayloads.size)

            // Ack first send -> sendingAgents clears cleanly.
            val reqEnv = Envelope.parse(sentPayloads.single())
            controller.wsClient.onText(
                Envelope
                    .of(
                        MsgType.USER_MESSAGE_ACK,
                        UserMessageAck(clientMsgId = "c1", disposition = "delivered"),
                        re = reqEnv.id,
                    ).encode(),
            )
            assertFalse("m1:a1" in controller.sendingAgents.value)
            controller.chatSessions.release(session.agentId)
            controller.dispose()
        }

    @Test
    fun restoreRestoredDraftsCancelsPendingDebouncedDraftWrite() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Default)
            val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking()).apply { save(sampleSession("r-rest")) }
            val draftStore = InMemoryDraftStore()
            val heldStore = InMemoryHeldDraftStore()
            val sentPayloads = mutableListOf<String>()
            val controller =
                SharedAppController(
                    scope = scope,
                    secrets = secrets,
                    draftStore = draftStore,
                    heldDraftStore = heldStore,
                    biometricAuthorizer = PermissiveBiometricAuthorizer,
                    isSocketConnected = { true },
                    sendSocketText = { raw ->
                        val env = Envelope.parse(raw)
                        if (env.t == MsgType.USER_MESSAGE) {
                            sentPayloads += raw
                        }
                        true
                    },
                    connState = MutableStateFlow(ConnState.Connected),
                )
            controller.draftPersistDebounceMs = 200L
            val session = controller.chatSessions.open("m1:a1")

            // Start a send that will receive a failed ack while a debounced setDraft("typing") is pending.
            controller.sendChatMessage(
                session = session,
                text = "lost msg",
                choice = DeliveryChoice.AUTO,
                workingDelivery = Delivery.FOLLOW_UP,
                working = false,
            )
            delay(30)
            controller.setDraft("m1:a1", "typing")

            // Deliver failed ack -> restoreRestoredDrafts runs while the 200ms debounce job is still pending!
            val reqEnv = Envelope.parse(sentPayloads.single())
            val sentMsg =
                RpJson.decodeFromJsonElement(
                    UserMessage.serializer(),
                    requireNotNull(reqEnv.d),
                )
            controller.wsClient.onText(
                Envelope
                    .of(
                        MsgType.USER_MESSAGE_ACK,
                        UserMessageAck(
                            clientMsgId = sentMsg.clientMsgId,
                            disposition = "rejected",
                            error = "agent_busy",
                        ),
                        re = reqEnv.id,
                    ).encode(),
            )
            delay(50)
            assertEquals("lost msg\n\ntyping", controller.getDraft("m1:a1"))

            // Wait past the 200ms debounce window — stale "typing" write must NOT overwrite draftStore!
            delay(250)
            assertEquals("lost msg\n\ntyping", draftStore.get("r-rest", "m1:a1")?.text)
            controller.chatSessions.release(session.agentId)
            controller.dispose()
        }
}
