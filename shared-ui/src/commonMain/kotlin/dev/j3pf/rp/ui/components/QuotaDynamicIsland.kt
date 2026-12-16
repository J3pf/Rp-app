package dev.j3pf.rp.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.protocol.MachineQuota
import dev.j3pf.rp.protocol.MachineSummary
import dev.j3pf.rp.protocol.QuotaWindow
import dev.j3pf.rp.ui.theme.LocalReducedMotion
import dev.j3pf.rp.ui.theme.RpMotion
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import dev.j3pf.rp.ui.util.currentTimeMillis
import dev.j3pf.rp.ui.util.parseColor
import dev.j3pf.rp.ui.util.parseIsoEpochSeconds
import kotlin.math.roundToInt

/** Filters out unconfigured providers and orders healthy quotas with windows ahead of errored ones. */
internal fun prioritizedConfiguredQuotas(quotas: List<MachineQuota>?): List<MachineQuota> =
    quotas
        .orEmpty()
        .filterNot { it.notConfigured }
        .sortedBy { quota ->
            when {
                quota.ok && quota.windows.isNotEmpty() -> 0
                quota.ok -> 1
                else -> 2
            }
        }

/** Compact, optional quota island. Machines without a configured provider are omitted entirely. */
@Composable
fun QuotaDynamicIsland(
    machines: List<MachineSummary>,
    modifier: Modifier = Modifier,
    selectedMachineId: String? = null,
) {
    val machinesWithQuotas =
        remember(machines) {
            machines.mapNotNull { machine ->
                val configured = prioritizedConfiguredQuotas(machine.quotas)
                configured.takeIf { it.isNotEmpty() }?.let { machine to it }
            }
        }
    if (machinesWithQuotas.isEmpty()) return

    val machineIds = remember(machinesWithQuotas) { machinesWithQuotas.map { it.first.machineId } }
    val selectedPage = machineIds.indexOf(selectedMachineId).takeIf { it >= 0 } ?: 0
    val pagerState = rememberPagerState(initialPage = selectedPage, pageCount = { machinesWithQuotas.size })
    var selectedQuota by remember { mutableStateOf<SelectedQuota?>(null) }
    var collapsed by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(machineIds, selectedMachineId) {
        val targetPage = machineIds.indexOf(selectedMachineId)
        if (targetPage >= 0 && targetPage != pagerState.currentPage) {
            pagerState.animateScrollToPage(targetPage)
        }
    }

    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (collapsed) {
            val (machine, quotas) = machinesWithQuotas[pagerState.currentPage.coerceIn(0, machinesWithQuotas.lastIndex)]
            val accentColor = parseColor(machine.color)
            Surface(
                onClick = { collapsed = false },
                shape = RpShapes.pill,
                color = MaterialTheme.colorScheme.rpSurfaces.elevatedDeck,
                border = BorderStroke(1.dp, accentColor.copy(alpha = 0.28f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ColorDot(accentColor, size = 6)
                    Text(
                        text = "Cuotas (${quotas.size}) ▴",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth(),
                key = { page -> machineIds[page] },
                pageSpacing = 8.dp,
            ) { page ->
                val (machine, quotas) = machinesWithQuotas[page]
                QuotaMachinePill(
                    machine = machine,
                    quotas = quotas,
                    modifier = Modifier.fillMaxWidth(),
                    onMachineClick = { collapsed = true },
                    onQuotaClick = { quota -> selectedQuota = SelectedQuota(machine, quota) },
                )
            }

            if (machinesWithQuotas.size > 1) {
                Row(
                    modifier = Modifier.padding(top = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    machinesWithQuotas.indices.forEach { page ->
                        Box(
                            Modifier
                                .size(if (pagerState.currentPage == page) 6.dp else 5.dp)
                                .clip(CircleShape)
                                .background(
                                    if (pagerState.currentPage == page) {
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

    selectedQuota?.let { selection ->
        QuotaDetailSheet(
            machine = selection.machine,
            quota = selection.quota,
            onDismiss = { selectedQuota = null },
        )
    }
}

/** Compact horizontal quota strip embedded inside the Host Command Card (no duplicated machine chrome). */
@Composable
fun HostQuotasInlineStrip(
    machines: List<MachineSummary>,
    selectedMachineId: String?,
    modifier: Modifier = Modifier,
) {
    val machinesWithQuotas =
        remember(machines, selectedMachineId) {
            machines.mapNotNull { m ->
                val quotas =
                    prioritizedConfiguredQuotas(m.quotas)
                        .takeIf { it.isNotEmpty() }
                        ?: return@mapNotNull null
                if (selectedMachineId != null && m.machineId != selectedMachineId) return@mapNotNull null
                m to quotas
            }
        }
    if (machinesWithQuotas.isEmpty()) return

    var selectedQuota by remember { mutableStateOf<SelectedQuota?>(null) }
    val scrollState = rememberScrollState()
    val stripSurface = MaterialTheme.colorScheme.rpSurfaces.elevatedDeck

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .horizontalEdgeFade(scrollState = scrollState, edgeColor = stripSurface, length = 14.dp)
                .horizontalScroll(scrollState),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        machinesWithQuotas.forEach { (machine, quotas) ->
            if (machinesWithQuotas.size > 1) {
                Text(
                    text = machine.name,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.padding(end = 2.dp),
                )
            }
            quotas.forEach { quota ->
                QuotaProviderPill(
                    quota = quota,
                    onClick = { selectedQuota = SelectedQuota(machine, quota) },
                )
            }
        }
    }

    selectedQuota?.let { selection ->
        QuotaDetailSheet(
            machine = selection.machine,
            quota = selection.quota,
            onDismiss = { selectedQuota = null },
        )
    }
}

/** Compact live quota status micro-dots shown beside the Host chevron when quotas are collapsed. */
@Composable
fun HostQuotaMicroDots(
    machines: List<MachineSummary>,
    selectedMachineId: String?,
    modifier: Modifier = Modifier,
) {
    val quotas =
        remember(machines, selectedMachineId) {
            prioritizedConfiguredQuotas(
                machines
                    .filter { selectedMachineId == null || it.machineId == selectedMachineId }
                    .flatMap { it.quotas.orEmpty() },
            ).take(4)
        }
    if (quotas.isEmpty()) return

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        quotas.forEach { quota ->
            val primaryWindow = quota.primaryWindow()
            val dotColor = quota.statusColor(primaryWindow?.usedPercent)
            ColorDot(color = dotColor, size = 6)
        }
    }
}

@Composable
private fun QuotaMachinePill(
    machine: MachineSummary,
    quotas: List<MachineQuota>,
    modifier: Modifier = Modifier,
    onMachineClick: () -> Unit = {},
    onQuotaClick: (MachineQuota) -> Unit,
) {
    val accentColor = parseColor(machine.color)
    val islandSurface = MaterialTheme.colorScheme.rpSurfaces.elevatedDeck
    val scrollState = rememberScrollState()
    Surface(
        modifier = modifier,
        shape = RpShapes.large,
        color = islandSurface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 2.dp,
        shadowElevation = 2.dp,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.28f)),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalEdgeFade(scrollState = scrollState, edgeColor = islandSurface, length = 14.dp)
                    .horizontalScroll(scrollState)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Surface(
                onClick = onMachineClick,
                shape = RpShapes.pill,
                color = accentColor.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, accentColor.copy(alpha = 0.30f)),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    ColorDot(accentColor, size = 6)
                    Text(
                        text = machine.name,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            quotas.forEach { quota ->
                QuotaProviderPill(quota = quota, onClick = { onQuotaClick(quota) })
            }
        }
    }
}

@Composable
private fun QuotaProviderPill(
    quota: MachineQuota,
    onClick: () -> Unit,
) {
    val primaryWindow = quota.primaryWindow()
    val statusColor = quota.statusColor(primaryWindow?.usedPercent)
    val targetProgress = ((primaryWindow?.usedPercent ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
    val reducedMotion = LocalReducedMotion.current
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = RpMotion.adaptiveSpec(reducedMotion, tween(durationMillis = 350)),
        label = "quotaProgress",
    )

    Surface(
        onClick = onClick,
        modifier = Modifier.defaultMinSize(minHeight = 32.dp),
        shape = RpShapes.pill,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.30f)),
    ) {
        Column(
            modifier =
                Modifier
                    .width(IntrinsicSize.Max)
                    .padding(horizontal = 9.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(statusColor),
                )
                Text(
                    text = quota.displayLabel(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = primaryWindow?.let { formatPercent(it.usedPercent) } ?: "—",
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
            Spacer(Modifier.height(3.dp))
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .clip(RpShapes.pill)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.38f)),
            ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(animatedProgress)
                            .clip(RpShapes.pill)
                            .background(statusColor),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuotaDetailSheet(
    machine: MachineSummary,
    quota: MachineQuota,
    onDismiss: () -> Unit,
) {
    RpModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(machine.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    text =
                        quota.displayLabel() +
                            quota.plan
                                ?.takeIf { it.isNotBlank() }
                                ?.let { " · $it" }
                                .orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            val errorMessage = quota.error
            if (!quota.ok && errorMessage != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        errorMessage,
                        modifier = Modifier.padding(14.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            if (quota.windows.isEmpty()) {
                Text(
                    text = if (!quota.ok) "No se pudieron cargar los detalles de cuota." else "No hay ventanas de uso disponibles.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                quota.windows.forEach { window -> QuotaWindowDetail(window, quota) }
            }
        }
    }
}

@Composable
private fun QuotaWindowDetail(
    window: QuotaWindow,
    quota: MachineQuota,
) {
    val statusColor = quota.statusColor(window.usedPercent)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(window.displayLabel(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    formatPercent(window.usedPercent),
                    style = MaterialTheme.typography.labelLarge,
                    color = statusColor,
                    fontWeight = FontWeight.Bold,
                )
            }
            LinearProgressIndicator(
                progress = { (window.usedPercent / 100.0).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RpShapes.pill),
                color = statusColor,
                trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
            Text(
                text = "Usado ${formatPercent(window.usedPercent)} · Disponible ${formatPercent(window.remainingPercent)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            formatResetCountdown(window)?.let { countdown ->
                Text(
                    "Resetea en $countdown",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            window.note?.takeIf { it.isNotBlank() }?.let { note ->
                Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private data class SelectedQuota(
    val machine: MachineSummary,
    val quota: MachineQuota,
)

private fun MachineQuota.primaryWindow(): QuotaWindow? = windows.firstOrNull { it.id == primaryWindowId } ?: windows.firstOrNull()

private fun MachineQuota.displayLabel(): String =
    label.takeIf { it.isNotBlank() } ?: when (family.lowercase()) {
        "claude" -> "Claude"
        "codex" -> "Codex"
        "antigravity" -> "Antigravity"
        "opencode" -> "OpenCode"
        "github" -> "GitHub"
        else -> family.replace('-', ' ').replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

private fun QuotaWindow.displayLabel(): String =
    label?.takeIf { it.isNotBlank() } ?: id.replace('-', ' ').replace('_', ' ').replaceFirstChar { it.uppercase() }

@Composable
private fun MachineQuota.statusColor(usedPercent: Double?): Color {
    val semantic = MaterialTheme.colorScheme.rpSemantic
    return when {
        !ok -> semantic.danger
        (usedPercent ?: 0.0) > 90.0 -> semantic.danger
        (usedPercent ?: 0.0) >= 70.0 -> semantic.warning
        else -> semantic.success
    }
}

fun formatQuotaPercent(value: Double): String = formatPercent(value)

private fun formatPercent(value: Double): String {
    val rounded = value.coerceAtLeast(0.0)
    if (rounded % 1.0 == 0.0) return "${rounded.roundToInt()}%"
    val scaled = (rounded * 10 + 0.5).toLong()
    val intPart = scaled / 10
    val fracPart = scaled % 10
    return "$intPart.$fracPart%"
}

private fun formatResetCountdown(window: QuotaWindow): String? {
    val remainingSeconds =
        window.resetsInSec?.takeIf { it >= 0 } ?: window.resetsAt?.let { resetAt ->
            parseIsoEpochSeconds(resetAt)?.let { resetSec ->
                val nowSec = currentTimeMillis() / 1000
                (resetSec - nowSec).coerceAtLeast(0)
            }
        } ?: return null
    val hours = remainingSeconds / 3600
    val minutes = (remainingSeconds % 3600) / 60
    return when {
        hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
        hours > 0 -> "${hours}h"
        else -> "${minutes}m"
    }
}
