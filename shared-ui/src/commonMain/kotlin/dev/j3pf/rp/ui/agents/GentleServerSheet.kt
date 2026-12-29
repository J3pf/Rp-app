package dev.j3pf.rp.ui.agents

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.HostGentleBot
import dev.j3pf.rp.protocol.HostGentleBotAssignment
import dev.j3pf.rp.protocol.HostGentleBotDaily
import dev.j3pf.rp.protocol.HostGentleBotReply
import dev.j3pf.rp.protocol.HostGentleBotsRequest
import dev.j3pf.rp.protocol.HostGentleBotsResult
import dev.j3pf.rp.protocol.HostGentleSessionDetails
import dev.j3pf.rp.protocol.HostGentleSessionItem
import dev.j3pf.rp.protocol.HostGentleSessionSubagents
import dev.j3pf.rp.protocol.HostGentleSessionTodo
import dev.j3pf.rp.protocol.HostGentleSessionsCapabilities
import dev.j3pf.rp.protocol.HostGentleSessionsRequest
import dev.j3pf.rp.protocol.HostGentleSessionsResult
import dev.j3pf.rp.protocol.MachineSummary
import dev.j3pf.rp.ui.components.RpModalBottomSheet
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import kotlinx.coroutines.launch

private enum class GentleServerTab {
    SESSIONS,
    BOTS,
}

private val WEEKDAY_LABELS =
    listOf(
        1 to "L",
        2 to "M",
        3 to "X",
        4 to "J",
        5 to "V",
        6 to "S",
        0 to "D",
    )

internal data class CloseAsleepOption(
    val label: String,
    val seconds: Int,
)

internal val CLOSE_ASLEEP_OPTIONS =
    listOf(
        CloseAsleepOption("Nunca", 0),
        CloseAsleepOption("30 min", 1800),
        CloseAsleepOption("2 h", 7200),
        CloseAsleepOption("6 h", 21600),
        CloseAsleepOption("24 h", 86400),
    )

internal fun isGentleSessionIdleAwake(session: HostGentleSessionItem): Boolean {
    if (session.hibernated || session.closed) return false
    val state = session.state?.trim()?.lowercase()
    return state.isNullOrEmpty() || state == "idle" || state == "done"
}

