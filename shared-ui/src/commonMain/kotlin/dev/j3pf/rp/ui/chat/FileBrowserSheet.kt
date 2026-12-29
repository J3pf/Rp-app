package dev.j3pf.rp.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.j3pf.rp.data.repo.AppSettings
import dev.j3pf.rp.protocol.HostFileEntry
import dev.j3pf.rp.protocol.HostFileReadResult
import dev.j3pf.rp.ui.components.LocalFileLinkHandler
import dev.j3pf.rp.ui.components.LocalHighlightDispatcher
import dev.j3pf.rp.ui.components.MAX_HIGHLIGHT_CODE_LENGTH
import dev.j3pf.rp.ui.components.ParsedFileLink
import dev.j3pf.rp.ui.components.RpMarkdown
import dev.j3pf.rp.ui.components.RpModalBottomSheet
import dev.j3pf.rp.ui.components.buildHighlightedAnnotatedString
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Extracts the trailing `@query` token at the end of [text] when the user is typing a file mention.
 * Returns `null` if no active `@mention` is present (e.g. inside an email address like `a@b.com`).
 */
fun extractAtMentionQuery(text: String): String? {
    if (text.isEmpty()) return null
    val atIdx = text.lastIndexOf('@')
    if (atIdx < 0) return null
    if (atIdx > 0 && !text[atIdx - 1].isWhitespace() && text[atIdx - 1] !in charArrayOf('(', '[', '{', '"', '\'')) {
        return null
    }
    val tail = text.substring(atIdx + 1)
    if (tail.any { it.isWhitespace() }) return null
    return tail
}

/** Replaces the trailing active `@query` mention in [text] with `@filePath `, or appends `@filePath ` otherwise. */
fun applyAtMention(
    text: String,
    filePath: String,
): String {
    val activeQuery = extractAtMentionQuery(text)
    if (activeQuery != null) {
        val atIdx = text.length - activeQuery.length - 1
        return text.substring(0, atIdx) + "@$filePath "
    }
    val prefix = if (text.isEmpty() || text.last().isWhitespace()) text else "$text "
    return "$prefix@$filePath "
}

private fun formatFileSize(bytes: Long?): String {
    if (bytes == null || bytes < 0L) return ""
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${(bytes * 10 / 1024L) / 10.0} KB"
        else -> "${(bytes * 10 / (1024L * 1024L)) / 10.0} MB"
    }
}

/** Returns true when [path] points to a Markdown document that should default to rendered preview. */
fun isMarkdownFilePath(path: String): Boolean {
    val lower = path.trim().lowercase()
    return lower.endsWith(".md") || lower.endsWith(".mdx") || lower.endsWith(".markdown")
}

/** Returns true when [path] points to a raster image that can be exported and opened in the fullscreen viewer. */
fun isPreviewableImagePath(path: String): Boolean {
    val clean =
        path
            .substringBefore('#')
            .substringBefore('?')
            .trim()
            .lowercase()
    return clean.endsWith(".png") ||
        clean.endsWith(".jpg") ||
        clean.endsWith(".jpeg") ||
        clean.endsWith(".webp") ||
        clean.endsWith(".gif")
}

/** Steps the file viewer font scale cleanly (rounded to 2 decimals) within [AppSettings] bounds. */
fun stepFileViewerFontScale(
    current: Float,
    delta: Float,
): Float {
    val snapped = ((current + delta) * 100f).roundToInt() / 100f
    return snapped.coerceIn(AppSettings.MIN_FILE_VIEWER_FONT_SCALE, AppSettings.MAX_FILE_VIEWER_FONT_SCALE)
}

/** Formats the file viewer font scale as a whole percentage (e.g. `0.90f -> "90%"`). */
fun formatFileViewerFontScalePercent(scale: Float): String =
    "${(scale.coerceIn(AppSettings.MIN_FILE_VIEWER_FONT_SCALE, AppSettings.MAX_FILE_VIEWER_FONT_SCALE) * 100f).roundToInt()}%"

