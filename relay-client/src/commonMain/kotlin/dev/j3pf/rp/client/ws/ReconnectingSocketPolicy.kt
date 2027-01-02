package dev.j3pf.rp.client.ws

import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.protocol.CloseCodes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.random.Random

/** Reconnect policy with serialized, generation-fenced transport callbacks. */
class ReconnectingSocketPolicy<Request, Socket>(
    private val scope: CoroutineScope,
    private val driver: RelaySocketDriver<Request, Socket>,
    private val requestProvider: () -> Request?,
    private val onSocketOpen: (Socket) -> Unit,
    private val onSocketText: (String) -> Unit,
    private val onSocketClosed: (Int) -> Unit = {},
    private val onStart: () -> Unit = {},
    private val onStop: () -> Unit = {},
    private val lock: RelayLock = RelayLock(),
    private val randomDouble: () -> Double = { Random.nextDouble() },
) {
    private val mutableState = MutableStateFlow<ConnState>(ConnState.Disconnected)
    val state: StateFlow<ConnState> = mutableState.asStateFlow()
    private val mutableConsecutiveFailures = MutableStateFlow(0)
    val consecutiveFailures: StateFlow<Int> = mutableConsecutiveFailures.asStateFlow()
    private var socket: Socket? = null
    private var running = false
    private var attempt = 0
    private var consecutiveRestarts = 0
    private var generation = 0
    private var job: Job? = null

    val isConnected: Boolean get() = state.value == ConnState.Connected

    fun start() {
        val shouldStart =
            lock.withLock {
                if (running) return@withLock false
                running = true
                attempt = 0
                consecutiveRestarts = 0
                mutableConsecutiveFailures.value = 0
                connectLoopLocked(immediate = true)
                true
            }
        if (shouldStart) {
            onStart()
        }
    }

    fun stop() {
        var wasRunning = false
        var closedWs: Socket? = null
        lock.withLock {
            wasRunning = running
            running = false
            attempt = 0
            consecutiveRestarts = 0
            generation++
            job?.cancel()
            job = null
            closedWs = socket
            socket = null
            mutableConsecutiveFailures.value = 0
            mutableState.value = ConnState.Disconnected
        }
        if (wasRunning) {
            onStop()
        }
        val ws = closedWs
        if (ws != null) {
            driver.close(ws, 1000, "bye")
            onSocketClosed(1000)
        }
    }

    fun retryNow(force: Boolean = false) {
        val cancelledWs =
            lock.withLock {
                if (!running) return@withLock null
                if (!force && (state.value == ConnState.Connected || state.value == ConnState.Connecting)) return@withLock null
                attempt = 0
                consecutiveRestarts = 0
                val ws = if (force) invalidateSocketLocked() else null
                connectLoopLocked(immediate = true)
                ws
            }
        if (cancelledWs != null) {
            driver.cancel(cancelledWs)
            onSocketClosed(1006)
        }
    }

    fun send(text: String): Boolean = lock.withLock { socket?.let { driver.send(it, text) } == true }

    /** Native connectivity owns network identity and decides which loss is relevant. */
    fun networkLost() {
        val cancelledWs =
            lock.withLock {
                val ws = invalidateSocketLocked()
                if (state.value == ConnState.Connected || state.value == ConnState.Connecting) {
                    mutableState.value = ConnState.Disconnected
                }
                ws
            }
        if (cancelledWs != null) {
            driver.cancel(cancelledWs)
            onSocketClosed(1006)
        }
    }

    private fun invalidateSocketLocked(): Socket? {
        generation++
        job?.cancel()
        job = null
        val ws = socket
        socket = null
        return ws
    }

    private fun connectLoopLocked(
        immediate: Boolean,
        delayOverrideMs: Long? = null,
    ) {
        job?.cancel()
        val loopGen = ++generation
        if (immediate) {
            mutableState.value = ConnState.Connecting
        }
        job =
            scope.launch {
                if (!immediate) {
                    val waitMs = delayOverrideMs ?: lock.withLock { backoffMs() }
                    delay(waitMs)
                }
                if (!lock.withLock { running && loopGen == generation }) return@launch
                val request = requestProvider()
                var stoppedBecauseNull = false
                var prevSocket: Socket? = null
                var shouldConnect = false
                lock.withLock {
                    if (!running || loopGen != generation) return@withLock
                    if (request == null) {
                        running = false
                        job = null
                        mutableState.value = ConnState.Disconnected
                        stoppedBecauseNull = true
                        return@withLock
                    }
                    mutableState.value = ConnState.Connecting
                    prevSocket = socket
                    socket = null
                    shouldConnect = true
                }
                if (stoppedBecauseNull) {
                    onStop()
                    return@launch
                }
                if (!shouldConnect) return@launch
                val prev = prevSocket
                if (prev != null) {
                    driver.cancel(prev)
                    onSocketClosed(1006)
                }
                lock.withLock {
                    if (!running || loopGen != generation) return@withLock
                    socket = driver.connect(request!!, Listener(loopGen))
                }
            }
    }

    private fun scheduleReconnectLocked() {
        if (!running) return
        attempt++
        mutableConsecutiveFailures.value += 1
        connectLoopLocked(immediate = false)
    }

    private fun restartInitialBackoffMs(): Long {
        val jitter = 1.0 + (randomDouble() * 0.4 - 0.2)
        return (RESTART_INITIAL_DELAY_MS * jitter).toLong()
    }

    private fun backoffMs(): Long {
        val base = min(30_000L, 1_000L shl min(attempt - 1, 5).coerceAtLeast(0))
        val jitter = 1.0 + (randomDouble() * 0.4 - 0.2)
        return (base * jitter).toLong()
    }

    private inner class Listener(
        private val gen: Int,
    ) : RelaySocketListener<Socket> {
        override fun onOpen(socket: Socket) {
            val stale =
                lock.withLock {
                    if (gen != generation) {
                        true
                    } else {
                        attempt = 0
                        consecutiveRestarts = 0
                        mutableConsecutiveFailures.value = 0
                        mutableState.value = ConnState.Connected
                        onSocketOpen(socket)
                        false
                    }
                }
            if (stale) {
                driver.close(socket, 1000, "Stale generation")
            }
        }

        override fun onText(text: String) {
            val active = lock.withLock { gen == generation }
            if (active) onSocketText(text)
        }

        override fun onClosed(
            code: Int,
            reason: String,
        ) {
            handleEnd(code, reason)
        }

        override fun onFailure(
            httpCode: Int?,
            message: String,
        ) {
            val code = if (httpCode == 401 || httpCode == 403) CloseCodes.INVALID_TOKEN else 1006
            val reason = if (httpCode == 401 || httpCode == 403) "HTTP $httpCode" else message
            handleEnd(code, reason)
        }

        private fun handleEnd(
            code: Int,
            reason: String,
        ) {
            var wasCurrent = false
            var stoppedForFatal = false
            lock.withLock {
                if (gen != generation) return@withLock
                wasCurrent = true
                socket = null
                if (CloseCodes.isFatal(code)) {
                    generation++
                    val wasRunning = running
                    running = false
                    job?.cancel()
                    job = null
                    stoppedForFatal = wasRunning
                    mutableState.value = ConnState.Fatal(code, reason)
                    return@withLock
                }
                mutableState.value = ConnState.Disconnected
                if (running) {
                    if (code == CloseCodes.SERVICE_RESTART) {
                        consecutiveRestarts++
                        if (consecutiveRestarts == 1) {
                            attempt = 0
                            connectLoopLocked(immediate = false, delayOverrideMs = restartInitialBackoffMs())
                        } else {
                            scheduleReconnectLocked()
                        }
                    } else {
                        consecutiveRestarts = 0
                        scheduleReconnectLocked()
                    }
                } else {
                    generation++
                }
            }
            if (!wasCurrent) return
            onSocketClosed(code)
            if (stoppedForFatal) {
                onStop()
            }
        }
    }

    private companion object {
        const val RESTART_INITIAL_DELAY_MS = 250L
    }
}
