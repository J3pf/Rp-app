package dev.j3pf.rp.push

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ApplicationProvider
import dev.j3pf.rp.FakeSecretStore
import dev.j3pf.rp.platform.AndroidPushEnvelopeCrypto
import dev.j3pf.rp.data.db.RpDatabase
import dev.j3pf.rp.data.net.MessageBus
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.data.net.RelayConnection
import dev.j3pf.rp.data.repo.AgentsRepository
import dev.j3pf.rp.data.repo.MachinesRepository
import dev.j3pf.rp.data.repo.SettingsRepository
import dev.j3pf.rp.inMemoryDb
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.AgentsUpdate
import dev.j3pf.rp.protocol.AppWelcome
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptResolved
import dev.j3pf.rp.protocol.PushKind
import dev.j3pf.rp.protocol.PushNotify
import dev.j3pf.rp.protocol.PushPromptBody
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.testClient
import dev.j3pf.rp.testSession
import dev.j3pf.rp.platform.AndroidNetworkMonitor
import dev.j3pf.rp.util.stableId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Characterizes DirectPushService's private frame router without invoking Hilt-dependent onCreate().
 * Production is unchanged (T1; S5/S11/S15). Empty real repositories backed by an empty in-memory DB
 * supply the unused repository fields. The push.notify case omits pushId, so it asserts routing only;
 * the optional push.ack send requires a live socket and is deliberately not claimed here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DirectPushServiceRoutingTest {
    private lateinit var context: Application
    private lateinit var notificationManager: NotificationManager
    private lateinit var db: RpDatabase
    private lateinit var secrets: FakeSecretStore
    private lateinit var settings: SettingsRepository
    private lateinit var bus: MessageBus
    private lateinit var factory: NotificationFactory
    private lateinit var service: DirectPushService
    private lateinit var repositoryScope: CoroutineScope
    private var workingObserverJob: Job? = null

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notificationManager = context.getSystemService(NotificationManager::class.java)
        notificationManager.cancelAll()

        db = inMemoryDb(context)
        secrets = FakeSecretStore(context, testSession("https://relay.example"))
        bus = MessageBus()
        repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        settings = SettingsRepository(context)
        val channels = NotificationChannels(context)
        val deduper = NotificationDeduper(db.dedup())
        factory = NotificationFactory(context, channels, settings, deduper)
        val client = testClient()
        val router = PushRouter(factory, deduper, AndroidPushEnvelopeCrypto(), secrets, settings, db.prompts())
        val connection = RelayConnection(secrets, bus, client, repositoryScope)
        val machines = MachinesRepository(db.machines(), secrets, bus, RelayApi(client, secrets), channels, repositoryScope)
        val agents = AgentsRepository(db.agents(), secrets, bus, connection, settings, repositoryScope)

        // `get()` only obtains the instance; do not call onCreate(), which is the Hilt composition root.
        service = Robolectric.buildService(DirectPushService::class.java).get()
        inject("secrets", secrets)
        inject("bus", bus)
        inject("router", router)
        inject("channels", channels)
        inject("machines", machines)
        inject("agents", agents)
        inject("factory", factory)
        inject("baseClient", client)
        inject("networkMonitor", AndroidNetworkMonitor(context))
        workingObserverJob = service.startWorkingAgentsObserver()
    }

    @After
    fun tearDown() {
        workingObserverJob?.let { job ->
            runBlocking { withTimeout(10_000) { job.cancelAndJoin() } }
        }
        workingObserverJob = null
        if (::service.isInitialized) {
            runBlocking {
                withTimeout(10_000) {
                    service.lifecycleScope.coroutineContext[Job]?.cancelAndJoin()
                }
            }
        }
        if (::repositoryScope.isInitialized) {
            repositoryScope.cancel()
            runBlocking { withTimeout(10_000) { repositoryScope.coroutineContext[Job]?.join() } }
        }
        if (::db.isInitialized) db.close()
    }

    private fun inject(name: String, dependency: Any) {
        service.javaClass.getDeclaredField(name).apply {
            isAccessible = true
            set(service, dependency)
        }
    }

    private fun onText(envelope: Envelope) {
        service.javaClass.getDeclaredMethod("onText", String::class.java).apply {
            isAccessible = true
            invoke(service, envelope.encode())
        }
    }

    private suspend fun awaitNotification(tag: String, id: Int): Notification = withTimeout(5_000) {
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            shadowOf(notificationManager).getNotification(tag, id)?.let { return@withTimeout it }
            delay(10)
        }
        error("unreachable")
    }

    @Test
    fun `push notify routes prompt body into the tray`() = runBlocking {
        val body =
            PushPromptBody(
                promptId = "01SERVICEPROMPT",
                agentId = "machine:service-agent",
                agentLabel = "api",
                machineId = "M1",
                machineName = "PC",
                kind = dev.j3pf.rp.protocol.PromptKind.CONFIRM,
                category = dev.j3pf.rp.protocol.PromptCategory.PERMISSION,
                title = "¿Permitir?",
            )
        val bodyJson = RpJson.encodeToJsonElement(PushPromptBody.serializer(), body) as JsonObject
        onText(Envelope.of(MsgType.PUSH_NOTIFY, PushNotify(k = PushKind.PROMPT, body = bodyJson)))

        val posted = awaitNotification(NotificationFactory.PROMPT_TAG, NotificationFactory.notificationId(body.promptId))
        assertEquals("¿Permitir?", posted.extras.getString(Notification.EXTRA_TEXT))
        assertTrue(shadowOf(notificationManager).allNotifications.isNotEmpty())
    }

    @Test
    fun `prompt opened is published to the shared bus`() = runBlocking {
        val expected = Prompt(promptId = "01OPENED", agentId = "machine:agent")
        val published = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000) { bus.messages.first { it.t == MsgType.PROMPT_OPENED } }
        }
        onText(Envelope.of(MsgType.PROMPT_OPENED, expected))

        val actual = published.await()
        assertEquals(expected.promptId, actual.body<Prompt>().promptId)
    }

    @Test
    fun `malformed push notify body is ignored without posting a notification`() = runBlocking {
        onText(Envelope.of(MsgType.PUSH_NOTIFY, JsonObject(emptyMap())))
        shadowOf(Looper.getMainLooper()).idle()
        delay(50)

        assertTrue(shadowOf(notificationManager).allNotifications.isEmpty())
    }

    @Test
    fun `prompt resolved is published to the shared bus`() = runBlocking {
        val expected = PromptResolved("01RESOLVED", "remote")
        val published = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000) { bus.messages.first { it.t == MsgType.PROMPT_RESOLVED } }
        }
        onText(Envelope.of(MsgType.PROMPT_RESOLVED, expected))

        assertEquals(expected, published.await().body<PromptResolved>())
    }

    @Test
    fun `agents update with working status shows a working notification`() = runBlocking {
        val agent =
            AgentSummary(
                agentId = "machine:working-agent",
                machineId = "M1",
                machineName = "PC",
                sessionName = "Prueba",
                status = AgentStatus.WORKING,
                activeTask = "Ejecutando pruebas",
            )
        onText(Envelope.of(MsgType.AGENTS_UPDATE, AgentsUpdate(upsert = listOf(agent))))

        val working = awaitNotification(NotificationFactory.WORKING_TAG, stableId("working:${agent.agentId}"))
        assertEquals("Ejecutando pruebas", working.extras.getString(Notification.EXTRA_TEXT))
        assertTrue((working.flags and Notification.FLAG_ONGOING_EVENT) != 0)
    }

    @Test
    fun `app welcome reconciles working agents and cancels stale working notifications`() = runBlocking {
        val staleAgent =
            AgentSummary(
                agentId = "machine:stale-agent",
                machineId = "M1",
                machineName = "PC",
                sessionName = "Stale",
                status = AgentStatus.WORKING,
                activeTask = "Running old task",
            )
        val activeAgent =
            AgentSummary(
                agentId = "machine:active-agent",
                machineId = "M1",
                machineName = "PC",
                sessionName = "Active",
                status = AgentStatus.WORKING,
                activeTask = "Running new task",
            )

        onText(Envelope.of(MsgType.AGENTS_UPDATE, AgentsUpdate(upsert = listOf(staleAgent))))
        awaitNotification(NotificationFactory.WORKING_TAG, stableId("working:${staleAgent.agentId}"))

        onText(Envelope.of(MsgType.APP_WELCOME, AppWelcome(agents = listOf(activeAgent))))
        val activeNotif = awaitNotification(NotificationFactory.WORKING_TAG, stableId("working:${activeAgent.agentId}"))
        assertEquals("Running new task", activeNotif.extras.getString(Notification.EXTRA_TEXT))
        assertNull(
            shadowOf(notificationManager).getNotification(
                NotificationFactory.WORKING_TAG,
                stableId("working:${staleAgent.agentId}"),
            ),
        )

        onText(Envelope.of(MsgType.APP_WELCOME, AppWelcome(agents = emptyList())))
        withTimeout(5_000) {
            while (factory.hasWorkingAgents()) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(10)
            }
        }
        assertNull(
            shadowOf(notificationManager).getNotification(
                NotificationFactory.WORKING_TAG,
                stableId("working:${activeAgent.agentId}"),
            ),
        )
    }

    @Test
    fun `agents update with non-working status or remove cancels working notification`() = runBlocking {
        val agentA =
            AgentSummary(
                agentId = "machine:agent-a",
                machineId = "M1",
                machineName = "PC",
                sessionName = "AgentA",
                status = AgentStatus.WORKING,
                activeTask = "Task A",
            )
        val agentB =
            AgentSummary(
                agentId = "machine:agent-b",
                machineId = "M1",
                machineName = "PC",
                sessionName = "AgentB",
                status = AgentStatus.WORKING,
                activeTask = "Task B",
            )

        onText(Envelope.of(MsgType.AGENTS_UPDATE, AgentsUpdate(upsert = listOf(agentA, agentB))))
        awaitNotification(NotificationFactory.WORKING_TAG, stableId("working:${agentB.agentId}"))

        onText(
            Envelope.of(
                MsgType.AGENTS_UPDATE,
                AgentsUpdate(
                    upsert = listOf(agentA.copy(status = AgentStatus.DONE)),
                    remove = listOf(agentB.agentId),
                ),
            ),
        )
        withTimeout(5_000) {
            while (factory.hasWorkingAgents()) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(10)
            }
        }
        assertFalse(factory.hasWorkingAgents())
        assertTrue(
            notificationManager.activeNotifications.none {
                it.tag == NotificationFactory.WORKING_TAG
            },
        )
        assertNull(
            shadowOf(notificationManager).getNotification(
                NotificationFactory.WORKING_TAG,
                stableId("working:${agentA.agentId}"),
            ),
        )
        assertNull(
            shadowOf(notificationManager).getNotification(
                NotificationFactory.WORKING_TAG,
                stableId("working:${agentB.agentId}"),
            ),
        )
    }

    @Test
    fun `push notify error cancels working notification and posts error notification`() = runBlocking {
        val agent =
            AgentSummary(
                agentId = "machine:error-agent",
                machineId = "M1",
                machineName = "PC",
                sessionName = "Project",
                status = AgentStatus.WORKING,
                activeTask = "Compiling",
            )
        onText(Envelope.of(MsgType.AGENTS_UPDATE, AgentsUpdate(upsert = listOf(agent))))
        awaitNotification(NotificationFactory.WORKING_TAG, stableId("working:${agent.agentId}"))

        val errorBody =
            buildJsonObject {
                put("agentId", agent.agentId)
                put("agentLabel", "Project")
                put("machineId", "M1")
                put("machineName", "PC")
                put("message", "Process crashed")
            }
        onText(Envelope.of(MsgType.PUSH_NOTIFY, PushNotify(k = PushKind.ERROR, body = errorBody)))

        val errorNotif = awaitNotification(NotificationFactory.SIMPLE_TAG, stableId("${PushKind.ERROR}:${agent.agentId}"))
        assertEquals("Process crashed", errorNotif.extras.getString(Notification.EXTRA_TEXT))
        assertFalse(factory.hasWorkingAgents())
        assertNull(
            shadowOf(notificationManager).getNotification(
                NotificationFactory.WORKING_TAG,
                stableId("working:${agent.agentId}"),
            ),
        )
    }

    @Test
    fun `push notify error for muted agent cancels working notification without posting error notification`() = runBlocking {
        val agent =
            AgentSummary(
                agentId = "machine:muted-error-agent",
                machineId = "M1",
                machineName = "PC",
                sessionName = "MutedProject",
                status = AgentStatus.WORKING,
                activeTask = "Running",
            )
        onText(Envelope.of(MsgType.AGENTS_UPDATE, AgentsUpdate(upsert = listOf(agent))))
        awaitNotification(NotificationFactory.WORKING_TAG, stableId("working:${agent.agentId}"))

        settings.setAgentMuted(agent.agentId, true)
        val errorBody =
            buildJsonObject {
                put("agentId", agent.agentId)
                put("agentLabel", "MutedProject")
                put("machineId", "M1")
                put("machineName", "PC")
                put("message", "Silent failure")
            }
        onText(Envelope.of(MsgType.PUSH_NOTIFY, PushNotify(k = PushKind.ERROR, body = errorBody)))

        withTimeout(5_000) {
            while (factory.hasWorkingAgents()) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(10)
            }
        }
        assertNull(
            shadowOf(notificationManager).getNotification(
                NotificationFactory.WORKING_TAG,
                stableId("working:${agent.agentId}"),
            ),
        )
        assertNull(
            shadowOf(notificationManager).getNotification(
                NotificationFactory.SIMPLE_TAG,
                stableId("${PushKind.ERROR}:${agent.agentId}"),
            ),
        )
    }

    @Test
    fun `direct mode session forces hasAlternatePushChannel false even in fcm flavor`() {
        val directInFcm =
            DirectPushService.resolveHasAlternatePushChannel(
                flavor = "fcm",
                isDirectSession = true,
                fcmToken = "valid-fcm-token",
            )
        assertFalse(directInFcm, "Direct Mode relays have no FCM and must never be treated as having an alternate push channel")
        assertTrue(
            DirectPushService.shouldRunDirectSocket(
                inForeground = false,
                deviceIdleOrSaver = true,
                idleStandby = true,
                hasActiveWork = false,
                hasAlternatePushChannel = directInFcm,
            ),
            "Direct Mode background socket must stay alive across Doze and idleStandby",
        )

        assertTrue(
            DirectPushService.resolveHasAlternatePushChannel(
                flavor = "fcm",
                isDirectSession = false,
                fcmToken = "valid-fcm-token",
            ),
            "VPS relay in fcm flavor with valid token still enables alternate push channel",
        )
        assertFalse(
            DirectPushService.resolveHasAlternatePushChannel(
                flavor = "fcm",
                isDirectSession = false,
                fcmToken = null,
            ),
        )
        assertFalse(
            DirectPushService.resolveHasAlternatePushChannel(
                flavor = "direct",
                isDirectSession = false,
                fcmToken = "valid-fcm-token",
            ),
        )
    }

    @Test
    fun `cold boot DirectPushService re-announces app hello with enc1 when directory becomes usable`() =
        runBlocking {
            val previousUnseal = dev.j3pf.rp.protocol.ContentCodec.unseal
            val previousPrimary = dev.j3pf.rp.data.crypto.E2eContentHub.onDirectoryUsable
            val server = okhttp3.mockwebserver.MockWebServer().also { it.start() }
            val receivedFrames = java.util.concurrent.LinkedBlockingQueue<String>()
            val serverSocketRef = java.util.concurrent.atomic.AtomicReference<okhttp3.WebSocket?>(null)
            var primaryAnnouncements = 0
            var unregister: (() -> Unit)? = null
            var directSocket: dev.j3pf.rp.data.net.ReconnectingSocket? = null

            try {
                val machinePubkey =
                    "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEBpNgzSIKWvYRmsv643aOPjva7-nOoWjHenfLsHUrqpOas6QhTKYc9wcUCLmzxyvIP-cIEKyV5nSuPWiNLc-tMw"
                val machineKeyId = dev.j3pf.rp.data.crypto.EndpointIdentity.keyIdOfPubkey(machinePubkey)!!
                val directSession =
                    testSession(server.url("/").toString()).copy(
                        endpointKind = dev.j3pf.rp.data.secure.Session.ENDPOINT_DIRECT,
                        fingerprint = machineKeyId,
                    )
                secrets.set(directSession)

                dev.j3pf.rp.data.crypto.E2eContentHub.reset()
                dev.j3pf.rp.data.crypto.E2eContentHub.install(secrets) { secrets.current()?.fingerprint }
                dev.j3pf.rp.protocol.ContentCodec.unseal = dev.j3pf.rp.data.crypto.E2eContentHub::resolve
                // Simulate RpApp's foreground listener being installed while foreground RelayConnection is disconnected.
                dev.j3pf.rp.data.crypto.E2eContentHub.onDirectoryUsable = { primaryAnnouncements++ }

                server.enqueue(
                    okhttp3.mockwebserver.MockResponse().withWebSocketUpgrade(
                        object : okhttp3.WebSocketListener() {
                            override fun onOpen(
                                webSocket: okhttp3.WebSocket,
                                response: okhttp3.Response,
                            ) {
                                serverSocketRef.set(webSocket)
                            }

                            override fun onMessage(
                                webSocket: okhttp3.WebSocket,
                                text: String,
                            ) {
                                receivedFrames.offer(text)
                            }
                        },
                    ),
                )

                val ws =
                    dev.j3pf.rp.data.net.ReconnectingSocket(
                        networkMonitor = AndroidNetworkMonitor(context),
                        client = DirectPushService.createDirectSocketClient(testClient()),
                        scope = repositoryScope,
                        requestProvider = {
                            secrets.current()?.let { s ->
                                okhttp3.Request
                                    .Builder()
                                    .url("${s.wsBase}/ws/app?mode=direct")
                                    .header("Authorization", "Bearer ${s.deviceToken}")
                                    .build()
                            }
                        },
                        onSocketOpen = { webSocket ->
                            val s = secrets.current() ?: return@ReconnectingSocket
                            webSocket.send(
                                Envelope
                                    .of(
                                        MsgType.APP_HELLO,
                                        dev.j3pf.rp.protocol.AppHello(
                                            s.deviceId,
                                            dev.j3pf.rp.protocol.AppInfo("test"),
                                            caps = dev.j3pf.rp.data.crypto.E2eContentHub.advertisedCaps(),
                                        ),
                                    ).encode(),
                            )
                        },
                        onSocketText = { frame ->
                            service.javaClass.getDeclaredMethod("onText", String::class.java).apply {
                                isAccessible = true
                                invoke(service, frame)
                            }
                        },
                    )
                directSocket = ws
                inject("socket", ws)
                unregister = service.registerDirectoryUsableListener()

                ws.start()
                withTimeout(5_000) {
                    ws.state.first { it == dev.j3pf.rp.data.net.ConnState.Connected }
                }
                val initialHelloRaw = withTimeout(5_000) {
                    var frame: String? = null
                    while (frame == null) {
                        frame = receivedFrames.poll(20, java.util.concurrent.TimeUnit.MILLISECONDS)
                    }
                    frame
                }
                val initialHello = Envelope.parse(initialHelloRaw).body<dev.j3pf.rp.protocol.AppHello>()
                assertEquals(
                    listOf(dev.j3pf.rp.data.crypto.E2eContentHub.CAP_ENC),
                    initialHello.caps,
                    "B-01: Initial cold-boot hello must advertise enc1 whenever E2E identity is installed",
                )

                val directClient = DirectPushService.createDirectSocketClient(testClient())
                assertEquals(110_000, directClient.readTimeoutMillis, "C-07: direct socket must enforce bounded 110s readTimeout")

                // Server sends app.welcome carrying machine pubkey and agent mapping -> directory becomes usable.
                val welcomeJson =
                    """{"v":1,"t":"app.welcome","d":{"machines":[{"machineId":"M1","name":"PC","pubkey":"$machinePubkey"}],"agents":[{"agentId":"M1:s","machineId":"M1","status":"idle"}]}}"""
                assertTrue(serverSocketRef.get()!!.send(welcomeJson))

                val reannouncedRaw = withTimeout(5_000) {
                    var frame: String? = null
                    while (frame == null) {
                        frame = receivedFrames.poll(20, java.util.concurrent.TimeUnit.MILLISECONDS)
                    }
                    frame
                }
                val reannouncedHello = Envelope.parse(reannouncedRaw).body<dev.j3pf.rp.protocol.AppHello>()
                assertEquals(
                    listOf(dev.j3pf.rp.data.crypto.E2eContentHub.CAP_ENC),
                    reannouncedHello.caps,
                    "DirectPushService must re-announce app.hello with caps=[enc1] once directory becomes usable",
                )
                assertEquals(1, primaryAnnouncements, "Primary foreground callback must still be notified alongside DirectPushService")
            } finally {
                unregister?.invoke()
                directSocket?.stop()
                serverSocketRef.get()?.close(1000, "done")
                runCatching { server.shutdown() }
                dev.j3pf.rp.data.crypto.E2eContentHub.reset()
                dev.j3pf.rp.data.crypto.E2eContentHub.onDirectoryUsable = previousPrimary
                dev.j3pf.rp.protocol.ContentCodec.unseal = previousUnseal
            }
        }

    @Test
    fun `service notification text surfaces expired quick tunnel hint instead of generic reconnecting`() {
        val (expiredTitle, expiredSubtitle) =
            DirectPushService.resolveServiceNotificationText(
                pcs = 1,
                connected = false,
                sleeping = false,
                expiredQuickTunnel = true,
            )
        assertEquals("Túnel vencido — escanea el nuevo QR de /rp serve", expiredTitle)
        assertTrue(expiredSubtitle.contains("Ajustes"))

        val (reconnectingTitle, reconnectingSubtitle) =
            DirectPushService.resolveServiceNotificationText(
                pcs = 1,
                connected = false,
                sleeping = false,
                expiredQuickTunnel = false,
            )
        assertEquals("RP reconectando…", reconnectingTitle)
        assertEquals("Reintentando conexión en segundo plano", reconnectingSubtitle)

        val (connectedTitle, _) =
            DirectPushService.resolveServiceNotificationText(
                pcs = 1,
                connected = true,
                sleeping = false,
                expiredQuickTunnel = true,
            )
        assertEquals("RP conectado · 1 PC", connectedTitle)
    }

    @Test
    fun `in-place re-pair restarts direct socket to new url and token and ignores stale 4001`() =
        runBlocking {
            val server1 = okhttp3.mockwebserver.MockWebServer().also { it.start() }
            val server2 = okhttp3.mockwebserver.MockWebServer().also { it.start() }
            val server1SocketRef = java.util.concurrent.atomic.AtomicReference<okhttp3.WebSocket?>(null)
            val server2SocketRef = java.util.concurrent.atomic.AtomicReference<okhttp3.WebSocket?>(null)
            val server1Opened = kotlinx.coroutines.CompletableDeferred<okhttp3.WebSocket>()
            val server2Opened = kotlinx.coroutines.CompletableDeferred<okhttp3.WebSocket>()
            var directSocket: dev.j3pf.rp.data.net.ReconnectingSocket? = null

            try {
                val oldSession =
                    testSession(server1.url("/").toString(), relayId = "r-old").copy(
                        deviceToken = "tok-old",
                        endpointKind = dev.j3pf.rp.data.secure.Session.ENDPOINT_DIRECT,
                    )
                val newSession =
                    testSession(server2.url("/").toString(), relayId = "r-new").copy(
                        deviceToken = "tok-new",
                        endpointKind = dev.j3pf.rp.data.secure.Session.ENDPOINT_DIRECT,
                    )
                val oldIdentity = with(DirectPushService) { oldSession.toDirectSessionIdentity() }
                val newIdentity = with(DirectPushService) { newSession.toDirectSessionIdentity() }

                assertTrue(DirectPushService.shouldRestartDirectSocketForSessionChange(oldIdentity, newIdentity))
                assertFalse(DirectPushService.shouldRestartDirectSocketForSessionChange(oldIdentity, oldIdentity))
                assertFalse(DirectPushService.shouldStopServiceOnFatal(oldIdentity, newIdentity, isCurrentSocketStateFatal = true))
                assertFalse(DirectPushService.shouldStopServiceOnFatal(newIdentity, newIdentity, isCurrentSocketStateFatal = false))
                assertTrue(DirectPushService.shouldStopServiceOnFatal(newIdentity, newIdentity, isCurrentSocketStateFatal = true))
                assertTrue(DirectPushService.shouldStopServiceOnFatal(oldIdentity, null, isCurrentSocketStateFatal = true))

                secrets.set(oldSession)

                server1.enqueue(
                    okhttp3.mockwebserver.MockResponse().withWebSocketUpgrade(
                        object : okhttp3.WebSocketListener() {
                            override fun onOpen(
                                webSocket: okhttp3.WebSocket,
                                response: okhttp3.Response,
                            ) {
                                server1SocketRef.set(webSocket)
                                server1Opened.complete(webSocket)
                            }
                        },
                    ),
                )
                server2.enqueue(
                    okhttp3.mockwebserver.MockResponse().withWebSocketUpgrade(
                        object : okhttp3.WebSocketListener() {
                            override fun onOpen(
                                webSocket: okhttp3.WebSocket,
                                response: okhttp3.Response,
                            ) {
                                server2SocketRef.set(webSocket)
                                server2Opened.complete(webSocket)
                            }
                        },
                    ),
                )

                val ws =
                    dev.j3pf.rp.data.net.ReconnectingSocket(
                        networkMonitor = AndroidNetworkMonitor(context),
                        client = DirectPushService.createDirectSocketClient(testClient()),
                        scope = repositoryScope,
                        requestProvider = service::buildDirectSocketRequest,
                        onSocketOpen = {},
                        onSocketText = {},
                    )
                directSocket = ws
                inject("socket", ws)
                inject("directSocketStarted", true)

                ws.start()
                withTimeout(5_000) {
                    ws.state.first { it == dev.j3pf.rp.data.net.ConnState.Connected }
                }
                val req1 = kotlin.test.assertNotNull(server1.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS))
                assertEquals("Bearer tok-old", req1.getHeader("Authorization"))

                // In-place re-pair commits new session before old server's 4001 close arrives.
                secrets.set(newSession)
                val ws1 = withTimeout(5_000) { server1Opened.await() }
                assertTrue(ws1.close(4001, "revoked old device"))
                val staleFatal =
                    withTimeout(5_000) {
                        ws.state.first { it is dev.j3pf.rp.data.net.ConnState.Fatal }
                    }
                assertFalse(
                    service.handleSocketStateChange(staleFatal),
                    "Stale 4001 from old session must be ignored after in-place re-pair",
                )

                // Session observer restarts direct socket cleanly against newSession.
                assertTrue(service.handleSessionIdentityChange(oldIdentity, newIdentity))
                withTimeout(5_000) {
                    ws.state.first { it == dev.j3pf.rp.data.net.ConnState.Connected }
                }
                val req2 = kotlin.test.assertNotNull(server2.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS))
                assertEquals("Bearer tok-new", req2.getHeader("Authorization"))

                // Genuine 4001 on the current session MUST stop the service.
                val ws2 = withTimeout(5_000) { server2Opened.await() }
                assertTrue(ws2.close(4001, "revoked current device"))
                val genuineFatal =
                    withTimeout(5_000) {
                        ws.state.first { it is dev.j3pf.rp.data.net.ConnState.Fatal }
                    }
                assertTrue(
                    service.handleSocketStateChange(genuineFatal),
                    "Genuine 4001 for the active session must stop DirectPushService",
                )
            } finally {
                directSocket?.stop()
                server1SocketRef.get()?.close(1000, "done")
                server2SocketRef.get()?.close(1000, "done")
                runCatching { server1.shutdown() }
                runCatching { server2.shutdown() }
            }
        }
}
