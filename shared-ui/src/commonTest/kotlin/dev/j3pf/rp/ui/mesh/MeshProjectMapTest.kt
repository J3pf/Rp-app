package dev.j3pf.rp.ui.mesh

import dev.j3pf.rp.protocol.MeshEdge
import dev.j3pf.rp.protocol.MeshGroup
import dev.j3pf.rp.protocol.MeshNode
import dev.j3pf.rp.protocol.MeshSnapshot
import dev.j3pf.rp.protocol.MeshSubagent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MeshProjectMapTest {
    private fun soloNode(
        id: String,
        name: String,
        cwd: String? = null,
        status: String = "idle",
        online: Boolean = true,
        gitBranch: String? = "main",
        openPrompts: Int = 0,
        subagents: List<MeshSubagent> = emptyList(),
    ): MeshNode =
        MeshNode(
            agentId = id,
            machineId = "m1",
            machineName = "LUCHO TORRE",
            name = name,
            cwd = cwd,
            gitBranch = gitBranch,
            status = status,
            online = online,
            role = "solo",
            openPromptCount = openPrompts,
            subagents = subagents,
        )

    @Test
    fun `isSoloProjectsMode activates only for multiple independent solo sessions`() {
        val n1 = soloNode("a1", "RemotePi · Fix", "/work/RemotePi")
        val n2 = soloNode("a2", "RemotePi · UI", "/work/RemotePi")

        assertTrue(isSoloProjectsMode(MeshSnapshot(nodes = listOf(n1, n2)), listOf(n1, n2)))
        assertFalse(isSoloProjectsMode(MeshSnapshot(nodes = listOf(n1)), listOf(n1)))
        assertFalse(isSoloProjectsMode(MeshSnapshot(nodes = emptyList()), emptyList()))

        val withGroup =
            MeshSnapshot(
                groups = listOf(MeshGroup(groupId = "g1", label = "Team", memberAgentIds = listOf("a1", "a2"))),
                nodes = listOf(n1, n2),
            )
        assertFalse(isSoloProjectsMode(withGroup, listOf(n1, n2)))

        val withEdge =
            MeshSnapshot(
                nodes = listOf(n1, n2),
                edges = listOf(MeshEdge(edgeId = "e1", a = "a1", b = "a2", count = 1)),
            )
        assertFalse(isSoloProjectsMode(withEdge, listOf(n1, n2)))

        val orch = n1.copy(role = "orchestrator")
        assertFalse(isSoloProjectsMode(MeshSnapshot(nodes = listOf(orch, n2)), listOf(orch, n2)))
    }

    @Test
    fun `groupMeshNodesByProject groups by cwd or dot-prefix and sorts active projects first`() {
        val idleOld = soloNode("a1", "YTHACKS PRO · Miniaturas", cwd = "/work/YTHACKS PRO", status = "idle")
        val working = soloNode("a2", "RemotePi · Dark Precision", cwd = "/work/RemotePi", status = "working")
        val waiting = soloNode("a3", "RemotePi · Pending", cwd = "/work/RemotePi", status = "waiting_input", openPrompts = 1)
        val noCwdDot = soloNode("a4", "contabo-server · Logistics", cwd = null, status = "done")
        val ungrouped = soloNode("a5", "Random chat", cwd = null, status = "idle")

        val clusters = groupMeshNodesByProject(listOf(idleOld, working, waiting, noCwdDot, ungrouped))
        assertEquals(listOf("RemotePi", "contabo-server", "YTHACKS PRO", "Sin proyecto"), clusters.map { it.projectName })

        val remotePi = clusters.first()
        assertEquals(2, remotePi.activeCount)
        assertEquals(listOf("a3", "a2"), remotePi.nodes.map { it.agentId })
    }

    @Test
    fun `formatProjectTileTitle strips redundant project prefix`() {
        val node = soloNode("a1", "YTHACKS PRO · Mira el comparar miniaturas", cwd = "/work/YTHACKS PRO")
        assertEquals("Mira el comparar miniaturas", formatProjectTileTitle(node, "YTHACKS PRO", listOf(node)))
    }

    @Test
    fun `groupMeshNodesByProject respects status and subagent filters`() {
        val sub = MeshSubagent(taskId = "t1", agent = "research", label = "Explorer", status = "running")
        val n1 = soloNode("a1", "RemotePi · Active", "/work/RemotePi", status = "working", subagents = listOf(sub))
        val n2 = soloNode("a2", "RemotePi · Idle", "/work/RemotePi", status = "idle")

        val activeCluster = groupMeshNodesByProject(listOf(n1, n2), ProjectMapFilter.ACTIVE).single()
        assertEquals(1, activeCluster.nodes.size)
        assertEquals("a1", activeCluster.nodes.single().agentId)

        val subsCluster = groupMeshNodesByProject(listOf(n1, n2), ProjectMapFilter.WITH_SUBAGENTS).single()
        assertEquals(1, subsCluster.nodes.size)
        assertEquals("a1", subsCluster.nodes.single().agentId)
    }
}
