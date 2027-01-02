package dev.j3pf.rp.chat

import dev.j3pf.rp.protocol.RpJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * Structured Generative UI surface emitted by Gentle Shell Desktop's `gentle_ui` extension
 * (`tool_execution_update.partialResult.details`, `tool_execution_end.result.details`, and `toolResult` snapshot entries).
 */
data class GentleUiSurface(
    val id: String,
    val version: Int = 1,
    val kind: String,
    val title: String,
    val closed: Boolean = false,
    val spec: GentleUiSpec = GentleUiSpec.Generic(),
    /** Raw spec JSON retained so interactive `/gentle-ui:event` commands echo back the full mutated spec. */
    val rawSpec: JsonObject? = null,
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
        val totalHunks: Int get() = files.sumOf { it.hunks.size }
        val decidedHunks: Int get() = files.sumOf { f -> f.hunks.count { !it.decision.isNullOrBlank() || it.applied } }
    }

    data class Timeline(
        val tasks: List<TimelineTask>,
    ) : GentleUiSpec

    data class Form(
        val fields: List<FormField>,
        val values: Map<String, String> = emptyMap(),
        val submitted: Boolean = false,
        val submitLabel: String? = null,
    ) : GentleUiSpec

    data class Diagram(
        val direction: String = "TB",
        val nodes: List<DiagramNode> = emptyList(),
        val edges: List<DiagramEdge> = emptyList(),
    ) : GentleUiSpec

    data class Sequence(
        val participants: List<SequenceParticipant> = emptyList(),
        val messages: List<SequenceMessage> = emptyList(),
    ) : GentleUiSpec

    data class Erd(
        val tables: List<ErdTable> = emptyList(),
    ) : GentleUiSpec

    data class StateMachine(
        val current: String? = null,
        val states: List<StateNode> = emptyList(),
        val transitions: List<StateTransition> = emptyList(),
    ) : GentleUiSpec

    data class Html(
        val html: String,
        val css: String? = null,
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
    val starts: Boolean = false,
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
    val decision: String? = null,
    val applied: Boolean = false,
    val note: String? = null,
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
    val defaultValue: String? = null,
    val placeholder: String? = null,
    val help: String? = null,
)

data class DiagramNode(
    val id: String,
    val label: String,
    val kind: String? = null,
    val tech: String? = null,
    val status: String? = null,
)

data class DiagramEdge(
    val from: String,
    val to: String,
    val label: String? = null,
)

data class SequenceParticipant(
    val id: String,
    val label: String,
)

data class SequenceMessage(
    val from: String,
    val to: String,
    val label: String = "",
    val isReturn: Boolean = false,
)

data class ErdTable(
    val name: String,
    val columns: List<ErdColumn> = emptyList(),
)

data class ErdColumn(
    val name: String,
    val type: String? = null,
    val isPk: Boolean = false,
    val fkTarget: String? = null,
    val isUnique: Boolean = false,
)

data class StateNode(
    val id: String,
    val label: String,
    val isCurrent: Boolean = false,
)

data class StateTransition(
    val from: String,
    val to: String,
    val event: String? = null,
    val guard: String? = null,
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
            rawSpec = null,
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
            "diagram" -> parseDiagram(rawSpec)
            "sequence" -> parseSequence(rawSpec)
            "erd" -> parseErd(rawSpec)
            "state" -> parseStateMachine(rawSpec)
            "html" -> parseHtml(rawSpec)
            else -> GentleUiSpec.Generic()
        }
    return GentleUiSurface(
        id = id,
        version = version,
        kind = kind,
        title = title,
        closed = false,
        spec = spec,
        rawSpec = rawSpec,
    )
}

// ---------- Structured `/gentle-ui:event` protocol builders ----------

