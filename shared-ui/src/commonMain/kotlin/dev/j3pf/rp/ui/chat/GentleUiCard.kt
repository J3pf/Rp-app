package dev.j3pf.rp.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.j3pf.rp.chat.ChecklistItem
import dev.j3pf.rp.chat.FormField
import dev.j3pf.rp.chat.GentleUiSpec
import dev.j3pf.rp.chat.GentleUiSurface
import dev.j3pf.rp.chat.ReviewFile
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpSemanticColors
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Provides a chat send callback for interactive `gentle_ui` cards (checklist / form). */
val LocalGentleUiActionHandler = staticCompositionLocalOf<((String) -> Unit)?> { null }

internal fun formatChecklistReply(
    title: String,
    items: List<ChecklistItem>,
    overrides: Map<String, Boolean>,
): String =
    buildString {
        appendLine("[Checklist: $title]")

        fun appendItems(
            list: List<ChecklistItem>,
            indent: String,
        ) {
            for (item in list) {
                val checked = overrides[item.id] ?: (item.status == "done")
                appendLine("$indent- [${if (checked) "x" else " "}] ${item.label}")
                if (item.children.isNotEmpty()) appendItems(item.children, "$indent  ")
            }
        }
        appendItems(items, "")
    }.trimEnd()

internal fun isBooleanFormField(field: FormField): Boolean {
    if (field.options.isNotEmpty()) return false
    val lowerType = field.type.lowercase()
    return lowerType == "boolean" || lowerType == "checkbox" || lowerType == "toggle"
}

internal fun isMultiSelectFormField(field: FormField): Boolean {
    val lowerType = field.type.lowercase()
    return lowerType == "multiselect" ||
        lowerType == "multi-select" ||
        lowerType == "checkboxes" ||
        (field.options.isNotEmpty() && lowerType == "checkbox")
}

internal fun findMissingRequiredFormField(
    fields: List<FormField>,
    values: Map<String, String>,
): FormField? =
    fields.firstOrNull { f ->
        val effective = values[f.id]?.trim().orEmpty().ifEmpty { if (isBooleanFormField(f)) "No" else "" }
        f.required && effective.isEmpty()
    }

internal fun formatFormReply(
    title: String,
    fields: List<FormField>,
    values: Map<String, String>,
): String =
    buildString {
        appendLine("[Formulario: $title]")
        for (field in fields) {
            val v = values[field.id]?.trim().orEmpty().ifEmpty { if (isBooleanFormField(field)) "No" else "" }
            if (v.isNotEmpty()) {
                appendLine("- ${field.label}: $v")
            }
        }
    }.trimEnd()

private class ChecklistUiState(
    val overrides: MutableMap<String, Boolean>,
    sent: Boolean = false,
) {
    var sent by mutableStateOf(sent)
}

private class FormUiState(
    val values: MutableMap<String, String>,
    submitted: Boolean = false,
    missingRequired: String? = null,
) {
    var submitted by mutableStateOf(submitted)
    var missingRequired by mutableStateOf(missingRequired)
}

private val ChartPalette =
    listOf(
        Color(0xFF60A5FA),
        Color(0xFFF472B6),
        Color(0xFF34D399),
        Color(0xFFFBBF24),
        Color(0xFFA78BFA),
        Color(0xFFFB7185),
    )

