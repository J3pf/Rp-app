package dev.j3pf.rp.ui.agents

import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import kotlin.test.Test
import kotlin.test.assertEquals

class ProjectGroupsTest {
    @Test
    fun `resolveProjectGroupName folds managed worktree paths under parent repo`() {
        assertEquals("RemotePi", resolveProjectGroupName("/home/dev/RemotePi"))
        assertEquals("RemotePi", resolveProjectGroupName("/home/dev/RemotePi/.rp-worktrees/feat-auth"))
        assertEquals("Rp-app", resolveProjectGroupName("C:\\src\\Rp-app\\"))
        assertEquals("Sin proyecto", resolveProjectGroupName("   "))
    }

    @Test
    fun `groupAgentsByProject aggregates status counts and prioritizes needs-you then working`() {
        val agents =
            listOf(
                AgentSummary(
                    agentId = "a1",
                    machineId = "m1",
                    cwd = "/work/alpha",
                    online = true,
                    status = AgentStatus.IDLE,
                ),
                AgentSummary(
                    agentId = "a2",
                    machineId = "m1",
                    cwd = "/work/beta",
                    online = true,
                    status = AgentStatus.WORKING,
                ),
                AgentSummary(
                    agentId = "a3",
                    machineId = "m1",
                    cwd = "/work/beta/.rp-worktrees/fix-1",
                    online = true,
                    status = AgentStatus.WAITING_INPUT,
                    openPromptCount = 1,
                ),
                AgentSummary(
                    agentId = "a4",
                    machineId = "m1",
                    cwd = "/work/gamma",
                    online = true,
                    status = AgentStatus.WORKING,
                ),
            )

        val groups = groupAgentsByProject(agents)
        assertEquals(listOf("beta", "gamma", "alpha"), groups.map { it.name })

        val beta = groups.first()
        assertEquals(2, beta.agents.size)
        assertEquals(1, beta.needsYouCount)
        assertEquals(1, beta.workingCount)
        assertEquals(2, beta.onlineCount)
    }
}
