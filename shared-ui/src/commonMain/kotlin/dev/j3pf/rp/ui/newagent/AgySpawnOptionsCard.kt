package dev.j3pf.rp.ui.newagent

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSurfaces

private val AGY_SPAWN_EFFORTS = listOf("low", "medium", "high", "xhigh")
private val AGY_SPAWN_MODES = listOf("default", "accept-edits", "auto", "plan")

@Composable
internal fun AgySpawnOptionsCard(
    form: NewAgentForm,
    onSetModel: (String?) -> Unit,
    onSetEffort: (String?) -> Unit,
    onSetMode: (String?) -> Unit,
    onSetSandbox: (Boolean) -> Unit,
    onSetAgent: (String?) -> Unit,
    onSetResumeConversation: (String?) -> Unit,
    onRefreshCatalog: () -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current
    var expanded by remember { mutableStateOf(false) }
    val catalog = form.agyCatalog
    val hasCustomOptions =
        form.agyModel != null ||
            form.agyEffort != null ||
            (form.agyMode != null && form.agyMode != "default") ||
            form.agySandbox ||
            form.agyAgent != null ||
            form.agyResumeConversationId != null

    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RpShapes.card,
        color = if (hasCustomOptions) surfaces.activeCard else surfaces.idleCard,
        border =
            BorderStroke(
                width = 1.dp,
                color =
                    if (hasCustomOptions) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                    } else {
                        surfaces.hairline
                    },
            ),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Opciones de Antigravity (AGY)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text =
                            listOfNotNull(
                                form.agyModel,
                                form.agyEffort?.let { "effort=$it" },
                                form.agyMode?.takeIf { it != "default" },
                                if (form.agySandbox) "sandbox" else null,
                                form.agyAgent?.let { "agent=$it" },
                                form.agyResumeConversationId?.let { "resume:${it.take(8)}" },
                            ).joinToString(" · ").ifBlank { "Modelo, effort, modo, sandbox o retomar hilo" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (form.loadingAgyCatalog) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else if (expanded) {
                        IconButton(onClick = onRefreshCatalog) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Actualizar catálogo AGY")
                        }
                    }
                    Switch(checked = expanded, onCheckedChange = { expanded = it })
                }
            }

            if (expanded) {
                if (catalog != null && catalog.models.isNotEmpty()) {
                    Text("Modelo (--model)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = form.agyModel == null,
                            onClick = { onSetModel(null) },
                            label = { Text("Por defecto") },
                        )
                        catalog.models.forEach { m ->
                            FilterChip(
                                selected = form.agyModel == m.id,
                                onClick = { onSetModel(m.id) },
                                label = { Text(m.name.ifBlank { m.id }) },
                            )
                        }
                    }
                }

                Text("Esfuerzo (--effort)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = form.agyEffort == null,
                        onClick = { onSetEffort(null) },
                        label = { Text("Por defecto") },
                    )
                    AGY_SPAWN_EFFORTS.forEach { level ->
                        FilterChip(
                            selected = form.agyEffort == level,
                            onClick = { onSetEffort(level) },
                            label = { Text(level) },
                        )
                    }
                }

                Text("Modo (--mode)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AGY_SPAWN_MODES.forEach { mode ->
                        val selected = (form.agyMode ?: "default") == mode
                        FilterChip(
                            selected = selected,
                            onClick = { onSetMode(if (mode == "default") null else mode) },
                            label = { Text(mode) },
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Sandbox de terminal (--sandbox)", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        Text(
                            "Restringe comandos locales al sandbox del sistema",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = form.agySandbox, onCheckedChange = onSetSandbox)
                }

                if (catalog != null && catalog.agents.isNotEmpty()) {
                    Text("Agente personalizado (--agent)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = form.agyAgent == null,
                            onClick = { onSetAgent(null) },
                            label = { Text("Ninguno") },
                        )
                        catalog.agents.forEach { ag ->
                            FilterChip(
                                selected = form.agyAgent == ag,
                                onClick = { onSetAgent(ag) },
                                label = { Text(ag) },
                            )
                        }
                    }
                }

                if (catalog != null && catalog.conversations.isNotEmpty()) {
                    Text(
                        "Retomar conversación (--conversation)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = form.agyResumeConversationId == null,
                            onClick = { onSetResumeConversation(null) },
                            label = { Text("Nueva") },
                        )
                        catalog.conversations.take(10).forEach { conv ->
                            FilterChip(
                                selected = form.agyResumeConversationId == conv.id,
                                onClick = { onSetResumeConversation(conv.id) },
                                label = {
                                    Text(
                                        text = conv.title.ifBlank { conv.id.take(8) },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = monoFont),
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
