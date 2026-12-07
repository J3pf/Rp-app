package dev.j3pf.rp.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.protocol.AgentControlResult
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.GentlePermissionsState
import dev.j3pf.rp.protocol.GentleReviewState
import dev.j3pf.rp.protocol.GentleSubagentItem
import dev.j3pf.rp.protocol.GentleSubagentsState
import dev.j3pf.rp.protocol.formatCompactTokens
import dev.j3pf.rp.ui.theme.RpColors
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

private data class PermissionModeSpec(
    val id: String,
    val label: String,
    val description: String,
    val elevated: Boolean,
    val highDanger: Boolean,
)

private val PERMISSION_MODES =
    listOf(
        PermissionModeSpec(
            id = "normal",
            label = "Normal",
            description = "Pide confirmación antes de ejecutar acciones sensibles.",
            elevated = false,
            highDanger = false,
        ),
        PermissionModeSpec(
            id = "auto",
            label = "Auto",
            description = "Evalúa permisos automáticamente con verificaciones adicionales.",
            elevated = true,
            highDanger = false,
        ),
        PermissionModeSpec(
            id = "yolo",
            label = "YOLO",
            description = "Trabajo acotado sin preguntas frecuentes; acciones destructivas consultan.",
            elevated = true,
            highDanger = true,
        ),
        PermissionModeSpec(
            id = "super-yolo",
            label = "Super YOLO",
            description = "Sin confirmaciones de permisos; rutas privadas siguen protegidas.",
            elevated = true,
            highDanger = true,
        ),
    )

private val ACTIVE_SUBAGENT_STATUSES = setOf("running", "queued", "waiting")

internal fun supportsGentleControl(agent: AgentSummary?): Boolean {
    if (agent == null || !agent.online || agent.redacted) return false
    val launcher = agent.launcher?.lowercase()
    return launcher == "gentle-shell" ||
        launcher == "gentle-shell-desktop" ||
        !agent.gentleMode.isNullOrBlank()
}

