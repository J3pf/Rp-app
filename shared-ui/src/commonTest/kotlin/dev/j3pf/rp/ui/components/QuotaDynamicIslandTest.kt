package dev.j3pf.rp.ui.components

import dev.j3pf.rp.protocol.MachineQuota
import dev.j3pf.rp.protocol.MachineSummary
import dev.j3pf.rp.protocol.QuotaSpend
import dev.j3pf.rp.protocol.QuotaWindow
import kotlin.test.Test
import kotlin.test.assertEquals

class QuotaDynamicIslandTest {
    @Test
    fun testFormatQuotaPercent() {
        assertEquals("0%", formatQuotaPercent(0.0))
        assertEquals("100%", formatQuotaPercent(100.0))
        assertEquals("75.5%", formatQuotaPercent(75.5))
        assertEquals("12.3%", formatQuotaPercent(12.34))
        assertEquals("99.9%", formatQuotaPercent(99.9))
    }

    @Test
    fun testMachineSummaryWithQuotas() {
        val window =
            QuotaWindow(
                id = "5h",
                label = "5 Hours",
                usedPercent = 42.5,
                remainingPercent = 57.5,
                resetsInSec = 3600L,
            )
        val quota =
            MachineQuota(
                family = "claude",
                label = "Claude 3.7",
                ok = true,
                primaryWindowId = "5h",
                windows = listOf(window),
            )
        val machine =
            MachineSummary(
                machineId = "m1",
                name = "Mac Studio",
                color = "#4A90E2",
                online = true,
                quotas = listOf(quota),
            )

        assertEquals("m1", machine.machineId)
        assertEquals(1, machine.quotas?.size)
        val firstQuota = machine.quotas?.firstOrNull()
        val firstWindow = firstQuota?.windows?.firstOrNull()
        assertEquals(42.5, firstWindow?.usedPercent)
    }

    @Test
    fun testPrioritizedConfiguredQuotasPlacesHealthyProvidersBeforeErrors() {
        val win = QuotaWindow(id = "5h", label = "5h", usedPercent = 18.0, remainingPercent = 82.0)
        val claudeErr = MachineQuota(family = "claude", label = "Claude (Pi)", ok = false, error = "missing")
        val codexErr = MachineQuota(family = "codex", label = "Codex (Pi)", ok = false, error = "expired")
        val agyOk = MachineQuota(family = "antigravity", label = "Antigravity (agy CLI)", ok = true, windows = listOf(win))
        val unconfigured = MachineQuota(family = "copilot", label = "Copilot", ok = true, notConfigured = true)
        val okEmpty = MachineQuota(family = "github", label = "GitHub", ok = true, windows = emptyList())

        val ordered = prioritizedConfiguredQuotas(listOf(claudeErr, unconfigured, codexErr, okEmpty, agyOk))
        assertEquals(listOf("antigravity", "github", "claude", "codex"), ordered.map { it.family })
    }

    @Test
    fun testPrioritizedConfiguredQuotasPromotesRecommendedProviderFirst() {
        val win = QuotaWindow(id = "5h", label = "5h", usedPercent = 20.0, remainingPercent = 80.0)
        val agy = MachineQuota(family = "antigravity", label = "Agy", ok = true, windows = listOf(win))
        val claudeRec =
            MachineQuota(
                family = "claude",
                label = "Claude",
                ok = true,
                recommended = true,
                recommendedReason = "86% left · reserve pace",
                windows = listOf(win),
            )
        val ordered = prioritizedConfiguredQuotas(listOf(agy, claudeRec))
        assertEquals(listOf("claude", "antigravity"), ordered.map { it.family })
    }

