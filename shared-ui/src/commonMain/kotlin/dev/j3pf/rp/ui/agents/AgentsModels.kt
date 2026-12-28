package dev.j3pf.rp.ui.agents

import dev.j3pf.rp.data.ports.AgentSeenRecord
import dev.j3pf.rp.data.repo.AppSettings
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSubagentSummary
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.MachineSummary
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.parseHerdrTabMeta

enum class SessionQuickFilter(
    val label: String,
) {
    ALL("Todas"),
    ACTIVE("En línea"),
    WORKING("En ejecución"),
    WAITING("Pendientes"),
    AGY("✦ agy"),
    PI("π pi"),
    CLAUDE("✳ claude"),
    CODEX("⌘ codex"),
}

private val EXTERNAL_AGENT_LAUNCHERS =
    setOf("agy", "antigravity", "claude", "claude-code", "codex", "opencode", "gemini", "copilot")

fun AgentSummary.isNativePiSession(): Boolean {
    val l = launcher?.lowercase()?.trim().orEmpty()
    return l !in EXTERNAL_AGENT_LAUNCHERS
}

fun AgentSummary.isClaudeSession(): Boolean {
    val l = launcher?.lowercase()?.trim().orEmpty()
    return l == "claude" || l == "claude-code"
}

fun AgentSummary.isCodexSession(): Boolean = launcher?.lowercase()?.trim() == "codex"

data class MachineGroup(
    val machine: MachineSummary,
    val agents: List<AgentSummary>,
)

fun herdrOrderOf(agent: AgentSummary): Int? = parseHerdrTabMeta(agent.herdr?.tabId).orderIndex

fun cleanHerdrTabId(rawTabId: String?): String? = parseHerdrTabMeta(rawTabId).cleanTabId

enum class AgentVisualPriority {
    NEEDS_YOU,
    FAILED,
    WORKING,
    DONE_UNSEEN,
    IDLE,
}

data class FailedAgentTriageItem(
    val agent: AgentSummary,
    val errorText: String,
)

fun resolveAgentVisualPriority(
    agent: AgentSummary,
    isDoneUnseen: Boolean,
): AgentVisualPriority =
    when {
        !agent.online -> AgentVisualPriority.IDLE
        agent.openPromptCount > 0 || agent.status == AgentStatus.WAITING_INPUT -> AgentVisualPriority.NEEDS_YOU
        agent.status == AgentStatus.ERROR -> AgentVisualPriority.FAILED
        agent.status == AgentStatus.WORKING || agent.status == AgentStatus.COMPACTING -> AgentVisualPriority.WORKING
        isDoneUnseen -> AgentVisualPriority.DONE_UNSEEN
        else -> AgentVisualPriority.IDLE
    }

/**
 * Computes which agents have an unread completed turn (`DoneUnseen`):
 * - Uses relay-emitted `lastDoneSeq > seen.lastSeenDoneSeq` when `status in {DONE, IDLE}`.
 * - Falls back to [localFallbackDoneAgentIds] when connected to an older relay that omits `lastDoneSeq`.
 */
fun computeDoneUnseenAgentIds(
    agents: List<AgentSummary>,
    seenByAgentId: Map<String, AgentSeenRecord>,
    localFallbackDoneAgentIds: Set<String> = emptySet(),
): Set<String> {
    if (agents.isEmpty()) return emptySet()
    val result = LinkedHashSet<String>()
    for (agent in agents) {
        if (!agent.online) continue
        if (agent.openPromptCount > 0 || agent.status == AgentStatus.WAITING_INPUT) continue
        if (agent.status != AgentStatus.DONE && agent.status != AgentStatus.IDLE) continue
        val doneSeq = agent.lastDoneSeq
        val isUnseen =
            if (doneSeq != null && doneSeq > 0L) {
                val seenDoneSeq = seenByAgentId[agent.agentId]?.lastSeenDoneSeq ?: 0L
                doneSeq > seenDoneSeq
            } else {
                agent.agentId in localFallbackDoneAgentIds
            }
        if (isUnseen) {
            result.add(agent.agentId)
        }
    }
    return result
}

/**
 * Orders open prompts for the Home Triage ("Te necesitan") queue:
 * - Non-deferred prompts come first, sorted oldest-first (`openedAt`, then `promptId`).
 * - Deferred prompts move to the end in the order they were deferred.
 */
fun orderTriagePrompts(
    prompts: List<Prompt>,
    deferredPromptIds: Set<String>,
): List<Prompt> {
    if (prompts.isEmpty()) return emptyList()
    val deferredOrder = deferredPromptIds.withIndex().associate { it.value to it.index }
    val (deferred, active) = prompts.partition { it.promptId in deferredOrder }
    val sortedActive =
        active.sortedWith(
            compareBy<Prompt> { it.openedAt ?: Long.MAX_VALUE }
                .thenBy { it.promptId },
        )
    val sortedDeferred =
        deferred.sortedWith(
            compareBy<Prompt> { deferredOrder[it.promptId] ?: Int.MAX_VALUE }
                .thenBy { it.openedAt ?: Long.MAX_VALUE }
                .thenBy { it.promptId },
        )
    return sortedActive + sortedDeferred
}

