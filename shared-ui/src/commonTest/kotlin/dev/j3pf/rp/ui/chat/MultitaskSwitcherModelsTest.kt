package dev.j3pf.rp.ui.chat

import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MultitaskSwitcherModelsTest {
    private fun sampleAgent(
        id: String,
        machineId: String = "m1",
        machineName: String = "Studio",
        cwd: String? = "/code/storefront",
        status: String = AgentStatus.IDLE,
        online: Boolean = true,
        openPrompts: Int = 0,
        lastSeenAt: Long = 100L,
    ) = AgentSummary(
        agentId = id,
        machineId = machineId,
        machineName = machineName,
        cwd = cwd,
        status = status,
        online = online,
        openPromptCount = openPrompts,
        lastSeenAt = lastSeenAt,
    )

    @Test
    fun statusPriorityModeSortsUrgentFirstAndChunksByFour() {
        val agents =
            listOf(
                sampleAgent("a-offline", online = false, lastSeenAt = 950L),
                sampleAgent("a-idle", status = AgentStatus.IDLE, lastSeenAt = 800L),
                sampleAgent("a-done-seen", status = AgentStatus.DONE, lastSeenAt = 750L),
                sampleAgent("a-done-unseen", status = AgentStatus.DONE, lastSeenAt = 700L),
                sampleAgent("a-work", status = AgentStatus.WORKING, lastSeenAt = 600L),
                sampleAgent("a-error", status = AgentStatus.ERROR, lastSeenAt = 550L),
                sampleAgent("a-wait", status = AgentStatus.WAITING_INPUT, openPrompts = 1, lastSeenAt = 500L),
            )

        val pages =
            buildMultitaskPages(
                agents = agents,
                selectedMachineId = null,
                mode = MultitaskGroupingMode.STATUS,
                doneUnseenAgentIds = setOf("a-done-unseen"),
            )
        assertEquals(2, pages.size)
        assertEquals(listOf("a-wait", "a-error", "a-work", "a-done-unseen"), pages[0].agents.map { it.agentId })
        assertEquals(listOf("a-idle", "a-done-seen", "a-offline"), pages[1].agents.map { it.agentId })
        assertEquals("Prioridad de estado · 1/2", pages[0].title)
        assertEquals("Prioridad de estado · 2/2", pages[1].title)

        // Verify exact 6-tier rank contract: NeedsYou(5) > Error(4) > Working/Compacting(3) > DoneUnseen(2) > Idle/SeenDone(1) > Offline(0)
        assertEquals(5, multitaskUrgencyRank(sampleAgent("w", status = AgentStatus.WAITING_INPUT)))
        assertEquals(5, multitaskUrgencyRank(sampleAgent("p", status = AgentStatus.IDLE, openPrompts = 1)))
        assertEquals(4, multitaskUrgencyRank(sampleAgent("e", status = AgentStatus.ERROR)))
        assertEquals(3, multitaskUrgencyRank(sampleAgent("wk", status = AgentStatus.WORKING)))
        assertEquals(3, multitaskUrgencyRank(sampleAgent("cp", status = AgentStatus.COMPACTING)))
        assertEquals(2, multitaskUrgencyRank(sampleAgent("du", status = AgentStatus.DONE), isDoneUnseen = true))
        assertEquals(1, multitaskUrgencyRank(sampleAgent("ds", status = AgentStatus.DONE), isDoneUnseen = false))
        assertEquals(1, multitaskUrgencyRank(sampleAgent("id", status = AgentStatus.IDLE), isDoneUnseen = false))
        assertEquals(0, multitaskUrgencyRank(sampleAgent("off", online = false, status = AgentStatus.ERROR)))
    }

    @Test
    fun folderModeGroupsByBasenameAndOrdersGroupsByUrgency() {
        val agents =
            listOf(
                sampleAgent("a-docs", cwd = "/code/docs", status = AgentStatus.IDLE, lastSeenAt = 900L),
                sampleAgent("a-api-1", cwd = "/code/api", status = AgentStatus.WORKING, lastSeenAt = 400L),
                sampleAgent("a-api-2", cwd = "/code/api/", status = AgentStatus.DONE, lastSeenAt = 300L),
                sampleAgent("a-web", cwd = "C:\\work\\storefront", status = AgentStatus.WAITING_INPUT, openPrompts = 1, lastSeenAt = 200L),
            )

        val pages = buildMultitaskPages(agents, selectedMachineId = null, mode = MultitaskGroupingMode.FOLDER)
        assertEquals(listOf("storefront", "api", "docs"), pages.map { it.title })
        assertEquals(listOf("a-api-1", "a-api-2"), pages[1].agents.map { it.agentId })
    }

    @Test
    fun machineFilterAndOptionsWorkForSingleAndMultiHost() {
        val singleHost = listOf(sampleAgent("a1", machineId = "m1", machineName = "Studio"))
        val singleOpts = buildMultitaskMachineOptions(singleHost)
        assertEquals(1, singleOpts.size)
        assertEquals("m1", singleOpts[0].machineId)

        val multiHost =
            listOf(
                sampleAgent("a1", machineId = "m1", machineName = "Studio"),
                sampleAgent("a2", machineId = "m2", machineName = "Laptop"),
            )
        val multiOpts = buildMultitaskMachineOptions(multiHost)
        assertEquals(3, multiOpts.size)
        assertEquals(null, multiOpts[0].machineId)
        assertEquals("Todas", multiOpts[0].label)

        val filtered = buildMultitaskPages(multiHost, selectedMachineId = "m2", mode = MultitaskGroupingMode.STATUS)
        assertEquals(1, filtered.size)
        assertEquals(listOf("a2"), filtered[0].agents.map { it.agentId })
        assertTrue(MultitaskGroupingMode.fromId("unknown") == MultitaskGroupingMode.STATUS)
        assertEquals(MultitaskGroupingMode.FOLDER, MultitaskGroupingMode.STATUS.toggled())
    }

    @Test
    fun reconcileSelectedMachineIdPreservesSelectionAcrossAgentCountChanges() {
        val initial =
            buildMultitaskMachineOptions(
                listOf(
                    sampleAgent("a1", machineId = "m1", machineName = "Studio"),
                    sampleAgent("a2", machineId = "m2", machineName = "Laptop"),
                ),
            )
        val afterSpawn =
            buildMultitaskMachineOptions(
                listOf(
                    sampleAgent("a1", machineId = "m1", machineName = "Studio"),
                    sampleAgent("a3", machineId = "m1", machineName = "Studio"),
                    sampleAgent("a2", machineId = "m2", machineName = "Laptop"),
                ),
            )
        assertEquals("m2", reconcileSelectedMachineId("m2", initial))
        assertEquals("m2", reconcileSelectedMachineId("m2", afterSpawn))
        assertEquals(null, reconcileSelectedMachineId(null, afterSpawn))

        // Only resets when the selected machine disappears
        val withoutM2 =
            buildMultitaskMachineOptions(
                listOf(
                    sampleAgent("a1", machineId = "m1", machineName = "Studio"),
                    sampleAgent("a4", machineId = "m3", machineName = "Workstation"),
                ),
            )
        assertEquals(null, reconcileSelectedMachineId("m2", withoutM2))

        // Collapsing to a single remaining host auto-selects it
        val onlyM1 = buildMultitaskMachineOptions(listOf(sampleAgent("a1", machineId = "m1", machineName = "Studio")))
        assertEquals("m1", reconcileSelectedMachineId("m2", onlyM1))
    }

    @Test
    fun doneUnseenIdleAgentsRankAheadOfPlainIdleInStatusAndFolderModes() {
        val agents =
            listOf(
                sampleAgent("a-idle-new", cwd = "/code/alpha", status = AgentStatus.IDLE, lastSeenAt = 900L),
                sampleAgent("a-done-unseen", cwd = "/code/zeta", status = AgentStatus.IDLE, lastSeenAt = 300L),
                sampleAgent("a-work", cwd = "/code/mid", status = AgentStatus.WORKING, lastSeenAt = 200L),
            )
        val statusPages =
            buildMultitaskPages(
                agents = agents,
                selectedMachineId = null,
                mode = MultitaskGroupingMode.STATUS,
                doneUnseenAgentIds = setOf("a-done-unseen"),
            )
        assertEquals(listOf("a-work", "a-done-unseen", "a-idle-new"), statusPages[0].agents.map { it.agentId })

        val folderPages =
            buildMultitaskPages(
                agents = agents,
                selectedMachineId = null,
                mode = MultitaskGroupingMode.FOLDER,
                doneUnseenAgentIds = setOf("a-done-unseen"),
            )
        assertEquals(listOf("mid", "zeta", "alpha"), folderPages.map { it.title })
    }
}
