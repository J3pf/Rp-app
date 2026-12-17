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
import androidx.compose.ui.graphics.PathEffect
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
import dev.j3pf.rp.chat.ReviewHunk
import dev.j3pf.rp.chat.SequenceParticipant
import dev.j3pf.rp.chat.buildChecklistRunEvent
import dev.j3pf.rp.chat.buildChecklistToggleEvent
import dev.j3pf.rp.chat.buildFormSubmitEvent
import dev.j3pf.rp.chat.buildKanbanMoveEvent
import dev.j3pf.rp.chat.buildReviewDecisionsEvent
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

private class ReviewUiState(
    val decisions: MutableMap<String, String?>,
    val comments: MutableMap<String, String>,
    sent: Boolean = false,
) {
    var sent by mutableStateOf(sent)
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
    val formState =
        remember(surface.id, surface.version) {
            val initialValues = mutableStateMapOf<String, String>()
            val formSpec = surface.spec as? GentleUiSpec.Form
            if (formSpec != null) {
                for (field in formSpec.fields) {
                    val preset = formSpec.values[field.id] ?: field.defaultValue
                    if (!preset.isNullOrBlank()) {
                        initialValues[field.id] =
                            if (isBooleanFormField(field)) {
                                if (preset.equals("true", ignoreCase = true) || preset.equals("sí", ignoreCase = true)) "Sí" else "No"
                            } else {
                                preset
                            }
                    }
                }
            }
            FormUiState(initialValues, submitted = formSpec?.submitted == true)
        }
    val reviewState =
        remember(surface.id, surface.version) {
            val initialDecisions = mutableStateMapOf<String, String?>()
            val initialComments = mutableStateMapOf<String, String>()
            val revSpec = surface.spec as? GentleUiSpec.Review
            if (revSpec != null) {
                for (file in revSpec.files) {
                    for (hunk in file.hunks) {
                        hunk.decision?.let { initialDecisions[hunk.id] = it }
                        hunk.note?.takeIf { it.isNotBlank() }?.let { initialComments[hunk.id] = it }
                    }
                }
            }
            ReviewUiState(initialDecisions, initialComments)
        }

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
                        reviewState = reviewState,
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
                            reviewState = reviewState,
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
        is GentleUiSpec.Review ->
            buildString {
                append("${spec.files.size} archivos · +${spec.addedLines} -${spec.deletedLines}")
                if (spec.totalHunks > 0 && spec.decidedHunks > 0) {
                    append(" · ${spec.decidedHunks}/${spec.totalHunks} decididos")
                }
            }
        is GentleUiSpec.Timeline -> "${spec.tasks.size} tareas"
        is GentleUiSpec.Form -> "${spec.fields.size} campos"
        is GentleUiSpec.Diagram -> "${spec.direction} · ${spec.nodes.size} nodos · ${spec.edges.size} conexiones"
        is GentleUiSpec.Sequence -> "${spec.participants.size} actores · ${spec.messages.size} mensajes"
        is GentleUiSpec.Erd -> "${spec.tables.size} tablas"
        is GentleUiSpec.StateMachine ->
            spec.current?.let { "Actual: $it · ${spec.states.size} estados" }
                ?: "${spec.states.size} estados · ${spec.transitions.size} transiciones"
        is GentleUiSpec.Html -> "Vista HTML (~${((spec.html.length + 512) / 1024).coerceAtLeast(1)} KB)"
        is GentleUiSpec.Outline -> spec.summary ?: "${spec.sections.size} secciones"
        is GentleUiSpec.Generic -> spec.summary
    }