@Composable
private fun FileFontScalePill(
    scale: Float,
    onScaleChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val clamped = scale.coerceIn(AppSettings.MIN_FILE_VIEWER_FONT_SCALE, AppSettings.MAX_FILE_VIEWER_FONT_SCALE)
    val canDecrease = clamped > AppSettings.MIN_FILE_VIEWER_FONT_SCALE + 0.005f
    val canIncrease = clamped < AppSettings.MAX_FILE_VIEWER_FONT_SCALE - 0.005f
    val isDefault = kotlin.math.abs(clamped - AppSettings.DEFAULT_FILE_VIEWER_FONT_SCALE) < 0.005f
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.height(34.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier
                        .fillMaxHeight()
                        .clickable(enabled = canDecrease) {
                            onScaleChange(stepFileViewerFontScale(clamped, -0.10f))
                        }.padding(horizontal = 10.dp),
            ) {
                Text(
                    text = "A−",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color =
                        if (canDecrease) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                        },
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier
                        .fillMaxHeight()
                        .clickable(enabled = !isDefault) {
                            onScaleChange(AppSettings.DEFAULT_FILE_VIEWER_FONT_SCALE)
                        }.padding(horizontal = 6.dp),
            ) {
                Text(
                    text = formatFileViewerFontScalePercent(clamped),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = LocalRpMonoFontFamily.current,
                    color =
                        if (isDefault) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier
                        .fillMaxHeight()
                        .clickable(enabled = canIncrease) {
                            onScaleChange(stepFileViewerFontScale(clamped, +0.10f))
                        }.padding(horizontal = 10.dp),
            ) {
                Text(
                    text = "A+",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color =
                        if (canIncrease) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                        },
                )
            }
        }
    }
}

/** Infers a syntax-highlighter language hint from a file path extension. */
fun inferCodeLanguageFromPath(path: String): String? {
    val ext = path.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "kt", "kts" -> "kotlin"
        "java" -> "java"
        "ts", "tsx", "mts", "cts" -> "ts"
        "js", "jsx", "mjs", "cjs" -> "js"
        "py" -> "python"
        "go" -> "go"
        "rs" -> "rust"
        "json" -> "json"
        "yaml", "yml" -> "yaml"
        "toml" -> "toml"
        "sql" -> "sql"
        "sh", "bash", "zsh" -> "bash"
        "xml", "html", "htm", "svg" -> "xml"
        "css", "scss" -> "css"
        "c", "h", "cpp", "cc", "hpp" -> "cpp"
        "swift" -> "swift"
        "md", "mdx", "markdown" -> "markdown"
        else -> null
    }
}

/** Normalizes CRLF/CR line endings into LF for clean cross-platform code rendering. */
internal fun normalizeFileLines(content: String): List<String> = content.replace("\r\n", "\n").replace("\r", "\n").split('\n')

/** Extracts the requested 1-based line range when in bounds, or returns the full [content] otherwise. */
fun extractCopyableContent(
    content: String,
    startLine: Int?,
    endLine: Int?,
): String {
    if (startLine == null || startLine <= 0) return content
    val lines = normalizeFileLines(content)
    val startIdx = startLine - 1
    if (startIdx >= lines.size) return content
    val endIdx = ((endLine ?: startLine) - 1).coerceIn(startIdx, lines.lastIndex)
    return lines.subList(startIdx, endIdx + 1).joinToString("\n")
}

