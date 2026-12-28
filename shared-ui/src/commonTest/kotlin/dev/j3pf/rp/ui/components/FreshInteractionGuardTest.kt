package dev.j3pf.rp.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FreshInteractionGuardTest {
    @Test
    fun rejectsClicksDuringInitial500msArmingWindowAndAcceptsAt500ms() {
        var now = 1_000L
        val guard = FreshInteractionGuard(armingWindowMs = 500L, nowMs = { now })
        guard.observeTarget("prompt-1")

        var hits = 0
        assertFalse(guard.isArmed("prompt-1"))
        assertEquals(500L, guard.remainingCooldownMs("prompt-1"))
        assertFalse(guard.tryAccept("prompt-1") { hits++ })
        assertEquals(0, hits)

        now = 1_499L
        assertFalse(guard.isArmed("prompt-1"))
        assertEquals(1L, guard.remainingCooldownMs("prompt-1"))
        assertFalse(guard.tryAccept("prompt-1") { hits++ })
        assertEquals(0, hits)

        now = 1_500L
        assertTrue(guard.isArmed("prompt-1"))
        assertEquals(0L, guard.remainingCooldownMs("prompt-1"))
        assertTrue(guard.tryAccept("prompt-1") { hits++ })
        assertEquals(1, hits)
    }

    @Test
    fun targetShiftRestartsArmingWindowAndBlocksRapidTapOnNewTarget() {
        var now = 1_000L
        val guard = FreshInteractionGuard(armingWindowMs = 500L, nowMs = { now })
        guard.observeTarget("prompt-1")

        now = 1_600L
        var hits = 0
        assertTrue(guard.tryAccept("prompt-1") { hits++ })
        assertEquals(1, hits)

        // Prompt resolves and prompt-2 shifts under the user's thumb at t=1_620ms.
        now = 1_620L
        guard.observeTarget("prompt-2")
        assertFalse(guard.tryAccept("prompt-2") { hits++ })
        assertEquals(1, hits)

        now = 2_119L
        assertFalse(guard.tryAccept("prompt-2") { hits++ })
        assertEquals(1, hits)

        now = 2_120L
        assertTrue(guard.tryAccept("prompt-2") { hits++ })
        assertEquals(2, hits)
    }

    @Test
    fun unobservedTargetShiftIsRejectedImmediatelyOnTap() {
        var now = 2_000L
        val guard = FreshInteractionGuard(armingWindowMs = 500L, nowMs = { now })
        guard.observeTarget("prompt-a")
        now = 2_600L

        var hits = 0
        assertFalse(guard.tryAccept("prompt-b") { hits++ })
        assertEquals(0, hits)

        now = 3_100L
        assertTrue(guard.tryAccept("prompt-b") { hits++ })
        assertEquals(1, hits)
    }
}
