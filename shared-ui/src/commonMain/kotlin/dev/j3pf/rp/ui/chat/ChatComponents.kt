package dev.j3pf.rp.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.chat.AssistantMsg
import dev.j3pf.rp.chat.Block
import dev.j3pf.rp.chat.ChatItem
import dev.j3pf.rp.chat.PromptCard
import dev.j3pf.rp.chat.SubagentCardItem
import dev.j3pf.rp.chat.SystemNote
import dev.j3pf.rp.chat.ToolRun
import dev.j3pf.rp.chat.ToolStatus
import dev.j3pf.rp.chat.UserMsg
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.AttachmentRef
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.TodoItem
import dev.j3pf.rp.protocol.formatCompactTokens
import dev.j3pf.rp.protocol.parseHerdrTabMeta
import dev.j3pf.rp.ui.agents.cleanHerdrTabId
import dev.j3pf.rp.ui.components.TagChip
import dev.j3pf.rp.ui.theme.LocalReducedMotion
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import dev.j3pf.rp.ui.util.LocalSearchHighlight
import dev.j3pf.rp.ui.util.SearchHighlightState
import dev.j3pf.rp.ui.util.humanSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun AttachmentChip(
    name: String,
    size: Long,
    state: AttachmentUploadState,
    progress: Float,
    error: String?,
    onRemove: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    thumbnail: ImageBitmap? = null,
    onPreview: (() -> Unit)? = null,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val isError = state == AttachmentUploadState.ERROR
    if (thumbnail != null && !isError) {
        Box(modifier = modifier.size(64.dp)) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = surfaces.elevatedDeck,
                border = BorderStroke(1.dp, surfaces.hairline),
                modifier =
                    Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(14.dp))
                        .then(if (onPreview != null) Modifier.clickable(onClick = onPreview) else Modifier),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Image(
                        bitmap = thumbnail,
                        contentDescription = "Vista previa de $name",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (onPreview != null) {
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.74f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.26f)),
                            modifier =
                                Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(4.dp)
                                    .size(20.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Filled.Crop,
                                    contentDescription = "Ver o recortar imagen",
                                    tint = Color.White,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                    }
                    when (state) {
                        AttachmentUploadState.UPLOADING -> {
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier =
                                    Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .height(3.dp),
                            )
                        }

                        AttachmentUploadState.PREPARING -> {
                            LinearProgressIndicator(
                                modifier =
                                    Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .height(3.dp),
                            )
                        }

                        else -> {}
                    }
                }
            }
            Surface(
                onClick = onRemove,
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.80f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.32f)),
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(3.dp)
                        .size(22.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Quitar",
                        tint = Color.White,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
        return
    }

    val borderColor =
        if (isError) {
            MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
        } else {
            surfaces.hairline
        }
    val containerColor =
        if (isError) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
        } else {
            surfaces.elevatedDeck
        }
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier =
                        if (onPreview != null) {
                            Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onPreview)
                                .padding(end = 2.dp)
                        } else {
                            Modifier.padding(end = 2.dp)
                        },
                ) {
                    if (thumbnail != null) {
                        Image(
                            bitmap = thumbnail,
                            contentDescription = "Vista previa de $name",
                            contentScale = ContentScale.Crop,
                            modifier =
                                Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(6.dp)),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.AttachFile,
                            contentDescription = null,
                            tint = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                    Text(
                        text = name + if (size > 0) " · ${humanSize(size)}" else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (onPreview != null) {
                        Icon(
                            Icons.Filled.Crop,
                            contentDescription = "Ver o recortar imagen",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                IconButton(onClick = onRemove, modifier = Modifier.size(20.dp)) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "Quitar",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            when (state) {
                AttachmentUploadState.UPLOADING -> {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                                .clip(RoundedCornerShape(999.dp)),
                    )
                }

                AttachmentUploadState.PREPARING -> {
                    LinearProgressIndicator(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                                .clip(RoundedCornerShape(999.dp)),
                    )
                }

                AttachmentUploadState.ERROR -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(error ?: "Error", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                        Text(
                            text = "Reintentar",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier =
                                Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(onClick = onRetry)
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                }

                else -> {}
            }
        }
    }
}

internal fun infoDialogRows(
    agent: AgentSummary,
    liveModel: String? = null,
    liveThinking: String? = null,
    contextSummary: String? = null,
): List<Pair<String, String?>> {
    val muxLabel =
        if (agent.herdr?.paneId?.startsWith("block:") == true || agent.agentId.contains(":rex:")) {
            "rex"
        } else {
            "herdr"
        }
    return listOf(
        "PC" to agent.machineName,
        "Carpeta" to if (agent.redacted) null else agent.cwd,
        "Rama" to if (agent.redacted) null else agent.gitBranch,
        "Modelo" to (liveModel ?: agent.model?.label),
        "Razonamiento" to liveThinking,
        "Contexto" to contextSummary,
        "Lanzador" to agent.launcher,
        muxLabel to agent.herdr?.let { listOfNotNull(it.workspaceId, cleanHerdrTabId(it.tabId), it.paneId).joinToString(" / ") },
        "Modo gentle" to agent.gentleMode,
        "Id" to agent.agentId,
    )
}

@Composable
fun InfoDialog(
    agent: AgentSummary,
    liveModel: String? = null,
    liveThinking: String? = null,
    onDismiss: () -> Unit,
) {
    val tabMeta = parseHerdrTabMeta(agent.herdr?.tabId)
    val ctxTokens = agent.contextTokens ?: tabMeta.contextTokens
    val ctxWindow = agent.contextWindow ?: tabMeta.contextWindow
    val ctxPercent = agent.contextPercent ?: tabMeta.contextPercent
    val windowNote = if (agent.launcher == "agy" && ctxWindow == 256_000) " · límite compactación" else ""
    val contextSummary =
        when {
            ctxTokens != null && ctxWindow != null && ctxPercent != null ->
                "${formatCompactTokens(ctxTokens)} / ${formatCompactTokens(ctxWindow)} tokens ($ctxPercent%$windowNote)"
            ctxTokens != null && ctxPercent != null ->
                "${formatCompactTokens(ctxTokens)} tokens ($ctxPercent%)"
            ctxPercent != null -> "$ctxPercent%"
            ctxTokens != null -> "${formatCompactTokens(ctxTokens)} tokens"
            else -> null
        }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
        title = { Text("Información del agente") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                infoDialogRows(
                    agent = agent,
                    liveModel = liveModel,
                    liveThinking = liveThinking,
                    contextSummary = contextSummary,
                ).forEach { (k, v) ->
                    if (!v.isNullOrBlank()) Text("$k: $v", style = MaterialTheme.typography.bodySmall)
                }
                if (agent.redacted) TagChip("Contenido oculto por la PC")
            }
        },
    )
}