@Composable
private fun FileReaderBody(
    displayPath: String,
    loading: Boolean,
    error: String?,
    fileResult: HostFileReadResult?,
    startLine: Int? = null,
    endLine: Int? = null,
    renderMarkdown: Boolean,
    fontScale: Float = AppSettings.DEFAULT_FILE_VIEWER_FONT_SCALE,
    onOpenNestedFileLink: ((ParsedFileLink) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val clampedFontScale =
        fontScale.coerceIn(AppSettings.MIN_FILE_VIEWER_FONT_SCALE, AppSettings.MAX_FILE_VIEWER_FONT_SCALE)
    val baseDensity = LocalDensity.current
    val scaledDensity =
        remember(baseDensity, clampedFontScale) {
            Density(
                density = baseDensity.density,
                fontScale = baseDensity.fontScale * clampedFontScale,
            )
        }
    Box(modifier = modifier) {
        when {
            loading -> {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            }

            error != null -> {
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.align(Alignment.Center).padding(16.dp),
                )
            }

            fileResult?.binary == true -> {
                Text(
                    text = "Archivo binario (${formatFileSize(fileResult.size)}). Usa Descargar para abrirlo.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center).padding(16.dp),
                )
            }

            fileResult != null -> {
                val lines = remember(fileResult.content) { normalizeFileLines(fileResult.content) }
                val targetOutsideTruncated = fileResult.truncated && startLine != null && startLine > lines.size
                Column(Modifier.fillMaxSize()) {
                    if (targetOutsideTruncated) {
                        Text(
                            text =
                                "La línea L$startLine quedó fuera de la vista previa " +
                                    "(${formatFileSize(fileResult.size)} totales) — usa Descargar",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    } else if (fileResult.truncated) {
                        Text(
                            text = "Vista previa truncada (${formatFileSize(fileResult.size)} totales)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    }
                    if (renderMarkdown && isMarkdownFilePath(displayPath)) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        ) {
                            CompositionLocalProvider(
                                LocalFileLinkHandler provides onOpenNestedFileLink,
                                LocalDensity provides scaledDensity,
                            ) {
                                SelectionContainer {
                                    Box(
                                        modifier =
                                            Modifier
                                                .fillMaxSize()
                                                .verticalScroll(rememberScrollState())
                                                .padding(14.dp),
                                    ) {
                                        RpMarkdown(
                                            text = fileResult.content,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
                        val language = remember(displayPath) { inferCodeLanguageFromPath(displayPath) }
                        val highlightCode = fileResult.content.length <= MAX_HIGHLIGHT_CODE_LENGTH
                        val highlightDispatcher = LocalHighlightDispatcher.current
                        val highlightedLines by
                            produceState<List<AnnotatedString>?>(
                                initialValue = null,
                                key1 = lines,
                                key2 = language,
                                key3 = isDark to highlightCode,
                            ) {
                                value =
                                    if (highlightCode && language != null) {
                                        withContext(highlightDispatcher) {
                                            lines.map { line ->
                                                currentCoroutineContext().ensureActive()
                                                buildHighlightedAnnotatedString(line, language, isDark)
                                            }
                                        }
                                    } else {
                                        null
                                    }
                            }
                        val listState = rememberLazyListState()
                        val codeHorizontalScroll = rememberScrollState()
                        LaunchedEffect(fileResult.content) {
                            codeHorizontalScroll.scrollTo(0)
                        }
                        LaunchedEffect(fileResult.content, startLine) {
                            if (startLine != null && startLine > 0 && lines.isNotEmpty() && !targetOutsideTruncated) {
                                val target = (startLine - 3).coerceIn(0, lines.lastIndex)
                                listState.scrollToItem(target)
                            }
                        }
                        val highlightBg = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        val lineNumColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                        val gutterDigits =
                            lines.size
                                .toString()
                                .length
                                .coerceAtLeast(2)

                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        ) {
                            CompositionLocalProvider(LocalDensity provides scaledDensity) {
                                SelectionContainer {
                                    LazyColumn(
                                        state = listState,
                                        modifier =
                                            Modifier
                                                .fillMaxSize()
                                                .padding(vertical = 8.dp),
                                    ) {
                                        itemsIndexed(lines) { idx, rawLine ->
                                            val lineNo = idx + 1
                                            val inRange =
                                                startLine != null &&
                                                    lineNo >= startLine &&
                                                    lineNo <= (endLine ?: startLine)
                                            Row(
                                                modifier =
                                                    Modifier
                                                        .fillMaxWidth()
                                                        .background(if (inRange) highlightBg else Color.Transparent)
                                                        .padding(horizontal = 10.dp, vertical = 1.dp),
                                            ) {
                                                Text(
                                                    text = lineNo.toString().padStart(gutterDigits, ' '),
                                                    fontFamily = LocalRpMonoFontFamily.current,
                                                    fontSize = 11.sp,
                                                    lineHeight = 17.sp,
                                                    color = if (inRange) MaterialTheme.colorScheme.primary else lineNumColor,
                                                    fontWeight = if (inRange) FontWeight.Bold else FontWeight.Normal,
                                                    modifier = Modifier.widthIn(min = 28.dp).padding(end = 10.dp),
                                                )
                                                Box(
                                                    modifier =
                                                        Modifier
                                                            .weight(1f)
                                                            .horizontalScroll(codeHorizontalScroll),
                                                ) {
                                                    val styled = highlightedLines?.getOrNull(idx)
                                                    if (styled != null) {
                                                        Text(
                                                            text = styled,
                                                            fontFamily = LocalRpMonoFontFamily.current,
                                                            fontSize = 12.sp,
                                                            lineHeight = 17.sp,
                                                            softWrap = false,
                                                        )
                                                    } else {
                                                        Text(
                                                            text = rawLine,
                                                            fontFamily = LocalRpMonoFontFamily.current,
                                                            fontSize = 12.sp,
                                                            lineHeight = 17.sp,
                                                            softWrap = false,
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
                }
            }
        }
    }
}

/**
 * In-app modal reader triggered when tapping a `file://` link inside chat Markdown.
 * Supports rendered Markdown preview (with Raw toggle), syntax-highlighted code with `#L` line
 * range highlighting + auto-scroll, clipboard copy, nested `file://` navigation, and download.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileViewerSheet(
    initialLink: ParsedFileLink,
    onReadFile: suspend (path: String) -> Result<HostFileReadResult>,
    onMentionFile: ((String) -> Unit)? = null,
    onDownloadFile: ((String) -> Unit)? = null,
    onOpenImageFile: ((String) -> Unit)? = null,
    fontScale: Float = AppSettings.DEFAULT_FILE_VIEWER_FONT_SCALE,
    onFontScaleChange: ((Float) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current
    var linkStack by remember(initialLink) { mutableStateOf(listOf(initialLink)) }
    val activeLink = linkStack.last()
    var localFontScale by remember { mutableStateOf(fontScale) }
    val effectiveFontScale = if (onFontScaleChange != null) fontScale else localFontScale
    val updateFontScale: (Float) -> Unit = { next ->
        localFontScale = next
        onFontScaleChange?.invoke(next)
    }

    var loading by remember(activeLink) { mutableStateOf(true) }
    var fileResult by remember(activeLink) { mutableStateOf<HostFileReadResult?>(null) }
    var fileError by remember(activeLink) { mutableStateOf<String?>(null) }
    val isMd = remember(activeLink.path) { isMarkdownFilePath(activeLink.path) }
    var renderMarkdown by remember(activeLink) { mutableStateOf(isMd && activeLink.startLine == null) }
    var copied by remember(activeLink) { mutableStateOf(false) }

    LaunchedEffect(activeLink) {
        loading = true
        fileResult = null
        fileError = null
        onReadFile(activeLink.path)
            .onSuccess {
                fileResult = it
                loading = false
            }.onFailure {
                fileError = it.message ?: "No se pudo abrir el archivo"
                loading = false
            }
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500)
            copied = false
        }
    }

    RpModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.88f)
                    .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (linkStack.size > 1) {
                    IconButton(onClick = { linkStack = linkStack.dropLast(1) }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = activeLink.fileName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (activeLink.startLine != null) {
                            val rangeLabel =
                                if (activeLink.endLine != null && activeLink.endLine != activeLink.startLine) {
                                    "L${activeLink.startLine}–${activeLink.endLine}"
                                } else {
                                    "L${activeLink.startLine}"
                                }
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(6.dp),
                            ) {
                                Text(
                                    text = rangeLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = LocalRpMonoFontFamily.current,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    val subtitle =
                        listOfNotNull(
                            fileResult?.path?.takeIf { it.isNotBlank() } ?: activeLink.path,
                            fileResult?.size?.let(::formatFileSize)?.takeIf { it.isNotEmpty() },
                        ).joinToString(" · ")
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = LocalRpMonoFontFamily.current,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Cerrar")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isMd) {
                    FilterChip(
                        selected = renderMarkdown,
                        onClick = { renderMarkdown = true },
                        label = { Text("Vista previa") },
                        leadingIcon = {
                            Icon(Icons.Filled.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                    )
                    FilterChip(
                        selected = !renderMarkdown,
                        onClick = { renderMarkdown = false },
                        label = { Text("Código") },
                        leadingIcon = {
                            Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                    )
                }
                FileFontScalePill(
                    scale = effectiveFontScale,
                    onScaleChange = updateFontScale,
                )
                val loadedFile = fileResult
                if (loadedFile != null && !loadedFile.binary) {
                    val copyLabel =
                        when {
                            copied -> "Copiado"
                            activeLink.startLine != null &&
                                activeLink.endLine != null &&
                                activeLink.endLine != activeLink.startLine ->
                                "Copiar L${activeLink.startLine}–${activeLink.endLine}"
                            activeLink.startLine != null -> "Copiar L${activeLink.startLine}"
                            else -> "Copiar"
                        }
                    OutlinedButton(
                        onClick = {
                            val toCopy =
                                extractCopyableContent(
                                    content = loadedFile.content,
                                    startLine = activeLink.startLine,
                                    endLine = activeLink.endLine,
                                )
                            clipboard.setText(AnnotatedString(toCopy))
                            copied = true
                        },
                    ) {
                        Icon(
                            if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.size(6.dp))
                        Text(copyLabel)
                    }
                }
                if (onMentionFile != null && loadedFile != null) {
                    OutlinedButton(
                        onClick = {
                            onMentionFile(loadedFile.path.ifBlank { activeLink.path })
                            onDismiss()
                        },
                    ) {
                        Icon(Icons.Filled.AlternateEmail, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Mencionar")
                    }
                }
                if (onDownloadFile != null) {
                    OutlinedButton(
                        onClick = {
                            onDownloadFile(activeLink.path)
                            onDismiss()
                        },
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Descargar")
                    }
                }
            }

            HorizontalDivider()

            FileReaderBody(
                displayPath = fileResult?.path?.takeIf { it.isNotBlank() } ?: activeLink.path,
                loading = loading,
                error = fileError,
                fileResult = fileResult,
                startLine = activeLink.startLine,
                endLine = activeLink.endLine,
                renderMarkdown = renderMarkdown,
                fontScale = effectiveFontScale,
                onOpenNestedFileLink = { nested ->
                    if (onOpenImageFile != null && isPreviewableImagePath(nested.path)) {
                        onOpenImageFile(nested.path)
                    } else if (linkStack.lastOrNull() != nested) {
                        linkStack = linkStack + nested
                    }
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileBrowserSheet(
    cwd: String,
    onListFiles: suspend (query: String?) -> Result<List<HostFileEntry>>,
    onReadFile: suspend (path: String) -> Result<HostFileReadResult>,
    onMentionFile: (String) -> Unit,
    onDownloadFile: ((String) -> Unit)? = null,
    onOpenImageFile: ((String) -> Unit)? = null,
    fontScale: Float = AppSettings.DEFAULT_FILE_VIEWER_FONT_SCALE,
    onFontScaleChange: ((Float) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var localFontScale by remember { mutableStateOf(fontScale) }
    val effectiveFontScale = if (onFontScaleChange != null) fontScale else localFontScale
    val updateFontScale: (Float) -> Unit = { next ->
        localFontScale = next
        onFontScaleChange?.invoke(next)
    }
    var query by remember { mutableStateOf("") }
    var loadingList by remember { mutableStateOf(true) }
    var listError by remember { mutableStateOf<String?>(null) }
    var files by remember { mutableStateOf<List<HostFileEntry>>(emptyList()) }

    var selectedPath by remember { mutableStateOf<String?>(null) }
    var loadingFile by remember { mutableStateOf(false) }
    var fileResult by remember { mutableStateOf<HostFileReadResult?>(null) }
    var fileError by remember { mutableStateOf<String?>(null) }
    var readJob by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            readJob?.cancel()
            readJob = null
        }
    }

    LaunchedEffect(query) {
        if (query.isNotEmpty()) delay(180)
        loadingList = true
        listError = null
        onListFiles(query.trim().ifEmpty { null })
            .onSuccess {
                files = it
                loadingList = false
            }.onFailure {
                listError = it.message ?: "No se pudieron listar archivos"
                loadingList = false
            }
    }

    RpModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.82f)
                    .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val activePath = selectedPath
            if (activePath != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(
                        onClick = {
                            readJob?.cancel()
                            readJob = null
                            selectedPath = null
                            loadingFile = false
                            fileResult = null
                            fileError = null
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                    }
                    Text(
                        text = activePath,
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = LocalRpMonoFontFamily.current,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                val isMd = remember(activePath) { isMarkdownFilePath(activePath) }
                var renderMarkdown by remember(activePath) { mutableStateOf(isMd) }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isMd) {
                        FilterChip(
                            selected = renderMarkdown,
                            onClick = { renderMarkdown = true },
                            label = { Text("Vista previa") },
                            leadingIcon = {
                                Icon(Icons.Filled.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                        )
                        FilterChip(
                            selected = !renderMarkdown,
                            onClick = { renderMarkdown = false },
                            label = { Text("Código") },
                            leadingIcon = {
                                Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                        )
                    }
                    FileFontScalePill(
                        scale = effectiveFontScale,
                        onScaleChange = updateFontScale,
                    )
                    OutlinedButton(
                        onClick = {
                            onMentionFile(activePath)
                            onDismiss()
                        },
                    ) {
                        Icon(Icons.Filled.AlternateEmail, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Mencionar")
                    }
                    if (onDownloadFile != null) {
                        OutlinedButton(
                            onClick = {
                                onDownloadFile(activePath)
                                onDismiss()
                            },
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Descargar")
                        }
                    }
                }
                HorizontalDivider()
                FileReaderBody(
                    displayPath = activePath,
                    loading = loadingFile,
                    error = fileError,
                    fileResult = fileResult,
                    renderMarkdown = renderMarkdown,
                    fontScale = effectiveFontScale,
                    onOpenNestedFileLink = { nested ->
                        if (onOpenImageFile != null && isPreviewableImagePath(nested.path)) {
                            onOpenImageFile(nested.path)
                        }
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else {
                Text(
                    text = "Archivos del proyecto",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (cwd.isNotBlank()) {
                    Text(
                        text = cwd,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = LocalRpMonoFontFamily.current,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Buscar por nombre o ruta…") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                )
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    val errorText = listError
                    when {
                        loadingList && files.isEmpty() -> {
                            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                        }

                        errorText != null -> {
                            Text(
                                text = errorText,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }

                        files.isEmpty() -> {
                            Text(
                                text = "No se encontraron archivos",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }

                        else -> {
                            LazyColumn(modifier = Modifier.fillMaxSize()) {
                                items(files, key = { it.path }) { entry ->
                                    ListItem(
                                        headlineContent = {
                                            Text(
                                                text = entry.path.substringAfterLast('/'),
                                                fontFamily = LocalRpMonoFontFamily.current,
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        },
                                        supportingContent = {
                                            val dir = entry.path.substringBeforeLast('/', "")
                                            val sz = formatFileSize(entry.size)
                                            val sub = listOf(dir, sz).filter { it.isNotEmpty() }.joinToString(" · ")
                                            if (sub.isNotEmpty()) {
                                                Text(
                                                    text = sub,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        },
                                        leadingContent = {
                                            Icon(
                                                Icons.Filled.Description,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        },
                                        trailingContent = {
                                            IconButton(
                                                onClick = {
                                                    onMentionFile(entry.path)
                                                    onDismiss()
                                                },
                                            ) {
                                                Icon(
                                                    Icons.Filled.AlternateEmail,
                                                    contentDescription = "Mencionar archivo",
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        },
                                        modifier =
                                            Modifier.clickable {
                                                if (onOpenImageFile != null && isPreviewableImagePath(entry.path)) {
                                                    onOpenImageFile(entry.path)
                                                    return@clickable
                                                }
                                                readJob?.cancel()
                                                selectedPath = entry.path
                                                loadingFile = true
                                                fileResult = null
                                                fileError = null
                                                readJob =
                                                    scope.launch {
                                                        onReadFile(entry.path)
                                                            .onSuccess {
                                                                if (selectedPath == entry.path) {
                                                                    fileResult = it
                                                                    loadingFile = false
                                                                }
                                                            }.onFailure {
                                                                if (selectedPath == entry.path) {
                                                                    fileError = it.message ?: "Error al leer archivo"
                                                                    loadingFile = false
                                                                }
                                                            }
                                                    }
                                            },
                                    )
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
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
