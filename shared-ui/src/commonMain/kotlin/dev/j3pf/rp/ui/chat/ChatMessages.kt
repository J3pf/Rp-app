package dev.j3pf.rp.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.j3pf.rp.chat.AssistantMsg
import dev.j3pf.rp.chat.Block
import dev.j3pf.rp.chat.ChatItem
import dev.j3pf.rp.chat.DiffKind
import dev.j3pf.rp.chat.DiffLine
import dev.j3pf.rp.chat.NoteKind
import dev.j3pf.rp.chat.PromptCard
import dev.j3pf.rp.chat.SubagentCardItem
import dev.j3pf.rp.chat.SystemNote
import dev.j3pf.rp.chat.ToolRun
import dev.j3pf.rp.chat.ToolStatus
import dev.j3pf.rp.chat.UserMsg
import dev.j3pf.rp.chat.editDiff
import dev.j3pf.rp.chat.prettyArgs
import dev.j3pf.rp.chat.simpleDiff
import dev.j3pf.rp.chat.summary
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.AttachmentRef
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.SubagentInfo
import dev.j3pf.rp.ui.components.RpMarkdown
import dev.j3pf.rp.ui.components.RpModalBottomSheet
import dev.j3pf.rp.ui.components.SurfaceCard
import dev.j3pf.rp.ui.components.horizontalEdgeFade
import dev.j3pf.rp.ui.promptsheet.PromptContent
import dev.j3pf.rp.ui.theme.LocalReducedMotion
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import dev.j3pf.rp.ui.util.LocalSearchHighlight
import dev.j3pf.rp.ui.util.formatMessageTimestamp
import dev.j3pf.rp.ui.util.highlightSearchQuery
import dev.j3pf.rp.ui.util.humanSize
import kotlinx.coroutines.delay

@Composable
fun ChatItemView(
    item: ChatItem,
    tools: Map<String, ToolRun>,
    busyPromptId: String?,
    onAnswerPrompt: (Prompt, Answer) -> Unit,
    spacingMode: String = "normal",
    onRetryUserMessage: ((UserMsg) -> Unit)? = null,
    showThinkingByDefault: Boolean = false,
) {
    ChatItemView(
        item = item,
        toolLookup = { id -> tools[id] },
        busyPromptId = busyPromptId,
        onAnswerPrompt = onAnswerPrompt,
        spacingMode = spacingMode,
        onRetryUserMessage = onRetryUserMessage,
        showThinkingByDefault = showThinkingByDefault,
    )
}

@Composable
fun ChatItemView(
    item: ChatItem,
    toolLookup: (String) -> ToolRun?,
    busyPromptId: String?,
    onAnswerPrompt: (Prompt, Answer) -> Unit,
    spacingMode: String = "normal",
    onRetryUserMessage: ((UserMsg) -> Unit)? = null,
    resolveAttachmentThumbnail: (String) -> ImageBitmap? = { null },
    onOpenAttachmentImage: ((AttachmentRef) -> Unit)? = null,
    onRequestBlobThumbnail: (blobId: String, sha256: String?) -> Unit = { _, _ -> },
    showThinkingByDefault: Boolean = false,
) {
    when (item) {
        is UserMsg ->
            UserBubble(
                m = item,
                spacingMode = spacingMode,
                onRetry = onRetryUserMessage,
                resolveAttachmentThumbnail = resolveAttachmentThumbnail,
                onOpenAttachmentImage = onOpenAttachmentImage,
                onRequestBlobThumbnail = onRequestBlobThumbnail,
            )
        is AssistantMsg ->
            AssistantBubble(
                m = item,
                toolLookup = toolLookup,
                spacingMode = spacingMode,
                resolveAttachmentThumbnail = resolveAttachmentThumbnail,
                onOpenAttachmentImage = onOpenAttachmentImage,
                onRequestBlobThumbnail = onRequestBlobThumbnail,
                showThinkingByDefault = showThinkingByDefault,
            )
        is PromptCard -> PromptCardView(item, busyPromptId == item.prompt.promptId, onAnswerPrompt)
        is SystemNote -> SystemNoteView(item, spacingMode)
        is SubagentCardItem -> SubagentCard(item.info, spacingMode = spacingMode)
    }
}

