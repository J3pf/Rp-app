package dev.j3pf.rp.client.ws

import dev.j3pf.rp.data.net.ConnState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class FakeSocketDriver : RelaySocketDriver<String, Int> {
    val listeners = mutableListOf<RelaySocketListener<Int>>()
    val requests = mutableListOf<String>()
    val closes = mutableListOf<Triple<Int, Int, String>>()
    val cancelled = mutableListOf<Int>()
    val sent = mutableListOf<Pair<Int, String>>()

    override fun connect(
        request: String,
        listener: RelaySocketListener<Int>,
    ): Int {
        requests.add(request)
        listeners.add(listener)
        return listeners.lastIndex
    }

    override fun send(
        socket: Int,
        text: String,
    ): Boolean = sent.add(socket to text)

    override fun close(
        socket: Int,
        code: Int,
        reason: String,
    ) {
        closes.add(Triple(socket, code, reason))
    }

    override fun cancel(socket: Int) {
        cancelled.add(socket)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ReconnectingSocketPolicyTest {
    @Test
    fun startStopRetryAndStaleCallbacksAreFenced() =
        runTest {
            val driver = FakeSocketDriver()
            val texts = mutableListOf<String>()
            val ended = mutableListOf<Int>()
            var registrations = 0
            val policy =
                ReconnectingSocketPolicy(
                    scope = backgroundScope,
                    driver = driver,
                    requestProvider = { "opaque request" },
                    onSocketOpen = { driver.send(it, "native hello") },
                    onSocketText = { texts.add(it) },
                    onSocketClosed = { ended.add(it) },
                    onStart = { registrations++ },
                    onStop = { registrations-- },
                )
            assertEquals(ConnState.Disconnected, policy.state.value)
            policy.retryNow()
            policy.start()
            policy.start()
            runCurrent()
            assertEquals(1, registrations)
            assertEquals(ConnState.Connecting, policy.state.value)
            policy.retryNow()
            runCurrent()
            assertEquals(1, driver.requests.size)
            driver.listeners[0].onOpen(0)
            assertTrue(policy.isConnected)
            assertEquals(listOf(0 to "native hello"), driver.sent)
            assertTrue(policy.send("payload"))
            policy.retryNow(force = true)
            runCurrent()
            assertEquals(listOf(0), driver.cancelled)
            assertEquals(listOf(1006), ended)
            driver.listeners[0].onOpen(0)
            driver.listeners[0].onText("stale")
            driver.listeners[0].onClosed(4001, "stale fatal")
            assertEquals(Triple(0, 1000, "Stale generation"), driver.closes.last())
            assertTrue(texts.isEmpty())
            driver.listeners[1].onOpen(1)
            driver.listeners[1].onText("current")
            assertEquals(listOf("current"), texts)
            policy.stop()
            assertEquals(0, registrations)
            assertEquals(ConnState.Disconnected, policy.state.value)
            assertEquals(Triple(1, 1000, "bye"), driver.closes.last())
            driver.listeners[1].onFailure(null, "stale")
            advanceTimeBy(60_000)
            assertEquals(2, driver.requests.size)
            assertFalse(policy.send("no socket"))
        }

    @Test
    fun exponentialBackoffJitterBoundariesAndOpenReset() =
        runTest {
            for (jitter in listOf(0.0, 0.5, 1.0)) {
                val driver = FakeSocketDriver()
                val policy =
                    ReconnectingSocketPolicy(
                        scope = backgroundScope,
                        driver = driver,
                        requestProvider = { "request" },
                        onSocketOpen = {},
                        onSocketText = {},
                        randomDouble = { jitter },
                    )
                policy.start()
                runCurrent()
                for (base in listOf(1000L, 2000L, 4000L, 8000L, 16000L, 30000L, 30000L)) {
                    val count = driver.requests.size
                    driver.listeners.last().onFailure(null, "offline")
                    val expected = (base * (0.8 + jitter * 0.4)).toLong()
                    advanceTimeBy(expected - 1)
                    runCurrent()
                    assertEquals(count, driver.requests.size)
                    advanceTimeBy(1)
                    runCurrent()
                    assertEquals(count + 1, driver.requests.size)
                }
                driver.listeners.last().onOpen(driver.listeners.lastIndex)
                driver.listeners.last().onClosed(1000, "normal")
                val count = driver.requests.size
                advanceTimeBy((1000 * (0.8 + jitter * 0.4)).toLong())
                runCurrent()
                assertEquals(count + 1, driver.requests.size)
                policy.stop()
            }
        }

    @Test
    fun restartImmediateFatalClosesAndHandshakeAuthenticationFailures() =
        runTest {
            for (fatal in listOf(4001, 4002, 401, 403)) {
                val driver = FakeSocketDriver()
                var stopped = 0
                val ended = mutableListOf<Int>()
                val policy =
                    ReconnectingSocketPolicy(
                        scope = backgroundScope,
                        driver = driver,
                        requestProvider = { "request" },
                        onSocketOpen = {},
                        onSocketText = {},
                        onSocketClosed = { ended.add(it) },
                        onStop = { stopped++ },
                        randomDouble = { 0.5 },
                    )
                policy.start()
                runCurrent()
                driver.listeners.last().onClosed(1012, "restart")
                advanceTimeBy(250)
                runCurrent()
                assertEquals(2, driver.requests.size)
                if (fatal < 1000) {
                    driver.listeners.last().onFailure(fatal, "handshake")
                } else {
                    driver.listeners.last().onClosed(fatal, "fatal")
                }
                assertEquals(if (fatal < 1000) 4001 else fatal, (policy.state.value as ConnState.Fatal).code)
                assertEquals(1, stopped)
                policy.retryNow(force = true)
                advanceTimeBy(60_000)
                runCurrent()
                assertEquals(2, driver.requests.size)
                assertEquals(listOf(1012, if (fatal < 1000) 4001 else fatal), ended)
            }
        }

    @Test
    fun repeatedServiceRestartWithoutOpenAppliesEscalatingJitteredBackoffAndResetsOnOpen() =
        runTest {
            val driver = FakeSocketDriver()
            val policy =
                ReconnectingSocketPolicy(
                    scope = backgroundScope,
                    driver = driver,
                    requestProvider = { "request" },
                    onSocketOpen = {},
                    onSocketText = {},
                    randomDouble = { 0.5 },
                )
            policy.start()
            runCurrent()
            assertEquals(1, driver.requests.size)

            // 1st 1012: short jittered delay (250ms at jitter 0.5), NOT 0ms tight loop
            driver.listeners.last().onClosed(1012, "restart-1")
            runCurrent()
            assertEquals(1, driver.requests.size, "1012 must not reconnect synchronously at 0ms")
            advanceTimeBy(249)
            runCurrent()
            assertEquals(1, driver.requests.size)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(2, driver.requests.size)

            // 2nd consecutive 1012 without intervening onOpen: escalates to 1000ms backoff
            driver.listeners.last().onClosed(1012, "restart-2")
            advanceTimeBy(999)
            runCurrent()
            assertEquals(2, driver.requests.size)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(3, driver.requests.size)

            // 3rd consecutive 1012 without onOpen: escalates to 2000ms backoff
            driver.listeners.last().onClosed(1012, "restart-3")
            advanceTimeBy(1_999)
            runCurrent()
            assertEquals(3, driver.requests.size)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(4, driver.requests.size)

            // Intervening onOpen resets restart counter back to short delay
            driver.listeners.last().onOpen(driver.listeners.lastIndex)
            driver.listeners.last().onClosed(1012, "restart-after-open")
            advanceTimeBy(250)
            runCurrent()
            assertEquals(5, driver.requests.size)
            policy.stop()
        }

    @Test
    fun networkLossFencesSocketAndRetryIsImmediate() =
        runTest {
            val driver = FakeSocketDriver()
            val policy =
                ReconnectingSocketPolicy(
                    scope = backgroundScope,
                    driver = driver,
                    requestProvider = { "request" },
                    onSocketOpen = {},
                    onSocketText = {},
                )
            policy.start()
            runCurrent()
            driver.listeners[0].onOpen(0)
            policy.networkLost()
            assertEquals(ConnState.Disconnected, policy.state.value)
            assertEquals(listOf(0), driver.cancelled)
            driver.listeners[0].onClosed(4001, "late")
            policy.retryNow()
            runCurrent()
            assertEquals(2, driver.requests.size)
            policy.stop()
        }

    @Test
    fun nullSessionResetsRunningCallsOnStopAndAllowsSubsequentStart() =
        runTest {
            val driver = FakeSocketDriver()
            var request: String? = null
            var startCalls = 0
            var stopCalls = 0
            val policy =
                ReconnectingSocketPolicy(
                    scope = backgroundScope,
                    driver = driver,
                    requestProvider = { request },
                    onSocketOpen = {},
                    onSocketText = {},
                    onStart = { startCalls++ },
                    onStop = { stopCalls++ },
                )
            policy.start()
            runCurrent()
            assertEquals(ConnState.Disconnected, policy.state.value)
            assertTrue(driver.requests.isEmpty())
            assertEquals(1, startCalls)
            assertEquals(1, stopCalls, "Null requestProvider must reset running=false and notify onStop")

            // retryNow() while stopped must be a no-op; start() must now connect once session exists
            request = "current session"
            policy.retryNow()
            runCurrent()
            assertTrue(driver.requests.isEmpty())

            policy.start()
            runCurrent()
            assertEquals(2, startCalls)
            assertEquals(listOf("current session"), driver.requests)

            driver.listeners[0].onFailure(500, "server")
            policy.stop()
            advanceTimeBy(60_000)
            runCurrent()
            assertEquals(listOf("current session"), driver.requests)
            assertEquals(2, stopCalls)
        }

    @Test
    fun immediateAvailabilityCallbackDuringStartDoesNotOpenDuplicateSocket() =
        runTest {
            val driver = FakeSocketDriver()
            lateinit var policy: ReconnectingSocketPolicy<String, Int>
            policy =
                ReconnectingSocketPolicy(
                    scope = backgroundScope,
                    driver = driver,
                    requestProvider = { "request" },
                    onSocketOpen = {},
                    onSocketText = {},
                    onStart = {
                        // Simulates Android ConnectivityManager firing onAvailable() right on registration
                        policy.retryNow(force = false)
                    },
                )
            policy.start()
            // Also simulate a non-forced retry arriving before the coroutine dispatches
            policy.retryNow(force = false)
            runCurrent()
            assertEquals(1, driver.requests.size)
            assertEquals(ConnState.Connecting, policy.state.value)
            policy.stop()
        }

    @Test
    fun consecutiveFailuresTracksReconnectAttemptsAndResetsOnOpenOrStop() =
        runTest {
            val driver = FakeSocketDriver()
            val policy =
                ReconnectingSocketPolicy(
                    scope = backgroundScope,
                    driver = driver,
                    requestProvider = { "request" },
                    onSocketOpen = {},
                    onSocketText = {},
                    randomDouble = { 0.5 },
                )
            assertEquals(0, policy.consecutiveFailures.value)
            policy.start()
            runCurrent()

            driver.listeners.last().onFailure(null, "offline-1")
            assertEquals(1, policy.consecutiveFailures.value)
            advanceTimeBy(1_000)
            runCurrent()

            driver.listeners.last().onFailure(530, "tunnel-down-2")
            assertEquals(2, policy.consecutiveFailures.value)
            advanceTimeBy(2_000)
            runCurrent()

            driver.listeners.last().onFailure(530, "tunnel-down-3")
            assertEquals(3, policy.consecutiveFailures.value)

            // retryNow keeps consecutiveFailures visible until a connection actually succeeds.
            policy.retryNow(force = false)
            runCurrent()
            assertEquals(3, policy.consecutiveFailures.value)

            driver.listeners.last().onOpen(driver.listeners.lastIndex)
            assertEquals(0, policy.consecutiveFailures.value)

            driver.listeners.last().onFailure(null, "offline-again")
            assertEquals(1, policy.consecutiveFailures.value)
            policy.stop()
            assertEquals(0, policy.consecutiveFailures.value)
        }

    @Test
    fun stopOnNeverStartedPolicyDoesNotInvokeOnStop() =
        runTest {
            val driver = FakeSocketDriver()
            var startCalls = 0
            var stopCalls = 0
            val policy =
                ReconnectingSocketPolicy(
                    scope = backgroundScope,
                    driver = driver,
                    requestProvider = { "request" },
                    onSocketOpen = {},
                    onSocketText = {},
                    onStart = { startCalls++ },
                    onStop = { stopCalls++ },
                )

            // C-08: stopping an idle policy must never invoke onStop() (which would unregister a shared NetworkMonitor).
            policy.stop()
            policy.stop()
            assertEquals(0, startCalls)
            assertEquals(0, stopCalls)

            policy.start()
            runCurrent()
            assertEquals(1, startCalls)
            assertEquals(0, stopCalls)

            policy.stop()
            policy.stop()
            assertEquals(1, stopCalls)
        }

    @Test
    fun networkLostCancelsPendingBackoffJob() =
        runTest {
            val driver = FakeSocketDriver()
            var providerCalls = 0
            val policy =
                ReconnectingSocketPolicy(
                    scope = backgroundScope,
                    driver = driver,
                    requestProvider = {
                        providerCalls++
                        "request"
                    },
                    onSocketOpen = {},
                    onSocketText = {},
                    randomDouble = { 0.5 },
                )
            policy.start()
            runCurrent()
            assertEquals(1, providerCalls)

            // Trigger failure so a 1000ms backoff reconnect job is scheduled
            driver.listeners[0].onFailure(null, "offline")
            assertEquals(ConnState.Disconnected, policy.state.value)

            // networkLost() must cancel the pending backoff job
            policy.networkLost()
            advanceTimeBy(60_000)
            runCurrent()

            assertEquals(1, providerCalls, "Cancelled backoff job must not fire after networkLost")
            assertEquals(1, driver.requests.size)
            policy.stop()
        }
}
