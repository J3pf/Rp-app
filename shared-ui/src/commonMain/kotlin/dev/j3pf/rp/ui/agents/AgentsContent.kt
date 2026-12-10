package dev.j3pf.rp.ui.agents

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.repo.AppSettings
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.MachineSummary
import dev.j3pf.rp.ui.chat.AgentGalleryTile
import dev.j3pf.rp.ui.components.ALL_MACHINES
import dev.j3pf.rp.ui.components.AgentSkeletonList
import dev.j3pf.rp.ui.components.AppHeader
import dev.j3pf.rp.ui.components.ColorDot
import dev.j3pf.rp.ui.components.ConnectionBanner
import dev.j3pf.rp.ui.components.EmptyState
import dev.j3pf.rp.ui.components.MachineSelectionMenu
import dev.j3pf.rp.ui.components.QuotaDynamicIsland
import dev.j3pf.rp.ui.components.SurfaceCard
import dev.j3pf.rp.ui.components.horizontalEdgeFade
import dev.j3pf.rp.ui.components.resolveMachineHeroState
import dev.j3pf.rp.ui.theme.LocalReducedMotion
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rememberIsAppForeground
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import dev.j3pf.rp.ui.util.LocalSearchHighlight
import dev.j3pf.rp.ui.util.SearchHighlightState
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
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "SESIONES",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    shape = RpShapes.pill,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                ) {
                    Text(
                        text = "$totalCount",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
                    )
                }
            }

            val filterScrollState = rememberScrollState()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier =
                        Modifier
                            .weight(1f, fill = false)
                            .horizontalEdgeFade(scrollState = filterScrollState, length = 14.dp)
                            .horizontalScroll(filterScrollState),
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
                            shape = RpShapes.pill,
                            color =
                                if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f)
                                },
                            border =
                                if (isSelected) {
                                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                                } else {
                                    null
                                },
                            modifier =
                                Modifier
                                    .clip(RpShapes.pill)
                                    .clickable { onSelectFilter(filter) },
                        ) {
                            Text(
                                text = filter.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color =
                                    if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onToggleSearch,
                    modifier = Modifier.size(36.dp),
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

/** Cabecera unificada de control: selector de máquina y métricas en vivo en una sola tarjeta. */
@Composable
private fun AgentsControlDeck(
    machines: List<MachineSummary>,
    agents: List<AgentSummary>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val singleMachine = machines.singleOrNull()
    val activeMachine =
        when {
            selected == ALL_MACHINES && singleMachine != null -> singleMachine
            else -> machines.firstOrNull { it.machineId == selected }
        }
    val primaryColor = MaterialTheme.colorScheme.primary
    val heroState =
        remember(machines, agents, selected, primaryColor) {
            resolveMachineHeroState(machines, agents, selected, primaryColor)
        }
    val surfaces = MaterialTheme.colorScheme.rpSurfaces

    Box(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)) {
        SurfaceCard(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth(),
            shape = RpShapes.card,
            color = surfaces.elevatedDeck,
            tonalElevation = 2.dp,
            border = BorderStroke(1.dp, heroState.selectedColor.copy(alpha = 0.36f)),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Surface(
                    shape = RpShapes.small,
                    color = heroState.selectedColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, heroState.selectedColor.copy(alpha = 0.35f)),
                    modifier = Modifier.size(28.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Computer,
                            contentDescription = null,
                            tint = heroState.selectedColor,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = heroState.selectedTitle,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (activeMachine?.hostOnline == true) {
                            Surface(
                                shape = RpShapes.extraSmall,
                                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.70f),
                            ) {
                                Text(
                                    text = "rp-host ✓",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = heroState.selectedSubtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Surface(
                    shape = RpShapes.small,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, surfaces.hairline),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (machines.size > 1) {
                            Text(
                                text = "PC",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(
                            imageVector = Icons.Filled.ArrowDropDown,
                            contentDescription = "Desplegar máquinas",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            HorizontalDivider(color = surfaces.hairline)

            AgentsHeroStatsRow(
                agents = agents,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
            )
        }

        MachineSelectionMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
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
    bottomBar: @Composable () -> Unit = {
        QuotaDynamicIsland(
            machines = state.machines,
            selectedMachineId = if (state.selected == AppSettings.ALL) null else state.selected,
        )
    },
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
    onTogglePin: ((String) -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    expiredQuickTunnel: Boolean = false,
    onRepair: (() -> Unit)? = null,
) {
    val isFabExpanded by remember {
        derivedStateOf { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 40 }
    }
    var quickFilter by rememberSaveable { mutableStateOf(SessionQuickFilter.ALL) }
    var searchActive by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    val filteredGroups =
        remember(state.groups, quickFilter, searchQuery) {
            filterAgentGroups(state.groups, quickFilter, searchQuery)
        }

    val totalVisibleAgents = remember(filteredGroups) { filteredGroups.sumOf { it.agents.size } }
    val hasAgy = remember(state.allAgents) { state.allAgents.any { it.launcher?.lowercase()?.trim() == "agy" } }
    val hasPi = remember(state.allAgents) { state.allAgents.any { it.isNativePiSession() } }
    val hasClaude = remember(state.allAgents) { state.allAgents.any { it.isClaudeSession() } }
    val hasCodex = remember(state.allAgents) { state.allAgents.any { it.isCodexSession() } }
    val reducedMotion = LocalReducedMotion.current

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
        floatingActionButton = {
            if (state.groups.isNotEmpty() || !state.canSpawn) {
                val isGalleryMode = state.viewMode == AppSettings.AGENTS_VIEW_GALLERY
                ExtendedFloatingActionButton(
                    onClick = onNewAgent,
                    expanded = isFabExpanded && !isGalleryMode,
                    shape = RpShapes.pill,
                    icon = { Icon(Icons.Filled.Add, contentDescription = "Nuevo agente") },
                    text = { Text("Nuevo agente", fontWeight = FontWeight.Bold) },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                )
            }
        },
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .padding(padding)
                    .fillMaxSize(),
        ) {
            ConnectionBanner(
                state = conn,
                expiredQuickTunnel = expiredQuickTunnel,
                onRepair = onRepair,
            )

            AppHeader(
                greeting = "",
                title = "Tus Agentes",
                trailing =
                    if (onOpenArchived != null) {
                        {
                            Surface(
                                onClick = onOpenArchived,
                                modifier = Modifier.defaultMinSize(minHeight = 36.dp),
                                shape = RpShapes.pill,
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.rpSurfaces.hairline),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Inventory2,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Text(
                                        text = "Archivados",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    } else {
                        null
                    },
            )

            AgentsControlDeck(
                machines = state.machines,
                agents = state.allAgents,
                selected = state.selected,
                onSelect = onSelect,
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
                )
            }

            PullToRefreshBox(
                isRefreshing = state.refreshing && !reducedMotion,
                onRefresh = onRefresh,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                when {
                    (state.isLoading || (state.refreshing && state.groups.isEmpty())) -> {
                        AgentSkeletonList(
                            count = 3,
                            modifier = Modifier.padding(top = 8.dp),
                        )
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
                        val hasDoneCardAnim =
                            remember(filteredGroups) {
                                filteredGroups.any { g ->
                                    g.agents.any { a -> a.online && a.status == AgentStatus.DONE }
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
                        LaunchedEffect(cardFrameMs) {
                            val stepMs = cardFrameMs ?: return@LaunchedEffect
                            while (true) {
                                delay(stepMs)
                                cardClockMs.longValue += stepMs
                            }
                        }
                        val searchHighlightState = remember(searchQuery) { SearchHighlightState(query = searchQuery.trim()) }
                        CompositionLocalProvider(
                            LocalCardAnimationClockMs provides cardClockMs,
                            LocalSearchHighlight provides searchHighlightState,
                        ) {
                            AnimatedContent(
                                targetState = state.viewMode == AppSettings.AGENTS_VIEW_GALLERY,
                                transitionSpec = {
                                    fadeIn(animationSpec = tween(180)) togetherWith fadeOut(animationSpec = tween(140))
                                },
                                label = "agentsViewModeTransition",
                            ) { isGalleryMode ->
                                LazyColumn(
                                    state = listState,
                                    contentPadding = PaddingValues(top = 4.dp, bottom = 104.dp),
                                    verticalArrangement = Arrangement.spacedBy(if (isGalleryMode) 12.dp else 6.dp),
                                ) {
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
                                                                clockMs = cardClockMs.longValue,
                                                                reducedMotion = reducedMotion,
                                                                onClick = { onOpenChat(agent.agentId) },
                                                                onOpenPrompt = onOpenPrompt,
                                                                onLongClick = { onForget(agent.agentId) },
                                                                pinned = agent.agentId in state.pinnedAgentIds,
                                                                modifier = Modifier.weight(1f).height(186.dp),
                                                            )
                                                        } else {
                                                            Spacer(modifier = Modifier.weight(1f))
                                                        }
                                                    }
                                                }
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
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
