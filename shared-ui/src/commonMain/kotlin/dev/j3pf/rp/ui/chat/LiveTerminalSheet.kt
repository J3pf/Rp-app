package dev.j3pf.rp.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.j3pf.rp.client.ws.RelayLock
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.HostTermInputResult
import dev.j3pf.rp.protocol.HostTermSnapshotResult
import dev.j3pf.rp.ui.components.RpModalBottomSheet
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rememberIsAppForeground
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

data class LiveTerminalTarget(
    val machineId: String,
    val paneId: String,
    val backend: String? = null,
)

/**
 * Resolves a live terminal target when the agent is online, unredacted, exposes a non-blank paneId,
 * and is managed by `rp-host` (spawned by host or bridged via `herdr`/`rex`).
 */
fun resolveLiveTerminalTarget(agent: AgentSummary?): LiveTerminalTarget? {
    if (agent == null || !agent.online || agent.redacted) return null
    val paneId =
        agent.herdr
            ?.paneId
            ?.trim()
            ?.takeIf { it.isNotEmpty() } ?: return null
    val backend =
        when {
            agent.agentId.startsWith("${agent.machineId}:herdr:") -> "herdr"
            agent.agentId.startsWith("${agent.machineId}:rex:") -> "rex"
            agent.spawnedByHost -> null
            else -> return null
        }
    return LiveTerminalTarget(machineId = agent.machineId, paneId = paneId, backend = backend)
}

private val TERMINAL_QUICK_KEYS: List<Pair<String, String>> =
    listOf(
        "Ctrl+C" to "C-c",
        "Esc" to "Escape",
        "Tab" to "Tab",
        "↑" to "Up",
        "↓" to "Down",
        "←" to "Left",
        "→" to "Right",
        "Enter" to "Enter",
    )

private val TERM_UNLOCK_MONOTONIC_EPOCH = TimeSource.Monotonic.markNow()

private fun termUnlockMonotonicMs(): Long = TERM_UNLOCK_MONOTONIC_EPOCH.elapsedNow().inWholeMilliseconds

/**
 * Short-lived in-memory biometric unlock window scoped strictly to a single `(agentId, paneId)`
 * while [LiveTerminalSheet] remains open. Uses a monotonic clock and [RelayLock] synchronization;
 * revoked immediately on sheet dismiss, background/logout, clock rollback, or after [ttlMs].
 */