private fun encodeGentleUiEvent(
    surface: GentleUiSurface,
    changes: JsonArray,
    summary: List<String>,
    spec: JsonObject,
    note: String? = null,
): String {
    val payload =
        buildJsonObject {
            put("id", surface.id)
            put("version", surface.version)
            put("changes", changes)
            put(
                "summary",
                buildJsonArray {
                    for (line in summary) add(JsonPrimitive(line))
                },
            )
            put("spec", spec)
            note?.trim()?.takeIf { it.isNotEmpty() }?.let { put("note", it) }
        }
    return "/gentle-ui:event ${RpJson.encodeToString(JsonObject.serializer(), payload)}"
}

/**
 * Builds a structured `/gentle-ui:event` command for one or more toggled checklist items.
 */
fun buildChecklistToggleEvent(
    surface: GentleUiSurface,
    items: List<ChecklistItem>,
    overrides: Map<String, Boolean>,
): String {
    val labelById = linkedMapOf<String, String>()

    fun indexLabels(list: List<ChecklistItem>) {
        for (item in list) {
            labelById[item.id] = item.label
            indexLabels(item.children)
        }
    }
    indexLabels(items)

    fun mutateItems(arr: JsonArray, pathPrefix: String = ""): JsonArray =
        buildJsonArray {
            arr.forEachIndexed { idx, el ->
                when (el) {
                    is JsonObject -> {
                        val id = el.gStr("id") ?: "${pathPrefix}item-$idx"
                        val nextDone = overrides[id]
                        val children = el.gArr("items")?.let { mutateItems(it, "$id/") }
                        val updated =
                            buildJsonObject {
                                for ((k, v) in el) {
                                    if (k == "items" && children != null) {
                                        put(k, children)
                                    } else if (nextDone != null && (k == "done" || k == "status")) {
                                        // Replaced below.
                                    } else {
                                        put(k, v)
                                    }
                                }
                                if (nextDone != null) {
                                    put("done", nextDone)
                                    put("status", if (nextDone) "done" else "pending")
                                }
                            }
                        add(updated)
                    }
                    is JsonPrimitive -> {
                        val id = "${pathPrefix}item-$idx"
                        val nextDone = overrides[id]
                        if (nextDone != null) {
                            add(
                                buildJsonObject {
                                    put("id", id)
                                    put("label", el.contentOrNull.orEmpty())
                                    put("done", nextDone)
                                    put("status", if (nextDone) "done" else "pending")
                                },
                            )
                        } else {
                            add(el)
                        }
                    }
                    else -> add(el)
                }
            }
        }

    val mutatedSpec =
        surface.rawSpec?.let { raw ->
            buildJsonObject {
                for ((k, v) in raw) {
                    if (k == "items" && v is JsonArray) {
                        put(k, mutateItems(v))
                    } else {
                        put(k, v)
                    }
                }
            }
        } ?: run {
            fun encodeChecklistItems(list: List<ChecklistItem>): JsonArray =
                buildJsonArray {
                    for (item in list) {
                        val done = overrides[item.id] ?: (item.status == "done")
                        add(
                            buildJsonObject {
                                put("id", item.id)
                                put("label", item.label)
                                put("done", done)
                                put("status", if (done) "done" else "pending")
                                if (item.children.isNotEmpty()) {
                                    put("items", encodeChecklistItems(item.children))
                                }
                            },
                        )
                    }
                }
            buildJsonObject {
                put("items", encodeChecklistItems(items))
            }
        }

    val changes =
        buildJsonArray {
            for ((itemId, done) in overrides) {
                add(
                    buildJsonObject {
                        put("op", "toggle")
                        put("item", itemId)
                        put("done", done)
                    },
                )
            }
        }
    val summary =
        overrides.entries.map { (id, done) ->
            val label = labelById[id] ?: id
            if (done) "Checked $label" else "Unchecked $label"
        }
    return encodeGentleUiEvent(surface, changes, summary, mutatedSpec)
}

/**
 * Builds a `/gentle-ui:event` run-plan control command (`mode`: `"all"`, `"next"`, or `"stop"`).
 */
