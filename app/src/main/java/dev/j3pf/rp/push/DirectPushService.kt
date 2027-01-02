package dev.j3pf.rp.push

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.BuildConfig
import dev.j3pf.rp.MainActivity
import dev.j3pf.rp.R
import dev.j3pf.rp.data.db.PromptDao
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.net.DirectTunnelHint
import dev.j3pf.rp.data.net.MessageBus
import dev.j3pf.rp.data.net.ReconnectingSocket
import dev.j3pf.rp.data.net.RelayConnection
import dev.j3pf.rp.data.ports.AppLifecycleMonitor
import dev.j3pf.rp.data.ports.NetworkMonitor
import dev.j3pf.rp.data.repo.AgentsRepository
import dev.j3pf.rp.data.repo.MachinesRepository
import dev.j3pf.rp.data.secure.SecretStore
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.AgentsUpdate
import dev.j3pf.rp.protocol.AppHello
import dev.j3pf.rp.protocol.AppInfo
import dev.j3pf.rp.protocol.AppState
import dev.j3pf.rp.protocol.AppWelcome
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.PushAck
import dev.j3pf.rp.protocol.PushCrypto
import dev.j3pf.rp.protocol.PushNotify
import dev.j3pf.rp.protocol.Ulid
import dev.j3pf.rp.util.agentTitle
import dev.j3pf.rp.util.lastSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * Canal directo de push (independiente de Google): servicio en primer plano `remoteMessaging` con WebSocket a
 * `/ws/app?mode=direct`, keepalive dirigido por el relay (sin ping redundante del cliente), reconexión con backoff
 * + `NetworkCallback`. Recibe `push.notify` y responde `push.ack`. Se arranca en `BOOT_COMPLETED` y al abrir la app.
 *
 * Sólo reenvía al bus los mensajes `prompt.*`: `agents.update`/`app.welcome` de este modo vienen resumidos y
 * sobrescribirían datos completos de la conexión de primer plano.
 */
@AndroidEntryPoint
class DirectPushService : LifecycleService() {
    @Inject lateinit var secrets: SecretStore

    @Inject lateinit var bus: MessageBus

    @Inject lateinit var router: PushRouter

    @Inject lateinit var channels: NotificationChannels

    @Inject lateinit var machines: MachinesRepository

    @Inject lateinit var agents: AgentsRepository

    @Inject lateinit var factory: NotificationFactory

    @Inject lateinit var baseClient: OkHttpClient

    @Inject lateinit var networkMonitor: NetworkMonitor

    @Inject lateinit var lifecycleMonitor: AppLifecycleMonitor

    @Inject lateinit var pushTokenProvider: PushTokenProvider

    @Inject lateinit var promptDao: PromptDao

    @Inject lateinit var relayConnection: RelayConnection

    private lateinit var socket: ReconnectingSocket

    private val screenInteractive = MutableStateFlow(true)
    private val deviceIdleOrSaver = MutableStateFlow(false)
    private val idleStandby = MutableStateFlow(false)
    private val hasActiveWorkState = MutableStateFlow(false)
    private val fcmActiveForSession = MutableStateFlow(false)
    private val hasAlternatePushChannel = MutableStateFlow(false)
    private var powerReceiver: BroadcastReceiver? = null
    private var directSocketStarted = false
    private var unregisterDirectoryUsableListener: (() -> Unit)? = null

    @Volatile
    private var activeSocketSession: DirectSessionIdentity? = null

    @Volatile
    private var lastTrayState: ServiceTrayState? = null

