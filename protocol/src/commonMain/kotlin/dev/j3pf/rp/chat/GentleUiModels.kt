package dev.j3pf.rp.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Structured Generative UI surface emitted by Gentle Shell Desktop's `gentle_ui` extension
 * (`tool_execution_end.result.details` and `toolResult` snapshot entries).
 */
data class GentleUiSurface(
    val id: String,
    val version: Int = 1,
    val kind: String,
    val title: String,
    val closed: Boolean = false,
    val spec: GentleUiSpec = GentleUiSpec.Generic(),
)

sealed interface GentleUiSpec {
    data class Checklist(
        val items: List<ChecklistItem>,
        val isRunPlan: Boolean = false,
    ) : GentleUiSpec {
        val totalCount: Int get() = countItems(items)
        val doneCount: Int get() = countDone(items)

        private fun countItems(list: List<ChecklistItem>): Int = list.sumOf { 1 + countItems(it.children) }

        private fun countDone(list: List<ChecklistItem>): Int = list.sumOf { (if (it.status == "done") 1 else 0) + countDone(it.children) }
    }

    data class Table(
        val columns: List<TableColumn>,
        val rows: List<TableRow>,
    ) : GentleUiSpec

    data class Chart(
        val chartType: String,
        val labels: List<String>,
        val series: List<ChartSeries>,
        val unit: String? = null,
    ) : GentleUiSpec

    data class Kanban(
        val columns: List<KanbanColumn>,
        val cards: List<KanbanCard>,
    ) : GentleUiSpec

    data class Review(
        val summary: String? = null,
        val files: List<ReviewFile>,
    ) : GentleUiSpec {
        val addedLines: Int get() = files.sumOf { f -> f.hunks.sumOf { h -> h.lines.count { it.kind == "add" } } }
        val deletedLines: Int get() = files.sumOf { f -> f.hunks.sumOf { h -> h.lines.count { it.kind == "del" } } }
    }

    data class Timeline(
        val tasks: List<TimelineTask>,
    ) : GentleUiSpec

    data class Form(
        val fields: List<FormField>,
    ) : GentleUiSpec

    data class Outline(
        val kindLabel: String,
        val summary: String? = null,
        val sections: List<OutlineSection> = emptyList(),
    ) : GentleUiSpec

    data class Generic(
        val summary: String? = null,
    ) : GentleUiSpec
}

data class ChecklistItem(
    val id: String,
    val label: String,
    val status: String = "pending",
    val note: String? = null,
    val children: List<ChecklistItem> = emptyList(),
)

data class TableColumn(
    val key: String,
    val label: String,
    val type: String = "text",
    val align: String = "left",
)

data class TableRow(
    val id: String,
    val cells: Map<String, String>,
)

data class ChartSeries(
    val name: String,
    val values: List<Double>,
)

data class KanbanColumn(
    val id: String,
    val label: String,
    val limit: Int? = null,
)

data class KanbanCard(
    val id: String,
    val title: String,
    val column: String,
    val description: String? = null,
    val tags: List<String> = emptyList(),
    val priority: String? = null,
)

data class ReviewFile(
    val path: String,
    val status: String = "modified",
    val hunks: List<ReviewHunk>,
)

data class ReviewHunk(
    val id: String,
    val header: String? = null,
    val oldStart: Int? = null,
    val newStart: Int? = null,
    val lines: List<ReviewLine>,
)

data class ReviewLine(
    val kind: String,
    val text: String,
)

data class TimelineTask(
    val id: String,
    val label: String,
    val start: String? = null,
    val end: String? = null,
    val progress: Int? = null,
    val milestone: Boolean = false,
)

data class FormField(
    val id: String,
    val label: String,
    val type: String = "text",
    val required: Boolean = false,
    val options: List<String> = emptyList(),
)

data class OutlineSection(
    val heading: String,
    val items: List<String>,
)

/**
 * Safely parses `gentle_ui` `details` JSON (`Surface` or `{ closed: true }`).
 * Returns `null` when [details] is not a valid `gentle_ui` surface payload.
 */