fun buildChecklistRunEvent(
    surface: GentleUiSurface,
    mode: String,
    itemId: String? = null,
): String {
    val opObj =
        if (mode == "stop") {
            buildJsonObject { put("op", "stop") }
        } else {
            buildJsonObject {
                put("op", "run")
                itemId?.let { put("item", it) }
                put("mode", mode)
            }
        }
    val summary =
        when (mode) {
            "stop" -> listOf("Stopped run plan")
            "next" -> listOf("Run next step")
            else -> listOf("Run plan")
        }
    return encodeGentleUiEvent(
        surface = surface,
        changes = buildJsonArray { add(opObj) },
        summary = summary,
        spec = surface.rawSpec ?: buildJsonObject {},
    )
}

/**
 * Builds a `/gentle-ui:event` command moving [cardId] into [targetColumn], appending a `dispatch`
 * op when [targetColumn] has `starts == true`.
 */
fun buildKanbanMoveEvent(
    surface: GentleUiSurface,
    spec: GentleUiSpec.Kanban,
    cardId: String,
    targetColumn: KanbanColumn,
): String {
    val cardTitle = spec.cards.firstOrNull { it.id == cardId }?.title ?: cardId
    val targetCardIds =
        spec.cards
            .filter { it.column == targetColumn.id && it.id != cardId }
            .map { it.id } + cardId

    val mutatedSpec =
        surface.rawSpec?.let { raw ->
            buildJsonObject {
                for ((k, v) in raw) {
                    if (k == "cards" && v is JsonArray) {
                        put(
                            k,
                            buildJsonArray {
                                v.forEachIndexed { idx, el ->
                                    val o = el as? JsonObject
                                    val cid = o?.gStr("id") ?: "card-$idx"
                                    if (o != null && cid == cardId) {
                                        add(
                                            buildJsonObject {
                                                for ((ck, cv) in o) {
                                                    if (ck != "column") put(ck, cv)
                                                }
                                                put("column", targetColumn.id)
                                            },
                                        )
                                    } else {
                                        add(el)
                                    }
                                }
                            },
                        )
                    } else {
                        put(k, v)
                    }
                }
            }
        } ?: buildJsonObject {
            put(
                "cards",
                buildJsonArray {
                    for (c in spec.cards) {
                        add(
                            buildJsonObject {
                                put("id", c.id)
                                put("title", c.title)
                                put("column", if (c.id == cardId) targetColumn.id else c.column)
                            },
                        )
                    }
                },
            )
        }

    val changes =
        buildJsonArray {
            add(
                buildJsonObject {
                    put("op", "order")
                    put("column", targetColumn.id)
                    put(
                        "cards",
                        buildJsonArray {
                            for (cid in targetCardIds) add(JsonPrimitive(cid))
                        },
                    )
                },
            )
            if (targetColumn.starts) {
                add(
                    buildJsonObject {
                        put("op", "dispatch")
                        put("card", cardId)
                    },
                )
            }
        }
    val summary =
        listOf(
            if (targetColumn.starts) {
                "Moved $cardTitle to ${targetColumn.label} and dispatched"
            } else {
                "Moved $cardTitle to ${targetColumn.label}"
            },
        )
    return encodeGentleUiEvent(surface, changes, summary, mutatedSpec)
}

/**
 * Builds a `/gentle-ui:event` command submitting hunk decisions (`accepted` | `rejected` | `null`)
 * and optional per-hunk comments to resolve a `gentle_ui` review surface (including `wait: true`).
 */
