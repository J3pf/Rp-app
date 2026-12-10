package dev.j3pf.rp.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import dev.j3pf.rp.protocol.AgentControlResult
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.HostMemoryResult
import dev.j3pf.rp.ui.shared.gentleControlBiometricPrompt
import dev.j3pf.rp.ui.theme.RpTheme
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidGentleParityTest {
    @get:Rule
    val compose = createComposeRule()

    private fun gentleAgent() =
        AgentSummary(
            agentId = "m1:s1",
            machineId = "m1",
            machineName = "devbox",
            cwd = "/work/demo",
            sessionName = "Demo",
            launcher = "gentle-shell",
            status = "idle",
            online = true,
            redacted = false,
        )

    @Test
    fun chatToolsSheetExposesEngramAndGentleWhenWiredOnAndroid() {
        val emptyMemory = Result.success(HostMemoryResult(project = "demo"))
        val emptyControl = Result.success(AgentControlResult(ok = true, action = "get_state"))
        compose.setContent {
            RpTheme {
                ChatContent(
                    ui = ChatUiState(agent = gentleAgent()),
                    onQueryMemory = { _, _, _ -> emptyMemory },
                    onGentleControlLoad = { emptyControl },
                    onGentlePermissionMode = { emptyControl },
                    onGentleReviewMode = { _, _ -> emptyControl },
                    onGentleCancelSubagent = { emptyControl },
                    onGentleApplyProfile = { _, _, _ -> emptyControl },
                    onGentleClearProfile = { emptyControl },
                    onGentleSwitchSession = { emptyControl },
                    onGentleUiAction = {},
                )
            }
        }

        compose.onNodeWithContentDescription("Herramientas del chat").performClick()
        compose.onNodeWithText("Engram").assertIsDisplayed()
        compose.onNodeWithText("Gentle").assertIsDisplayed()
    }

    @Test
    fun gentleControlBiometricGateMatchesSharedPolicy() {
        assertNull(gentleControlBiometricPrompt(action = "get_state"))
        assertNull(gentleControlBiometricPrompt(action = "set_permission_mode", mode = "normal"))
        assertNotNull(gentleControlBiometricPrompt(action = "set_permission_mode", mode = "auto"))
        assertNotNull(gentleControlBiometricPrompt(action = "set_permission_mode", mode = "yolo"))
        assertNotNull(gentleControlBiometricPrompt(action = "set_review_mode", enabled = false, scope = "clone"))
        assertNull(gentleControlBiometricPrompt(action = "set_review_mode", enabled = true, scope = "clone"))
        assertNotNull(gentleControlBiometricPrompt(action = "apply_profile", profileMode = "default"))
        assertNull(gentleControlBiometricPrompt(action = "apply_profile", profileMode = "session"))
    }

    @Test
    fun voiceBufferCardExposesEditableTextFieldBeforeSending() {
        var draft by mutableStateOf("texto dictado inicial")
        compose.setContent {
            RpTheme {
                HandsFreeControlBar(
                    speechRate = 1.0f,
                    onCycleSpeechRate = {},
                    isSpeaking = false,
                    onStopSpeaking = {},
                    autoSendSupported = true,
                    voiceBufferEnabled = true,
                    onToggleVoiceBuffer = {},
                    voiceBufferDraft = draft,
                    onVoiceBufferDraftChange = { draft = it },
                    onClearVoiceBuffer = { draft = "" },
                    onSendVoiceBuffer = {},
                )
            }
        }

        val editableNode = compose.onNode(hasSetTextAction())
        editableNode.assertIsDisplayed()
        editableNode.performTextReplacement("texto editado antes de enviar")
        org.junit.Assert.assertEquals("texto editado antes de enviar", draft)
    }
}
