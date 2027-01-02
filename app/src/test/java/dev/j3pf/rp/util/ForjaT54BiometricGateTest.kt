package dev.j3pf.rp.util

import android.os.Bundle
import android.os.Looper
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ForjaT54BiometricGateTest {
    private fun <T> awaitPumpingMainLooper(
        deferred: Deferred<T>,
        timeoutMs: Long = 5_000L,
    ): T {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!deferred.isCompleted && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(deferred.isCompleted, "Timed out waiting for coroutine while pumping Main Looper")
        return runBlocking { deferred.await() }
    }

    @Test
    fun `authenticate serializes concurrent calls with Mutex and reuses freshness for second non-forced caller`() {
        val controller = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val activity = controller.get()
        val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val inFlight = AtomicInteger(0)
            val maxConcurrent = AtomicInteger(0)
            val launchCount = AtomicInteger(0)
            val firstStarted = CompletableDeferred<Unit>()
            val releaseFirst = CompletableDeferred<Unit>()

            val gate =
                BiometricGate(
                    availabilityChecker = { true },
                    promptLauncher = { _, _, _ ->
                        val count = inFlight.incrementAndGet()
                        maxConcurrent.updateAndGet { prev -> maxOf(prev, count) }
                        launchCount.incrementAndGet()
                        firstStarted.complete(Unit)
                        try {
                            releaseFirst.await()
                            AuthResult.OK
                        } finally {
                            inFlight.decrementAndGet()
                        }
                    },
                    clockMs = { 10_000L },
                )

            val first = bgScope.async { gate.authenticate(activity, "First") }
            awaitPumpingMainLooper(firstStarted)

            val second = bgScope.async { gate.authenticate(activity, "Second") }
            repeat(10) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }
            assertEquals(1, launchCount.get(), "Second caller must wait on Mutex instead of overlapping")

            releaseFirst.complete(Unit)
            assertEquals(AuthResult.OK, awaitPumpingMainLooper(first))
            assertEquals(AuthResult.OK, awaitPumpingMainLooper(second))
            assertEquals(1, maxConcurrent.get(), "BiometricPrompt must never overlap concurrently")
            assertEquals(1, launchCount.get(), "Second non-forced caller should reuse freshness after first succeeds")
        } finally {
            bgScope.cancel()
            controller.destroy()
        }
    }

    @Test
    fun `authenticate dispatches prompt onto Main thread even when called from Dispatchers Default`() {
        val controller = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val activity = controller.get()
        val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            var ranOnMain = false
            val gate =
                BiometricGate(
                    availabilityChecker = { true },
                    promptLauncher = { _, _, _ ->
                        ranOnMain = Looper.getMainLooper().isCurrentThread
                        AuthResult.OK
                    },
                    clockMs = { 5_000L },
                )

            val deferred = bgScope.async { gate.authenticate(activity, "Title") }
            assertEquals(AuthResult.OK, awaitPumpingMainLooper(deferred))
            assertTrue(ranOnMain, "Prompt launcher must execute on Dispatchers.Main.immediate")
        } finally {
            bgScope.cancel()
            controller.destroy()
        }
    }

    @Test
    fun `authenticate returns UNAVAILABLE when activity is stopped or state-saved without launching prompt`(): Unit =
        runBlocking {
            val controller = Robolectric.buildActivity(FragmentActivity::class.java).setup()
            val activity = controller.get()
            val launches = AtomicInteger(0)
            val gate =
                BiometricGate(
                    availabilityChecker = { true },
                    promptLauncher = { _, _, _ ->
                        launches.incrementAndGet()
                        AuthResult.OK
                    },
                    clockMs = { 1_000L },
                )

            controller.pause().stop()
            assertEquals(AuthResult.UNAVAILABLE, gate.authenticate(activity, "Stopped", force = true))
            assertEquals(0, launches.get(), "Stopped activity must not launch BiometricPrompt")

            val savedController = Robolectric.buildActivity(FragmentActivity::class.java).setup()
            val savedActivity = savedController.get()
            savedController.pause().saveInstanceState(Bundle())
            assertEquals(AuthResult.UNAVAILABLE, gate.authenticate(savedActivity, "StateSaved", force = true))
            assertEquals(0, launches.get(), "State-saved activity must not launch BiometricPrompt")

            controller.destroy()
            savedController.destroy()
        }

    @Test
    fun `authenticate catches prompt exceptions and returns UNAVAILABLE or FAILED instead of throwing`(): Unit =
        runBlocking {
            val controller = Robolectric.buildActivity(FragmentActivity::class.java).setup()
            val activity = controller.get()

            val illegalStateGate =
                BiometricGate(
                    availabilityChecker = { true },
                    promptLauncher = { _, _, _ -> throw IllegalStateException("FragmentManager state already saved") },
                )
            assertEquals(AuthResult.UNAVAILABLE, illegalStateGate.authenticate(activity, "T", force = true))

            val runtimeGate =
                BiometricGate(
                    availabilityChecker = { true },
                    promptLauncher = { _, _, _ -> throw RuntimeException("platform error") },
                )
            assertEquals(AuthResult.FAILED, runtimeGate.authenticate(activity, "T", force = true))
            controller.destroy()
        }

    @Test
    fun `authenticate with force true and recordAuthTimestamp false bypasses and does not extend freshness`(): Unit =
        runBlocking {
            val controller = Robolectric.buildActivity(FragmentActivity::class.java).setup()
            val activity = controller.get()
            val launches = AtomicInteger(0)
            val gate =
                BiometricGate(
                    availabilityChecker = { true },
                    promptLauncher = { _, _, _ ->
                        launches.incrementAndGet()
                        AuthResult.OK
                    },
                    clockMs = { 10_000L },
                )

            assertEquals(
                AuthResult.OK,
                gate.authenticate(activity, "Term", force = true, recordAuthTimestamp = false),
            )
            assertFalse(gate.isFresh(10_000L), "recordAuthTimestamp=false must not populate global cache")

            gate.recordSuccessForTest(atElapsedRealtimeMs = 10_000L)
            assertTrue(gate.isFresh(10_000L))
            assertEquals(
                AuthResult.OK,
                gate.authenticate(activity, "Term", force = true, recordAuthTimestamp = false),
            )
            assertEquals(2, launches.get(), "force=true must prompt even when global cache is fresh")
            controller.destroy()
        }
}