fun buildReviewDecisionsEvent(
    surface: GentleUiSurface,
    spec: GentleUiSpec.Review,
    decisions: Map<String, String?>,
    comments: Map<String, String> = emptyMap(),
): String {
    val hunkFilePath = linkedMapOf<String, String>()
    for (file in spec.files) {
        for (hunk in file.hunks) {
            hunkFilePath[hunk.id] = file.path
        }
    }

    val mutatedSpec =
        surface.rawSpec?.let { raw ->
            buildJsonObject {
                for ((k, v) in raw) {
                    if (k == "files" && v is JsonArray) {
                        put(
                            k,
                            buildJsonArray {
                                v.forEachIndexed { fileIdx, fEl ->
                                    val fObj = fEl as? JsonObject
                                    if (fObj == null) {
                                        add(fEl)
                                        return@forEachIndexed
                                    }
                                    val rawHunks = fObj.gArr("hunks")
                                    if (rawHunks == null) {
                                        add(fObj)
                                        return@forEachIndexed
                                    }
                                    add(
                                        buildJsonObject {
                                            for ((fk, fv) in fObj) {
                                                if (fk != "hunks") put(fk, fv)
                                            }
                                            put(
                                                "hunks",
                                                buildJsonArray {
                                                    rawHunks.forEachIndexed { idx, hEl ->
                                                        val hObj = hEl as? JsonObject
                                                        if (hObj == null) {
                                                            add(hEl)
                                                            return@forEachIndexed
                                                        }
                                                        val hid = hObj.gStr("id") ?: "file-$fileIdx-hunk-$idx"
                                                        val hasDec = decisions.containsKey(hid)
                                                        val dec = decisions[hid]
                                                        val cmt = comments[hid]?.trim()?.takeIf { it.isNotEmpty() }
                                                        add(
                                                            buildJsonObject {
                                                                for ((hk, hv) in hObj) {
                                                                    if (hasDec && hk == "decision") continue
                                                                    if (cmt != null && (hk == "comment" || hk == "note")) continue
                                                                    put(hk, hv)
                                                                }
                                                                if (hasDec) {
                                                                    if (dec != null) put("decision", dec) else put("decision", JsonNull)
                                                                }
                                                                if (cmt != null) {
                                                                    put("comment", cmt)
                                                                }
                                                            },
                                                        )
                                                    }
                                                },
                                            )
                                        },
                                    )
                                }
                            },
                        )
                    } else {
                        put(k, v)
                    }
                }
            }
        } ?: buildJsonObject {
            put(
                "files",
                buildJsonArray {
                    for (file in spec.files) {
                        add(
                            buildJsonObject {
                                put("path", file.path)
                                put(
                                    "hunks",
                                    buildJsonArray {
                                        for (hunk in file.hunks) {
                                            val dec = if (decisions.containsKey(hunk.id)) decisions[hunk.id] else hunk.decision
                                            val cmt = comments[hunk.id]?.trim()?.takeIf { it.isNotEmpty() }
                                            add(
                                                buildJsonObject {
                                                    put("id", hunk.id)
                                                    if (dec != null) put("decision", dec) else put("decision", JsonNull)
                                                    if (cmt != null) put("comment", cmt)
                                                },
                                            )
                                        }
                                    },
                                )
                            },
                        )
                    }
                },
            )
        }

    val changes =
        buildJsonArray {
            for ((hunkId, dec) in decisions) {
                val cmt = comments[hunkId]?.trim()?.takeIf { it.isNotEmpty() }
                add(
                    buildJsonObject {
                        put("op", "decide")
                        put("hunk", hunkId)
                        if (dec != null) put("decision", dec) else put("decision", JsonNull)
                        if (cmt != null) put("comment", cmt)
                    },
                )
            }
        }
    val summary =
        decisions.entries.map { (hid, dec) ->
            val path = hunkFilePath[hid] ?: hid
            val verb = dec ?: "cleared"
            val cmt = comments[hid]?.trim()?.takeIf { it.isNotEmpty() }
            if (cmt != null) "$verb $path ($hid): $cmt" else "$verb $path ($hid)"
        }
    return encodeGentleUiEvent(surface, changes, summary, mutatedSpec)
}

/**
 * Builds a `/gentle-ui:event` command submitting form values.
 */
