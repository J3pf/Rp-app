package dev.j3pf.rp.client.ws

import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.net.WsReply
import dev.j3pf.rp.protocol.Envelope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SocketConcurrencyTest {
    @Test
    fun concurrentRepliesAndDisconnectDoNotRacePendingMap() =
        runBlocking {
            val sent = CountDownLatch(128)
            val client =
                RelayWsClient(
                    isConnected = { true },
                    sendText = {
                        sent.countDown()
                        true
                    },
                    newId = { error("explicit IDs") },
                    bus = RelayMessageBus(),
                )
            val requests = (0 until 128).map { id -> async(Dispatchers.Default) { client.request(Envelope(t = "request", id = "$id")) } }
            assertTrue(sent.await(5, TimeUnit.SECONDS))
            val pool = Executors.newFixedThreadPool(4)
            try {
                val futures =
                    (0 until 128).map { id ->
                        pool.submit { client.onText(Envelope(t = "reply", re = "$id").encode()) }
                    } + pool.submit { client.failPending(WsReply.NotConnected) }
                futures.forEach { it.get(5, TimeUnit.SECONDS) }
                requests.forEach {
                    val reply = it.await()
                    assertTrue(reply is WsReply.Ok || reply == WsReply.NotConnected)
                }
            } finally {
                pool.shutdownNow()
            }
        }

    @Test
    fun disconnectCompletionCanResumeRequestInline() =
        runBlocking {
            val client = RelayWsClient({ true }, { true }, { "id" }, RelayMessageBus())
            val requests =
                (0 until 10).map { id ->
                    async(
                        Dispatchers.Unconfined,
                        start = CoroutineStart.UNDISPATCHED,
                    ) { client.request(Envelope(t = "request", id = "$id")) }
                }
            client.failPending(WsReply.NotConnected)
            requests.forEach { assertEquals(WsReply.NotConnected, it.await()) }
        }

    @Test
    fun concurrentOpenAndStopAlwaysFinishDisconnected() =
        runBlocking {
            val pool = Executors.newFixedThreadPool(2)
            try {
                repeat(50) {
                    val driver = FakeSocketDriver()
                    val policy = ReconnectingSocketPolicy(this, driver, { "request" }, {}, {})
                    policy.start()
                    kotlinx.coroutines.yield()
                    val gate = CountDownLatch(1)
                    val open =
                        pool.submit {
                            gate.await(5, TimeUnit.SECONDS)
                            driver.listeners[0].onOpen(0)
                        }
                    val stop =
                        pool.submit {
                            gate.await(5, TimeUnit.SECONDS)
                            policy.stop()
                        }
                    gate.countDown()
                    open.get(5, TimeUnit.SECONDS)
                    stop.get(5, TimeUnit.SECONDS)
                    assertEquals(ConnState.Disconnected, policy.state.value)
                }
            } finally {
                pool.shutdownNow()
            }
        }

    @Test
    fun concurrentNetworkAvailabilityDuringRequestProviderNeverOpensTwoSockets() =
        runBlocking<Unit> {
            val pool = Executors.newFixedThreadPool(2)
            try {
                val driver = FakeSocketDriver()
                val enteredProvider = CountDownLatch(1)
                val releaseProvider = CountDownLatch(1)
                val connectScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
                lateinit var policy: ReconnectingSocketPolicy<String, Int>
                policy =
                    ReconnectingSocketPolicy(
                        scope = connectScope,
                        driver = driver,
                        requestProvider = {
                            enteredProvider.countDown()
                            releaseProvider.await(5, TimeUnit.SECONDS)
                            "request"
                        },
                        onSocketOpen = {},
                        onSocketText = {},
                        onStart = {
                            pool.submit {
                                enteredProvider.await(5, TimeUnit.SECONDS)
                                policy.retryNow(force = false)
                                releaseProvider.countDown()
                            }
                        },
                    )
                policy.start()
                assertTrue(enteredProvider.await(5, TimeUnit.SECONDS))
                assertTrue(releaseProvider.await(5, TimeUnit.SECONDS))
                val deadline = System.currentTimeMillis() + 3_000
                while (driver.requests.isEmpty() && System.currentTimeMillis() < deadline) {
                    Thread.sleep(10)
                }
                Thread.sleep(50)
                assertEquals(1, driver.requests.size)
                policy.stop()
                connectScope.cancel()
            } finally {
                pool.shutdownNow()
            }
        }

    @Test
    fun callbacksOnStartOnStopOnSocketTextAndOnSocketClosedRunOutsideRelayLock() =
        runBlocking<Unit> {
            val pool = Executors.newSingleThreadExecutor()
            try {
                val lock = RelayLock()
                val driver = FakeSocketDriver()
                val lockFreeResults = mutableMapOf<String, Boolean>()

                fun checkLockFreeFromOtherThread(name: String) {
                    val future = pool.submit<Boolean> { lock.withLock { true } }
                    lockFreeResults[name] =
                        try {
                            future.get(1, TimeUnit.SECONDS)
                        } catch (_: Exception) {
                            future.cancel(true)
                            false
                        }
                }

                val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Unconfined)
                val policy =
                    ReconnectingSocketPolicy(
                        scope = scope,
                        driver = driver,
                        requestProvider = { "request" },
                        onSocketOpen = {},
                        onSocketText = { checkLockFreeFromOtherThread("onSocketText") },
                        onSocketClosed = { checkLockFreeFromOtherThread("onSocketClosed") },
                        onStart = { checkLockFreeFromOtherThread("onStart") },
                        onStop = { checkLockFreeFromOtherThread("onStop") },
                        lock = lock,
                    )

                policy.start()
                driver.listeners[0].onOpen(0)
                driver.listeners[0].onText("hello")
                policy.stop()
                scope.cancel()

                assertEquals(true, lockFreeResults["onStart"], "onStart must be invoked outside RelayLock")
                assertEquals(true, lockFreeResults["onSocketText"], "onSocketText must be invoked outside RelayLock")
                assertEquals(true, lockFreeResults["onSocketClosed"], "onSocketClosed must be invoked outside RelayLock")
                assertEquals(true, lockFreeResults["onStop"], "onStop must be invoked outside RelayLock")
            } finally {
                pool.shutdownNow()
            }
        }

    @Test
    fun chatSessionRegistryConcurrentOpenAndReleaseNeverRunsOnStartAfterOnStop() =
        runBlocking<Unit> {
            val pool = Executors.newFixedThreadPool(2)
            try {
                repeat(40) {
                    val events = java.util.Collections.synchronizedList(mutableListOf<String>())
                    val enteredOnStart = CountDownLatch(1)
                    val releaseDone = CountDownLatch(1)
                    lateinit var registry: dev.j3pf.rp.client.chat.ChatSessionRegistry<String>
                    registry =
                        dev.j3pf.rp.client.chat.ChatSessionRegistry(
                            create = { it },
                            onStart = {
                                events.add("start")
                                enteredOnStart.countDown()
                                releaseDone.await(1, TimeUnit.SECONDS)
                            },
                            onStop = {
                                events.add("stop")
                            },
                        )

                    val openFuture = pool.submit { registry.open("agent-1") }
                    assertTrue(enteredOnStart.await(2, TimeUnit.SECONDS))
                    val releaseFuture =
                        pool.submit {
                            registry.release("agent-1")
                            releaseDone.countDown()
                        }
                    openFuture.get(5, TimeUnit.SECONDS)
                    releaseFuture.get(5, TimeUnit.SECONDS)

                    assertEquals(listOf("start", "stop"), events.toList(), "onStart must never run after onStop")
                }
            } finally {
                pool.shutdownNow()
            }
        }
}