class TermUnlockWindow(
    private val ttlMs: Long = 60_000L,
    private val nowMs: () -> Long = ::termUnlockMonotonicMs,
) {
    private val lock = RelayLock()
    private var unlockedAgentId: String? = null
    private var unlockedPaneId: String? = null
    private var grantedAtMs: Long = Long.MIN_VALUE
    private var expiresAtMs: Long = Long.MIN_VALUE

    fun isUnlocked(
        agentId: String,
        paneId: String,
    ): Boolean =
        lock.withLock {
            val now = nowMs()
            if (unlockedAgentId == agentId && unlockedPaneId == paneId && now >= grantedAtMs && now < expiresAtMs) {
                return@withLock true
            }
            if (now >= expiresAtMs || now < grantedAtMs) {
                clearLocked()
            }
            false
        }

    fun grant(
        agentId: String,
        paneId: String,
    ) {
        lock.withLock {
            val now = nowMs()
            unlockedAgentId = agentId
            unlockedPaneId = paneId
            grantedAtMs = now
            expiresAtMs = now + ttlMs
        }
    }

    fun clear() {
        lock.withLock { clearLocked() }
    }

    private fun clearLocked() {
        unlockedAgentId = null
        unlockedPaneId = null
        grantedAtMs = Long.MIN_VALUE
        expiresAtMs = Long.MIN_VALUE
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveTerminalSheet(
    paneId: String,
    onSnapshot: suspend (ifNoneMatch: String?) -> Result<HostTermSnapshotResult>,
    onInput: suspend (text: String?, keys: List<String>?) -> Result<HostTermInputResult>,
    onDismiss: () -> Unit,
    onClearUnlock: () -> Unit = {},
    connected: Boolean = true,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var content by remember(paneId) { mutableStateOf("") }
    var lastEtag by remember(paneId) { mutableStateOf<String?>(null) }
    var loading by remember(paneId) { mutableStateOf(true) }
    var snapshotError by remember(paneId) { mutableStateOf<String?>(null) }
    var inputError by remember(paneId) { mutableStateOf<String?>(null) }
    var sending by remember(paneId) { mutableStateOf(false) }
    var inputText by remember(paneId) { mutableStateOf("") }
    var refreshTrigger by remember(paneId) { mutableIntStateOf(0) }
    val scrollState = rememberScrollState()

    DisposableEffect(paneId) {
        onDispose { onClearUnlock() }
    }

    suspend fun fetchSnapshot(forceFull: Boolean = false): Boolean {
        val result = onSnapshot(if (forceFull) null else lastEtag)
        var succeeded = false
        result
            .onSuccess { res ->
                if (res.ok) {
                    res.etag?.let { lastEtag = it }
                    if (!res.unchanged) {
                        content = res.content
                    }
                    snapshotError = null
                    succeeded = true
                } else {
                    snapshotError = res.error ?: "No se pudo capturar la terminal"
                }
            }.onFailure { err ->
                snapshotError = err.message ?: "Error al capturar la terminal"
            }
        loading = false
        return succeeded
    }

    val isForeground = rememberIsAppForeground()
    LaunchedEffect(paneId, refreshTrigger, connected, isForeground) {
        if (!connected || !isForeground) {
            loading = false
            return@LaunchedEffect
        }
        var first = true
        var consecutiveFailures = 0
        while (isActive) {
            val ok = fetchSnapshot(forceFull = first && refreshTrigger > 0)
            first = false
            if (ok) {
                consecutiveFailures = 0
                delay(1_000L)
            } else {
                consecutiveFailures++
                val backoffMs = (1_000L shl (consecutiveFailures - 1).coerceAtMost(4)).coerceAtMost(15_000L)
                delay(backoffMs)
            }
        }
    }

    LaunchedEffect(content) {
        if (scrollState.maxValue - scrollState.value < 180) {
            scrollState.scrollTo(scrollState.maxValue)
        }
    }

    RpModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RpShapes.sheet,
    ) {
        val surfaces = MaterialTheme.colorScheme.rpSurfaces
        val semantic = MaterialTheme.colorScheme.rpSemantic
        val monoFont = LocalRpMonoFontFamily.current

        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.88f)
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Terminal en vivo",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Pane $paneId · actualizando cada 1 s",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { refreshTrigger++ }) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Actualizar terminal")
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Cerrar terminal")
                }
            }

            HorizontalDivider(color = surfaces.hairline)

            val bannerError =
                when {
                    inputError != null && snapshotError != null && inputError != snapshotError ->
                        "$inputError\n$snapshotError"
                    else -> inputError ?: snapshotError
                }
            if (bannerError != null) {
                Surface(
                    color = semantic.danger.copy(alpha = 0.14f),
                    shape = RpShapes.small,
                    border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = bannerError,
                            color = semantic.danger,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f).padding(vertical = 4.dp),
                        )
                        if (inputError != null) {
                            IconButton(
                                onClick = { inputError = null },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = "Descartar error",
                                    tint = semantic.danger,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }

            Surface(
                shape = RpShapes.card,
                color = Color(0xFF0D111A),
                border = BorderStroke(1.dp, surfaces.hairline),
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
            ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(12.dp),
                ) {
                    if (loading && content.isEmpty()) {
                        CircularProgressIndicator(
                            modifier = Modifier.align(Alignment.Center).size(28.dp),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        SelectionContainer {
                            Text(
                                text = content.ifEmpty { "(sin salida en el pane)" },
                                color = Color(0xFFE6EDF3),
                                fontFamily = monoFont,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .verticalScroll(scrollState),
                            )
                        }
                    }
                }
            }

            val keyChipColors =
                AssistChipDefaults.assistChipColors(
                    containerColor = surfaces.activeCard,
                    labelColor = MaterialTheme.colorScheme.onSurface,
                )
            val keyChipBorder = BorderStroke(1.dp, surfaces.hairline)
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TERMINAL_QUICK_KEYS.forEach { (label, keyToken) ->
                    AssistChip(
                        onClick = {
                            if (!sending) {
                                sending = true
                                scope.launch {
                                    var delivered = false
                                    try {
                                        onInput(null, listOf(keyToken))
                                            .onSuccess { res ->
                                                if (res.ok) {
                                                    inputError = null
                                                    delivered = true
                                                } else {
                                                    inputError = res.error ?: "No se pudo enviar tecla"
                                                }
                                            }.onFailure { err ->
                                                inputError = err.message ?: "Error al enviar tecla"
                                            }
                                    } finally {
                                        sending = false
                                    }
                                    if (delivered) {
                                        delay(120L)
                                        fetchSnapshot()
                                    }
                                }
                            }
                        },
                        enabled = !sending,
                        shape = RpShapes.pill,
                        colors = keyChipColors,
                        border = keyChipBorder,
                        label = {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = monoFont,
                            )
                        },
                    )
                }
            }

            val canSendInput = !sending && inputText.isNotEmpty()
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text("Enviar comando o texto + Enter…", style = MaterialTheme.typography.bodySmall) },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = monoFont),
                    shape = RpShapes.pill,
                    singleLine = true,
                    enabled = !sending,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = CircleShape,
                    color = if (canSendInput) MaterialTheme.colorScheme.primary else surfaces.idleCard,
                    contentColor =
                        if (canSendInput) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    border = if (canSendInput) null else BorderStroke(1.dp, surfaces.hairline),
                ) {
                    IconButton(
                        enabled = canSendInput,
                        onClick = {
                            val payload = inputText
                            sending = true
                            scope.launch {
                                var delivered = false
                                try {
                                    onInput(payload, listOf("Enter"))
                                        .onSuccess { res ->
                                            if (res.ok) {
                                                inputText = ""
                                                inputError = null
                                                delivered = true
                                            } else {
                                                inputError = res.error ?: "No se pudo enviar entrada"
                                            }
                                        }.onFailure { err ->
                                            inputError = err.message ?: "Error al enviar entrada"
                                        }
                                } finally {
                                    sending = false
                                }
                                if (delivered) {
                                    delay(150L)
                                    fetchSnapshot()
                                }
                            }
                        },
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Enviar a la terminal",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}
