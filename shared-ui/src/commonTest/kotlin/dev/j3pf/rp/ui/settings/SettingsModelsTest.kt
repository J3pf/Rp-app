package dev.j3pf.rp.ui.settings

import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.repo.NotifyCategory
import dev.j3pf.rp.data.secure.Session
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsModelsTest {
    @Test
    fun healthStateDefaults() {
        val defaultHealth = HealthState()
        assertTrue(defaultHealth.notificationsEnabled)
        assertFalse(defaultHealth.approvalsMuted)
        assertFalse(defaultHealth.batteryExcluded)
    }

    @Test
    fun settingsUiStateDefaults() {
        val state = SettingsUiState()
        assertNull(state.session)
        assertTrue(state.machines.isEmpty())
        assertTrue(state.agents.isEmpty())
        assertEquals("auto", state.settings.appTheme)
    }

    @Test
    fun themeLabelFormatting() {
        assertEquals("Sincronizado con Pi (automático)", themeLabel("auto"))
        assertEquals("Gentle-Cute", themeLabel("gentle-cute"))
        assertEquals("Material You / Sistema", themeLabel("system"))
        assertEquals("Sincronizado con Pi (automático)", themeLabel("unknown"))
    }

    @Test
    fun fontScaleLabelFormatting() {
        assertEquals("Pequeño (85%)", fontScaleLabel(0.85f))
        assertEquals("Normal (100%)", fontScaleLabel(1.00f))
        assertEquals("Grande (115%)", fontScaleLabel(1.15f))
        assertEquals("Extra grande (130%)", fontScaleLabel(1.30f))
    }

    @Test
    fun messageSpacingLabelFormatting() {
        assertEquals("Compacto", messageSpacingLabel("compact"))
        assertEquals("Amplio", messageSpacingLabel("spacious"))
        assertEquals("Normal", messageSpacingLabel("normal"))
        assertEquals("Normal", messageSpacingLabel("unknown"))
    }

    @Test
    fun multitaskGroupingLabelFormatting() {
        assertEquals("Prioridad de estado", multitaskGroupingLabel("status"))
        assertEquals("Agrupado por carpeta", multitaskGroupingLabel("folder"))
        assertEquals("Prioridad de estado", multitaskGroupingLabel("unknown"))
    }

    @Test
    fun healthSummaryMessages() {
        val disabled = HealthState(notificationsEnabled = false)
        assertEquals("⚠ Notificaciones desactivadas", healthSummary(disabled))

        val muted = HealthState(notificationsEnabled = true, approvalsMuted = true)
        assertEquals("⚠ Canal de autorizaciones silenciado", healthSummary(muted))

        val ok = HealthState(notificationsEnabled = true, approvalsMuted = false)
        assertEquals("Categorías, PCs, horas silenciosas, prueba", healthSummary(ok))
    }

    @Test
    fun categoryLabelTranslations() {
        assertEquals("Autorizaciones", categoryLabel(NotifyCategory.APPROVALS))
        assertEquals("Preguntas", categoryLabel(NotifyCategory.QUESTIONS))
        assertEquals("Terminal", categoryLabel(NotifyCategory.TERMINAL))
        assertEquals("Terminó", categoryLabel(NotifyCategory.FINISHED))
        assertEquals("Errores", categoryLabel(NotifyCategory.ERRORS))
        assertEquals("Errores", categoryLabel("custom"))
    }

    @Test
    fun fingerprintBadgeFormatting() {
        assertNull(formatFingerprintBadge(null))
        assertNull(formatFingerprintBadge("   "))
        assertEquals("E2E · abc123", formatFingerprintBadge("abc123"))
        assertEquals("E2E · qLNV4h…JOmlOP", formatFingerprintBadge("qLNV4haRjb3tLsm-JOmlOP"))
    }

    @Test
    fun e2eUnsealWarningFormatting() {
        assertNull(e2eUnsealWarningText(0))
        assertNull(e2eUnsealWarningText(-1))
        assertEquals("⚠ 1 fallo al descifrar E2E", e2eUnsealWarningText(1))
        assertEquals("⚠ 4 fallos al descifrar E2E", e2eUnsealWarningText(4))
    }

    @Test
    fun settingsUiStateExpiredQuickTunnelDetection() {
        val directQuickTunnel =
            Session(
                relayId = "r1",
                relayUrl = "https://amber-tiger-42.trycloudflare.com",
                relayName = "PC Directa",
                deviceId = "d1",
                deviceToken = "tok",
                pushKey = "key",
                endpointKind = Session.ENDPOINT_DIRECT,
                fingerprint = "qLNV4haRjb3tLsm-JOmlOP",
            )
        assertFalse(
            SettingsUiState(session = directQuickTunnel, conn = ConnState.Disconnected, consecutiveFailures = 2)
                .isLikelyExpiredQuickTunnel,
        )
        assertTrue(
            SettingsUiState(session = directQuickTunnel, conn = ConnState.Disconnected, consecutiveFailures = 3)
                .isLikelyExpiredQuickTunnel,
        )
        assertTrue(
            SettingsUiState(session = directQuickTunnel, conn = ConnState.Connecting, consecutiveFailures = 4)
                .isLikelyExpiredQuickTunnel,
        )
        assertFalse(
            SettingsUiState(session = directQuickTunnel, conn = ConnState.Connected, consecutiveFailures = 4)
                .isLikelyExpiredQuickTunnel,
        )
        assertFalse(
            SettingsUiState(session = directQuickTunnel, conn = ConnState.Fatal(4001, "revoked"), consecutiveFailures = 4)
                .isLikelyExpiredQuickTunnel,
        )
        assertFalse(
            SettingsUiState(
                session = directQuickTunnel.copy(endpointKind = Session.ENDPOINT_RELAY),
                conn = ConnState.Disconnected,
                consecutiveFailures = 5,
            ).isLikelyExpiredQuickTunnel,
        )
    }
}
