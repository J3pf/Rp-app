package dev.j3pf.rp.ui.mesh

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.j3pf.rp.protocol.MeshNode
import dev.j3pf.rp.protocol.MeshSnapshot
import dev.j3pf.rp.ui.agents.projectAccentColor
import dev.j3pf.rp.ui.components.SurfaceCard
import dev.j3pf.rp.ui.components.horizontalEdgeFade
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import dev.j3pf.rp.ui.util.formatInlinePreviewMarkdown

private const val UNGROUPED_PROJECT_LABEL = "Sin proyecto"
private const val DEFAULT_VISIBLE_TILES_PER_PROJECT = 4

enum class ProjectMapFilter {
    ALL,
    ACTIVE,
    DONE,
    WITH_SUBAGENTS,
}

data class MeshProjectCluster(
    val key: String,
    val projectName: String,
    val dominantBranch: String?,
    val nodes: List<MeshNode>,
    val activeCount: Int,
    val doneCount: Int,
    val subagentCount: Int,
)

/**
 * Returns true when the mesh snapshot consists purely of independent solo sessions (e.g. AGY,
 * Claude Code, or Codex without Pi mesh groups/edges/orchestrators), so a 2D project map is far
 * more legible than a single horizontal org-chart row.
 */
internal fun isSoloProjectsMode(
    snapshot: MeshSnapshot?,
    visibleNodes: List<MeshNode>,
): Boolean {
    if (snapshot == null) return false
    if (snapshot.groups.isNotEmpty() || snapshot.edges.isNotEmpty()) return false
    if (visibleNodes.size < 2) return false
    return visibleNodes.all { it.role.equals("solo", ignoreCase = true) && it.parentAgentId == null }
}

internal fun isMeshNodeActive(node: MeshNode): Boolean {
    if (!node.online) return false
    val status = node.status.lowercase()
    return node.openPromptCount > 0 || status == "working" || status == "compacting" || status == "waiting_input"
}

internal fun isMeshNodeDone(node: MeshNode): Boolean = node.online && node.status.lowercase() == "done"

internal fun meshNodeActivityPriority(node: MeshNode): Int {
    if (!node.online) return 5
    val status = node.status.lowercase()
    return when {
        node.openPromptCount > 0 || status == "waiting_input" -> 0
        status == "working" || status == "compacting" -> 1
        status == "error" -> 2
        status == "done" -> 3
        else -> 4
    }
}

internal fun resolveProjectNameForMeshNode(node: MeshNode): String {
    extractCwdBasename(node.cwd)?.let { return it }
    val rawName = node.name.trim()
    val dotSep = rawName.indexOf(" · ")
    if (dotSep > 0) {
        val prefix = rawName.substring(0, dotSep).trim()
        if (prefix.isNotEmpty() && !isIdLooking(prefix)) return prefix
    }
    return UNGROUPED_PROJECT_LABEL
}

internal fun formatProjectTileTitle(
    node: MeshNode,
    projectName: String,
    allNodes: List<MeshNode>,
): String {
    val fullName = formatMeshDisplayName(node, allNodes)
    if (projectName == UNGROUPED_PROJECT_LABEL) return fullName
    val separators = listOf(" · ", " - ", ": ")
    for (sep in separators) {
        val prefix = "$projectName$sep"
        if (fullName.startsWith(prefix, ignoreCase = true)) {
            val stripped = fullName.substring(prefix.length).trim()
            if (stripped.isNotEmpty()) return stripped
        }
    }
    return fullName
}

