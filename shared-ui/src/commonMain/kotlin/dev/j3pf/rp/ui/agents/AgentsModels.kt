package dev.j3pf.rp.ui.agents

import dev.j3pf.rp.data.repo.AppSettings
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

private fun attentionPriorityOf(agent: AgentSummary): Int =
    when {
        agent.openPromptCount > 0 || agent.status == "waiting_input" -> 3
        agent.status == "working" -> 2
        else -> 1
    }

/**
 * Ordena agentes dentro de una máquina:
 * 1. Agentes en línea antes que desconectados.
 * 2. Si los agentes provienen de Herdr (`herdrOrderOf != null`):
 *    - Preguntas/atención urgente (`openPromptCount > 0` o `waiting_input`) arriba para no bloquear al usuario.
 *    - En el resto, preserva de forma estricta y estable el **orden visual exacto de Herdr** (`#NNNN|tabId`),
 *      sin que las tarjetas se desorganicen ni salten por cambios de estado o `lastSeenAt`.
 * 3. Si el usuario NO usa Herdr (ej. Pi standalone, tmux):
 *    - Prioridad de atención: `openPromptCount > 0` / `waiting_input` > `working` > `idle`.
 *    - Desempate por `lastSeenAt` más reciente.
 */
fun sortAgentsWithinGroup(
    agents: List<AgentSummary>,
    pinnedAgentIds: Set<String> = emptySet(),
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
            val attentionCmp = attentionPriorityOf(b).compareTo(attentionPriorityOf(a))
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
    val openPromptsByAgent: Map<String, Prompt> = emptyMap(),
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
