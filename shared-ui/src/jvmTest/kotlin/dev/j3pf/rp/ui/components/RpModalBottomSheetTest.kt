package dev.j3pf.rp.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RpModalBottomSheetTest {
    @Test
    fun clampAbsorbsUpwardDragAtZero() {
        assertEquals(0f, clampRpSheetDragOffset(0f, -120f))
        assertEquals(0f, clampRpSheetDragOffset(24f, -80f))
    }

    @Test
    fun clampPreservesDownwardDragAndReboundToZero() {
        assertEquals(42f, clampRpSheetDragOffset(0f, 42f))
        assertEquals(18f, clampRpSheetDragOffset(42f, -24f))
    }

    @Test
    fun dismissRequiresDistanceOrDownwardVelocityWithPositiveOffset() {
        assertFalse(shouldDismissRpSheetDrag(offsetPx = 0f, velocityPxPerSec = 1500f, dismissDistancePx = 110f))
        assertFalse(shouldDismissRpSheetDrag(offsetPx = 40f, velocityPxPerSec = 200f, dismissDistancePx = 110f))
        assertTrue(shouldDismissRpSheetDrag(offsetPx = 110f, velocityPxPerSec = 0f, dismissDistancePx = 110f))
        assertTrue(shouldDismissRpSheetDrag(offsetPx = 20f, velocityPxPerSec = 950f, dismissDistancePx = 110f))
    }

    @Test
    fun nestedScrollVelocityFlingDismissDoesNotDoubleSettleOnPostFling() =
        runBlocking {
            var offsetPx = 0f
            val animations = mutableListOf<Pair<Float, Boolean>>()
            var dismissCalls = 0
            val controller =
                RpSheetDragController(
                    dismissDistancePx = 110f,
                    getOffsetPx = { offsetPx },
                    snapTo = { offsetPx = it },
                    animateTo = { target, dismiss ->
                        animations += target to dismiss
                        offsetPx = target
                    },
                    getSheetHeightPx = { 480f },
                    onDismissRequest = { dismissCalls++ },
                )
            val connection = controller.asNestedScrollConnection()

            val postScrollConsumed =
                connection.onPostScroll(
                    consumed = Offset.Zero,
                    available = Offset(0f, 30f),
                    source = NestedScrollSource.UserInput,
                )
            assertEquals(Offset(0f, 30f), postScrollConsumed)
            assertEquals(30f, offsetPx)

            val flingVelocity = Velocity(0f, 1200f)
            val preFlingConsumed = connection.onPreFling(flingVelocity)
            val postFlingConsumed = connection.onPostFling(preFlingConsumed, Velocity.Zero)

            assertEquals(flingVelocity, preFlingConsumed)
            assertEquals(Velocity.Zero, postFlingConsumed)
            assertEquals(listOf(480f to true), animations)
            assertEquals(1, dismissCalls)
            assertEquals(480f, offsetPx)
        }

    @Test
    fun concurrentPostFlingDuringInFlightDismissNeverCancelsOrResettles() =
        runBlocking {
            var offsetPx = 30f
            val animations = mutableListOf<Pair<Float, Boolean>>()
            var dismissCalls = 0
            val finishDismissAnimation = CompletableDeferred<Unit>()
            val controller =
                RpSheetDragController(
                    dismissDistancePx = 110f,
                    getOffsetPx = { offsetPx },
                    snapTo = { offsetPx = it },
                    animateTo = { target, dismiss ->
                        animations += target to dismiss
                        finishDismissAnimation.await()
                        offsetPx = target
                    },
                    getSheetHeightPx = { 480f },
                    onDismissRequest = { dismissCalls++ },
                )
            val connection = controller.asNestedScrollConnection()

            val preFlingJob =
                launch {
                    connection.onPreFling(Velocity(0f, 1200f))
                }
            yield()

            // While dismiss animation is still in flight, a follow-up onPostFling(0f) must be ignored.
            val postFlingConsumed = connection.onPostFling(Velocity(0f, 1200f), Velocity.Zero)
            assertEquals(Velocity.Zero, postFlingConsumed)
            assertEquals(listOf(480f to true), animations)

            finishDismissAnimation.complete(Unit)
            preFlingJob.join()

            assertEquals(listOf(480f to true), animations)
            assertEquals(1, dismissCalls)
            assertEquals(480f, offsetPx)
        }

    @Test
    fun nestedScrollSlowReleaseSettlesToZeroOnceAndAllowsLaterDismiss() =
        runBlocking {
            var offsetPx = 40f
            val animations = mutableListOf<Pair<Float, Boolean>>()
            var failStale = false
            var latestDismissHandler = { failStale = true }
            var updatedDismissCalls = 0
            val controller =
                RpSheetDragController(
                    dismissDistancePx = 110f,
                    getOffsetPx = { offsetPx },
                    snapTo = { offsetPx = it },
                    animateTo = { target, dismiss ->
                        animations += target to dismiss
                        offsetPx = target
                    },
                    getSheetHeightPx = { 480f },
                    onDismissRequest = { latestDismissHandler() },
                )
            val connection = controller.asNestedScrollConnection()

            val slowVelocity = Velocity(0f, 150f)
            assertEquals(slowVelocity, connection.onPreFling(slowVelocity))
            assertEquals(Velocity.Zero, connection.onPostFling(slowVelocity, Velocity.Zero))
            assertEquals(listOf(0f to false), animations)
            assertEquals(0f, offsetPx)

            // Simulate recomposition updating onDismissRequest before a subsequent dismiss.
            latestDismissHandler = { updatedDismissCalls++ }
            connection.onPostScroll(Offset.Zero, Offset(0f, 120f), NestedScrollSource.UserInput)
            connection.onPreFling(Velocity.Zero)
            connection.onPostFling(Velocity.Zero, Velocity.Zero)

            assertFalse(failStale)
            assertEquals(1, updatedDismissCalls)
            assertEquals(listOf(0f to false, 480f to true), animations)
        }
}
