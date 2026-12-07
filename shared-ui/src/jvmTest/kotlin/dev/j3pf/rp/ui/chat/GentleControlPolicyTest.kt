package dev.j3pf.rp.ui.chat

import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.ui.shared.gentleControlBiometricPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GentleControlPolicyTest {
    @Test
    fun `biometric gate requires auth for any non-normal permission mode and for disabling review mode`() {
        assertNull(gentleControlBiometricPrompt("get_state"))
        assertNull(gentleControlBiometricPrompt("cancel_subagent"))
        assertNull(gentleControlBiometricPrompt("set_permission_mode", mode = "normal"))
        assertNull(gentleControlBiometricPrompt("set_permission_mode", mode = " NORMAL "))
        assertNull(gentleControlBiometricPrompt("set_review_mode", enabled = true, scope = "clone"))

        assertNotNull(gentleControlBiometricPrompt("set_permission_mode", mode = "auto"))
        assertNotNull(gentleControlBiometricPrompt("set_permission_mode", mode = "yolo"))
        assertNotNull(gentleControlBiometricPrompt("set_permission_mode", mode = "super-yolo"))
        assertNotNull(gentleControlBiometricPrompt("set_permission_mode", mode = null))
        assertNotNull(gentleControlBiometricPrompt("set_review_mode", enabled = false, scope = "clone"))
        assertNotNull(gentleControlBiometricPrompt("set_review_mode", enabled = false, scope = "global"))
        assertNotNull(gentleControlBiometricPrompt("set_review_mode", enabled = null, scope = "clone"))
    }

    @Test
    fun `supportsGentleControl allows online non-redacted gentle-shell and gentle-shell-desktop agents only`() {
        val base =
            AgentSummary(
                agentId = "m1:s1",
                machineId = "m1",
                machineName = "pc",
                status = AgentStatus.IDLE,
                online = true,
                launcher = "gentle-shell-desktop",
                redacted = false,
            )
        assertTrue(supportsGentleControl(base))
        assertTrue(supportsGentleControl(base.copy(launcher = "gentle-shell")))
        assertTrue(supportsGentleControl(base.copy(launcher = "pi", gentleMode = "auto")))
        assertFalse(supportsGentleControl(base.copy(online = false)))
        assertFalse(supportsGentleControl(base.copy(redacted = true)))
        assertFalse(supportsGentleControl(base.copy(launcher = "claude-code", gentleMode = null)))
        assertFalse(supportsGentleControl(null))
    }

    @Test
    fun `formatGentleCostUsd handles normal, zero, negative, non-finite, and huge costs safely`() {
        assertEquals("$0.00", formatGentleCostUsd(0.0))
        assertEquals("$0.00", formatGentleCostUsd(-1.5))
        assertEquals("$0.00", formatGentleCostUsd(Double.NaN))
        assertEquals("$0.00", formatGentleCostUsd(Double.POSITIVE_INFINITY))
        assertEquals("$0.012", formatGentleCostUsd(0.012))
        assertEquals("$1.250", formatGentleCostUsd(1.25))
        assertEquals("$1000000.000", formatGentleCostUsd(1e30))
    }
}
