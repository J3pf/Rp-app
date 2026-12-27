package dev.j3pf.rp.ui.promptsheet

import dev.j3pf.rp.protocol.Danger
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptCategory
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.PromptOption
import dev.j3pf.rp.protocol.PromptSource
import dev.j3pf.rp.protocol.PromptTool
import dev.j3pf.rp.ui.shared.gentleControlBiometricPrompt
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AgySecurityRegressionTest {
    @Test
    fun `high-danger AGY gate prompt routes to PERMISSION mode instead of REVIEW_CONSENT`() {
        val agyGatePrompt =
            Prompt(
                promptId = "p1",
                agentId = "M1:herdr:conv1",
                kind = PromptKind.SELECT,
                category = PromptCategory.PERMISSION,
                danger = Danger.HIGH,
                title = "⚠ bash: rm -rf /tmp/test",
                message = "rm -rf /tmp/test",
                allowFreeText = true,
                tool = PromptTool(name = "bash", args = buildJsonObject { put("command", "rm -rf /tmp/test") }),
                source = PromptSource(extension = "rp", tool = "agy-gate"),
                options =
                    listOf(
                        PromptOption(id = "0", label = "Permitir"),
                        PromptOption(id = "1", label = "Permitir siempre (sesión)"),
                        PromptOption(id = "2", label = "Denegar"),
                        PromptOption(id = "3", label = "Denegar con motivo…"),
                    ),
            )
        assertEquals(PromptRenderMode.PERMISSION, promptRenderMode(agyGatePrompt))

        val reviewConsentPrompt =
            Prompt(
                promptId = "p2",
                agentId = "M1:pi:s1",
                kind = PromptKind.SELECT,
                category = PromptCategory.PERMISSION,
                danger = Danger.HIGH,
                title = "Review provider consent",
                message = "Send diff to remote review model?",
                allowFreeText = false,
                tool = null,
                options = listOf(PromptOption(id = "0", label = "Accept"), PromptOption(id = "1", label = "Decline")),
            )
        assertEquals(PromptRenderMode.REVIEW_CONSENT, promptRenderMode(reviewConsentPrompt))
    }

    @Test
    fun `set_agy_mode biometric guard fails closed for unknown or elevated modes`() {
        assertNull(gentleControlBiometricPrompt(action = "set_agy_mode", agyMode = "default"))
        assertNull(gentleControlBiometricPrompt(action = "set_agy_mode", agyMode = "plan"))
        assertNotNull(gentleControlBiometricPrompt(action = "set_agy_mode", agyMode = "auto"))
        assertNotNull(gentleControlBiometricPrompt(action = "set_agy_mode", agyMode = "accept-edits"))
        assertNotNull(gentleControlBiometricPrompt(action = "set_agy_mode", agyMode = "yolo"))
        assertNotNull(gentleControlBiometricPrompt(action = "set_agy_mode", agyMode = null))
    }
}
