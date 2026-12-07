package dev.j3pf.rp.ui.chat

import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.DevPort
import dev.j3pf.rp.protocol.HerdrInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatModelsTest {
    @Test
    fun deliveryChoiceLabels() {
        assertEquals("Automático", DeliveryChoice.AUTO.label)
        assertEquals("Como tecleado 🔒", DeliveryChoice.TYPED.label)
        assertEquals("Mensaje de extensión", DeliveryChoice.EXTENSION.label)
        assertEquals("Comando /…", DeliveryChoice.COMMAND.label)
    }

    @Test
    fun attachmentUploadStateEntries() {
        assertEquals(
            listOf(
                AttachmentUploadState.PREPARING,
                AttachmentUploadState.READY,
                AttachmentUploadState.UPLOADING,
                AttachmentUploadState.DONE,
                AttachmentUploadState.ERROR,
            ),
            AttachmentUploadState.entries,
        )
    }

    @Test
    fun infoDialogRowsLabelsRexAndHerdrAgents() {
        val rexAgent =
            AgentSummary(
                agentId = "m1:rex:pane-block:b1",
                machineId = "m1",
                herdr = HerdrInfo(workspaceId = "session:s1", tabId = "window:w1", paneId = "block:b1"),
            )
        val herdrAgent =
            AgentSummary(
                agentId = "m1:herdr:pane-w1:p1",
                machineId = "m1",
                herdr = HerdrInfo(workspaceId = "w1", tabId = "t1", paneId = "w1:p1"),
            )
        val rexRows = infoDialogRows(rexAgent).toMap()
        val herdrRows = infoDialogRows(herdrAgent).toMap()
        assertTrue("rex" in rexRows)
        assertEquals("session:s1 / window:w1 / block:b1", rexRows["rex"])
        assertTrue("herdr" in herdrRows)
        assertEquals("w1 / t1 / w1:p1", herdrRows["herdr"])
    }

    @Test
    fun terminalQuickActionsExposeExpectedCommands() {
        assertEquals(
            listOf("/term", "/term enter", "/term esc", "/term ctrl+c", "/term tab", "/term y", "/term n"),
            TERMINAL_QUICK_ACTIONS.map { it.command },
        )
        assertEquals(
            listOf("/term ctrl+c"),
            TERMINAL_QUICK_ACTIONS.filter { it.isDestructive }.map { it.command },
        )
    }

    @Test
    fun supportsQuickTerminalBarOnlyForOnlineExternalOrMultiplexerAgents() {
        val onlineHerdr =
            AgentSummary(
                agentId = "m1:herdr:p1",
                machineId = "m1",
                online = true,
                launcher = "pi",
                herdr = HerdrInfo(workspaceId = "w1", tabId = "t1", paneId = "p1"),
            )
        val onlineRex =
            AgentSummary(
                agentId = "m1:rex:pane-block:b1",
                machineId = "m1",
                online = true,
                launcher = "claude",
                herdr = HerdrInfo(workspaceId = "session:s1", tabId = "window:w1", paneId = "block:b1"),
            )
        val onlineExternal =
            AgentSummary(
                agentId = "m1:claude:1",
                machineId = "m1",
                online = true,
                launcher = "claude",
            )
        val offlineHerdr = onlineHerdr.copy(online = false)
        val redactedHerdr = onlineHerdr.copy(redacted = true)
        val redactedExternal = onlineExternal.copy(redacted = true)
        val nativePi =
            AgentSummary(
                agentId = "m1:pi:1",
                machineId = "m1",
                online = true,
                launcher = "pi",
            )
        val nativePiInsideHerdr =
            AgentSummary(
                agentId = "m1:pi:2",
                machineId = "m1",
                online = true,
                launcher = "pi",
                herdr = HerdrInfo(workspaceId = "w1", tabId = "t1", paneId = "p2"),
            )
        val gentleShellInsideHerdr =
            AgentSummary(
                agentId = "m1:gs:1",
                machineId = "m1",
                online = true,
                launcher = "gentle-shell",
                herdr = HerdrInfo(workspaceId = "w1", tabId = "t1", paneId = "p3"),
            )
        val gentleShellDesktop =
            AgentSummary(
                agentId = "m1:gsd:1",
                machineId = "m1",
                online = true,
                launcher = "gentle-shell-desktop",
            )
        val nonBridgedNullLauncher =
            AgentSummary(
                agentId = "m1:pi:null",
                machineId = "m1",
                online = true,
                launcher = null,
            )
        val nonBridgedBlankLauncher =
            AgentSummary(
                agentId = "m1:pi:blank",
                machineId = "m1",
                online = true,
                launcher = "  ",
            )
        val bridgedHerdrNullLauncher = onlineHerdr.copy(launcher = null)
        val bridgedHerdrBlankLauncher = onlineHerdr.copy(launcher = "  ")
        val bridgedRexNullLauncher = onlineRex.copy(launcher = null)
        val bridgedRexBlankLauncher = onlineRex.copy(launcher = "  ")

        assertTrue(supportsQuickTerminalBar(onlineHerdr))
        assertTrue(supportsQuickTerminalBar(onlineRex))
        assertTrue(supportsQuickTerminalBar(onlineExternal))
        assertTrue(supportsQuickTerminalBar(bridgedHerdrNullLauncher))
        assertTrue(supportsQuickTerminalBar(bridgedHerdrBlankLauncher))
        assertTrue(supportsQuickTerminalBar(bridgedRexNullLauncher))
        assertTrue(supportsQuickTerminalBar(bridgedRexBlankLauncher))
        assertEquals(false, supportsQuickTerminalBar(offlineHerdr))
        assertEquals(false, supportsQuickTerminalBar(redactedHerdr))
        assertEquals(false, supportsQuickTerminalBar(redactedExternal))
        assertEquals(false, supportsQuickTerminalBar(nativePi))
        assertEquals(false, supportsQuickTerminalBar(nativePiInsideHerdr))
        assertEquals(false, supportsQuickTerminalBar(gentleShellInsideHerdr))
        assertEquals(false, supportsQuickTerminalBar(gentleShellDesktop))
        assertEquals(SlashCommandCatalogs.GENTLE_SHELL, SlashCommandCatalogs.resolve(gentleShellDesktop))
        assertEquals("π", galleryLauncherGlyph("gentle-shell-desktop"))
        assertEquals(false, supportsQuickTerminalBar(nonBridgedNullLauncher))
        assertEquals(false, supportsQuickTerminalBar(nonBridgedBlankLauncher))
        assertEquals(false, supportsQuickTerminalBar(null))
    }

    @Test
    fun formatDevPortChipLabelAndLocalUrl() {
        assertEquals(":5173 · vite", formatDevPortChipLabel(DevPort(port = 5173, label = "vite")))
        assertEquals(":3000", formatDevPortChipLabel(DevPort(port = 3000, label = null)))
        assertEquals(":8080", formatDevPortChipLabel(DevPort(port = 8080, label = "  ")))
        assertEquals("http://localhost:5173", devPortLocalUrl(5173))
    }

    @Test
    fun formatChartNumberHandlesNonFiniteAndExtremeValuesSafely() {
        assertEquals("0", formatChartNumber(Double.NaN))
        assertEquals("0", formatChartNumber(Double.POSITIVE_INFINITY))
        assertEquals("0", formatChartNumber(Double.NEGATIVE_INFINITY))
        assertEquals("42", formatChartNumber(42.0))
        assertEquals("3.1", formatChartNumber(3.14))
        assertTrue(formatChartNumber(1e308).isNotBlank())
    }
}
