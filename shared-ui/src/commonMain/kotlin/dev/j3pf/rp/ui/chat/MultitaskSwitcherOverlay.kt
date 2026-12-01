package dev.j3pf.rp.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.ui.agents.inlinePromptBannerText
import dev.j3pf.rp.ui.agents.resolveAgentCardDisplayMetadata
import dev.j3pf.rp.ui.theme.LocalReducedMotion
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rememberIsAppForeground
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import kotlinx.coroutines.delay
import kotlin.math.PI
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
        remember(agents, effectiveSelectedMachineId, groupingMode) {
            buildMultitaskPages(
                agents = agents,
                selectedMachineId = effectiveSelectedMachineId,
                mode = groupingMode,
                pageSize = 4,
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
        remember(pages) {
            pages.any { p ->
                p.agents.any { a ->
                    a.online &&
                        (
                            a.openPromptCount > 0 ||
                                a.status == AgentStatus.WAITING_INPUT ||
                                a.status == AgentStatus.WORKING ||
                                a.status == AgentStatus.COMPACTING ||
                                a.status == AgentStatus.DONE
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

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background.copy(alpha = 0.96f),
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
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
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
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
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
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Surface(
                        onClick = { onGroupingModeChange(groupingMode.toggled()) },
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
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
                            MultitaskGridRow(
                                agents = topRow,
                                currentAgentId = currentAgentId,
                                openPromptsByAgent = openPromptsByAgent,
                                clockMs = clockMs.longValue,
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
                                clockMs = clockMs.longValue,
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
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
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
    clockMs: Long,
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
                MultitaskAgentTile(
                    agent = agent,
                    isCurrent = agent.agentId == currentAgentId,
                    openPrompt = openPromptsByAgent[agent.agentId],
                    clockMs = clockMs,
                    reducedMotion = reducedMotion,
                    onClick = { onSelectAgent(agent.agentId) },
                    onOpenPrompt = onOpenPrompt,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            } else {
                Spacer(modifier = Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun MultitaskAgentTile(
    agent: AgentSummary,
    isCurrent: Boolean,
    openPrompt: Prompt?,
    clockMs: Long,
    reducedMotion: Boolean,
    onClick: () -> Unit,
    onOpenPrompt: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val isWorking = (agent.status == AgentStatus.WORKING || agent.status == AgentStatus.COMPACTING) && agent.online
    val isWaiting = (agent.openPromptCount > 0 || agent.status == AgentStatus.WAITING_INPUT) && agent.online
    val isDone = agent.status == AgentStatus.DONE && agent.online

    val statusColor =
        when {
            !agent.online -> MaterialTheme.colorScheme.outline
            isWaiting -> semantic.warning
            isWorking -> semantic.working
            agent.status == AgentStatus.ERROR -> semantic.danger
            isDone -> semantic.success
            else -> MaterialTheme.colorScheme.outline
        }

    val pulseAlpha =
        if (reducedMotion || (!isWorking && !isWaiting && !isDone)) {
            if (isCurrent) 0.90f else 0.30f
        } else {
            val periodMs = if (isDone) 3600.0 else 1800.0
            val wave = (0.5 + 0.5 * sin(2.0 * PI * (clockMs % periodMs.toLong()) / periodMs)).toFloat()
            0.35f + 0.55f * wave
        }

    val borderColor =
        when {
            isWaiting || isWorking || isDone -> statusColor.copy(alpha = pulseAlpha)
            isCurrent -> MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        }
    val borderWidth = if (isCurrent || isWaiting || isWorking) 1.5.dp else 1.dp
    val meta = remember(agent) { resolveAgentCardDisplayMetadata(agent) }

    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RpShapes.large,
        color = surfaces.elevatedDeck,
        border = BorderStroke(borderWidth, borderColor),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Mini live preview surface
            Surface(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                shape = RpShapes.small,
                color = surfaces.insetBlock,
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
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
                            color = promptTint.copy(alpha = 0.16f),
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
                                    fontSize = 10.sp,
                                    color = promptTint,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = inlinePromptBannerText(openPrompt, agent.redacted),
                                    fontSize = 10.sp,
                                    lineHeight = 13.sp,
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
                            fontSize = 10.sp,
                            lineHeight = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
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
                    Text(
                        text = previewText,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        color =
                            if (agent.redacted || agent.lastMessagePreview.isNullOrBlank()) {
                                MaterialTheme.colorScheme.outline
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
                            },
                        maxLines = if (openPrompt != null) 4 else 7,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Footer: status dot + title + folder/launcher
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(statusColor),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = meta.displayTopic,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = agent.launcher ?: "pi",
                            fontSize = 10.sp,
                            color = statusColor,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                        Text(
                            text = "· ${folderNameOf(agent)}",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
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
                            color = Color.Black,
                        )
                    }
                }
            }
        }
    }
}
