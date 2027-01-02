package dev.j3pf.rp.platform

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import dev.j3pf.rp.data.ports.NetworkObserver
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ForjaT52PlatformMonitorsTest {
    private lateinit var context: Application

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
    }

    @After
    fun tearDown() {
        WorkManagerTestInitHelper.closeWorkDatabase()
    }

    @Test
    fun `AndroidNetworkMonitor unregisters immediately when last observer leaves during register`() {
        var registerCalls = 0
        var unregisterCalls = 0
        lateinit var monitor: AndroidNetworkMonitor
        val observer = NetworkObserver { }
        val callbackSource =
            object : NetworkCallbackSource {
                override fun register(events: NetworkCallbackSource.Events): Boolean {
                    registerCalls += 1
                    // Simulate another thread unregistering the sole observer while OS registration is in flight.
                    monitor.unregister(observer)
                    return true
                }

                override fun unregister() {
                    unregisterCalls += 1
                }
            }
        monitor = AndroidNetworkMonitor.withCallbackSource(callbackSource)

        monitor.register(observer)

        assertEquals(1, registerCalls)
        assertEquals(1, unregisterCalls, "OS callback must be unregistered immediately if observers became empty during register")
    }

    @Test
    fun `AndroidNetworkMonitor emits offline when validated network loses NET_CAPABILITY_VALIDATED`() =
        runTest {
            lateinit var capturedEvents: NetworkCallbackSource.Events
            val callbackSource =
                object : NetworkCallbackSource {
                    override fun register(events: NetworkCallbackSource.Events): Boolean {
                        capturedEvents = events
                        return true
                    }

                    override fun unregister() = Unit
                }
            val monitor = AndroidNetworkMonitor.withCallbackSource(callbackSource)
            val availability = mutableListOf<Boolean>()
            monitor.register { availability += it }

            val wifi = "wifi-1"
            capturedEvents.onAvailable(wifi)
            capturedEvents.onCapabilitiesChanged(wifi, validated = true)
            assertTrue(monitor.isOnline.value)
            assertEquals(listOf(true), availability)

            // Network drops behind a captive portal / loses internet validation.
            capturedEvents.onCapabilitiesChanged(wifi, validated = false)
            assertFalse(monitor.isOnline.value, "Losing NET_CAPABILITY_VALIDATED on validated network must mark monitor offline")
            assertEquals(listOf(true, false), availability)

            // Network regains validation.
            capturedEvents.onCapabilitiesChanged(wifi, validated = true)
            assertTrue(monitor.isOnline.value)
            assertEquals(listOf(true, false, true), availability)
        }

    @Test
    fun `AndroidAppLifecycleMonitor fans out foreground and background to multiple observers without clobbering`() {
        val monitor = AndroidAppLifecycleMonitor.forTest(initialForeground = false)
        val firstEvents = mutableListOf<String>()
        val secondEvents = mutableListOf<String>()

        monitor.observe(
            onForeground = { firstEvents += "fg" },
            onBackground = { firstEvents += "bg" },
        )
        monitor.observe(
            onForeground = { secondEvents += "fg" },
            onBackground = { secondEvents += "bg" },
        )

        monitor.dispatchForeground()
        assertTrue(monitor.isForeground.value)
        monitor.dispatchBackground()
        assertFalse(monitor.isForeground.value)

        assertEquals(listOf("fg", "bg"), firstEvents, "First observer (e.g. RelayConnection) must never be clobbered")
        assertEquals(listOf("fg", "bg"), secondEvents, "Second observer must also receive foreground and background events")
    }

    @Test
    fun `WorkManagerBackgroundScheduler appends outbox flush instead of replacing running work`() {
        val scheduler = WorkManagerBackgroundScheduler(context)
        val wm = WorkManager.getInstance(context)

        scheduler.enqueueOutboxFlush()
        val firstId = wm.getWorkInfosForUniqueWork(WorkManagerBackgroundScheduler.SEND_OUTBOX_WORK_NAME).get().single().id

        scheduler.enqueueOutboxFlush()
        val afterSecond = wm.getWorkInfosForUniqueWork(WorkManagerBackgroundScheduler.SEND_OUTBOX_WORK_NAME).get()
        assertEquals(2, afterSecond.size, "APPEND_OR_REPLACE must append queued follow-up instead of cancelling in-flight work")
        assertTrue(afterSecond.any { it.id == firstId })
    }

    @Test
    fun `AndroidPushEnvelopeCrypto rejects invalid UTF-8 decrypted bytes`() {
        val crypto = AndroidPushEnvelopeCrypto()
        val keyBytes = ByteArray(32) { it.toByte() }
        val nonceBytes = ByteArray(12) { (it + 5).toByte() }
        val invalidUtf8 = byteArrayOf(0xC3.toByte(), 0x28.toByte(), 0xFF.toByte())

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, nonceBytes))
        cipher.updateAAD("rp1".toByteArray(Charsets.US_ASCII))
        val ct = Base64.getEncoder().encodeToString(cipher.doFinal(invalidUtf8))
        val keyB64 = Base64.getEncoder().encodeToString(keyBytes)
        val nonceB64 = Base64.getEncoder().encodeToString(nonceBytes)

        assertNull(crypto.decrypt(keyB64, nonceB64, ct), "Invalid UTF-8 plaintext must fail closed")
    }

    @Test
    fun `AndroidNetworkMonitor keeps obs2 active when unregister obs1 and register obs2 interleave during OS register`() {
        var registerCalls = 0
        var unregisterCalls = 0
        var activeEvents: NetworkCallbackSource.Events? = null
        val obs2Available = mutableListOf<Boolean>()
        val obs1 =
            object : NetworkObserver {
                override fun onAvailability(available: Boolean) {}

                override fun onNetworkIdentityChange() {}
            }
        val obs2 =
            object : NetworkObserver {
                override fun onAvailability(available: Boolean) {
                    obs2Available.add(available)
                }

                override fun onNetworkIdentityChange() {}
            }

        lateinit var monitor: AndroidNetworkMonitor
        val source =
            object : NetworkCallbackSource {
                override fun register(events: NetworkCallbackSource.Events): Boolean {
                    registerCalls += 1
                    activeEvents = events
                    if (registerCalls == 1) {
                        // Simulate concurrent unregister(obs1) + register(obs2) while OS register() is in flight.
                        monitor.unregister(obs1)
                        monitor.register(obs2)
                    }
                    return true
                }

                override fun unregister() {
                    unregisterCalls += 1
                    activeEvents = null
                }
            }

        monitor = AndroidNetworkMonitor.withCallbackSource(source)
        monitor.register(obs1)

        assertEquals(unregisterCalls + 1, registerCalls, "OS callback must remain live for obs2")
        val liveEvents = requireNotNull(activeEvents)
        liveEvents.onAvailable("net-1")
        liveEvents.onCapabilitiesChanged("net-1", validated = true)
        assertTrue(obs2Available.contains(true), "obs2 must receive availability updates from the live OS callback")
    }
}