fun parseGentleUiSurface(details: JsonElement?): GentleUiSurface? {
    val obj = details as? JsonObject ?: return null
    val id = obj.gStr("id")?.takeIf { it.isNotBlank() } ?: return null
    val kind =
        obj
            .gStr("kind")
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotBlank() } ?: return null
    val title = obj.gStr("title")?.takeIf { it.isNotBlank() } ?: defaultTitleForKind(kind)
    val version = obj.gInt("version")?.coerceAtLeast(1) ?: 1
    val closed = obj.gBool("closed") == true
    val rawSpec = obj["spec"] as? JsonObject
    if (closed || rawSpec == null) {
        return GentleUiSurface(
            id = id,
            version = version,
            kind = kind,
            title = title,
            closed = closed,
            spec = GentleUiSpec.Generic(summary = if (closed) "Cerrada" else null),
        )
    }
    val spec =
        when (kind) {
            "checklist" -> parseChecklist(rawSpec)
            "table" -> parseTable(rawSpec)
            "chart" -> parseChart(rawSpec)
            "kanban" -> parseKanban(rawSpec)
            "review" -> parseReview(rawSpec)
            "timeline" -> parseTimeline(rawSpec)
            "form" -> parseForm(rawSpec)
            "diagram" -> parseDiagramOutline(rawSpec)
            "sequence" -> parseSequenceOutline(rawSpec)
            "erd" -> parseErdOutline(rawSpec)
            "state" -> parseStateOutline(rawSpec)
            "html" -> parseHtmlOutline(rawSpec)
            else -> GentleUiSpec.Generic()
        }
    return GentleUiSurface(
        id = id,
        version = version,
        kind = kind,
        title = title,
        closed = false,
        spec = spec,
    )
}

private fun defaultTitleForKind(kind: String): String =
    when (kind) {
        "checklist" -> "Checklist"
        "table" -> "Table"
        "chart" -> "Chart"
        "kanban" -> "Board"
        "review" -> "Review"
        "timeline" -> "Timeline"
        "form" -> "Form"
        "diagram" -> "Diagram"
        "sequence" -> "Sequence"
        "erd" -> "Data model"
        "state" -> "State machine"
        "html" -> "HTML"
        else -> kind.replaceFirstChar { it.uppercase() }
    }

private fun parseChecklist(spec: JsonObject): GentleUiSpec {
    val rawItems = spec.gArr("items") ?: return GentleUiSpec.Generic()

    fun readItems(
        arr: JsonArray,
        depth: Int,
        pathPrefix: String = "",
    ): List<ChecklistItem> {
        if (depth > 3) return emptyList()
        return arr.mapIndexedNotNull { idx, el ->
            when (el) {
                is JsonPrimitive -> {
                    val label = el.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull null
                    ChecklistItem(id = "${pathPrefix}item-$idx", label = label)
                }
                is JsonObject -> {
                    val label =
                        el.gStr("label") ?: el.gStr("text") ?: el.gStr("id") ?: return@mapIndexedNotNull null
                    val id = el.gStr("id") ?: "${pathPrefix}item-$idx"
                    val rawStatus = el.gStr("status")?.trim()?.lowercase()
                    val status =
                        when {
                            rawStatus in setOf("pending", "done", "running", "failed", "skipped") -> rawStatus!!
                            el.gBool("done") == true -> "done"
                            else -> "pending"
                        }
                    val children = el.gArr("items")?.let { readItems(it, depth + 1, "$id/") }.orEmpty()
                    ChecklistItem(
                        id = id,
                        label = label,
                        status = status,
                        note = el.gStr("note") ?: el.gStr("description"),
                        children = children,
                    )
                }
                else -> null
            }
        }
    }
    val items = readItems(rawItems, 0)
    val isRunPlan = spec.gStr("mode")?.equals("run", ignoreCase = true) == true || spec.gBool("runPlan") == true
    return GentleUiSpec.Checklist(items = items, isRunPlan = isRunPlan)
}

private fun parseTable(spec: JsonObject): GentleUiSpec {
    val rawCols = spec.gArr("columns") ?: return GentleUiSpec.Generic()
    val columns =
        rawCols.mapIndexedNotNull { idx, el ->
            when (el) {
                is JsonPrimitive -> {
                    val key = el.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull null
                    TableColumn(key = key, label = key)
                }
                is JsonObject -> {
                    val key = el.gStr("key") ?: el.gStr("id") ?: return@mapIndexedNotNull null
                    val type = el.gStr("type")?.lowercase() ?: "text"
                    val align = el.gStr("align")?.lowercase() ?: if (type == "number") "right" else "left"
                    TableColumn(
                        key = key,
                        label = el.gStr("label") ?: key,
                        type = type,
                        align = align,
                    )
                }
                else -> null
            }
        }
    if (columns.isEmpty()) return GentleUiSpec.Generic()
    val rows =
        spec.gArr("rows").orEmpty().mapIndexedNotNull { idx, el ->
            val rowObj = el as? JsonObject ?: return@mapIndexedNotNull null
            val id = rowObj.gStr("id") ?: "row-$idx"
            val cellsObj = (rowObj["cells"] as? JsonObject) ?: rowObj
            val cells =
                buildMap {
                    for (col in columns) {
                        val v = cellsObj[col.key]
                        put(col.key, formatCellValue(v))
                    }
                }
            TableRow(id = id, cells = cells)
        }
    return GentleUiSpec.Table(columns = columns, rows = rows)
}

