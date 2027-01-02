package dev.j3pf.rp.ui.chat

import dev.j3pf.rp.chat.ChecklistItem
import dev.j3pf.rp.chat.FormField
import dev.j3pf.rp.data.ports.BiometricAuthResult
import dev.j3pf.rp.data.ports.BiometricAuthorizer
import dev.j3pf.rp.data.ports.SettingsStore
import dev.j3pf.rp.data.repo.AppSettings
import dev.j3pf.rp.data.secure.EncryptedKeyValueSecretStore
import dev.j3pf.rp.data.secure.InMemorySecretKeyValueBacking
import dev.j3pf.rp.protocol.AgentControlRequest
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.NotifyPrefs
import dev.j3pf.rp.ui.shared.SharedAppController
import dev.j3pf.rp.ui.shared.gentleControlBiometricPrompt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class InMemorySettingsStore : SettingsStore {
    private val state = MutableStateFlow(AppSettings())
    override val settings: StateFlow<AppSettings> = state

    override suspend fun setSelectedContext(v: String) {}

    override suspend fun setDirectPush(v: Boolean) {}

    override suspend fun setRequireUnlock(v: Boolean) {}

    override suspend fun setCriticalAlways(v: Boolean) {}

    override suspend fun setAppLock(v: Boolean) {}

    override suspend fun setFlagSecure(v: Boolean) {}

    override suspend fun setOnboardingDone(v: Boolean) {}

    override suspend fun setBatteryAsked(v: Boolean) {}

    override suspend fun setNotifyPrefs(v: NotifyPrefs) {}

    override suspend fun setAgentMuted(
        agentId: String,
        muted: Boolean,
    ) {}

    override suspend fun setAppTheme(v: String) {}

    override suspend fun setChatFontScale(v: Float) {}

    override suspend fun setChatMessageSpacing(v: String) {}

    override suspend fun setMeshSelectedMachine(machineId: String?) {}

    override suspend fun setMeshSelectedGroup(groupId: String?) {}

    override suspend fun setMultitaskGrouping(v: String) {}

    override suspend fun setAgentsViewMode(v: String) {}

    override suspend fun setAgentsGroupByProject(enabled: Boolean) {}

    override suspend fun setShowThinkingByDefault(enabled: Boolean) {}

    override suspend fun setAgentPinned(
        agentId: String,
        pinned: Boolean,
    ) {}

    override suspend fun setPromptSnippets(snippets: List<String>) {}

    override suspend fun setFileViewerFontScale(v: Float) {}

    override suspend fun wipe() {}
}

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
        assertNull(gentleControlBiometricPrompt("apply_profile", profileMode = "session"))
        assertNotNull(gentleControlBiometricPrompt("apply_profile", profileMode = "default"))
        assertNull(gentleControlBiometricPrompt("get_profile_editor"))
        assertNotNull(gentleControlBiometricPrompt("save_profile"))
        assertNull(gentleControlBiometricPrompt("set_background_subagents", policy = "off"))
        assertNotNull(gentleControlBiometricPrompt("set_background_subagents", policy = "on"))
        assertNotNull(gentleControlBiometricPrompt("set_background_subagents", policy = null))
    }

    @Test
    fun `controller blocks sending any agent_control frame when biometric fails or is unavailable`() =
        runBlocking {
            for (result in listOf(BiometricAuthResult.FAILED, BiometricAuthResult.UNAVAILABLE)) {
                val sentFrames = mutableListOf<String>()
                var authCalls = 0
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val controller =
                        SharedAppController(
                            scope = scope,
                            secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking()),
                            settingsStore = InMemorySettingsStore(),
                            biometricAuthorizer =
                                object : BiometricAuthorizer {
                                    override suspend fun authenticate(reason: String): BiometricAuthResult {
                                        authCalls += 1
                                        return result
                                    }
                                },
                            isSocketConnected = { true },
                            sendSocketText = { text ->
                                sentFrames += text
                                true
                            },
                        )
                    val onlineAgent =
                        AgentSummary(
                            agentId = "m1:s1",
                            machineId = "m1",
                            machineName = "pc",
                            status = AgentStatus.IDLE,
                            online = true,
                            launcher = "gentle-shell-desktop",
                            redacted = false,
                        )

                    val permRes = controller.setGentlePermissionMode(onlineAgent, "yolo")
                    val revRes = controller.setGentleReviewMode(onlineAgent, enabled = false, scope = "clone")
                    val profRes = controller.applyGentleProfile(onlineAgent, "fast", profileMode = "default")
                    val directPermRes =
                        controller.runGentleControlAction(
                            onlineAgent,
                            AgentControlRequest(agentId = "", action = "set_permission_mode", mode = "super-yolo"),
                        )
                    val directBgRes =
                        controller.runGentleControlAction(
                            onlineAgent,
                            AgentControlRequest(agentId = "", action = "set_background_subagents", policy = "on"),
                        )

                    assertTrue(permRes.isFailure)
                    assertTrue(revRes.isFailure)
                    assertTrue(profRes.isFailure)
                    assertTrue(directPermRes.isFailure)
                    assertTrue(directBgRes.isFailure)
                    assertEquals(5, authCalls)
                    assertTrue("Expected zero frames on $result, got $sentFrames", sentFrames.isEmpty())
                } finally {
                    scope.cancel()
                }
            }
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

    @Test
    fun `formatChecklistReply and formatFormReply produce clean structured messages`() {
        val checklist =
            formatChecklistReply(
                title = "Deploy",
                items =
                    listOf(
                        ChecklistItem(id = "1", label = "Run tests", status = "done"),
                        ChecklistItem(id = "2", label = "Tag release", status = "pending"),
                    ),
                overrides = mapOf("2" to true),
            )
        assertEquals("[Checklist: Deploy]\n- [x] Run tests\n- [x] Tag release", checklist)

        val form =
            formatFormReply(
                title = "Config",
                fields =
                    listOf(
                        FormField(id = "env", label = "Entorno", type = "select", required = true, options = listOf("staging", "prod")),
                        FormField(id = "notes", label = "Notas", type = "text"),
                    ),
                values = mapOf("env" to "prod", "notes" to "  "),
            )
        assertEquals("[Formulario: Config]\n- Entorno: prod", form)
    }

    @Test
    fun `form boolean and checkbox-with-options helpers are mutually exclusive and allow default false on required boolean fields`() {
        val boolField = FormField(id = "dryRun", label = "Simulación", type = "boolean", required = true)
        val checkboxWithOptions =
            FormField(
                id = "targets",
                label = "Objetivos",
                type = "checkbox",
                required = true,
                options = listOf("android", "ios"),
            )
        val plainCheckbox = FormField(id = "confirm", label = "Confirmar", type = "checkbox", required = true)

        assertTrue(isBooleanFormField(boolField))
        assertTrue(isBooleanFormField(plainCheckbox))
        assertFalse(isBooleanFormField(checkboxWithOptions))
        assertTrue(isMultiSelectFormField(checkboxWithOptions))
        assertFalse(isMultiSelectFormField(plainCheckbox))

        // Required boolean left untouched defaults to "No" and passes validation
        assertNull(findMissingRequiredFormField(listOf(boolField, plainCheckbox), emptyMap()))
        assertEquals(
            "[Formulario: Despliegue]\n- Simulación: No\n- Confirmar: No",
            formatFormReply("Despliegue", listOf(boolField, plainCheckbox), emptyMap()),
        )

        // Checkbox with options is NOT boolean, so it still requires a selection when required
        assertEquals(checkboxWithOptions, findMissingRequiredFormField(listOf(boolField, checkboxWithOptions), emptyMap()))
        assertNull(
            findMissingRequiredFormField(
                listOf(boolField, checkboxWithOptions),
                mapOf("targets" to "android, ios"),
            ),
        )
    }
}
