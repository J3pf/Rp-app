package dev.j3pf.rp.ui.chat

import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.HerdrInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LiveTerminalTargetTest {
    @Test
    fun resolvesTargetOnlyWhenOnlineUnredactedAndPanePresent() {
        val online =
            AgentSummary(
                agentId = "a1",
                machineId = "m1",
                online = true,
                redacted = false,
                herdr = HerdrInfo(workspaceId = "w1", paneId = "pane-9"),
            )
        assertEquals(LiveTerminalTarget("m1", "pane-9"), resolveLiveTerminalTarget(online))
        assertNull(resolveLiveTerminalTarget(online.copy(redacted = true)))
        assertNull(resolveLiveTerminalTarget(online.copy(online = false)))
        assertNull(resolveLiveTerminalTarget(online.copy(herdr = null)))
        assertNull(resolveLiveTerminalTarget(online.copy(herdr = HerdrInfo(workspaceId = "w1", paneId = "  "))))
    }
}