@Composable
private fun GentleUiBody(
    surface: GentleUiSurface,
    compact: Boolean,
    checklistState: ChecklistUiState,
    formState: FormUiState,
    reviewState: ReviewUiState,
    onOpenFullscreen: () -> Unit,
    onSendAction: ((String) -> Unit)? = null,
) {
    when (val spec = surface.spec) {
        is GentleUiSpec.Checklist ->
            ChecklistBody(
                surface = surface,
                spec = spec,
                state = checklistState,
                compact = compact,
                onOpenFullscreen = onOpenFullscreen,
                onSendAction = onSendAction,
            )
        is GentleUiSpec.Table -> TableBody(spec, compact, onOpenFullscreen)
        is GentleUiSpec.Chart -> ChartBody(spec, compact)
        is GentleUiSpec.Kanban ->
            KanbanBody(
                surface = surface,
                spec = spec,
                compact = compact,
                onSendAction = onSendAction,
            )
        is GentleUiSpec.Review ->
            ReviewBody(
                surface = surface,
                spec = spec,
                state = reviewState,
                compact = compact,
                onOpenFullscreen = onOpenFullscreen,
                onSendAction = onSendAction,
            )
        is GentleUiSpec.Timeline -> TimelineBody(spec, compact)
        is GentleUiSpec.Form ->
            FormBody(
                surface = surface,
                spec = spec,
                state = formState,
                onSendAction = onSendAction,
            )
        is GentleUiSpec.Diagram -> DiagramBody(spec, compact)
        is GentleUiSpec.Sequence -> SequenceBody(spec, compact)
        is GentleUiSpec.Erd -> ErdBody(spec, compact)
        is GentleUiSpec.StateMachine -> StateMachineBody(spec, compact)
        is GentleUiSpec.Html -> SandboxedHtmlPreview(html = spec.html, css = spec.css, compact = compact)
        is GentleUiSpec.Outline -> OutlineBody(spec, compact)
        is GentleUiSpec.Generic ->
            Text(
                text = spec.summary ?: "Superficie ${surface.kind}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChecklistBody(
    surface: GentleUiSurface,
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
        if (onSendAction != null && (overrides.isNotEmpty() || spec.isRunPlan)) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (spec.isRunPlan) {
                    val nextPending = spec.items.firstOrNull { (overrides[it.id] ?: (it.status == "done")).not() }
                    OutlinedButton(
                        onClick = { onSendAction(buildChecklistRunEvent(surface, mode = "next", itemId = nextPending?.id)) },
                        shape = RpShapes.pill,
                        border = BorderStroke(1.dp, surfaces.hairline),
                    ) {
                        Text("Siguiente")
                    }
                    Button(
                        onClick = { onSendAction(buildChecklistRunEvent(surface, mode = "all", itemId = nextPending?.id)) },
                        shape = RpShapes.pill,
                    ) {
                        Text("Ejecutar plan")
                    }
                    OutlinedButton(
                        onClick = { onSendAction(buildChecklistRunEvent(surface, mode = "stop")) },
                        shape = RpShapes.pill,
                        border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.55f)),
                    ) {
                        Text("Detener", color = semantic.danger)
                    }
                }
                if (overrides.isNotEmpty()) {
                    OutlinedButton(
                        onClick = {
                            onSendAction(buildChecklistToggleEvent(surface, spec.items, overrides))
                            state.sent = true
                        },
                        shape = RpShapes.pill,
                        border = BorderStroke(1.dp, surfaces.hairline),
                    ) {
                        Text(if (state.sent) "Cambios enviados ✓" else "Aplicar cambios")
                    }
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
    surface: GentleUiSurface,
    spec: GentleUiSpec.Kanban,
    compact: Boolean,
    onSendAction: ((String) -> Unit)?,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    var expandedCardId by remember(surface.id, surface.version) { mutableStateOf<String?>(null) }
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
                border = BorderStroke(1.dp, if (col.starts) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else surfaces.hairline),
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
                            text = if (col.starts) "⚡ ${col.label}" else col.label,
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
                        val canMove = onSendAction != null && spec.columns.size > 1
                        val showMoves = canMove && expandedCardId == card.id
                        Surface(
                            shape = RpShapes.extraSmall,
                            color = surfaces.activeCard,
                            border = BorderStroke(1.dp, surfaces.hairline),
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (canMove) {
                                            Modifier.clickable {
                                                expandedCardId = if (expandedCardId == card.id) null else card.id
                                            }
                                        } else {
                                            Modifier
                                        },
                                    ),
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
                                if (showMoves) {
                                    HorizontalDivider(color = surfaces.hairline, modifier = Modifier.padding(vertical = 2.dp))
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        for (target in spec.columns) {
                                            if (target.id == col.id) continue
                                            Surface(
                                                shape = RpShapes.pill,
                                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f),
                                                modifier =
                                                    Modifier.clickable {
                                                        onSendAction(buildKanbanMoveEvent(surface, spec, card.id, target))
                                                        expandedCardId = null
                                                    },
                                            ) {
                                                Text(
                                                    text = if (target.starts) "⚡ ${target.label}" else "→ ${target.label}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewBody(
    surface: GentleUiSurface,
    spec: GentleUiSpec.Review,
    state: ReviewUiState,
    compact: Boolean,
    onOpenFullscreen: () -> Unit,
    onSendAction: ((String) -> Unit)?,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val allHunks = remember(spec) { spec.files.flatMap { it.hunks } }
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
            ReviewFileBlock(
                file = file,
                compact = compact,
                interactive = onSendAction != null,
                decisions = state.decisions,
                comments = state.comments,
                onDecide = { hunkId, decision ->
                    if (state.decisions[hunkId] == decision) {
                        state.decisions[hunkId] = null
                    } else {
                        state.decisions[hunkId] = decision
                    }
                    state.sent = false
                },
                onCommentChange = { hunkId, comment ->
                    state.comments[hunkId] = comment
                    state.sent = false
                },
            )
        }
        if (compact && spec.files.size > visibleFiles.size) {
            Text(
                text = "+${spec.files.size - visibleFiles.size} archivos más (toca para expandir)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable(onClick = onOpenFullscreen),
            )
        }
        if (onSendAction != null && allHunks.isNotEmpty()) {
            val decidedCount = allHunks.count { !state.decisions[it.id].isNullOrBlank() || it.applied }
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        for (h in allHunks) {
                            if (!h.applied) state.decisions[h.id] = "accepted"
                        }
                        state.sent = false
                    },
                    shape = RpShapes.pill,
                    border = BorderStroke(1.dp, surfaces.hairline),
                ) {
                    Text("Aceptar todo")
                }
                Button(
                    enabled = state.decisions.isNotEmpty() || decidedCount > 0,
                    onClick = {
                        val payloadDecisions =
                            buildMap {
                                for (h in allHunks) {
                                    if (state.decisions.containsKey(h.id)) {
                                        put(h.id, state.decisions[h.id])
                                    }
                                }
                            }
                        if (payloadDecisions.isNotEmpty()) {
                            onSendAction(buildReviewDecisionsEvent(surface, spec, payloadDecisions, state.comments))
                            state.sent = true
                        }
                    },
                    shape = RpShapes.pill,
                ) {
                    Text(
                        if (state.sent) {
                            "Decisiones enviadas ✓"
                        } else {
                            "Enviar decisiones ($decidedCount/${allHunks.size})"
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewFileBlock(
    file: ReviewFile,
    compact: Boolean,
    interactive: Boolean,
    decisions: Map<String, String?>,
    comments: Map<String, String>,
    onDecide: (String, String) -> Unit,
    onCommentChange: (String, String) -> Unit,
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
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                ReviewHunkBlock(
                    hunk = hunk,
                    compact = compact,
                    interactive = interactive && !hunk.applied,
                    decision = if (decisions.containsKey(hunk.id)) decisions[hunk.id] else hunk.decision,
                    comment = comments[hunk.id].orEmpty(),
                    addBg = addBg,
                    delBg = delBg,
                    onDecide = { dec -> onDecide(hunk.id, dec) },
                    onCommentChange = { text -> onCommentChange(hunk.id, text) },
                )
            }
        }
    }
}

@Composable
private fun ReviewHunkBlock(
    hunk: ReviewHunk,
    compact: Boolean,
    interactive: Boolean,
    decision: String?,
    comment: String,
    addBg: Color,
    delBg: Color,
    onDecide: (String) -> Unit,
    onCommentChange: (String) -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    var showCommentField by remember(hunk.id) { mutableStateOf(comment.isNotBlank()) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = hunk.header?.takeIf { it.isNotBlank() }?.let { "@@ $it" } ?: hunk.id,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = monoFont,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val statusBadge: Pair<String, Color>? =
                when {
                    hunk.applied -> "Aplicado" to semantic.success
                    decision == "accepted" -> "Aceptado" to semantic.success
                    decision == "rejected" -> "Rechazado" to semantic.danger
                    else -> null
                }
            if (statusBadge != null) {
                Surface(
                    shape = RpShapes.extraSmall,
                    color = statusBadge.second.copy(alpha = 0.16f),
                ) {
                    Text(
                        text = statusBadge.first,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusBadge.second,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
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
        if (interactive) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val accepted = decision == "accepted"
                val rejected = decision == "rejected"
                Surface(
                    shape = RpShapes.pill,
                    color = if (accepted) semantic.success.copy(alpha = 0.22f) else surfaces.activeCard,
                    border = BorderStroke(1.dp, if (accepted) semantic.success else surfaces.hairline),
                    modifier = Modifier.clickable { onDecide("accepted") },
                ) {
                    Text(
                        text = "✓ Aceptar",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (accepted) semantic.success else MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (accepted) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Surface(
                    shape = RpShapes.pill,
                    color = if (rejected) semantic.danger.copy(alpha = 0.22f) else surfaces.activeCard,
                    border = BorderStroke(1.dp, if (rejected) semantic.danger else surfaces.hairline),
                    modifier = Modifier.clickable { onDecide("rejected") },
                ) {
                    Text(
                        text = "✕ Rechazar",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (rejected) semantic.danger else MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (rejected) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Surface(
                    shape = RpShapes.pill,
                    color = if (showCommentField) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f) else surfaces.activeCard,
                    border = BorderStroke(1.dp, surfaces.hairline),
                    modifier = Modifier.clickable { showCommentField = !showCommentField },
                ) {
                    Text(
                        text = if (comment.isNotBlank()) "Nota ✓" else "Nota",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            if (showCommentField) {
                OutlinedTextField(
                    value = comment,
                    onValueChange = onCommentChange,
                    placeholder = { Text("Comentario para este hunk…", style = MaterialTheme.typography.labelSmall) },
                    shape = RpShapes.small,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth(),
                )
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
    surface: GentleUiSurface,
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
                            placeholder = {
                                Text(
                                    field.placeholder?.takeIf { it.isNotBlank() } ?: field.label,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            },
                            shape = RpShapes.small,
                            singleLine = lowerType != "textarea",
                            maxLines = if (lowerType == "textarea") 4 else 1,
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = MaterialTheme.typography.bodySmall,
                        )
                    }
                    field.help?.takeIf { it.isNotBlank() }?.let { helpText ->
                        Text(
                            text = helpText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                        val hasAnyValue =
                            spec.fields.any { f ->
                                isBooleanFormField(f) || values[f.id]?.trim().orEmpty().isNotEmpty()
                            }
                        if (!hasAnyValue) {
                            state.missingRequired = "Completa al menos un campo antes de enviar"
                            return@Button
                        }
                        state.missingRequired = null
                        onSendAction(buildFormSubmitEvent(surface, spec.fields, values))
                        state.submitted = true
                    },
                ) {
                    Text(
                        if (state.submitted) {
                            "Enviado ✓"
                        } else {
                            spec.submitLabel?.takeIf { it.isNotBlank() } ?: "Enviar formulario"
                        },
                    )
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiagramBody(
    spec: GentleUiSpec.Diagram,
    compact: Boolean,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current
    val primary = MaterialTheme.colorScheme.primary
    val visibleNodes = if (compact) spec.nodes.take(10) else spec.nodes
    val visibleEdges = if (compact) spec.edges.take(10) else spec.edges
    val labelById = remember(spec.nodes) { spec.nodes.associate { it.id to it.label } }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (visibleNodes.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                visibleNodes.forEachIndexed { idx, node ->
                    val accent = ChartPalette[idx % ChartPalette.size]
                    Surface(
                        shape = RpShapes.small,
                        color = surfaces.insetBlock,
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(accent))
                                Text(
                                    text = node.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            val meta = listOfNotNull(node.kind, node.tech, node.status).joinToString(" · ")
                            if (meta.isNotEmpty()) {
                                Text(
                                    text = meta,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (visibleEdges.isNotEmpty()) {
            Surface(
                shape = RpShapes.small,
                color = surfaces.idleCard,
                border = BorderStroke(1.dp, surfaces.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    for (edge in visibleEdges) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = labelById[edge.from] ?: edge.from,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Canvas(modifier = Modifier.width(24.dp).height(10.dp)) {
                                val y = size.height / 2f
                                drawLine(primary, Offset(0f, y), Offset(size.width - 4f, y), strokeWidth = 2f)
                                drawLine(primary, Offset(size.width - 6f, y - 3.5f), Offset(size.width, y), strokeWidth = 2f)
                                drawLine(primary, Offset(size.width - 6f, y + 3.5f), Offset(size.width, y), strokeWidth = 2f)
                            }
                            Text(
                                text = labelById[edge.to] ?: edge.to,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            edge.label?.takeIf { it.isNotBlank() }?.let { lbl ->
                                Text(
                                    text = lbl,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SequenceBody(
    spec: GentleUiSpec.Sequence,
    compact: Boolean,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val participants =
        remember(spec) {
            if (spec.participants.isNotEmpty()) {
                spec.participants
            } else {
                spec.messages
                    .flatMap { listOf(it.from, it.to) }
                    .distinct()
                    .map { SequenceParticipant(it, it) }
            }
        }
    val colIdxById = remember(participants) { participants.mapIndexed { idx, p -> p.id to idx }.toMap() }
    val visibleMessages = if (compact) spec.messages.take(8) else spec.messages
    val colWidth = 104.dp
    val totalWidth = colWidth * participants.size.coerceAtLeast(1)

    Box(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        Column(modifier = Modifier.width(totalWidth)) {
            Row(modifier = Modifier.fillMaxWidth()) {
                participants.forEachIndexed { idx, actor ->
                    val accent = ChartPalette[idx % ChartPalette.size]
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.width(colWidth).padding(horizontal = 4.dp),
                    ) {
                        Surface(
                            shape = RpShapes.extraSmall,
                            color = surfaces.insetBlock,
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
                        ) {
                            Text(
                                text = actor.label,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            val rowHeight = 36.dp
            val canvasHeight = rowHeight * visibleMessages.size.coerceAtLeast(1) + 12.dp
            Box(modifier = Modifier.width(totalWidth).height(canvasHeight)) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val colW = size.width / participants.size.coerceAtLeast(1).toFloat()
                    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                    for (i in participants.indices) {
                        val x = colW * i + colW / 2f
                        drawLine(
                            color = secondary.copy(alpha = 0.35f),
                            start = Offset(x, 0f),
                            end = Offset(x, size.height),
                            strokeWidth = 1.5f,
                            pathEffect = dashEffect,
                        )
                    }
                    val stepY = rowHeight.toPx()
                    visibleMessages.forEachIndexed { idx, msg ->
                        val fromCol = colIdxById[msg.from] ?: 0
                        val toCol = colIdxById[msg.to] ?: fromCol
                        val y = stepY * idx + stepY * 0.65f
                        val x1 = colW * fromCol + colW / 2f
                        val x2 = colW * toCol + colW / 2f
                        val lineColor = if (msg.isReturn) secondary else primary
                        val arrowEffect = if (msg.isReturn) dashEffect else null
                        if (fromCol == toCol) {
                            val loopW = 24f
                            drawLine(lineColor, Offset(x1, y - 6f), Offset(x1 + loopW, y - 6f), 2f, pathEffect = arrowEffect)
                            drawLine(lineColor, Offset(x1 + loopW, y - 6f), Offset(x1 + loopW, y + 6f), 2f, pathEffect = arrowEffect)
                            drawLine(lineColor, Offset(x1 + loopW, y + 6f), Offset(x1, y + 6f), 2f, pathEffect = arrowEffect)
                        } else {
                            drawLine(lineColor, Offset(x1, y), Offset(x2, y), 2f, pathEffect = arrowEffect)
                            val dir = if (x2 > x1) -1f else 1f
                            drawLine(lineColor, Offset(x2 + dir * 7f, y - 4f), Offset(x2, y), 2f)
                            drawLine(lineColor, Offset(x2 + dir * 7f, y + 4f), Offset(x2, y), 2f)
                        }
                    }
                }
                Column(modifier = Modifier.fillMaxSize()) {
                    for (msg in visibleMessages) {
                        Box(
                            contentAlignment = Alignment.TopCenter,
                            modifier = Modifier.fillMaxWidth().height(rowHeight).padding(horizontal = 6.dp),
                        ) {
                            if (msg.label.isNotBlank()) {
                                Surface(
                                    shape = RpShapes.extraSmall,
                                    color = surfaces.activeCard.copy(alpha = 0.92f),
                                ) {
                                    Text(
                                        text = "${msg.from} ${if (msg.isReturn) "⇢" else "→"} ${msg.to}: ${msg.label}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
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

@Composable
private fun ErdBody(
    spec: GentleUiSpec.Erd,
    compact: Boolean,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    val visibleTables = if (compact) spec.tables.take(6) else spec.tables
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (table in visibleTables) {
            Surface(
                shape = RpShapes.small,
                color = surfaces.insetBlock,
                border = BorderStroke(1.dp, surfaces.hairline),
                modifier = Modifier.width(204.dp),
            ) {
                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = table.name,
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = monoFont),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    HorizontalDivider(color = surfaces.hairline)
                    val cols = if (compact) table.columns.take(8) else table.columns
                    for (col in cols) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (col.isPk) {
                                Text(
                                    text = "PK",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont, fontSize = 9.sp),
                                    color = semantic.warning,
                                    fontWeight = FontWeight.Bold,
                                )
                            } else if (!col.fkTarget.isNullOrBlank()) {
                                Text(
                                    text = "FK",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont, fontSize = 9.sp),
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                )
                            } else if (col.isUnique) {
                                Text(
                                    text = "UQ",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont, fontSize = 9.sp),
                                    color = semantic.success,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Text(
                                text = col.name,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            col.type?.takeIf { it.isNotBlank() }?.let { t ->
                                Text(
                                    text = t,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont, fontSize = 10.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StateMachineBody(
    spec: GentleUiSpec.StateMachine,
    compact: Boolean,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    val visibleStates = if (compact) spec.states.take(10) else spec.states
    val visibleTransitions = if (compact) spec.transitions.take(10) else spec.transitions
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (st in visibleStates) {
                Surface(
                    shape = RpShapes.pill,
                    color = if (st.isCurrent) semantic.working.copy(alpha = 0.22f) else surfaces.insetBlock,
                    border = BorderStroke(1.dp, if (st.isCurrent) semantic.working else surfaces.hairline),
                ) {
                    Text(
                        text = if (st.isCurrent) "● ${st.label}" else st.label,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                        fontWeight = if (st.isCurrent) FontWeight.Bold else FontWeight.Medium,
                        color = if (st.isCurrent) semantic.working else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
        if (visibleTransitions.isNotEmpty()) {
            Surface(
                shape = RpShapes.small,
                color = surfaces.idleCard,
                border = BorderStroke(1.dp, surfaces.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (tr in visibleTransitions) {
                        val suffix =
                            buildString {
                                tr.event?.takeIf { it.isNotBlank() }?.let { append(" [$it]") }
                                tr.guard?.takeIf { it.isNotBlank() }?.let { append(" if $it") }
                            }
                        Text(
                            text = "${tr.from} → ${tr.to}$suffix",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