private fun formatCellValue(v: JsonElement?): String =
    when (v) {
        null -> ""
        is JsonPrimitive -> v.contentOrNull ?: ""
        is JsonObject -> v.gStr("label") ?: v.gStr("text") ?: v.gStr("value") ?: v.toString()
        is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(", ")
    }

private fun parseChart(spec: JsonObject): GentleUiSpec {
    val chartType = spec.gStr("type")?.lowercase()?.takeIf { it in setOf("bar", "line", "pie", "donut") } ?: "bar"
    val labels =
        spec.gArr("labels").orEmpty().map { el ->
            (el as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        }
    val rawSeries = spec.gArr("series") ?: return GentleUiSpec.Generic()
    val series =
        rawSeries.mapIndexedNotNull { idx, el ->
            val o = el as? JsonObject ?: return@mapIndexedNotNull null
            val name = o.gStr("name") ?: o.gStr("label") ?: "Series ${idx + 1}"
            val rawValues = o.gArr("values") ?: o.gArr("data")
            val values =
                if (rawValues != null) {
                    rawValues.map { v ->
                        val parsed =
                            when (v) {
                                is JsonPrimitive -> v.doubleOrNull
                                is JsonObject -> (v["value"] as? JsonPrimitive)?.doubleOrNull
                                else -> null
                            }
                        parsed?.takeIf { it.isFinite() } ?: 0.0
                    }
                } else {
                    val single = (o["value"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }
                    if (single != null) listOf(single) else emptyList()
                }
            if (values.isEmpty()) return@mapIndexedNotNull null
            ChartSeries(name = name, values = values)
        }
    if (series.isEmpty()) return GentleUiSpec.Generic()
    return GentleUiSpec.Chart(
        chartType = chartType,
        labels = labels,
        series = series,
        unit = spec.gStr("unit"),
    )
}

private fun parseKanban(spec: JsonObject): GentleUiSpec {
    val rawCols = spec.gArr("columns") ?: return GentleUiSpec.Generic()
    val columns =
        rawCols.mapIndexedNotNull { idx, el ->
            when (el) {
                is JsonPrimitive -> {
                    val label = el.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull null
                    KanbanColumn(id = label.lowercase(), label = label)
                }
                is JsonObject -> {
                    val id = el.gStr("id") ?: "col-$idx"
                    KanbanColumn(
                        id = id,
                        label = el.gStr("label") ?: id,
                        limit = el.gInt("limit")?.takeIf { it > 0 },
                    )
                }
                else -> null
            }
        }
    if (columns.isEmpty()) return GentleUiSpec.Generic()
    val cards =
        spec.gArr("cards").orEmpty().mapIndexedNotNull { idx, el ->
            val o = el as? JsonObject ?: return@mapIndexedNotNull null
            val title = o.gStr("title") ?: o.gStr("label") ?: return@mapIndexedNotNull null
            val column = o.gStr("column") ?: columns.first().id
            val tags =
                o.gArr("tags").orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { t -> t.isNotEmpty() } }
            KanbanCard(
                id = o.gStr("id") ?: "card-$idx",
                title = title,
                column = column,
                description = o.gStr("description") ?: o.gStr("note"),
                tags = tags,
                priority = o.gStr("priority"),
            )
        }
    return GentleUiSpec.Kanban(columns = columns, cards = cards)
}

private fun parseReview(spec: JsonObject): GentleUiSpec {
    val rawFiles = spec.gArr("files") ?: return GentleUiSpec.Generic(summary = spec.gStr("summary"))
    val files =
        rawFiles.mapNotNull { el ->
            val f = el as? JsonObject ?: return@mapNotNull null
            val path = f.gStr("path") ?: return@mapNotNull null
            val status = f.gStr("status")?.lowercase() ?: "modified"
            val hunks =
                f.gArr("hunks").orEmpty().mapIndexedNotNull { idx, hEl ->
                    val h = hEl as? JsonObject ?: return@mapIndexedNotNull null
                    val rawLines = h.gArr("lines").orEmpty()
                    val lines =
                        rawLines.mapNotNull { lEl ->
                            when (lEl) {
                                is JsonPrimitive -> {
                                    val raw = lEl.contentOrNull ?: return@mapNotNull null
                                    when {
                                        raw.startsWith("+") -> ReviewLine("add", raw.drop(1))
                                        raw.startsWith("-") -> ReviewLine("del", raw.drop(1))
                                        raw.startsWith(" ") -> ReviewLine("context", raw.drop(1))
                                        else -> ReviewLine("context", raw)
                                    }
                                }
                                is JsonObject -> {
                                    val kind = (lEl.gStr("kind") ?: lEl.gStr("type") ?: "context").lowercase()
                                    val text = lEl.gStr("text") ?: ""
                                    ReviewLine(
                                        kind = if (kind in setOf("add", "del", "context")) kind else "context",
                                        text = text,
                                    )
                                }
                                else -> null
                            }
                        }
                    if (lines.isEmpty()) return@mapIndexedNotNull null
                    ReviewHunk(
                        id = h.gStr("id") ?: "hunk-$idx",
                        header = h.gStr("header"),
                        oldStart = h.gInt("oldStart"),
                        newStart = h.gInt("newStart"),
                        lines = lines,
                    )
                }
            val fallbackHunks =
                if (hunks.isEmpty() && (f.gStr("before") != null || f.gStr("after") != null)) {
                    val delLines =
                        f
                            .gStr("before")
                            ?.lines()
                            ?.filter { it.isNotEmpty() }
                            ?.map { ReviewLine("del", it) }
                            .orEmpty()
                    val addLines =
                        f
                            .gStr("after")
                            ?.lines()
                            ?.filter { it.isNotEmpty() }
                            ?.map { ReviewLine("add", it) }
                            .orEmpty()
                    val combined = delLines + addLines
                    if (combined.isNotEmpty()) listOf(ReviewHunk(id = "hunk-0", lines = combined)) else emptyList()
                } else {
                    hunks
                }
            ReviewFile(path = path, status = status, hunks = fallbackHunks)
        }
    return GentleUiSpec.Review(summary = spec.gStr("summary"), files = files)
}

private fun parseTimeline(spec: JsonObject): GentleUiSpec {
    val rawTasks = spec.gArr("tasks") ?: return GentleUiSpec.Generic()
    val tasks =
        rawTasks.mapIndexedNotNull { idx, el ->
            val o = el as? JsonObject ?: return@mapIndexedNotNull null
            val label = o.gStr("label") ?: o.gStr("name") ?: o.gStr("id") ?: return@mapIndexedNotNull null
            TimelineTask(
                id = o.gStr("id") ?: "task-$idx",
                label = label,
                start = o.gStr("start"),
                end = o.gStr("end"),
                progress = o.gInt("progress")?.coerceIn(0, 100),
                milestone = o.gBool("milestone") == true,
            )
        }
    return GentleUiSpec.Timeline(tasks = tasks)
}

private fun parseForm(spec: JsonObject): GentleUiSpec {
    val rawFields = spec.gArr("fields") ?: return GentleUiSpec.Generic()
    val fields =
        rawFields.mapIndexedNotNull { idx, el ->
            val o = el as? JsonObject ?: return@mapIndexedNotNull null
            val label = o.gStr("label") ?: o.gStr("id") ?: return@mapIndexedNotNull null
            val options =
                o.gArr("options").orEmpty().mapNotNull { opt ->
                    when (opt) {
                        is JsonPrimitive -> opt.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                        is JsonObject -> opt.gStr("label") ?: opt.gStr("value")
                        else -> null
                    }
                }
            FormField(
                id = o.gStr("id") ?: "field-$idx",
                label = label,
                type = o.gStr("type")?.lowercase() ?: "text",
                required = o.gBool("required") == true,
                options = options,
            )
        }
    return GentleUiSpec.Form(fields = fields)
}

private fun parseDiagramOutline(spec: JsonObject): GentleUiSpec {
    val nodes =
        spec.gArr("nodes").orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val label = o.gStr("label") ?: o.gStr("id") ?: return@mapNotNull null
            val meta = listOfNotNull(o.gStr("kind"), o.gStr("tech"), o.gStr("status")).joinToString(" · ")
            if (meta.isNotEmpty()) "$label ($meta)" else label
        }
    val edges =
        spec.gArr("edges").orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val from = o.gStr("from") ?: return@mapNotNull null
            val to = o.gStr("to") ?: return@mapNotNull null
            val label = o.gStr("label")
            if (!label.isNullOrBlank()) "$from → $to: $label" else "$from → $to"
        }
    val sections =
        buildList {
            if (nodes.isNotEmpty()) add(OutlineSection("Nodos (${nodes.size})", nodes))
            if (edges.isNotEmpty()) add(OutlineSection("Conexiones (${edges.size})", edges))
        }
    val dir = spec.gStr("direction")?.uppercase()
    return GentleUiSpec.Outline(
        kindLabel = "Diagrama",
        summary = dir?.let { "Dirección: $it · ${nodes.size} nodos · ${edges.size} conexiones" },
        sections = sections,
    )
}

