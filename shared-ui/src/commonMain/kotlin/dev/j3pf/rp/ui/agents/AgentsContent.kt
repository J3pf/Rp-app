package dev.j3pf.rp.ui.agents

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.repo.AppSettings
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.MachineSummary
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.ui.chat.AgentGalleryTile
import dev.j3pf.rp.ui.components.ALL_MACHINES
import dev.j3pf.rp.ui.components.AgentSkeletonList
import dev.j3pf.rp.ui.components.ColorDot
import dev.j3pf.rp.ui.components.ConnectionBanner
import dev.j3pf.rp.ui.components.EmptyState
import dev.j3pf.rp.ui.components.HostQuotaMicroDots
import dev.j3pf.rp.ui.components.HostQuotasInlineStrip
import dev.j3pf.rp.ui.components.MachineSelectionMenu
import dev.j3pf.rp.ui.components.RpBrandHeader
import dev.j3pf.rp.ui.components.SurfaceCard
import dev.j3pf.rp.ui.components.horizontalEdgeFade
import dev.j3pf.rp.ui.components.resolveMachineHeroState
import dev.j3pf.rp.ui.theme.LocalReducedMotion
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rememberIsAppForeground
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import dev.j3pf.rp.ui.util.LocalSearchHighlight
import dev.j3pf.rp.ui.util.SearchHighlightState
import dev.j3pf.rp.ui.util.currentTimeMillis
import dev.j3pf.rp.ui.util.parseColor
import kotlinx.coroutines.delay