@Composable
fun TodoBanner(
    todos: List<TodoItem>,
    modifier: Modifier = Modifier,
) {
    val (expanded, setExpanded) = rememberSaveable { mutableStateOf(false) }
    val total = todos.size
    val done = todos.count { it.status == "done" }
    val inProgress = todos.firstOrNull { it.status == "in_progress" }
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val allDone = total > 0 && done >= total
    val accentColor = if (allDone) semantic.success else MaterialTheme.colorScheme.primary

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, accentColor.copy(alpha = if (allDone) 0.45f else 0.38f)),
        tonalElevation = 1.dp,
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable { setExpanded(!expanded) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                CircularProgressIndicator(
                    progress = { if (total > 0) done.toFloat() / total else 0f },
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = accentColor,
                    trackColor = accentColor.copy(alpha = 0.18f),
                )
                Text(
                    text = "Tareas $done/$total",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                )
                inProgress?.let { curr ->
                    Text(
                        text = "· ${curr.title}",
                        style = MaterialTheme.typography.labelMedium,
                        color = accentColor,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } ?: Spacer(Modifier.weight(1f))
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (expanded) "Ocultar tareas" else "Ver lista de tareas",
                    tint = accentColor.copy(alpha = 0.85f),
                    modifier = Modifier.size(18.dp),
                )
            }
            AnimatedVisibility(expanded) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 8.dp),
                ) {
                    todos.forEach { task ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            val semantic = MaterialTheme.colorScheme.rpSemantic
                            when (task.status) {
                                "done" -> Text("✓", color = semantic.success, fontWeight = FontWeight.Bold)
                                "in_progress" -> Text("▶", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                "blocked" -> Text("⏸", color = semantic.warning)
                                "dropped" -> Text("✕", color = MaterialTheme.colorScheme.outline)
                                else -> Text("○", color = MaterialTheme.colorScheme.outline)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = task.title,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (task.status == "in_progress") FontWeight.Bold else FontWeight.Normal,
                                    textDecoration = if (task.status == "dropped") TextDecoration.LineThrough else null,
                                    color =
                                        if (task.status == "dropped") {
                                            MaterialTheme.colorScheme.outline
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                )
                                task.note?.takeIf { it.isNotBlank() }?.let { note ->
                                    Text(
                                        text = note,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontStyle = FontStyle.Italic,
                                        color = MaterialTheme.colorScheme.outline,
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

fun filterChatItems(
    displayItems: List<ChatItem>,
    tools: Map<String, ToolRun> = emptyMap(),
    searchQuery: String = "",
    hideToolCalls: Boolean = false,
): List<ChatItem> {
    val inlineToolCallIds =
        displayItems
            .asSequence()
            .filterIsInstance<AssistantMsg>()
            .flatMap { it.blocks.asSequence() }
            .filterIsInstance<Block.ToolCall>()
            .mapNotNull { it.toolCallId }
            .toSet()
    val deduped =
        if (inlineToolCallIds.isEmpty()) {
            displayItems
        } else {
            displayItems.filterNot { it is SubagentCardItem && it.info.taskId in inlineToolCallIds }
        }
    val afterToolFilter =
        if (!hideToolCalls) {
            deduped
        } else {
            deduped.mapNotNull { item ->
                when (item) {
                    is SubagentCardItem -> null
                    is AssistantMsg -> {
                        val nonToolBlocks = item.blocks.filterNot { it is Block.ToolCall }
                        if (nonToolBlocks.isEmpty() && !item.streaming && item.error == null) {
                            null
                        } else {
                            item.copy(blocks = nonToolBlocks)
                        }
                    }
                    else -> item
                }
            }
        }
    val q = searchQuery.trim()
    if (q.isEmpty()) return afterToolFilter
    return afterToolFilter.filter { item ->
        when (item) {
            is UserMsg -> item.text.contains(q, ignoreCase = true)
            is AssistantMsg -> {
                val blockMatches =
                    item.blocks.any { block ->
                        when (block) {
                            is Block.Text -> block.text.contains(q, ignoreCase = true)
                            is Block.Thinking -> block.text.contains(q, ignoreCase = true)
                            is Block.ToolCall -> {
                                val run = block.toolCallId?.let { tools[it] }
                                block.name?.contains(q, ignoreCase = true) == true ||
                                    run?.result?.contains(q, ignoreCase = true) == true
                            }
                            is Block.Image ->
                                block.filename?.contains(q, ignoreCase = true) == true
                        }
                    }
                blockMatches || item.error?.contains(q, ignoreCase = true) == true
            }
            is PromptCard ->
                item.prompt.title.contains(q, ignoreCase = true) ||
                    item.prompt.message?.contains(q, ignoreCase = true) == true
            is SystemNote ->
                item.text.contains(q, ignoreCase = true) ||
                    item.detail?.contains(q, ignoreCase = true) == true
            is SubagentCardItem ->
                item.info.agent.contains(q, ignoreCase = true) ||
                    item.info.taskId.contains(q, ignoreCase = true)
        }
    }
}

internal fun shouldAutoPinOnLocalOrAck(
    lastItemKey: String?,
    settledLastKey: String?,
): Boolean =
    lastItemKey != settledLastKey &&
        (lastItemKey?.startsWith("local:") == true || lastItemKey?.startsWith("ack:") == true)

private fun isBottomScrolledUp(
    index: Int,
    offset: Int,
    working: Boolean,
): Boolean {
    val maxBottomIndex = if (working) 1 else 0
    return index > maxBottomIndex || (index == maxBottomIndex && offset > 48)
}

private class ScrollAnchorTracker(
    initialSize: Int,
    initialLastKey: String?,
    initialStreamingLength: Int,
    initialIsWorking: Boolean,
) {
    var settledSize = initialSize
    var settledLastKey = initialLastKey
    var settledStreamingLength = initialStreamingLength
    var settledIsWorking = initialIsWorking
    var autoScrolling by mutableStateOf(false)
    var pendingForce = false
    var pendingAnimate = false
    var activeScrollGeneration = 0
    val scrollSignals = Channel<Unit>(Channel.CONFLATED)

    fun scheduleScroll(
        animate: Boolean,
        force: Boolean,
    ) {
        activeScrollGeneration++
        pendingForce = pendingForce || force
        pendingAnimate = pendingAnimate || animate
        autoScrolling = true
        scrollSignals.trySend(Unit)
    }
}

internal const val EARLIER_HISTORY_SETTLE_DEBOUNCE_MS = 150L

internal data class OlderScrollSnapshot(
    val nearTop: Boolean,
    val isScrollInProgress: Boolean,
    val totalItems: Int,
    val isLoading: Boolean,
)

internal fun isNearOlderHistoryBoundary(
    lastVisibleIndex: Int,
    totalItems: Int,
): Boolean = totalItems > 0 && lastVisibleIndex >= totalItems - 3

internal fun shouldTriggerOlderHistoryAfterSettle(
    nearTop: Boolean,
    isScrollInProgress: Boolean,
    isLoading: Boolean,
    totalItems: Int,
    lastLoadedItemCount: Int,
): Boolean = nearTop && !isScrollInProgress && !isLoading && totalItems > 0 && lastLoadedItemCount != totalItems

@Composable
fun MessageList(
    displayItems: List<ChatItem>,
    tools: Map<String, ToolRun> = emptyMap(),
    sending: Boolean = false,
    isWorking: Boolean = false,
    syncingHistory: Boolean = false,
    refreshing: Boolean = false,
    conn: ConnState = ConnState.Connected,
    chatFontScale: Float = 1.0f,
    chatMessageSpacing: String = "normal",
    unreadCount: Int = 0,
    busyPromptId: String? = null,
    searchQuery: String = "",
    activeSearchMatchIndex: Int = 0,
    onSearchMatchCountChanged: ((Int) -> Unit)? = null,
    hideToolCalls: Boolean = false,
    onAnswerPrompt: (Prompt, Answer) -> Unit = { _, _ -> },
    onRetryUserMessage: (UserMsg) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    modifier: Modifier = Modifier,
    streaming: AssistantMsg? = null,
    resolveAttachmentThumbnail: (String) -> ImageBitmap? = { null },
    onOpenAttachmentImage: ((AttachmentRef) -> Unit)? = null,
    onRequestBlobThumbnail: (blobId: String, sha256: String?) -> Unit = { _, _ -> },
    hasMoreOlder: Boolean = false,
    hasEarlierHistory: Boolean = false,
    loadingOlder: Boolean = false,
    onLoadOlder: () -> Unit = {},
    showThinkingByDefault: Boolean = false,
) {
    val trimmedQuery = searchQuery.trim()
    val searchToolsKey = if (trimmedQuery.isNotEmpty()) tools else null
    val baseCommittedItems =
        remember(displayItems, hideToolCalls) {
            filterChatItems(displayItems, emptyMap(), "", hideToolCalls)
        }
    val baseStreaming =
        remember(streaming, hideToolCalls) {
            streaming?.let { streamItem ->
                filterChatItems(listOf(streamItem), emptyMap(), "", hideToolCalls).firstOrNull() as? AssistantMsg
            }
        }
    val matchingKeys =
        remember(baseCommittedItems, baseStreaming, searchToolsKey, trimmedQuery, hideToolCalls) {
            if (trimmedQuery.isEmpty()) {
                emptySet()
            } else {
                buildSet {
                    filterChatItems(baseCommittedItems, tools, trimmedQuery, hideToolCalls).forEach { add(it.key) }
                    if (baseStreaming != null &&
                        filterChatItems(listOf(baseStreaming), tools, trimmedQuery, hideToolCalls).isNotEmpty()
                    ) {
                        add(baseStreaming.key)
                    }
                }
            }
        }
    val hasNoSearchMatches = trimmedQuery.isNotEmpty() && matchingKeys.isEmpty()
    val committedItems = if (hasNoSearchMatches) emptyList() else baseCommittedItems
    val filteredStreaming = if (hasNoSearchMatches) null else baseStreaming
    val streamingToolCallIds =
        remember(filteredStreaming) {
            filteredStreaming
                ?.blocks
                ?.asSequence()
                ?.filterIsInstance<Block.ToolCall>()
                ?.mapNotNull { it.toolCallId }
                ?.toSet()
                .orEmpty()
        }
    val items =
        remember(committedItems, streamingToolCallIds) {
            if (streamingToolCallIds.isEmpty() ||
                committedItems.none { it is SubagentCardItem && it.info.taskId in streamingToolCallIds }
            ) {
                committedItems
            } else {
                committedItems.filterNot { it is SubagentCardItem && it.info.taskId in streamingToolCallIds }
            }
        }
    val totalFilteredCount = items.size + if (filteredStreaming != null) 1 else 0
    val hasRawItems = displayItems.isNotEmpty() || streaming != null

    if (totalFilteredCount == 0) {
        Column(
            modifier =
                modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (syncingHistory || refreshing || conn is ConnState.Connecting) {
                if (LocalReducedMotion.current) {
                    CircularProgressIndicator(
                        progress = { 0.75f },
                        modifier = Modifier.size(32.dp),
                        strokeWidth = 3.dp,
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(32.dp),
                        strokeWidth = 3.dp,
                    )
                }
                Text("Sincronizando historial…", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Descargando los mensajes recientes de la sesión.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else if (conn is ConnState.Disconnected && !hasRawItems) {
                Text("Sin conexión con el relay", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Esperando reconexión para cargar el historial de la sesión.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else if (hasRawItems && (searchQuery.isNotBlank() || hideToolCalls)) {
                Text("Sin coincidencias", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (searchQuery.isNotBlank()) {
                        "No se encontraron mensajes con \"${searchQuery.trim()}\"."
                    } else {
                        "Todos los elementos actuales son llamadas a herramientas."
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Text("Sin mensajes todavía", style = MaterialTheme.typography.titleMedium)
                Text("Escribe abajo para hablar con este agente.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }

    val reversedItems = remember(items) { items.asReversed() }
    val matchedItemKeys =
        remember(trimmedQuery, matchingKeys, filteredStreaming, reversedItems) {
            if (trimmedQuery.isEmpty() || matchingKeys.isEmpty()) {
                emptyList()
            } else {
                buildList {
                    if (filteredStreaming != null && filteredStreaming.key in matchingKeys) {
                        add(filteredStreaming.key)
                    }
                    reversedItems.forEach { item ->
                        if (item.key in matchingKeys) add(item.key)
                    }
                }
            }
        }
    LaunchedEffect(matchedItemKeys.size) {
        onSearchMatchCountChanged?.invoke(matchedItemKeys.size)
    }
    val activeMatchKey =
        if (matchedItemKeys.isEmpty()) {
            null
        } else {
            matchedItemKeys[activeSearchMatchIndex.coerceIn(0, matchedItemKeys.lastIndex)]
        }
    LaunchedEffect(activeMatchKey, trimmedQuery) {
        if (activeMatchKey == null || trimmedQuery.isEmpty()) return@LaunchedEffect
        val workingOffset = if (isWorking) 1 else 0
        val targetIndex =
            if (filteredStreaming != null && activeMatchKey == filteredStreaming.key) {
                workingOffset
            } else {
                val idx = reversedItems.indexOfFirst { it.key == activeMatchKey }
                if (idx >= 0) {
                    workingOffset + (if (filteredStreaming != null) 1 else 0) + idx
                } else {
                    -1
                }
            }
        if (targetIndex >= 0) {
            try {
                listState.animateScrollToItem(targetIndex)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Ignore transient scroll layout race
            }
        }
    }
    val currentIsWorking by rememberUpdatedState(isWorking)
    val currentToolsState = rememberUpdatedState(tools)
    val toolLookup: (String) -> ToolRun? = remember(currentToolsState) { { id -> currentToolsState.value[id] } }

    val isScrolledUp by remember {
        derivedStateOf {
            isBottomScrolledUp(
                index = listState.firstVisibleItemIndex,
                offset = listState.firstVisibleItemScrollOffset,
                working = currentIsWorking,
            )
        }
    }

    val lastItem: ChatItem? = filteredStreaming ?: items.lastOrNull()
    val lastItemKey = lastItem?.key
    val streamingTextLength = (lastItem as? AssistantMsg)?.plainTextLength ?: 0

    var pinnedToBottom by remember(listState) {
        val initiallyScrolledUp =
            Snapshot.withoutReadObservation {
                isBottomScrolledUp(
                    index = listState.firstVisibleItemIndex,
                    offset = listState.firstVisibleItemScrollOffset,
                    working = isWorking,
                )
            }
        mutableStateOf(!initiallyScrolledUp)
    }
    val itemsCountWhenScrolledUp = remember(listState) { mutableIntStateOf(totalFilteredCount) }
    val tracker =
        remember(listState) {
            ScrollAnchorTracker(
                initialSize = totalFilteredCount,
                initialLastKey = lastItemKey,
                initialStreamingLength = streamingTextLength,
                initialIsWorking = isWorking,
            )
        }

    val contentChanged =
        totalFilteredCount != tracker.settledSize ||
            lastItemKey != tracker.settledLastKey ||
            streamingTextLength != tracker.settledStreamingLength ||
            isWorking != tracker.settledIsWorking

    SideEffect {
        if (contentChanged) {
            // Read pre-layout scroll position outside composition snapshot observation before
            // LazyColumn measures newly prepended items or a toggled working indicator.
            val preLayoutScrolledUp =
                isBottomScrolledUp(
                    index = listState.firstVisibleItemIndex,
                    offset = listState.firstVisibleItemScrollOffset,
                    working = tracker.settledIsWorking,
                )
            val userScrolling = !tracker.autoScrolling && listState.isScrollInProgress
            if (!tracker.autoScrolling && !userScrolling) {
                pinnedToBottom = !preLayoutScrolledUp
            }
            val isNewLocalOrAck = shouldAutoPinOnLocalOrAck(lastItemKey, tracker.settledLastKey)
            if (isNewLocalOrAck) {
                pinnedToBottom = true
            }
            if (pinnedToBottom && !userScrolling) {
                itemsCountWhenScrolledUp.intValue = totalFilteredCount
                val isNewItem = totalFilteredCount != tracker.settledSize || isNewLocalOrAck
                val workingChanged = isWorking != tracker.settledIsWorking
                tracker.scheduleScroll(
                    animate = isNewItem || workingChanged,
                    force = false,
                )
            } else if (!pinnedToBottom && lastItemKey == tracker.settledLastKey && totalFilteredCount > tracker.settledSize) {
                // Older history page prepended at the top of the conversation: do not count as unread below.
                itemsCountWhenScrolledUp.intValue += (totalFilteredCount - tracker.settledSize)
            }
            tracker.settledSize = totalFilteredCount
            tracker.settledLastKey = lastItemKey
            tracker.settledStreamingLength = streamingTextLength
            tracker.settledIsWorking = isWorking
        }
    }

    LaunchedEffect(listState, tracker) {
        snapshotFlow {
            Triple(isScrolledUp, listState.isScrollInProgress, tracker.autoScrolling)
        }.collect { (scrolledUp, scrolling, isAutoScrolling) ->
            if (isAutoScrolling) return@collect
            if (scrolledUp) {
                pinnedToBottom = false
            } else {
                pinnedToBottom = true
                if (!scrolling) {
                    itemsCountWhenScrolledUp.intValue = tracker.settledSize
                }
            }
        }
    }

    val currentOnLoadOlder by rememberUpdatedState(onLoadOlder)
    val currentLoadingOlder = rememberUpdatedState(loadingOlder)
    val canLoadOlder = hasMoreOlder || hasEarlierHistory
    var autoLoadedForItemCount by remember(listState) { mutableIntStateOf(-1) }
    LaunchedEffect(listState, canLoadOlder) {
        if (!canLoadOlder) {
            autoLoadedForItemCount = -1
            return@LaunchedEffect
        }
        snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val total = info.totalItemsCount
            OlderScrollSnapshot(
                nearTop = isNearOlderHistoryBoundary(lastVisible, total),
                isScrollInProgress = listState.isScrollInProgress,
                totalItems = total,
                isLoading = currentLoadingOlder.value,
            )
        }.distinctUntilChanged()
            .collectLatest { snap ->
                if (!snap.nearTop) {
                    autoLoadedForItemCount = -1
                    return@collectLatest
                }
                if (!shouldTriggerOlderHistoryAfterSettle(
                        nearTop = snap.nearTop,
                        isScrollInProgress = snap.isScrollInProgress,
                        isLoading = snap.isLoading,
                        totalItems = snap.totalItems,
                        lastLoadedItemCount = autoLoadedForItemCount,
                    )
                ) {
                    return@collectLatest
                }
                // Wait 150ms after scroll momentum settles so prepending pre-compaction turns never jumps scroll position.
                delay(EARLIER_HISTORY_SETTLE_DEBOUNCE_MS)
                val settledInfo = listState.layoutInfo
                val settledLastVisible = settledInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                val settledTotal = settledInfo.totalItemsCount
                if (
                    shouldTriggerOlderHistoryAfterSettle(
                        nearTop = isNearOlderHistoryBoundary(settledLastVisible, settledTotal),
                        isScrollInProgress = listState.isScrollInProgress,
                        isLoading = currentLoadingOlder.value,
                        totalItems = settledTotal,
                        lastLoadedItemCount = autoLoadedForItemCount,
                    )
                ) {
                    autoLoadedForItemCount = settledTotal
                    currentOnLoadOlder()
                }
            }
    }

    LaunchedEffect(tracker) {
        for (signal in tracker.scrollSignals) {
            val force = tracker.pendingForce
            val animate = tracker.pendingAnimate
            val generation = tracker.activeScrollGeneration
            tracker.pendingForce = false
            tracker.pendingAnimate = false

            if (!force && listState.isScrollInProgress) {
                if (tracker.activeScrollGeneration == generation) {
                    tracker.autoScrolling = false
                }
                continue
            }
            tracker.autoScrolling = true
            try {
                if (animate) {
                    listState.animateScrollToItem(0)
                } else if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
                    listState.scrollToItem(0)
                }
            } catch (_: CancellationException) {
                // Distinguish Compose user-drag interruption (MutationInterruptedException) from scope teardown.
                coroutineContext.ensureActive()
            } finally {
                if (tracker.activeScrollGeneration == generation) {
                    tracker.autoScrolling = false
                }
            }
        }
    }

    val unreadNewItems =
        if (!pinnedToBottom) {
            if (unreadCount > 0) {
                unreadCount
            } else {
                (totalFilteredCount - itemsCountWhenScrolledUp.intValue).coerceAtLeast(0)
            }
        } else {
            0
        }

    val baseDensity = LocalDensity.current
    val scaledDensity =
        remember(baseDensity, chatFontScale) {
            Density(
                density = baseDensity.density,
                fontScale = baseDensity.fontScale * chatFontScale,
            )
        }

    val itemSpacing =
        when (chatMessageSpacing) {
            "compact" -> 2.dp
            "spacious" -> 10.dp
            else -> 4.dp
        }
    val verticalListPadding =
        when (chatMessageSpacing) {
            "compact" -> 3.dp
            "spacious" -> 10.dp
            else -> 6.dp
        }

    Box(modifier = modifier.fillMaxWidth()) {
        CompositionLocalProvider(LocalDensity provides scaledDensity) {
            SelectionContainer {
                LazyColumn(
                    state = listState,
                    reverseLayout = true,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding =
                        PaddingValues(
                            start = 12.dp,
                            end = 12.dp,
                            top = verticalListPadding,
                            bottom = verticalListPadding + 6.dp,
                        ),
                    verticalArrangement = Arrangement.spacedBy(itemSpacing, Alignment.Bottom),
                ) {
                    if (isWorking) {
                        item(key = "working-indicator", contentType = "WorkingIndicator") {
                            val indHPad =
                                when (chatMessageSpacing) {
                                    "compact" -> 8.dp
                                    "spacious" -> 14.dp
                                    else -> 10.dp
                                }
                            val indVPad =
                                when (chatMessageSpacing) {
                                    "compact" -> 4.dp
                                    "spacious" -> 9.dp
                                    else -> 6.dp
                                }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                val surfaces = MaterialTheme.colorScheme.rpSurfaces
                                val monoFont = LocalRpMonoFontFamily.current
                                val primaryAccent = MaterialTheme.colorScheme.primary
                                Surface(
                                    color = surfaces.activeCard,
                                    shape = RpShapes.pill,
                                    border =
                                        BorderStroke(
                                            width = 1.dp,
                                            brush =
                                                Brush.verticalGradient(
                                                    listOf(
                                                        primaryAccent.copy(alpha = 0.42f),
                                                        surfaces.hairline,
                                                    ),
                                                ),
                                        ),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = indHPad + 2.dp, vertical = indVPad + 1.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        val reducedMotion = LocalReducedMotion.current
                                        DarkPrecisionWorkingPulse(
                                            color = primaryAccent,
                                            reducedMotion = reducedMotion,
                                        )
                                        val runningTool = currentToolsState.value.values.lastOrNull { it.status == ToolStatus.RUNNING }
                                        val statusText =
                                            when {
                                                sending -> "Enviando mensaje…"
                                                runningTool != null -> "Ejecutando: ${toolDisplayTitle(runningTool.name)}…"
                                                else -> "Pensando…"
                                            }
                                        Text(
                                            text = statusText,
                                            style =
                                                MaterialTheme.typography.labelMedium.copy(
                                                    fontFamily = monoFont,
                                                ),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (filteredStreaming != null) {
                        item(key = filteredStreaming.key, contentType = "AssistantMsg") {
                            val highlight =
                                SearchHighlightState(
                                    query = trimmedQuery,
                                    isActiveItem = filteredStreaming.key == activeMatchKey,
                                )
                            CompositionLocalProvider(LocalSearchHighlight provides highlight) {
                                Box {
                                    ChatItemView(
                                        item = filteredStreaming,
                                        toolLookup = toolLookup,
                                        busyPromptId = busyPromptId,
                                        onAnswerPrompt = onAnswerPrompt,
                                        spacingMode = chatMessageSpacing,
                                        onRetryUserMessage = onRetryUserMessage,
                                        resolveAttachmentThumbnail = resolveAttachmentThumbnail,
                                        onOpenAttachmentImage = onOpenAttachmentImage,
                                        onRequestBlobThumbnail = onRequestBlobThumbnail,
                                        showThinkingByDefault = showThinkingByDefault,
                                    )
                                }
                            }
                        }
                    }
                    items(
                        reversedItems,
                        key = { it.key },
                        contentType = { it::class.simpleName },
                    ) { item ->
                        val reducedMotion = LocalReducedMotion.current
                        val isStreamingItem = item is AssistantMsg && item.streaming
                        val itemModifier =
                            if (reducedMotion || isStreamingItem) {
                                Modifier
                            } else {
                                Modifier.animateItem(
                                    fadeInSpec = null,
                                    fadeOutSpec = null,
                                )
                            }
                        val highlight =
                            SearchHighlightState(
                                query = trimmedQuery,
                                isActiveItem = item.key == activeMatchKey,
                            )
                        CompositionLocalProvider(LocalSearchHighlight provides highlight) {
                            Box(modifier = itemModifier) {
                                ChatItemView(
                                    item = item,
                                    toolLookup = toolLookup,
                                    busyPromptId = busyPromptId,
                                    onAnswerPrompt = onAnswerPrompt,
                                    spacingMode = chatMessageSpacing,
                                    onRetryUserMessage = onRetryUserMessage,
                                    resolveAttachmentThumbnail = resolveAttachmentThumbnail,
                                    onOpenAttachmentImage = onOpenAttachmentImage,
                                    onRequestBlobThumbnail = onRequestBlobThumbnail,
                                    showThinkingByDefault = showThinkingByDefault,
                                )
                            }
                        }
                    }
                    if (canLoadOlder || loadingOlder) {
                        item(key = "older-history-loader", contentType = "OlderHistoryLoader") {
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (loadingOlder) {
                                    Surface(
                                        shape = RpShapes.pill,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            val reducedMotion = LocalReducedMotion.current
                                            if (reducedMotion) {
                                                CircularProgressIndicator(
                                                    progress = { 0.75f },
                                                    modifier = Modifier.size(14.dp),
                                                    strokeWidth = 1.8.dp,
                                                    color = MaterialTheme.colorScheme.primary,
                                                )
                                            } else {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(14.dp),
                                                    strokeWidth = 1.8.dp,
                                                    color = MaterialTheme.colorScheme.primary,
                                                )
                                            }
                                            Text(
                                                text = "Cargando mensajes antiguos…",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                } else {
                                    Surface(
                                        onClick = { currentOnLoadOlder() },
                                        shape = RpShapes.pill,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.75f),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                    ) {
                                        Text(
                                            text =
                                                if (!hasMoreOlder && hasEarlierHistory) {
                                                    "Cargar historial anterior"
                                                } else {
                                                    "Cargar mensajes antiguos"
                                                },
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val reducedMotion = LocalReducedMotion.current
        val enterTransition =
            if (reducedMotion) {
                EnterTransition.None
            } else {
                fadeIn() + slideInVertically { it / 2 }
            }
        val exitTransition =
            if (reducedMotion) {
                ExitTransition.None
            } else {
                fadeOut() + slideOutVertically { it / 2 }
            }

        if (isScrolledUp) {
            val fadeBg = MaterialTheme.colorScheme.background
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(18.dp)
                        .background(
                            androidx.compose.ui.graphics.Brush
                                .verticalGradient(
                                    listOf(
                                        androidx.compose.ui.graphics.Color.Transparent,
                                        fadeBg,
                                    ),
                                ),
                        ),
            )
        }

        AnimatedVisibility(
            visible = !pinnedToBottom && isScrolledUp,
            enter = enterTransition,
            exit = exitTransition,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp),
        ) {
            Surface(
                onClick = {
                    pinnedToBottom = true
                    itemsCountWhenScrolledUp.intValue = tracker.settledSize
                    tracker.scheduleScroll(animate = true, force = true)
                },
                shape = RpShapes.pill,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shadowElevation = 6.dp,
                tonalElevation = 3.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        Icons.Filled.ArrowDownward,
                        contentDescription = "Ir al más reciente",
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (unreadNewItems > 0) "Más recientes ($unreadNewItems)" else "Más recientes",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun DarkPrecisionWorkingPulse(
    color: Color,
    reducedMotion: Boolean,
) {
    val phaseState: State<Float> =
        if (reducedMotion) {
            rememberUpdatedState(1.2f)
        } else {
            val transition = rememberInfiniteTransition(label = "chatWorkingPulse")
            transition.animateFloat(
                initialValue = 0f,
                targetValue = (2.0 * PI).toFloat(),
                animationSpec =
                    infiniteRepeatable(
                        animation = tween(durationMillis = 1050, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart,
                    ),
                label = "chatWorkingPhase",
            )
        }
    Canvas(modifier = Modifier.width(12.5.dp).height(14.dp)) {
        val phase = phaseState.value
        val barWidthPx = 2.5.dp.toPx()
        val spacingPx = 2.5.dp.toPx()
        val minBarPx = 5.dp.toPx()
        val extraBarPx = 9.dp.toPx()
        val corner = CornerRadius(barWidthPx / 2f, barWidthPx / 2f)
        for (i in 0 until 3) {
            val wave = (sin(phase - i * 1.1f) + 1f) * 0.5f
            val barHeightPx = minBarPx + wave * extraBarPx
            val left = i * (barWidthPx + spacingPx)
            val top = (size.height - barHeightPx) * 0.5f
            drawRoundRect(
                color = color.copy(alpha = 0.42f + wave * 0.56f),
                topLeft = Offset(left, top),
                size = Size(barWidthPx, barHeightPx),
                cornerRadius = corner,
            )
        }
    }
}