private fun parseSequenceOutline(spec: JsonObject): GentleUiSpec {
    val participants =
        spec.gArr("participants").orEmpty().mapNotNull { el ->
            when (el) {
                is JsonPrimitive -> el.contentOrNull
                is JsonObject -> el.gStr("label") ?: el.gStr("id")
                else -> null
            }
        }
    val messages =
        spec.gArr("messages").orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val from = o.gStr("from") ?: return@mapNotNull null
            val to = o.gStr("to") ?: return@mapNotNull null
            val arrow = if (o.gStr("kind") == "return") "⇢" else "→"
            val label = o.gStr("label") ?: ""
            "$from $arrow $to${if (label.isNotBlank()) ": $label" else ""}"
        }
    val sections =
        buildList {
            if (participants.isNotEmpty()) add(OutlineSection("Participantes", listOf(participants.joinToString(" · "))))
            if (messages.isNotEmpty()) add(OutlineSection("Mensajes (${messages.size})", messages))
        }
    return GentleUiSpec.Outline(kindLabel = "Secuencia", sections = sections)
}

private fun parseErdOutline(spec: JsonObject): GentleUiSpec {
    val sections =
        spec.gArr("tables").orEmpty().mapNotNull { el ->
            val t = el as? JsonObject ?: return@mapNotNull null
            val name = t.gStr("name") ?: t.gStr("label") ?: t.gStr("id") ?: return@mapNotNull null
            val cols =
                t.gArr("columns").orEmpty().mapNotNull { cEl ->
                    when (cEl) {
                        is JsonPrimitive -> cEl.contentOrNull
                        is JsonObject -> {
                            val cname = cEl.gStr("name") ?: return@mapNotNull null
                            val ctype = cEl.gStr("type")
                            val badges =
                                buildList {
                                    if (cEl.gBool("pk") == true) add("PK")
                                    cEl.gStr("fk")?.let { add("FK→$it") }
                                    if (cEl.gBool("unique") == true) add("UQ")
                                }
                            buildString {
                                append(cname)
                                if (!ctype.isNullOrBlank()) append(": ").append(ctype)
                                if (badges.isNotEmpty()) append(" [").append(badges.joinToString(", ")).append("]")
                            }
                        }
                        else -> null
                    }
                }
            OutlineSection(name, cols)
        }
    return GentleUiSpec.Outline(kindLabel = "Modelo ERD", sections = sections)
}

