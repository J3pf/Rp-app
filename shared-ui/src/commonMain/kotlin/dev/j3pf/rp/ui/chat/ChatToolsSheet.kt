package dev.j3pf.rp.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.ui.components.RpModalBottomSheet
import dev.j3pf.rp.ui.components.clampRpSheetDragOffset
import dev.j3pf.rp.ui.components.shouldDismissRpSheetDrag
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces

internal enum class ChatToolActionId {
    DIFF,
    FILES,
    LIVE_TERMINAL,
    MEMORY,
    GENTLE_CONTROL,
    AGY_CONTROL,
    MODEL_PICKER,
    SEARCH,
    DOWNLOAD,
    SNAPSHOT_TERM,
    CLEAN_WORKTREE,
    INFO,
}

/**
 * Formats the clickable Git branch pill for the chat header subtitle, folding the changed-file
 * count directly into the branch pill so we never need a duplicate `Diff (N)` chip in top bar actions.
 */
internal fun formatGitBranchBadge(
    rawBranch: String?,
    diffFileCount: Int,
): Pair<String, Boolean>? {
    val trimmed = rawBranch?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    val hadDirtyMarker = trimmed.endsWith(" *") || trimmed.endsWith("*")
    val cleanBranch = trimmed.removeSuffix(" *").removeSuffix("*").trim()
    if (cleanBranch.isEmpty()) return null
    return when {
        diffFileCount > 0 -> "⎇ $cleanBranch · $diffFileCount" to true
        hadDirtyMarker -> "⎇ $cleanBranch *" to true
        else -> "⎇ $cleanBranch" to false
    }
}

/**
 * Voice mode only claims header space while actively listening/speaking or enabled;
 * when inactive it lives inside [ChatToolsSheet].
 */
internal fun shouldShowVoiceHeaderAction(
    hasVoiceToggle: Boolean,
    handsFreeVoice: Boolean,
    isSpeaking: Boolean,
): Boolean = hasVoiceToggle && (handsFreeVoice || isSpeaking)

/**
 * Downward-only drag clamp for [ChatToolsSheet]. Prevents upward overshoot (offset < 0),
 * avoiding Material 3 1.4.0's AnchoredDraggable upward-fling oscillation loop.
 */
internal fun clampSheetDragOffset(
    currentOffsetPx: Float,
    deltaPx: Float,
): Float = clampRpSheetDragOffset(currentOffsetPx, deltaPx)

internal fun shouldDismissSheetDrag(
    offsetPx: Float,
    velocityPxPerSec: Float,
    dismissDistancePx: Float,
    dismissVelocityPxPerSec: Float = 900f,
): Boolean = shouldDismissRpSheetDrag(offsetPx, velocityPxPerSec, dismissDistancePx, dismissVelocityPxPerSec)

internal fun resolveAvailableChatToolActions(
    agent: AgentSummary?,
    readOnly: Boolean,
    hasBrowseFiles: Boolean,
    hasLiveTerminal: Boolean,
    hasBrowseMemory: Boolean,
    hasGentleControl: Boolean,
    hasDownloadFile: Boolean,
    canPeekTerminal: Boolean,
    hasCleanWorktree: Boolean = false,
    hasModelPicker: Boolean = false,
    hasAgyControl: Boolean = false,
): List<ChatToolActionId> {
    val canHostInteract = !readOnly && agent?.online == true && !agent.redacted
    val isWorktree =
        agent != null &&
            !agent.redacted &&
            dev.j3pf.rp.protocol
                .isManagedWorktreePath(agent.cwd)
    return buildList {
        if (agent != null) add(ChatToolActionId.DIFF)
        if (canHostInteract && hasBrowseFiles) add(ChatToolActionId.FILES)
        if (canHostInteract && hasLiveTerminal) add(ChatToolActionId.LIVE_TERMINAL)
        if (canHostInteract && hasBrowseMemory) add(ChatToolActionId.MEMORY)
        if (!readOnly && hasGentleControl && supportsGentleControl(agent)) add(ChatToolActionId.GENTLE_CONTROL)
        if (!readOnly && hasAgyControl && supportsAgyControl(agent)) add(ChatToolActionId.AGY_CONTROL)
        if (!readOnly && hasModelPicker && supportsModelPicker(agent)) add(ChatToolActionId.MODEL_PICKER)
        add(ChatToolActionId.SEARCH)
        if (canHostInteract && hasDownloadFile) add(ChatToolActionId.DOWNLOAD)
        if (canPeekTerminal) add(ChatToolActionId.SNAPSHOT_TERM)
        if (!readOnly && isWorktree && hasCleanWorktree) add(ChatToolActionId.CLEAN_WORKTREE)
        add(ChatToolActionId.INFO)
    }
}

