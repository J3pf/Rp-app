package dev.j3pf.rp.ui.mesh

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.protocol.MeshComm
import dev.j3pf.rp.ui.components.RpModalBottomSheet
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeshConversationSheet(
    detail: MeshConversationDetail,
    onDismiss: () -> Unit,
    onLoadOlder: () -> Unit,
) {
    RpModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RpShapes.sheet,
    ) {
        MeshConversationContent(
            detail = detail,
            onDismiss = onDismiss,
            onLoadOlder = onLoadOlder,
        )
    }
}

@Composable
fun MeshConversationContent(
    detail: MeshConversationDetail,
    onDismiss: () -> Unit,
    onLoadOlder: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current

    Column(modifier = modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                "Conversación entre ${detail.agentAName} y ${detail.agentBName}",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "${detail.items.size} mensajes",
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = monoFont),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalDivider(color = surfaces.hairline)
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (detail.nextBefore != null) {
                item(key = "load-older") {
                    Button(
                        onClick = onLoadOlder,
                        enabled = !detail.isLoadingMore,
                        shape = RpShapes.pill,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (detail.isLoadingMore) "Cargando mensajes anteriores…" else "Cargar mensajes anteriores")
                    }
                }
            }
            if (detail.isLoading && detail.items.isEmpty()) {
                item(key = "loading") {
                    Text("Cargando conversación…", modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (!detail.isLoading && detail.items.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "No hay mensajes en esta conversación.",
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            items(detail.items, key = { it.commKey }) { comm ->
                val isFromA = isFromAgentA(comm, detail.agentA, detail.agentB)
                ConversationBubble(
                    comm = comm,
                    senderName = if (isFromA) detail.agentAName else detail.agentBName,
                    isFromA = isFromA,
                )
            }
        }
    }
}

@Composable
private fun ConversationBubble(
    comm: MeshComm,
    senderName: String,
    isFromA: Boolean,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isFromA) Arrangement.Start else Arrangement.End,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.88f),
            shape = if (isFromA) RpShapes.bubbleAgent else RpShapes.bubbleUser,
            color = if (isFromA) surfaces.idleCard else surfaces.activeCard,
            border =
                if (isFromA) {
                    BorderStroke(1.dp, surfaces.hairline)
                } else {
                    BorderStroke(
                        width = 1.dp,
                        brush =
                            Brush.verticalGradient(
                                listOf(
                                    surfaces.topHighlight,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                                    surfaces.hairline,
                                ),
                            ),
                    )
                },
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        senderName,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color =
                            if (isFromA) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                        modifier = Modifier.weight(1f),
                    )
                    ActionBadge(comm.action.raw)
                }
                Text(
                    formatMeshCommText(comm.text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    formatMeshDateTime(comm.at),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.End),
                )
            }
        }
    }
}

@Composable
private fun ActionBadge(action: String) {
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    val label = formatMeshCommAction(action)
    val accentColor =
        when (action.trim().lowercase()) {
            "ask" -> semantic.warning
            "reply" -> semantic.success
            "handover" -> semantic.working
            else -> MaterialTheme.colorScheme.primary
        }
    Surface(
        shape = RpShapes.pill,
        color = accentColor.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.42f)),
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
            fontWeight = FontWeight.SemiBold,
            color = accentColor,
        )
    }
}

private fun isFromAgentA(
    comm: MeshComm,
    agentA: String,
    agentB: String,
): Boolean =
    when {
        comm.fromAgentId != null -> comm.fromAgentId == agentA
        comm.toAgentId != null -> comm.toAgentId == agentB
        else -> false
    }