private fun parseStateOutline(spec: JsonObject): GentleUiSpec {
    val current = spec.gStr("current")
    val states =
        spec.gArr("states").orEmpty().mapNotNull { el ->
            when (el) {
                is JsonPrimitive -> el.contentOrNull
                is JsonObject -> {
                    val label = el.gStr("label") ?: el.gStr("id") ?: return@mapNotNull null
                    if (current != null && (label == current || el.gStr("id") == current)) "● $label (actual)" else label
                }
                else -> null
            }
        }
    val transitions =
        spec.gArr("transitions").orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val from = o.gStr("from") ?: return@mapNotNull null
            val to = o.gStr("to") ?: return@mapNotNull null
            val event = o.gStr("event")
            val guard = o.gStr("guard")
            buildString {
                append("$from → $to")
                if (!event.isNullOrBlank()) append(" [$event]")
                if (!guard.isNullOrBlank()) append(" if $guard")
            }
        }
    val sections =
        buildList {
            if (states.isNotEmpty()) add(OutlineSection("Estados (${states.size})", states))
            if (transitions.isNotEmpty()) add(OutlineSection("Transiciones (${transitions.size})", transitions))
        }
    return GentleUiSpec.Outline(
        kindLabel = "Estados",
        summary = current?.let { "Estado actual: $it" },
        sections = sections,
    )
}

private fun parseHtmlOutline(spec: JsonObject): GentleUiSpec {
    val html = spec.gStr("html") ?: spec.gStr("body") ?: ""
    val sizeKb = ((html.length + 512) / 1024).coerceAtLeast(1)
    val summary =
        if (html.isNotBlank()) {
            "Vista HTML interactiva (~$sizeKb KB). Abre Gentle Shell Desktop para interacción completa."
        } else {
            "Vista HTML interactiva."
        }
    return GentleUiSpec.Outline(kindLabel = "HTML", summary = summary)
}

private fun JsonObject.gStr(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonObject.gInt(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

private fun JsonObject.gBool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.gArr(key: String): JsonArray? = this[key] as? JsonArray
