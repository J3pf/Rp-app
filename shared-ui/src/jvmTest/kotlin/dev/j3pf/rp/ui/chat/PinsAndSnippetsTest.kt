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

        val sorted =
            sortAgentsWithinGroup(
                listOf(working, idlePinned, offlinePinned),
                pinnedAgentIds = setOf("m1:pinned", "m1:offline-pinned"),
            )
        assertEquals(listOf("m1:pinned", "m1:working", "m1:offline-pinned"), sorted.map { it.agentId })

        val switcherSorted =
            sortAgentsForMultitask(
                listOf(offlinePinned, working, idlePinned),
                pinnedAgentIds = setOf("m1:pinned", "m1:offline-pinned"),
            )
        assertEquals(listOf("m1:pinned", "m1:working", "m1:offline-pinned"), switcherSorted.map { it.agentId })

        val waiting =
            AgentSummary(
                agentId = "m1:waiting",
                machineId = "m1",
                status = AgentStatus.WAITING_INPUT,
                online = true,
                lastSeenAt = 150L,
            )
        val statusPages =
            buildMultitaskPages(
                agents = listOf(offlinePinned, working, waiting, idlePinned),
                selectedMachineId = null,
                mode = MultitaskGroupingMode.STATUS,
                pinnedAgentIds = setOf("m1:pinned", "m1:offline-pinned"),
            )
        assertEquals(
            listOf("m1:pinned", "m1:waiting", "m1:working", "m1:offline-pinned"),
            statusPages.first().agents.map { it.agentId },
        )

        val folderPages =
            buildMultitaskPages(
                agents =
                    listOf(
                        offlinePinned.copy(cwd = "/work/aaa-offline"),
                        working.copy(cwd = "/work/alpha"),
                        waiting.copy(cwd = "/work/beta"),
                        idlePinned.copy(cwd = "/work/zeta"),
                    ),
                selectedMachineId = null,
                mode = MultitaskGroupingMode.FOLDER,
                pinnedAgentIds = setOf("m1:pinned", "m1:offline-pinned"),
            )
        assertEquals(
            listOf("m1:pinned", "m1:waiting", "m1:working", "m1:offline-pinned"),
            folderPages.map { it.agents.first().agentId },
        )

        // Even when an offline pinned agent shares a folder with an online idle agent,
        // it must never boost that folder ahead of an online working/waiting folder.
        val mixedFolderPages =
            buildMultitaskPages(
                agents =
                    listOf(
                        offlinePinned.copy(cwd = "/work/mixed"),
                        AgentSummary(
                            agentId = "m1:mixed-idle",
                            machineId = "m1",
                            cwd = "/work/mixed",
                            status = AgentStatus.IDLE,
                            online = true,
                            lastSeenAt = 50L,
                        ),
                        working.copy(cwd = "/work/active"),
                    ),
                selectedMachineId = null,
                mode = MultitaskGroupingMode.FOLDER,
                pinnedAgentIds = setOf("m1:offline-pinned"),
            )
        assertEquals(listOf("active", "mixed"), mixedFolderPages.map { it.title })
        assertEquals(listOf("m1:mixed-idle", "m1:offline-pinned"), mixedFolderPages.last().agents.map { it.agentId })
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
