package dev.j3pf.rp.ui.chat

import androidx.compose.runtime.Immutable
import dev.j3pf.rp.data.repo.AppSettings
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary

enum class MultitaskGroupingMode(
    val id: String,
    val shortLabel: String,
    val fullLabel: String,
) {
    STATUS(
        id = AppSettings.MULTITASK_STATUS,
        shortLabel = "Estado",
        fullLabel = "Prioridad de estado",
    ),
    FOLDER(
        id = AppSettings.MULTITASK_FOLDER,
        shortLabel = "Carpeta",
        fullLabel = "Agrupado por carpeta",
    ),
    ;

    fun toggled(): MultitaskGroupingMode = if (this == STATUS) FOLDER else STATUS

    companion object {
        fun fromId(raw: String?): MultitaskGroupingMode = if (raw == FOLDER.id) FOLDER else STATUS
    }
}

@Immutable
data class MultitaskMachineOption(
    val machineId: String?,
    val label: String,
    val agentCount: Int,
)

@Immutable
data class MultitaskPage(
    val title: String,
    val agents: List<AgentSummary>,
)

fun folderNameOf(agent: AgentSummary): String {
    if (agent.redacted) return "Privado"
    val raw = agent.cwd?.trim().orEmpty()
    if (raw.isEmpty()) return "General"
    val normalized = raw.replace('\\', '/').trimEnd('/')
    val segment = normalized.substringAfterLast('/').trim()
    return segment.ifEmpty { "General" }
}

internal fun multitaskUrgencyRank(
    agent: AgentSummary,
    isDoneUnseen: Boolean = false,
): Int {
    if (!agent.online) return 0
    return when {
        agent.openPromptCount > 0 || agent.status == AgentStatus.WAITING_INPUT -> 5
        agent.status == AgentStatus.ERROR -> 4
        agent.status == AgentStatus.WORKING || agent.status == AgentStatus.COMPACTING -> 3
        isDoneUnseen -> 2
        else -> 1
    }
}

fun sortAgentsForMultitask(
    agents: List<AgentSummary>,
    pinnedAgentIds: Set<String> = emptySet(),
    doneUnseenAgentIds: Set<String> = emptySet(),
): List<AgentSummary> =
    agents.sortedWith(
        compareByDescending<AgentSummary> { it.online }
            .thenByDescending { it.agentId in pinnedAgentIds }
            .thenByDescending { multitaskUrgencyRank(it, it.agentId in doneUnseenAgentIds) }
            .thenByDescending { it.lastSeenAt ?: Long.MIN_VALUE }
            .thenBy { it.agentId },
    )

fun buildMultitaskMachineOptions(agents: List<AgentSummary>): List<MultitaskMachineOption> {
    if (agents.isEmpty()) return emptyList()
    val byMachine =
        agents
            .groupBy { it.machineId }
            .entries
            .map { (machineId, list) ->
                val name = list.firstNotNullOfOrNull { it.machineName.takeIf(String::isNotBlank) } ?: machineId
                MultitaskMachineOption(
                    machineId = machineId,
                    label = name,
                    agentCount = list.size,
                )
            }.sortedBy { it.label.lowercase() }

    return if (byMachine.size > 1) {
        listOf(MultitaskMachineOption(machineId = null, label = "Todas", agentCount = agents.size)) + byMachine
    } else {
        byMachine
    }
}

fun reconcileSelectedMachineId(
    currentSelectedMachineId: String?,
    machineOptions: List<MultitaskMachineOption>,
): String? {
    if (machineOptions.isEmpty()) return null
    if (machineOptions.size == 1) return machineOptions.first().machineId
    val availableIds = machineOptions.mapNotNull { it.machineId }.toSet()
    return currentSelectedMachineId?.takeIf { it in availableIds }
}

fun buildMultitaskPages(
    agents: List<AgentSummary>,
    selectedMachineId: String?,
    mode: MultitaskGroupingMode,
    pageSize: Int = 4,
    pinnedAgentIds: Set<String> = emptySet(),
    doneUnseenAgentIds: Set<String> = emptySet(),
): List<MultitaskPage> {
    val safePageSize = pageSize.coerceAtLeast(1)
    val filtered =
        if (selectedMachineId == null) {
            agents
        } else {
            agents.filter { it.machineId == selectedMachineId }
        }
    if (filtered.isEmpty()) return emptyList()

    return when (mode) {
        MultitaskGroupingMode.STATUS -> {
            val sorted = sortAgentsForMultitask(filtered, pinnedAgentIds, doneUnseenAgentIds)
            val chunks = sorted.chunked(safePageSize)
            chunks.mapIndexed { idx, chunk ->
                val title =
                    if (chunks.size > 1) {
                        "Prioridad de estado · ${idx + 1}/${chunks.size}"
                    } else {
                        "Prioridad de estado"
                    }
                MultitaskPage(title = title, agents = chunk)
            }
        }

        MultitaskGroupingMode.FOLDER -> {
            val grouped =
                filtered
                    .groupBy { folderNameOf(it) }
                    .entries
                    .map { (folder, list) -> folder to sortAgentsForMultitask(list, pinnedAgentIds, doneUnseenAgentIds) }
                    .sortedWith(
                        compareByDescending<Pair<String, List<AgentSummary>>> { (_, list) ->
                            list.any { it.online }
                        }.thenByDescending { (_, list) ->
                            list.any { it.online && it.agentId in pinnedAgentIds }
                        }.thenByDescending { (_, list) ->
                            list.maxOfOrNull { multitaskUrgencyRank(it, it.agentId in doneUnseenAgentIds) } ?: 0
                        }.thenByDescending { (_, list) ->
                            list.maxOfOrNull { it.lastSeenAt ?: Long.MIN_VALUE } ?: Long.MIN_VALUE
                        }.thenBy { (folder, _) -> folder.lowercase() },
                    )

            grouped.flatMap { (folder, list) ->
                val chunks = list.chunked(safePageSize)
                chunks.mapIndexed { idx, chunk ->
                    val title = if (chunks.size > 1) "$folder · ${idx + 1}/${chunks.size}" else folder
                    MultitaskPage(title = title, agents = chunk)
                }
            }
        }
    }
}
