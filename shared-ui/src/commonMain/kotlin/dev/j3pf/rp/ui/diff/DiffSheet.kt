package dev.j3pf.rp.ui.diff

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.j3pf.rp.protocol.HostGitDiffFile
import dev.j3pf.rp.protocol.HostGitDiffResult
import dev.j3pf.rp.ui.components.RpModalBottomSheet
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiffSheet(
    diff: HostGitDiffResult?,
    selectedFile: String?,
    isLoading: Boolean,
    onSelectFile: (String) -> Unit,
    onDiscardFile: (String) -> Unit,
    onRequestAdjustment: (String) -> Unit,
    onDismiss: () -> Unit,
    title: String = "Revisión de cambios",
    discardLabel: String = "Descartar",
    requestAdjustmentLabel: String = "Pedir ajuste",
    onQuickPrompt: ((String) -> Unit)? = null,
    onCommentHunk: ((filePath: String, promptPrefix: String) -> Unit)? = null,
    onDownloadFile: ((String) -> Unit)? = null,
    downloadingFile: String? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var confirmDiscardFile by remember { mutableStateOf<String?>(null) }

    RpModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null,
        shape = RpShapes.sheet,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        val surfaces = MaterialTheme.colorScheme.rpSurfaces
        val semantic = MaterialTheme.colorScheme.rpSemantic
        val monoFont = LocalRpMonoFontFamily.current

        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    diff?.branch?.let { br ->
                        Text(
                            text = "Rama: $br",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    diff?.let { d ->
                        if (d.totalAdditions > 0 || d.totalDeletions > 0) {
                            Surface(
                                shape = RpShapes.pill,
                                color = surfaces.idleCard,
                                border = BorderStroke(1.dp, surfaces.hairline),
                                modifier = Modifier.padding(end = 8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (d.totalAdditions > 0) {
                                        Text(
                                            text = "+${d.totalAdditions}",
                                            color = semantic.success,
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                            fontWeight = FontWeight.Bold,
                                        )
                                        if (d.totalDeletions > 0) {
                                            Spacer(Modifier.width(6.dp))
                                        }
                                    }
                                    if (d.totalDeletions > 0) {
                                        Text(
                                            text = "-${d.totalDeletions}",
                                            color = semantic.danger,
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "Cerrar", modifier = Modifier.size(18.dp))
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = surfaces.hairline)
            Spacer(Modifier.height(8.dp))

            if (isLoading) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp))
                }
                return@RpModalBottomSheet
            }

            val files = diff?.files ?: emptyList()
            if (files.isEmpty()) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "El árbol de trabajo está limpio (sin cambios pendientes).",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                return@RpModalBottomSheet
            }

            // Quick workflow actions for the whole diff
            if (onQuickPrompt != null) {
                val quickChipColors =
                    AssistChipDefaults.assistChipColors(
                        containerColor = surfaces.activeCard,
                        labelColor = MaterialTheme.colorScheme.onSurface,
                    )
                val quickChipBorder = BorderStroke(1.dp, surfaces.hairline)
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AssistChip(
                        onClick = {
                            onQuickPrompt("Haz commit de los cambios actuales usando conventional commits.")
                        },
                        shape = RpShapes.pill,
                        colors = quickChipColors,
                        border = quickChipBorder,
                        label = { Text("✓ Pedir commit", style = MaterialTheme.typography.labelSmall) },
                    )
                    AssistChip(
                        onClick = {
                            onQuickPrompt("Haz commit de los cambios actuales usando conventional commits y haz git push.")
                        },
                        shape = RpShapes.pill,
                        colors = quickChipColors,
                        border = quickChipBorder,
                        label = { Text("↑ Commit + Push", style = MaterialTheme.typography.labelSmall) },
                    )
                    AssistChip(
                        onClick = {
                            onQuickPrompt("Revisa el git diff actual en busca de posibles bugs, regresiones o casos borde.")
                        },
                        shape = RpShapes.pill,
                        colors = quickChipColors,
                        border = quickChipBorder,
                        label = { Text("🔍 Revisar bugs", style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }

            // File Chips
            val activePath = selectedFile ?: files.firstOrNull()?.path
            val scrollState = rememberScrollState()
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(scrollState)
                        .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                files.forEach { file ->
                    val isSelected = file.path == activePath
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectFile(file.path) },
                        shape = RpShapes.pill,
                        colors =
                            FilterChipDefaults.filterChipColors(
                                containerColor = surfaces.idleCard,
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
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = file.path.substringAfterLast('/'),
                                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = monoFont),
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                )
                                Spacer(Modifier.width(5.dp))
                                if (file.additions > 0) {
                                    Text(
                                        text = "+${file.additions}",
                                        color = semantic.success,
                                        fontFamily = monoFont,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (file.deletions > 0) {
                                        Spacer(Modifier.width(3.dp))
                                    }
                                }
                                if (file.deletions > 0) {
                                    Text(
                                        text = "-${file.deletions}",
                                        color = semantic.danger,
                                        fontFamily = monoFont,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        },
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            val activeFile = files.find { it.path == activePath } ?: files.firstOrNull()
            if (activeFile != null) {
                // File action bar
                Surface(
                    shape = RpShapes.small,
                    color = surfaces.idleCard,
                    border = BorderStroke(1.dp, surfaces.hairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = activeFile.path,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val isDeleted =
                                activeFile.status.equals("deleted", ignoreCase = true) ||
                                    activeFile.status.equals("D", ignoreCase = true)
                            if (onDownloadFile != null && !isDeleted) {
                                val isDownloadingThis = downloadingFile == activeFile.path
                                OutlinedButton(
                                    onClick = { onDownloadFile(activeFile.path) },
                                    enabled = downloadingFile == null,
                                    shape = RpShapes.pill,
                                    border = BorderStroke(1.dp, surfaces.hairline),
                                    contentPadding = ButtonDefaults.TextButtonContentPadding,
                                    modifier = Modifier.height(32.dp),
                                ) {
                                    if (isDownloadingThis) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp,
                                        )
                                    } else {
                                        Icon(
                                            Icons.Filled.Download,
                                            contentDescription = "Descargar archivo",
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = if (isDownloadingThis) "Bajando…" else "Descargar",
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = { onRequestAdjustment(activeFile.path) },
                                shape = RpShapes.pill,
                                border = BorderStroke(1.dp, surfaces.hairline),
                                contentPadding = ButtonDefaults.TextButtonContentPadding,
                                modifier = Modifier.height(32.dp),
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.Comment,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    requestAdjustmentLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                            OutlinedButton(
                                onClick = { confirmDiscardFile = activeFile.path },
                                shape = RpShapes.pill,
                                colors =
                                    ButtonDefaults.outlinedButtonColors(
                                        contentColor = semantic.danger,
                                    ),
                                border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.50f)),
                                contentPadding = ButtonDefaults.TextButtonContentPadding,
                                modifier = Modifier.height(32.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    discardLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Diff viewer
                DiffFileContent(
                    file = activeFile,
                    onCommentHunk =
                        onCommentHunk?.let { handler ->
                            { hunkHeader ->
                                handler(activeFile.path, formatHunkCommentPrompt(activeFile.path, hunkHeader))
                            }
                        },
                )
            }
        }
    }

    // Confirmation dialog
    confirmDiscardFile?.let { path ->
        AlertDialog(
            onDismissRequest = { confirmDiscardFile = null },
            title = { Text(discardLabel) },
            text = { Text("¿Seguro que deseas descartar los cambios en '$path'?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDiscardFile = null
                        onDiscardFile(path)
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(discardLabel)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscardFile = null }) {
                    Text("Cancelar")
                }
            },
        )
    }
}

internal enum class DiffRowKind {
    ADDITION,
    DELETION,
    HUNK,
    CONTEXT,
}

internal data class DiffRow(
    val index: Int,
    val kind: DiffRowKind,
    val text: String,
)

internal fun parseDiffRows(patch: String): List<DiffRow> =
    patch.split("\n").mapIndexed { index, line ->
        val kind =
            when {
                line.startsWith("+") && !line.startsWith("+++") -> DiffRowKind.ADDITION
                line.startsWith("-") && !line.startsWith("---") -> DiffRowKind.DELETION
                line.startsWith("@@") -> DiffRowKind.HUNK
                else -> DiffRowKind.CONTEXT
            }
        DiffRow(index = index, kind = kind, text = line)
    }

private val HUNK_NEW_RANGE_REGEX = Regex("""@@\s+-\d+(?:,\d+)?\s+\+(\d+)(?:,(\d+))?\s+@@""")

/**
 * Parses the target (new-file) line range from a unified diff hunk header (`@@ -a,b +c,d @@`).
 * Returns a human-readable span like `"L42-L58"` or `"L42"`, or `null` when unavailable.
 */
internal fun parseHunkLineRange(hunkHeader: String): String? {
    val match = HUNK_NEW_RANGE_REGEX.find(hunkHeader) ?: return null
    val start = match.groupValues[1].toIntOrNull() ?: return null
    val count = match.groupValues.getOrNull(2)?.toIntOrNull() ?: 1
    if (start <= 0) return null
    return if (count <= 1) {
        "L$start"
    } else {
        val end = start + count - 1
        "L$start-L$end"
    }
}

/**
 * Formats a concise composer prompt prefix referencing a specific diff hunk.
 */
internal fun formatHunkCommentPrompt(
    filePath: String,
    hunkHeader: String,
): String {
    val range = parseHunkLineRange(hunkHeader)
    return if (range != null) {
        "En `$filePath` ($range): "
    } else {
        "En `$filePath`: "
    }
}

@Composable
private fun DiffFileContent(
    file: HostGitDiffFile,
    onCommentHunk: ((String) -> Unit)? = null,
) {
    val rows = remember(file.patch) { parseDiffRows(file.patch) }
    val horizontalScroll = rememberScrollState()
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    val bodySmall = MaterialTheme.typography.bodySmall
    val diffLineStyle =
        remember(bodySmall, monoFont) {
            bodySmall.copy(
                fontFamily = monoFont,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
    val addBgColor = semantic.success.copy(alpha = 0.13f)
    val delBgColor = semantic.danger.copy(alpha = 0.13f)
    val hunkBgColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.32f)
    val hunkTextColor = MaterialTheme.colorScheme.primary
    val contextTextColor = MaterialTheme.colorScheme.onSurface

    Surface(
        shape = RpShapes.card,
        color = surfaces.insetBlock,
        border = BorderStroke(1.dp, surfaces.hairline),
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 120.dp, max = 460.dp),
    ) {
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(horizontalScroll)
                    .padding(vertical = 4.dp),
        ) {
            itemsIndexed(
                items = rows,
                key = { _, row -> row.index },
                contentType = { _, row -> row.kind },
            ) { _, row ->
                val bg =
                    when (row.kind) {
                        DiffRowKind.ADDITION -> addBgColor
                        DiffRowKind.DELETION -> delBgColor
                        DiffRowKind.HUNK -> hunkBgColor
                        DiffRowKind.CONTEXT -> Color.Transparent
                    }
                val textColor =
                    when (row.kind) {
                        DiffRowKind.ADDITION -> semantic.success
                        DiffRowKind.DELETION -> semantic.danger
                        DiffRowKind.HUNK -> hunkTextColor
                        DiffRowKind.CONTEXT -> contextTextColor
                    }

                val isCommentableHunk = row.kind == DiffRowKind.HUNK && onCommentHunk != null
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .background(bg)
                            .then(
                                if (isCommentableHunk) {
                                    Modifier.clickable { onCommentHunk.invoke(row.text) }
                                } else {
                                    Modifier
                                },
                            ).padding(horizontal = 8.dp, vertical = if (isCommentableHunk) 4.dp else 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isCommentableHunk) {
                        Surface(
                            shape = RpShapes.pill,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                        ) {
                            Text(
                                text = "Comentar",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
                            )
                        }
                    }
                    Text(
                        text = row.text,
                        style = diffLineStyle,
                        color = textColor,
                    )
                }
            }
        }
    }
}
