package dev.j3pf.rp.ui.mesh

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.protocol.MeshComm
import dev.j3pf.rp.protocol.MeshNode
import dev.j3pf.rp.protocol.MeshSubagent
import dev.j3pf.rp.ui.components.RpMarkdown
import dev.j3pf.rp.ui.components.RpModalBottomSheet
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeshNodeDetailSheet(
    detail: MeshNodeDetail,
    onDismiss: () -> Unit,
    onOpenChat: (String) -> Unit,
    onViewConversation: (String) -> Unit,
    initiallyExpandedTechnicalDetails: Boolean = false,
) {
    RpModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RpShapes.sheet,
    ) {
        MeshNodeDetailContent(
            detail = detail,
            onDismiss = onDismiss,
            onOpenChat = onOpenChat,
            onViewConversation = onViewConversation,
            initiallyExpandedTechnicalDetails = initiallyExpandedTechnicalDetails,
        )
    }
}

@Composable
fun MeshNodeDetailContent(
    detail: MeshNodeDetail,
    onDismiss: () -> Unit,
    onOpenChat: (String) -> Unit,
    onViewConversation: (String) -> Unit,
    modifier: Modifier = Modifier,
    initiallyExpandedTechnicalDetails: Boolean = false,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    val node = detail.node
    val selectedSubagent = detail.selectedSubagent
    val isSubagentView = selectedSubagent != null
    val displayName = formatMeshDisplayName(node)
    val headerSubtitle =
        node.gitBranch
            ?.takeIf { it.isNotBlank() }
            ?.let { "Rama $it · " }
            .orEmpty() + formatMeshStatus(node.status)
    var showTechnicalDetails by remember { mutableStateOf(initiallyExpandedTechnicalDetails) }

    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Header with Avatar, Display Name, Role Badge
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            AgentAvatar(
                displayName = displayName,
                machineColor = node.machineColor,
                online = node.online,
                modifier = Modifier.size(36.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    displayName,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    headerSubtitle,
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = monoFont),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            BadgeText(formatMeshRole(node.role), emphasized = true)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BadgeText(formatMeshMachineName(node.machineName))
            BadgeText(
                label = if (node.online) "En línea" else "Desconectado",
                emphasized = node.online,
                accentColor = if (node.online) semantic.success else null,
            )
        }
        node.activity?.takeIf { it.isNotBlank() }?.let {
            Text("Actividad: $it", style = MaterialTheme.typography.bodyMedium)
        }

        HorizontalDivider(color = surfaces.hairline)

        SectionTitle("Detalles")
        Surface(
            shape = RpShapes.card,
            color = surfaces.idleCard,
            border = BorderStroke(1.dp, surfaces.hairline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DetailLine("Máquina", node.machineName)
                DetailLine("Rama git", node.gitBranch ?: "No reportado", monospaceValue = node.gitBranch != null)
                DetailLine("Modelo", node.model ?: "No reportado", monospaceValue = node.model != null)
            }
        }

        if (!isSubagentView) {
            SectionTitle("TODOs")
            node.todos?.let { todos ->
                Surface(
                    shape = RpShapes.card,
                    color = surfaces.idleCard,
                    border = BorderStroke(1.dp, surfaces.hairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DetailLine("Progreso", formatMeshTodos(todos.done, todos.total))
                        DetailLine("En progreso", todos.inProgress.toString(), monospaceValue = true)
                        DetailLine("Pendientes", todos.pending.toString(), monospaceValue = true)
                        if (todos.blocked > 0) {
                            BadgeText(
                                label = "Bloqueadas · ${todos.blocked}",
                                emphasized = true,
                                accentColor = semantic.warning,
                            )
                        }
                    }
                }
                todos.current?.takeIf { it.isNotBlank() }?.let { current ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RpShapes.card,
                        color = surfaces.activeCard,
                        border =
                            BorderStroke(
                                width = 1.dp,
                                brush = Brush.verticalGradient(listOf(surfaces.topHighlight, surfaces.hairline)),
                            ),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            BadgeText("Actual", emphasized = true)
                            Text(
                                current,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
                Text(
                    "Los detalles completos de los elementos TODO no se incluyen en los datos de la red.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
                ?: Text(
                    "No se reporta progreso de TODOs",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
        }

        if (selectedSubagent != null) {
            SectionTitle("Subagente")
            MeshSubagentCard(selectedSubagent)
        } else {
            SectionTitle("Subagentes")
            if (node.subagents.isEmpty()) {
                Text("No hay subagentes", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                node.subagents.forEach { subagent ->
                    MeshSubagentCard(subagent)
                }
            }
        }

        if (!isSubagentView) {
            SectionTitle("Conversaciones recientes")
            if (detail.isLoadingComms && detail.recentComms.isEmpty()) {
                Text("Cargando conversaciones…", style = MaterialTheme.typography.bodyMedium)
            } else if (detail.recentComms.isEmpty()) {
                Text(
                    "Sin conversaciones recientes",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                detail.recentComms.forEach { comm ->
                    RecentCommRow(node = node, comm = comm)
                    val peerId = peerId(node, comm)
                    val peerName = peerName(node, comm)
                    if (peerId != null) {
                        OutlinedButton(
                            onClick = { onViewConversation(peerId) },
                            shape = RpShapes.pill,
                            border = BorderStroke(1.dp, surfaces.hairline),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text("Ver conversación con $peerName")
                        }
                    }
                }
            }
        }

        // Collapsed Technical Details with Copy Action (Spec S1)
        SectionTitle("Detalles técnicos")
        Surface(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RpShapes.card)
                    .clickable { showTechnicalDetails = !showTechnicalDetails },
            shape = RpShapes.card,
            color = surfaces.idleCard,
            border = BorderStroke(1.dp, surfaces.hairline),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (showTechnicalDetails) "Ocultar detalles técnicos" else "Mostrar detalles técnicos",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (showTechnicalDetails) "▲" else "▼",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        if (showTechnicalDetails) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TechnicalCopyRow(label = "ID de agente", value = node.agentId)
                TechnicalCopyRow(label = "ID de máquina", value = node.machineId)
                node.groupId?.let { TechnicalCopyRow(label = "ID de grupo", value = it) }
                node.parentAgentId?.let { TechnicalCopyRow(label = "ID de agente padre", value = it) }
                TechnicalCopyRow(label = "Directorio (cwd)", value = node.cwd ?: "No reportado")
            }
        }

        val chatTargetAgentId =
            if (isSubagentView || node.role == "subagent") {
                node.parentAgentId ?: node.agentId
            } else {
                node.agentId
            }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { onOpenChat(chatTargetAgentId) },
                shape = RpShapes.pill,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
                Text("Abrir chat")
            }
            OutlinedButton(
                onClick = onDismiss,
                shape = RpShapes.pill,
                border = BorderStroke(1.dp, surfaces.hairline),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
                Text("Cerrar")
            }
        }
    }
}

@Composable
private fun MeshSubagentCard(subagent: MeshSubagent) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    val isActive = subagent.status.equals("working", ignoreCase = true) || subagent.status.equals("running", ignoreCase = true)
    val statusAccent =
        when (subagent.status.lowercase()) {
            "working", "running" -> semantic.working
            "error", "failed" -> semantic.danger
            "done", "completed" -> semantic.success
            else -> null
        }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RpShapes.card,
        color = if (isActive) surfaces.activeCard else surfaces.idleCard,
        border =
            if (isActive) {
                BorderStroke(1.dp, Brush.verticalGradient(listOf(surfaces.topHighlight, surfaces.hairline)))
            } else {
                BorderStroke(1.dp, surfaces.hairline)
            },
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    subagent.label?.takeIf(String::isNotBlank) ?: subagent.agent,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                BadgeText(
                    label = formatMeshSubagentStatus(subagent.status),
                    emphasized = isActive,
                    accentColor = statusAccent,
                )
            }
            DetailLine("Agente", subagent.agent)
            subagent.model?.takeIf { it.isNotBlank() }?.let { DetailLine("Modelo", it, monospaceValue = true) }
            subagent.durationMs?.let { DetailLine("Duración", formatDuration(it), monospaceValue = true) }
            subagent.tokens?.let { tokens ->
                val count = tokens.total ?: listOfNotNull(tokens.prompt, tokens.completion).sum().takeIf { it > 0 }
                count?.let { DetailLine("Tokens", it.toString(), monospaceValue = true) }
            }
            subagent.turns?.let { DetailLine("Turnos", it.toString(), monospaceValue = true) }
            subagent.toolCalls?.let { DetailLine("Llamadas", it.toString(), monospaceValue = true) }
            subagent.tools?.takeIf { it.isNotEmpty() }?.let { DetailLine("Herramientas", it.joinToString(", ")) }
            subagent.thinking?.takeIf { it.isNotBlank() }?.let { DetailLine("Razonamiento", it) }
            subagent.error?.takeIf { it.isNotBlank() }?.let { errorText ->
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    shape = RpShapes.small,
                    color = semantic.danger.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.45f)),
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "Error",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = semantic.danger,
                        )
                        Text(
                            errorText,
                            style = MaterialTheme.typography.bodySmall,
                            color = semantic.danger,
                        )
                    }
                }
            }
            formatSubagentResult(subagent.result)?.let { resultText ->
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    shape = RpShapes.small,
                    color = surfaces.insetBlock,
                    border = BorderStroke(1.dp, surfaces.hairline),
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "Resultado",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (subagent.result is JsonPrimitive) {
                            RpMarkdown(text = resultText, spacingMode = "compact")
                        } else {
                            Text(
                                text = resultText,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = monoFont,
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val MAX_SUBAGENT_RESULT_CHARS = 1_200

private fun formatSubagentResult(result: JsonElement?): String? {
    if (result == null || result is JsonNull) return null
    val raw =
        when (result) {
            is JsonPrimitive -> result.contentOrNull?.takeIf { it.isNotBlank() }
            is JsonObject, is JsonArray -> result.toString().takeIf { it.isNotBlank() }
        } ?: return null
    return if (raw.length > MAX_SUBAGENT_RESULT_CHARS) {
        raw.take(MAX_SUBAGENT_RESULT_CHARS).trimEnd() + "\n…"
    } else {
        raw
    }
}

@Composable
private fun TechnicalCopyRow(
    label: String,
    value: String,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current
    val clipboardManager = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RpShapes.small,
        color = surfaces.insetBlock,
        border = BorderStroke(1.dp, surfaces.hairline),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = monoFont,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(
                onClick = {
                    clipboardManager.setText(AnnotatedString(value))
                    copied = true
                },
                shape = RpShapes.pill,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(
                    text = if (copied) "Copiado" else "Copiar",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
private fun RecentCommRow(
    node: MeshNode,
    comm: MeshComm,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current
    val incoming = comm.toAgentId == node.agentId
    val fromDisp =
        if (!isIdLooking(comm.fromName) && !comm.fromName.equals("Agent", ignoreCase = true)) {
            comm.fromName
        } else {
            "Agente"
        }
    val toDisp =
        if (!isIdLooking(comm.toName) && !comm.toName.equals("Agent", ignoreCase = true)) {
            comm.toName
        } else {
            "Agente"
        }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RpShapes.card,
        color = surfaces.idleCard,
        border = BorderStroke(1.dp, surfaces.hairline),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BadgeText(if (incoming) "Entrante" else "Saliente", emphasized = incoming)
                Spacer(Modifier.width(8.dp))
                BadgeText(formatMeshCommAction(comm.action.raw))
                Spacer(Modifier.weight(1f))
                Text(
                    formatTimestamp(comm.at),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text("$fromDisp → $toDisp", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium)
            Text(formatMeshCommText(comm.text), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun DetailLine(
    label: String,
    value: String,
    monospaceValue: Boolean = false,
) {
    val monoFont = LocalRpMonoFontFamily.current
    Row(
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "$label: $value" },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.36f),
        )
        Text(
            text = value,
            style =
                if (monospaceValue) {
                    MaterialTheme.typography.bodyMedium.copy(fontFamily = monoFont)
                } else {
                    MaterialTheme.typography.bodyMedium
                },
            modifier = Modifier.weight(0.64f),
        )
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun BadgeText(
    label: String,
    emphasized: Boolean = false,
    accentColor: Color? = null,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val containerColor =
        when {
            accentColor != null -> accentColor.copy(alpha = 0.16f)
            emphasized -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
            else -> surfaces.idleCard
        }
    val borderColor =
        when {
            accentColor != null -> accentColor.copy(alpha = 0.45f)
            emphasized -> MaterialTheme.colorScheme.primary.copy(alpha = 0.50f)
            else -> surfaces.hairline
        }
    val contentColor =
        when {
            accentColor != null -> accentColor
            emphasized -> MaterialTheme.colorScheme.onPrimaryContainer
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
    Surface(
        shape = RpShapes.pill,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (emphasized || accentColor != null) FontWeight.SemiBold else FontWeight.Medium,
            color = contentColor,
        )
    }
}

private fun peerId(
    node: MeshNode,
    comm: MeshComm,
): String? =
    when (node.agentId) {
        comm.fromAgentId -> comm.toAgentId
        comm.toAgentId -> comm.fromAgentId
        else -> null
    }

private fun peerName(
    node: MeshNode,
    comm: MeshComm,
): String {
    val raw = if (comm.fromAgentId == node.agentId) comm.toName else comm.fromName
    return if (!isIdLooking(raw) && !raw.equals("Agent", ignoreCase = true)) raw else "Agente"
}

private fun formatDuration(durationMs: Long): String =
    when {
        durationMs < 1_000 -> "${durationMs}ms"
        durationMs < 60_000 -> "${durationMs / 1_000}s"
        else -> "${durationMs / 60_000}m ${(durationMs % 60_000) / 1_000}s"
    }

private fun formatTimestamp(at: Long): String = formatMeshTime(at)
