package dev.j3pf.rp.platform

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import android.os.Looper
import android.speech.SpeechRecognizer
import androidx.fragment.app.FragmentActivity
import androidx.test.core.app.ApplicationProvider
import dev.j3pf.rp.data.ports.BiometricAuthResult
import dev.j3pf.rp.data.ports.VoiceErrorCode
import dev.j3pf.rp.data.ports.VoiceListener
import dev.j3pf.rp.util.AuthResult
import dev.j3pf.rp.util.BiometricGate
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ForjaT54PlatformSecurityTest {
    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `AndroidBatteryExemption isIgnoring returns false cleanly when PowerManager is null`() =
        runTest {
            val nullPowerContext =
                object : ContextWrapper(app) {
                    override fun getSystemService(name: String): Any? =
                        if (name == Context.POWER_SERVICE) null else super.getSystemService(name)
                }
            val exemption = AndroidBatteryExemption(nullPowerContext)
            assertFalse(exemption.isIgnoring())
        }

    @Test
    fun `BiometricAuthorizerAndroid invalidate clears freshness and authenticateFresh bypasses global cache`(): Unit =
        runBlocking {
            val launches = AtomicInteger(0)
            val gate =
                BiometricGate(
                    availabilityChecker = { true },
                    promptLauncher = { _, _, _ ->
                        launches.incrementAndGet()
                        AuthResult.OK
                    },
                    clockMs = { 5_000L },
                )
            val authorizer = BiometricAuthorizerAndroid(gate, app)
            val controller = Robolectric.buildActivity(FragmentActivity::class.java).setup()
            val activity = controller.get()
            authorizer.onActivityResumed(activity)

            // authenticateFresh must not populate global cache
            assertEquals(BiometricAuthResult.OK, authorizer.authenticateFresh("Terminal", "60s"))
            assertEquals(1, launches.get())
            assertFalse(gate.isFresh(5_000L))

            // Populate global cache via standard authenticate
            assertEquals(BiometricAuthResult.OK, authorizer.authenticate("Auto", "5min"))
            assertEquals(2, launches.get())
            assertTrue(gate.isFresh(5_000L))

            // authenticateFresh must STILL prompt despite fresh 5-min cache
            assertEquals(BiometricAuthResult.OK, authorizer.authenticateFresh("Terminal", "60s"))
            assertEquals(3, launches.get())

            // invalidate() clears cache
            authorizer.invalidate()
            assertFalse(gate.isFresh(5_000L))

            // onActivitySaveInstanceState clears foreground so prompt returns UNAVAILABLE
            authorizer.onActivitySaveInstanceState(activity, Bundle())
            assertEquals(BiometricAuthResult.UNAVAILABLE, authorizer.authenticateFresh("Terminal", "60s"))
            assertEquals(3, launches.get())
            controller.destroy()
        }

    @Test
    fun `AndroidVoiceInputHost emits ERROR_NO_MATCH and destroys engine on null or empty onResults`() {
        val destroyedCount = AtomicInteger(0)
        val errors = mutableListOf<Int>()
        var capturedListener: android.speech.RecognitionListener? = null
        val engine =
            object : SpeechRecognizerEngine {
                override fun start(events: SpeechRecognitionEvents) {
                    capturedListener = createAndroidRecognitionListener(events)
                }

                override fun stop() = Unit

                override fun destroy() {
                    destroyedCount.incrementAndGet()
                }
            }
        val host = AndroidVoiceInputHost(app, { true }, SpeechRecognizerEngineFactory { engine })
        val listener =
            object : VoiceListener {
                override fun onPartial(text: String) = Unit

                override fun onFinal(text: String) = Unit

                override fun onError(code: Int) {
                    errors.add(code)
                }
            }

        // Case 1: null Bundle
        host.start(listener)
        assertTrue(host.listening.value)
        requireNotNull(capturedListener).onResults(null)
        assertFalse(host.listening.value, "listening must reset on null onResults")
        assertEquals(1, destroyedCount.get(), "engine must be destroyed on null onResults")
        assertEquals(listOf(VoiceErrorCode.CLIENT), errors)

        // Case 2: empty list in Bundle
        host.start(listener)
        val emptyBundle = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf()) }
        requireNotNull(capturedListener).onResults(emptyBundle)
        assertFalse(host.listening.value, "listening must reset on empty onResults")
        assertEquals(2, destroyedCount.get(), "engine must be destroyed on empty onResults")
        assertEquals(2, errors.size)
    }

    @Test
    fun `AndroidVoiceInputHost marshals start and stop onto Main Looper when called from background thread`() {
        val createdOnMain = AtomicBoolean(false)
        val startedOnMain = AtomicBoolean(false)
        val stoppedOnMain = AtomicBoolean(false)
        val destroyedOnMain = AtomicBoolean(false)
        val engine =
            object : SpeechRecognizerEngine {
                override fun start(events: SpeechRecognitionEvents) {
                    startedOnMain.set(Looper.getMainLooper().isCurrentThread)
                }

                override fun stop() {
                    stoppedOnMain.set(Looper.getMainLooper().isCurrentThread)
                }

                override fun destroy() {
                    destroyedOnMain.set(Looper.getMainLooper().isCurrentThread)
                }
            }
        val host =
            AndroidVoiceInputHost(
                app,
                { true },
                SpeechRecognizerEngineFactory {
                    createdOnMain.set(Looper.getMainLooper().isCurrentThread)
                    engine
                },
            )

        val latch = CountDownLatch(1)
        Thread {
            try {
                host.start(
                    object : VoiceListener {
                        override fun onPartial(text: String) = Unit

                        override fun onFinal(text: String) = Unit

                        override fun onError(code: Int) = Unit
                    },
                )
                host.stop()
            } finally {
                latch.countDown()
            }
        }.start()
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(createdOnMain.get(), "engineFactory.create() must execute on Main Looper")
        assertTrue(startedOnMain.get(), "engine.start() must execute on Main Looper")
        assertTrue(stoppedOnMain.get(), "engine.stop() must execute on Main Looper")
        assertTrue(destroyedOnMain.get(), "engine.destroy() must execute on Main Looper")
    }
}
