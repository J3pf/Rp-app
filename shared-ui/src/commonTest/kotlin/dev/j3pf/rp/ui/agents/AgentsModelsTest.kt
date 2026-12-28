package dev.j3pf.rp.ui.agents

import dev.j3pf.rp.data.ports.AgentSeenRecord
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSubagentSummary
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.HerdrInfo
import dev.j3pf.rp.protocol.MachineSummary
import dev.j3pf.rp.protocol.ModelInfo
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptCategory
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.PromptOption
import dev.j3pf.rp.protocol.PromptTool
import dev.j3pf.rp.protocol.formatCompactTokens
import dev.j3pf.rp.protocol.parseHerdrTabMeta
import dev.j3pf.rp.ui.chat.SlashCommandCatalogs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentsModelsTest {
    private val machine =
        MachineSummary(
            machineId = "m-1",
            name = "Workstation",
            context = "work",
            color = "#1565C0",
            online = true,
        )

    private val agentPrompt =
        AgentSummary(
            agentId = "a-prompt",
            machineId = "m-1",
            machineName = "Workstation",
            machineContext = "work",
            machineColor = "#1565C0",
            sessionName = "feature/auth",
            cwd = "/home/dev/auth",
            gitBranch = "feat/jwt",
            online = true,
            openPromptCount = 2,
            status = "idle",
            launcher = "agy",
            lastSeenAt = 100L,
        )

    private val agentWorking =
        AgentSummary(
            agentId = "a-working",
            machineId = "m-1",
            machineName = "Workstation",
            machineContext = "work",
            machineColor = "#1565C0",
            sessionName = "refactor/db",
            cwd = "/home/dev/db",
            gitBranch = "refactor",
            online = true,
            openPromptCount = 0,
            status = "working",
            launcher = "pi",
            lastSeenAt = 200L,
        )

    private val agentOffline =
        AgentSummary(
            agentId = "a-offline",
            machineId = "m-1",
            machineName = "Workstation",
            machineContext = "work",
            machineColor = "#1565C0",
            sessionName = "docs/api",
            cwd = "/home/dev/docs",
            gitBranch = "main",
            online = false,
            openPromptCount = 0,
            status = "idle",
            launcher = "pi",
            lastSeenAt = 300L,
        )

    @Test
    fun agentsUiStateDefaults() {
        val defaultState = AgentsUiState()
        assertTrue(defaultState.machines.isEmpty())
        assertTrue(defaultState.allAgents.isEmpty())
        assertTrue(defaultState.groups.isEmpty())
        assertEquals("all", defaultState.selected)
        assertFalse(defaultState.isLoading)
        assertFalse(defaultState.canSpawn)
        assertFalse(defaultState.refreshing)
        assertEquals("list", defaultState.viewMode)
    }

    @Test
    fun sortAgentsWithinGroupPriority() {
        val sorted = sortAgentsWithinGroup(listOf(agentOffline, agentWorking, agentPrompt))
        assertEquals(3, sorted.size)
        assertEquals("a-prompt", sorted[0].agentId)
        assertEquals("a-working", sorted[1].agentId)
        assertEquals("a-offline", sorted[2].agentId)
    }

    @Test
    fun filterAgentGroupsByQuickFilter() {
        val group = MachineGroup(machine, listOf(agentPrompt, agentWorking, agentOffline))
        val groups = listOf(group)

        val active = filterAgentGroups(groups, SessionQuickFilter.ACTIVE, "")
        assertEquals(1, active.size)
        assertEquals(listOf("a-prompt", "a-working"), active[0].agents.map { it.agentId })

        val agy = filterAgentGroups(groups, SessionQuickFilter.AGY, "")
        assertEquals(1, agy.size)
        assertEquals(listOf("a-prompt"), agy[0].agents.map { it.agentId })

        val pi = filterAgentGroups(groups, SessionQuickFilter.PI, "")
        assertEquals(1, pi.size)
        assertEquals(listOf("a-working", "a-offline"), pi[0].agents.map { it.agentId })
    }

    @Test
    fun filterAgentGroupsSeparatesPiFromClaudeAndCodex() {
        val piAgent = agentWorking.copy(agentId = "a-pi", launcher = "pi")
        val gentleAgent = agentWorking.copy(agentId = "a-gentle", launcher = "gentle-shell")
        val claudeAgent = agentWorking.copy(agentId = "a-claude", launcher = "claude")
        val codexAgent = agentWorking.copy(agentId = "a-codex", launcher = "codex")
        val agyAgent = agentPrompt.copy(agentId = "a-agy", launcher = "agy")
        val groups = listOf(MachineGroup(machine, listOf(piAgent, gentleAgent, claudeAgent, codexAgent, agyAgent)))

        val pi = filterAgentGroups(groups, SessionQuickFilter.PI, "")
        assertEquals(listOf("a-pi", "a-gentle"), pi.single().agents.map { it.agentId })

        val claude = filterAgentGroups(groups, SessionQuickFilter.CLAUDE, "")
        assertEquals(listOf("a-claude"), claude.single().agents.map { it.agentId })

        val codex = filterAgentGroups(groups, SessionQuickFilter.CODEX, "")
        assertEquals(listOf("a-codex"), codex.single().agents.map { it.agentId })
    }

    @Test
    fun slashCommandCatalogPrefersExplicitLauncherOverModelProvider() {
        val piWithClaude =
            agentWorking.copy(
                launcher = "pi",
                model = ModelInfo(provider = "anthropic", id = "claude-sonnet-4-6"),
            )
        val gentleWithOpenAi =
            agentWorking.copy(
                launcher = "gentle-shell",
                model = ModelInfo(provider = "openai", id = "gpt-5.4-codex"),
            )
        val claudeCli =
            agentWorking.copy(
                launcher = "claude",
                model = ModelInfo(provider = "anthropic", id = "claude-opus-4-6"),
            )
        val codexCli =
            agentWorking.copy(
                launcher = "codex",
                model = ModelInfo(provider = "openai", id = "gpt-5.5"),
            )

        assertEquals(SlashCommandCatalogs.PI, SlashCommandCatalogs.resolve(piWithClaude))
        assertEquals(SlashCommandCatalogs.GENTLE_SHELL, SlashCommandCatalogs.resolve(gentleWithOpenAi))
        assertEquals(SlashCommandCatalogs.CLAUDE, SlashCommandCatalogs.resolve(claudeCli))
        assertEquals(SlashCommandCatalogs.CODEX, SlashCommandCatalogs.resolve(codexCli))
    }

    @Test
    fun filterAgentGroupsBySearchQuery() {
        val group = MachineGroup(machine, listOf(agentPrompt, agentWorking, agentOffline))
        val groups = listOf(group)

        val byBranch = filterAgentGroups(groups, SessionQuickFilter.ALL, "jwt")
        assertEquals(1, byBranch.size)
        assertEquals(listOf("a-prompt"), byBranch[0].agents.map { it.agentId })

        val byCwd = filterAgentGroups(groups, SessionQuickFilter.ALL, "docs")
        assertEquals(1, byCwd.size)
        assertEquals(listOf("a-offline"), byCwd[0].agents.map { it.agentId })

        val noMatch = filterAgentGroups(groups, SessionQuickFilter.ALL, "nonexistent")
        assertTrue(noMatch.isEmpty())
    }

    @Test
    fun sortAgentsWithinGroupPreservesExactHerdrVisualOrderWithoutJumping() {
        val ws1Idle =
            AgentSummary(
                agentId = "m1:herdr:ws1",
                machineId = "m-1",
                online = true,
                status = "idle",
                openPromptCount = 0,
                lastSeenAt = 100L,
                herdr = HerdrInfo(paneId = "w1:p1", tabId = "#0001|w1:t1", workspaceId = "w1"),
            )
        val ws2Working =
            AgentSummary(
                agentId = "m1:herdr:ws2",
                machineId = "m-1",
                online = true,
                status = "working",
                openPromptCount = 0,
                lastSeenAt = 50L,
                herdr = HerdrInfo(paneId = "w2:p1", tabId = "#0002|w2:t1", workspaceId = "w2"),
            )
        val ws3IdleRecent =
            AgentSummary(
                agentId = "m1:herdr:ws3",
                machineId = "m-1",
                online = true,
                status = "idle",
                openPromptCount = 0,
                lastSeenAt = 9_999L,
                herdr = HerdrInfo(paneId = "w3:p1", tabId = "#0003|w3:t1", workspaceId = "w3"),
            )

        val sorted = sortAgentsWithinGroup(listOf(ws3IdleRecent, ws1Idle, ws2Working))
        // En Herdr, se preserva el orden exacto de tabs (#0001, #0002, #0003) sin que agentes que trabajan salten
        assertEquals(listOf("m1:herdr:ws1", "m1:herdr:ws2", "m1:herdr:ws3"), sorted.map { it.agentId })
        assertEquals("w1:t1", cleanHerdrTabId(ws1Idle.herdr?.tabId))
    }

    @Test
    fun sortAgentsWithinGroupSurfacesUrgentPromptsInHerdrGroup() {
        val ws1Idle =
            AgentSummary(
                agentId = "m1:herdr:ws1",
                machineId = "m-1",
                online = true,
                status = "idle",
                openPromptCount = 0,
                herdr = HerdrInfo(paneId = "w1:p1", tabId = "#0001|w1:t1", workspaceId = "w1"),
            )
        val ws2Prompt =
            AgentSummary(
                agentId = "m1:herdr:ws2",
                machineId = "m-1",
                online = true,
                status = "waiting_input",
                openPromptCount = 1,
                herdr = HerdrInfo(paneId = "w2:p1", tabId = "#0002|w2:t1", workspaceId = "w2"),
            )

        val sorted = sortAgentsWithinGroup(listOf(ws1Idle, ws2Prompt))
        assertEquals(listOf("m1:herdr:ws2", "m1:herdr:ws1"), sorted.map { it.agentId })
    }

    @Test
    fun parseHerdrTabMetaAndFormatCompactTokens() {
        val meta = parseHerdrTabMeta("#0002~done@128000/256000|w2:t1")
        assertEquals(2, meta.orderIndex)
        assertTrue(meta.isDone)
        assertEquals(128_000, meta.contextTokens)
        assertEquals(256_000, meta.contextWindow)
        assertEquals(50, meta.contextPercent)
        assertEquals("w2:t1", meta.cleanTabId)

        assertEquals("950", formatCompactTokens(950))
        assertEquals("9.3k", formatCompactTokens(9_320))
        assertEquals("118k", formatCompactTokens(118_400))
        assertEquals("256k", formatCompactTokens(256_000))
        assertEquals("1.2M", formatCompactTokens(1_200_000))
    }

    @Test
    fun indexOpenPromptsByAgentPicksHighestUrgencyAndFormatsInlineBanner() {
        val question =
            Prompt(
                promptId = "p-q",
                agentId = "a-1",
                kind = "select",
                category = "question",
                title = "Choose target",
                openedAt = 10L,
            )
        val highDanger =
            Prompt(
                promptId = "p-hi",
                agentId = "a-1",
                kind = "confirm",
                category = "permission",
                title = "Allow pnpm db:migrate?",
                danger = "high",
                openedAt = 20L,
            )
        val blankTitle =
            Prompt(
                promptId = "p-blank",
                agentId = "a-2",
                kind = "input",
                title = "   ",
                message = "Enter API key",
                openedAt = 5L,
            )

        val indexed = indexOpenPromptsByAgent(listOf(question, highDanger, blankTitle))
        assertEquals("p-hi", indexed["a-1"]?.promptId)
        assertEquals("p-blank", indexed["a-2"]?.promptId)
        assertEquals("Allow pnpm db:migrate?", inlinePromptBannerText(highDanger, redacted = false))
        assertEquals("Requiere atención", inlinePromptBannerText(highDanger, redacted = true))
        assertEquals("Enter API key", inlinePromptBannerText(blankTitle, redacted = false))
    }

    @Test
    fun orderTriagePromptsSortsOldestFirstAndDeferCyclesToEnd() {
        val p1 = Prompt(promptId = "p1", agentId = "a1", title = "First", openedAt = 100L)
        val p2 = Prompt(promptId = "p2", agentId = "a2", title = "Second", openedAt = 200L)
        val p3 = Prompt(promptId = "p3", agentId = "a3", title = "Third", openedAt = 300L)

        // Oldest first initially
        val initial = orderTriagePrompts(listOf(p3, p1, p2), emptySet())
        assertEquals(listOf("p1", "p2", "p3"), initial.map { it.promptId })

        // Defer p1 -> p2 becomes head, p1 moves to end
        val d1 = deferPromptId(emptySet(), "p1")
        assertEquals(listOf("p2", "p3", "p1"), orderTriagePrompts(listOf(p3, p1, p2), d1).map { it.promptId })

        // Defer p2 -> p3 becomes head, then p1, then p2
        val d2 = deferPromptId(d1, "p2")
        assertEquals(listOf("p3", "p1", "p2"), orderTriagePrompts(listOf(p3, p1, p2), d2).map { it.promptId })

        // Auto-advance when head (p3) resolves -> p1 becomes head
        assertEquals(listOf("p1", "p2"), orderTriagePrompts(listOf(p1, p2), d2).map { it.promptId })
    }

    @Test
    fun computeDoneUnseenAndVisualPriorityFollowStrictHierarchy() {
        val doneUnseen =
            AgentSummary(
                agentId = "a-done",
                machineId = "m1",
                online = true,
                status = AgentStatus.DONE,
                lastSeq = 15L,
                lastDoneSeq = 15L,
            )
        val doneSeen =
            AgentSummary(
                agentId = "a-seen",
                machineId = "m1",
                online = true,
                status = AgentStatus.DONE,
                lastSeq = 10L,
                lastDoneSeq = 10L,
            )
        val legacyFallback =
            AgentSummary(
                agentId = "a-legacy",
                machineId = "m1",
                online = true,
                status = AgentStatus.DONE,
                lastDoneSeq = null,
            )
        val failed =
            AgentSummary(
                agentId = "a-err",
                machineId = "m1",
                online = true,
                status = AgentStatus.ERROR,
                lastError = "Compilation failed",
            )
        val seenMap =
            mapOf(
                "a-done" to AgentSeenRecord("r1", "a-done", lastSeenSeq = 10L, lastSeenDoneSeq = 10L, lastSeenAt = 1L),
                "a-seen" to AgentSeenRecord("r1", "a-seen", lastSeenSeq = 10L, lastSeenDoneSeq = 10L, lastSeenAt = 1L),
            )

        val unseenIds =
            computeDoneUnseenAgentIds(
                agents = listOf(doneUnseen, doneSeen, legacyFallback, failed, agentWorking, agentPrompt),
                seenByAgentId = seenMap,
                localFallbackDoneAgentIds = setOf("a-legacy"),
            )
        assertEquals(setOf("a-done", "a-legacy"), unseenIds)

        assertEquals(AgentVisualPriority.NEEDS_YOU, resolveAgentVisualPriority(agentPrompt, isDoneUnseen = true))
        assertEquals(AgentVisualPriority.FAILED, resolveAgentVisualPriority(failed, isDoneUnseen = true))
        assertEquals(AgentVisualPriority.WORKING, resolveAgentVisualPriority(agentWorking, isDoneUnseen = true))
        assertEquals(AgentVisualPriority.DONE_UNSEEN, resolveAgentVisualPriority(doneUnseen, isDoneUnseen = true))
        assertEquals(AgentVisualPriority.IDLE, resolveAgentVisualPriority(doneSeen, isDoneUnseen = false))

        // Failed agents extraction respects redaction and fallback
        val failedRedacted = failed.copy(agentId = "a-err-red", redacted = true, lastError = "secret")
        val failedFallback = failed.copy(agentId = "a-err-fb", lastError = null, lastMessagePreview = "Exit code 1")
        val extracted = extractFailedAgents(listOf(failed, failedRedacted, failedFallback, doneSeen))
        assertEquals(3, extracted.size)
        assertEquals("Compilation failed", extracted.first { it.agent.agentId == "a-err" }.errorText)
        assertEquals("Error en la sesión (contenido oculto)", extracted.first { it.agent.agentId == "a-err-red" }.errorText)
        assertEquals("Exit code 1", extracted.first { it.agent.agentId == "a-err-fb" }.errorText)
    }

    @Test
    fun selectCardSubagentChipsPrioritizesActiveAndCapsAtThreeWithOverflow() {
        val subs =
            listOf(
                AgentSubagentSummary(taskId = "t1", agent = "done-1", status = "done", startedAt = 10L),
                AgentSubagentSummary(taskId = "t2", agent = "runner", status = "running", label = "Tests", startedAt = 30L),
                AgentSubagentSummary(taskId = "t3", agent = "waiter", status = "waiting", startedAt = 25L),
                AgentSubagentSummary(taskId = "t4", agent = "failed", status = "error", startedAt = 20L),
                AgentSubagentSummary(taskId = "t5", agent = "done-2", status = "done", startedAt = 15L),
            )
        val (visible, overflow) = selectCardSubagentChips(subs, maxVisible = 3)
        assertEquals(listOf("runner", "waiter", "failed"), visible.map { it.agent })
        assertEquals(2, overflow)
    }

    @Test
    fun triageActionKindRoutesEditableBashAndAgyRunCommandToOpenOnly() {
        val base =
            Prompt(
                promptId = "p-edit",
                agentId = "m1:a1",
                kind = PromptKind.SELECT,
                category = PromptCategory.PERMISSION,
                title = "Run command",
                allowFreeText = true,
                options = listOf(PromptOption("allow", "Allow")),
            )
        val bashEditable = base.copy(tool = PromptTool(name = "bash"))
        val agyRunEditable = base.copy(tool = PromptTool(name = "run_command"))
        val nonEditableRun = agyRunEditable.copy(allowFreeText = false)

        assertEquals(TriagePromptActionKind.OPEN_ONLY, resolveTriagePromptActionKind(bashEditable))
        assertEquals(TriagePromptActionKind.OPEN_ONLY, resolveTriagePromptActionKind(agyRunEditable))
        assertEquals(TriagePromptActionKind.PERMISSION, resolveTriagePromptActionKind(nonEditableRun))
    }
}
