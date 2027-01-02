package dev.j3pf.rp.push

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ApplicationProvider
import dev.j3pf.rp.FakeSecretStore
import dev.j3pf.rp.R
import dev.j3pf.rp.data.db.RpDatabase
import dev.j3pf.rp.data.net.MessageBus
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.data.net.RelayConnection
import dev.j3pf.rp.data.repo.AgentsRepository
import dev.j3pf.rp.data.repo.MachinesRepository
import dev.j3pf.rp.data.repo.SettingsRepository
import dev.j3pf.rp.inMemoryDb
import dev.j3pf.rp.platform.AndroidNetworkMonitor
import dev.j3pf.rp.platform.AndroidPushEnvelopeCrypto
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.AgentsUpdate
import dev.j3pf.rp.protocol.AppState
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.PushSettledBody
import dev.j3pf.rp.testClient
import dev.j3pf.rp.testSession
import dev.j3pf.rp.util.stableId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DirectPushPerfTest {
    private lateinit var context: Application
    private lateinit var notificationManager: NotificationManager
    private lateinit var db: RpDatabase
    private lateinit var settings: SettingsRepository
    private lateinit var repositoryScope: CoroutineScope

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notificationManager = context.getSystemService(NotificationManager::class.java)
        notificationManager.cancelAll()
        db = inMemoryDb(context)
        settings = SettingsRepository(context)
        repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After
    fun tearDown() {
        repositoryScope.cancel()
        runBlocking { withTimeout(10_000) { repositoryScope.coroutineContext[Job]?.join() } }
        db.close()
    }

    @Test
    fun directSocketClientDisablesClientSidePingInterval() {
        val base = OkHttpClient.Builder().pingInterval(45, TimeUnit.SECONDS).build()
        val directClient = DirectPushService.createDirectSocketClient(base)
        assertEquals(0, directClient.pingIntervalMillis)
    }

    @Test
    fun encodeAppStateProducesRelayContractFrame() {
        val off = Envelope.parse(DirectPushService.encodeAppState(screenOn = false))
        assertEquals(MsgType.APP_STATE, off.t)
        assertFalse(off.body<AppState>().screenOn)

        val on = Envelope.parse(DirectPushService.encodeAppState(screenOn = true))
        assertEquals(MsgType.APP_STATE, on.t)
        assertTrue(on.body<AppState>().screenOn)
    }

    @Test
    fun showWorkingThrottlesCosmeticUpdatesFor3SecondsAndFlushesStructuralChangesImmediately() =
        runBlocking {
            var nowMs = 50_000L
            val factory =
                NotificationFactory(
                    context = context,
                    channels = NotificationChannels(context),
                    settings = settings,
                    deduper = NotificationDeduper(db.dedup()),
                    nowMs = { nowMs },
                    workingThrottleMs = 3_000L,
                )
            val agent =
                AgentSummary(
                    agentId = "m:perf-1",
                    machineId = "M1",
                    machineName = "PC",
                    sessionName = "RemotePi · Perf",
                    status = AgentStatus.WORKING,
                    activeTask = "Step 1",
                )
            val notifId = stableId("working:${agent.agentId}")

            // First render posts immediately.
            factory.showWorking(agent)
            val first = assertNotNull(shadowOf(notificationManager).getNotification(NotificationFactory.WORKING_TAG, notifId))
            assertEquals("RemotePi", first.extras.getString(Notification.EXTRA_TITLE))
            assertEquals("Step 1", first.extras.getString(Notification.EXTRA_TEXT))

            // Rapid cosmetic updates within 3,000 ms are throttled (same Notification instance).
            nowMs += 500L
            factory.showWorking(agent.copy(activeTask = "Step 2"))
            nowMs += 1_500L
            factory.showWorking(agent.copy(activeTask = "Step 3", lastMessagePreview = "preview 3"))
            assertSame(first, shadowOf(notificationManager).getNotification(NotificationFactory.WORKING_TAG, notifId))

            // Once >= 3,000 ms elapses, cosmetic update flushes.
            nowMs += 1_000L
            factory.showWorking(agent.copy(activeTask = "Step 4"))
            val flushed = assertNotNull(shadowOf(notificationManager).getNotification(NotificationFactory.WORKING_TAG, notifId))
            assertNotSame(first, flushed)
            assertEquals("Step 4", flushed.extras.getString(Notification.EXTRA_TEXT))

            // Status change (WORKING -> COMPACTING) flushes immediately even at +10 ms.
            nowMs += 10L
            factory.showWorking(agent.copy(status = AgentStatus.COMPACTING, activeTask = "Compacting context"))
            val compacted = assertNotNull(shadowOf(notificationManager).getNotification(NotificationFactory.WORKING_TAG, notifId))
            assertNotSame(flushed, compacted)
            assertEquals("Compacting context", compacted.extras.getString(Notification.EXTRA_TEXT))

            // Adding a second working agent flushes immediately even at +10 ms.
            nowMs += 10L
            val secondAgent = agent.copy(agentId = "m:perf-2", sessionName = "Other · Task", activeTask = "Building")
            factory.showWorking(secondAgent)
            val unifiedId = stableId("working:${secondAgent.agentId}")
            val unified = assertNotNull(shadowOf(notificationManager).getNotification(NotificationFactory.WORKING_TAG, unifiedId))
            assertTrue(unified.extras.getString(Notification.EXTRA_TITLE)!!.contains("2 agentes activos"))
            assertNull(shadowOf(notificationManager).getNotification(NotificationFactory.WORKING_TAG, notifId))

            // Cancelling second agent immediately re-renders remaining agent.
            nowMs += 10L
            factory.cancelWorking(secondAgent.agentId)
            val restored = assertNotNull(shadowOf(notificationManager).getNotification(NotificationFactory.WORKING_TAG, notifId))
            assertEquals("Compacting context", restored.extras.getString(Notification.EXTRA_TEXT))
            assertNull(shadowOf(notificationManager).getNotification(NotificationFactory.WORKING_TAG, unifiedId))

            factory.cancelWorking(agent.agentId)
            assertNull(shadowOf(notificationManager).getNotification(NotificationFactory.WORKING_TAG, notifId))
        }

    @Test
    fun showWorkingDoesNotPruneOrphanSummariesViaActiveNotificationsScan() =
        runBlocking {
            val channels = NotificationChannels(context)
            channels.ensureServiceChannel()
            val factory =
                NotificationFactory(
                    context = context,
                    channels = channels,
                    settings = settings,
                    deduper = NotificationDeduper(db.dedup()),
                    nowMs = { 10_000L },
                )

            // Post an orphan summary directly into NotificationManager.
            val orphanSummaryId = stableId("summary:orphan-agent")
            val orphanSummary =
                NotificationCompat
                    .Builder(context, NotificationChannels.SERVICE_CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_rp)
                    .setContentTitle("Orphan")
                    .setGroup("rp.agent.orphan-agent")
                    .setGroupSummary(true)
                    .build()
            notificationManager.notify(NotificationFactory.SUMMARY_TAG, orphanSummaryId, orphanSummary)
            assertNotNull(shadowOf(notificationManager).getNotification(NotificationFactory.SUMMARY_TAG, orphanSummaryId))

            // showWorking must NOT invoke pruneOrphanSummaries() (which scanned nm.activeNotifications).
            factory.showWorking(
                AgentSummary(
                    agentId = "m:no-prune",
                    machineId = "M1",
                    machineName = "PC",
                    sessionName = "Repo",
                    status = AgentStatus.WORKING,
                    activeTask = "Working",
                ),
            )
            assertNotNull(shadowOf(notificationManager).getNotification(NotificationFactory.SUMMARY_TAG, orphanSummaryId))

            // Cancel path still prunes orphan summaries when needed.
            factory.cancelPrompt("01NONEXISTENT")
            assertNull(shadowOf(notificationManager).getNotification(NotificationFactory.SUMMARY_TAG, orphanSummaryId))
        }

    @Test
    fun agentsUpdateOnTextDelegatesWorkingNotificationsSolelyToRoomObserver(): Unit =
        runBlocking {
            val secrets = FakeSecretStore(context, testSession("https://relay.example"))
            val bus = MessageBus()
            val channels = NotificationChannels(context)
            val deduper = NotificationDeduper(db.dedup())
            val factory = NotificationFactory(context, channels, settings, deduper)
            val client = testClient()
            val router = PushRouter(factory, deduper, AndroidPushEnvelopeCrypto(), secrets, settings, db.prompts())
            val connection = RelayConnection(secrets, bus, client, repositoryScope)
            val machines = MachinesRepository(db.machines(), secrets, bus, RelayApi(client, secrets), channels, repositoryScope)
            val agents = AgentsRepository(db.agents(), secrets, bus, connection, settings, repositoryScope)

            val service = Robolectric.buildService(DirectPushService::class.java).get()
            fun inject(name: String, dep: Any) {
                service.javaClass.getDeclaredField(name).apply {
                    isAccessible = true
                    set(service, dep)
                }
            }
            inject("secrets", secrets)
            inject("bus", bus)
            inject("router", router)
            inject("channels", channels)
            inject("machines", machines)
            inject("agents", agents)
            inject("factory", factory)
            inject("baseClient", client)
            inject("networkMonitor", AndroidNetworkMonitor(context))

            val workingAgent =
                AgentSummary(
                    agentId = "m:single-driver",
                    machineId = "M1",
                    machineName = "PC",
                    sessionName = "SingleDriver",
                    status = AgentStatus.WORKING,
                    activeTask = "Testing",
                )
            // Invoke onText WITHOUT starting the Room observer: onText must persist to Room
            // and must NOT directly call factory.showWorking().
            service.javaClass.getDeclaredMethod("onText", String::class.java).apply {
                isAccessible = true
                invoke(service, Envelope.of(MsgType.AGENTS_UPDATE, AgentsUpdate(upsert = listOf(workingAgent))).encode())
            }

            withTimeout(5_000) {
                while (agents.agents.first().none { it.agentId == workingAgent.agentId }) {
                    shadowOf(Looper.getMainLooper()).idle()
                    delay(10)
                }
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(factory.hasWorkingAgents())
            assertNull(
                shadowOf(notificationManager).getNotification(
                    NotificationFactory.WORKING_TAG,
                    stableId("working:${workingAgent.agentId}"),
                ),
            )

            // Once the single Room observer starts, it drives the working notification cleanly.
            val observerJob = service.startWorkingAgentsObserver()
            try {
                val expectedId = stableId("working:${workingAgent.agentId}")
                withTimeout(5_000) {
                    while (
                        !factory.hasWorkingAgents() ||
                        shadowOf(notificationManager).getNotification(NotificationFactory.WORKING_TAG, expectedId) == null
                    ) {
                        shadowOf(Looper.getMainLooper()).idle()
                        delay(10)
                    }
                }
                assertNotNull(
                    shadowOf(notificationManager).getNotification(
                        NotificationFactory.WORKING_TAG,
                        expectedId,
                    ),
                )
            } finally {
                observerJob.cancelAndJoin()
                service.lifecycleScope.coroutineContext[Job]?.cancelAndJoin()
            }
        }

    @Test
    fun cancelWorkingAndReconcileDoNotFireSpuriousForegroundSlotIdleCallbacks() =
        runBlocking {
            val nowMs = 100_000L
            val factory =
                NotificationFactory(
                    context = context,
                    channels = NotificationChannels(context),
                    settings = settings,
                    deduper = NotificationDeduper(db.dedup()),
                    nowMs = { nowMs },
                    workingThrottleMs = 3_000L,
                )
            var idleCallbacks = 0
            factory.bindForegroundSlot(4200) { idleCallbacks++ }

            // Cancelling or reconciling empty when nothing was working must NOT fire onIdle.
            factory.cancelWorking("m:never-worked")
            factory.reconcileWorkingAgents(emptyList())
            assertEquals(0, idleCallbacks)

            val a1 =
                AgentSummary(
                    agentId = "m:a1",
                    machineId = "M1",
                    machineName = "PC",
                    sessionName = "Alpha",
                    status = AgentStatus.WORKING,
                    activeTask = "Task A",
                )
            val a2 =
                AgentSummary(
                    agentId = "m:a2",
                    machineId = "M1",
                    machineName = "PC",
                    sessionName = "Beta",
                    status = AgentStatus.WORKING,
                    activeTask = "Task B",
                )
            factory.reconcileWorkingAgents(listOf(a1))
            assertEquals(0, idleCallbacks)

            // Swapping a1 -> a2 in one reconcile snapshot must NOT flicker through onIdle.
            factory.reconcileWorkingAgents(listOf(a2))
            assertEquals(0, idleCallbacks)

            // Settling the last active agent fires onIdle ONCE; a redundant second cancelWorking fires 0 more times.
            factory.cancelWorking("m:a2")
            assertEquals(1, idleCallbacks)
            factory.cancelWorking("m:a2")
            assertEquals(1, idleCallbacks)
            factory.reconcileWorkingAgents(emptyList())
            assertEquals(1, idleCallbacks)
        }

    @Test
    fun showSettledSuppressesRapidBurstAlertsAndSkipsRedundantSummaryPosts() =
        runBlocking {
            var nowMs = 200_000L
            val factory =
                NotificationFactory(
                    context = context,
                    channels = NotificationChannels(context),
                    settings = settings,
                    deduper = NotificationDeduper(db.dedup()),
                    nowMs = { nowMs },
                    workingThrottleMs = 3_000L,
                )

            fun settled(
                agentId: String,
                preview: String,
            ) = PushSettledBody(
                agentId = agentId,
                agentLabel = "CliniFlow · $agentId",
                machineId = "M1",
                machineName = "PC",
                preview = preview,
            )

            // 1. First settled alerts normally (not silent, not onlyAlertOnce).
            factory.showSettled(settled("m:a1", "First done"))
            val firstNotif = shadowOf(notificationManager).getNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:a1"))
            assertNotNull(firstNotif)
            assertEquals(0, firstNotif.flags and Notification.FLAG_ONLY_ALERT_ONCE)

            // 2. Rapid update for the SAME agent 2s later still updates content, but silences alert.
            nowMs += 2_000L
            factory.showSettled(settled("m:a1", "Second done quickly"))
            val rapidSame = shadowOf(notificationManager).getNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:a1"))
            assertNotNull(rapidSame)
            assertTrue((rapidSame.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0)
            assertTrue(rapidSame.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("Second done quickly"))

            // 3. Another agent settling 3ms after the first alert is also silenced to avoid Android noisy-mute,
            //    and posts the settled summary ONCE.
            nowMs = 200_003L
            factory.showSettled(settled("m:a2", "Other agent done"))
            val rapidOther = shadowOf(notificationManager).getNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:a2"))
            assertNotNull(rapidOther)
            assertTrue((rapidOther.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0)
            val summaryAfterTwo =
                shadowOf(notificationManager).getNotification(NotificationFactory.SUMMARY_TAG, stableId("summary:settled"))
            assertNotNull(summaryAfterTwo)

            // 4. Updating a1's preview refreshes summary:settled with fresh lines, while repeating identical
            //    lines must NOT re-post summary:settled with a new instance.
            nowMs += 1_000L
            factory.showSettled(settled("m:a1", "Third done while 2 active"))
            val summaryRefreshed =
                shadowOf(notificationManager).getNotification(NotificationFactory.SUMMARY_TAG, stableId("summary:settled"))
            assertNotNull(summaryRefreshed)
            val refreshedLines = summaryRefreshed.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES).orEmpty()
            assertTrue(refreshedLines.any { it.toString().contains("Third done while 2 active") })

            nowMs += 1_000L
            factory.showSettled(settled("m:a1", "Third done while 2 active"))
            val summaryStillSame =
                shadowOf(notificationManager).getNotification(NotificationFactory.SUMMARY_TAG, stableId("summary:settled"))
            assertSame(summaryRefreshed, summaryStillSame)

            // 5. After per-agent & global cooldowns pass (15s later), a1 alerts normally again.
            nowMs = 220_000L
            factory.showSettled(settled("m:a1", "Fresh alert after cooldown"))
            val freshAlert = shadowOf(notificationManager).getNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:a1"))
            assertNotNull(freshAlert)
            assertEquals(0, freshAlert.flags and Notification.FLAG_ONLY_ALERT_ONCE)

            // 6. Wall-clock stepping backward must NOT permanently mute settled alerts.
            nowMs = 150_000L
            factory.showSettled(settled("m:a1", "After backward clock jump"))
            val afterBackwardClock =
                shadowOf(notificationManager).getNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:a1"))
            assertNotNull(afterBackwardClock)
            assertEquals(0, afterBackwardClock.flags and Notification.FLAG_ONLY_ALERT_ONCE)

            // 7. Cancelling one settled notification prunes summary:settled; posting a second again re-creates summary.
            factory.cancelNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:a1"))
            factory.cancelNotification(NotificationFactory.SETTLED_TAG, stableId("settled:m:a2"))
            assertNull(shadowOf(notificationManager).getNotification(NotificationFactory.SUMMARY_TAG, stableId("summary:settled")))
            nowMs = 300_000L
            factory.showSettled(settled("m:a1", "Back 1"))
            nowMs = 305_000L
            factory.showSettled(settled("m:a2", "Back 2"))
            val recreatedSummary =
                shadowOf(notificationManager).getNotification(NotificationFactory.SUMMARY_TAG, stableId("summary:settled"))
            assertNotNull(recreatedSummary)
            Unit
        }

    @Test
    fun workingRenderKeysIgnoreNonRenderedMetadataChurn() {
        val base =
            AgentSummary(
                agentId = "m:a1",
                machineId = "M1",
                machineName = "PC",
                sessionName = "CliniFlow",
                status = AgentStatus.WORKING,
                activeTask = "Building",
                lastSeenAt = 1_000L,
                contextTokens = 12_000,
                progress = 40,
            )
        val sameRendered = base.copy(lastSeenAt = 9_999L, contextTokens = 18_500, contextPercent = 32)
        val changedProgress = base.copy(progress = 45)
        assertTrue(DirectPushService.workingRenderKeysEqual(listOf(base), listOf(sameRendered)))
        assertFalse(DirectPushService.workingRenderKeysEqual(listOf(base), listOf(changedProgress)))
    }

    @Test
    fun postIdleTrayIfNeededDeduplicatesConsecutiveIdenticalIdleStatesAndRestoresAfterWorking() =
        runBlocking {
            val factory =
                NotificationFactory(
                    context = context,
                    channels = NotificationChannels(context),
                    settings = settings,
                    deduper = NotificationDeduper(db.dedup()),
                )
            val service = Robolectric.buildService(DirectPushService::class.java).get()
            service.javaClass.getDeclaredField("factory").apply {
                isAccessible = true
                set(service, factory)
            }

            val idle1 =
                DirectPushService.ServiceTrayState(
                    pcs = 1,
                    connected = true,
                    sleeping = false,
                    workingCount = 0,
                    totalAgents = 3,
                    waitingCount = 0,
                    projectNames = listOf("CliniFlow"),
                )
            val idle2 = idle1.copy(waitingCount = 1)
            var restoredOnIdle = 0
            factory.bindForegroundSlot(4200) {
                if (service.postIdleTrayIfNeeded(idle2)) {
                    restoredOnIdle++
                }
            }

            // First idle state posts, second identical idle state is deduplicated.
            assertTrue(service.postIdleTrayIfNeeded(idle1))
            assertFalse(service.postIdleTrayIfNeeded(idle1))

            // Different idle state updates the notification.
            assertTrue(service.postIdleTrayIfNeeded(idle2))
            assertFalse(service.postIdleTrayIfNeeded(idle2))

            // While an agent is working in slot 4200, idle tray restoration is suppressed
            // and the cached idle key (idle2) is cleared atomically under workingLock.
            factory.showWorking(
                AgentSummary(
                    agentId = "m:work-1",
                    machineId = "M1",
                    machineName = "PC",
                    sessionName = "CliniFlow",
                    status = AgentStatus.WORKING,
                    activeTask = "Compiling",
                ),
            )
            assertFalse(service.postIdleTrayIfNeeded(idle1))
            assertFalse(service.postIdleTrayIfNeeded(idle2))

            // Returning to idle MUST restore slot 4200 even when restoring the exact same idle2
            // that was posted right before showWorking, and a subsequent duplicate call is deduplicated.
            factory.cancelWorking("m:work-1")
            assertEquals(1, restoredOnIdle)
            assertFalse(service.postIdleTrayIfNeeded(idle2))

            // After unbindForegroundSlot() (service teardown), idle posts must be refused so
            // an in-flight coroutine cannot resurrect an ongoing notification after onDestroy().
            factory.unbindForegroundSlot()
            assertFalse(service.postIdleTrayIfNeeded(idle1))
        }

    @Test
    fun startTrayStateObserverCoalescesBurstReconnectUpdatesBelowAndroidRateLimit() =
        runBlocking {
            val factory =
                NotificationFactory(
                    context = context,
                    channels = NotificationChannels(context),
                    settings = settings,
                    deduper = NotificationDeduper(db.dedup()),
                )
            factory.bindForegroundSlot(4200) {}
            val service = Robolectric.buildService(DirectPushService::class.java).get()
            service.javaClass.getDeclaredField("factory").apply {
                isAccessible = true
                set(service, factory)
            }
            val nm = context.getSystemService(android.app.NotificationManager::class.java)
            val shadowNm = org.robolectric.Shadows.shadowOf(nm)
            nm.cancelAll()

            val trayFlow =
                kotlinx.coroutines.flow.MutableSharedFlow<DirectPushService.ServiceTrayState>(
                    extraBufferCapacity = 32,
                )
            val postedCount = java.util.concurrent.atomic.AtomicInteger(0)
            val observerJob =
                service.startTrayStateObserver(
                    trayStateFlow = trayFlow,
                    debounceMs = 150L,
                    onPostIdle = { st ->
                        val didPost = service.postIdleTrayIfNeeded(st)
                        if (didPost) postedCount.incrementAndGet()
                        didPost
                    },
                )
            try {
                // Ensure the collector is subscribed before emitting so all 25 items hit debounce().
                withTimeout(5_000) {
                    trayFlow.subscriptionCount.first { it > 0 }
                }
                for (count in 1..25) {
                    assertTrue(
                        trayFlow.tryEmit(
                            DirectPushService.ServiceTrayState(
                                pcs = 1,
                                connected = true,
                                sleeping = false,
                                workingCount = 0,
                                totalAgents = count,
                                waitingCount = 0,
                                projectNames = listOf("Proj$count"),
                            ),
                        ),
                    )
                }
                withTimeout(5_000) {
                    while (postedCount.get() < 1) {
                        delay(10)
                    }
                }
            } finally {
                observerJob.cancelAndJoin()
                factory.unbindForegroundSlot()
            }

            // Coalesced into a single notify() call carrying the final state (25 agents).
            assertEquals(1, postedCount.get(), "Burst of 25 tray updates must coalesce into 1 notify() call")
            val posted =
                shadowNm.allNotifications.filter {
                    it.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()?.contains("25") == true ||
                        it.extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString()?.contains("25") == true
                }
            assertTrue(posted.isNotEmpty(), "Final coalesced notification must reflect all 25 agents")
        }
}
