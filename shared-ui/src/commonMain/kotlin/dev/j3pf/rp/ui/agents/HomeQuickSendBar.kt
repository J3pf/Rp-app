package dev.j3pf.rp.ui.agents

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.ui.components.ColorDot
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSurfaces
import dev.j3pf.rp.ui.util.agentTitle
import dev.j3pf.rp.ui.util.parseColor

private const val QUICK_SEND_NEW_SESSION_ID = "__new_session__"

@Composable
fun HomeQuickSendBar(
    onlineAgents: List<AgentSummary>,
    canSpawn: Boolean,
    sending: Boolean,
    onQuickSend: (agentId: String, text: String, onDone: (Boolean) -> Unit) -> Unit,
    onNewSessionWithDraft: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (onlineAgents.isEmpty() && !canSpawn) return

    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    var expanded by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    var selectedTargetId by rememberSaveable {
        mutableStateOf(
            onlineAgents.firstOrNull()?.agentId ?: QUICK_SEND_NEW_SESSION_ID,
        )
    }

    val effectiveTargetId =
        remember(selectedTargetId, onlineAgents, canSpawn) {
            when {
                selectedTargetId == QUICK_SEND_NEW_SESSION_ID && canSpawn -> QUICK_SEND_NEW_SESSION_ID
                onlineAgents.any { it.agentId == selectedTargetId } -> selectedTargetId
                onlineAgents.isNotEmpty() -> onlineAgents.first().agentId
                else -> QUICK_SEND_NEW_SESSION_ID
            }
        }

    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RpShapes.card,
        color = surfaces.elevatedDeck,
        border = BorderStroke(1.dp, surfaces.hairline),
        tonalElevation = 2.dp,
    ) {
        if (!expanded) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RpShapes.card)
                        .clickable { expanded = true }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = draft.ifBlank { "Enviar mensaje rápido a un agente…" },
                    style = MaterialTheme.typography.bodySmall,
                    color =
                        if (draft.isBlank()) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = "Abrir envío rápido",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
        } else {
            AnimatedVisibility(
                visible = true,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            onlineAgents.forEach { agent ->
                                val selected = effectiveTargetId == agent.agentId
                                Surface(
                                    onClick = { selectedTargetId = agent.agentId },
                                    shape = RpShapes.pill,
                                    color =
                                        if (selected) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            surfaces.idleCard
                                        },
                                    border =
                                        BorderStroke(
                                            1.dp,
                                            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else surfaces.hairline,
                                        ),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        ColorDot(parseColor(agent.machineColor), size = 6)
                                        Text(
                                            text = agentTitle(agent.sessionName, agent.cwd, agent.agentId),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            color =
                                                if (selected) {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            if (canSpawn) {
                                val selected = effectiveTargetId == QUICK_SEND_NEW_SESSION_ID
                                Surface(
                                    onClick = { selectedTargetId = QUICK_SEND_NEW_SESSION_ID },
                                    shape = RpShapes.pill,
                                    color =
                                        if (selected) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            surfaces.idleCard
                                        },
                                    border =
                                        BorderStroke(
                                            1.dp,
                                            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else surfaces.hairline,
                                        ),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Add,
                                            contentDescription = null,
                                            tint =
                                                if (selected) {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.primary
                                                },
                                            modifier = Modifier.size(13.dp),
                                        )
                                        Text(
                                            text = "Nueva sesión",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            color =
                                                if (selected) {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                        )
                                    }
                                }
                            }
                        }
                        IconButton(
                            onClick = { expanded = false },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Ocultar envío rápido",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            modifier = Modifier.weight(1f),
                            placeholder = {
                                Text(
                                    text =
                                        if (effectiveTargetId == QUICK_SEND_NEW_SESSION_ID) {
                                            "Prompt inicial para la nueva sesión…"
                                        } else {
                                            "Escribe un mensaje rápido…"
                                        },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            },
                            maxLines = 3,
                            shape = RpShapes.medium,
                            enabled = !sending,
                        )
                        val isNewSession = effectiveTargetId == QUICK_SEND_NEW_SESSION_ID
                        val canSubmit = !sending && (isNewSession || draft.isNotBlank())
                        Surface(
                            onClick = {
                                if (!canSubmit) return@Surface
                                val trimmed = draft.trim()
                                if (isNewSession) {
                                    onNewSessionWithDraft(trimmed)
                                    draft = ""
                                    expanded = false
                                } else {
                                    onQuickSend(effectiveTargetId, trimmed) { sentOk ->
                                        if (sentOk) {
                                            draft = ""
                                            expanded = false
                                        }
                                    }
                                }
                            },
                            enabled = canSubmit,
                            shape = RpShapes.pill,
                            color =
                                if (canSubmit) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                            modifier = Modifier.size(40.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                if (sending) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (isNewSession) Icons.Filled.Add else Icons.AutoMirrored.Filled.Send,
                                        contentDescription = if (isNewSession) "Crear sesión" else "Enviar mensaje",
                                        tint =
                                            if (canSubmit) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        modifier = Modifier.size(18.dp),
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