@Composable
private fun UserBubble(
    m: UserMsg,
    spacingMode: String = "normal",
    onRetry: ((UserMsg) -> Unit)? = null,
    resolveAttachmentThumbnail: (String) -> ImageBitmap? = { null },
    onOpenAttachmentImage: ((AttachmentRef) -> Unit)? = null,
    onRequestBlobThumbnail: (blobId: String, sha256: String?) -> Unit = { _, _ -> },
) {
    val hPad =
        when (spacingMode) {
            "compact" -> 8.dp
            "spacious" -> 14.dp
            else -> 10.dp
        }
    val vPad =
        when (spacingMode) {
            "compact" -> 4.dp
            "spacious" -> 9.dp
            else -> 6.dp
        }
    val textLineHeight =
        when (spacingMode) {
            "compact" -> 17.sp
            "spacious" -> 21.sp
            else -> 19.sp
        }
    val isFailed = m.failed
    val containerColor =
        if (isFailed) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.primaryContainer
        }
    val contentColor =
        if (isFailed) {
            MaterialTheme.colorScheme.onErrorContainer
        } else {
            MaterialTheme.colorScheme.onPrimaryContainer
        }
    val borderColor =
        if (isFailed) {
            MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
        } else {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
        }

    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 40.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Surface(
            color = containerColor,
            contentColor = contentColor,
            shape = RpShapes.bubbleUser,
            border = BorderStroke(1.dp, borderColor),
        ) {
            Column(
                Modifier.padding(horizontal = hPad, vertical = vPad),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val isOptimistic = m.key.startsWith("local:")
                if (isFailed) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = "Error al enviar",
                            modifier = Modifier.size(12.dp),
                            tint = MaterialTheme.colorScheme.error,
                        )
                        Text(
                            "Error al enviar",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        if (onRetry != null) {
                            Text(
                                "Reintentar",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.error,
                                modifier =
                                    Modifier
                                        .clickable { onRetry(m) }
                                        .padding(start = 4.dp),
                            )
                        }
                    }
                } else if (isOptimistic) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val reducedMotion = LocalReducedMotion.current
                        if (reducedMotion) {
                            CircularProgressIndicator(
                                progress = { 0.75f },
                                modifier = Modifier.size(10.dp),
                                strokeWidth = 1.5.dp,
                                color = contentColor.copy(alpha = 0.7f),
                            )
                        } else {
                            CircularProgressIndicator(
                                modifier = Modifier.size(10.dp),
                                strokeWidth = 1.5.dp,
                                color = contentColor.copy(alpha = 0.7f),
                            )
                        }
                        Text(
                            "enviando…",
                            style = MaterialTheme.typography.labelSmall,
                            color = contentColor.copy(alpha = 0.7f),
                        )
                    }
                } else if (m.fromMobile) {
                    Text(
                        "móvil",
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor.copy(alpha = 0.7f),
                    )
                }
                if (m.text.isNotBlank()) {
                    val searchHighlight = LocalSearchHighlight.current
                    val renderedText =
                        remember(m.text, searchHighlight) {
                            highlightSearchQuery(m.text, searchHighlight.query, searchHighlight.isActiveItem)
                        }
                    Text(
                        text = renderedText,
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = textLineHeight),
                    )
                }
                val imageRefs = m.attachments.filter { it.mime.startsWith("image/", ignoreCase = true) }
                val fileRefs = m.attachments.filterNot { it.mime.startsWith("image/", ignoreCase = true) }
                if (imageRefs.isNotEmpty()) {
                    val thumbSize = if (imageRefs.size == 1) 136.dp else 88.dp
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        imageRefs.forEach { ref ->
                            LaunchedEffect(ref.blobId) {
                                onRequestBlobThumbnail(ref.blobId, ref.sha256)
                            }
                            val thumb = resolveAttachmentThumbnail(ref.blobId)
                            val clickMod =
                                if (onOpenAttachmentImage != null) {
                                    Modifier.clickable { onOpenAttachmentImage(ref) }
                                } else {
                                    Modifier
                                }
                            Box(
                                modifier =
                                    Modifier
                                        .size(thumbSize)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(contentColor.copy(alpha = 0.08f))
                                        .then(clickMod),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (thumb != null) {
                                    Image(
                                        bitmap = thumb,
                                        contentDescription = ref.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.size(thumbSize),
                                    )
                                } else {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.padding(6.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Image,
                                            contentDescription = ref.name,
                                            tint = contentColor.copy(alpha = 0.65f),
                                            modifier = Modifier.size(22.dp),
                                        )
                                        Text(
                                            text = ref.name,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = contentColor.copy(alpha = 0.75f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else if (m.imageCount > 0) {
                    Text("${m.imageCount} imagen(es) adjunta(s)", style = MaterialTheme.typography.labelSmall)
                }
                if (fileRefs.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        fileRefs.forEach { ref ->
                            UserFileAttachmentChip(
                                ref = ref,
                                contentColor = contentColor,
                            )
                        }
                    }
                }
            }
        }
        val formattedAt = remember(m.at) { formatMessageTimestamp(m.at) }
        if (formattedAt.isNotEmpty()) {
            Text(
                text = formattedAt,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(end = 4.dp),
            )
        }
    }
}

@Composable
private fun UserFileAttachmentChip(
    ref: AttachmentRef,
    contentColor: Color,
) {
    val ext =
        ref.name
            .substringAfterLast('.', missingDelimiterValue = "")
            .takeIf { it.length in 1..6 && it.all(Char::isLetterOrDigit) }
            ?.uppercase()
            ?: ref.mime
                .substringAfter('/', missingDelimiterValue = "")
                .takeIf { it.isNotBlank() && it != "octet-stream" }
                ?.uppercase()
    val meta =
        listOfNotNull(
            ext,
            ref.size.takeIf { it > 0L }?.let { humanSize(it) },
        ).joinToString(" · ")
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = contentColor.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, contentColor.copy(alpha = 0.22f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Description,
                contentDescription = ref.name,
                tint = contentColor.copy(alpha = 0.85f),
                modifier = Modifier.size(16.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = ref.name.ifBlank { "Archivo adjunto" },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AssistantBubble(
    m: AssistantMsg,
    toolLookup: (String) -> ToolRun?,
    spacingMode: String = "normal",
    resolveAttachmentThumbnail: (String) -> ImageBitmap? = { null },
    onOpenAttachmentImage: ((AttachmentRef) -> Unit)? = null,
    onRequestBlobThumbnail: (blobId: String, sha256: String?) -> Unit = { _, _ -> },
    showThinkingByDefault: Boolean = false,
) {
    val blockSpacing =
        when (spacingMode) {
            "compact" -> 4.dp
            "spacious" -> 10.dp
            else -> 6.dp
        }
    val vPad =
        when (spacingMode) {
            "compact" -> 2.dp
            "spacious" -> 6.dp
            else -> 4.dp
        }
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    var copied by remember(m.key) { mutableStateOf(false) }
    var showSelectDialog by remember(m.key) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }
    val combinedText =
        remember(m.streaming, m.blocks) {
            if (m.streaming) {
                ""
            } else {
                m.blocks
                    .filterIsInstance<Block.Text>()
                    .map { it.text.trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString("\n\n")
            }
        }

    if (showSelectDialog) {
        RpModalBottomSheet(
            onDismissRequest = { showSelectDialog = false },
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding(),
            ) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Seleccionar texto",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = surfaces.elevatedDeck,
                            border = BorderStroke(1.dp, surfaces.hairline),
                            modifier =
                                Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        clipboard.setText(AnnotatedString(combinedText))
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        copied = true
                                        showSelectDialog = false
                                    },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(13.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "Copiar todo",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                        IconButton(
                            onClick = { showSelectDialog = false },
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Cerrar",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                HorizontalDivider(color = surfaces.hairline)
                SelectionContainer {
                    Text(
                        text = combinedText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 460.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                    )
                }
            }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(blockSpacing)) {
        var idx = 0
        while (idx < m.blocks.size) {
            val b = m.blocks[idx]
            when (b) {
                is Block.Text -> {
                    if (b.text.isNotBlank()) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = vPad)) {
                            RpMarkdown(b.text, spacingMode = spacingMode, isStreaming = m.streaming)
                        }
                    }
                    idx++
                }

                is Block.Thinking -> {
                    if (b.text.isNotBlank()) {
                        ThinkingBlock(
                            text = b.text,
                            key = "${m.key}-$idx",
                            spacingMode = spacingMode,
                            isStreaming = m.streaming,
                            showThinkingByDefault = showThinkingByDefault,
                        )
                    }
                    idx++
                }

                is Block.ToolCall -> {
                    ToolCallSlot(
                        block = b,
                        fallbackId = "${m.key}-$idx",
                        streaming = m.streaming,
                        toolLookup = toolLookup,
                        spacingMode = spacingMode,
                        resolveAttachmentThumbnail = resolveAttachmentThumbnail,
                        onOpenAttachmentImage = onOpenAttachmentImage,
                        onRequestBlobThumbnail = onRequestBlobThumbnail,
                    )
                    idx++
                }

                is Block.Image -> {
                    val runStart = idx
                    while (idx < m.blocks.size && m.blocks[idx] is Block.Image) idx++
                    val imageGroup = m.blocks.subList(runStart, idx).filterIsInstance<Block.Image>()
                    InlineImageGallery(
                        images = imageGroup,
                        resolveAttachmentThumbnail = resolveAttachmentThumbnail,
                        onOpenAttachmentImage = onOpenAttachmentImage,
                        onRequestBlobThumbnail = onRequestBlobThumbnail,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = vPad),
                    )
                }
            }
        }
        if (!m.streaming && combinedText.isNotEmpty()) {
            val actionTint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
            Row(
                modifier = Modifier.padding(start = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    modifier =
                        Modifier
                            .heightIn(min = 28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                clipboard.setText(AnnotatedString(combinedText))
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                copied = true
                            }.padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                        contentDescription = if (copied) "Copiado" else "Copiar",
                        modifier = Modifier.size(15.dp),
                        tint = if (copied) MaterialTheme.colorScheme.primary else actionTint,
                    )
                    if (copied) {
                        Text(
                            text = "Copiado",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Box(
                    modifier =
                        Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showSelectDialog = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.SelectAll,
                        contentDescription = "Seleccionar texto",
                        modifier = Modifier.size(15.dp),
                        tint = actionTint,
                    )
                }
                val formattedAt = remember(m.at) { formatMessageTimestamp(m.at) }
                if (formattedAt.isNotEmpty()) {
                    Text(
                        text = formattedAt,
                        style = MaterialTheme.typography.labelSmall,
                        color = actionTint.copy(alpha = 0.78f),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
        }
        if (m.streaming && m.blocks.isEmpty()) {
            if (LocalReducedMotion.current) {
                CircularProgressIndicator(progress = { 0.75f }, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            }
        }
        m.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (m.stopReason ==
            "aborted"
        ) {
            Text("⏹ Interrumpido", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
private fun InlineImageGallery(
    images: List<Block.Image>,
    resolveAttachmentThumbnail: (String) -> ImageBitmap?,
    onOpenAttachmentImage: ((AttachmentRef) -> Unit)?,
    onRequestBlobThumbnail: (blobId: String, sha256: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (images.isEmpty()) return
    val renderable = images.filter { !it.blobId.isNullOrBlank() }
    val pendingOnly = images.filter { it.blobId.isNullOrBlank() }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (renderable.size == 1) {
            val img = renderable.first()
            val imgW = img.width
            val imgH = img.height
            val aspect =
                if (imgW != null && imgH != null && imgW > 0 && imgH > 0) {
                    (imgW.toFloat() / imgH.toFloat()).coerceIn(0.55f, 2.2f)
                } else {
                    4f / 3f
                }
            InlineImageTile(
                img = img,
                resolveAttachmentThumbnail = resolveAttachmentThumbnail,
                onOpenAttachmentImage = onOpenAttachmentImage,
                onRequestBlobThumbnail = onRequestBlobThumbnail,
                modifier =
                    Modifier
                        .widthIn(max = 320.dp)
                        .fillMaxWidth(0.88f)
                        .aspectRatio(aspect),
            )
        } else if (renderable.size > 1) {
            renderable.chunked(2).forEach { rowItems ->
                Row(
                    modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    rowItems.forEach { img ->
                        InlineImageTile(
                            img = img,
                            resolveAttachmentThumbnail = resolveAttachmentThumbnail,
                            onOpenAttachmentImage = onOpenAttachmentImage,
                            onRequestBlobThumbnail = onRequestBlobThumbnail,
                            modifier = Modifier.weight(1f).aspectRatio(1f),
                        )
                    }
                    if (rowItems.size == 1) {
                        Box(Modifier.weight(1f))
                    }
                }
            }
        }
        pendingOnly.forEach { img ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Image,
                        contentDescription = img.filename ?: "Imagen",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = img.filename?.takeIf { it.isNotBlank() } ?: "Imagen (${img.mimeType})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun InlineImageTile(
    img: Block.Image,
    resolveAttachmentThumbnail: (String) -> ImageBitmap?,
    onOpenAttachmentImage: ((AttachmentRef) -> Unit)?,
    onRequestBlobThumbnail: (blobId: String, sha256: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val blobId = img.blobId ?: return
    val ref = remember(img) { img.toAttachmentRef() }
    LaunchedEffect(blobId) {
        onRequestBlobThumbnail(blobId, img.sha256)
    }
    val thumb = resolveAttachmentThumbnail(blobId)
    val clickMod =
        if (onOpenAttachmentImage != null && ref != null) {
            Modifier.clickable { onOpenAttachmentImage(ref) }
        } else {
            Modifier
        }
    Surface(
        modifier = modifier.clip(RoundedCornerShape(12.dp)).then(clickMod),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (thumb != null) {
                Image(
                    bitmap = thumb,
                    contentDescription = img.filename ?: "Imagen",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Image,
                        contentDescription = img.filename ?: "Cargando imagen",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier.size(26.dp),
                    )
                    img.filename?.takeIf { it.isNotBlank() }?.let { name ->
                        Text(
                            text = name,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolCallSlot(
    block: Block.ToolCall,
    fallbackId: String,
    streaming: Boolean,
    toolLookup: (String) -> ToolRun?,
    spacingMode: String,
    resolveAttachmentThumbnail: (String) -> ImageBitmap? = { null },
    onOpenAttachmentImage: ((AttachmentRef) -> Unit)? = null,
    onRequestBlobThumbnail: (blobId: String, sha256: String?) -> Unit = { _, _ -> },
) {
    val lookedUpRun by remember(block.toolCallId, toolLookup) {
        derivedStateOf { block.toolCallId?.let(toolLookup) }
    }
    val run =
        lookedUpRun
            ?: ToolRun(
                block.toolCallId ?: fallbackId,
                block.name ?: "…",
                block.args,
                if (streaming) ToolStatus.RUNNING else ToolStatus.OK,
            )
    val sub = run.subagent
    val surface = run.gentleUi
    when {
        sub != null -> SubagentCard(sub, spacingMode = spacingMode)
        surface != null -> GentleUiCard(surface = surface, spacingMode = spacingMode)
        else ->
            ToolCard(
                run = run,
                spacingMode = spacingMode,
                resolveAttachmentThumbnail = resolveAttachmentThumbnail,
                onOpenAttachmentImage = onOpenAttachmentImage,
                onRequestBlobThumbnail = onRequestBlobThumbnail,
            )
    }
}

internal data class ThinkingFoldState(
    val open: Boolean,
    val userManuallyToggled: Boolean = false,
    val wasStreaming: Boolean = false,
)

internal object ThinkingFoldLogic {
    fun initial(
        isStreaming: Boolean,
        showThinkingByDefault: Boolean,
    ): ThinkingFoldState =
        ThinkingFoldState(
            open = isStreaming || showThinkingByDefault,
            userManuallyToggled = false,
            wasStreaming = isStreaming,
        )

    fun onUserToggle(state: ThinkingFoldState): ThinkingFoldState =
        state.copy(
            open = !state.open,
            userManuallyToggled = true,
        )

    fun onUpdate(
        state: ThinkingFoldState,
        isStreaming: Boolean,
        showThinkingByDefault: Boolean,
    ): ThinkingFoldState {
        val nextOpen =
            when {
                state.userManuallyToggled -> state.open
                isStreaming -> true
                else -> showThinkingByDefault
            }
        return state.copy(
            open = nextOpen,
            wasStreaming = isStreaming,
        )
    }
}

@Composable
private fun ThinkingBlock(
    text: String,
    key: String,
    spacingMode: String = "normal",
    isStreaming: Boolean = false,
    showThinkingByDefault: Boolean = false,
) {
    var open by rememberSaveable(key) { mutableStateOf(isStreaming || showThinkingByDefault) }
    var userManuallyToggled by rememberSaveable("$key:manual") { mutableStateOf(false) }
    var wasStreaming by remember(key) { mutableStateOf(isStreaming) }
    LaunchedEffect(isStreaming, showThinkingByDefault) {
        val next =
            ThinkingFoldLogic.onUpdate(
                state =
                    ThinkingFoldState(
                        open = open,
                        userManuallyToggled = userManuallyToggled,
                        wasStreaming = wasStreaming,
                    ),
                isStreaming = isStreaming,
                showThinkingByDefault = showThinkingByDefault,
            )
        open = next.open
        wasStreaming = next.wasStreaming
    }
    val vPad =
        when (spacingMode) {
            "compact" -> 2.dp
            "spacious" -> 6.dp
            else -> 4.dp
        }
    val labelStyle =
        when (spacingMode) {
            "compact" -> MaterialTheme.typography.labelMedium.copy(fontStyle = FontStyle.Italic)
            "spacious" -> MaterialTheme.typography.labelLarge.copy(fontStyle = FontStyle.Italic)
            else -> MaterialTheme.typography.labelMedium.copy(fontStyle = FontStyle.Italic)
        }
    val bodyStyle =
        MaterialTheme.typography.bodySmall.copy(
            fontStyle = FontStyle.Italic,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight =
                when (spacingMode) {
                    "compact" -> 16.sp
                    "spacious" -> 20.sp
                    else -> 18.sp
                },
        )

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = vPad),
    ) {
        Row(
            modifier =
                Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable {
                        val toggled =
                            ThinkingFoldLogic.onUserToggle(
                                ThinkingFoldState(
                                    open = open,
                                    userManuallyToggled = userManuallyToggled,
                                    wasStreaming = wasStreaming,
                                ),
                            )
                        open = toggled.open
                        userManuallyToggled = toggled.userManuallyToggled
                    }.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("🧠", fontSize = 12.sp)
            Text(
                "Razonamiento",
                style = labelStyle,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
            )
            Text(
                if (open) "▾" else "▸",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
            )
        }
        AnimatedVisibility(open) {
            Box(Modifier.padding(top = 4.dp)) {
                if (text.contains('`')) {
                    RpMarkdown(
                        text = text,
                        spacingMode = spacingMode,
                        textStyleOverride = bodyStyle,
                        isStreaming = isStreaming,
                    )
                } else {
                    Text(
                        text = text,
                        style = bodyStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

internal fun toolDisplayTitle(rawName: String): String {
    val norm = rawName.lowercase().trim()
    return when (norm) {
        "bash", "run_command", "exec", "shell" -> "Ejecutar comando"
        "edit", "edit_file", "replace", "multi_edit" -> "Editar archivo"
        "write", "write_file", "create_file" -> "Escribir archivo"
        "read", "read_file", "view", "cat" -> "Leer"
        "call_mcp_tool", "mcp" -> "Herramienta MCP"
        "grep", "search", "ripgrep" -> "Buscar"
        "find", "glob", "ls" -> "Buscar archivos"
        "search_web" -> "Buscar en web"
        "manage_task" -> "Gestionar tarea"
        "send_message" -> "Enviar mensaje"
        "schedule" -> "Programar tarea"
        else ->
            rawName
                .split('_', '-')
                .filter { it.isNotEmpty() }
                .joinToString(" ") { part -> part.replaceFirstChar { it.uppercaseChar() } }
                .ifBlank { rawName }
    }
}

private fun isReadOnlyTool(rawName: String): Boolean {
    val norm = rawName.lowercase().trim()
    return norm in setOf("read", "read_file", "view", "cat", "grep", "search", "find", "glob", "ls")
}

/** Llamada a herramienta plegable: bash muestra el comando, edit muestra el diff, resultado truncado con "ver más". */
@Composable
fun ToolCard(
    run: ToolRun,
    spacingMode: String = "normal",
    resolveAttachmentThumbnail: (String) -> ImageBitmap? = { null },
    onOpenAttachmentImage: ((AttachmentRef) -> Unit)? = null,
    onRequestBlobThumbnail: (blobId: String, sha256: String?) -> Unit = { _, _ -> },
) {
    val (open, setOpen) = rememberSaveable(run.toolCallId) { mutableStateOf(false) }
    val (more, setMore) = rememberSaveable(run.toolCallId + "m") { mutableStateOf(false) }
    val summary = remember(run.name, run.args) { run.summary() }
    val friendlyTitle = remember(run.name) { toolDisplayTitle(run.name) }
    val isReadTool = remember(run.name) { isReadOnlyTool(run.name) }
    val hPad =
        when (spacingMode) {
            "compact" -> 10.dp
            "spacious" -> 14.dp
            else -> 12.dp
        }
    val vPad =
        when (spacingMode) {
            "compact" -> 6.dp
            "spacious" -> 10.dp
            else -> 8.dp
        }
    val titleStyle =
        when (spacingMode) {
            "compact" -> MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium)
            "spacious" -> MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium)
            else -> MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium)
        }
    val summarySize =
        when (spacingMode) {
            "compact" -> 11.sp
            "spacious" -> 12.sp
            else -> 11.5.sp
        }
    val cardShape = RoundedCornerShape(10.dp)

    Surface(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .clickable { setOpen(!open) },
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
        tonalElevation = 0.dp,
    ) {
        Column(Modifier.padding(horizontal = hPad, vertical = vPad)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = if (isReadTool) Icons.Filled.Visibility else Icons.Filled.Build,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    friendlyTitle,
                    style = titleStyle,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    run.name,
                    fontFamily = LocalRpMonoFontFamily.current,
                    fontSize = 10.5.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
                Text(
                    summary,
                    Modifier.weight(1f),
                    fontFamily = LocalRpMonoFontFamily.current,
                    fontSize = summarySize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                run.durationMs?.takeIf { it >= 100L }?.let {
                    Text(
                        "${it / 100 / 10.0}s",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
                when (run.status) {
                    ToolStatus.RUNNING ->
                        if (LocalReducedMotion.current) {
                            CircularProgressIndicator(progress = { 0.75f }, modifier = Modifier.size(13.dp), strokeWidth = 1.8.dp)
                        } else {
                            CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 1.8.dp)
                        }
                    ToolStatus.OK -> Text("✓", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    ToolStatus.ERROR ->
                        Text(
                            "✕",
                            color = MaterialTheme.colorScheme.rpSemantic.danger,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                }
            }
            AnimatedVisibility(open) {
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val diff = remember(run.name, run.args) { run.editDiff() }
                    if (diff != null) {
                        DiffView(diff.first, diff.second)
                    } else {
                        val args = remember(run.name, run.args) { prettyArgs(run.args) }
                        if (args.isNotBlank()) Mono(args, maxHeight = 160)
                    }
                    val out = run.result ?: run.partial
                    if (!out.isNullOrEmpty()) {
                        val shown = if (more || out.length <= LIMIT) out else out.take(LIMIT) + "…"
                        Mono(
                            shown,
                            color = if (run.isError) MaterialTheme.colorScheme.error else Color.Unspecified,
                            maxHeight = if (more) 400 else 200,
                        )
                        if (out.length > LIMIT) {
                            TextButton(onClick = { setMore(!more) }) { Text(if (more) "ver menos" else "ver más") }
                        }
                        if (run.truncated) {
                            Text(
                                "(resultado truncado por el relay)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                    }
                    if (run.images.isNotEmpty()) {
                        InlineImageGallery(
                            images = run.images,
                            resolveAttachmentThumbnail = resolveAttachmentThumbnail,
                            onOpenAttachmentImage = onOpenAttachmentImage,
                            onRequestBlobThumbnail = onRequestBlobThumbnail,
                        )
                    }
                }
            }
            if (!open && run.images.any { !it.blobId.isNullOrBlank() }) {
                InlineImageGallery(
                    images = run.images.filter { !it.blobId.isNullOrBlank() },
                    resolveAttachmentThumbnail = resolveAttachmentThumbnail,
                    onOpenAttachmentImage = onOpenAttachmentImage,
                    onRequestBlobThumbnail = onRequestBlobThumbnail,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

private const val LIMIT = 1500

@Composable
private fun Mono(
    text: String,
    color: Color = Color.Unspecified,
    maxHeight: Int = 200,
) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(8.dp)) {
        Text(
            text,
            Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight.dp)
                .verticalScroll(rememberScrollState())
                .padding(8.dp),
            fontFamily = LocalRpMonoFontFamily.current,
            fontSize = 12.sp,
            color = color,
        )
    }
}

internal const val MAX_DIFF_VIEW_LINES = 400

internal data class CappedDiffLines(
    val visible: List<DiffLine>,
    val omittedCount: Int,
)

internal fun capDiffLines(
    lines: List<DiffLine>,
    maxLines: Int = MAX_DIFF_VIEW_LINES,
): CappedDiffLines {
    if (lines.size <= maxLines) return CappedDiffLines(lines, 0)
    return CappedDiffLines(lines.take(maxLines), lines.size - maxLines)
}

@Composable
private fun DiffView(
    old: String,
    new: String,
) {
    val capped = remember(old, new) { capDiffLines(simpleDiff(old, new)) }
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(8.dp)) {
        Column(Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
            capped.visible.forEach { l ->
                val (bg, mark) =
                    when (l.kind) {
                        DiffKind.ADDED -> Color(0x3300C853) to "+ "
                        DiffKind.REMOVED -> Color(0x33D50000) to "- "
                        DiffKind.SAME -> Color.Transparent to "  "
                    }
                Text(
                    mark + l.text,
                    Modifier.fillMaxWidth().background(bg).padding(horizontal = 8.dp),
                    fontFamily = LocalRpMonoFontFamily.current,
                    fontSize = 12.sp,
                )
            }
            if (capped.omittedCount > 0) {
                Text(
                    text = "… (${capped.omittedCount} líneas adicionales omitidas)",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

@Composable
private fun PromptCardView(
    card: PromptCard,
    busy: Boolean,
    onAnswer: (Prompt, Answer) -> Unit,
) {
    SurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        tonalElevation = 1.dp,
    ) {
        Column(Modifier.padding(16.dp)) {
            if (card.resolved) {
                Text(
                    card.prompt.title.ifBlank { "Pregunta" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "Respondida" +
                        when (card.resolvedBy) {
                            "local" -> " en la terminal"
                            "remote" -> " desde el móvil"
                            "timeout" -> " (expiró)"
                            "cancelled" -> " (cancelada)"
                            else -> ""
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            } else {
                PromptContent(prompt = card.prompt, busy = busy, onAnswer = { onAnswer(card.prompt, it) })
            }
        }
    }
}

@Composable
private fun SystemNoteView(
    n: SystemNote,
    spacingMode: String = "normal",
) {
    var open by rememberSaveable(n.key) { mutableStateOf(false) }
    val isError = n.kind == NoteKind.ERROR
    val noteColor = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline
    val containerColor =
        if (isError) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.28f) else Color.Transparent
    val prefix = if (isError) "⚠ " else "• "
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (n.detail != null) {
            Surface(
                color = containerColor,
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { open = !open },
            ) {
                Text(
                    "$prefix${n.text}",
                    style = MaterialTheme.typography.labelSmall,
                    color = noteColor,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = if (isError) 3.dp else 0.dp),
                )
            }
            AnimatedVisibility(open) {
                Mono(n.detail.orEmpty(), maxHeight = 240)
            }
        } else {
            Surface(
                color = containerColor,
                shape = RoundedCornerShape(6.dp),
            ) {
                Text(
                    "$prefix${n.text}",
                    style = MaterialTheme.typography.labelSmall,
                    color = noteColor,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = if (isError) 3.dp else 0.dp),
                )
            }
        }
    }
}

/** Tarjeta de subagente enriquecida estilo Gentle Shell (modelo, tiempo, thinking, tokens, status, steps). */
@Composable
fun SubagentCard(
    info: SubagentInfo,
    spacingMode: String = "normal",
) {
    val (openThinking, setOpenThinking) = rememberSaveable(info.taskId + "-think") { mutableStateOf(false) }
    val (openResult, setOpenResult) = rememberSaveable(info.taskId + "-res") { mutableStateOf(false) }
    val hPad =
        when (spacingMode) {
            "compact" -> 8.dp
            "spacious" -> 14.dp
            else -> 10.dp
        }
    val vPad =
        when (spacingMode) {
            "compact" -> 6.dp
            "spacious" -> 12.dp
            else -> 8.dp
        }

    SurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 0.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    ) {
        val contentSpacing = if (spacingMode == "compact") 4.dp else 8.dp
        Column(
            modifier = Modifier.padding(horizontal = hPad, vertical = vPad),
            verticalArrangement = Arrangement.spacedBy(contentSpacing),
        ) {
            // Header: Icon + Agent Name + Task Label + Model + Status + Time
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Filled.SmartToy,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            info.agent,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        info.model?.let { modelName ->
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                shape = RoundedCornerShape(6.dp),
                            ) {
                                Text(
                                    modelName,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        val roleBadge =
                            info.swarmRole?.takeIf { it.isNotBlank() }?.let { "swarm:$it" }
                                ?: info.workflowPhase?.takeIf { it.isNotBlank() }?.let { "workflow" }
                        roleBadge?.let { badge ->
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(6.dp),
                            ) {
                                Text(
                                    badge,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    info.label?.takeIf { it.isNotBlank() }?.let { label ->
                        Text(
                            label,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Estado e indicador de duración
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    when (info.status) {
                        "running" -> {
                            if (LocalReducedMotion.current) {
                                CircularProgressIndicator(progress = { 0.75f }, modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            } else {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                            }
                            Text(
                                "en ejecución",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        "done", "ok", "completed" -> {
                            val successColor = MaterialTheme.colorScheme.rpSemantic.success
                            Text("✓", color = successColor, fontWeight = FontWeight.Bold)
                            Text(
                                "completado",
                                style = MaterialTheme.typography.labelSmall,
                                color = successColor,
                            )
                        }

                        "error", "failed" -> {
                            val dangerColor = MaterialTheme.colorScheme.rpSemantic.danger
                            Text("✕", color = dangerColor, fontWeight = FontWeight.Bold)
                            Text(
                                "error",
                                style = MaterialTheme.typography.labelSmall,
                                color = dangerColor,
                            )
                        }

                        "timed_out", "timeout" -> {
                            val dangerColor = MaterialTheme.colorScheme.rpSemantic.danger
                            Text("✕", color = dangerColor, fontWeight = FontWeight.Bold)
                            Text(
                                "tiempo agotado",
                                style = MaterialTheme.typography.labelSmall,
                                color = dangerColor,
                            )
                        }

                        "stopped", "cancelled" -> {
                            Text("■", color = MaterialTheme.colorScheme.outline, fontWeight = FontWeight.Bold)
                            Text(
                                "detenido",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }

                        "aborted" -> {
                            Text("■", color = MaterialTheme.colorScheme.outline, fontWeight = FontWeight.Bold)
                            Text(
                                "abortado",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }

                        else -> {
                            Text(
                                info.status,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                    }
                    info.durationMs?.let { ms ->
                        Text(
                            "${ms / 100 / 10.0}s",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                }
            }

            // Métricas (turns, tool calls, tokens, cost)
            val metricsList = mutableListOf<String>()
            if (info.turns > 0) metricsList.add("${info.turns} turnos")
            if (info.toolCalls > 0) metricsList.add("${info.toolCalls} herramientas")
            info.tokens?.let { tok ->
                if (tok.total > 0) metricsList.add("${tok.total} tokens")
            }
            info.cost?.let { c ->
                metricsList.add("$${dev.j3pf.rp.ui.util.formatCost(c)}")
            }

            if (metricsList.isNotEmpty()) {
                Text(
                    metricsList.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }

            // Herramientas internas (steps)
            if (info.tools.isNotEmpty()) {
                val toolsScroll = rememberScrollState()
                Row(
                    modifier =
                        Modifier
                            .horizontalEdgeFade(toolsScroll, edgeColor = MaterialTheme.colorScheme.surfaceVariant)
                            .horizontalScroll(toolsScroll),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    info.tools.forEach { t ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(4.dp),
                        ) {
                            Text(
                                t,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                fontFamily = LocalRpMonoFontFamily.current,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // Thinking colapsable
            info.thinking?.takeIf { it.isNotBlank() }?.let { think ->
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(10.dp),
                    tonalElevation = 1.dp,
                    onClick = { setOpenThinking(!openThinking) },
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Text(
                            if (openThinking) "Razonamiento del subagente ▾" else "Razonamiento del subagente ▸",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        AnimatedVisibility(openThinking) {
                            Text(
                                think,
                                modifier = Modifier.padding(top = 4.dp),
                                fontStyle = FontStyle.Italic,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // Error si existe
            info.error?.takeIf { it.isNotBlank() }?.let { err ->
                Text(
                    err,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            // Resultado final si existe
            info.result?.takeIf { it.isNotBlank() }?.let { res ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { setOpenResult(!openResult) }) {
                        Text(if (openResult) "Ocultar resultado" else "Ver resultado del subagente")
                    }
                    AnimatedVisibility(openResult) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        ) {
                            Box(Modifier.padding(10.dp)) {
                                RpMarkdown(res)
                            }
                        }
                    }
                }
            }
        }
    }
}