internal fun groupMeshNodesByProject(
    nodes: List<MeshNode>,
    filter: ProjectMapFilter = ProjectMapFilter.ALL,
): List<MeshProjectCluster> {
    val filtered =
        when (filter) {
            ProjectMapFilter.ALL -> nodes
            ProjectMapFilter.ACTIVE -> nodes.filter(::isMeshNodeActive)
            ProjectMapFilter.DONE -> nodes.filter(::isMeshNodeDone)
            ProjectMapFilter.WITH_SUBAGENTS -> nodes.filter { it.subagents.isNotEmpty() }
        }
    if (filtered.isEmpty()) return emptyList()

    val grouped = linkedMapOf<String, MutableList<MeshNode>>()
    val displayNames = mutableMapOf<String, String>()
    for (node in filtered) {
        val projectName = resolveProjectNameForMeshNode(node)
        val key =
            if (projectName == UNGROUPED_PROJECT_LABEL) {
                "__ungrouped__"
            } else {
                projectName.lowercase()
            }
        if (key !in displayNames) {
            displayNames[key] = projectName
        }
        grouped.getOrPut(key) { mutableListOf() }.add(node)
    }

    return grouped
        .map { (key, rawList) ->
            val sortedNodes =
                rawList.sortedWith(
                    compareBy<MeshNode>(
                        { meshNodeActivityPriority(it) },
                        { -it.subagents.size },
                        { -(it.lastCommAt ?: 0L) },
                        { formatMeshDisplayName(it, nodes).lowercase() },
                    ),
                )
            val dominantBranch =
                sortedNodes
                    .mapNotNull { it.gitBranch?.trim()?.takeIf { b -> b.isNotEmpty() && !isIdLooking(b) } }
                    .groupingBy { it }
                    .eachCount()
                    .maxByOrNull { it.value }
                    ?.key
            MeshProjectCluster(
                key = key,
                projectName = displayNames.getValue(key),
                dominantBranch = dominantBranch,
                nodes = sortedNodes,
                activeCount = sortedNodes.count(::isMeshNodeActive),
                doneCount = sortedNodes.count(::isMeshNodeDone),
                subagentCount = sortedNodes.sumOf { it.subagents.size },
            )
        }.sortedWith(
            compareBy<MeshProjectCluster>(
                { if (it.key == "__ungrouped__") 1 else 0 },
                { if (it.activeCount > 0) 0 else 1 },
                { -it.activeCount },
                { if (it.doneCount > 0) 0 else 1 },
                { -it.doneCount },
                { -it.subagentCount },
                { -it.nodes.size },
                { it.projectName.lowercase() },
            ),
        )
}