@Composable
fun SessionsSectionHeader(
    totalCount: Int,
    hasAgy: Boolean,
    hasPi: Boolean,
    selectedFilter: SessionQuickFilter,
    onSelectFilter: (SessionQuickFilter) -> Unit,
    searchActive: Boolean,
    searchQuery: String,
    onToggleSearch: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    hasClaude: Boolean = false,
    hasCodex: Boolean = false,
    viewMode: String = AppSettings.AGENTS_VIEW_LIST,
    onToggleViewMode: (() -> Unit)? = null,
    groupByProject: Boolean = false,
    onToggleGroupByProject: (() -> Unit)? = null,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val haptics = LocalHapticFeedback.current
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val filterScrollState = rememberScrollState()
            Box(modifier = Modifier.weight(1f)) {
                Surface(
                    shape = RpShapes.small,
                    color = surfaces.idleCard,
                    border = BorderStroke(1.dp, surfaces.hairline),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier =
                            Modifier
                                .horizontalEdgeFade(scrollState = filterScrollState, edgeColor = surfaces.idleCard, length = 12.dp)
                                .horizontalScroll(filterScrollState)
                                .padding(3.dp),
                    ) {
                        val visibleFilters =
                            buildList {
                                add(SessionQuickFilter.ALL)
                                add(SessionQuickFilter.ACTIVE)
                                if (hasAgy) add(SessionQuickFilter.AGY)
                                if (hasPi) add(SessionQuickFilter.PI)
                                if (hasClaude) add(SessionQuickFilter.CLAUDE)
                                if (hasCodex) add(SessionQuickFilter.CODEX)
                            }
                        visibleFilters.forEach { filter ->
                            val isSelected = selectedFilter == filter
                            Surface(
                                shape = RpShapes.extraSmall,
                                color = if (isSelected) surfaces.activeCard else Color.Transparent,
                                border =
                                    if (isSelected) {
                                        BorderStroke(1.dp, surfaces.topHighlight)
                                    } else {
                                        null
                                    },
                                modifier =
                                    Modifier
                                        .clip(RpShapes.extraSmall)
                                        .clickable {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onSelectFilter(filter)
                                        },
                            ) {
                                Text(
                                    text = filter.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    color =
                                        if (isSelected) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                IconButton(
                    onClick = onToggleSearch,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = if (searchActive) Icons.Filled.Close else Icons.Filled.Search,
                        contentDescription = if (searchActive) "Cerrar búsqueda" else "Buscar sesión",
                        tint =
                            if (searchActive || searchQuery.isNotBlank()) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        modifier = Modifier.size(18.dp),
                    )
                }

                if (onToggleGroupByProject != null && viewMode != AppSettings.AGENTS_VIEW_GALLERY) {
                    IconButton(
                        onClick = onToggleGroupByProject,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = if (groupByProject) Icons.Filled.FolderOpen else Icons.Filled.Folder,
                            contentDescription = if (groupByProject) "Desagrupar proyectos" else "Agrupar por proyecto",
                            tint =
                                if (groupByProject) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                if (onToggleViewMode != null) {
                    val isGallery = viewMode == AppSettings.AGENTS_VIEW_GALLERY
                    IconButton(
                        onClick = onToggleViewMode,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = if (isGallery) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView,
                            contentDescription = if (isGallery) "Vista lista" else "Vista galería 2×2",
                            tint =
                                if (isGallery) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        if (searchActive) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RpShapes.medium,
                placeholder = {
                    Text(
                        "Filtrar por proyecto, tema o rama...",
                        style = MaterialTheme.typography.bodySmall,
                    )
                },
                leadingIcon = {
                    Icon(
                        Icons.Filled.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon =
                    if (searchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { onSearchQueryChange("") }) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = "Limpiar búsqueda",
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    } else {
                        null
                    },
            )
        }
    }
}

@Composable
fun MachineHeader(
    machine: MachineSummary,
    modifier: Modifier = Modifier,
) {
    val semantic = MaterialTheme.colorScheme.rpSemantic
    Surface(
        color = MaterialTheme.colorScheme.background.copy(alpha = 0.94f),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ColorDot(parseColor(machine.color), size = 10)
            Text(
                text = machine.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = if (machine.online) "● en línea" else "○ sin conexión",
                style = MaterialTheme.typography.labelSmall,
                color = if (machine.online) semantic.success else MaterialTheme.colorScheme.outline,
            )
            if (machine.hostOnline) {
                Surface(
                    shape = RpShapes.extraSmall,
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
                ) {
                    Text(
                        text = "rp-host ✓",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

/** Unified Dark Precision host command card: machine status, live filterable counters, and expandable quotas. */
@Composable
private fun AgentsControlDeck(
    machines: List<MachineSummary>,
    agents: List<AgentSummary>,
    selected: String,
    onSelect: (String) -> Unit,
    quickFilter: SessionQuickFilter,
    onSelectQuickFilter: (SessionQuickFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    var machineMenuExpanded by remember { mutableStateOf(false) }
    var quotasExpanded by rememberSaveable { mutableStateOf(true) }
    val singleMachine = machines.singleOrNull()
    val activeMachine =
        when {
            selected == ALL_MACHINES && singleMachine != null -> singleMachine
            else -> machines.firstOrNull { it.machineId == selected }
        }
    val selectedMachineIdForQuotas = if (selected == ALL_MACHINES) null else selected
    val hasQuotas =
        remember(machines, selectedMachineIdForQuotas) {
            machines.any { m ->
                val configured = m.quotas.orEmpty().filterNot { it.notConfigured }
                configured.isNotEmpty() && (selectedMachineIdForQuotas == null || m.machineId == selectedMachineIdForQuotas)
            }
        }
    val primaryColor = MaterialTheme.colorScheme.primary
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val heroState =
        remember(machines, agents, selected, primaryColor) {
            resolveMachineHeroState(machines, agents, selected, primaryColor)
        }
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current
    val hostOnlineDot =
        if (activeMachine?.online == true || (activeMachine == null && machines.any { it.online })) {
            semantic.success
        } else {
            MaterialTheme.colorScheme.outline
        }

    val deckOnClick: (() -> Unit)? =
        when {
            machines.size > 1 -> ({ machineMenuExpanded = true })
            hasQuotas -> ({ quotasExpanded = !quotasExpanded })
            else -> null
        }

    Box(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        SurfaceCard(
            onClick = deckOnClick,
            modifier = Modifier.fillMaxWidth(),
            shape = RpShapes.card,
            color = surfaces.elevatedDeck,
            tonalElevation = 1.dp,
            border =
                BorderStroke(
                    width = 1.dp,
                    brush = Brush.verticalGradient(listOf(surfaces.topHighlight, surfaces.hairline)),
                ),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(hostOnlineDot),
                )

                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = heroState.selectedTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (activeMachine?.hostOnline == true) {
                        Surface(
                            shape = RpShapes.extraSmall,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                            border = BorderStroke(1.dp, surfaces.hairline),
                        ) {
                            Text(
                                text = "rp-host",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }

                if (machines.size > 1 && hasQuotas) {
                    Surface(
                        onClick = { quotasExpanded = !quotasExpanded },
                        shape = RpShapes.extraSmall,
                        color =
                            if (quotasExpanded) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                            } else {
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)
                            },
                        border = BorderStroke(1.dp, surfaces.hairline),
                    ) {
                        Text(
                            text = "Cuotas",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color =
                                if (quotasExpanded) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        )
                    }
                }

                if (hasQuotas && !quotasExpanded && machines.size <= 1) {
                    HostQuotaMicroDots(
                        machines = machines,
                        selectedMachineId = selectedMachineIdForQuotas,
                    )
                }

                if (machines.size > 1 || hasQuotas) {
                    Icon(
                        imageVector =
                            if (machines.size <= 1 && quotasExpanded) {
                                Icons.Filled.KeyboardArrowUp
                            } else {
                                Icons.Filled.KeyboardArrowDown
                            },
                        contentDescription = if (machines.size > 1) "Desplegar máquinas" else "Mostrar cuotas",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            HorizontalDivider(color = surfaces.hairline)

            AgentsHeroStatsRow(
                agents = agents,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                selectedWorking = quickFilter == SessionQuickFilter.WORKING,
                selectedWaiting = quickFilter == SessionQuickFilter.WAITING,
                selectedOnline = quickFilter == SessionQuickFilter.ACTIVE,
                onClickWorking = {
                    onSelectQuickFilter(
                        if (quickFilter == SessionQuickFilter.WORKING) SessionQuickFilter.ALL else SessionQuickFilter.WORKING,
                    )
                },
                onClickWaiting = {
                    onSelectQuickFilter(
                        if (quickFilter == SessionQuickFilter.WAITING) SessionQuickFilter.ALL else SessionQuickFilter.WAITING,
                    )
                },
                onClickOnline = {
                    onSelectQuickFilter(
                        if (quickFilter == SessionQuickFilter.ACTIVE) SessionQuickFilter.ALL else SessionQuickFilter.ACTIVE,
                    )
                },
            )

            AnimatedVisibility(
                visible = hasQuotas && quotasExpanded,
                enter = expandVertically(tween(180)) + fadeIn(tween(150)),
                exit = shrinkVertically(tween(160)) + fadeOut(tween(120)),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = surfaces.hairline)
                    HostQuotasInlineStrip(
                        machines = machines,
                        selectedMachineId = selectedMachineIdForQuotas,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }

        MachineSelectionMenu(
            expanded = machineMenuExpanded,
            onDismissRequest = { machineMenuExpanded = false },
            machines = machines,
            agents = agents,
            selected = selected,
            onSelect = onSelect,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AgentsContent(
    state: AgentsUiState,
    conn: ConnState,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    bottomBar: @Composable () -> Unit = {},
    onOpenChat: (String) -> Unit,
    onNewAgent: () -> Unit,
    onSelect: (String) -> Unit,
    onRefresh: () -> Unit,
    onResume: (AgentSummary, String) -> Unit,
    onForget: (String) -> Unit,
    onOpenPrompt: ((String) -> Unit)? = null,
    onOpenArchived: (() -> Unit)? = null,
    selectedAgentId: String? = null,
    onToggleViewMode: (() -> Unit)? = null,
    onToggleGroupByProject: (() -> Unit)? = null,
    onTogglePin: ((String) -> Unit)? = null,
    onOpenGentleServer: (() -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    expiredQuickTunnel: Boolean = false,
    onRepair: (() -> Unit)? = null,
    busyPromptId: String? = null,
    onQuickAnswerPrompt: ((Prompt, Answer) -> Unit)? = null,
    onDeferPrompt: ((String) -> Unit)? = null,
    quickSendBusy: Boolean = false,
    onQuickSend: ((agentId: String, text: String, onDone: (Boolean) -> Unit) -> Unit)? = null,
    onNewAgentWithDraft: ((String) -> Unit)? = null,
) {
    var quickFilter by rememberSaveable { mutableStateOf(SessionQuickFilter.ALL) }
    var searchActive by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var localGroupByProject by rememberSaveable { mutableStateOf(state.groupByProject) }
    val groupByProject = if (onToggleGroupByProject != null) state.groupByProject else localGroupByProject
    var collapsedProjectKeys by rememberSaveable { mutableStateOf(emptyList<String>()) }

    val filteredGroups =
        remember(state.groups, quickFilter, searchQuery) {
            filterAgentGroups(state.groups, quickFilter, searchQuery)
        }
    val projectGroupsByMachine =
        remember(filteredGroups, groupByProject) {
            if (!groupByProject) {
                emptyMap()
            } else {
                filteredGroups.associate { g -> g.machine.machineId to groupAgentsByProject(g.agents) }
            }
        }

    val totalVisibleAgents = remember(filteredGroups) { filteredGroups.sumOf { it.agents.size } }
    val hasAgy = remember(state.allAgents) { state.allAgents.any { it.launcher?.lowercase()?.trim() == "agy" } }
    val hasPi = remember(state.allAgents) { state.allAgents.any { it.isNativePiSession() } }
    val hasClaude = remember(state.allAgents) { state.allAgents.any { it.isClaudeSession() } }
    val hasCodex = remember(state.allAgents) { state.allAgents.any { it.isCodexSession() } }
    val reducedMotion = LocalReducedMotion.current
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val runningCount =
        remember(state.allAgents) {
            state.allAgents.count { it.online && (it.status == AgentStatus.WORKING || it.status == AgentStatus.COMPACTING) }
        }
    val waitingCount =
        remember(state.allAgents) {
            state.allAgents.count { it.online && (it.openPromptCount > 0 || it.status == AgentStatus.WAITING_INPUT) }
        }
    val anyOnline = remember(state.allAgents, state.machines) { state.allAgents.any { it.online } || state.machines.any { it.online } }
    val brandStatusColor =
        when {
            waitingCount > 0 -> semantic.warning
            runningCount > 0 -> semantic.working
            anyOnline -> semantic.success
            else -> MaterialTheme.colorScheme.outline
        }
    val brandPulseActive = runningCount > 0 || waitingCount > 0
    val brandLiveBadge =
        when {
            waitingCount > 0 -> if (waitingCount == 1) "1 pendiente" else "$waitingCount pendientes"
            runningCount > 0 -> if (runningCount == 1) "1 activo" else "$runningCount activos"
            else -> null
        }
    val ambientGlowColor = brandStatusColor

    val currentAgentIds = remember(state.allAgents) { state.allAgents.map { it.agentId }.toSet() }
    var previousAgentIds by remember { mutableStateOf<Set<String>?>(null) }
    val topAgent = filteredGroups.firstOrNull()?.agents?.firstOrNull()
    val topAgentId = topAgent?.agentId
    var previousTopAgentId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(currentAgentIds, topAgentId) {
        val prevIds = previousAgentIds
        val prevTop = previousTopAgentId
        if (prevIds != null) {
            val hasNewAgent = (currentAgentIds - prevIds).isNotEmpty()
            val topBecameActive =
                prevTop != null &&
                    topAgentId != null &&
                    topAgentId != prevTop &&
                    (topAgent.status == AgentStatus.WORKING || topAgent.openPromptCount > 0 || topAgent.status == AgentStatus.WAITING_INPUT)
            if (hasNewAgent || topBecameActive) {
                if (!reducedMotion) {
                    listState.animateScrollToItem(0)
                } else {
                    listState.scrollToItem(0)
                }
            }
        }
        previousAgentIds = currentAgentIds
        previousTopAgentId = topAgentId
    }

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .drawBehind {
                        if (size.minDimension <= 0f) return@drawBehind
                        drawRect(
                            brush =
                                Brush.radialGradient(
                                    colors =
                                        listOf(
                                            ambientGlowColor.copy(alpha = 0.24f),
                                            ambientGlowColor.copy(alpha = 0.08f),
                                            Color.Transparent,
                                        ),
                                    center = Offset(size.width * 0.28f, 0f),
                                    radius = (size.width * 0.95f).coerceAtLeast(1f),
                                ),
                        )
                    },
        ) {
            ConnectionBanner(
                state = conn,
                expiredQuickTunnel = expiredQuickTunnel,
                onRepair = onRepair,
                onRetry = onRefresh,
            )

            RpBrandHeader(
                statusColor = brandStatusColor,
                pulseActive = brandPulseActive,
                liveBadgeText = brandLiveBadge,
                trailing = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (onOpenGentleServer != null && state.canSpawn) {
                            Surface(
                                onClick = onOpenGentleServer,
                                shape = RpShapes.small,
                                color = surfaces.elevatedDeck,
                                border = BorderStroke(1.dp, surfaces.hairline),
                                modifier = Modifier.size(36.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Filled.SmartToy,
                                        contentDescription = "Sesiones hibernadas y bots",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                        if (onOpenArchived != null) {
                            Surface(
                                onClick = onOpenArchived,
                                shape = RpShapes.small,
                                color = surfaces.elevatedDeck,
                                border = BorderStroke(1.dp, surfaces.hairline),
                                modifier = Modifier.size(36.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Filled.Inventory2,
                                        contentDescription = "Archivados",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                        if (state.groups.isNotEmpty() || !state.canSpawn) {
                            Surface(
                                onClick = onNewAgent,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary,
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                                modifier = Modifier.size(36.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Filled.Add,
                                        contentDescription = "Nuevo agente",
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                },
            )

            AgentsControlDeck(
                machines = state.machines,
                agents = state.allAgents,
                selected = state.selected,
                onSelect = onSelect,
                quickFilter = quickFilter,
                onSelectQuickFilter = { quickFilter = it },
            )

            if (state.allAgents.isNotEmpty()) {
                SessionsSectionHeader(
                    totalCount = totalVisibleAgents,
                    hasAgy = hasAgy,
                    hasPi = hasPi,
                    hasClaude = hasClaude,
                    hasCodex = hasCodex,
                    selectedFilter = quickFilter,
                    onSelectFilter = { quickFilter = it },
                    searchActive = searchActive,
                    searchQuery = searchQuery,
                    onToggleSearch = {
                        searchActive = !searchActive
                        if (!searchActive) searchQuery = ""
                    },
                    onSearchQueryChange = { searchQuery = it },
                    viewMode = state.viewMode,
                    onToggleViewMode = onToggleViewMode,
                    groupByProject = groupByProject,
                    onToggleGroupByProject = {
                        if (onToggleGroupByProject != null) {
                            onToggleGroupByProject()
                        } else {
                            localGroupByProject = !localGroupByProject
                        }
                    },
                )
            }

            PullToRefreshBox(
                isRefreshing = state.refreshing && !reducedMotion,
                onRefresh = onRefresh,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                val showLoadingSkeleton =
                    shouldShowAgentsLoadingSkeleton(
                        isLoading = state.isLoading,
                        refreshing = state.refreshing,
                        groupsEmpty = state.groups.isEmpty(),
                        conn = conn,
                        expiredQuickTunnel = expiredQuickTunnel,
                    )
                val showSyncingCue =
                    shouldShowAgentsSyncingCue(
                        groupsEmpty = state.groups.isEmpty(),
                        conn = conn,
                        expiredQuickTunnel = expiredQuickTunnel,
                    )
                when {
                    showLoadingSkeleton -> {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(top = 8.dp),
                        ) {
                            if (conn is ConnState.Connecting && !expiredQuickTunnel) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (reducedMotion) {
                                        CircularProgressIndicator(
                                            progress = { 0.75f },
                                            modifier = Modifier.size(12.dp),
                                            strokeWidth = 1.5.dp,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    } else {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(12.dp),
                                            strokeWidth = 1.5.dp,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    Text(
                                        text = "Sincronizando sesiones…",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            AgentSkeletonList(
                                count = 3,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }

                    state.groups.isEmpty() -> {
                        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                            Column(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = maxHeight)
                                        .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                EmptyState(
                                    title = "Aún no hay agentes",
                                    subtitle =
                                        if (state.machines.isEmpty()) {
                                            "Empareja una PC con /rp pair y abre Pi en ella para comenzar."
                                        } else {
                                            "Abre Pi con el plugin rp en tus PCs y tus sesiones aparecerán aquí."
                                        },
                                    actionLabel = if (state.canSpawn) "Nuevo agente" else null,
                                    onAction = if (state.canSpawn) onNewAgent else null,
                                    icon = {
                                        Icon(
                                            imageVector = Icons.Filled.SmartToy,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(32.dp),
                                        )
                                    },
                                )
                            }
                        }
                    }

                    filteredGroups.isEmpty() -> {
                        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                            Column(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = maxHeight)
                                        .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                EmptyState(
                                    title = "Sin sesiones que coincidan",
                                    subtitle = "Prueba cambiando el filtro rápido o limpiando la búsqueda.",
                                    actionLabel = "Mostrar todas",
                                    onAction = {
                                        quickFilter = SessionQuickFilter.ALL
                                        searchQuery = ""
                                        searchActive = false
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = Icons.Filled.Search,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(32.dp),
                                        )
                                    },
                                )
                            }
                        }
                    }

                    else -> {
                        val showGroupHeaders = filteredGroups.size > 1
                        val isForeground = rememberIsAppForeground()
                        val hasActiveCardAnim =
                            remember(filteredGroups) {
                                filteredGroups.any { g ->
                                    g.agents.any { a ->
                                        a.online &&
                                            (
                                                a.status == AgentStatus.WORKING ||
                                                    a.status == AgentStatus.COMPACTING ||
                                                    a.status == AgentStatus.WAITING_INPUT ||
                                                    a.openPromptCount > 0
                                            )
                                    }
                                }
                            }
                        var doneFreshnessNowMs by remember { mutableLongStateOf(currentTimeMillis()) }
                        LaunchedEffect(filteredGroups, isForeground) {
                            if (isForeground) {
                                doneFreshnessNowMs = currentTimeMillis()
                            }
                        }
                        val hasDoneCardAnim =
                            remember(filteredGroups, state.doneUnseenAgentIds, doneFreshnessNowMs) {
                                filteredGroups.any { g ->
                                    g.agents.any { a ->
                                        isRecentlyDoneAgent(
                                            a = a,
                                            nowMs = doneFreshnessNowMs,
                                            isDoneUnseen = a.agentId in state.doneUnseenAgentIds,
                                        )
                                    }
                                }
                            }
                        LaunchedEffect(hasDoneCardAnim, isForeground) {
                            if (!hasDoneCardAnim || !isForeground) return@LaunchedEffect
                            while (true) {
                                delay(DONE_FRESHNESS_REFRESH_MS)
                                doneFreshnessNowMs = currentTimeMillis()
                            }
                        }
                        val cardFrameMs =
                            resolveCardAnimationFrameMs(
                                hasActive = hasActiveCardAnim,
                                hasDone = hasDoneCardAnim,
                                reducedMotion = reducedMotion,
                                isForeground = isForeground,
                            )
                        val cardClockMs = remember { mutableLongStateOf(0L) }
                        val cardClockProvider = remember(cardClockMs) { { cardClockMs.longValue } }
                        LaunchedEffect(cardFrameMs) {
                            val stepMs = cardFrameMs ?: return@LaunchedEffect
                            while (true) {
                                delay(stepMs)
                                cardClockMs.longValue += stepMs
                            }
                        }
                        val listAlpha by animateFloatAsState(
                            targetValue = if (showSyncingCue) 0.72f else 1f,
                            animationSpec = tween(durationMillis = if (reducedMotion) 0 else 180),
                            label = "agentsSyncAlpha",
                        )
                        val searchHighlightState = remember(searchQuery) { SearchHighlightState(query = searchQuery.trim()) }
                        val agentsById = remember(state.allAgents) { state.allAgents.associateBy { it.agentId } }
                        CompositionLocalProvider(
                            LocalCardAnimationClockMs provides cardClockMs,
                            LocalDoneFreshnessNowMs provides doneFreshnessNowMs,
                            LocalSearchHighlight provides searchHighlightState,
                        ) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                AnimatedVisibility(
                                    visible = showSyncingCue,
                                    enter = expandVertically(animationSpec = tween(160)) + fadeIn(animationSpec = tween(140)),
                                    exit = shrinkVertically(animationSpec = tween(140)) + fadeOut(animationSpec = tween(120)),
                                ) {
                                    val syncingColor =
                                        if (conn is ConnState.Connecting) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.rpSemantic.warning
                                        }
                                    Row(
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 20.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (conn is ConnState.Connecting) {
                                            if (reducedMotion) {
                                                CircularProgressIndicator(
                                                    progress = { 0.75f },
                                                    modifier = Modifier.size(10.dp),
                                                    strokeWidth = 1.4.dp,
                                                    color = syncingColor,
                                                )
                                            } else {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(10.dp),
                                                    strokeWidth = 1.4.dp,
                                                    color = syncingColor,
                                                )
                                            }
                                        } else {
                                            Box(
                                                modifier =
                                                    Modifier
                                                        .size(6.dp)
                                                        .clip(CircleShape)
                                                        .background(syncingColor),
                                            )
                                        }
                                        Text(
                                            text = "Actualizando estado…",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                AnimatedContent(
                                    targetState = state.viewMode == AppSettings.AGENTS_VIEW_GALLERY,
                                    transitionSpec = {
                                        fadeIn(animationSpec = tween(180)) togetherWith fadeOut(animationSpec = tween(140))
                                    },
                                    modifier = Modifier.weight(1f).fillMaxWidth().graphicsLayer { alpha = listAlpha },
                                    label = "agentsViewModeTransition",
                                ) { isGalleryMode ->
                                    Box(modifier = Modifier.fillMaxSize()) {
                                        LazyColumn(
                                            state = listState,
                                            contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp),
                                            verticalArrangement = Arrangement.spacedBy(if (isGalleryMode) 12.dp else 10.dp),
                                        ) {
                                            if (state.openPrompts.isNotEmpty() || state.failedAgents.isNotEmpty()) {
                                                item(key = "home-triage-banner") {
                                                    HomeTriageBanner(
                                                        openPrompts = state.openPrompts,
                                                        failedAgents = state.failedAgents,
                                                        agentsById = agentsById,
                                                        busyPromptId = busyPromptId,
                                                        onQuickAnswerPrompt = onQuickAnswerPrompt,
                                                        onOpenPrompt = onOpenPrompt,
                                                        onDeferPrompt = onDeferPrompt,
                                                        onOpenChat = onOpenChat,
                                                    )
                                                }
                                            }
                                            filteredGroups.forEach { g ->
                                                if (showGroupHeaders) {
                                                    stickyHeader(key = "h-${g.machine.machineId}") {
                                                        MachineHeader(g.machine)
                                                    }
                                                }
                                                if (isGalleryMode) {
                                                    val rows = g.agents.chunked(2)
                                                    items(
                                                        items = rows,
                                                        key = { row -> "g-${g.machine.machineId}-${row.first().agentId}" },
                                                    ) { rowAgents ->
                                                        Row(
                                                            modifier =
                                                                Modifier
                                                                    .fillMaxWidth()
                                                                    .padding(horizontal = 14.dp)
                                                                    .animateItem(),
                                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                        ) {
                                                            for (slot in 0 until 2) {
                                                                val agent = rowAgents.getOrNull(slot)
                                                                if (agent != null) {
                                                                    AgentGalleryTile(
                                                                        agent = agent,
                                                                        isCurrent = agent.agentId == selectedAgentId,
                                                                        openPrompt = state.openPromptsByAgent[agent.agentId],
                                                                        clockMsProvider = cardClockProvider,
                                                                        reducedMotion = reducedMotion,
                                                                        onClick = { onOpenChat(agent.agentId) },
                                                                        onOpenPrompt = onOpenPrompt,
                                                                        onLongClick = { onForget(agent.agentId) },
                                                                        pinned = agent.agentId in state.pinnedAgentIds,
                                                                        isDoneUnseen = agent.agentId in state.doneUnseenAgentIds,
                                                                        modifier = Modifier.weight(1f).height(186.dp),
                                                                    )
                                                                } else {
                                                                    Spacer(modifier = Modifier.weight(1f))
                                                                }
                                                            }
                                                        }
                                                    }
                                                } else if (groupByProject) {
                                                    val projectGroups = projectGroupsByMachine[g.machine.machineId].orEmpty()
                                                    projectGroups.forEach { pg ->
                                                        val groupKey = "${g.machine.machineId}:${pg.key}"
                                                        val isCollapsed = groupKey in collapsedProjectKeys
                                                        item(key = "proj-$groupKey") {
                                                            ProjectGroupHeader(
                                                                group = pg,
                                                                collapsed = isCollapsed,
                                                                onToggle = {
                                                                    collapsedProjectKeys =
                                                                        if (isCollapsed) {
                                                                            collapsedProjectKeys - groupKey
                                                                        } else {
                                                                            collapsedProjectKeys + groupKey
                                                                        }
                                                                },
                                                            )
                                                        }
                                                        if (!isCollapsed) {
                                                            items(pg.agents, key = { it.agentId }) { a ->
                                                                AgentCard(
                                                                    a = a,
                                                                    modifier = Modifier.animateItem(),
                                                                    canResume = g.machine.hostOnline,
                                                                    onClick = { onOpenChat(a.agentId) },
                                                                    onResume = { onResume(a, g.machine.name) },
                                                                    onForget = { onForget(a.agentId) },
                                                                    openPrompt = state.openPromptsByAgent[a.agentId],
                                                                    onOpenPrompt = onOpenPrompt,
                                                                    selected = a.agentId == selectedAgentId,
                                                                    pinned = a.agentId in state.pinnedAgentIds,
                                                                    onTogglePin = onTogglePin?.let { cb -> { cb(a.agentId) } },
                                                                    isDoneUnseen = a.agentId in state.doneUnseenAgentIds,
                                                                    onClickSubagent = { onOpenChat(a.agentId) },
                                                                )
                                                            }
                                                        }
                                                    }
                                                } else {
                                                    val activeAgents =
                                                        g.agents.filter { a ->
                                                            a.online &&
                                                                (
                                                                    a.status == AgentStatus.WORKING ||
                                                                        a.status == AgentStatus.COMPACTING ||
                                                                        a.status == AgentStatus.WAITING_INPUT ||
                                                                        a.openPromptCount > 0
                                                                )
                                                        }
                                                    val recentAgents =
                                                        g.agents.filterNot { a ->
                                                            a.online &&
                                                                (
                                                                    a.status == AgentStatus.WORKING ||
                                                                        a.status == AgentStatus.COMPACTING ||
                                                                        a.status == AgentStatus.WAITING_INPUT ||
                                                                        a.openPromptCount > 0
                                                                )
                                                        }
                                                    val splitActiveSection = activeAgents.isNotEmpty() && recentAgents.isNotEmpty()
                                                    if (splitActiveSection) {
                                                        item(key = "sec-active-${g.machine.machineId}") {
                                                            AgentsSectionDivider(
                                                                label = "EN EJECUCIÓN",
                                                                count = activeAgents.size,
                                                                accentColor =
                                                                    if (activeAgents.any {
                                                                            it.openPromptCount > 0 || it.status == AgentStatus.WAITING_INPUT
                                                                        }
                                                                    ) {
                                                                        semantic.warning
                                                                    } else {
                                                                        semantic.working
                                                                    },
                                                            )
                                                        }
                                                        items(activeAgents, key = { it.agentId }) { a ->
                                                            AgentCard(
                                                                a = a,
                                                                modifier = Modifier.animateItem(),
                                                                canResume = g.machine.hostOnline,
                                                                onClick = { onOpenChat(a.agentId) },
                                                                onResume = { onResume(a, g.machine.name) },
                                                                onForget = { onForget(a.agentId) },
                                                                openPrompt = state.openPromptsByAgent[a.agentId],
                                                                onOpenPrompt = onOpenPrompt,
                                                                selected = a.agentId == selectedAgentId,
                                                                pinned = a.agentId in state.pinnedAgentIds,
                                                                onTogglePin = onTogglePin?.let { cb -> { cb(a.agentId) } },
                                                                isDoneUnseen = a.agentId in state.doneUnseenAgentIds,
                                                                onClickSubagent = { onOpenChat(a.agentId) },
                                                            )
                                                        }
                                                        item(key = "sec-recent-${g.machine.machineId}") {
                                                            AgentsSectionDivider(
                                                                label = "RECIENTES",
                                                                count = recentAgents.size,
                                                                accentColor = null,
                                                                modifier = Modifier.padding(top = 6.dp),
                                                            )
                                                        }
                                                        items(recentAgents, key = { it.agentId }) { a ->
                                                            AgentCard(
                                                                a = a,
                                                                modifier = Modifier.animateItem(),
                                                                canResume = g.machine.hostOnline,
                                                                onClick = { onOpenChat(a.agentId) },
                                                                onResume = { onResume(a, g.machine.name) },
                                                                onForget = { onForget(a.agentId) },
                                                                openPrompt = state.openPromptsByAgent[a.agentId],
                                                                onOpenPrompt = onOpenPrompt,
                                                                selected = a.agentId == selectedAgentId,
                                                                pinned = a.agentId in state.pinnedAgentIds,
                                                                onTogglePin = onTogglePin?.let { cb -> { cb(a.agentId) } },
                                                                isDoneUnseen = a.agentId in state.doneUnseenAgentIds,
                                                                onClickSubagent = { onOpenChat(a.agentId) },
                                                            )
                                                        }
                                                    } else {
                                                        items(g.agents, key = { it.agentId }) { a ->
                                                            AgentCard(
                                                                a = a,
                                                                modifier = Modifier.animateItem(),
                                                                canResume = g.machine.hostOnline,
                                                                onClick = { onOpenChat(a.agentId) },
                                                                onResume = { onResume(a, g.machine.name) },
                                                                onForget = { onForget(a.agentId) },
                                                                openPrompt = state.openPromptsByAgent[a.agentId],
                                                                onOpenPrompt = onOpenPrompt,
                                                                selected = a.agentId == selectedAgentId,
                                                                pinned = a.agentId in state.pinnedAgentIds,
                                                                onTogglePin = onTogglePin?.let { cb -> { cb(a.agentId) } },
                                                                isDoneUnseen = a.agentId in state.doneUnseenAgentIds,
                                                                onClickSubagent = { onOpenChat(a.agentId) },
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        val bgColor = MaterialTheme.colorScheme.background
                                        Box(
                                            modifier =
                                                Modifier
                                                    .align(Alignment.BottomCenter)
                                                    .fillMaxWidth()
                                                    .height(26.dp)
                                                    .background(
                                                        Brush.verticalGradient(
                                                            listOf(Color.Transparent, bgColor),
                                                        ),
                                                    ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (onQuickSend != null && !state.isLoading) {
                val quickSendOnlineAgents =
                    remember(state.allAgents, state.selected) {
                        state.allAgents
                            .filter {
                                it.online &&
                                    (
                                        state.selected == AppSettings.ALL ||
                                            it.machineContext == state.selected ||
                                            it.machineId == state.selected
                                    )
                            }.sortedByDescending { it.lastSeenAt ?: 0L }
                    }
                HomeQuickSendBar(
                    onlineAgents = quickSendOnlineAgents,
                    canSpawn = state.canSpawn,
                    sending = quickSendBusy,
                    onQuickSend = onQuickSend,
                    onNewSessionWithDraft = { draftText ->
                        if (onNewAgentWithDraft != null) {
                            onNewAgentWithDraft(draftText)
                        } else {
                            onNewAgent()
                        }
                    },
                )
            }
        }
    }
}

internal fun shouldShowAgentsLoadingSkeleton(
    isLoading: Boolean,
    refreshing: Boolean,
    groupsEmpty: Boolean,
    conn: ConnState,
    expiredQuickTunnel: Boolean,
): Boolean =
    isLoading ||
        (groupsEmpty && refreshing) ||
        (groupsEmpty && conn is ConnState.Connecting && !expiredQuickTunnel)

internal fun shouldShowAgentsSyncingCue(
    groupsEmpty: Boolean,
    conn: ConnState,
    expiredQuickTunnel: Boolean,
): Boolean =
    !groupsEmpty &&
        !expiredQuickTunnel &&
        (conn is ConnState.Connecting || conn is ConnState.Disconnected)

@Composable
private fun AgentsSectionDivider(
    label: String,
    count: Int,
    accentColor: Color?,
    modifier: Modifier = Modifier,
) {
    val mono = LocalRpMonoFontFamily.current
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (accentColor != null) {
            Box(
                modifier =
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(accentColor),
            )
        }
        Text(
            text = "$label · $count",
            style =
                MaterialTheme.typography.labelSmall.copy(
                    fontFamily = mono,
                    letterSpacing = 0.9.sp,
                    fontSize = 10.5.sp,
                ),
            fontWeight = FontWeight.SemiBold,
            color = accentColor ?: MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
        )
    }
}

@Composable
private fun ProjectGroupHeader(
    group: ProjectAgentGroup,
    collapsed: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val mono = LocalRpMonoFontFamily.current
    val accent = projectAccentColor(group.name, MaterialTheme.colorScheme.primary)
    Surface(
        shape = RpShapes.small,
        color = surfaces.elevatedDeck,
        border = BorderStroke(1.dp, surfaces.hairline),
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 2.dp)
                .clip(RpShapes.small)
                .clickable(onClick = onToggle),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accent),
            )
            Text(
                text = group.name,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (group.needsYouCount > 0) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(semantic.warning),
                    )
                    Text(
                        text = "${group.needsYouCount}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = mono),
                        fontWeight = FontWeight.Bold,
                        color = semantic.warning,
                    )
                }
            }
            if (group.workingCount > 0) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(semantic.working),
                    )
                    Text(
                        text = "${group.workingCount}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = mono),
                        fontWeight = FontWeight.Bold,
                        color = semantic.working,
                    )
                }
            }
            Surface(
                shape = RpShapes.extraSmall,
                color = surfaces.activeCard,
            ) {
                Text(
                    text = "${group.agents.size}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = mono),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
            Icon(
                imageVector = if (collapsed) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                contentDescription = if (collapsed) "Expandir proyecto" else "Colapsar proyecto",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
