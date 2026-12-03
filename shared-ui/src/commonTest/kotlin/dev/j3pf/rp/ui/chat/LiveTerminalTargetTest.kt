package dev.j3pf.rp.ui.chat

import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.HerdrInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LiveTerminalTargetTest {
    @Test
    fun resolvesTargetForHostSpawnedAndBridgedAgentsOnly() {
        val spawned =
            AgentSummary(
                agentId = "m1:sess-1",
                machineId = "m1",
                online = true,
                redacted = false,
                spawnedByHost = true,
                herdr = HerdrInfo(workspaceId = "w1", paneId = "pane-9"),
            )
        assertEquals(LiveTerminalTarget("m1", "pane-9", backend = null), resolveLiveTerminalTarget(spawned))
        assertNull(resolveLiveTerminalTarget(spawned.copy(redacted = true)))
        assertNull(resolveLiveTerminalTarget(spawned.copy(online = false)))
        assertNull(resolveLiveTerminalTarget(spawned.copy(herdr = null)))
        assertNull(resolveLiveTerminalTarget(spawned.copy(herdr = HerdrInfo(workspaceId = "w1", paneId = "  "))))

        val bridgedHerdr =
            spawned.copy(
                agentId = "m1:herdr:pane-9",
                spawnedByHost = false,
            )
        assertEquals(LiveTerminalTarget("m1", "pane-9", backend = "herdr"), resolveLiveTerminalTarget(bridgedHerdr))

        val bridgedRex =
            spawned.copy(
                agentId = "m1:rex:pane-9",
                spawnedByHost = false,
            )
        assertEquals(LiveTerminalTarget("m1", "pane-9", backend = "rex"), resolveLiveTerminalTarget(bridgedRex))

        val localPi =
            spawned.copy(
                agentId = "m1:sess-1",
                spawnedByHost = false,
            )
        assertNull(resolveLiveTerminalTarget(localPi))
    }
}