internal fun formatGentleCostUsd(cost: Double): String {
    if (!cost.isFinite() || cost <= 0.0) return "$0.00"
    val clamped = cost.coerceAtMost(1_000_000.0)
    val milliCents = (clamped * 1000.0).roundToLong()
    val whole = milliCents / 1000L
    val frac = (milliCents % 1000L).toString().padStart(3, '0')
    return "$$whole.$frac"
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GentleControlSheet(
    onLoadState: suspend () -> Result<AgentControlResult>,
    onSetPermissionMode: suspend (String) -> Result<AgentControlResult>,
    onSetReviewMode: suspend (enabled: Boolean, scope: String) -> Result<AgentControlResult>,
    onCancelSubagent: suspend (String) -> Result<AgentControlResult>,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    var loading by remember { mutableStateOf(true) }
    var busyAction by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var infoMessage by remember { mutableStateOf<String?>(null) }

    var permissions by remember { mutableStateOf<GentlePermissionsState?>(null) }
    var review by remember { mutableStateOf<GentleReviewState?>(null) }
    var subagents by remember { mutableStateOf<GentleSubagentsState?>(null) }
    var reviewScope by remember { mutableStateOf("clone") }

    fun applyResult(res: AgentControlResult) {
        res.permissions?.let { permissions = it }
        res.review?.let { review = it }
        res.subagents?.let { subagents = it }
        if (!res.ok) {
            errorMessage = res.error?.takeIf { it.isNotBlank() } ?: "No se pudo completar la acción"
        } else {
            errorMessage = null
        }
    }

    fun refreshState() {
        scope.launch {
            loading = true
            errorMessage = null
            onLoadState()
                .onSuccess { applyResult(it) }
                .onFailure { errorMessage = it.message ?: "No se pudo cargar el estado de Gentle" }
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        refreshState()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 640.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Control Gentle",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Permisos, revisión RDD y subagentes de esta sesión",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { if (busyAction == null) refreshState() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Actualizar")
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Cerrar")
                    }
                }
            }

            val currentError = errorMessage
            if (!currentError.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = currentError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            val currentInfo = infoMessage
            if (!currentInfo.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = currentInfo,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            if (loading && permissions == null && review == null && subagents == null) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                }
            } else {
                // Section 1: Permission Mode
                PermissionsSection(
                    state = permissions,
                    busy = busyAction != null,
                    onSelectMode = { targetMode ->
                        if (busyAction != null) return@PermissionsSection
                        scope.launch {
                            busyAction = "perm:$targetMode"
                            infoMessage = null
                            errorMessage = null
                            onSetPermissionMode(targetMode)
                                .onSuccess { res ->
                                    applyResult(res)
                                    if (res.ok) {
                                        infoMessage = "Modo de permisos actualizado a ${targetMode.uppercase()}."
                                    }
                                }.onFailure { err ->
                                    errorMessage = err.message ?: "No se pudo cambiar el modo de permisos"
                                }
                            busyAction = null
                        }
                    },
                )

                HorizontalDivider()

                // Section 2: RDD Review Mode
                ReviewSection(
                    state = review,
                    selectedScope = reviewScope,
                    busy = busyAction != null,
                    onScopeChange = { reviewScope = it },
                    onToggleReview = { targetEnabled ->
                        if (busyAction != null) return@ReviewSection
                        scope.launch {
                            busyAction = "review"
                            infoMessage = null
                            errorMessage = null
                            onSetReviewMode(targetEnabled, reviewScope)
                                .onSuccess { res ->
                                    applyResult(res)
                                    if (res.ok) {
                                        val statusLabel = if (targetEnabled) "activado" else "desactivado"
                                        infoMessage = "Modo revisión (RDD) $statusLabel."
                                    }
                                }.onFailure { err ->
                                    errorMessage = err.message ?: "No se pudo cambiar el modo revisión"
                                }
                            busyAction = null
                        }
                    },
                )

                HorizontalDivider()

                // Section 3: Subagents
                SubagentsSection(
                    state = subagents,
                    busyAction = busyAction,
                    onCancelSubagent = { taskId ->
                        if (busyAction != null) return@SubagentsSection
                        scope.launch {
                            busyAction = "cancel:$taskId"
                            infoMessage = null
                            errorMessage = null
                            onCancelSubagent(taskId)
                                .onSuccess { res ->
                                    applyResult(res)
                                    if (res.ok) {
                                        infoMessage = "Cancelación solicitada para el subagente."
                                    }
                                }.onFailure { err ->
                                    errorMessage = err.message ?: "No se pudo detener el subagente"
                                }
                            busyAction = null
                        }
                    },
                )
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PermissionsSection(
    state: GentlePermissionsState?,
    busy: Boolean,
    onSelectMode: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Modo de permisos",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            val currentMode = state?.mode
            if (!currentMode.isNullOrBlank()) {
                Text(
                    text = currentMode.uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color =
                        if (currentMode == "yolo" || currentMode == "super-yolo") {
                            RpColors.warning
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                )
            }
        }

        if (state == null || !state.available) {
            Text(
                text = "No disponible en esta sesión.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (spec in PERMISSION_MODES) {
                val selected = state.mode == spec.id
                FilterChip(
                    selected = selected,
                    enabled = !busy && !selected,
                    onClick = { onSelectMode(spec.id) },
                    label = { Text(spec.label) },
                    leadingIcon =
                        if (spec.elevated) {
                            { Icon(Icons.Filled.Lock, contentDescription = "Requiere biometría", modifier = Modifier.size(16.dp)) }
                        } else {
                            null
                        },
                    colors =
                        if (spec.highDanger) {
                            FilterChipDefaults.filterChipColors(
                                selectedContainerColor = RpColors.warning.copy(alpha = 0.22f),
                                selectedLabelColor = MaterialTheme.colorScheme.onSurface,
                            )
                        } else {
                            FilterChipDefaults.filterChipColors()
                        },
                )
            }
        }

        val activeSpec = PERMISSION_MODES.firstOrNull { it.id == state.mode }
        if (activeSpec != null) {
            Text(
                text = activeSpec.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = "Los modos Auto, YOLO y Super YOLO requieren autenticación biométrica.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ReviewSection(
    state: GentleReviewState?,
    selectedScope: String,
    busy: Boolean,
    onScopeChange: (String) -> Unit,
    onToggleReview: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Modo revisión (RDD)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                if (state != null && state.available) {
                    val effectiveText =
                        when (state.effective) {
                            "enabled" -> "Activo"
                            "disabled" -> "Desactivado"
                            else -> "Desconocido"
                        }
                    val sourceText =
                        when (state.source) {
                            "clone" -> "repositorio"
                            "global" -> "global"
                            "default" -> "por defecto"
                            else -> "desconocido"
                        }
                    Text(
                        text = "Estado: $effectiveText (origen: $sourceText)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (state != null && state.available) {
                val isEnabled = state.effective == "enabled"
                Switch(
                    checked = isEnabled,
                    enabled = !busy,
                    onCheckedChange = { onToggleReview(it) },
                )
            }
        }

        if (state == null || !state.available) {
            Text(
                text = "No disponible en esta sesión.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = selectedScope == "clone",
                enabled = !busy,
                onClick = { onScopeChange("clone") },
                label = { Text("Este repositorio") },
            )
            FilterChip(
                selected = selectedScope == "global",
                enabled = !busy,
                onClick = { onScopeChange("global") },
                label = { Text("Global") },
            )
        }

        Text(
            text = "Desactivar la revisión automática requiere autenticación biométrica.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SubagentsSection(
    state: GentleSubagentsState?,
    busyAction: String?,
    onCancelSubagent: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val items = state?.items.orEmpty()
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Subagentes (${items.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }

        if (state == null || !state.available) {
            Text(
                text = "No disponible en esta sesión.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }

        if (items.isEmpty()) {
            Text(
                text = "No hay subagentes activos ni recientes en esta sesión.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }

        for (item in items) {
            SubagentControlCard(
                item = item,
                cancelling = busyAction == "cancel:${item.id}",
                anyBusy = busyAction != null,
                onCancel = { onCancelSubagent(item.id) },
            )
        }
    }
}

@Composable
private fun SubagentControlCard(
    item: GentleSubagentItem,
    cancelling: Boolean,
    anyBusy: Boolean,
    onCancel: () -> Unit,
) {
    val isActive = item.status.lowercase() in ACTIVE_SUBAGENT_STATUSES
    Surface(
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.agent.ifBlank { item.id },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta =
                        buildList {
                            if (item.model.isNotBlank()) add(item.model)
                            item.thinking?.takeIf { it.isNotBlank() }?.let { add("thinking: $it") }
                            item.activeTool?.takeIf { it.isNotBlank() }?.let { add("tool: $it") }
                        }.joinToString(" · ")
                    if (meta.isNotEmpty()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = item.status.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color =
                        when (item.status.lowercase()) {
                            "running", "queued", "waiting" -> MaterialTheme.colorScheme.primary
                            "failed", "timed_out" -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val stats =
                    buildList {
                        if (item.lastStep.isNotBlank()) add(item.lastStep)
                        val totalTokens =
                            item.usage.total
                                .takeIf { it.isFinite() && it > 0.0 }
                                ?.coerceAtMost((Int.MAX_VALUE - 50_000).toDouble())
                                ?.toInt()
                        if (totalTokens != null) add("${formatCompactTokens(totalTokens)} tok")
                        if (item.usage.cost.isFinite() && item.usage.cost > 0.0) {
                            add(formatGentleCostUsd(item.usage.cost))
                        }
                        item.turns?.let { add("${it}t") }
                        item.toolCalls?.let { add("${it} tools") }
                    }.joinToString(" · ")
                Text(
                    text = stats,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                if (isActive) {
                    OutlinedButton(
                        onClick = onCancel,
                        enabled = !anyBusy,
                        colors =
                            ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                    ) {
                        if (cancelling) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Text("Detener")
                        }
                    }
                }
            }
        }
    }
}