    @Test
    fun testTypedQuotaBadgesAvoidLegacyDuplicatesAndSurfaceSparklineTelemetry() {
        val window =
            QuotaWindow(
                id = "weekly",
                label = "Weekly",
                usedPercent = 54.0,
                remainingPercent = 46.0,
                note = "Runs out in 2d 9h · Cached 12m · Incident: Elevated API errors · Extra info",
                sparkline = "▂▃▄▅▆",
                burnPctPerHour = 2.1,
                paceStatus = "deficit",
                runsOutInSec = 205200L,
            )
        val quota =
            MachineQuota(
                family = "codex",
                label = "Codex",
                ok = true,
                recommended = true,
                recommendedReason = "46% left",
                resetCredits = 2.0,
                staleAgeSec = 720L,
                incident = "Elevated API errors",
                provenance = "live-api",
                spend = QuotaSpend(used = 4.2, limit = 20.0, currency = "USD"),
                windows = listOf(window),
            )

        val providerBadges = buildProviderTelemetryBadges(quota)
        assertEquals(
            listOf(
                "★ Mejor margen · 46% disponible · ritmo acelerado",
                "↻ 2 créditos reset",
                "$4.2 / $20 USD",
                "Caché 12m",
                "API en vivo",
                "⚠ Elevated API errors",
            ),
            providerBadges.map { it.text },
        )

        val fallbackRec =
            MachineQuota(
                family = "claude",
                label = "Claude",
                ok = true,
                recommended = true,
                recommendedReason = "72% left, in reserve",
                windows = emptyList(),
            )
        assertEquals("72% disponible · en reserva", formatLocalizedRecommendedReason(fallbackRec))

        val windowBadges = buildQuotaWindowBadges(window, quota)
        assertEquals(
            listOf("⚡ Se agota en 2d 9h", "Extra info"),
            windowBadges.map { it.text },
        )
    }

    @Test
    fun testLauncherMatchesQuotaFamily() {
        assertEquals(true, launcherMatchesQuotaFamily("agy", "antigravity"))
        assertEquals(true, launcherMatchesQuotaFamily("claude", "claude"))
        assertEquals(true, launcherMatchesQuotaFamily("codex", "codex"))
        assertEquals(false, launcherMatchesQuotaFamily("pi", "claude"))
    }

    @Test
    fun testUnlimitedQuotaFormattingAndNeverOutranksMeteredWindows() {
        val unlimitedWindow =
            QuotaWindow(
                id = "5h",
                label = "5h",
                usedPercent = 0.0,
                remainingPercent = 100.0,
                note = "unlimited",
                unlimited = true,
            )
        val meteredWindow =
            QuotaWindow(
                id = "weekly",
                label = "Weekly",
                usedPercent = 40.0,
                remainingPercent = 60.0,
            )
        val unlimitedQuota =
            MachineQuota(
                family = "claude",
                label = "Claude Max",
                ok = true,
                recommended = true,
                primaryWindowId = "5h",
                windows = listOf(unlimitedWindow),
            )
        val meteredQuota =
            MachineQuota(
                family = "codex",
                label = "Codex",
                ok = true,
                recommended = false,
                primaryWindowId = "weekly",
                windows = listOf(meteredWindow),
            )
        val mixedQuota =
            MachineQuota(
                family = "antigravity",
                label = "Agy",
                ok = true,
                windows = listOf(unlimitedWindow, meteredWindow),
            )

        assertEquals("∞", formatQuotaWindowPillValue(quotaOk = true, window = unlimitedWindow))
        assertEquals("Ilimitado", formatQuotaWindowHeaderBadge(unlimitedWindow))
        assertEquals("Ilimitado", formatQuotaWindowSubtitle(unlimitedWindow))
        assertEquals("Ilimitado", formatLocalizedRecommendedReason(unlimitedQuota))
        assertEquals(emptyList(), buildQuotaWindowBadges(unlimitedWindow, unlimitedQuota))

        // Unlimited-only quota must never outrank metered quotas
        val ordered = prioritizedConfiguredQuotas(listOf(unlimitedQuota, meteredQuota))
        assertEquals(listOf("codex", "claude"), ordered.map { it.family })

        // Mixed quota without explicit primaryWindowId selects metered window first
        assertEquals("weekly", mixedQuota.primaryWindow()?.id)
    }
}
