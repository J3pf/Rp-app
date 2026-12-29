package dev.j3pf.rp.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.protocol.AgentControlRequest
import dev.j3pf.rp.protocol.AgentControlResult
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.AgyControlState
import dev.j3pf.rp.protocol.HostAgyArtifact
import dev.j3pf.rp.protocol.HostAgyArtifactsResult
import dev.j3pf.rp.ui.components.RpModalBottomSheet
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSurfaces
import kotlinx.coroutines.launch

fun supportsAgyControl(agent: AgentSummary?): Boolean {
    if (agent == null || !agent.online || agent.redacted) return false
    val launcher =
        agent.launcher
            ?.trim()
            ?.lowercase()
            .orEmpty()
    return launcher == "agy" || launcher == "antigravity"
}

private val AGY_MODES = listOf("default", "accept-edits", "auto", "plan")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgyControlSheet(
    agent: AgentSummary,
    onControlAction: suspend (AgentControlRequest) -> Result<AgentControlResult>,
    onLoadArtifacts: (suspend (conversationId: String) -> Result<HostAgyArtifactsResult>)? = null,
    onOpenArtifactPath: ((HostAgyArtifact) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current

    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var agyState by remember { mutableStateOf<AgyControlState?>(null) }
    var artifacts by remember { mutableStateOf<List<HostAgyArtifact>>(emptyList()) }
    var renameDraft by remember { mutableStateOf("") }

    fun refresh() {
        scope.launch {
            loading = true
            error = null
            val res = onControlAction(AgentControlRequest(agentId = agent.agentId, action = "get_state"))
            res.fold(
                onSuccess = { ctrl ->
                    if (!ctrl.ok) {
                        error = ctrl.error ?: "No se pudo cargar el estado de AGY"
                    } else {
                        agyState = ctrl.agy
                        if (renameDraft.isBlank()) {
                            renameDraft = ctrl.agy?.conversationTitle.orEmpty()
                        }
                        val convId = ctrl.agy?.conversationId
                        if (!convId.isNullOrBlank() && onLoadArtifacts != null) {
                            onLoadArtifacts(convId).onSuccess { art ->
                                artifacts = art.artifacts
                            }
                        }
                    }
                },
                onFailure = { err ->
                    error = err.message ?: "No se pudo cargar el estado de AGY"
                },
            )
            loading = false
        }
    }

    LaunchedEffect(agent.agentId) { refresh() }

    fun runAction(
        req: AgentControlRequest,
        successLabel: String,
    ) {
        if (busy) return
        scope.launch {
            busy = true
            error = null
            feedback = null
            onControlAction(req).fold(
                onSuccess = { ctrl ->
                    if (ctrl.ok) {
                        ctrl.agy?.let { agyState = it }
                        feedback = successLabel
                    } else {
                        error = ctrl.error ?: "No se pudo aplicar el cambio"
                    }
                },
                onFailure = { err ->
                    error = err.message ?: "Error al comunicarse con AGY"
                },
            )
            busy = false
        }
    }

    RpModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 20.dp)
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Control Antigravity (AGY)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    agyState?.conversationId?.let { cid ->
                        Text(
                            text = cid.take(8) + if (agyState?.acpBacked == true) " · ACP" else " · TUI",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { refresh() }, enabled = !loading && !busy) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Recargar")
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Cerrar")
                    }
                }
            }

            error?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            feedback?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (loading) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            } else {
                val state = agyState
                val isAcp = state?.acpBacked == true
                val efforts =
                    state?.availableEfforts?.ifEmpty { listOf("low", "medium", "high", "xhigh") }
                        ?: listOf("low", "medium", "high", "xhigh")

                if (isAcp) {
                    Surface(
                        shape = RpShapes.card,
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Sesión gestionada vía AGY ACP (modo y modelo nativos)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                } else {
                    Text(
                        text = "Esfuerzo de razonamiento (/effort)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        efforts.forEach { level ->
                            val selected = state?.effort.equals(level, ignoreCase = true)
                            FilterChip(
                                selected = selected,
                                enabled = !busy,
                                onClick = {
                                    runAction(
                                        AgentControlRequest(
                                            agentId = agent.agentId,
                                            action = "set_effort",
                                            effort = level,
                                        ),
                                        "Esfuerzo actualizado a $level",
                                    )
                                },
                                label = { Text(level) },
                            )
                        }
                    }
                }

                Text(
                    text = "Modo de ejecución por defecto",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AGY_MODES.forEach { mode ->
                        val selected = (state?.mode ?: "default").equals(mode, ignoreCase = true)
                        FilterChip(
                            selected = selected,
                            enabled = !busy,
                            onClick = {
                                runAction(
                                    AgentControlRequest(
                                        agentId = agent.agentId,
                                        action = "set_agy_mode",
                                        agyMode = mode,
                                    ),
                                    "Modo AGY guardado: $mode",
                                )
                            },
                            label = { Text(mode) },
                        )
                    }
                }

                if (!isAcp) {
                    Surface(
                        shape = RpShapes.card,
                        color = surfaces.idleCard,
                        border = BorderStroke(1.dp, surfaces.hairline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Mostrar razonamiento (/thinking)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = "Muestra el pensamiento completo en el transcript",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = state?.showThinking == true,
                                enabled = !busy,
                                onCheckedChange = { checked ->
                                    runAction(
                                        AgentControlRequest(
                                            agentId = agent.agentId,
                                            action = "set_thinking",
                                            enabled = checked,
                                        ),
                                        if (checked) "Razonamiento activado" else "Razonamiento ocultado",
                                    )
                                },
                            )
                        }
                    }
                }

                HorizontalDivider(color = surfaces.hairline)

                Text(
                    text = "Renombrar conversación (/rename)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = renameDraft,
                        onValueChange = { renameDraft = it.take(120) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text("Nombre de sesión") },
                    )
                    Button(
                        enabled = !busy && renameDraft.isNotBlank(),
                        onClick = {
                            runAction(
                                AgentControlRequest(
                                    agentId = agent.agentId,
                                    action = "rename_session",
                                    name = renameDraft.trim(),
                                ),
                                "Sesión renombrada",
                            )
                        },
                    ) {
                        Text("Guardar")
                    }
                }

                if (artifacts.isNotEmpty() && onOpenArtifactPath != null) {
                    HorizontalDivider(color = surfaces.hairline)
                    Text(
                        text = "Artefactos del Brain (${artifacts.size})",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        artifacts.forEach { art ->
                            Surface(
                                shape = RpShapes.card,
                                color = surfaces.idleCard,
                                border = BorderStroke(1.dp, surfaces.hairline),
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenArtifactPath(art) },
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = if (art.kind == "image") Icons.Filled.Image else Icons.Filled.Description,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = art.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${(art.size / 1024L).coerceAtLeast(1L)} KB · ${art.kind}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                state?.conversationId?.takeIf { it.isNotBlank() }?.let { cid ->
                    Spacer(modifier = Modifier.size(2.dp))
                    OutlinedButton(
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            runAction(
                                AgentControlRequest(
                                    agentId = agent.agentId,
                                    action = "compact_conversations",
                                    conversationIds = listOf(cid),
                                ),
                                "Compactación de disco solicitada",
                            )
                        },
                    ) {
                        Text("Compactar respaldo en disco")
                    }
                }
            }
        }
    }
}
