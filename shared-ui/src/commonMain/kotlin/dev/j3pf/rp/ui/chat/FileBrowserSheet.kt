package dev.j3pf.rp.ui.chat

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.j3pf.rp.protocol.HostFileEntry
import dev.j3pf.rp.protocol.HostFileReadResult
import dev.j3pf.rp.ui.components.RpModalBottomSheet
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileBrowserSheet(
    cwd: String,
    onListFiles: suspend (query: String?) -> Result<List<HostFileEntry>>,
    onReadFile: suspend (path: String) -> Result<HostFileReadResult>,
    onMentionFile: (String) -> Unit,
    onDownloadFile: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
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
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            onMentionFile(activePath)
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f),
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
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Descargar")
                        }
                    }
                }
                HorizontalDivider()
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        loadingFile -> {
                            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                        }

                        fileError != null -> {
                            Text(
                                text = fileError!!,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }

                        fileResult?.binary == true -> {
                            Text(
                                text = "Archivo binario (${formatFileSize(fileResult?.size)}). Usá Descargar para abrirlo.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }

                        fileResult != null -> {
                            val res = fileResult!!
                            Column(Modifier.fillMaxSize()) {
                                if (res.truncated) {
                                    Text(
                                        text = "Vista previa truncada (${formatFileSize(res.size)} totales)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.outline,
                                        modifier = Modifier.padding(bottom = 6.dp),
                                    )
                                }
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                ) {
                                    Text(
                                        text = res.content,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp,
                                        modifier =
                                            Modifier
                                                .fillMaxSize()
                                                .verticalScroll(rememberScrollState())
                                                .padding(10.dp),
                                    )
                                }
                            }
                        }
                    }
                }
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
                        fontFamily = FontFamily.Monospace,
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
                    when {
                        loadingList && files.isEmpty() -> {
                            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                        }

                        listError != null -> {
                            Text(
                                text = listError!!,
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
                                                fontFamily = FontFamily.Monospace,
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