fun buildFormSubmitEvent(
    surface: GentleUiSurface,
    fields: List<FormField>,
    values: Map<String, String>,
): String {
    val valuesJson =
        buildJsonObject {
            for (field in fields) {
                val lowerType = field.type.lowercase()
                val raw = values[field.id]?.trim().orEmpty()
                when {
                    field.options.isEmpty() && lowerType in setOf("boolean", "checkbox", "toggle") -> {
                        put(field.id, raw.equals("true", ignoreCase = true) || raw.equals("sí", ignoreCase = true) || raw.equals("si", ignoreCase = true))
                    }
                    field.options.isNotEmpty() && lowerType in setOf("multiselect", "multi-select", "checkboxes", "checkbox") -> {
                        val selected = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                        put(
                            field.id,
                            buildJsonArray {
                                for (s in selected) add(JsonPrimitive(s))
                            },
                        )
                    }
                    lowerType == "number" && raw.toDoubleOrNull()?.isFinite() == true -> {
                        put(field.id, raw.toDouble())
                    }
                    else -> {
                        put(field.id, raw)
                    }
                }
            }
        }

    val mutatedSpec =
        buildJsonObject {
            surface.rawSpec?.forEach { (k, v) ->
                if (k != "values" && k != "submitted") put(k, v)
            }
            put("values", valuesJson)
            put("submitted", true)
        }
    val changes =
        buildJsonArray {
            add(
                buildJsonObject {
                    put("op", "submit")
                    put("values", valuesJson)
                },
            )
        }
    return encodeGentleUiEvent(surface, changes, listOf("Submitted the form"), mutatedSpec)
}

// ---------- Spec parsers ----------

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
    val isRunPlan =
        spec.gBool("run") == true ||
            spec.gStr("mode")?.equals("run", ignoreCase = true) == true ||
            spec.gBool("runPlan") == true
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
                        starts = el.gBool("starts") == true,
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
        rawFiles.mapIndexedNotNull { fileIdx, el ->
            val f = el as? JsonObject ?: return@mapIndexedNotNull null
            val path = f.gStr("path") ?: return@mapIndexedNotNull null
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
                        id = h.gStr("id") ?: "file-$fileIdx-hunk-$idx",
                        header = h.gStr("header"),
                        oldStart = h.gInt("oldStart"),
                        newStart = h.gInt("newStart"),
                        lines = lines,
                        decision = h.gStr("decision")?.trim()?.lowercase()?.takeIf { it in setOf("accepted", "rejected") },
                        applied = h.gBool("applied") == true,
                        note = h.gStr("comment") ?: h.gStr("note"),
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
                    if (combined.isNotEmpty()) listOf(ReviewHunk(id = "file-$fileIdx-hunk-0", lines = combined)) else emptyList()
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
            val defaultVal =
                when (val d = o["default"]) {
                    is JsonPrimitive -> d.contentOrNull
                    is JsonArray -> d.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(", ")
                    else -> null
                }
            FormField(
                id = o.gStr("id") ?: "field-$idx",
                label = label,
                type = o.gStr("type")?.lowercase() ?: "text",
                required = o.gBool("required") == true,
                options = options,
                defaultValue = defaultVal,
                placeholder = o.gStr("placeholder"),
                help = o.gStr("help"),
            )
        }
    val preValues =
        (spec["values"] as? JsonObject)
            ?.entries
            ?.mapNotNull { (k, v) ->
                val str = formatCellValue(v).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                k to str
            }?.toMap()
            .orEmpty()
    return GentleUiSpec.Form(
        fields = fields,
        values = preValues,
        submitted = spec.gBool("submitted") == true,
        submitLabel = spec.gStr("submitLabel"),
    )
}

private fun parseDiagram(spec: JsonObject): GentleUiSpec {
    val nodes =
        spec.gArr("nodes").orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.gStr("id") ?: o.gStr("label") ?: return@mapNotNull null
            val label = o.gStr("label") ?: id
            DiagramNode(
                id = id,
                label = label,
                kind = o.gStr("kind"),
                tech = o.gStr("tech"),
                status = o.gStr("status"),
            )
        }
    val edges =
        spec.gArr("edges").orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val from = o.gStr("from") ?: return@mapNotNull null
            val to = o.gStr("to") ?: return@mapNotNull null
            DiagramEdge(from = from, to = to, label = o.gStr("label"))
        }
    if (nodes.isEmpty() && edges.isEmpty()) return GentleUiSpec.Generic(summary = "Diagrama vacío")
    return GentleUiSpec.Diagram(
        direction = spec.gStr("direction")?.uppercase()?.takeIf { it in setOf("LR", "RL", "TB", "BT") } ?: "TB",
        nodes = nodes,
        edges = edges,
    )
}

