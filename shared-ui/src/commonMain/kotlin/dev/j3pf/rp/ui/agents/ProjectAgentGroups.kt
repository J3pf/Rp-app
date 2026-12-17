package dev.j3pf.rp.ui.agents

import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary

data class ProjectAgentGroup(
    val key: String,
    val name: String,
    val agents: List<AgentSummary>,
    val workingCount: Int,
    val needsYouCount: Int,
    val onlineCount: Int,
)

/**
 * Extracts the project display name from [cwd], folding managed `.rp-worktrees/<branch>`
 * directories back under their parent repository name so worktree sessions group with main.
 */
fun resolveProjectGroupName(cwd: String?): String {
    val trimmed =
        cwd
            ?.trim()
            ?.replace('\\', '/')
            ?.trimEnd('/')
            .orEmpty()
    if (trimmed.isEmpty()) return "Sin proyecto"
    val parts = trimmed.split('/').filter { it.isNotEmpty() }
    if (parts.isEmpty()) return "Sin proyecto"
    val wtIdx = parts.lastIndexOf(".rp-worktrees")
    if (wtIdx > 0) return parts[wtIdx - 1]
    return parts.last()
}

fun groupAgentsByProject(agents: List<AgentSummary>): List<ProjectAgentGroup> {
    if (agents.isEmpty()) return emptyList()
    val byKey = LinkedHashMap<String, MutableList<AgentSummary>>()
    val displayNames = HashMap<String, String>()
    for (agent in agents) {
        val name = if (agent.redacted) "Privado" else resolveProjectGroupName(agent.cwd)
        val key = name.lowercase()
        displayNames.getOrPut(key) { name }
        byKey.getOrPut(key) { mutableListOf() }.add(agent)
    }
    return byKey.entries
        .map { (key, list) ->
            val needsYou =
                list.count { a ->
                    a.online && (a.openPromptCount > 0 || a.status == AgentStatus.WAITING_INPUT)
                }
            val working =
                list.count { a ->
                    a.online && (a.status == AgentStatus.WORKING || a.status == AgentStatus.COMPACTING)
                }
            val online = list.count { it.online }
            ProjectAgentGroup(
                key = key,
                name = displayNames[key] ?: key,
                agents = list,
                workingCount = working,
                needsYouCount = needsYou,
                onlineCount = online,
            )
        }.sortedWith(
            compareByDescending<ProjectAgentGroup> { it.needsYouCount > 0 }
                .thenByDescending { it.workingCount > 0 }
                .thenByDescending { it.onlineCount > 0 }
                .thenBy { it.name.lowercase() },
        )
}
