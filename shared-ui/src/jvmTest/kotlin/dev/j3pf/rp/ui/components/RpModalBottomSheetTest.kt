package dev.j3pf.rp.ui.components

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
}