@Composable
internal fun GentleUiCard(
    surface: GentleUiSurface,
    spacingMode: String = "normal",
    modifier: Modifier = Modifier,
) {
    val onSendAction = LocalGentleUiActionHandler.current
    var expanded by rememberSaveable(surface.id, surface.version) { mutableStateOf(!surface.closed) }
    var fullscreen by remember { mutableStateOf(false) }
    val checklistState = remember(surface.id, surface.version) { ChecklistUiState(mutableStateMapOf()) }
    val formState = remember(surface.id, surface.version) { FormUiState(mutableStateMapOf()) }

    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current
    val vPad =
        when (spacingMode) {
            "compact" -> 3.dp
            "spacious" -> 8.dp
            else -> 5.dp
        }

    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(vertical = vPad),
        shape = RpShapes.card,
        color = if (surface.closed) surfaces.idleCard else surfaces.activeCard,
        border =
            if (surface.closed) {
                BorderStroke(1.dp, surfaces.hairline)
            } else {
                BorderStroke(1.dp, Brush.verticalGradient(listOf(surfaces.topHighlight, surfaces.hairline)))
            },
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            GentleUiHeader(
                surface = surface,
                expanded = expanded,
                onToggleExpanded = { expanded = !expanded },
                onOpenFullscreen = { fullscreen = true },
            )
            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    HorizontalDivider(color = surfaces.hairline)
                    Spacer(Modifier.height(8.dp))
                    GentleUiBody(
                        surface = surface,
                        compact = true,
                        checklistState = checklistState,
                        formState = formState,
                        onOpenFullscreen = { fullscreen = true },
                        onSendAction = if (surface.closed) null else onSendAction,
                    )
                }
            }
        }
    }

    if (fullscreen) {
        Dialog(
            onDismissRequest = { fullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier.fillMaxSize().padding(12.dp),
                shape = RpShapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, surfaces.hairline),
            ) {
                Column(modifier = Modifier.fillMaxSize().padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GentleUiKindBadge(surface.kind)
                        Text(
                            text = surface.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "v${surface.version}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        IconButton(onClick = { fullscreen = false }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = "Cerrar")
                        }
                    }
                    HorizontalDivider(
                        color = surfaces.hairline,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                    Box(
                        modifier =
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                    ) {
                        GentleUiBody(
                            surface = surface,
                            compact = false,
                            checklistState = checklistState,
                            formState = formState,
                            onOpenFullscreen = {},
                            onSendAction = if (surface.closed) null else onSendAction,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GentleUiHeader(
    surface: GentleUiSurface,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onOpenFullscreen: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onToggleExpanded)
                .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GentleUiKindBadge(surface.kind)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = surface.title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            gentleUiSubtitle(surface)?.let { sub ->
                Text(
                    text = sub,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val surfaces = MaterialTheme.colorScheme.rpSurfaces
        val monoFont = LocalRpMonoFontFamily.current
        if (surface.closed) {
            Surface(
                shape = RpShapes.extraSmall,
                color = surfaces.insetBlock,
                border = BorderStroke(1.dp, surfaces.hairline),
            ) {
                Text(
                    text = "Cerrada",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        } else {
            Text(
                text = "v${surface.version}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            IconButton(onClick = onOpenFullscreen, modifier = Modifier.size(28.dp)) {
                Icon(
                    imageVector = Icons.Filled.OpenInFull,
                    contentDescription = "Expandir",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            text = if (expanded) "▾" else "▸",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun GentleUiKindBadge(kind: String) {
    val label =
        when (kind) {
            "checklist" -> "CHECKLIST"
            "table" -> "TABLA"
            "chart" -> "GRÁFICO"
            "kanban" -> "KANBAN"
            "review" -> "REVIEW"
            "timeline" -> "TIMELINE"
            "form" -> "FORM"
            "diagram" -> "DIAGRAMA"
            "sequence" -> "SECUENCIA"
            "erd" -> "ERD"
            "state" -> "ESTADOS"
            "html" -> "HTML"
            else -> kind.uppercase().take(10)
        }
    val monoFont = LocalRpMonoFontFamily.current
    Surface(
        shape = RpShapes.extraSmall,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

internal fun gentleUiSubtitle(surface: GentleUiSurface): String? =
    when (val spec = surface.spec) {
        is GentleUiSpec.Checklist -> "${spec.doneCount}/${spec.totalCount} completadas"
        is GentleUiSpec.Table -> "${spec.rows.size} filas · ${spec.columns.size} columnas"
        is GentleUiSpec.Chart ->
            buildString {
                append(spec.chartType.uppercase())
                append(" · ${spec.series.size} series")
                spec.unit?.takeIf { it.isNotBlank() }?.let { append(" ($it)") }
            }
        is GentleUiSpec.Kanban -> "${spec.cards.size} tarjetas · ${spec.columns.size} columnas"
        is GentleUiSpec.Review -> "${spec.files.size} archivos · +${spec.addedLines} -${spec.deletedLines}"
        is GentleUiSpec.Timeline -> "${spec.tasks.size} tareas"
        is GentleUiSpec.Form -> "${spec.fields.size} campos"
        is GentleUiSpec.Outline -> spec.summary ?: "${spec.sections.size} secciones"
        is GentleUiSpec.Generic -> spec.summary
    }

@Composable
private fun GentleUiBody(
    surface: GentleUiSurface,
    compact: Boolean,
    checklistState: ChecklistUiState,
    formState: FormUiState,
    onOpenFullscreen: () -> Unit,
    onSendAction: ((String) -> Unit)? = null,
) {
    when (val spec = surface.spec) {
        is GentleUiSpec.Checklist ->
            ChecklistBody(
                title = surface.title,
                spec = spec,
                state = checklistState,
                compact = compact,
                onOpenFullscreen = onOpenFullscreen,
                onSendAction = onSendAction,
            )
        is GentleUiSpec.Table -> TableBody(spec, compact, onOpenFullscreen)
        is GentleUiSpec.Chart -> ChartBody(spec, compact)
        is GentleUiSpec.Kanban -> KanbanBody(spec, compact)
        is GentleUiSpec.Review -> ReviewBody(spec, compact, onOpenFullscreen)
        is GentleUiSpec.Timeline -> TimelineBody(spec, compact)
        is GentleUiSpec.Form ->
            FormBody(
                title = surface.title,
                spec = spec,
                state = formState,
                onSendAction = onSendAction,
            )
        is GentleUiSpec.Outline -> OutlineBody(spec, compact)
        is GentleUiSpec.Generic ->
            Text(
                text = spec.summary ?: "Superficie ${surface.kind}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
    }
}

@Composable
private fun ChecklistBody(
    title: String,
    spec: GentleUiSpec.Checklist,
    state: ChecklistUiState,
    compact: Boolean,
    onOpenFullscreen: () -> Unit,
    onSendAction: ((String) -> Unit)?,
) {
    val overrides = state.overrides

    fun countItems(list: List<ChecklistItem>): Pair<Int, Int> {
        var t = 0
        var d = 0
        for (item in list) {
            t += 1
            val isDone = overrides[item.id] ?: (item.status == "done")
            if (isDone) d += 1
            if (item.children.isNotEmpty()) {
                val (ct, cd) = countItems(item.children)
                t += ct
                d += cd
            }
        }
        return t to d
    }

    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val (total, done) = countItems(spec.items)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (total > 0) {
            val progress = done.toFloat() / total.toFloat()
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = if (done == total) semantic.success else MaterialTheme.colorScheme.primary,
                trackColor = surfaces.hairline,
            )
        }
        val visible = if (compact) spec.items.take(12) else spec.items
        for (item in visible) {
            ChecklistItemRow(
                item = item,
                depth = 0,
                overrides = overrides,
                interactive = onSendAction != null,
                onToggle = { id, currentDone ->
                    overrides[id] = !currentDone
                    state.sent = false
                },
            )
        }
        if (compact && spec.items.size > visible.size) {
            Text(
                text = "+${spec.items.size - visible.size} más (toca para expandir)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable(onClick = onOpenFullscreen),
            )
        }
        if (onSendAction != null && overrides.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = {
                        onSendAction(formatChecklistReply(title, spec.items, overrides))
                        state.sent = true
                    },
                    shape = RpShapes.pill,
                    border = BorderStroke(1.dp, surfaces.hairline),
                ) {
                    Text(if (state.sent) "Estado enviado ✓" else "Enviar estado al chat")
                }
            }
        }
    }
}

@Composable
private fun ChecklistItemRow(
    item: ChecklistItem,
    depth: Int,
    overrides: Map<String, Boolean>,
    interactive: Boolean,
    onToggle: (id: String, currentDone: Boolean) -> Unit,
) {
    val effectiveDone = overrides[item.id] ?: (item.status == "done")
    val effectiveStatus =
        when {
            overrides.containsKey(item.id) -> if (effectiveDone) "done" else "pending"
            else -> item.status
        }
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val (glyph, tint) =
        when (effectiveStatus) {
            "done" -> "✓" to semantic.success
            "running" -> "●" to semantic.working
            "failed" -> "✕" to semantic.danger
            "skipped" -> "↷" to MaterialTheme.colorScheme.onSurfaceVariant
            else -> "○" to MaterialTheme.colorScheme.onSurfaceVariant
        }
    Column(modifier = Modifier.fillMaxWidth().padding(start = (depth * 14).dp)) {
        Row(
            modifier =
                if (interactive) {
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onToggle(item.id, effectiveDone) }
                        .padding(vertical = 2.dp)
                } else {
                    Modifier.fillMaxWidth()
                },
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = glyph,
                color = tint,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.bodySmall,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.label,
                    style = MaterialTheme.typography.bodySmall,
                    color =
                        if (effectiveStatus == "done" || effectiveStatus == "skipped") {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    textDecoration = if (effectiveStatus == "done") TextDecoration.LineThrough else TextDecoration.None,
                )
                item.note?.takeIf { it.isNotBlank() }?.let { note ->
                    Text(
                        text = note,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        for (child in item.children) {
            Spacer(Modifier.height(3.dp))
            ChecklistItemRow(
                item = child,
                depth = depth + 1,
                overrides = overrides,
                interactive = interactive,
                onToggle = onToggle,
            )
        }
    }
}

@Composable
private fun TableBody(
    spec: GentleUiSpec.Table,
    compact: Boolean,
    onOpenFullscreen: () -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val visibleRows = if (compact) spec.rows.take(10) else spec.rows
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            Column {
                Row(
                    modifier =
                        Modifier
                            .clip(RpShapes.extraSmall)
                            .background(surfaces.insetBlock)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    for (col in spec.columns) {
                        Text(
                            text = col.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = if (col.align == "right") TextAlign.End else TextAlign.Start,
                            modifier = Modifier.widthIn(min = 76.dp, max = 180.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                visibleRows.forEachIndexed { idx, row ->
                    val bg =
                        if (idx % 2 == 1) {
                            surfaces.idleCard.copy(alpha = 0.65f)
                        } else {
                            Color.Transparent
                        }
                    Row(
                        modifier = Modifier.background(bg).padding(horizontal = 8.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (col in spec.columns) {
                            val cellText = row.cells[col.key].orEmpty()
                            if (col.type == "status" && cellText.isNotBlank()) {
                                val badgeColor = statusPillColor(cellText, semantic, MaterialTheme.colorScheme.primary)
                                Box(modifier = Modifier.widthIn(min = 76.dp, max = 180.dp)) {
                                    Surface(
                                        shape = RpShapes.extraSmall,
                                        color = badgeColor.copy(alpha = 0.16f),
                                    ) {
                                        Text(
                                            text = cellText,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = badgeColor,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            } else {
                                Text(
                                    text = cellText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = if (col.align == "right") TextAlign.End else TextAlign.Start,
                                    modifier = Modifier.widthIn(min = 76.dp, max = 180.dp),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (compact && spec.rows.size > visibleRows.size) {
            Text(
                text = "+${spec.rows.size - visibleRows.size} filas más (toca para expandir)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable(onClick = onOpenFullscreen),
            )
        }
    }
}

private fun statusPillColor(
    raw: String,
    semantic: RpSemanticColors,
    defaultColor: Color,
): Color {
    val norm = raw.trim().lowercase()
    return when {
        norm in setOf("ok", "pass", "passing", "passed", "done", "success", "active", "green", "healthy") -> semantic.success
        norm in setOf("fail", "failing", "failed", "error", "broken", "red", "critical") -> semantic.danger
        norm in setOf("warn", "warning", "flaky", "pending", "running", "yellow", "degraded") -> semantic.warning
        else -> defaultColor
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChartBody(
    spec: GentleUiSpec.Chart,
    compact: Boolean,
) {
    val chartHeight = if (compact) 150.dp else 220.dp
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
    val allValues = spec.series.flatMap { it.values }.filter { it.isFinite() }
    val maxVal = max(allValues.maxOfOrNull { it } ?: 1.0, 0.0)
    val minVal = allValues.minOrNull()?.coerceAtMost(0.0) ?: 0.0
    val rawSpan = maxVal - minVal
    val span = if (rawSpan.isFinite() && rawSpan > 1e-6) rawSpan else 1.0
    val normalizeRatio: (Double) -> Float = { v ->
        if (!v.isFinite()) {
            1f
        } else {
            val r = (maxVal - v) / span
            if (r.isFinite()) r.toFloat().coerceIn(0f, 1f) else 0.5f
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (spec.chartType == "pie" || spec.chartType == "donut") {
            val slices =
                if (spec.series.size == 1 && spec.series[0].values.size > 1) {
                    spec.series[0].values.mapIndexed { idx, v ->
                        val safe = if (v.isFinite() && v > 0.0) v else 0.0
                        (spec.labels.getOrNull(idx)?.ifBlank { null } ?: "Slice ${idx + 1}") to safe
                    }
                } else {
                    spec.series.map { s ->
                        val safeSum = s.values.filter { it.isFinite() && it > 0.0 }.sum()
                        s.name to if (safeSum.isFinite()) safeSum else 0.0
                    }
                }
            val totalSum = slices.sumOf { it.second }
            val total = if (totalSum.isFinite() && totalSum > 1e-6) totalSum else 1.0
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Canvas(modifier = Modifier.size(if (compact) 116.dp else 160.dp)) {
                    var startAngle = -90f
                    val diameter = size.minDimension
                    val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
                    val strokeWidth = if (spec.chartType == "donut") diameter * 0.24f else 0f
                    slices.forEachIndexed { idx, (_, value) ->
                        val sweepRaw = (value / total * 360.0)
                        val sweep = if (sweepRaw.isFinite()) sweepRaw.toFloat().coerceIn(0f, 360f) else 0f
                        val color = ChartPalette[idx % ChartPalette.size]
                        if (spec.chartType == "donut") {
                            drawArc(
                                color = color,
                                startAngle = startAngle,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = Offset(topLeft.x + strokeWidth / 2f, topLeft.y + strokeWidth / 2f),
                                size = Size(diameter - strokeWidth, diameter - strokeWidth),
                                style = Stroke(width = strokeWidth),
                            )
                        } else {
                            drawArc(
                                color = color,
                                startAngle = startAngle,
                                sweepAngle = sweep,
                                useCenter = true,
                                topLeft = topLeft,
                                size = Size(diameter, diameter),
                            )
                        }
                        startAngle += sweep
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    slices.forEachIndexed { idx, (name, value) ->
                        val pctRatio = (value / total) * 100.0
                        val pct = if (pctRatio.isFinite()) pctRatio.roundToInt().coerceIn(0, 100) else 0
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(ChartPalette[idx % ChartPalette.size]),
                            )
                            Text(
                                text = "$name: ${formatChartNumber(value)}${spec.unit.orEmpty()} ($pct%)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        } else {
            val pointCount = max(spec.labels.size, spec.series.maxOfOrNull { it.values.size } ?: 0).coerceAtLeast(1)
            Canvas(modifier = Modifier.fillMaxWidth().height(chartHeight)) {
                val padTop = 10f
                val padBottom = 10f
                val usableHeight = (size.height - padTop - padBottom).coerceAtLeast(1f)
                val zeroY = padTop + normalizeRatio(0.0) * usableHeight

                for (i in 0..3) {
                    val y = padTop + usableHeight * (i / 3f)
                    drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                }

                if (spec.chartType == "line") {
                    spec.series.forEachIndexed { sIdx, series ->
                        val color = ChartPalette[sIdx % ChartPalette.size]
                        val path = Path()
                        series.values.forEachIndexed { pIdx, v ->
                            val x =
                                if (pointCount == 1) {
                                    size.width / 2f
                                } else {
                                    (pIdx.toFloat() / (pointCount - 1).toFloat()) * size.width
                                }
                            val y = padTop + normalizeRatio(v) * usableHeight
                            if (pIdx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                            drawCircle(color = color, radius = 4f, center = Offset(x, y))
                        }
                        drawPath(
                            path = path,
                            color = color,
                            style = Stroke(width = 3f, cap = StrokeCap.Round),
                        )
                    }
                } else {
                    val seriesCount = spec.series.size.coerceAtLeast(1)
                    val groupWidth = size.width / pointCount.toFloat()
                    val innerWidth = groupWidth * 0.72f
                    val barWidth = (innerWidth / seriesCount.toFloat()).coerceAtLeast(3f)
                    val startOffset = (groupWidth - innerWidth) / 2f

                    for (pIdx in 0 until pointCount) {
                        spec.series.forEachIndexed { sIdx, series ->
                            val v = series.values.getOrNull(pIdx) ?: return@forEachIndexed
                            val yVal = padTop + normalizeRatio(v) * usableHeight
                            val top = minOf(yVal, zeroY)
                            val h = abs(zeroY - yVal).coerceAtLeast(2f)
                            val left = pIdx * groupWidth + startOffset + sIdx * barWidth
                            drawRect(
                                color = ChartPalette[sIdx % ChartPalette.size],
                                topLeft = Offset(left, top),
                                size = Size((barWidth - 2f).coerceAtLeast(2f), h),
                            )
                        }
                    }
                }
            }
            if (spec.labels.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val step = max(1, spec.labels.size / 6)
                    spec.labels.forEachIndexed { idx, label ->
                        if (idx % step == 0 || idx == spec.labels.lastIndex) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                spec.series.forEachIndexed { idx, series ->
                    val latest = series.values.lastOrNull()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(ChartPalette[idx % ChartPalette.size]),
                        )
                        Text(
                            text =
                                buildString {
                                    append(series.name)
                                    if (latest != null) {
                                        append(": ")
                                        append(formatChartNumber(latest))
                                        spec.unit?.let { append(it) }
                                    }
                                },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

internal fun formatChartNumber(v: Double): String {
    if (!v.isFinite()) return "0"
    if (abs(v) >= 1e12) return v.toString()
    val asLong = v.toLong()
    return if (v == asLong.toDouble()) {
        asLong.toString()
    } else {
        val scaled = v * 10.0
        if (scaled.isFinite() && abs(scaled) < Int.MAX_VALUE) {
            (scaled.roundToInt() / 10.0).toString()
        } else {
            asLong.toString()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KanbanBody(
    spec: GentleUiSpec.Kanban,
    compact: Boolean,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (col in spec.columns) {
            val cards = spec.cards.filter { it.column == col.id }
            val visibleCards = if (compact) cards.take(6) else cards
            Surface(
                shape = RpShapes.small,
                color = surfaces.idleCard,
                border = BorderStroke(1.dp, surfaces.hairline),
                modifier = Modifier.width(196.dp),
            ) {
                Column(
                    modifier = Modifier.padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = col.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        val colLimit = col.limit
                        val countLabel = colLimit?.let { "${cards.size}/$it" } ?: "${cards.size}"
                        Text(
                            text = countLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                            color =
                                if (colLimit != null && cards.size > colLimit) {
                                    semantic.danger
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                        )
                    }
                    for (card in visibleCards) {
                        Surface(
                            shape = RpShapes.extraSmall,
                            color = surfaces.activeCard,
                            border = BorderStroke(1.dp, surfaces.hairline),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = card.title,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                card.description?.takeIf { it.isNotBlank() }?.let { desc ->
                                    Text(
                                        text = desc,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (card.tags.isNotEmpty()) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        for (tag in card.tags.take(4)) {
                                            Surface(
                                                shape = RpShapes.extraSmall,
                                                color = surfaces.insetBlock,
                                                border = BorderStroke(1.dp, surfaces.hairline),
                                            ) {
                                                Text(
                                                    text = tag,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (compact && cards.size > visibleCards.size) {
                        Text(
                            text = "+${cards.size - visibleCards.size} más",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewBody(
    spec: GentleUiSpec.Review,
    compact: Boolean,
    onOpenFullscreen: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        spec.summary?.takeIf { it.isNotBlank() }?.let { summary ->
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        val visibleFiles = if (compact) spec.files.take(3) else spec.files
        for (file in visibleFiles) {
            ReviewFileBlock(file = file, compact = compact)
        }
        if (compact && spec.files.size > visibleFiles.size) {
            Text(
                text = "+${spec.files.size - visibleFiles.size} archivos más (toca para expandir)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable(onClick = onOpenFullscreen),
            )
        }
    }
}

@Composable
private fun ReviewFileBlock(
    file: ReviewFile,
    compact: Boolean,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    val addBg = semantic.success.copy(alpha = 0.14f)
    val delBg = semantic.danger.copy(alpha = 0.14f)
    val adds = file.hunks.sumOf { h -> h.lines.count { it.kind == "add" } }
    val dels = file.hunks.sumOf { h -> h.lines.count { it.kind == "del" } }
    Surface(
        shape = RpShapes.small,
        color = surfaces.insetBlock,
        border = BorderStroke(1.dp, surfaces.hairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = file.path,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = monoFont,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "+$adds",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = monoFont,
                        fontWeight = FontWeight.SemiBold,
                        color = semantic.success,
                    )
                    Text(
                        text = "-$dels",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = monoFont,
                        fontWeight = FontWeight.SemiBold,
                        color = semantic.danger,
                    )
                }
            }
            val visibleHunks = if (compact) file.hunks.take(2) else file.hunks
            for (hunk in visibleHunks) {
                hunk.header?.takeIf { it.isNotBlank() }?.let { header ->
                    Text(
                        text = "@@ $header",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = monoFont,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val visibleLines = if (compact) hunk.lines.take(12) else hunk.lines
                Box(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    Column {
                        for (line in visibleLines) {
                            val (prefix, bg, fg) =
                                when (line.kind) {
                                    "add" -> Triple("+", addBg, semantic.success)
                                    "del" -> Triple("-", delBg, semantic.danger)
                                    else -> Triple(" ", Color.Transparent, MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            Text(
                                text = "$prefix${line.text}",
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 15.sp),
                                fontFamily = monoFont,
                                color = fg,
                                modifier = Modifier.background(bg).padding(horizontal = 4.dp, vertical = 1.dp),
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineBody(
    spec: GentleUiSpec.Timeline,
    compact: Boolean,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    val visible = if (compact) spec.tasks.take(8) else spec.tasks
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (task in visible) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (task.milestone) "◆ ${task.label}" else task.label,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val range =
                        listOfNotNull(task.start, task.end?.takeIf { it != task.start }).joinToString(" → ")
                    if (range.isNotBlank()) {
                        Text(
                            text = range,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                task.progress?.let { pct ->
                    LinearProgressIndicator(
                        progress = { pct / 100f },
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                        color = if (pct >= 100) semantic.success else MaterialTheme.colorScheme.primary,
                        trackColor = surfaces.hairline,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormBody(
    title: String,
    spec: GentleUiSpec.Form,
    state: FormUiState,
    onSendAction: ((String) -> Unit)?,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current
    val chipColors =
        FilterChipDefaults.filterChipColors(
            containerColor = surfaces.activeCard,
            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f),
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    val values = state.values

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (field in spec.fields) {
            val lowerType = field.type.lowercase()
            val isBool = isBooleanFormField(field)
            val isMulti = isMultiSelectFormField(field)

            Surface(
                shape = RpShapes.small,
                color = surfaces.idleCard,
                border = BorderStroke(1.dp, surfaces.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (field.required) "${field.label} *" else field.label,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        if (isBool && onSendAction != null) {
                            val checked = values[field.id] == "Sí"
                            Switch(
                                checked = checked,
                                onCheckedChange = {
                                    values[field.id] = if (it) "Sí" else "No"
                                    state.submitted = false
                                    state.missingRequired = null
                                },
                            )
                        } else {
                            Text(
                                text = field.type,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (field.options.isNotEmpty()) {
                        val selectedSet =
                            remember(values[field.id]) {
                                values[field.id]
                                    ?.split(", ")
                                    ?.map { it.trim() }
                                    ?.filter { it.isNotEmpty() }
                                    ?.toSet()
                                    .orEmpty()
                            }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            for (opt in field.options) {
                                val selected = opt in selectedSet
                                if (onSendAction != null) {
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            if (isMulti) {
                                                val next =
                                                    if (selected) selectedSet - opt else selectedSet + opt
                                                values[field.id] = next.joinToString(", ")
                                            } else {
                                                values[field.id] = if (selected) "" else opt
                                            }
                                            state.submitted = false
                                            state.missingRequired = null
                                        },
                                        shape = RpShapes.pill,
                                        colors = chipColors,
                                        border =
                                            if (selected) {
                                                BorderStroke(
                                                    1.dp,
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.60f),
                                                )
                                            } else {
                                                BorderStroke(1.dp, surfaces.hairline)
                                            },
                                        label = { Text(opt, style = MaterialTheme.typography.labelSmall) },
                                    )
                                } else {
                                    Surface(
                                        shape = RpShapes.extraSmall,
                                        color = surfaces.insetBlock,
                                        border = BorderStroke(1.dp, surfaces.hairline),
                                    ) {
                                        Text(
                                            text = opt,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                    } else if (!isBool && onSendAction != null) {
                        OutlinedTextField(
                            value = values[field.id].orEmpty(),
                            onValueChange = {
                                values[field.id] = it
                                state.submitted = false
                                state.missingRequired = null
                            },
                            placeholder = { Text(field.label, style = MaterialTheme.typography.bodySmall) },
                            shape = RpShapes.small,
                            singleLine = lowerType != "textarea",
                            maxLines = if (lowerType == "textarea") 4 else 1,
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        val validationError = state.missingRequired
        if (!validationError.isNullOrBlank()) {
            Text(
                text = validationError,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        if (onSendAction != null && spec.fields.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Button(
                    shape = RpShapes.pill,
                    onClick = {
                        val missing = findMissingRequiredFormField(spec.fields, values)
                        if (missing != null) {
                            state.missingRequired = "Completa el campo obligatorio: ${missing.label}"
                            return@Button
                        }
                        val formatted = formatFormReply(title, spec.fields, values)
                        if (formatted.lines().size <= 1) {
                            state.missingRequired = "Completa al menos un campo antes de enviar"
                            return@Button
                        }
                        state.missingRequired = null
                        onSendAction(formatted)
                        state.submitted = true
                    },
                ) {
                    Text(if (state.submitted) "Enviado ✓" else "Enviar formulario")
                }
            }
        }
    }
}

@Composable
private fun OutlineBody(
    spec: GentleUiSpec.Outline,
    compact: Boolean,
) {
    val monoFont = LocalRpMonoFontFamily.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        spec.summary?.takeIf { it.isNotBlank() }?.let { summary ->
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val visibleSections = if (compact) spec.sections.take(4) else spec.sections
        for (section in visibleSections) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = section.heading,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                val visibleItems = if (compact) section.items.take(8) else section.items
                for (item in visibleItems) {
                    Text(
                        text = "• $item",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = monoFont,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                if (compact && section.items.size > visibleItems.size) {
                    Text(
                        text = "+${section.items.size - visibleItems.size} más",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}