private fun parseSequence(spec: JsonObject): GentleUiSpec {
    val participants =
        spec.gArr("participants").orEmpty().mapNotNull { el ->
            when (el) {
                is JsonPrimitive -> el.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { SequenceParticipant(it, it) }
                is JsonObject -> {
                    val id = el.gStr("id") ?: el.gStr("label") ?: return@mapNotNull null
                    SequenceParticipant(id = id, label = el.gStr("label") ?: id)
                }
                else -> null
            }
        }
    val messages =
        spec.gArr("messages").orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val from = o.gStr("from") ?: return@mapNotNull null
            val to = o.gStr("to") ?: return@mapNotNull null
            SequenceMessage(
                from = from,
                to = to,
                label = o.gStr("label") ?: "",
                isReturn = o.gStr("kind")?.equals("return", ignoreCase = true) == true,
            )
        }
    if (participants.isEmpty() && messages.isEmpty()) return GentleUiSpec.Generic(summary = "Secuencia vacía")
    return GentleUiSpec.Sequence(participants = participants, messages = messages)
}

private fun parseErd(spec: JsonObject): GentleUiSpec {
    val tables =
        spec.gArr("tables").orEmpty().mapNotNull { el ->
            val t = el as? JsonObject ?: return@mapNotNull null
            val name = t.gStr("name") ?: t.gStr("label") ?: t.gStr("id") ?: return@mapNotNull null
            val cols =
                t.gArr("columns").orEmpty().mapNotNull { cEl ->
                    when (cEl) {
                        is JsonPrimitive -> cEl.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { ErdColumn(name = it) }
                        is JsonObject -> {
                            val cname = cEl.gStr("name") ?: return@mapNotNull null
                            ErdColumn(
                                name = cname,
                                type = cEl.gStr("type"),
                                isPk = cEl.gBool("pk") == true,
                                fkTarget = cEl.gStr("fk"),
                                isUnique = cEl.gBool("unique") == true,
                            )
                        }
                        else -> null
                    }
                }
            ErdTable(name = name, columns = cols)
        }
    if (tables.isEmpty()) return GentleUiSpec.Generic(summary = "Modelo ERD vacío")
    return GentleUiSpec.Erd(tables = tables)
}

private fun parseStateMachine(spec: JsonObject): GentleUiSpec {
    val current = spec.gStr("current")
    val states =
        spec.gArr("states").orEmpty().mapNotNull { el ->
            when (el) {
                is JsonPrimitive ->
                    el.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { id ->
                        StateNode(id = id, label = id, isCurrent = current != null && id == current)
                    }
                is JsonObject -> {
                    val id = el.gStr("id") ?: el.gStr("label") ?: return@mapNotNull null
                    val label = el.gStr("label") ?: id
                    StateNode(
                        id = id,
                        label = label,
                        isCurrent = current != null && (id == current || label == current),
                    )
                }
                else -> null
            }
        }
    val transitions =
        spec.gArr("transitions").orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val from = o.gStr("from") ?: return@mapNotNull null
            val to = o.gStr("to") ?: return@mapNotNull null
            StateTransition(
                from = from,
                to = to,
                event = o.gStr("event"),
                guard = o.gStr("guard"),
            )
        }
    if (states.isEmpty() && transitions.isEmpty()) return GentleUiSpec.Generic(summary = "Máquina de estados vacía")
    return GentleUiSpec.StateMachine(current = current, states = states, transitions = transitions)
}

private fun parseHtml(spec: JsonObject): GentleUiSpec {
    val html = spec.gStr("html") ?: spec.gStr("body") ?: ""
    val css = spec.gStr("css")
    return GentleUiSpec.Html(html = html, css = css)
}

private fun JsonObject.gStr(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonObject.gInt(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

private fun JsonObject.gBool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.gArr(key: String): JsonArray? = this[key] as? JsonArray