    override fun onCreate() {
        super.onCreate()
        channels.ensureServiceChannel()
        if (!goForeground(buildNotification(0, false, false))) {
            return
        }
        ensureSessionAndE2eReady(secrets)
        factory.bindForegroundSlot(NOTIF_ID) {
            val st =
                lastTrayState ?: ServiceTrayState(
                    pcs = 0,
                    connected = true,
                    sleeping = false,
                    workingCount = 0,
                    totalAgents = 0,
                    waitingCount = 0,
                    projectNames = emptyList(),
                    expiredQuickTunnel = false,
                )
            postIdleTrayIfNeeded(st)
        }

        val powerManager = getSystemService(PowerManager::class.java)

        fun refreshPowerState() {
            val interactive = powerManager?.isInteractive ?: true
            val isDoze = powerManager?.isDeviceIdleMode == true
            val isSaver = powerManager?.isPowerSaveMode == true
            screenInteractive.value = interactive
            deviceIdleOrSaver.value = isDoze || (isSaver && !interactive)
            if (interactive) {
                idleStandby.value = false
            }
        }
        refreshPowerState()

        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context?,
                    intent: Intent?,
                ) {
                    refreshPowerState()
                }
            }
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
            }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        powerReceiver = receiver

        val client = createDirectSocketClient(baseClient)
        socket =
            ReconnectingSocket(
                networkMonitor = networkMonitor,
                client = client,
                scope = lifecycleScope,
                requestProvider = ::buildDirectSocketRequest,
                onSocketOpen = open@{ ws ->
                    val s = secrets.current() ?: return@open
                    ws.send(
                        Envelope.of(MsgType.APP_HELLO, AppHello(s.deviceId, AppInfo(BuildConfig.VERSION_NAME), caps = E2eContentHub.advertisedCaps()), id = Ulid.new()).encode(),
                    )
                    ws.send(encodeAppState(screenInteractive.value))
                },
                onSocketText = ::onText,
            )
        registerDirectoryUsableListener()

        lifecycleScope.launch {
            screenInteractive
                .drop(1)
                .collect { screenOn ->
                    if (socket.isConnected) {
                        socket.send(encodeAppState(screenOn))
                    }
                }
        }

        lifecycleScope.launch {
            socket.state.collect { st ->
                handleSocketStateChange(st)
            }
        }

        var lastObservedSession: DirectSessionIdentity? = secrets.current().toDirectSessionIdentity()
        lifecycleScope.launch {
            secrets.session
                .map { it.toDirectSessionIdentity() }
                .distinctUntilChanged()
                .collectLatest { identity ->
                    val previous = lastObservedSession
                    lastObservedSession = identity
                    val isDirect = identity?.isDirect == true
                    if (identity == null || isDirect) {
                        fcmActiveForSession.value = false
                        hasAlternatePushChannel.value = false
                    }
                    handleSessionIdentityChange(previous, identity)
                    if (identity == null || isDirect) {
                        return@collectLatest
                    }
                    val token =
                        if (BuildConfig.FLAVOR == "fcm" && ::pushTokenProvider.isInitialized) {
                            try {
                                withTimeoutOrNull(TOKEN_FETCH_TIMEOUT_MS) {
                                    pushTokenProvider.currentToken()
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                        } else {
                            null
                        }
                    fcmConfirmedRelayId.collect { confirmedRelayId ->
                        val active = confirmedRelayId != null && confirmedRelayId == identity.relayId
                        fcmActiveForSession.value = active
                        hasAlternatePushChannel.value =
                            resolveHasAlternatePushChannel(
                                flavor = BuildConfig.FLAVOR,
                                isDirectSession = false,
                                fcmToken = token,
                                fcmActiveForSession = active,
                            )
                    }
                }
        }

        val hasActiveWork =
            agents.agents
                .map { list ->
                    list.any {
                        it.status == AgentStatus.WORKING ||
                            it.status == AgentStatus.COMPACTING ||
                            it.openPromptCount > 0
                    }
                }.distinctUntilChanged()

        lifecycleScope.launch {
            combine(
                lifecycleMonitor.isForeground,
                screenInteractive,
                hasActiveWork,
                hasAlternatePushChannel,
            ) { fg, interactive, active, hasAlt ->
                hasAlt && !fg && !interactive && !active
            }.distinctUntilChanged()
                .collectLatest { canSleep ->
                    if (canSleep) {
                        delay(IDLE_STANDBY_TIMEOUT_MS)
                        idleStandby.value = true
                    } else {
                        idleStandby.value = false
                    }
                }
        }

        lifecycleScope.launch {
            combine(
                lifecycleMonitor.isForeground,
                deviceIdleOrSaver,
                idleStandby,
                hasActiveWork,
                hasAlternatePushChannel,
            ) { inForeground, constrained, standby, active, hasAlt ->
                hasActiveWorkState.value = active
                shouldRunDirectSocket(
                    inForeground = inForeground,
                    deviceIdleOrSaver = constrained,
                    idleStandby = standby,
                    hasActiveWork = active,
                    hasAlternatePushChannel = hasAlt,
                )
            }.distinctUntilChanged()
                .collect { shouldRun ->
                    if (!shouldRun) {
                        if (directSocketStarted) {
                            directSocketStarted = false
                            socket.stop()
                        }
                    } else if (secrets.current() != null) {
                        directSocketStarted = true
                        socket.start()
                        socket.retryNow()
                    }
                }
        }

        val agentStats =
            agents.agents
                .map { list ->
                    val working = list.filter { it.status == AgentStatus.WORKING || it.status == AgentStatus.COMPACTING }
                    val waiting =
                        list.count {
                            it.openPromptCount > 0 ||
                                it.status == AgentStatus.WAITING_INPUT
                        }
                    val targetList = working.ifEmpty { list }
                    val names =
                        targetList
                            .map { a ->
                                val raw = a.sessionName?.trim().orEmpty()
                                when {
                                    raw.contains(" · ") -> raw.substringBefore(" · ").trim()
                                    else -> lastSegment(a.cwd).ifEmpty { agentTitle(a.sessionName, a.cwd, a.agentId) }
                                }
                            }.filter { it.isNotBlank() }
                            .distinct()
                            .take(4)
                    AgentTrayStats(
                        workingCount = working.size,
                        totalAgents = list.size,
                        waitingCount = waiting,
                        projectNames = names,
                    )
                }.distinctUntilChanged()

        val powerSleepEligible =
            combine(deviceIdleOrSaver, idleStandby, hasAlternatePushChannel) { constrained, standby, hasAlt ->
                hasAlt && (constrained || standby)
            }.distinctUntilChanged()

        val expiredQuickTunnel =
            combine(secrets.session, socket.consecutiveFailures) { session, failures ->
                DirectTunnelHint.isLikelyExpiredQuickTunnel(
                    relayUrl = session?.relayUrl,
                    isDirect = session?.isDirect == true,
                    consecutiveFailures = failures,
                )
            }.distinctUntilChanged()

        val connectionSnapshot =
            combine(
                socket.state,
                relayConnection.state,
                lifecycleMonitor.isForeground,
            ) { directSt, fgSt, fg ->
                Triple(directSt, fgSt, fg)
            }.distinctUntilChanged()

        val connAndPower =
            combine(
                connectionSnapshot,
                machines.machinesState,
                powerSleepEligible,
                expiredQuickTunnel,
            ) { (directSt, fgSt, fg), ms, canSleep, tunnelExpired ->
                val connected =
                    resolveServiceConnected(
                        directState = directSt,
                        inForeground = fg,
                        foregroundState = fgSt,
                    )
                val sleeping = !fg && !connected && canSleep
                ConnTrayState(
                    connected = connected,
                    pcs = ms.size,
                    sleeping = sleeping,
                    expiredQuickTunnel = !connected && !sleeping && tunnelExpired,
                )
            }.distinctUntilChanged()

        val trayStateFlow =
            combine(connAndPower, agentStats) { conn, stats ->
                ServiceTrayState(
                    pcs = conn.pcs,
                    connected = conn.connected,
                    sleeping = conn.sleeping,
                    workingCount = stats.workingCount,
                    totalAgents = stats.totalAgents,
                    waitingCount = stats.waitingCount,
                    projectNames = stats.projectNames,
                    expiredQuickTunnel = conn.expiredQuickTunnel,
                )
            }
        startTrayStateObserver(trayStateFlow)

        startWorkingAgentsObserver()
    }

    @OptIn(FlowPreview::class)
    internal fun startTrayStateObserver(
        trayStateFlow: Flow<ServiceTrayState>,
        debounceMs: Long = TRAY_UPDATE_DEBOUNCE_MS,
        onPostIdle: (ServiceTrayState) -> Boolean = ::postIdleTrayIfNeeded,
    ): Job =
        lifecycleScope.launch(Dispatchers.Default) {
            trayStateFlow
                .distinctUntilChanged()
                .onEach { lastTrayState = it }
                .let { flow -> if (debounceMs > 0L) flow.debounce(debounceMs) else flow }
                .collect { st ->
                    if (st.workingCount == 0 && !factory.hasWorkingAgents()) {
                        onPostIdle(st)
                    }
                }
        }

    @OptIn(FlowPreview::class)
    internal fun startWorkingAgentsObserver(debounceMs: Long = WORKING_UPDATE_DEBOUNCE_MS): Job =
        lifecycleScope.launch(Dispatchers.Default) {
            agents.agents
                .map { list -> list.filter { it.status == AgentStatus.WORKING || it.status == AgentStatus.COMPACTING } }
                .distinctUntilChanged { old, new -> workingRenderKeysEqual(old, new) }
                .let { flow -> if (debounceMs > 0L) flow.debounce(debounceMs) else flow }
                .collect { working ->
                    factory.reconcileWorkingAgents(working)
                }
        }

    internal fun postIdleTrayIfNeeded(st: ServiceTrayState): Boolean {
        val idle = st.copy(workingCount = 0)
        return factory.postForegroundIdleIfNeeded(notifId = NOTIF_ID, stateKey = idle) {
            buildNotification(
                pcs = idle.pcs,
                connected = idle.connected,
                sleeping = idle.sleeping,
                workingCount = 0,
                totalAgents = idle.totalAgents,
                waitingCount = idle.waitingCount,
                projectNames = idle.projectNames,
                expiredQuickTunnel = idle.expiredQuickTunnel,
            )
        }
    }

    internal fun announceDirectHelloIfConnected(): Boolean {
        if (!::socket.isInitialized || !socket.isConnected) return false
        val s = secrets.current() ?: return false
        return socket.send(
            Envelope
                .of(
                    MsgType.APP_HELLO,
                    AppHello(s.deviceId, AppInfo(BuildConfig.VERSION_NAME), caps = E2eContentHub.advertisedCaps()),
                    id = Ulid.new(),
                ).encode(),
        )
    }

    internal fun registerDirectoryUsableListener(): () -> Unit {
        unregisterDirectoryUsableListener?.invoke()
        val unregister =
            E2eContentHub.addDirectoryUsableListener {
                announceDirectHelloIfConnected()
            }
        unregisterDirectoryUsableListener = unregister
        return unregister
    }

    internal fun buildDirectSocketRequest(): Request? {
        val current = secrets.current()
        activeSocketSession = current.toDirectSessionIdentity()
        return current?.let { s ->
            runCatching {
                Request
                    .Builder()
                    .url("${s.wsBase}/ws/app?mode=direct")
                    .header("Authorization", "Bearer ${s.deviceToken}")
                    .build()
            }.getOrNull()
        }
    }

    internal fun handleSocketStateChange(st: ConnState): Boolean {
        if (st !is ConnState.Fatal) return false
        val currentSession = secrets.current().toDirectSessionIdentity()
        val isStillFatal = !::socket.isInitialized || socket.state.value === st
        if (shouldStopServiceOnFatal(activeSocketSession, currentSession, isStillFatal)) {
            stopSelf()
            return true
        }
        return false
    }

    internal fun handleSessionIdentityChange(
        previous: DirectSessionIdentity?,
        current: DirectSessionIdentity?,
    ): Boolean {
        if (current == null) {
            if (::socket.isInitialized && directSocketStarted) {
                directSocketStarted = false
                socket.stop()
            }
            activeSocketSession = null
            clearFcmActive()
            PushCrypto.clearCachedKey()
            stopSelf()
            return true
        }
        if (!::socket.isInitialized) return false
        if (!shouldRestartDirectSocketForSessionChange(previous, current)) {
            return false
        }
        if (directSocketStarted || socket.state.value is ConnState.Fatal) {
            directSocketStarted = false
            socket.stop()
        }
        activeSocketSession = null
        if (currentShouldRunDirectSocket()) {
            directSocketStarted = true
            socket.start()
        }
        return true
    }

    private fun currentShouldRunDirectSocket(): Boolean =
        shouldRunDirectSocket(
            inForeground = if (::lifecycleMonitor.isInitialized) lifecycleMonitor.isForeground.value else false,
            deviceIdleOrSaver = deviceIdleOrSaver.value,
            idleStandby = idleStandby.value,
            hasActiveWork = hasActiveWorkState.value,
            hasAlternatePushChannel = hasAlternatePushChannel.value,
        )

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        super.onStartCommand(intent, flags, startId)
        if (!::socket.isInitialized) {
            stopSelf()
            return START_NOT_STICKY
        }
        val currentSession =
            when (val recovery = ensureSessionAndE2eReady(secrets)) {
                is SessionRecoveryResult.Ready -> recovery.session
                is SessionRecoveryResult.TransientError -> {
                    Log.w(TAG, "Stopping DirectPushService due to transient Keystore error on start", recovery.cause)
                    stopSelf()
                    return START_NOT_STICKY
                }
                SessionRecoveryResult.LoggedOut -> {
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
        val currentIdentity = currentSession.toDirectSessionIdentity()
        if (currentSession.isDirect) {
            fcmActiveForSession.value = false
            hasAlternatePushChannel.value = false
        }
        idleStandby.value = false
        val activeSession = activeSocketSession
        if (activeSession != null && !activeSession.matchesEndpoint(currentIdentity)) {
            if (directSocketStarted || socket.state.value is ConnState.Fatal) {
                directSocketStarted = false
                socket.stop()
            }
            activeSocketSession = null
        }
        if (currentShouldRunDirectSocket()) {
            directSocketStarted = true
            socket.start()
            socket.retryNow()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        unregisterDirectoryUsableListener?.invoke()
        unregisterDirectoryUsableListener = null
        if (::factory.isInitialized) {
            factory.unbindForegroundSlot()
        }
        powerReceiver?.let { receiver ->
            runCatching { unregisterReceiver(receiver) }
        }
        powerReceiver = null
        if (::socket.isInitialized && directSocketStarted) {
            directSocketStarted = false
            socket.stop()
        }
        super.onDestroy()
    }

    private fun onText(text: String) {
        val env = Envelope.parseOrNull(text) ?: return
        when (env.t) {
            MsgType.PUSH_NOTIFY ->
                lifecycleScope.launch(Dispatchers.Default) {
                    idleStandby.value = false
                    val n = runCatching { env.body<PushNotify>() }.getOrNull() ?: return@launch
                    try {
                        val handled = router.handleDirect(n.k, n.body, n.pushId, n.enc)
                        if (handled) {
                            n.pushId?.let { socket.send(Envelope.of(MsgType.PUSH_ACK, PushAck(it)).encode()) }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
            MsgType.PROMPT_OPENED, MsgType.PROMPT_RESOLVED -> {
                if (env.t == MsgType.PROMPT_OPENED) {
                    idleStandby.value = false
                }
                bus.publish(env)
            }
            MsgType.AGENTS_UPDATE ->
                lifecycleScope.launch(Dispatchers.Default) {
                    val u = runCatching { env.body<AgentsUpdate>() }.getOrNull() ?: return@launch
                    try {
                        agents.applyAgentsUpdate(u)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                    if (u.upsert.any { it.status == AgentStatus.WORKING || it.status == AgentStatus.COMPACTING }) {
                        idleStandby.value = false
                    }
                }
            MsgType.APP_WELCOME ->
                lifecycleScope.launch(Dispatchers.Default) {
                    val w = runCatching { env.body<AppWelcome>() }.getOrNull() ?: return@launch
                    val working = w.agents.filter { it.status == AgentStatus.WORKING || it.status == AgentStatus.COMPACTING }
                    if (working.isNotEmpty()) {
                        idleStandby.value = false
                    }
                    try {
                        val welcomeById = w.agents.associateBy { it.agentId }
                        val locallyWorkingIds =
                            runCatching { agents.agents.first() }
                                .getOrDefault(emptyList())
                                .filter { it.status == AgentStatus.WORKING || it.status == AgentStatus.COMPACTING }
                                .map { it.agentId }
                                .toSet()
                        val finishedInWelcome =
                            locallyWorkingIds.mapNotNull { id ->
                                welcomeById[id]?.takeIf {
                                    it.status != AgentStatus.WORKING && it.status != AgentStatus.COMPACTING
                                }
                            }
                        val removedWorkingIds = locallyWorkingIds.filter { it !in welcomeById }
                        val upsertAgents = (working + finishedInWelcome).distinctBy { it.agentId }
                        if (upsertAgents.isNotEmpty() || removedWorkingIds.isNotEmpty()) {
                            agents.applyAgentsUpdate(AgentsUpdate(upsert = upsertAgents, remove = removedWorkingIds))
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                    try {
                        factory.reconcileWorkingAgents(working)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                    val relayId = secrets.current()?.relayId
                    if (relayId != null && ::promptDao.isInitialized) {
                        try {
                            val openIds = w.openPrompts.mapTo(HashSet()) { it.promptId }
                            val stalePromptIds = promptDao.listOpenIds(relayId).filterNot { it in openIds }
                            if (stalePromptIds.isNotEmpty()) {
                                promptDao.resolveMissing(relayId, w.openPrompts.map { it.promptId }, System.currentTimeMillis())
                                stalePromptIds.forEach { factory.cancelPrompt(it) }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                        }
                    }
                }
        }
    }

    private fun goForeground(n: Notification): Boolean =
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING)
            } else {
                startForeground(NOTIF_ID, n)
            }
            true
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= 31 && e is android.app.ForegroundServiceStartNotAllowedException) {
                Log.w(TAG, "startForeground rejected with ForegroundServiceStartNotAllowedException", e)
            } else {
                Log.w(TAG, "startForeground failed", e)
            }
            stopSelf()
            false
        }

    private data class AgentTrayStats(
        val workingCount: Int,
        val totalAgents: Int,
        val waitingCount: Int,
        val projectNames: List<String>,
    )

    private data class ConnTrayState(
        val connected: Boolean,
        val pcs: Int,
        val sleeping: Boolean,
        val expiredQuickTunnel: Boolean,
    )

    internal data class ServiceTrayState(
        val pcs: Int,
        val connected: Boolean,
        val sleeping: Boolean,
        val workingCount: Int,
        val totalAgents: Int,
        val waitingCount: Int,
        val projectNames: List<String>,
        val expiredQuickTunnel: Boolean = false,
    )

    private fun buildNotification(
        pcs: Int,
        connected: Boolean,
        sleeping: Boolean,
        workingCount: Int = 0,
        totalAgents: Int = 0,
        waitingCount: Int = 0,
        projectNames: List<String> = emptyList(),
        expiredQuickTunnel: Boolean = false,
    ): Notification {
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val (title, subtitle) =
            resolveServiceNotificationText(
                pcs = pcs,
                connected = connected,
                sleeping = sleeping,
                workingCount = workingCount,
                totalAgents = totalAgents,
                waitingCount = waitingCount,
                projectNames = projectNames,
                expiredQuickTunnel = expiredQuickTunnel,
                defaultTitle = getString(R.string.service_title),
            )
        return NotificationCompat
            .Builder(this, NotificationChannels.SERVICE_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_rp)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setStyle(NotificationCompat.BigTextStyle().bigText(subtitle))
            .setGroup(NotificationFactory.SERVICE_GROUP_KEY)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(open)
            .build()
    }

    companion object {
        private const val TAG = "DirectPushService"
        private const val NOTIF_ID = 4200
        private const val IDLE_STANDBY_TIMEOUT_MS = 10 * 60_000L
        private const val TRAY_UPDATE_DEBOUNCE_MS = 350L
        private const val WORKING_UPDATE_DEBOUNCE_MS = 250L
        private const val TOKEN_FETCH_TIMEOUT_MS = 5_000L

        private const val DIRECT_SOCKET_READ_TIMEOUT_SECONDS = 110L

        private val fcmConfirmedRelayId = MutableStateFlow<String?>(null)

        /** Marks FCM as confirmed active end-to-end for [relayId] after a real FCM delivery. */
        internal fun markFcmActive(relayId: String) {
            if (relayId.isNotBlank()) {
                fcmConfirmedRelayId.value = relayId
            }
        }

        /** Clears any confirmed FCM status (e.g. on logout or Direct Mode switch). */
        internal fun clearFcmActive() {
            fcmConfirmedRelayId.value = null
        }

        internal fun resolveServiceConnected(
            directState: ConnState,
            inForeground: Boolean,
            foregroundState: ConnState,
        ): Boolean =
            if (inForeground) {
                foregroundState == ConnState.Connected
            } else {
                directState == ConnState.Connected
            }

        internal fun createDirectSocketClient(base: OkHttpClient): OkHttpClient =
            base
                .newBuilder()
                .pingInterval(0, TimeUnit.SECONDS)
                .readTimeout(DIRECT_SOCKET_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()

        internal fun encodeAppState(screenOn: Boolean): String =
            Envelope.of(MsgType.APP_STATE, AppState(screenOn = screenOn)).encode()

        internal fun workingRenderKeysEqual(
            old: List<AgentSummary>,
            new: List<AgentSummary>,
        ): Boolean {
            if (old.size != new.size) return false
            for (i in old.indices) {
                val a = old[i]
                val b = new[i]
                if (
                    a.agentId != b.agentId ||
                    a.machineId != b.machineId ||
                    a.machineName != b.machineName ||
                    a.machineContext != b.machineContext ||
                    a.status != b.status ||
                    a.redacted != b.redacted ||
                    a.sessionName != b.sessionName ||
                    a.cwd != b.cwd ||
                    a.gitBranch != b.gitBranch ||
                    a.activeTask != b.activeTask ||
                    a.lastMessagePreview != b.lastMessagePreview ||
                    a.todoTotal != b.todoTotal ||
                    a.todoCompleted != b.todoCompleted ||
                    a.progress != b.progress
                ) {
                    return false
                }
            }
            return true
        }

        internal fun resolveServiceNotificationText(
            pcs: Int,
            connected: Boolean,
            sleeping: Boolean,
            workingCount: Int = 0,
            totalAgents: Int = 0,
            waitingCount: Int = 0,
            projectNames: List<String> = emptyList(),
            expiredQuickTunnel: Boolean = false,
            defaultTitle: String = "RemotePi conectado",
        ): Pair<String, String> {
            val title =
                when {
                    sleeping -> "RP en reposo · ahorro de batería"
                    !connected && expiredQuickTunnel -> "Túnel vencido — escanea el nuevo QR de /rp serve"
                    !connected -> "RP reconectando…"
                    workingCount > 0 ->
                        "RP activo · $workingCount ${if (workingCount == 1) "agente trabajando" else "agentes trabajando"}"
                    totalAgents > 0 ->
                        "RP conectado · $totalAgents ${if (totalAgents == 1) "agente en línea" else "agentes en línea"}"
                    pcs == 1 -> "RP conectado · 1 PC"
                    pcs > 1 -> "RP conectado · $pcs PCs"
                    else -> defaultTitle
                }
            val subtitle =
                when {
                    sleeping -> "Se reactivará al encender la pantalla o recibir actividad"
                    !connected && expiredQuickTunnel ->
                        "La URL temporal de Cloudflare cambió. Abre Ajustes para actualizar la URL."
                    !connected -> "Reintentando conexión en segundo plano"
                    workingCount > 0 -> {
                        val projects = projectNames.joinToString(", ").ifEmpty { "$totalAgents en línea" }
                        val waitSuffix = if (waitingCount > 0) " · $waitingCount esperando respuesta" else ""
                        "En curso: $projects$waitSuffix"
                    }
                    totalAgents > 0 -> {
                        val projects = projectNames.joinToString(", ")
                        val pcSuffix = if (pcs > 0) " · $pcs ${if (pcs == 1) "PC" else "PCs"}" else ""
                        if (projects.isNotEmpty()) "Proyectos: $projects$pcSuffix" else "Listo para recibir avisos$pcSuffix"
                    }
                    else -> "Canal directo activo para notificaciones en tiempo real"
                }
            return title to subtitle
        }

        internal data class DirectSessionIdentity(
            val relayUrl: String,
            val deviceToken: String,
            val isDirect: Boolean,
            val relayId: String = "",
        ) {
            fun matchesEndpoint(other: DirectSessionIdentity?): Boolean =
                other != null && relayUrl == other.relayUrl && deviceToken == other.deviceToken
        }

        internal fun Session?.toDirectSessionIdentity(): DirectSessionIdentity? =
            this?.let { DirectSessionIdentity(it.relayUrl, it.deviceToken, it.isDirect, it.relayId) }

        internal fun shouldRestartDirectSocketForSessionChange(
            previous: DirectSessionIdentity?,
            current: DirectSessionIdentity?,
        ): Boolean {
            if (current == null) return previous != null
            if (previous == null) return true
            return !previous.matchesEndpoint(current)
        }

        internal fun shouldStopServiceOnFatal(
            socketSession: DirectSessionIdentity?,
            currentSession: DirectSessionIdentity?,
            isCurrentSocketStateFatal: Boolean = true,
        ): Boolean {
            if (!isCurrentSocketStateFatal) return false
            if (currentSession == null) return true
            if (socketSession == null) return true
            return socketSession.matchesEndpoint(currentSession)
        }

        internal fun resolveHasAlternatePushChannel(
            flavor: String,
            isDirectSession: Boolean,
            fcmToken: String?,
            fcmActiveForSession: Boolean = true,
        ): Boolean =
            !isDirectSession &&
                flavor == "fcm" &&
                !fcmToken.isNullOrBlank() &&
                fcmActiveForSession

        /**
         * Determines whether the background direct WebSocket must remain active.
         * Without an alternate push channel (e.g., Google-free `direct` flavor), the relay-driven
         * heartbeat socket stays alive across idle standby and Doze/Power Save so prompts and errors
         * are never silently missed.
         */
        internal fun shouldRunDirectSocket(
            inForeground: Boolean,
            deviceIdleOrSaver: Boolean,
            idleStandby: Boolean,
            hasActiveWork: Boolean,
            hasAlternatePushChannel: Boolean,
        ): Boolean {
            if (inForeground) return false
            if (!hasAlternatePushChannel) return true
            val sleeping = (deviceIdleOrSaver && !hasActiveWork) || idleStandby
            return !sleeping
        }

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, DirectPushService::class.java))
            } catch (e: Exception) {
                if (Build.VERSION.SDK_INT >= 31 && e is android.app.ForegroundServiceStartNotAllowedException) {
                    Log.w(TAG, "DirectPushService start rejected with ForegroundServiceStartNotAllowedException", e)
                } else {
                    Log.w(TAG, "Failed to start DirectPushService", e)
                }
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, DirectPushService::class.java))
        }
    }
}