/** Moves [promptId] to the very end of the deferred set while preserving prior defer order. */
fun deferPromptId(
    deferred: Set<String>,
    promptId: String,
): Set<String> {
    val next = LinkedHashSet<String>(deferred.size + 1)
    deferred.forEach { if (it != promptId) next.add(it) }
    next.add(promptId)
    return next
}

/** Extracts agents currently in `ERROR` state with safe fallback error text (respecting redaction). */
fun extractFailedAgents(agents: List<AgentSummary>): List<FailedAgentTriageItem> =
    agents
        .filter { it.status == AgentStatus.ERROR }
        .sortedWith(
            compareByDescending<AgentSummary> { it.online }
                .thenByDescending { it.lastSeenAt ?: Long.MIN_VALUE }
                .thenBy { it.agentId },
        ).map { agent ->
            val text =
                if (agent.redacted) {
                    "Error en la sesión (contenido oculto)"
                } else {
                    agent.lastError?.trim()?.takeIf { it.isNotEmpty() }
                        ?: agent.lastMessagePreview?.trim()?.takeIf { it.isNotEmpty() }
                        ?: "Error en el agente"
                }
            FailedAgentTriageItem(agent = agent, errorText = text)
        }

/**
 * Selects up to [maxVisible] subagent mini-chips for `AgentCard`, prioritizing active, waiting,
 * and failed subagents ahead of completed ones, plus the overflow count (`+N`).
 */
fun selectCardSubagentChips(
    subagents: List<AgentSubagentSummary>,
    maxVisible: Int = 3,
): Pair<List<AgentSubagentSummary>, Int> {
    if (subagents.isEmpty()) return emptyList<AgentSubagentSummary>() to 0
    val prioritized =
        subagents.sortedWith(
            compareBy<AgentSubagentSummary> { sub ->
                when (sub.status.lowercase()) {
                    "running" -> 0
                    "waiting", "waiting_input" -> 1
                    "error", "failed" -> 2
                    "stopped", "interrupted" -> 3
                    else -> 4
                }
            }.thenByDescending { it.startedAt ?: 0L },
        )
    val visible = prioritized.take(maxVisible)
    val overflow = (prioritized.size - visible.size).coerceAtLeast(0)
    return visible to overflow
}

private fun attentionPriorityOf(
    agent: AgentSummary,
    isDoneUnseen: Boolean,
): Int =
    when {
        agent.openPromptCount > 0 || agent.status == AgentStatus.WAITING_INPUT -> 4
        agent.status == AgentStatus.ERROR -> 3
        agent.status == AgentStatus.WORKING || agent.status == AgentStatus.COMPACTING -> 2
        isDoneUnseen -> 1
        else -> 0
    }

/**
 * Ordena agentes dentro de una máquina:
 * 1. Agentes en línea antes que desconectados.
 * 2. Si los agentes provienen de Herdr (`herdrOrderOf != null`):
 *    - Preguntas/atención urgente (`openPromptCount > 0` o `waiting_input`) arriba para no bloquear al usuario.
 *    - En el resto, preserva de forma estricta y estable el **orden visual exacto de Herdr** (`#NNNN|tabId`),
 *      sin que las tarjetas se desorganicen ni salten por cambios de estado o `lastSeenAt`.
 * 3. Si el usuario NO usa Herdr (ej. Pi standalone, tmux):
 *    - Prioridad de atención: `NeedsYou > Failed > Working > DoneUnseen > Idle`.
 *    - Desempate por `lastSeenAt` más reciente.
 */
fun sortAgentsWithinGroup(
    agents: List<AgentSummary>,
    pinnedAgentIds: Set<String> = emptySet(),
    doneUnseenAgentIds: Set<String> = emptySet(),
): List<AgentSummary> =
    agents.sortedWith { a, b ->
        val onlineCmp = b.online.compareTo(a.online)
        if (onlineCmp != 0) return@sortedWith onlineCmp

        val pinA = if (a.agentId in pinnedAgentIds) 1 else 0
        val pinB = if (b.agentId in pinnedAgentIds) 1 else 0
        val pinCmp = pinB.compareTo(pinA)
        if (pinCmp != 0) return@sortedWith pinCmp

        val orderA = herdrOrderOf(a)
        val orderB = herdrOrderOf(b)
        if (orderA != null && orderB != null) {
            val promptA = if (a.openPromptCount > 0 || a.status == "waiting_input") 1 else 0
            val promptB = if (b.openPromptCount > 0 || b.status == "waiting_input") 1 else 0
            val promptCmp = promptB.compareTo(promptA)
            if (promptCmp != 0) return@sortedWith promptCmp

            val orderCmp = orderA.compareTo(orderB)
            if (orderCmp != 0) orderCmp else a.agentId.compareTo(b.agentId)
        } else if (orderA != null) {
            -1
        } else if (orderB != null) {
            1
        } else {
            val attentionCmp =
                attentionPriorityOf(b, b.agentId in doneUnseenAgentIds)
                    .compareTo(attentionPriorityOf(a, a.agentId in doneUnseenAgentIds))
            if (attentionCmp != 0) return@sortedWith attentionCmp

            val seenCmp = (b.lastSeenAt ?: 0L).compareTo(a.lastSeenAt ?: 0L)
            if (seenCmp != 0) seenCmp else a.agentId.compareTo(b.agentId)
        }
    }

