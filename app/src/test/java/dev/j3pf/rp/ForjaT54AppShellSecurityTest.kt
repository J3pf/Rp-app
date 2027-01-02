package dev.j3pf.rp

import android.app.Application
import android.content.Intent
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import dev.j3pf.rp.data.net.MessageBus
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.data.net.RelayConnection
import dev.j3pf.rp.data.ports.BiometricAuthResult
import dev.j3pf.rp.data.ports.BiometricAuthorizer
import dev.j3pf.rp.data.repo.AgentsRepository
import dev.j3pf.rp.data.repo.AttachmentsRepository
import dev.j3pf.rp.data.repo.ChatRepository
import dev.j3pf.rp.data.repo.HostRepository
import dev.j3pf.rp.data.repo.MachinesRepository
import dev.j3pf.rp.data.repo.MeshRepository
import dev.j3pf.rp.data.repo.PromptsRepository
import dev.j3pf.rp.data.repo.SessionRepository
import dev.j3pf.rp.data.repo.SettingsRepository
import dev.j3pf.rp.domain.model.toEntity
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.AppWelcome
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.HostTermInputResult
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.PushCrypto
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.push.NotificationChannels
import dev.j3pf.rp.push.NotificationDeduper
import dev.j3pf.rp.push.NotificationFactory
import dev.j3pf.rp.push.PushTokenProvider
import dev.j3pf.rp.ui.MainViewModel
import dev.j3pf.rp.ui.chat.ChatViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ForjaT54AppShellSecurityTest {
    private val ctx: Application
        get() = ApplicationProvider.getApplicationContext()

    private var server: MockWebServer? = null
    private var serverSocket: WebSocket? = null
    private var scope: CoroutineScope? = null
    private var db: dev.j3pf.rp.data.db.RpDatabase? = null
    private val tempFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        WorkManagerTestInitHelper.initializeTestWorkManager(
            ctx,
            Configuration.Builder().build(),
        )
    }

    @After
    fun tearDown() {
        serverSocket?.close(1000, "test complete")
        serverSocket = null
        scope?.cancel()
        db?.close()
        server?.shutdown()
        server = null
        tempFiles.forEach { it.delete() }
        tempFiles.clear()
        WorkManagerTestInitHelper.closeWorkDatabase()
        PushCrypto.clearCachedKey()
        Dispatchers.resetMain()
    }

    private fun isolatedSettings(testScope: CoroutineScope): SettingsRepository {
        val file =
            File.createTempFile("forja-t54-settings", ".preferences_pb").also {
                it.delete()
                tempFiles.add(it)
            }
        return SettingsRepository(PreferenceDataStoreFactory.create(scope = testScope, produceFile = { file }))
    }

    @Test
    fun `MainViewModel resets locked when appLock is false so toggling appLock on does not immediately lock out user`() =
        runBlocking {
            val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
            val database = inMemoryDb(ctx).also { db = it }
            val secrets = FakeSecretStore(ctx, testSession("https://relay.example"))
            val bus = MessageBus()
            val client = testClient()
            val api = RelayApi(client, secrets)
            val conn = RelayConnection(secrets, bus, client, testScope)
            val settings = isolatedSettings(testScope)
            val channels = NotificationChannels(ctx)
            val machines = MachinesRepository(database.machines(), secrets, bus, api, channels, testScope)
            val agents = AgentsRepository(database.agents(), secrets, bus, conn, settings, testScope)

            val vm = MainViewModel(secrets, settings, machines, agents, conn)
            try {
                withTimeout(5_000) { vm.settings.first { it != null } }
                withTimeout(5_000) { vm.locked.first { !it } }
                assertFalse(vm.locked.value, "locked must be false while appLock is disabled")

                // Returning from background while appLock is false must NOT lock
                vm.onAppStopped(nowMs = 1_000L)
                vm.onAppStarted(nowMs = 40_000L)
                assertFalse(vm.locked.value, "returning from background with appLock=false must stay unlocked")

                // Toggling appLock ON while in Settings must NOT immediately lock the user out
                settings.setAppLock(true)
                withTimeout(5_000) { vm.settings.first { it?.appLock == true } }
                assertFalse(vm.locked.value, "enabling appLock in Settings must not immediately lock the user out")

                // Backgrounding for > 30s with appLock enabled must lock again
                vm.onAppStopped(nowMs = 50_000L)
                vm.onAppStarted(nowMs = 85_000L)
                assertTrue(vm.locked.value, "returning after > 30s with appLock enabled must lock")
            } finally {
                vm.viewModelScope.cancel()
                conn.stop()
            }
        }

    @Test
    fun `MainViewModel resets locked on fresh pairing transition from null to session`() =
        runBlocking {
            val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
            val database = inMemoryDb(ctx).also { db = it }
            val secrets = FakeSecretStore(ctx, initialSession = null)
            val bus = MessageBus()
            val client = testClient()
            val api = RelayApi(client, secrets)
            val conn = RelayConnection(secrets, bus, client, testScope)
            val settings = isolatedSettings(testScope)
            settings.setAppLock(true)
            val channels = NotificationChannels(ctx)
            val machines = MachinesRepository(database.machines(), secrets, bus, api, channels, testScope)
            val agents = AgentsRepository(database.agents(), secrets, bus, conn, settings, testScope)

            val vm = MainViewModel(secrets, settings, machines, agents, conn)
            try {
                withTimeout(5_000) { vm.settings.first { it?.appLock == true } }
                assertTrue(vm.locked.value)

                // Fresh pairing: session transitions from null to non-null
                secrets.save(testSession("https://relay.example"))
                withTimeout(5_000) { vm.session.first { it != null } }
                withTimeout(5_000) { vm.locked.first { !it } }
                assertFalse(vm.locked.value, "fresh pairing must not immediately lock the user out")
            } finally {
                vm.viewModelScope.cancel()
                conn.stop()
            }
        }

    @Test
    fun `ChatViewModel termInput calls authenticateFresh and clearAllTermUnlocks revokes active unlock`() =
        runBlocking {
            val srv =
                MockWebServer()
                    .apply {
                        enqueue(
                            MockResponse().withWebSocketUpgrade(
                                object : WebSocketListener() {
                                    override fun onOpen(
                                        webSocket: WebSocket,
                                        response: okhttp3.Response,
                                    ) {
                                        serverSocket = webSocket
                                        webSocket.send(Envelope.of(MsgType.APP_WELCOME, AppWelcome()).encode())
                                    }

                                    override fun onMessage(
                                        webSocket: WebSocket,
                                        text: String,
                                    ) {
                                        val env = runCatching { Envelope.parse(text) }.getOrNull() ?: return
                                        when (env.t) {
                                            MsgType.AGENT_SUBSCRIBE -> webSocket.send(Envelope(t = "ok", re = env.id).encode())
                                            MsgType.HOST_TERM_INPUT -> {
                                                val reply =
                                                    Envelope.of(
                                                        MsgType.HOST_TERM_INPUT,
                                                        HostTermInputResult(ok = true),
                                                        re = env.id,
                                                    )
                                                webSocket.send(reply.encode())
                                            }
                                        }
                                    }
                                },
                            ),
                        )
                        start()
                    }.also { server = it }

            val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
            val database = inMemoryDb(ctx).also { db = it }
            val secrets = FakeSecretStore(ctx, testSession(srv.url("/").toString()))
            val bus = MessageBus()
            val client = testClient()
            val api = RelayApi(client, secrets)
            val conn = RelayConnection(secrets, bus, client, testScope)
            val settings = isolatedSettings(testScope)
            val channels = NotificationChannels(ctx)
            val agents = AgentsRepository(database.agents(), secrets, bus, conn, settings, testScope)
            val prompts =
                PromptsRepository(
                    ctx,
                    database.prompts(),
                    secrets,
                    bus,
                    conn,
                    api,
                    NotificationFactory(ctx, channels, settings, NotificationDeduper(database.dedup())),
                    testScope,
                )
            val chats = ChatRepository(ctx, database.chat(), database.outbox(), conn, bus, secrets, prompts, api, testScope, database.agents())
            val hostRepo = HostRepository(conn, bus, testScope)
            val attachments = AttachmentsRepository(ctx, api)

            var cachedCalls = 0
            var freshCalls = 0
            val recordingAuthorizer =
                object : BiometricAuthorizer {
                    override suspend fun authenticate(reason: String): BiometricAuthResult {
                        cachedCalls++
                        return BiometricAuthResult.OK
                    }

                    override suspend fun authenticate(
                        title: String,
                        reason: String,
                    ): BiometricAuthResult {
                        cachedCalls++
                        return BiometricAuthResult.OK
                    }

                    override suspend fun authenticateFresh(
                        title: String,
                        reason: String,
                    ): BiometricAuthResult {
                        freshCalls++
                        return BiometricAuthResult.OK
                    }
                }

            val agentId = "m1:term-agent"
            database.agents().upsert(
                listOf(
                    AgentSummary(
                        agentId = agentId,
                        machineId = "m1",
                        sessionName = "Term",
                        status = "idle",
                        online = true,
                        redacted = false,
                    ).toEntity("r1"),
                ),
            )
            conn.start()
            withTimeout(10_000) { conn.state.first { it == dev.j3pf.rp.data.net.ConnState.Connected } }

            val vm =
                ChatViewModel(
                    savedStateHandle = SavedStateHandle(mapOf("agentId" to agentId, "readOnly" to false)),
                    chats = chats,
                    agentsRepo = agents,
                    settingsRepo = settings,
                    attachmentsRepo = attachments,
                    hostRepo = hostRepo,
                    connection = conn,
                    gate = recordingAuthorizer,
                )
            try {
                withTimeout(5_000) { vm.state.first { it.agent?.agentId == agentId } }
                val res1 = vm.termInput(paneId = "%1", text = "ls\n")
                assertTrue(res1.isSuccess, "first termInput should succeed: $res1")
                assertEquals(1, freshCalls, "termInput must call authenticateFresh()")
                assertEquals(0, cachedCalls, "termInput must NOT call cached authenticate()")

                // Within 60s window for same (agentId, paneId), no second prompt
                val res2 = vm.termInput(paneId = "%1", text = "pwd\n")
                assertTrue(res2.isSuccess)
                assertEquals(1, freshCalls)

                // Background/logout clears all TermUnlockWindows -> next termInput requires fresh auth again
                ChatViewModel.clearAllTermUnlocks()
                val res3 = vm.termInput(paneId = "%1", text = "whoami\n")
                assertTrue(res3.isSuccess)
                assertEquals(2, freshCalls, "clearAllTermUnlocks() must revoke active TermUnlockWindow")
            } finally {
                vm.viewModelScope.cancel()
                conn.stop()
            }
        }

    @Test
    fun `SessionRepository logout invalidates BiometricAuthorizer and clears PushCrypto cached key`() =
        runBlocking {
            val srv = MockWebServer().apply { start() }.also { server = it }
            srv.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))

            val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
            val database = inMemoryDb(ctx).also { db = it }
            val secrets = FakeSecretStore(ctx, testSession(srv.url("/").toString()))
            val bus = MessageBus()
            val client = testClient()
            val api = RelayApi(client, secrets)
            val conn = RelayConnection(secrets, bus, client, testScope)
            val settings = isolatedSettings(testScope)
            val channels = NotificationChannels(ctx)
            val machines = MachinesRepository(database.machines(), secrets, bus, api, channels, testScope)
            val agents = AgentsRepository(database.agents(), secrets, bus, conn, settings, testScope)
            val prompts =
                PromptsRepository(
                    ctx,
                    database.prompts(),
                    secrets,
                    bus,
                    conn,
                    api,
                    NotificationFactory(ctx, channels, settings, NotificationDeduper(database.dedup())),
                    testScope,
                )
            val chat = ChatRepository(ctx, database.chat(), database.outbox(), conn, bus, secrets, prompts, api, testScope, database.agents())

            val invalidateCount = AtomicInteger(0)
            val authorizer =
                object : BiometricAuthorizer {
                    override suspend fun authenticate(reason: String): BiometricAuthResult = BiometricAuthResult.OK

                    override fun invalidate() {
                        invalidateCount.incrementAndGet()
                    }
                }

            val repo =
                SessionRepository(
                    context = ctx,
                    api = api,
                    secrets = secrets,
                    settings = settings,
                    connection = conn,
                    machines = machines,
                    agents = agents,
                    chat = chat,
                    prompts = prompts,
                    hosts = HostRepository(conn, bus, testScope),
                    mesh = MeshRepository(conn, bus, api, testScope),
                    dedup = database.dedup(),
                    tokens = object : PushTokenProvider {
                        override suspend fun currentToken(): String? = null
                    },
                    channels = channels,
                    biometricAuthorizer = authorizer,
                )

            // Prime PushCrypto cachedKey in RAM
            val keyB64 = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
            PushCrypto.encrypt(keyB64, ByteArray(12) { 1 }, """{"kind":"test"}""")
            val cachedKeyField = PushCrypto::class.java.getDeclaredField("cachedKey").apply { isAccessible = true }
            assertTrue(cachedKeyField.get(PushCrypto) != null, "PushCrypto cachedKey should be primed")

            repo.logout()

            assertEquals(1, invalidateCount.get(), "logout() must invoke biometricAuthorizer.invalidate()")
            assertNull(cachedKeyField.get(PushCrypto), "logout() must invoke PushCrypto.clearCachedKey()")
        }

    @Test
    fun `MainActivity consumeNavIntent clears consumed ACTION_OPEN and ACTION_VIEW intents so recreation cannot replay`() {
        val openIntent =
            Intent(MainActivity.ACTION_OPEN).apply {
                putExtra(MainActivity.EXTRA_PROMPT_ID, "p-123")
                putExtra(MainActivity.EXTRA_AGENT_ID, "a-456")
            }
        val first = MainActivity.consumeNavIntent(openIntent)
        assertEquals(dev.j3pf.rp.ui.NavTarget.Prompt("p-123", "a-456"), first)
        assertNull(openIntent.action)
        assertNull(openIntent.getStringExtra(MainActivity.EXTRA_PROMPT_ID))
        assertNull(openIntent.getStringExtra(MainActivity.EXTRA_AGENT_ID))
        assertNull(MainActivity.consumeNavIntent(openIntent), "Second call must not replay consumed ACTION_OPEN")

        val pairIntent =
            Intent(
                Intent.ACTION_VIEW,
                android.net.Uri.parse("rp://pair?u=https%3A%2F%2Frelay.example.com&c=ABCD12"),
            )
        val pairTarget = MainActivity.consumeNavIntent(pairIntent)
        assertEquals(
            dev.j3pf.rp.ui.NavTarget.Pair("https://relay.example.com", "ABCD12"),
            pairTarget,
        )
        assertNull(pairIntent.action)
        assertNull(pairIntent.data)
        assertNull(MainActivity.consumeNavIntent(pairIntent), "Second call must not replay consumed deep link")
    }

    @Test
    fun `MainViewModel keeps app locked when cold-start reloadIfNeeded recovers existing session`() =
        runBlocking {
            val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
            val database = inMemoryDb(ctx).also { db = it }
            val persisted = testSession("https://relay.example")
            val recoveringSecrets =
                object : dev.j3pf.rp.data.secure.SecretStore(ctx) {
                    init {
                        sessionState.value = null
                    }

                    override fun current() = sessionState.value

                    override fun reloadIfNeeded() =
                        persisted.also {
                            markSessionChangeWasFreshSave(false)
                            sessionState.value = it
                        }

                    override fun save(session: dev.j3pf.rp.data.secure.Session) {
                        markSessionChangeWasFreshSave(true)
                        sessionState.value = session
                    }
                }
            val bus = MessageBus()
            val client = testClient()
            val api = RelayApi(client, recoveringSecrets)
            val conn = RelayConnection(recoveringSecrets, bus, client, testScope)
            val settings = isolatedSettings(testScope)
            settings.setAppLock(true)
            val channels = NotificationChannels(ctx)
            val machines = MachinesRepository(database.machines(), recoveringSecrets, bus, api, channels, testScope)
            val agents = AgentsRepository(database.agents(), recoveringSecrets, bus, conn, settings, testScope)

            val vm = MainViewModel(recoveringSecrets, settings, machines, agents, conn)
            try {
                withTimeout(5_000) { vm.settings.first { it?.appLock == true } }
                assertTrue(vm.locked.value)

                // Simulate cold-start Keystore reload recovering an already-persisted session.
                recoveringSecrets.reloadIfNeeded()
                withTimeout(5_000) { vm.session.first { it != null } }
                vm.onAppStarted()
                assertTrue(vm.locked.value, "Cold-start reloadIfNeeded() must NEVER bypass appLock")
            } finally {
                vm.viewModelScope.cancel()
                conn.stop()
            }
        }
}