@Composable
fun MeshProjectMapView(
    nodes: List<MeshNode>,
    allNodes: List<MeshNode>,
    onNodeClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val monoFont = LocalRpMonoFontFamily.current
    var selectedFilter by remember { mutableStateOf(ProjectMapFilter.ALL) }
    val expandedProjects = remember { mutableStateMapOf<String, Boolean>() }

    val activeTotal = remember(nodes) { nodes.count(::isMeshNodeActive) }
    val doneTotal = remember(nodes) { nodes.count(::isMeshNodeDone) }
    val withSubagentsTotal = remember(nodes) { nodes.count { it.subagents.isNotEmpty() } }

    // Reset filter if the active selection becomes empty
    val effectiveFilter =
        when {
            selectedFilter == ProjectMapFilter.ACTIVE && activeTotal == 0 -> ProjectMapFilter.ALL
            selectedFilter == ProjectMapFilter.DONE && doneTotal == 0 -> ProjectMapFilter.ALL
            selectedFilter == ProjectMapFilter.WITH_SUBAGENTS && withSubagentsTotal == 0 -> ProjectMapFilter.ALL
            else -> selectedFilter
        }

    val clusters =
        remember(nodes, effectiveFilter) {
            groupMeshNodesByProject(nodes, effectiveFilter)
        }
    val distinctMachines =
        remember(nodes) {
            nodes.map { formatMeshMachineName(it.machineName) }.distinct()
        }

    Column(modifier = modifier.fillMaxSize()) {
        val filterScroll = rememberScrollState()
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalEdgeFade(filterScroll, edgeColor = MaterialTheme.colorScheme.background)
                    .horizontalScroll(filterScroll)
                    .padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProjectFilterPill(
                label = "Todos · ${nodes.size}",
                selected = effectiveFilter == ProjectMapFilter.ALL,
                onClick = { selectedFilter = ProjectMapFilter.ALL },
            )
            if (activeTotal > 0) {
                ProjectFilterPill(
                    label = "Activos · $activeTotal",
                    selected = effectiveFilter == ProjectMapFilter.ACTIVE,
                    onClick = { selectedFilter = ProjectMapFilter.ACTIVE },
                )
            }
            if (doneTotal > 0) {
                ProjectFilterPill(
                    label = "Completados · $doneTotal",
                    selected = effectiveFilter == ProjectMapFilter.DONE,
                    onClick = { selectedFilter = ProjectMapFilter.DONE },
                )
            }
            if (withSubagentsTotal > 0) {
                ProjectFilterPill(
                    label = "Subagentes · $withSubagentsTotal",
                    selected = effectiveFilter == ProjectMapFilter.WITH_SUBAGENTS,
                    onClick = { selectedFilter = ProjectMapFilter.WITH_SUBAGENTS },
                )
            }
        }

        val summaryText =
            buildString {
                append(clusters.size)
                append(if (clusters.size == 1) " proyecto" else " proyectos")
                if (distinctMachines.size == 1) {
                    append(" · ")
                    append(distinctMachines.first())
                }
            }
        Text(
            text = summaryText,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = monoFont,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )

        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val columns = if (maxWidth >= 640.dp) 3 else 2
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 104.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(clusters, key = { it.key }) { cluster ->
                    val expanded = expandedProjects[cluster.key] == true
                    MeshProjectClusterCard(
                        cluster = cluster,
                        allNodes = allNodes,
                        columns = columns,
                        expanded = expanded,
                        onToggleExpanded = { expandedProjects[cluster.key] = !expanded },
                        onNodeClick = onNodeClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProjectFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    FilterChip(
        selected = selected,
        onClick = onClick,
        shape = RpShapes.pill,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            )
        },
        colors =
            FilterChipDefaults.filterChipColors(
                containerColor = surfaces.idleCard,
                labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
        border =
            FilterChipDefaults.filterChipBorder(
                enabled = true,
                selected = selected,
                borderColor = surfaces.hairline,
                selectedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
            ),
        modifier = Modifier.heightIn(min = 38.dp),
    )
}

@Composable
private fun MeshProjectClusterCard(
    cluster: MeshProjectCluster,
    allNodes: List<MeshNode>,
    columns: Int,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onNodeClick: (String) -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    val accent =
        remember(cluster.projectName) {
            projectAccentColor(
                folder = cluster.projectName.takeIf { it != UNGROUPED_PROJECT_LABEL },
                fallback = Color(0xFF60A5FA),
            )
        }
    val hasActive = cluster.activeCount > 0
    val borderBrush =
        if (hasActive) {
            Brush.verticalGradient(listOf(accent.copy(alpha = 0.65f), surfaces.hairline))
        } else {
            Brush.verticalGradient(listOf(surfaces.topHighlight, surfaces.hairline))
        }

    // Always keep all active/done nodes visible; collapse excess idle sessions when > 4
    val defaultVisibleCount =
        maxOf(
            DEFAULT_VISIBLE_TILES_PER_PROJECT,
            cluster.activeCount + cluster.doneCount,
        )
    val visibleNodes =
        if (expanded || cluster.nodes.size <= defaultVisibleCount) {
            cluster.nodes
        } else {
            cluster.nodes.take(defaultVisibleCount)
        }
    val hiddenCount = (cluster.nodes.size - visibleNodes.size).coerceAtLeast(0)

    SurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RpShapes.large,
        color = if (hasActive) surfaces.activeCard else surfaces.idleCard,
        tonalElevation = 0.dp,
        border = BorderStroke(1.dp, borderBrush),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .then(
                        if (hasActive) {
                            Modifier.drawBehind {
                                if (size.minDimension <= 0f) return@drawBehind
                                drawRect(
                                    brush =
                                        Brush.radialGradient(
                                            colors = listOf(accent.copy(alpha = 0.14f), Color.Transparent),
                                            center = Offset(size.width * 0.15f, 0f),
                                            radius = (size.width * 0.65f).coerceAtLeast(1f),
                                        ),
                                )
                            }
                        } else {
                            Modifier
                        },
                    ).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(accent),
                )
                Text(
                    text = cluster.projectName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                cluster.dominantBranch?.let { branch ->
                    Surface(
                        shape = RpShapes.extraSmall,
                        color = surfaces.insetBlock,
                        border = BorderStroke(1.dp, surfaces.hairline),
                    ) {
                        Text(
                            text = "⎇ $branch",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = monoFont,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                if (cluster.activeCount > 0) {
                    Surface(
                        shape = RpShapes.pill,
                        color = semantic.working.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, semantic.working.copy(alpha = 0.35f)),
                    ) {
                        Text(
                            text = "● ${cluster.activeCount}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = monoFont,
                            fontWeight = FontWeight.SemiBold,
                            color = semantic.working,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
                Surface(
                    shape = RpShapes.pill,
                    color = surfaces.insetBlock,
                    border = BorderStroke(1.dp, surfaces.hairline),
                ) {
                    Text(
                        text = "${cluster.nodes.size}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = monoFont,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                visibleNodes.chunked(columns).forEach { rowNodes ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowNodes.forEach { node ->
                            ProjectAgentTile(
                                node = node,
                                projectName = cluster.projectName,
                                clusterBranch = cluster.dominantBranch,
                                allNodes = allNodes,
                                onClick = { onNodeClick(node.agentId) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(columns - rowNodes.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            if (hiddenCount > 0 || (expanded && cluster.nodes.size > defaultVisibleCount)) {
                Surface(
                    onClick = onToggleExpanded,
                    shape = RpShapes.pill,
                    color = surfaces.insetBlock,
                    border = BorderStroke(1.dp, surfaces.hairline),
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = if (expanded) "Mostrar menos" else "Ver $hiddenCount más",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = monoFont,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Icon(
                            imageVector =
                                if (expanded) {
                                    Icons.Filled.KeyboardArrowUp
                                } else {
                                    Icons.Filled.KeyboardArrowDown
                                },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectAgentTile(
    node: MeshNode,
    projectName: String,
    clusterBranch: String?,
    allNodes: List<MeshNode>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current

    val statusLower = node.status.lowercase()
    val isWaiting = node.online && (node.openPromptCount > 0 || statusLower == "waiting_input")
    val isWorking = node.online && (statusLower == "working" || statusLower == "compacting")
    val isDone = node.online && statusLower == "done"
    val isError = node.online && statusLower == "error"

    val statusColor =
        when {
            !node.online -> MaterialTheme.colorScheme.outline
            isWaiting -> semantic.warning
            isWorking -> semantic.working
            isError -> semantic.danger
            isDone -> semantic.success
            else -> MaterialTheme.colorScheme.outline
        }
    val borderColor =
        when {
            isWaiting -> semantic.warning.copy(alpha = 0.50f)
            isWorking -> semantic.working.copy(alpha = 0.45f)
            isError -> semantic.danger.copy(alpha = 0.45f)
            isDone -> semantic.success.copy(alpha = 0.35f)
            else -> surfaces.hairline
        }
    val containerColor =
        if (isWaiting || isWorking || isDone) {
            surfaces.activeCard
        } else {
            surfaces.insetBlock
        }

    val title = remember(node, projectName, allNodes) { formatProjectTileTitle(node, projectName, allNodes) }
    val desc = remember(node, allNodes) { formatMeshNodeContentDescription(node, allNodes, null) }
    val activityPreview =
        remember(node.activity) {
            node.activity
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { formatInlinePreviewMarkdown(it) }
        }
    val customBranch =
        node.gitBranch
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !isIdLooking(it) && it != clusterBranch }

    Surface(
        shape = RpShapes.card,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier =
            modifier
                .heightIn(min = 84.dp)
                .clip(RpShapes.card)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = desc },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .padding(top = 5.dp)
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(statusColor),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (isWorking || isWaiting) FontWeight.Bold else FontWeight.SemiBold,
                    color =
                        if (node.online) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (node.subagents.isNotEmpty()) {
                    Surface(
                        shape = RpShapes.extraSmall,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    ) {
                        Text(
                            text = "+${node.subagents.size}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = monoFont,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                }
            }

            if (activityPreview != null) {
                Text(
                    text = activityPreview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (node.subagents.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    node.subagents.take(2).forEach { sub ->
                        val subStatus = sub.status.lowercase()
                        val subDotColor =
                            when (subStatus) {
                                "running", "working" -> semantic.working
                                "done", "completed" -> semantic.success
                                "error", "failed" -> semantic.danger
                                else -> MaterialTheme.colorScheme.outline
                            }
                        val subLabel = sub.label?.takeIf { it.isNotBlank() } ?: sub.agent
                        Surface(
                            shape = RpShapes.extraSmall,
                            color = surfaces.idleCard,
                            border = BorderStroke(1.dp, surfaces.hairline),
                            modifier = Modifier.weight(1f, fill = false),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Box(
                                    modifier =
                                        Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(subDotColor),
                                )
                                Text(
                                    text = subLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = monoFont,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text =
                        if (isWaiting && node.openPromptCount > 0) {
                            "Pendiente (${node.openPromptCount})"
                        } else if (!node.online) {
                            "Desconectado"
                        } else {
                            formatMeshStatus(node.status)
                        },
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = monoFont,
                    fontSize = 10.sp,
                    color = statusColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                val trailingMeta =
                    customBranch?.let { "⎇ $it" }
                        ?: node.todos?.takeIf { it.total > 0 }?.let { "${it.done}/${it.total}" }
                if (trailingMeta != null) {
                    Text(
                        text = trailingMeta,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = monoFont,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            val todos = node.todos
            if (todos != null && todos.total > 0) {
                val fraction = (todos.done.toFloat() / todos.total.toFloat()).coerceIn(0f, 1f)
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(2.5.dp)
                            .clip(RpShapes.pill)
                            .background(surfaces.hairline),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth(fraction)
                                .height(2.5.dp)
                                .clip(RpShapes.pill)
                                .background(statusColor),
                    )
                }
            }
        }
    }
}