data class AgentsUiState(
    val machines: List<MachineSummary> = emptyList(),
    val allAgents: List<AgentSummary> = emptyList(),
    val groups: List<MachineGroup> = emptyList(),
    val selected: String = AppSettings.ALL,
    val isLoading: Boolean = false,
    /** Alguna PC visible tiene `rp-host` conectado → se puede crear agentes. */
    val canSpawn: Boolean = false,
    val refreshing: Boolean = false,
    /** Visible open prompts ordered oldest-first (with deferred prompts moved to end), sourced strictly from client-side E2E-unsealed prompts. */
    val openPrompts: List<Prompt> = emptyList(),
    val openPromptsByAgent: Map<String, Prompt> = emptyMap(),
    val deferredPromptIds: Set<String> = emptySet(),
    val failedAgents: List<FailedAgentTriageItem> = emptyList(),
    val doneUnseenAgentIds: Set<String> = emptySet(),
    val viewMode: String = AppSettings.AGENTS_VIEW_LIST,
    val groupByProject: Boolean = false,
    val pinnedAgentIds: Set<String> = emptySet(),
)

private fun promptUrgencyRank(p: Prompt): Int =
    when {
        p.danger.equals("high", ignoreCase = true) -> 3
        p.category.equals("permission", ignoreCase = true) -> 2
        else -> 1
    }

/** Picks the highest-urgency open prompt per agentId (high danger > permission > earliest createdAt). */
fun indexOpenPromptsByAgent(prompts: List<Prompt>): Map<String, Prompt> {
    if (prompts.isEmpty()) return emptyMap()
    return prompts
        .groupBy { it.agentId }
        .mapValues { (_, list) ->
            list.minWith(
                compareByDescending<Prompt> { promptUrgencyRank(it) }
                    .thenBy { it.openedAt ?: Long.MAX_VALUE }
                    .thenBy { it.promptId },
            )
        }
}

fun inlinePromptBannerText(
    prompt: Prompt,
    redacted: Boolean = false,
): String {
    if (redacted) return "Requiere atención"
    val primary = prompt.title.trim()
    if (primary.isNotEmpty()) return primary
    val fallback = prompt.message?.trim().orEmpty()
    return fallback.ifEmpty { "Requiere atención" }
}

fun filterAgentGroups(
    groups: List<MachineGroup>,
    quickFilter: SessionQuickFilter,
    searchQuery: String,
): List<MachineGroup> {
    val q = searchQuery.trim().lowercase()
    if (quickFilter == SessionQuickFilter.ALL && q.isEmpty()) {
        return groups
    }
    return groups.mapNotNull { group ->
        val matching =
            group.agents.filter { a ->
                val matchesFilter =
                    when (quickFilter) {
                        SessionQuickFilter.ALL -> true
                        SessionQuickFilter.ACTIVE -> a.online
                        SessionQuickFilter.WORKING -> a.online && (a.status == "working" || a.status == "compacting")
                        SessionQuickFilter.WAITING -> a.online && (a.openPromptCount > 0 || a.status == "waiting_input")
                        SessionQuickFilter.AGY -> a.launcher?.lowercase()?.trim() == "agy"
                        SessionQuickFilter.PI -> a.isNativePiSession()
                        SessionQuickFilter.CLAUDE -> a.isClaudeSession()
                        SessionQuickFilter.CODEX -> a.isCodexSession()
                    }
                val matchesQuery =
                    if (q.isEmpty()) {
                        true
                    } else {
                        (a.sessionName?.lowercase()?.contains(q) == true) ||
                            (a.cwd?.lowercase()?.contains(q) == true) ||
                            (a.gitBranch?.lowercase()?.contains(q) == true) ||
                            (a.lastMessagePreview?.lowercase()?.contains(q) == true)
                    }
                matchesFilter && matchesQuery
            }
        if (matching.isEmpty()) null else group.copy(agents = matching)
    }
}