private data class ChatToolTileSpec(
    val id: ChatToolActionId,
    val label: String,
    val icon: ImageVector,
    val badge: String? = null,
    val emphasized: Boolean = false,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatToolsSheet(
    agent: AgentSummary?,
    readOnly: Boolean,
    diffFileCount: Int,
    handsFreeVoice: Boolean,
    hideToolCalls: Boolean,
    showQuickShortcuts: Boolean,
    hasQuickShortcuts: Boolean,
    muted: Boolean,
    chatFontScale: Float,
    chatMessageSpacing: String,
    hasBrowseFiles: Boolean,
    hasLiveTerminal: Boolean,
    hasBrowseMemory: Boolean,
    hasGentleControl: Boolean,
    hasDownloadFile: Boolean,
    canPeekTerminal: Boolean,
    hasCleanWorktree: Boolean = false,
    hasModelPicker: Boolean = false,
    hasAgyControl: Boolean = false,
    hasHandsFreeVoice: Boolean,
    hasToggleQuickShortcuts: Boolean,
    onDismiss: () -> Unit,
    onAction: (ChatToolActionId) -> Unit,
    onToggleHandsFreeVoice: () -> Unit,
    onToggleHideToolCalls: () -> Unit,
    onToggleQuickShortcuts: () -> Unit,
    onToggleMute: () -> Unit,
    onFontScaleChange: (Float) -> Unit,
    onMessageSpacingChange: (String) -> Unit,
    onRequestQuit: () -> Unit,
    onForget: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val availableIds =
        resolveAvailableChatToolActions(
            agent = agent,
            readOnly = readOnly,
            hasBrowseFiles = hasBrowseFiles,
            hasLiveTerminal = hasLiveTerminal,
            hasBrowseMemory = hasBrowseMemory,
            hasGentleControl = hasGentleControl,
            hasDownloadFile = hasDownloadFile,
            canPeekTerminal = canPeekTerminal,
            hasCleanWorktree = hasCleanWorktree,
            hasModelPicker = hasModelPicker,
            hasAgyControl = hasAgyControl,
        )
    val gentleModeRaw =
        agent
            ?.gentleMode
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotBlank() && it != "unknown" }
    val tiles =
        availableIds.map { id ->
            when (id) {
                ChatToolActionId.DIFF ->
                    ChatToolTileSpec(
                        id = id,
                        label = "Diff Git",
                        icon = Icons.Filled.Code,
                        badge = if (diffFileCount > 0) "$diffFileCount" else null,
                        emphasized = diffFileCount > 0,
                    )
                ChatToolActionId.FILES ->
                    ChatToolTileSpec(id = id, label = "Archivos", icon = Icons.Filled.Folder)
                ChatToolActionId.LIVE_TERMINAL ->
                    ChatToolTileSpec(id = id, label = "Terminal", icon = Icons.Filled.Terminal)
                ChatToolActionId.MEMORY ->
                    ChatToolTileSpec(id = id, label = "Engram", icon = Icons.Filled.Psychology)
                ChatToolActionId.GENTLE_CONTROL ->
                    ChatToolTileSpec(
                        id = id,
                        label = "Gentle",
                        icon = Icons.Filled.Tune,
                        badge = gentleModeRaw?.uppercase(),
                        emphasized = gentleModeRaw == "yolo" || gentleModeRaw == "super-yolo",
                    )
                ChatToolActionId.AGY_CONTROL ->
                    ChatToolTileSpec(
                        id = id,
                        label = "AGY",
                        icon = Icons.Filled.Tune,
                        emphasized = true,
                    )
                ChatToolActionId.MODEL_PICKER ->
                    ChatToolTileSpec(id = id, label = "Modelo", icon = Icons.Filled.AutoAwesome)
                ChatToolActionId.SEARCH ->
                    ChatToolTileSpec(id = id, label = "Buscar", icon = Icons.Filled.Search)
                ChatToolActionId.DOWNLOAD ->
                    ChatToolTileSpec(id = id, label = "Descargar", icon = Icons.Filled.Download)
                ChatToolActionId.SNAPSHOT_TERM ->
                    ChatToolTileSpec(id = id, label = "Snapshot", icon = Icons.Filled.Computer)
                ChatToolActionId.CLEAN_WORKTREE ->
                    ChatToolTileSpec(id = id, label = "Worktree", icon = Icons.Filled.DeleteOutline)
                ChatToolActionId.INFO ->
                    ChatToolTileSpec(id = id, label = "Información", icon = Icons.Filled.Info)
            }
        }

    RpModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        val bodyScroll = rememberScrollState()
        val surfaces = MaterialTheme.colorScheme.rpSurfaces
        val monoFont = LocalRpMonoFontFamily.current
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Herramientas del chat",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    val subtitle =
                        listOfNotNull(
                            agent?.launcher?.takeIf { it.isNotBlank() },
                            agent?.gitBranch?.takeIf { it.isNotBlank() && !agent.redacted }?.let { "⎇ $it" },
                        ).joinToString(" · ")
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Cerrar")
                }
            }

            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(
                            state = bodyScroll,
                            enabled = bodyScroll.maxValue > 0,
                            overscrollEffect = null,
                        ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 1. Quick actions grid (3 columns)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    tiles.chunked(3).forEach { rowTiles ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rowTiles.forEach { tile ->
                                ChatToolGridTile(
                                    spec = tile,
                                    onClick = {
                                        onDismiss()
                                        onAction(tile.id)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(3 - rowTiles.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                // 2. Quick toggles grouped in a clean Dark Precision card
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Opciones rápidas",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Surface(
                        shape = RpShapes.card,
                        color = surfaces.idleCard,
                        border = BorderStroke(1.dp, surfaces.hairline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                            val switchRows =
                                buildList<Triple<String, Boolean, () -> Unit>> {
                                    if (hasHandsFreeVoice) {
                                        add(Triple("Modo manos libres (voz)", handsFreeVoice, onToggleHandsFreeVoice))
                                    }
                                    add(Triple("Ocultar bloques de herramientas", hideToolCalls, onToggleHideToolCalls))
                                    if (!readOnly && hasToggleQuickShortcuts && hasQuickShortcuts) {
                                        add(Triple("Comandos rápidos (/)", showQuickShortcuts, onToggleQuickShortcuts))
                                    }
                                    add(Triple("Silenciar notificaciones del agente", muted, onToggleMute))
                                }
                            switchRows.forEachIndexed { idx, (label, checked, onToggle) ->
                                ChatToolSwitchRow(
                                    label = label,
                                    checked = checked,
                                    onToggle = onToggle,
                                )
                                if (idx < switchRows.lastIndex) {
                                    HorizontalDivider(color = surfaces.hairline.copy(alpha = 0.55f))
                                }
                            }
                        }
                    }
                }

                // 3. Reading preferences grouped in a clean Dark Precision card
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Lectura",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Surface(
                        shape = RpShapes.card,
                        color = surfaces.idleCard,
                        border = BorderStroke(1.dp, surfaces.hairline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Tamaño de letra (${(chatFontScale * 100).toInt()}%)",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextButton(
                                        onClick = { onFontScaleChange((chatFontScale - 0.10f).coerceAtLeast(0.80f)) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    ) {
                                        Text("A-", fontFamily = monoFont, fontWeight = FontWeight.Bold)
                                    }
                                    if (kotlin.math.abs(chatFontScale - 1.0f) > 0.03f) {
                                        TextButton(
                                            onClick = { onFontScaleChange(1.0f) },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        ) {
                                            Text("100%", style = MaterialTheme.typography.labelMedium.copy(fontFamily = monoFont))
                                        }
                                    }
                                    TextButton(
                                        onClick = { onFontScaleChange((chatFontScale + 0.10f).coerceAtMost(1.45f)) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    ) {
                                        Text("A+", fontFamily = monoFont, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            HorizontalDivider(color = surfaces.hairline.copy(alpha = 0.55f))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Espaciado",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(
                                        "compact" to "Compacto",
                                        "normal" to "Normal",
                                        "spacious" to "Amplio",
                                    ).forEach { (id, label) ->
                                        val isSelected = chatMessageSpacing == id
                                        FilterChip(
                                            selected = isSelected,
                                            onClick = { onMessageSpacingChange(id) },
                                            colors =
                                                FilterChipDefaults.filterChipColors(
                                                    containerColor = surfaces.activeCard,
                                                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    selectedContainerColor =
                                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f),
                                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                                ),
                                            border =
                                                if (isSelected) {
                                                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.60f))
                                                } else {
                                                    BorderStroke(1.dp, surfaces.hairline)
                                                },
                                            label = {
                                                Text(
                                                    text = label,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                                )
                                            },
                                            shape = RoundedCornerShape(999.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 4. Session lifecycle action
                if (!readOnly && agent != null) {
                    HorizontalDivider(color = surfaces.hairline)
                    if (agent.online) {
                        OutlinedButton(
                            onClick = {
                                onDismiss()
                                onRequestQuit()
                            },
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f)),
                            shape = RpShapes.pill,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Cerrar agente (/quit)", color = MaterialTheme.colorScheme.error)
                        }
                    } else {
                        OutlinedButton(
                            onClick = {
                                onDismiss()
                                onForget()
                            },
                            border = BorderStroke(1.dp, surfaces.hairline),
                            shape = RpShapes.pill,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Olvidar agente")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatToolGridTile(
    spec: ChatToolTileSpec,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    val accentColor = if (spec.emphasized) semantic.warning else MaterialTheme.colorScheme.primary
    val containerColor =
        if (spec.emphasized) {
            semantic.warning.copy(alpha = 0.12f)
        } else {
            surfaces.activeCard
        }
    val contentColor =
        if (spec.emphasized) {
            semantic.warning
        } else {
            MaterialTheme.colorScheme.onSurface
        }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border =
            BorderStroke(
                width = 1.dp,
                brush =
                    Brush.verticalGradient(
                        listOf(
                            if (spec.emphasized) semantic.warning.copy(alpha = 0.50f) else surfaces.topHighlight,
                            surfaces.hairline,
                        ),
                    ),
            ),
        modifier =
            modifier
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onClick),
    ) {
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp)) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier =
                        Modifier
                            .size(32.dp)
                            .clip(RpShapes.small)
                            .background(accentColor.copy(alpha = 0.14f)),
                ) {
                    Icon(
                        imageVector = spec.icon,
                        contentDescription = spec.label,
                        tint = accentColor,
                        modifier = Modifier.size(19.dp),
                    )
                }
                Text(
                    text = spec.label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
            if (!spec.badge.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (spec.emphasized) semantic.warning.copy(alpha = 0.22f) else MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.align(Alignment.TopEnd),
                ) {
                    Text(
                        text = spec.badge,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                        fontWeight = FontWeight.Bold,
                        color = if (spec.emphasized) semantic.warning else MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatToolSwitchRow(
    label: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onToggle)
                .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
        Switch(
            checked = checked,
            onCheckedChange = { onToggle() },
        )
    }
}
