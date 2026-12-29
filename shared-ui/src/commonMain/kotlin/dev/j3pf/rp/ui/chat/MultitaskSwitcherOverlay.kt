package dev.j3pf.rp.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.ui.agents.WORKING_ORBIT_PERIOD_MS
import dev.j3pf.rp.ui.agents.cardOrbitPhase
import dev.j3pf.rp.ui.agents.inlinePromptBannerText
import dev.j3pf.rp.ui.agents.resolveAgentCardDisplayMetadata
import dev.j3pf.rp.ui.theme.LocalReducedMotion
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rememberIsAppForeground
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import dev.j3pf.rp.ui.util.LocalSearchHighlight
import dev.j3pf.rp.ui.util.formatInlinePreviewMarkdown
import dev.j3pf.rp.ui.util.highlightSearchQuery
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun MultitaskSwitcherOverlay(
    agents: List<AgentSummary>,
    currentAgentId: String,
    openPromptsByAgent: Map<String, Prompt>,
    groupingMode: MultitaskGroupingMode,
    onGroupingModeChange: (MultitaskGroupingMode) -> Unit,
    onSelectAgent: (String) -> Unit,
    onOpenPrompt: ((String) -> Unit)? = null,
    pinnedAgentIds: Set<String> = emptySet(),
    doneUnseenAgentIds: Set<String> = emptySet(),
    onDismiss: () -> Unit,
) {
    val currentAgent = remember(agents, currentAgentId) { agents.firstOrNull { it.agentId == currentAgentId } }
    val machineOptions = remember(agents) { buildMultitaskMachineOptions(agents) }
    val machineIds = remember(machineOptions) { machineOptions.map { it.machineId } }
    var selectedMachineId by remember {
        mutableStateOf(
            if (machineOptions.size == 1) machineOptions.first().machineId else null,
        )
    }
    val effectiveSelectedMachineId =
        remember(selectedMachineId, machineOptions) {
            reconcileSelectedMachineId(selectedMachineId, machineOptions)
        }
    LaunchedEffect(machineIds) {
        val reconciled = reconcileSelectedMachineId(selectedMachineId, machineOptions)
        if (reconciled != selectedMachineId) {
            selectedMachineId = reconciled
        }
    }
    var machineMenuExpanded by remember { mutableStateOf(false) }

    val pages =
        remember(agents, effectiveSelectedMachineId, groupingMode, pinnedAgentIds, doneUnseenAgentIds) {
            buildMultitaskPages(
                agents = agents,
                selectedMachineId = effectiveSelectedMachineId,
                mode = groupingMode,
                pageSize = 4,
                pinnedAgentIds = pinnedAgentIds,
                doneUnseenAgentIds = doneUnseenAgentIds,
            )
        }
    val initialPage =
        remember(pages, currentAgentId) {
            pages.indexOfFirst { p -> p.agents.any { it.agentId == currentAgentId } }.coerceAtLeast(0)
        }
    val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { pages.size.coerceAtLeast(1) })
    LaunchedEffect(effectiveSelectedMachineId, groupingMode, pages.size) {
        val target = pages.indexOfFirst { p -> p.agents.any { it.agentId == currentAgentId } }.coerceAtLeast(0)
        if (target < pagerState.pageCount && pagerState.currentPage != target) {
            pagerState.scrollToPage(target)
        }
    }

    val reducedMotion = LocalReducedMotion.current
    val isForeground = rememberIsAppForeground()
    val hasActiveCards =
        remember(pages, doneUnseenAgentIds) {
            pages.any { p ->
                p.agents.any { a ->
                    a.online &&
                        (
                            a.openPromptCount > 0 ||
                                a.status == AgentStatus.WAITING_INPUT ||
                                a.status == AgentStatus.WORKING ||
                                a.status == AgentStatus.COMPACTING ||
                                a.status == AgentStatus.DONE ||
                                (a.agentId in doneUnseenAgentIds && a.status != AgentStatus.ERROR)
                        )
                }
            }
        }
    val clockMs = remember { mutableLongStateOf(0L) }
    LaunchedEffect(hasActiveCards, reducedMotion, isForeground) {
        if (!hasActiveCards || reducedMotion || !isForeground) return@LaunchedEffect
        while (true) {
            delay(66L)
            clockMs.longValue += 66L
        }
    }

    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background.copy(alpha = 0.97f),
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                // Header: close + current agent pill + 1-tap Estado/Carpeta grouping toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        onClick = onDismiss,
                        shape = CircleShape,
                        color = surfaces.activeCard,
                        border = BorderStroke(1.dp, surfaces.hairline),
                    ) {
                        Box(
                            modifier = Modifier.size(38.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Cerrar multitask",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    Surface(
                        shape = RpShapes.large,
                        color = surfaces.activeCard,
                        border =
                            BorderStroke(
                                width = 1.dp,
                                brush = Brush.verticalGradient(listOf(surfaces.topHighlight, surfaces.hairline)),
                            ),
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text =
                                    currentAgent?.let {
                                        resolveAgentCardDisplayMetadata(it).displayTopic
                                    } ?: "Multitask",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text =
                                    currentAgent?.let {
                                        "${it.machineName.ifBlank { "PC" }} · ${folderNameOf(it)}"
                                    } ?: "${agents.size} sesiones",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Surface(
                        onClick = { onGroupingModeChange(groupingMode.toggled()) },
                        shape = RpShapes.pill,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector =
                                    if (groupingMode == MultitaskGroupingMode.FOLDER) {
                                        Icons.Filled.Folder
                                    } else {
                                        Icons.AutoMirrored.Filled.Sort
                                    },
                                contentDescription = "Cambiar agrupación",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            Text(
                                text = groupingMode.shortLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // 2x2 Paged live grid
                if (pages.isEmpty()) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "No hay agentes disponibles",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        pageSpacing = 12.dp,
                    ) { pageIdx ->
                        val page = pages[pageIdx]
                        val topRow = page.agents.take(2)
                        val bottomRow = page.agents.drop(2).take(2)
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            val clockProvider = remember(clockMs) { { clockMs.longValue } }
                            MultitaskGridRow(
                                agents = topRow,
                                currentAgentId = currentAgentId,
                                openPromptsByAgent = openPromptsByAgent,
                                pinnedAgentIds = pinnedAgentIds,
                                doneUnseenAgentIds = doneUnseenAgentIds,
                                clockMsProvider = clockProvider,
                                reducedMotion = reducedMotion,
                                onSelectAgent = { id ->
                                    onDismiss()
                                    if (id != currentAgentId) onSelectAgent(id)
                                },
                                onOpenPrompt =
                                    onOpenPrompt?.let { handler ->
                                        { promptId ->
                                            onDismiss()
                                            handler(promptId)
                                        }
                                    },
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                            )
                            MultitaskGridRow(
                                agents = bottomRow,
                                currentAgentId = currentAgentId,
                                openPromptsByAgent = openPromptsByAgent,
                                pinnedAgentIds = pinnedAgentIds,
                                doneUnseenAgentIds = doneUnseenAgentIds,
                                clockMsProvider = clockProvider,
                                reducedMotion = reducedMotion,
                                onSelectAgent = { id ->
                                    onDismiss()
                                    if (id != currentAgentId) onSelectAgent(id)
                                },
                                onOpenPrompt =
                                    onOpenPrompt?.let { handler ->
                                        { promptId ->
                                            onDismiss()
                                            handler(promptId)
                                        }
                                    },
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Floating bottom host pill + current page title + pagination dots (Rex style)
                val activeMachineOption =
                    machineOptions.firstOrNull { it.machineId == effectiveSelectedMachineId }
                        ?: machineOptions.firstOrNull()
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (activeMachineOption != null) {
                        Box {
                            Surface(
                                onClick = { if (machineOptions.size > 1) machineMenuExpanded = true },
                                shape = RpShapes.pill,
                                color = surfaces.activeCard,
                                border =
                                    BorderStroke(
                                        width = 1.dp,
                                        brush =
                                            Brush.verticalGradient(
                                                listOf(surfaces.topHighlight, surfaces.hairline),
                                            ),
                                    ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Computer,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = activeMachineOption.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (machineOptions.size > 1) {
                                        Icon(
                                            imageVector = Icons.Filled.UnfoldMore,
                                            contentDescription = "Cambiar PC",
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            DropdownMenu(
                                expanded = machineMenuExpanded,
                                onDismissRequest = { machineMenuExpanded = false },
                            ) {
                                machineOptions.forEach { opt ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = "${opt.label} (${opt.agentCount})",
                                                fontWeight =
                                                    if (opt.machineId == effectiveSelectedMachineId) {
                                                        FontWeight.Bold
                                                    } else {
                                                        FontWeight.Normal
                                                    },
                                            )
                                        },
                                        onClick = {
                                            selectedMachineId = opt.machineId
                                            machineMenuExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                    }

                    val currentPageTitle = pages.getOrNull(pagerState.currentPage)?.title
                    if (!currentPageTitle.isNullOrBlank()) {
                        Text(
                            text = currentPageTitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    if (pages.size > 1) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            repeat(pages.size) { index ->
                                val selected = index == pagerState.currentPage
                                Box(
                                    modifier =
                                        Modifier
                                            .size(if (selected) 8.dp else 6.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (selected) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.outlineVariant
                                                },
                                            ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MultitaskGridRow(
    agents: List<AgentSummary>,
    currentAgentId: String,
    openPromptsByAgent: Map<String, Prompt>,
    pinnedAgentIds: Set<String> = emptySet(),
    doneUnseenAgentIds: Set<String> = emptySet(),
    clockMsProvider: () -> Long,
    reducedMotion: Boolean,
    onSelectAgent: (String) -> Unit,
    onOpenPrompt: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (slot in 0 until 2) {
            val agent = agents.getOrNull(slot)
            if (agent != null) {
                AgentGalleryTile(
                    agent = agent,
                    isCurrent = agent.agentId == currentAgentId,
                    openPrompt = openPromptsByAgent[agent.agentId],
                    clockMsProvider = clockMsProvider,
                    reducedMotion = reducedMotion,
                    onClick = { onSelectAgent(agent.agentId) },
                    onOpenPrompt = onOpenPrompt,
                    pinned = agent.agentId in pinnedAgentIds,
                    isDoneUnseen = agent.agentId in doneUnseenAgentIds,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            } else {
                Spacer(modifier = Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

private fun galleryLauncherAccent(launcher: String?): Color =
    when (launcher?.lowercase()) {
        "claude", "claude-code" -> Color(0xFFF97316)
        "codex" -> Color(0xFFFACC15)
        "agy" -> Color(0xFFA78BFA)
        "gemini" -> Color(0xFF38BDF8)
        "opencode" -> Color(0xFF34D399)
        else -> Color(0xFF60A5FA)
    }

internal fun galleryLauncherGlyph(launcher: String?): String =
    when (launcher?.lowercase()) {
        "agy" -> "✦"
        "pi", "gentle-shell", "gentle-shell-desktop", "gentle-shell-server" -> "π"
        "claude", "claude-code" -> "✳"
        "codex" -> "⌘"
        "gemini" -> "✧"
        "opencode" -> ">_"
        else -> launcher?.take(2)?.uppercase()?.ifBlank { "π" } ?: "π"
    }

internal fun stripRedundantLauncherSuffix(
    topic: String,
    launcher: String?,
): String {
    val cleanLauncher = launcher?.trim().orEmpty()
    if (cleanLauncher.isEmpty()) return topic
    val suffix = " ($cleanLauncher)"
    return if (topic.endsWith(suffix, ignoreCase = true) && topic.length > suffix.length) {
        topic.dropLast(suffix.length).trim()
    } else {
        topic
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AgentGalleryTile(
    agent: AgentSummary,
    isCurrent: Boolean,
    openPrompt: Prompt?,
    clockMsProvider: () -> Long,
    reducedMotion: Boolean,
    onClick: () -> Unit,
    onOpenPrompt: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    pinned: Boolean = false,
    isDoneUnseen: Boolean = false,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant
    val accentColor = MaterialTheme.colorScheme.primary
    val isWorking = (agent.status == AgentStatus.WORKING || agent.status == AgentStatus.COMPACTING) && agent.online
    val isWaiting = (agent.openPromptCount > 0 || agent.status == AgentStatus.WAITING_INPUT) && agent.online
    val isDone =
        agent.online &&
            (agent.status == AgentStatus.DONE || (isDoneUnseen && !isWorking && !isWaiting && agent.status != AgentStatus.ERROR))

    val statusColor =
        when {
            !agent.online -> mutedColor
            isWaiting -> semantic.warning
            isWorking -> semantic.working
            agent.status == AgentStatus.ERROR -> semantic.danger
            isDone -> semantic.success
            else -> mutedColor
        }

    val useNeonOrbit = isWorking && !reducedMotion && !isCurrent
    val usePulsingBorder = !useNeonOrbit && !isCurrent && !reducedMotion && (isWaiting || isWorking || isDone)
    val cardContainerColor =
        if (isCurrent || isWorking || isWaiting) {
            surfaces.activeCard
        } else {
            surfaces.idleCard
        }
    val cardBorder =
        when {
            useNeonOrbit || usePulsingBorder -> null
            isCurrent ->
                BorderStroke(
                    width = 1.5.dp,
                    brush =
                        Brush.verticalGradient(
                            listOf(
                                surfaces.topHighlight,
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                                surfaces.hairline,
                            ),
                        ),
                )
            isWaiting || isWorking || isDone -> BorderStroke(1.5.dp, statusColor.copy(alpha = 0.65f))
            else -> BorderStroke(1.dp, surfaces.hairline)
        }
    val neonOrbitModifier =
        when {
            useNeonOrbit ->
                Modifier.drawWithCache {
                    if (size.minDimension <= 0f) {
                        return@drawWithCache onDrawWithContent { drawContent() }
                    }
                    val radius = (maxOf(size.width, size.height) * 0.62f).coerceAtLeast(1f)
                    val corner = CornerRadius(16.dp.toPx(), 16.dp.toPx())
                    val glowStroke = Stroke(width = 3.5.dp.toPx())
                    val coreStroke = Stroke(width = 1.6.dp.toPx())
                    val glowBrush =
                        Brush.radialGradient(
                            colors =
                                listOf(
                                    Color(0xFF00E5FF).copy(alpha = 0.40f),
                                    Color(0xFF7C4DFF).copy(alpha = 0.22f),
                                    Color.Transparent,
                                ),
                            center = Offset.Zero,
                            radius = (radius * 1.1f).coerceAtLeast(1f),
                        )
                    val coreBrush =
                        Brush.radialGradient(
                            colors =
                                listOf(
                                    Color(0xFFFFFFFF),
                                    Color(0xFF00E5FF),
                                    Color(0xFF818CF8),
                                    Color(0xFF00B0FF).copy(alpha = 0.18f),
                                ),
                            center = Offset.Zero,
                            radius = radius,
                        )
                    onDrawWithContent {
                        drawContent()
                        val orbit = cardOrbitPhase(clockMsProvider(), WORKING_ORBIT_PERIOD_MS)
                        val angle = orbit * 2.0 * PI
                        val cx = size.width * 0.5f + cos(angle).toFloat() * size.width * 0.55f
                        val cy = size.height * 0.5f + sin(angle).toFloat() * size.height * 0.55f
                        drawRoundRect(
                            color = statusColor.copy(alpha = 0.26f),
                            cornerRadius = corner,
                            style = Stroke(width = 1.dp.toPx()),
                        )
                        translate(left = cx, top = cy) {
                            drawRoundRect(
                                brush = glowBrush,
                                topLeft = Offset(-cx, -cy),
                                size = size,
                                cornerRadius = corner,
                                style = glowStroke,
                            )
                            drawRoundRect(
                                brush = coreBrush,
                                topLeft = Offset(-cx, -cy),
                                size = size,
                                cornerRadius = corner,
                                style = coreStroke,
                            )
                        }
                    }
                }

            usePulsingBorder ->
                Modifier.drawWithCache {
                    val corner = CornerRadius(16.dp.toPx(), 16.dp.toPx())
                    val borderStroke = Stroke(width = 1.5.dp.toPx())
                    val periodMs =
                        when {
                            isDone -> 5200.0
                            isWaiting -> 2400.0
                            else -> 3400.0
                        }
                    val periodLong = periodMs.toLong()
                    onDrawWithContent {
                        drawContent()
                        val wave = (0.5 + 0.5 * sin(2.0 * PI * (clockMsProvider() % periodLong) / periodMs)).toFloat()
                        val alpha = 0.35f + 0.55f * wave
                        drawRoundRect(
                            color = statusColor.copy(alpha = alpha),
                            cornerRadius = corner,
                            style = borderStroke,
                        )
                    }
                }

            else -> Modifier
        }

    val meta = remember(agent) { resolveAgentCardDisplayMetadata(agent) }
    val launcherLabel = agent.launcher?.takeIf { it.isNotBlank() } ?: "pi"
    val launcherAccent = galleryLauncherAccent(launcherLabel)
    val launcherGlyph = galleryLauncherGlyph(launcherLabel)
    val projectTitle =
        if (agent.redacted) {
            "Sesión oculta"
        } else {
            meta.folder?.takeIf { it.isNotBlank() } ?: stripRedundantLauncherSuffix(meta.displayTopic, agent.launcher)
        }
    val cleanTopic = stripRedundantLauncherSuffix(meta.displayTopic, agent.launcher)
    val secondarySubtitle =
        when {
            agent.redacted -> "contenido oculto"
            !cleanTopic.equals(projectTitle, ignoreCase = true) -> cleanTopic
            !agent.gitBranch.isNullOrBlank() -> "⎇ ${agent.gitBranch}"
            !agent.online -> "desconectado"
            else -> launcherLabel
        }
    val modelShort =
        if (agent.redacted) {
            null
        } else {
            agent.model?.label?.takeIf {
                it.isNotBlank() && it != "default" && it != "antigravity" && it != agent.launcher
            }
        }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Dark Precision mini-terminal preview window
        Surface(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RpShapes.medium)
                    .then(neonOrbitModifier)
                    .combinedClickable(
                        onClick = onClick,
                        onLongClick = onLongClick,
                    ),
            shape = RpShapes.medium,
            color = cardContainerColor,
            border = cardBorder,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                val oscProgress = agent.progress?.takeIf { agent.online && it in 0..100 }
                // Mini terminal top bar: status dot + branch/status + port/context telemetry
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .background(surfaces.insetBlock)
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(statusColor),
                    )
                    if (pinned) {
                        Text(
                            text = "★",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = semantic.warning,
                        )
                    }
                    val headerText =
                        when {
                            !agent.redacted && !agent.gitBranch.isNullOrBlank() -> agent.gitBranch!!
                            !agent.online -> "offline"
                            isWaiting -> "esperando"
                            isWorking -> "working"
                            isDone -> "listo"
                            else -> "idle"
                        }
                    val galleryQuery = LocalSearchHighlight.current.query
                    Text(
                        text = remember(headerText, galleryQuery) { highlightSearchQuery(headerText, galleryQuery) },
                        fontFamily = monoFont,
                        fontSize = 9.sp,
                        color = mutedColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    val firstPort = if (!agent.redacted && agent.online) agent.devPorts.firstOrNull() else null
                    val isWorktree =
                        !agent.redacted &&
                            dev.j3pf.rp.protocol
                                .isManagedWorktreePath(agent.cwd)
                    val ctxPct = agent.contextPercent
                    if (isWorktree) {
                        Text(
                            text = "wt",
                            fontFamily = monoFont,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = accentColor,
                            maxLines = 1,
                        )
                    }
                    if (oscProgress != null) {
                        Text(
                            text = "$oscProgress%",
                            fontFamily = monoFont,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = accentColor,
                            maxLines = 1,
                        )
                    } else if (firstPort != null) {
                        Text(
                            text = ":${firstPort.port}",
                            fontFamily = monoFont,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = accentColor,
                            maxLines = 1,
                        )
                    } else if (ctxPct != null && ctxPct > 0) {
                        Text(
                            text = "$ctxPct%",
                            fontFamily = monoFont,
                            fontSize = 9.sp,
                            color = mutedColor,
                            maxLines = 1,
                        )
                    }
                }

                if (oscProgress != null) {
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { oscProgress / 100f },
                        modifier = Modifier.fillMaxWidth().height(2.5.dp),
                        color = accentColor,
                        trackColor = surfaces.hairline,
                    )
                } else {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(surfaces.hairline),
                    )
                }

                // Mini terminal body
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (openPrompt != null) {
                        val promptTint =
                            if (openPrompt.danger.equals("high", ignoreCase = true)) {
                                semantic.danger
                            } else {
                                semantic.warning
                            }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = promptTint.copy(alpha = 0.18f),
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable {
                                        val handler = onOpenPrompt
                                        if (handler != null) handler(openPrompt.promptId) else onClick()
                                    },
                        ) {
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .drawBehind {
                                            drawRect(
                                                color = promptTint,
                                                topLeft = Offset.Zero,
                                                size = Size(width = 2.5.dp.toPx(), height = size.height),
                                            )
                                        }.padding(start = 7.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "⚠",
                                    fontSize = 9.5.sp,
                                    color = promptTint,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = inlinePromptBannerText(openPrompt, agent.redacted),
                                    fontSize = 9.5.sp,
                                    lineHeight = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = promptTint,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    val activeTask = meta.activeTask
                    if (!activeTask.isNullOrBlank()) {
                        Text(
                            text = "▶ $activeTask",
                            fontFamily = monoFont,
                            fontSize = 9.5.sp,
                            lineHeight = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = accentColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    val previewText =
                        when {
                            agent.redacted -> "contenido oculto"
                            !agent.lastMessagePreview.isNullOrBlank() -> agent.lastMessagePreview!!
                            !agent.online -> "Sesión desconectada"
                            isWorking -> "Procesando..."
                            else -> "Listo para instrucciones"
                        }
                    val previewQuery = LocalSearchHighlight.current.query
                    val boldColor = MaterialTheme.colorScheme.onSurface
                    val codeBgColor = surfaces.insetBlock
                    val formattedPreview =
                        remember(previewText, agent.redacted, previewQuery, boldColor, accentColor, codeBgColor) {
                            if (agent.redacted || agent.lastMessagePreview.isNullOrBlank()) {
                                AnnotatedString(previewText)
                            } else {
                                highlightSearchQuery(
                                    annotated =
                                        formatInlinePreviewMarkdown(
                                            raw = previewText,
                                            boldColor = boldColor,
                                            codeColor = accentColor,
                                            codeBgColor = codeBgColor,
                                        ),
                                    query = previewQuery,
                                )
                            }
                        }
                    Text(
                        text = formattedPreview,
                        fontFamily = monoFont,
                        fontSize = 9.5.sp,
                        lineHeight = 12.5.sp,
                        color =
                            if (agent.redacted || agent.lastMessagePreview.isNullOrBlank()) {
                                mutedColor
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        maxLines = if (openPrompt != null) 4 else 6,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }

                if (!modelShort.isNullOrBlank()) {
                    Text(
                        text = modelShort,
                        fontFamily = monoFont,
                        fontSize = 8.5.sp,
                        color = mutedColor.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 5.dp),
                    )
                }
            }
        }

        // Compact footer below the dark preview window (Rex style: project-first)
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp)
                    .clickable(onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(launcherAccent.copy(alpha = 0.20f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = launcherGlyph,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = launcherAccent,
                    maxLines = 1,
                )
            }
            val footerQuery = LocalSearchHighlight.current.query
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = remember(projectTitle, footerQuery) { highlightSearchQuery(projectTitle, footerQuery) },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = remember(secondarySubtitle, footerQuery) { highlightSearchQuery(secondarySubtitle, footerQuery) },
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (isCurrent) {
                Box(
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "Actual",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            } else if (agent.openPromptCount > 0) {
                Box(
                    modifier =
                        Modifier
                            .clip(CircleShape)
                            .background(semantic.warning)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = "${agent.openPromptCount}",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = semantic.onWarning,
                    )
                }
            }
        }
    }
}
