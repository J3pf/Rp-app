package dev.j3pf.rp.data.net

import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.BuildConfig
import dev.j3pf.rp.client.ws.RelayWsClient
import dev.j3pf.rp.data.ports.AppLifecycleMonitor
import dev.j3pf.rp.data.ports.NetworkMonitor
import dev.j3pf.rp.data.ports.NetworkObserver
import dev.j3pf.rp.data.secure.SecretStore
import dev.j3pf.rp.di.AppScope
import dev.j3pf.rp.protocol.AppHello
import dev.j3pf.rp.protocol.AppInfo
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.Ulid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

private object UnmonitoredNetworkMonitor : NetworkMonitor {
    override val isOnline: StateFlow<Boolean> = MutableStateFlow(false)

    override fun register(observer: NetworkObserver) = Unit

    override fun unregister() = Unit
}

private object UnobservedAppLifecycleMonitor : AppLifecycleMonitor {
    override val isForeground: StateFlow<Boolean> = MutableStateFlow(false)

    override fun observe(
        onForeground: () -> Unit,
        onBackground: () -> Unit,
    ) = Unit
}

/**
 * WebSocket completo `/ws/app?mode=foreground` mientras la app está en primer plano.
 * Expone [messages] (bus compartido) y [state]; las peticiones con `id` se resuelven con un
 * `CompletableDeferred` por id y timeout de 10 s.
 */
@Singleton
class RelayConnection
    @Inject
    constructor(
        private val secrets: SecretStore,
        private val bus: MessageBus,
        client: OkHttpClient,
        @AppScope private val scope: CoroutineScope,
        private val networkMonitor: NetworkMonitor,
        private val lifecycleMonitor: AppLifecycleMonitor,
    ) {
        internal constructor(
            secrets: SecretStore,
            bus: MessageBus,
            client: OkHttpClient,
            scope: CoroutineScope,
        ) : this(secrets, bus, client, scope, UnmonitoredNetworkMonitor, UnobservedAppLifecycleMonitor)

        private val socket: ReconnectingSocket =
            ReconnectingSocket(
                networkMonitor = networkMonitor,
                client = client,
                scope = scope,
                requestProvider = {
                    secrets.current()?.let { s ->
                        runCatching {
                            Request
                                .Builder()
                                .url("${s.wsBase}/ws/app?mode=foreground")
                                .header("Authorization", "Bearer ${s.deviceToken}")
                                .build()
                        }.getOrNull()
                    }
                },
                onSocketOpen = open@{ ws ->
                    val s = secrets.current() ?: return@open
                    ws.send(
                        Envelope
                            .of(
                                MsgType.APP_HELLO,
                                AppHello(s.deviceId, AppInfo(BuildConfig.VERSION_NAME), caps = E2eContentHub.advertisedCaps()),
                                id = Ulid.new(),
                            ).encode(),
                    )
                },
                onSocketText = { core.onText(it) },
                onSocketClosed = { core.failPending(WsReply.NotConnected) },
            )

        private val core: RelayWsClient =
            RelayWsClient(
                isConnected = { socket.isConnected },
                sendText = socket::send,
                newId = { Ulid.new() },
                bus = bus.shared,
            )

        val state: StateFlow<ConnState> get() = socket.state
        val consecutiveFailures: StateFlow<Int> get() = socket.consecutiveFailures
        val messages: SharedFlow<Envelope> get() = core.messages
        val isConnected: Boolean get() = socket.isConnected
        private val sessionLock = Any()
        private var startedSessionIdentity: Pair<String, String>? = null

        private fun dev.j3pf.rp.data.secure.Session.identity(): Pair<String, String> = relayUrl to deviceToken

        /** Engancha el ciclo de vida del proceso y reinicia al cambiar la sesión. Llamar una vez desde `RpApp`. */
        fun attach() {
            lifecycleMonitor.observe(
                onForeground = ::start,
                onBackground = ::stop,
            )
            secrets.session
                .distinctUntilChanged { a, b -> a?.deviceToken == b?.deviceToken && a?.relayUrl == b?.relayUrl }
                .onEach { session ->
                    synchronized(sessionLock) {
                        val nextIdentity = session?.identity()
                        if (nextIdentity != null && nextIdentity == startedSessionIdentity) {
                            return@onEach
                        }
                        startedSessionIdentity = null
                        socket.stop()
                        if (session != null && lifecycleMonitor.isForeground.value) {
                            startedSessionIdentity = nextIdentity
                            socket.start()
                        }
                    }
                }.launchIn(scope)
        }

        fun currentRelayUrl(): String? = secrets.current()?.relayUrl

        fun start() {
            synchronized(sessionLock) {
                val current = secrets.current() ?: return
                val nextIdentity = current.identity()
                if (startedSessionIdentity != null && startedSessionIdentity != nextIdentity) {
                    socket.stop()
                }
                startedSessionIdentity = nextIdentity
                socket.start()
            }
        }

        fun stop() {
            synchronized(sessionLock) {
                startedSessionIdentity = null
                socket.stop()
            }
        }

        fun retryNow() = socket.retryNow()

        /** Envía sin esperar respuesta. */
        fun send(env: Envelope): Boolean = core.send(env)

        /** Envía y espera la respuesta cuyo `re` coincide con el `id` (timeout 10 s). */
        suspend fun request(
            env: Envelope,
            timeoutMs: Long = 10_000,
        ): WsReply = core.request(env, timeoutMs)
    }