private fun findLiveAgentForSession(
    agents: List<AgentSummary>,
    machineId: String,
    session: HostGentleSessionItem,
): AgentSummary? {
    val onMachine = agents.filter { it.online && it.machineId == machineId }
    val exactId =
        onMachine.firstOrNull { a ->
            a.agentId == session.id || a.agentId.endsWith(":${session.id}")
        }
    if (exactId != null) return exactId
    val normCwd =
        session.cwd
            ?.trim()
            ?.replace('\\', '/')
            ?.trimEnd('/')
    if (!normCwd.isNullOrBlank()) {
        return onMachine.firstOrNull { a ->
            a.cwd
                ?.trim()
                ?.replace('\\', '/')
                ?.trimEnd('/') == normCwd
        }
    }
    return null
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GentleServerSheet(
    machines: List<MachineSummary>,
    onGentleSessions: suspend (HostGentleSessionsRequest) -> Result<HostGentleSessionsResult>,
    onGentleBots: suspend (HostGentleBotsRequest) -> Result<HostGentleBotsResult>,
    onDismiss: () -> Unit,
    agents: List<AgentSummary> = emptyList(),
    onRefreshAgents: () -> Unit = {},
    onOpenChat: ((String) -> Unit)? = null,
) {
    val onlineHosts = remember(machines) { machines.filter { it.hostOnline } }
    var selectedMachineId by remember(onlineHosts) { mutableStateOf(onlineHosts.firstOrNull()?.machineId.orEmpty()) }
    var activeTab by remember { mutableStateOf(GentleServerTab.SESSIONS) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current

    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var noticeMsg by remember { mutableStateOf<String?>(null) }
    var sessions by remember { mutableStateOf<List<HostGentleSessionItem>>(emptyList()) }
    var capabilities by remember { mutableStateOf<HostGentleSessionsCapabilities?>(null) }
    var closeAsleepSeconds by remember { mutableStateOf<Int?>(null) }
    var closeAsleepBusy by remember { mutableStateOf(false) }
    var expandedSessionId by remember { mutableStateOf<String?>(null) }
    var loadingDetailsSessionId by remember { mutableStateOf<String?>(null) }
    var detailsBySessionId by remember { mutableStateOf<Map<String, HostGentleSessionDetails>>(emptyMap()) }
    var detailsErrorBySessionId by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var serverAvailable by remember { mutableStateOf(true) }

    var bots by remember { mutableStateOf<List<HostGentleBot>>(emptyList()) }
    var showCreateBot by remember { mutableStateOf(false) }
    var newBotName by remember { mutableStateOf("") }
    var newBotCwd by remember { mutableStateOf("") }
    var newBotInstructions by remember { mutableStateOf("") }

    var selectedBot by remember { mutableStateOf<HostGentleBot?>(null) }
    var assignments by remember { mutableStateOf<List<HostGentleBotAssignment>>(emptyList()) }
    var newAssignmentText by remember { mutableStateOf("") }
    var dailyState by remember { mutableStateOf<HostGentleBotDaily?>(null) }
    var dailyEnabled by remember { mutableStateOf(false) }
    var dailyTime by remember { mutableStateOf("09:00") }
    var dailyPrompt by remember { mutableStateOf("") }
    var dailyDays by remember { mutableStateOf(setOf(1, 2, 3, 4, 5)) }
    var expandedAssignmentId by remember { mutableStateOf<String?>(null) }
    var repliesByAssignment by remember { mutableStateOf<Map<String, List<HostGentleBotReply>>>(emptyMap()) }
    var replyDraft by remember { mutableStateOf("") }

    fun loadCloseAsleep(machineId: String) {
        scope.launch {
            onGentleSessions(HostGentleSessionsRequest(machineId = machineId, action = "get_close_asleep"))
                .onSuccess { res ->
                    if (selectedMachineId != machineId) return@onSuccess
                    if (res.ok) {
                        closeAsleepSeconds = res.closeAsleepSeconds ?: 0
                    }
                    res.capabilities?.let { capabilities = it }
                }
        }
    }

    fun loadSessions() {
        val mId = selectedMachineId.ifBlank { return }
        scope.launch {
            loading = true
            errorMsg = null
            val resResult = onGentleSessions(HostGentleSessionsRequest(machineId = mId, action = "list"))
            if (selectedMachineId != mId) return@launch
            resResult
                .onSuccess { res ->
                    serverAvailable = res.available
                    sessions = res.sessions
                    res.capabilities?.let { capabilities = it }
                    if (!res.ok) {
                        errorMsg = res.error ?: "No se pudieron listar sesiones"
                    } else if (res.capabilities?.closeAsleep == true) {
                        loadCloseAsleep(mId)
                    }
                }.onFailure { errorMsg = it.message ?: "Error al consultar gentle-shell-server" }
            loading = false
        }
    }

    fun toggleSessionPreview(sess: HostGentleSessionItem) {
        val mId = selectedMachineId.ifBlank { return }
        if (expandedSessionId == sess.id) {
            expandedSessionId = null
            return
        }
        expandedSessionId = sess.id
        loadingDetailsSessionId = sess.id
        detailsErrorBySessionId = detailsErrorBySessionId - sess.id
        if (capabilities?.holdsAsleep == true) {
            scope.launch {
                onGentleSessions(
                    HostGentleSessionsRequest(
                        machineId = mId,
                        action = "hold",
                        sessionId = sess.id,
                    ),
                )
            }
        }
        scope.launch {
            val detailsResult =
                onGentleSessions(
                    HostGentleSessionsRequest(
                        machineId = mId,
                        action = "details",
                        sessionId = sess.id,
                    ),
                )
            if (selectedMachineId != mId) return@launch
            detailsResult
                .onSuccess { res ->
                    res.capabilities?.let { capabilities = it }
                    val details = res.details
                    if (res.ok && details != null) {
                        detailsBySessionId = detailsBySessionId + (sess.id to details)
                    } else {
                        detailsErrorBySessionId =
                            detailsErrorBySessionId + (sess.id to (res.error ?: "Vista previa no disponible"))
                    }
                }.onFailure { err ->
                    detailsErrorBySessionId =
                        detailsErrorBySessionId + (sess.id to (err.message ?: "Error al cargar detalles"))
                }
            if (loadingDetailsSessionId == sess.id) {
                loadingDetailsSessionId = null
            }
        }
    }

    fun loadBots() {
        val mId = selectedMachineId.ifBlank { return }
        scope.launch {
            loading = true
            errorMsg = null
            val resResult = onGentleBots(HostGentleBotsRequest(machineId = mId, action = "list"))
            if (selectedMachineId != mId) return@launch
            resResult
                .onSuccess { res ->
                    serverAvailable = res.available
                    bots = res.bots
                    if (!res.ok) errorMsg = res.error ?: "No se pudieron listar bots"
                }.onFailure { errorMsg = it.message ?: "Error al listar bots" }
            loading = false
        }
    }

    fun loadBotDetails(bot: HostGentleBot) {
        val mId = selectedMachineId.ifBlank { return }
        scope.launch {
            loading = true
            errorMsg = null
            val assignResult = onGentleBots(HostGentleBotsRequest(machineId = mId, action = "list_assignments", botId = bot.id))
            if (selectedMachineId != mId) return@launch
            assignResult
                .onSuccess { res ->
                    if (res.ok) assignments = res.assignments else errorMsg = res.error
                }.onFailure { errorMsg = it.message }
            val dailyResult = onGentleBots(HostGentleBotsRequest(machineId = mId, action = "get_daily", botId = bot.id))
            if (selectedMachineId != mId) return@launch
            dailyResult
                .onSuccess { res ->
                    val d = res.daily
                    dailyState = d
                    dailyEnabled = d?.enabled == true
                    dailyTime = d?.time?.takeIf { it.isNotBlank() } ?: "09:00"
                    dailyPrompt = d?.text.orEmpty()
                    dailyDays = d?.days?.takeIf { it.isNotEmpty() }?.toSet() ?: setOf(1, 2, 3, 4, 5)
                }
            loading = false
        }
    }

    LaunchedEffect(selectedMachineId, activeTab) {
        if (selectedMachineId.isNotBlank()) {
            selectedBot = null
            noticeMsg = null
            capabilities = null
            closeAsleepSeconds = null
            expandedSessionId = null
            detailsBySessionId = emptyMap()
            detailsErrorBySessionId = emptyMap()
            if (activeTab == GentleServerTab.SESSIONS) loadSessions() else loadBots()
        }
    }

    RpModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.86f).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (selectedBot != null) {
                    IconButton(onClick = { selectedBot = null }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                    }
                } else {
                    Icon(
                        imageVector = Icons.Filled.SmartToy,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = selectedBot?.name ?: "Gentle Shell Server",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = selectedBot?.cwd ?: "Sesiones hibernadas y bots privados",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = if (selectedBot != null) monoFont else null,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = {
                        val b = selectedBot
                        when {
                            b != null -> loadBotDetails(b)
                            activeTab == GentleServerTab.SESSIONS -> loadSessions()
                            else -> loadBots()
                        }
                    },
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Actualizar")
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Cerrar")
                }
            }

            if (onlineHosts.size > 1 && selectedBot == null) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (host in onlineHosts) {
                        FilterChip(
                            selected = host.machineId == selectedMachineId,
                            onClick = { selectedMachineId = host.machineId },
                            label = { Text(host.name) },
                        )
                    }
                }
            }

            if (selectedBot == null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = activeTab == GentleServerTab.SESSIONS,
                        onClick = { activeTab = GentleServerTab.SESSIONS },
                        label = {
                            val hibCount = sessions.count { it.hibernated }
                            Text(if (hibCount > 0) "Sesiones ($hibCount hibernadas)" else "Sesiones")
                        },
                    )
                    FilterChip(
                        selected = activeTab == GentleServerTab.BOTS,
                        onClick = { activeTab = GentleServerTab.BOTS },
                        label = { Text(if (bots.isNotEmpty()) "Bots (${bots.size})" else "Bots privados") },
                    )
                }
            }

            HorizontalDivider(color = surfaces.hairline)

            noticeMsg?.let { note ->
                Text(text = note, style = MaterialTheme.typography.labelSmall, color = semantic.success)
            }
            errorMsg?.let { err ->
                Text(text = err, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }

            if (onlineHosts.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "No hay hosts rp-host en línea.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (loading && sessions.isEmpty() && bots.isEmpty() && selectedBot == null) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (!serverAvailable) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "gentle-shell-server no está ejecutándose o instalado en esta PC.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val activeBot = selectedBot
                    if (activeBot != null) {
                        // Daily schedule card
                        Surface(
                            shape = RpShapes.small,
                            color = surfaces.idleCard,
                            border = BorderStroke(1.dp, surfaces.hairline),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(Icons.Filled.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Text(
                                            text = "Activación diaria",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                    Switch(checked = dailyEnabled, onCheckedChange = { dailyEnabled = it })
                                }
                                if (dailyEnabled) {
                                    OutlinedTextField(
                                        value = dailyTime,
                                        onValueChange = { dailyTime = it.take(5) },
                                        label = { Text("Hora (HH:MM)") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        for ((dayIdx, label) in WEEKDAY_LABELS) {
                                            val sel = dayIdx in dailyDays
                                            FilterChip(
                                                selected = sel,
                                                onClick = {
                                                    dailyDays = if (sel) dailyDays - dayIdx else dailyDays + dayIdx
                                                },
                                                label = { Text(label) },
                                            )
                                        }
                                    }
                                    OutlinedTextField(
                                        value = dailyPrompt,
                                        onValueChange = { dailyPrompt = it },
                                        label = { Text("Tarea diaria") },
                                        maxLines = 3,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                errorMsg = null
                                                onGentleBots(
                                                    HostGentleBotsRequest(
                                                        machineId = selectedMachineId,
                                                        action = "set_daily",
                                                        botId = activeBot.id,
                                                        enabled = dailyEnabled,
                                                        time = dailyTime.trim(),
                                                        days = dailyDays.sorted(),
                                                        text = dailyPrompt.trim(),
                                                    ),
                                                ).onSuccess { res ->
                                                    if (res.ok) {
                                                        dailyState = res.daily
                                                        noticeMsg =
                                                            if (dailyEnabled) {
                                                                "Horario diario guardado ($dailyTime)"
                                                            } else {
                                                                "Horario diario desactivado"
                                                            }
                                                    } else {
                                                        errorMsg = res.error
                                                    }
                                                }.onFailure { errorMsg = it.message }
                                            }
                                        },
                                    ) {
                                        Text("Guardar horario")
                                    }
                                }
                            }
                        }

                        // Submit new assignment
                        Surface(
                            shape = RpShapes.small,
                            color = surfaces.idleCard,
                            border = BorderStroke(1.dp, surfaces.hairline),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "Nueva asignación",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                OutlinedTextField(
                                    value = newAssignmentText,
                                    onValueChange = { newAssignmentText = it },
                                    placeholder = { Text("Describe la tarea para el bot…") },
                                    maxLines = 3,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    Button(
                                        enabled = newAssignmentText.isNotBlank(),
                                        onClick = {
                                            val textToSend = newAssignmentText.trim()
                                            scope.launch {
                                                onGentleBots(
                                                    HostGentleBotsRequest(
                                                        machineId = selectedMachineId,
                                                        action = "submit_assignment",
                                                        botId = activeBot.id,
                                                        text = textToSend,
                                                    ),
                                                ).onSuccess { res ->
                                                    if (res.ok) {
                                                        newAssignmentText = ""
                                                        noticeMsg = "Asignación encolada"
                                                        loadBotDetails(activeBot)
                                                    } else {
                                                        errorMsg = res.error
                                                    }
                                                }.onFailure { errorMsg = it.message }
                                            }
                                        },
                                    ) {
                                        Text("Encolar tarea")
                                    }
                                }
                            }
                        }

                        // Assignments list
                        if (assignments.isEmpty()) {
                            Text(
                                text = "Sin asignaciones todavía.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            for (a in assignments) {
                                val expanded = expandedAssignmentId == a.id
                                Surface(
                                    shape = RpShapes.small,
                                    color = surfaces.activeCard,
                                    border = BorderStroke(1.dp, surfaces.hairline),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(text = a.text, style = MaterialTheme.typography.bodySmall)
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                text = a.runState ?: a.state,
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.weight(1f),
                                            )
                                            OutlinedButton(
                                                onClick = {
                                                    scope.launch {
                                                        onGentleBots(
                                                            HostGentleBotsRequest(
                                                                machineId = selectedMachineId,
                                                                action = "start_assignment",
                                                                botId = activeBot.id,
                                                                assignmentId = a.id,
                                                            ),
                                                        ).onSuccess { res ->
                                                            if (res.ok) {
                                                                noticeMsg = "Ejecución iniciada"
                                                                loadBotDetails(activeBot)
                                                            } else {
                                                                errorMsg = res.error
                                                            }
                                                        }.onFailure { errorMsg = it.message }
                                                    }
                                                },
                                            ) {
                                                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Text("Ejecutar")
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    if (expanded) {
                                                        expandedAssignmentId = null
                                                    } else {
                                                        expandedAssignmentId = a.id
                                                        scope.launch {
                                                            onGentleBots(
                                                                HostGentleBotsRequest(
                                                                    machineId = selectedMachineId,
                                                                    action = "list_replies",
                                                                    botId = activeBot.id,
                                                                    assignmentId = a.id,
                                                                ),
                                                            ).onSuccess { res ->
                                                                if (res.ok) {
                                                                    repliesByAssignment =
                                                                        repliesByAssignment + (a.id to res.replies)
                                                                }
                                                            }
                                                        }
                                                    }
                                                },
                                            ) {
                                                Text(if (expanded) "Ocultar" else "Hilo")
                                            }
                                        }
                                        if (expanded) {
                                            val replies = repliesByAssignment[a.id].orEmpty()
                                            HorizontalDivider(color = surfaces.hairline)
                                            if (replies.isEmpty()) {
                                                Text(
                                                    text = "Sin respuestas aún.",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            } else {
                                                for (rep in replies) {
                                                    Text(
                                                        text = "• ${rep.text}",
                                                        style = MaterialTheme.typography.bodySmall,
                                                    )
                                                }
                                            }
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                OutlinedTextField(
                                                    value = replyDraft,
                                                    onValueChange = { replyDraft = it },
                                                    placeholder = { Text("Responder…") },
                                                    singleLine = true,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                Button(
                                                    enabled = replyDraft.isNotBlank(),
                                                    onClick = {
                                                        val txt = replyDraft.trim()
                                                        scope.launch {
                                                            onGentleBots(
                                                                HostGentleBotsRequest(
                                                                    machineId = selectedMachineId,
                                                                    action = "append_reply",
                                                                    botId = activeBot.id,
                                                                    assignmentId = a.id,
                                                                    text = txt,
                                                                ),
                                                            ).onSuccess { res ->
                                                                if (res.ok) {
                                                                    replyDraft = ""
                                                                    val refreshed =
                                                                        onGentleBots(
                                                                            HostGentleBotsRequest(
                                                                                machineId = selectedMachineId,
                                                                                action = "list_replies",
                                                                                botId = activeBot.id,
                                                                                assignmentId = a.id,
                                                                            ),
                                                                        ).getOrNull()
                                                                    if (refreshed?.ok == true) {
                                                                        repliesByAssignment =
                                                                            repliesByAssignment + (a.id to refreshed.replies)
                                                                    }
                                                                } else {
                                                                    errorMsg = res.error
                                                                }
                                                            }
                                                        }
                                                    },
                                                ) {
                                                    Text("Enviar")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else if (activeTab == GentleServerTab.SESSIONS) {
                        if (capabilities?.closeAsleep == true) {
                            CloseAsleepSelectorCard(
                                selectedSeconds = closeAsleepSeconds,
                                busy = closeAsleepBusy,
                                onSelectSeconds = { targetSeconds ->
                                    val mId = selectedMachineId.ifBlank { return@CloseAsleepSelectorCard }
                                    scope.launch {
                                        closeAsleepBusy = true
                                        errorMsg = null
                                        onGentleSessions(
                                            HostGentleSessionsRequest(
                                                machineId = mId,
                                                action = "set_close_asleep",
                                                seconds = targetSeconds,
                                            ),
                                        ).onSuccess { res ->
                                            if (res.ok) {
                                                closeAsleepSeconds = res.closeAsleepSeconds ?: targetSeconds
                                                val chosenLabel =
                                                    CLOSE_ASLEEP_OPTIONS.firstOrNull { it.seconds == targetSeconds }?.label
                                                        ?: "${targetSeconds}s"
                                                noticeMsg = "Auto-cierre de sesiones dormidas: $chosenLabel"
                                            } else {
                                                errorMsg = res.error ?: "No se pudo actualizar el auto-cierre"
                                            }
                                        }.onFailure { errorMsg = it.message ?: "Error al actualizar auto-cierre" }
                                        closeAsleepBusy = false
                                    }
                                },
                            )
                        }

                        val closedSessions = remember(sessions) { sessions.filter { it.closed } }
                        val listedSessions = remember(sessions) { sessions.filterNot { it.closed } }

                        if (closedSessions.isNotEmpty()) {
                            ClosedSessionsUndoBanner(
                                closedSessions = closedSessions,
                                onUndo = { sess ->
                                    scope.launch {
                                        errorMsg = null
                                        onGentleSessions(
                                            HostGentleSessionsRequest(
                                                machineId = selectedMachineId,
                                                action = "undo",
                                                sessionId = sess.id,
                                            ),
                                        ).onSuccess { res ->
                                            if (res.ok) {
                                                noticeMsg = "Cierre deshecho: ${sess.title.ifBlank { sess.id }}"
                                                onRefreshAgents()
                                                loadSessions()
                                            } else {
                                                errorMsg = res.error ?: "No se pudo deshacer el cierre"
                                            }
                                        }.onFailure { errorMsg = it.message ?: "Error al deshacer cierre" }
                                    }
                                },
                            )
                        }

                        if (listedSessions.isEmpty() && closedSessions.isEmpty()) {
                            Text(
                                text = "No hay sesiones registradas en gentle-shell-server.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 20.dp),
                            )
                        } else {
                            for (sess in listedSessions) {
                                val isExpanded = expandedSessionId == sess.id
                                val details = detailsBySessionId[sess.id]
                                val detailsErr = detailsErrorBySessionId[sess.id]
                                val isLoadingDetails = loadingDetailsSessionId == sess.id
                                val failureText = sess.failed?.takeIf { it.isNotBlank() } ?: sess.error?.takeIf { it.isNotBlank() }
                                val canRestartIfIdle =
                                    capabilities?.restartIfIdle == true && isGentleSessionIdleAwake(sess)
                                Surface(
                                    shape = RpShapes.small,
                                    color = surfaces.activeCard,
                                    border =
                                        BorderStroke(
                                            1.dp,
                                            when {
                                                failureText != null -> semantic.danger.copy(alpha = 0.55f)
                                                sess.hibernated -> semantic.warning.copy(alpha = 0.55f)
                                                else -> surfaces.hairline
                                            },
                                        ),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(
                                            modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .clickable { toggleSessionPreview(sess) },
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                text = sess.title.ifBlank { sess.id },
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Surface(
                                                shape = RpShapes.extraSmall,
                                                color =
                                                    if (sess.hibernated) {
                                                        semantic.warning.copy(alpha = 0.18f)
                                                    } else {
                                                        semantic.success.copy(alpha = 0.16f)
                                                    },
                                            ) {
                                                Text(
                                                    text = if (sess.hibernated) "Hibernada" else (sess.state ?: "Activa"),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (sess.hibernated) semantic.warning else semantic.success,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                )
                                            }
                                            Icon(
                                                imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                                contentDescription = if (isExpanded) "Ocultar vista previa" else "Ver vista previa",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                        sess.cwd?.takeIf { it.isNotBlank() }?.let { cwd ->
                                            Text(
                                                text = cwd,
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        GentleSessionRowMetadata(
                                            failureText = failureText,
                                            todo = sess.todo,
                                            subagents = sess.subagents,
                                            questionTitle = sess.question?.title,
                                        )
                                        if (isExpanded) {
                                            GentleSessionPreviewCard(
                                                loading = isLoadingDetails,
                                                error = detailsErr,
                                                details = details,
                                            )
                                        }
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            if (sess.hibernated) {
                                                Button(
                                                    onClick = {
                                                        scope.launch {
                                                            onGentleSessions(
                                                                HostGentleSessionsRequest(
                                                                    machineId = selectedMachineId,
                                                                    action = "wake",
                                                                    sessionId = sess.id,
                                                                ),
                                                            ).onSuccess { res ->
                                                                if (res.ok) {
                                                                    noticeMsg = "Sesión despertada: ${sess.title}"
                                                                    onRefreshAgents()
                                                                    loadSessions()
                                                                } else {
                                                                    errorMsg = res.error
                                                                }
                                                            }.onFailure { errorMsg = it.message }
                                                        }
                                                    },
                                                    shape = RpShapes.pill,
                                                ) {
                                                    Text("Despertar")
                                                }
                                            } else {
                                                val liveAgent =
                                                    remember(agents, selectedMachineId, sess) {
                                                        findLiveAgentForSession(agents, selectedMachineId, sess)
                                                    }
                                                if (liveAgent != null && onOpenChat != null) {
                                                    Button(
                                                        onClick = { onOpenChat(liveAgent.agentId) },
                                                        shape = RpShapes.pill,
                                                    ) {
                                                        Text("Abrir chat")
                                                    }
                                                }
                                                OutlinedButton(
                                                    onClick = {
                                                        scope.launch {
                                                            onGentleSessions(
                                                                HostGentleSessionsRequest(
                                                                    machineId = selectedMachineId,
                                                                    action = "hibernate",
                                                                    sessionId = sess.id,
                                                                ),
                                                            ).onSuccess { res ->
                                                                if (res.ok) {
                                                                    noticeMsg = "Sesión hibernada"
                                                                    loadSessions()
                                                                } else {
                                                                    errorMsg = res.error
                                                                }
                                                            }.onFailure { errorMsg = it.message }
                                                        }
                                                    },
                                                    shape = RpShapes.pill,
                                                ) {
                                                    Text("Hibernar")
                                                }
                                                if (canRestartIfIdle) {
                                                    OutlinedButton(
                                                        onClick = {
                                                            scope.launch {
                                                                errorMsg = null
                                                                onGentleSessions(
                                                                    HostGentleSessionsRequest(
                                                                        machineId = selectedMachineId,
                                                                        action = "restart_if_idle",
                                                                        sessionId = sess.id,
                                                                    ),
                                                                ).onSuccess { res ->
                                                                    if (res.ok) {
                                                                        val label = sess.title.ifBlank { sess.id }
                                                                        noticeMsg = "Reinicio seguro solicitado: $label"
                                                                        onRefreshAgents()
                                                                        loadSessions()
                                                                    } else {
                                                                        errorMsg = res.error ?: "No se pudo reiniciar la sesión"
                                                                    }
                                                                }.onFailure { errorMsg = it.message }
                                                            }
                                                        },
                                                        shape = RpShapes.pill,
                                                    ) {
                                                        Text("Reiniciar si está inactiva")
                                                    }
                                                }
                                            }
                                            TextButton(
                                                onClick = { toggleSessionPreview(sess) },
                                                shape = RpShapes.pill,
                                            ) {
                                                Text(if (isExpanded) "Ocultar" else "Vista previa")
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    scope.launch {
                                                        onGentleSessions(
                                                            HostGentleSessionsRequest(
                                                                machineId = selectedMachineId,
                                                                action = "close",
                                                                sessionId = sess.id,
                                                                undoSeconds = 300,
                                                            ),
                                                        ).onSuccess { res ->
                                                            if (res.ok) {
                                                                noticeMsg = "Sesión cerrada"
                                                                loadSessions()
                                                            } else {
                                                                errorMsg = res.error
                                                            }
                                                        }.onFailure { errorMsg = it.message }
                                                    }
                                                },
                                                shape = RpShapes.pill,
                                            ) {
                                                Text("Cerrar")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        // Bots tab
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            OutlinedButton(onClick = { showCreateBot = !showCreateBot }) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text(if (showCreateBot) "Cancelar" else "Nuevo bot")
                            }
                        }
                        if (showCreateBot) {
                            Surface(
                                shape = RpShapes.small,
                                color = surfaces.idleCard,
                                border = BorderStroke(1.dp, surfaces.hairline),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = newBotName,
                                        onValueChange = { newBotName = it },
                                        label = { Text("Nombre del bot") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedTextField(
                                        value = newBotCwd,
                                        onValueChange = { newBotCwd = it },
                                        label = { Text("Carpeta del proyecto (cwd)") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedTextField(
                                        value = newBotInstructions,
                                        onValueChange = { newBotInstructions = it },
                                        label = { Text("Instrucciones") },
                                        maxLines = 3,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                        Button(
                                            enabled = newBotName.isNotBlank() && newBotCwd.isNotBlank(),
                                            onClick = {
                                                scope.launch {
                                                    onGentleBots(
                                                        HostGentleBotsRequest(
                                                            machineId = selectedMachineId,
                                                            action = "create",
                                                            name = newBotName.trim(),
                                                            cwd = newBotCwd.trim(),
                                                            instructions = newBotInstructions.trim(),
                                                        ),
                                                    ).onSuccess { res ->
                                                        if (res.ok) {
                                                            newBotName = ""
                                                            newBotCwd = ""
                                                            newBotInstructions = ""
                                                            showCreateBot = false
                                                            noticeMsg = "Bot creado"
                                                            loadBots()
                                                        } else {
                                                            errorMsg = res.error
                                                        }
                                                    }.onFailure { errorMsg = it.message }
                                                }
                                            },
                                        ) {
                                            Text("Crear bot")
                                        }
                                    }
                                }
                            }
                        }
                        if (bots.isEmpty()) {
                            Text(
                                text = "No hay bots privados configurados en este host.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 16.dp),
                            )
                        } else {
                            for (bot in bots) {
                                Surface(
                                    shape = RpShapes.small,
                                    color = surfaces.activeCard,
                                    border = BorderStroke(1.dp, surfaces.hairline),
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                selectedBot = bot
                                                loadBotDetails(bot)
                                            },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                text = bot.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            Text(
                                                text = bot.cwd,
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (bot.instructions.isNotBlank()) {
                                                Text(
                                                    text = bot.instructions,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = {
                                                scope.launch {
                                                    onGentleBots(
                                                        HostGentleBotsRequest(
                                                            machineId = selectedMachineId,
                                                            action = "delete",
                                                            botId = bot.id,
                                                        ),
                                                    ).onSuccess { res ->
                                                        if (res.ok) {
                                                            noticeMsg = "Bot eliminado"
                                                            loadBots()
                                                        } else {
                                                            errorMsg = res.error
                                                        }
                                                    }.onFailure { errorMsg = it.message }
                                                }
                                            },
                                        ) {
                                            Icon(
                                                Icons.Filled.Delete,
                                                contentDescription = "Eliminar bot",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CloseAsleepSelectorCard(
    selectedSeconds: Int?,
    busy: Boolean,
    onSelectSeconds: (Int) -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    Surface(
        shape = RpShapes.small,
        color = surfaces.idleCard,
        border = BorderStroke(1.dp, surfaces.hairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "Auto-cerrar dormidas",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (opt in CLOSE_ASLEEP_OPTIONS) {
                    val selected = selectedSeconds == opt.seconds
                    FilterChip(
                        selected = selected,
                        enabled = !busy,
                        onClick = { onSelectSeconds(opt.seconds) },
                        shape = RpShapes.pill,
                        label = { Text(opt.label) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ClosedSessionsUndoBanner(
    closedSessions: List<HostGentleSessionItem>,
    onUndo: (HostGentleSessionItem) -> Unit,
) {
    val semantic = MaterialTheme.colorScheme.rpSemantic
    Surface(
        shape = RpShapes.small,
        color = semantic.warning.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, semantic.warning.copy(alpha = 0.40f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text =
                    if (closedSessions.size == 1) {
                        "Sesión cerrada recientemente"
                    } else {
                        "Sesiones cerradas recientemente (${closedSessions.size})"
                    },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = semantic.warning,
            )
            for (sess in closedSessions) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = sess.title.ifBlank { sess.id },
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = { onUndo(sess) },
                        shape = RpShapes.pill,
                    ) {
                        Text("Deshacer cierre")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GentleSessionRowMetadata(
    failureText: String?,
    todo: HostGentleSessionTodo?,
    subagents: HostGentleSessionSubagents?,
    questionTitle: String?,
) {
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current

    if (!failureText.isNullOrBlank()) {
        Surface(
            shape = RpShapes.extraSmall,
            color = semantic.danger.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.40f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "Error: $failureText",
                style = MaterialTheme.typography.labelSmall,
                color = semantic.danger,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }

    val hasTodo = todo != null && todo.total > 0
    val hasSubagents = subagents != null && (subagents.shown.isNotEmpty() || subagents.more > 0)
    val hasQuestion = !questionTitle.isNullOrBlank()
    if (!hasTodo && !hasSubagents && !hasQuestion) return

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (hasTodo) {
            Surface(
                shape = RpShapes.extraSmall,
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
            ) {
                Text(
                    text = "Tareas ${todo.done}/${todo.total}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        if (hasQuestion) {
            Surface(
                shape = RpShapes.extraSmall,
                color = semantic.warning.copy(alpha = 0.16f),
            ) {
                Text(
                    text = "Pregunta: ${questionTitle.take(40)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = semantic.warning,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        if (hasSubagents) {
            for (sub in subagents.shown.take(3)) {
                Surface(
                    shape = RpShapes.extraSmall,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        text = "${sub.name.ifBlank { sub.agent }} · ${sub.state}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            val overflow = subagents.more + (subagents.shown.size - 3).coerceAtLeast(0)
            if (overflow > 0) {
                Surface(
                    shape = RpShapes.extraSmall,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        text = "+$overflow",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GentleSessionPreviewCard(
    loading: Boolean,
    error: String?,
    details: HostGentleSessionDetails?,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current

    Surface(
        shape = RpShapes.extraSmall,
        color = surfaces.insetBlock,
        border = BorderStroke(1.dp, surfaces.hairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (loading && details == null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(
                        text = "Cargando vista previa sin despertar…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (!error.isNullOrBlank()) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.labelSmall,
                    color = semantic.danger,
                )
            } else if (details != null) {
                val asked = details.asked?.trim()?.takeIf { it.isNotEmpty() }
                val said = details.said?.trim()?.takeIf { it.isNotEmpty() }
                val todo = details.todo
                val subagents = details.subagents
                val question = details.question

                if (asked != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Último prompt",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = asked,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (said != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Última respuesta",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = said,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 6,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (todo != null && todo.total > 0) {
                    val progress = (todo.done.toFloat() / todo.total.toFloat()).coerceIn(0f, 1f)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Progreso (${todo.done}/${todo.total})",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (todo.blocked > 0) {
                                Text(
                                    text = "${todo.blocked} bloqueadas",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = semantic.danger,
                                )
                            }
                        }
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().height(4.dp),
                        )
                        todo.now?.takeIf { it.isNotBlank() }?.let { nowTask ->
                            Text(
                                text = "Ahora: $nowTask",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (subagents != null && (subagents.shown.isNotEmpty() || subagents.more > 0)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Subagentes",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            for (sub in subagents.shown.take(6)) {
                                Surface(
                                    shape = RpShapes.extraSmall,
                                    color = surfaces.activeCard,
                                    border = BorderStroke(1.dp, surfaces.hairline),
                                ) {
                                    Text(
                                        text = "${sub.name.ifBlank { sub.agent }} · ${sub.state}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            if (subagents.more > 0) {
                                Text(
                                    text = "+${subagents.more} más",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
                if (question != null) {
                    Text(
                        text = "Pregunta pendiente: ${question.title.ifBlank { question.method }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.warning,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (asked == null && said == null && (todo == null || todo.total == 0) && subagents == null && question == null) {
                    Text(
                        text = "Sin actividad reciente registrada.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
