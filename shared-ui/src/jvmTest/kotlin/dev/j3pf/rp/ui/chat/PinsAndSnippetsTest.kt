package dev.j3pf.rp.ui.chat

import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.ui.agents.sortAgentsWithinGroup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PinsAndSnippetsTest {
    @Test
    fun pinnedAgentsSortFirstWithinOnlineAgents() {
        val working =
            AgentSummary(
                agentId = "m1:working",
                machineId = "m1",
                status = AgentStatus.WORKING,
                online = true,
                lastSeenAt = 200L,
            )
        val idlePinned =
            AgentSummary(
                agentId = "m1:pinned",
                machineId = "m1",
                status = AgentStatus.IDLE,
                online = true,
                lastSeenAt = 100L,
            )
        val offlinePinned =
            AgentSummary(
                agentId = "m1:offline-pinned",
                machineId = "m1",
                status = AgentStatus.IDLE,
                online = false,
                lastSeenAt = 300L,
            )

        val sorted = sortAgentsWithinGroup(listOf(working, idlePinned, offlinePinned), pinnedAgentIds = setOf("m1:pinned", "m1:offline-pinned"))
        assertEquals(listOf("m1:pinned", "m1:working", "m1:offline-pinned"), sorted.map { it.agentId })

        val switcherSorted = sortAgentsForMultitask(listOf(working, idlePinned), pinnedAgentIds = setOf("m1:pinned"))
        assertEquals(listOf("m1:pinned", "m1:working"), switcherSorted.map { it.agentId })

        val statusPages =
            buildMultitaskPages(
                agents = listOf(working, idlePinned),
                selectedMachineId = null,
                mode = MultitaskGroupingMode.STATUS,
                pinnedAgentIds = setOf("m1:pinned"),
            )
        assertEquals(listOf("m1:pinned", "m1:working"), statusPages.first().agents.map { it.agentId })

        val folderPages =
            buildMultitaskPages(
                agents = listOf(working.copy(cwd = "/work/alpha"), idlePinned.copy(cwd = "/work/zeta")),
                selectedMachineId = null,
                mode = MultitaskGroupingMode.FOLDER,
                pinnedAgentIds = setOf("m1:pinned"),
            )
        assertEquals("m1:pinned", folderPages.first().agents.first().agentId)
    }

    @Test
    fun promptSnippetHelpersDeduplicateTrimAndCap() {
        val initial = listOf("Run tests", "Review diff")
        val added = addPromptSnippet(initial, "  Check logs  ")
        assertEquals(listOf("Check logs", "Run tests", "Review diff"), added)

        val deduped = addPromptSnippet(added, "Run tests")
        assertEquals(listOf("Run tests", "Check logs", "Review diff"), deduped)

        val removed = removePromptSnippet(deduped, 1)
        assertEquals(listOf("Run tests", "Review diff"), removed)

        val items = resolveComposerPlusItems(canQuickTerm = false, hasQuickShortcuts = false, hasPromptSnippets = true)
        assertTrue(ComposerPlusActionId.PROMPT_SNIPPETS in items)
    }
}
