package dev.j3pf.rp.chat

import dev.j3pf.rp.protocol.AgentEvent
import dev.j3pf.rp.protocol.AgentHistory
import dev.j3pf.rp.protocol.AgentHistoryPage
import dev.j3pf.rp.protocol.AttachmentRef
import dev.j3pf.rp.protocol.Delivery
import dev.j3pf.rp.protocol.DeliveryMethod
import dev.j3pf.rp.protocol.Entry
import dev.j3pf.rp.protocol.EntryKind
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptResolved
import dev.j3pf.rp.protocol.SubagentInfo
import dev.j3pf.rp.protocol.TodoItem
import dev.j3pf.rp.protocol.TokenUsage
import dev.j3pf.rp.protocol.arr
import dev.j3pf.rp.protocol.bool
import dev.j3pf.rp.protocol.double
import dev.j3pf.rp.protocol.int
import dev.j3pf.rp.protocol.lenientLong
import dev.j3pf.rp.protocol.obj
import dev.j3pf.rp.protocol.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Clock

/**
 * Reductor puro `reduce(state, event) → state` del chat (PLAN-APP §4.3).
 *
 * Reglas:
 *  - `seq` ≤ `lastSeq` (misma `epoch`) se ignora: duplicados y reentregas tras reconectar.
 *  - `seq` > `lastSeq + 1` marca [ChatState.needsResync] pero se aplica igualmente.
 *  - Un `epoch` nuevo reinicia el contador (cambio de sesión: `/new`, `/resume`, reload).
 *  - Los deltas actualizan sólo el mensaje en streaming (en memoria); `message_end` es autoritativo.
 *  - Los items se desduplican por clave (`rol:timestamp`), así el historial y los eventos pueden solaparse.
 */
object ChatReducer {
    private const val MAX_PARTIAL_PARSE_LEN = 4_096

    private val lenient =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    // ───────────────────────────── Entradas ─────────────────────────────

    /** Aplica un evento en vivo (o reproducido desde el historial). [now] se inyecta para mantener la pureza. */
    fun reduce(
        state: ChatState,
        event: AgentEvent,
        now: Long = 0L,
    ): ChatState {
        var s = state
        if (event.epoch != null && event.epoch != s.epoch) {
            s =
                if (s.epoch == null) {
                    s.copy(epoch = event.epoch)
                } else {
                    s.copy(
                        epoch = event.epoch,
                        lastSeq = 0,
                        streaming = null,
                        working = false,
                        needsResync = false,
                        model = null,
                        contextTokens = null,
                        contextWindow = null,
                        contextPercent = null,
                        terminalWait = null,
                        todos = emptyList(),
                        subagents = emptyMap(),
                    )
                }
        }
        if (event.seq in 1..s.lastSeq) return s // duplicado o antiguo
        if (event.seq > s.lastSeq + 1 && s.lastSeq > 0) s = s.copy(needsResync = true)
        if (event.seq > 0) s = s.copy(lastSeq = event.seq)
        return applyEvent(s, event.e, event.seq, now)
    }

    /** Sustituye los items por el historial normalizado (`agent.snapshot` / `agent.history.entries`). */
    fun applyEntries(
        state: ChatState,
        entries: List<Entry>,
        epoch: String? = state.epoch,
    ): ChatState {
        val epochChanged = epoch != null && state.epoch != null && epoch != state.epoch
        val preservedPending =
            if (epochChanged) {
                emptyList()
            } else {
                state.items.filter { item ->
                    item is UserMsg && (item.key.startsWith("local:") || item.key.startsWith("ack:") || item.failed)
                }
            }
        val preservedPrompts =
            state.items.filterIsInstance<PromptCard>().filter { card ->
                !card.resolved || !epochChanged
            }
        val previousAttachmentsByKey =
            if (epochChanged) {
                emptyMap()
            } else {
                buildMap {
                    for (item in state.items) {
                        if (item is UserMsg && item.attachments.isNotEmpty()) {
                            put(item.key, item.attachments)
                        }
                    }
                }
            }
        val items = ArrayList<ChatItem>(preservedPending.size + entries.size)
        val keyToIndex = HashMap<String, Int>(preservedPending.size + entries.size)
        var pendingCount = 0
        for (pending in preservedPending) {
            keyToIndex[pending.key] = items.size
            items.add(pending)
            pendingCount++
        }
        val tools = LinkedHashMap<String, ToolRun>()
        val localSent = LinkedHashSet<String>()
        if (!epochChanged) {
            localSent.addAll(state.localSent)
        }
        val subagents = if (epochChanged) emptyMap() else state.subagents
        var model = if (epochChanged) null else state.model
        var contextTokens = if (epochChanged) null else state.contextTokens
        var contextWindow = if (epochChanged) null else state.contextWindow
        var contextPercent = if (epochChanged) null else state.contextPercent

        entries.forEachIndexed { index, entry ->
            val msg = entry.msg ?: JsonObject(emptyMap())
            val entryKey = if (entry.eid.isNotBlank()) "eid${entry.eid}" else "eid:anon:${entry.kind}:${entry.at}:$index"
            when (entry.kind) {
                EntryKind.USER -> {
                    if (applyUserEntryInto(items, keyToIndex, localSent, msg, entryKey, entry.at, previousAttachmentsByKey, pendingCount > 0)) {
                        pendingCount = (pendingCount - 1).coerceAtLeast(0)
                    }
                }

                EntryKind.ASSISTANT -> {
                    val item = assistantFrom(msg, keyOf(msg, "assistant", entryKey), entry.at)
                    upsertInto(items, keyToIndex, item)
                    addCallsInto(tools, item, 0L)
                    extractContextUsageValues(contextWindow, msg)?.let { (tokens, window, pct) ->
                        contextTokens = tokens
                        contextWindow = window
                        contextPercent = pct
                    }
                }

                EntryKind.TOOL_RESULT -> {
                    applyToolResultInto(tools, msg)
                }

                EntryKind.BASH -> {
                    val cmd = msg.str("command") ?: ""
                    val out = msg.str("output") ?: extractText(msg["content"]) ?: ""
                    upsertInto(items, keyToIndex, SystemNote(entryKey, NoteKind.BASH, "\$ $cmd", detail = out.ifEmpty { null }))
                }

                EntryKind.COMPACTION -> {
                    upsertInto(
                        items,
                        keyToIndex,
                        SystemNote(
                            entryKey,
                            NoteKind.COMPACTION,
                            "Contexto compactado",
                            detail = msg.str("summary"),
                        ),
                    )
                }

                EntryKind.BRANCH_SUMMARY -> {
                    upsertInto(
                        items,
                        keyToIndex,
                        SystemNote(
                            entryKey,
                            NoteKind.BRANCH_SUMMARY,
                            "Resumen de rama",
                            detail = msg.str("summary"),
                        ),
                    )
                }

                EntryKind.MODEL_CHANGE -> {
                    val label = modelLabel(msg.obj("model")) ?: msg.str("modelId") ?: msg.str("model")
                    if (label != null) model = label
                    upsertInto(items, keyToIndex, SystemNote(entryKey, NoteKind.MODEL_CHANGE, "Modelo: ${label ?: "?"}"))
                }

                else -> {
                    val isErrorNote = msg.str("kind") == "error" || msg.str("error") != null
                    val text = msg.str("text") ?: msg.str("error") ?: extractText(msg["content"])
                    if (!text.isNullOrBlank()) {
                        upsertInto(
                            items,
                            keyToIndex,
                            SystemNote(
                                entryKey,
                                if (isErrorNote) NoteKind.ERROR else NoteKind.CUSTOM,
                                text,
                                detail = msg.str("detail"),
                            ),
                        )
                    }
                }
            }
        }

        val orderedItems: ArrayList<ChatItem> =
            if (preservedPending.isNotEmpty()) {
                val stillPending = ArrayList<ChatItem>()
                val replayed = ArrayList<ChatItem>(items.size)
                for (item in items) {
                    if (item is UserMsg && (item.key.startsWith("local:") || item.key.startsWith("ack:") || item.failed)) {
                        stillPending.add(item)
                    } else {
                        replayed.add(item)
                    }
                }
                if (stillPending.isNotEmpty()) {
                    replayed.addAll(stillPending)
                    replayed
                } else {
                    items
                }
            } else {
                items
            }

        if (subagents.isNotEmpty()) {
            for (entry in tools.entries) {
                subagents[entry.key]?.let { entry.setValue(entry.value.copy(subagent = it)) }
            }
            val inlineToolCallIds = collectInlineToolCallIds(orderedItems)
            for (info in subagents.values) {
                val subKey = "subagent:${info.taskId}"
                if (subKey !in keyToIndex) {
                    val hasTool = info.taskId in tools || info.taskId in inlineToolCallIds
                    if (state.hasMoreOlder && info.status != "running" && !hasTool) {
                        continue
                    }
                    val card = SubagentCardItem(subKey, info)
                    if (!hasTool) {
                        insertSubagentCardChronologicallyInto(orderedItems, card)
                    } else {
                        orderedItems.add(card)
                    }
                    keyToIndex[subKey] = orderedItems.lastIndex
                }
            }
        }

        if (preservedPrompts.isNotEmpty()) {
            for (card in preservedPrompts) {
                if (card.key !in keyToIndex) {
                    keyToIndex[card.key] = orderedItems.size
                    orderedItems.add(card)
                }
            }
        }

        return state.copy(
            items = orderedItems,
            tools = tools,
            streaming = null,
            epoch = epoch ?: state.epoch,
            model = model,
            contextTokens = contextTokens,
            contextWindow = contextWindow,
            contextPercent = contextPercent,
            terminalWait = if (epochChanged) null else state.terminalWait,
            todos = if (epochChanged) emptyList() else state.todos,
            subagents = subagents,
            localSent = localSent,
            needsResync = false,
        )
    }

    /** `agent.history`: entradas + eventos posteriores. Los eventos con `seq` ≤ lastSeq se descartan. */
    fun applyHistory(
        state: ChatState,
        h: AgentHistory,
        now: Long = 0L,
    ): ChatState {
        var s = state
        val epochChanged = h.epoch != null && h.epoch != s.epoch
        val earliestEventSeq = h.events.minOfOrNull { it.seq }
        val hasGapOnTruncatedResume =
            h.truncated &&
                earliestEventSeq != null &&
                s.lastSeq > 0L &&
                earliestEventSeq > s.lastSeq + 1L
        val fullReplay =
            h.entries.isNotEmpty() ||
                epochChanged ||
                (s.needsResync && h.events.isNotEmpty()) ||
                hasGapOnTruncatedResume
        if (epochChanged) {
            s =
                s.copy(
                    todos = emptyList(),
                    subagents = emptyMap(),
                    hasMoreOlder = false,
                    oldestSeq = null,
                    oldestEntryIndex = null,
                    hasEarlierHistory = false,
                    historyBefore = null,
                )
        }
        val updatePagination = fullReplay || state.items.isEmpty()
        if (updatePagination) {
            s = s.copy(hasMoreOlder = h.hasMoreOlder)
        }
        if (fullReplay) {
            s = applyEntries(s, h.entries, h.epoch)
            s = s.copy(lastSeq = 0)
        }
        for (ev in h.events.sortedBy { it.seq }) s = reduce(s, ev.copy(epoch = ev.epoch ?: h.epoch), now)
        h.liveFromSeq?.let { live -> if (live > s.lastSeq) s = s.copy(lastSeq = live) }
        val openPromptCards = s.items.filter { it is PromptCard && !it.resolved }
        val finalItems =
            if (openPromptCards.isEmpty()) {
                s.items
            } else {
                val withoutOpen = s.items.filterNot { it is PromptCard && !it.resolved }
                withoutOpen + openPromptCards
            }
        val propagateEarlier = !updatePagination && h.hasEarlierHistory && !h.historyBefore.isNullOrBlank() && s.historyBefore == null
        return s.copy(
            items = finalItems,
            needsResync = false,
            hasMoreOlder = if (updatePagination) h.hasMoreOlder else s.hasMoreOlder,
            oldestSeq = if (updatePagination) h.oldestSeq else s.oldestSeq,
            oldestEntryIndex = if (updatePagination) h.oldestEntryIndex else s.oldestEntryIndex,
            hasEarlierHistory = if (updatePagination) h.hasEarlierHistory else if (propagateEarlier) true else s.hasEarlierHistory,
            historyBefore = if (updatePagination) h.historyBefore else if (propagateEarlier) h.historyBefore else s.historyBefore,
        )
    }

    /** Anteponer una página previa de historial (`agent.history.page`) sin duplicar ni pisar eventos nuevos. */
    fun prependOlderHistory(
        state: ChatState,
        page: AgentHistoryPage,
        now: Long = 0L,
    ): ChatState {
        if (page.epoch != null && state.epoch != null && page.epoch != state.epoch) {
            return state
        }
        var older = ChatState(epoch = state.epoch ?: page.epoch, hasMoreOlder = page.hasMoreOlder)
        if (page.entries.isNotEmpty()) {
            older = applyEntries(older, page.entries, older.epoch)
            older = older.copy(lastSeq = 0)
        }
        for (ev in page.events.sortedBy { it.seq }) {
            older = reduce(older, ev.copy(epoch = ev.epoch ?: older.epoch), now)
        }
        val mergedSubagents =
            when {
                older.subagents.isEmpty() -> state.subagents
                state.subagents.isEmpty() -> older.subagents
                else -> older.subagents + state.subagents
            }
        val olderInlineToolCallIds = collectInlineToolCallIds(older.items)
        val existingKeys = state.items.mapTo(HashSet(state.items.size)) { it.key }
        val newOlderItems = older.items.filter { it.key !in existingKeys }
        val filteredStateItems =
            if (olderInlineToolCallIds.isEmpty()) {
                state.items
            } else {
                state.items.filterNot { it is SubagentCardItem && it.info.taskId in olderInlineToolCallIds }
            }
        val mergedItems =
            if (newOlderItems.isEmpty()) {
                filteredStateItems
            } else {
                ArrayList<ChatItem>(newOlderItems.size + filteredStateItems.size).apply {
                    addAll(newOlderItems)
                    addAll(filteredStateItems)
                }
            }
        val rawMergedTools =
            if (older.tools.isEmpty()) {
                state.tools
            } else {
                LinkedHashMap<String, ToolRun>(older.tools.size + state.tools.size).apply {
                    putAll(older.tools)
                    putAll(state.tools)
                }
            }
        val mergedTools =
            if (mergedSubagents.isEmpty() || rawMergedTools.isEmpty()) {
                rawMergedTools
            } else {
                LinkedHashMap<String, ToolRun>(rawMergedTools.size).apply {
                    for ((id, run) in rawMergedTools) {
                        val sub = mergedSubagents[id]
                        put(id, if (sub != null && run.subagent == null) run.copy(subagent = sub) else run)
                    }
                }
            }
        val finalMergedItems =
            if (!page.hasMoreOlder && mergedSubagents.isNotEmpty()) {
                val materialized = ArrayList<ChatItem>(mergedItems)
                val presentKeys = materialized.mapTo(HashSet(materialized.size)) { it.key }
                val allInlineToolCallIds = collectInlineToolCallIds(materialized)
                for (info in mergedSubagents.values) {
                    val subKey = "subagent:${info.taskId}"
                    if (subKey !in presentKeys && info.taskId !in mergedTools && info.taskId !in allInlineToolCallIds) {
                        insertSubagentCardChronologicallyInto(materialized, SubagentCardItem(subKey, info))
                        presentKeys.add(subKey)
                    }
                }
                materialized
            } else {
                mergedItems
            }
        val transitioningOffLocalPages = state.hasMoreOlder && !page.hasMoreOlder
        val nextHasEarlierHistory =
            if (page.hasMoreOlder || (transitioningOffLocalPages && !page.hasEarlierHistory && page.historyBefore == null)) {
                state.hasEarlierHistory || page.hasEarlierHistory
            } else {
                page.hasEarlierHistory
            }
        val nextHistoryBefore =
            if (page.hasMoreOlder || (transitioningOffLocalPages && page.historyBefore == null)) {
                page.historyBefore ?: state.historyBefore
            } else {
                page.historyBefore
            }
        return state.copy(
            items = finalMergedItems,
            tools = mergedTools,
            subagents = mergedSubagents,
            hasMoreOlder = page.hasMoreOlder,
            oldestSeq = page.oldestSeq,
            oldestEntryIndex = page.oldestEntryIndex,
            hasEarlierHistory = nextHasEarlierHistory,
            historyBefore = nextHistoryBefore,
        )
    }

    fun applyPromptOpened(
        state: ChatState,
        prompt: Prompt,
    ): ChatState {
        val key = "prompt:${prompt.promptId}"
        if (state.items.any { it.key == key }) return state
        return state.copy(items = state.items + PromptCard(key, prompt))
    }

    fun applyPromptResolved(
        state: ChatState,
        r: PromptResolved,
    ): ChatState {
        val key = "prompt:${r.promptId}"
        return state.copy(
            items =
                state.items.map {
                    if (it.key == key && it is PromptCard) it.copy(resolved = true, resolvedBy = r.by, answer = r.answer) else it
                },
        )
    }

    /** Registra un texto enviado desde el móvil (burbuja optimista inmediata + estado pensando) con su [clientMsgId] (ULID). */
    fun markLocalSent(
        state: ChatState,
        text: String,
        clientMsgId: String,
        at: Long = Clock.System.now().toEpochMilliseconds(),
        imageCount: Int = 0,
        attachments: List<AttachmentRef> = emptyList(),
        delivery: String = Delivery.AUTO,
        method: String = DeliveryMethod.AUTO,
        asCommand: Boolean = false,
    ): ChatState {
        val trimmed = text.trim()
        val optimisticKey = if (clientMsgId.startsWith("local:")) clientMsgId else "local:$clientMsgId"
        val optimisticItem =
            UserMsg(
                key = optimisticKey,
                text = trimmed,
                at = at,
                fromMobile = true,
                imageCount = imageCount,
                clientMsgId = clientMsgId,
                attachments = attachments,
                delivery = delivery,
                method = method,
                asCommand = asCommand,
            )
        val nextLocalSent = if (trimmed.isNotBlank()) state.localSent + trimmed else state.localSent
        return state.copy(
            localSent = nextLocalSent,
            items = state.items + optimisticItem,
            working = true,
        )
    }

    /** Reconcilia el ack emitido por el plugin (`{ clientMsgId, disposition, error }`). */
    fun applyUserMessageAck(
        state: ChatState,
        ack: dev.j3pf.rp.protocol.UserMessageAck,
    ): ChatState {
        val isFailure = ack.isFailure || ack.disposition == "rejected"
        val failedTexts = mutableSetOf<String>()
        val nextItems =
            state.items.map { item ->
                if (
                    item is UserMsg &&
                    (
                        item.clientMsgId == ack.clientMsgId ||
                            item.key == "local:${ack.clientMsgId}" ||
                            item.key == "ack:${ack.clientMsgId}"
                    )
                ) {
                    if (isFailure && item.text.isNotBlank()) {
                        failedTexts.add(item.text.trim())
                    }
                    val nextKey =
                        if (!isFailure && item.key.startsWith("local:")) {
                            "ack:${ack.clientMsgId}"
                        } else {
                            item.key
                        }
                    item.copy(key = nextKey, failed = isFailure)
                } else {
                    item
                }
            }
        val hasActiveWork = state.streaming != null || state.tools.values.any { it.status == ToolStatus.RUNNING }
        val nextWorking =
            if (isFailure) {
                hasActiveWork || nextItems.any { it is UserMsg && (it.key.startsWith("local:") || it.key.startsWith("ack:")) && !it.failed }
            } else {
                state.working
            }
        val nextLocalSent = pruneLocalSent(state.localSent, nextItems, failedTexts)
        return state.copy(items = nextItems, working = nextWorking, localSent = nextLocalSent)
    }

    /** Marca como fallido un envío local que no pudo completarse. */
    fun markLocalFailed(
        state: ChatState,
        clientMsgId: String,
    ): ChatState {
        val targetKey = if (clientMsgId.startsWith("local:")) clientMsgId else "local:$clientMsgId"
        val ackKey = "ack:${clientMsgId.removePrefix("local:")}"
        val failedTexts = mutableSetOf<String>()
        val nextItems =
            state.items.map { item ->
                if (item is UserMsg && (item.key == targetKey || item.key == ackKey || item.clientMsgId == clientMsgId)) {
                    if (item.text.isNotBlank()) failedTexts.add(item.text.trim())
                    item.copy(failed = true)
                } else {
                    item
                }
            }
        val hasActiveWork = state.streaming != null || state.tools.values.any { it.status == ToolStatus.RUNNING }
        val hasOtherPending = nextItems.any { it is UserMsg && (it.key.startsWith("local:") || it.key.startsWith("ack:")) && !it.failed }
        val nextLocalSent = pruneLocalSent(state.localSent, nextItems, failedTexts)
        return state.copy(items = nextItems, working = hasActiveWork || hasOtherPending, localSent = nextLocalSent)
    }

    /** Vence burbujas optimistas que no recibieron confirmación tras [timeoutMs]. */
    fun expireOptimisticSends(
        state: ChatState,
        now: Long = Clock.System.now().toEpochMilliseconds(),
        timeoutMs: Long = 30_000L,
    ): ChatState {
        var modified = false
        val expiredTexts = mutableSetOf<String>()
        val nextItems =
            state.items.map { item ->
                if (item is UserMsg && item.key.startsWith("local:") && !item.failed && (now - item.at) > timeoutMs) {
                    modified = true
                    if (item.text.isNotBlank()) expiredTexts.add(item.text.trim())
                    item.copy(failed = true)
                } else {
                    item
                }
            }
        if (!modified) return state
        val hasActiveWork = state.streaming != null || state.tools.values.any { it.status == ToolStatus.RUNNING }
        val hasOtherPending = nextItems.any { it is UserMsg && (it.key.startsWith("local:") || it.key.startsWith("ack:")) && !it.failed }
        val nextLocalSent = pruneLocalSent(state.localSent, nextItems, expiredTexts)
        return state.copy(items = nextItems, working = hasActiveWork || hasOtherPending, localSent = nextLocalSent)
    }

    /** Elimina un mensaje local / optimista (p. ej. para reintentar el envío tras fallo). */
    fun removeLocal(
        state: ChatState,
        clientMsgId: String,
    ): ChatState {
        val targetKey = if (clientMsgId.startsWith("local:")) clientMsgId else "local:$clientMsgId"
        val ackKey = "ack:${clientMsgId.removePrefix("local:")}"
        val removedTexts = mutableSetOf<String>()
        val nextItems =
            state.items.filterNot { item ->
                val match = item is UserMsg && (item.clientMsgId == clientMsgId || item.key == targetKey || item.key == ackKey)
                if (match && item.text.isNotBlank()) {
                    removedTexts.add(item.text.trim())
                }
                match
            }
        val hasActiveWork = state.streaming != null || state.tools.values.any { it.status == ToolStatus.RUNNING }
        val hasPending = nextItems.any { it is UserMsg && (it.key.startsWith("local:") || it.key.startsWith("ack:")) && !it.failed }
        val nextLocalSent = pruneLocalSent(state.localSent, nextItems, removedTexts)
        return state.copy(items = nextItems, working = hasActiveWork || hasPending, localSent = nextLocalSent)
    }

    private fun pruneLocalSent(
        current: Set<String>,
        items: List<ChatItem>,
        candidatesToRemove: Set<String>,
    ): Set<String> {
        if (candidatesToRemove.isEmpty() || current.isEmpty()) return current
        val stillActiveTexts =
            items
                .asSequence()
                .filterIsInstance<UserMsg>()
                .filter { (it.key.startsWith("local:") || it.key.startsWith("ack:")) && !it.failed }
                .map { it.text.trim() }
                .filter { it.isNotEmpty() }
                .toSet()
        return current - (candidatesToRemove - stillActiveTexts)
    }

    // ───────────────────────────── Eventos ─────────────────────────────

    private fun applyEvent(
        s: ChatState,
        e: JsonObject,
        seq: Long,
        now: Long,
    ): ChatState =
        when (e.str("type")) {
            "agent_start" -> {
                s.copy(working = true)
            }

            "agent_settled" -> {
                settle(s, aborted = e.bool("aborted") == true)
            }

            "message_start" -> {
                messageStart(s, e)
            }

            "message_delta" -> {
                messageDelta(s, e)
            }

            "message_end" -> {
                messageEnd(s, e.obj("message"), seq, now)
            }

            "tool_execution_start" -> {
                toolStart(s, e, now)
            }

            "tool_execution_update" -> {
                toolUpdate(s, e, now)
            }

            "tool_execution_end" -> {
                toolEnd(s, e, now)
            }

            "session_info_changed" -> {
                val name = e.str("name") ?: e.obj("session")?.str("name")
                if (name == null) {
                    s
                } else {
                    s.copy(
                        sessionName = name,
                        items = appendUniqueSystemNote(s.items, seq, "rename", NoteKind.SESSION_RENAMED, "Sesión renombrada: $name"),
                    )
                }
            }

            "model_select" -> {
                val label = modelLabel(e.obj("model")) ?: e.str("model")
                if (label == null) {
                    s
                } else {
                    s.copy(
                        model = label,
                        items = appendUniqueSystemNote(s.items, seq, "model", NoteKind.MODEL_CHANGE, "Modelo: $label"),
                    )
                }
            }

            "thinking_level_select" -> {
                val level = e.str("level") ?: e.str("thinking")
                if (level == null) {
                    s
                } else {
                    s.copy(
                        thinkingLevel = level,
                        items = appendUniqueSystemNote(s.items, seq, "thinking", NoteKind.THINKING_LEVEL, "Razonamiento: $level"),
                    )
                }
            }

            "session_compact" -> {
                s.copy(
                    items =
                        appendUniqueSystemNote(
                            s.items,
                            seq,
                            "compact",
                            NoteKind.COMPACTION,
                            "Contexto compactado",
                            detail = e.str("summary") ?: e.obj("entry")?.str("summary"),
                        ),
                )
            }

            "terminal_wait" -> {
                val active = e.bool("active") ?: true
                s.copy(terminalWait = if (active) TerminalWaitInfo(e.str("kind"), e.str("title")) else null)
            }

            "todo_update" -> {
                todoUpdate(s, e)
            }

            "subagent_update" -> {
                subagentUpdate(s, e, now)
            }

            "error" -> {
                val msg = e.str("message") ?: e.str("error") ?: e.str("text")
                if (msg.isNullOrBlank()) {
                    s
                } else {
                    s.copy(
                        items =
                            appendUniqueSystemNote(
                                s.items,
                                seq,
                                "error",
                                NoteKind.ERROR,
                                msg,
                                detail = e.str("detail"),
                            ),
                    )
                }
            }

            else -> {
                s
            } // turn_start/turn_end y desconocidos: sin efecto
        }

    private fun settle(
        s: ChatState,
        aborted: Boolean,
    ): ChatState {
        val settledSubStatus = if (aborted) "aborted" else "done"
        val st = s.streaming
        val baseItems =
            if (st != null && st.blocks.isNotEmpty()) {
                val settledKey = uniqueSettledKey(s.items, "settled:${s.lastSeq}:${st.at}")
                s.items + st.copy(key = settledKey, streaming = false, stopReason = if (aborted) "aborted" else st.stopReason)
            } else {
                s.items
            }
        val items =
            baseItems.map { item ->
                if (item is SubagentCardItem && item.info.status == "running") {
                    item.copy(info = item.info.copy(status = settledSubStatus))
                } else {
                    item
                }
            }
        val tools =
            s.tools.mapValues { (_, t) ->
                val updatedSub =
                    t.subagent?.let { sub ->
                        if (sub.status == "running") sub.copy(status = settledSubStatus) else sub
                    }
                if (t.status == ToolStatus.RUNNING) {
                    t.copy(
                        status = ToolStatus.ERROR,
                        isError = true,
                        result = t.result ?: "Interrumpido",
                        subagent = updatedSub,
                    )
                } else if (updatedSub != t.subagent) {
                    t.copy(subagent = updatedSub)
                } else {
                    t
                }
            }
        val subagents =
            s.subagents.mapValues { (_, sub) ->
                if (sub.status == "running") sub.copy(status = settledSubStatus) else sub
            }
        return s.copy(working = false, streaming = null, items = items, tools = tools, subagents = subagents, terminalWait = null)
    }

    private fun uniqueSettledKey(
        items: List<ChatItem>,
        baseKey: String,
    ): String {
        if (items.none { it.key == baseKey }) return baseKey
        var suffix = 1
        while (items.any { it.key == "$baseKey:$suffix" }) {
            suffix++
        }
        return "$baseKey:$suffix"
    }

    private fun messageStart(
        s: ChatState,
        e: JsonObject,
    ): ChatState {
        val msg = e.obj("message")
        return when (msg?.str("role")) {
            "assistant", null -> {
                if (s.streaming == null) {
                    s.copy(streaming = AssistantMsg(key = "stream", streaming = true, model = msg?.str("model")))
                } else {
                    s
                }
            }

            else -> {
                s
            } // los mensajes de usuario / toolResult se materializan en message_end
        }
    }

    private fun messageDelta(
        s: ChatState,
        e: JsonObject,
    ): ChatState {
        val idx = e.int("contentIndex") ?: 0
        if (idx < 0 || idx > 64) return s
        val kind = e.str("kind") ?: "text"
        val delta = e.str("delta") ?: return s
        val base = s.streaming ?: AssistantMsg(key = "stream", streaming = true)
        val blocks = base.blocks.toMutableList()
        while (blocks.size <= idx) blocks.add(Block.Text(""))
        blocks[idx] =
            when (kind) {
                "thinking" -> {
                    Block.Thinking(((blocks[idx] as? Block.Thinking)?.text ?: "") + delta)
                }

                "toolcall" -> {
                    val prev = blocks[idx] as? Block.ToolCall ?: Block.ToolCall(null, null)
                    val raw =
                        if (prev.rawArgs.length > MAX_PARTIAL_PARSE_LEN) {
                            prev.rawArgs
                        } else {
                            prev.rawArgs + delta
                        }
                    prev.copy(
                        toolCallId = e.str("toolCallId") ?: prev.toolCallId,
                        name = e.str("name") ?: e.str("toolName") ?: prev.name,
                        rawArgs = raw,
                        args = if (raw.length <= MAX_PARTIAL_PARSE_LEN) parsePartial(raw) ?: prev.args else prev.args,
                    )
                }

                else -> {
                    Block.Text(((blocks[idx] as? Block.Text)?.text ?: "") + delta)
                }
            }
        return s.copy(streaming = base.copy(blocks = blocks))
    }

    private fun messageEnd(
        s: ChatState,
        msg: JsonObject?,
        seq: Long,
        now: Long,
    ): ChatState {
        if (msg == null) return s
        return when (msg.str("role")) {
            "assistant" -> {
                val item = assistantFrom(msg, keyOf(msg, "assistant", "seq$seq"))
                val next = s.copy(streaming = null, items = upsert(s.items, item), tools = withCalls(s.tools, item, now))
                extractContextUsage(next, msg)
            }

            "user" -> {
                userMessage(s, msg, "seq$seq")
            }

            "toolResult" -> {
                toolResultMessage(s, msg)
            }

            else -> {
                s
            }
        }
    }

    // ─────────────────────── Herramientas ───────────────────────

    private fun toolStart(
        s: ChatState,
        e: JsonObject,
        now: Long,
    ): ChatState {
        val id = e.str("toolCallId") ?: return s
        val prev = s.tools[id]
        val run =
            (prev ?: ToolRun(id, e.str("toolName") ?: e.str("name") ?: "?", startedAt = now)).copy(
                name = e.str("toolName") ?: e.str("name") ?: prev?.name ?: "?",
                args = e["args"] ?: prev?.args,
                status = ToolStatus.RUNNING,
                startedAt = now,
            )
        return s.copy(tools = s.tools + (id to run))
    }

    private fun toolUpdate(
        s: ChatState,
        e: JsonObject,
        now: Long,
    ): ChatState {
        val id = e.str("toolCallId") ?: return s
        val prev = s.tools[id] ?: ToolRun(id, e.str("toolName") ?: "?", startedAt = now)
        val toolName = e.str("toolName") ?: prev.name
        val partialResult = e["partialResult"]
        val text = extractText(partialResult) ?: prev.partial
        val newGentleUi =
            if (toolName == "gentle_ui") {
                parseGentleUiSurface(partialResult.obj()?.get("details"))
            } else {
                null
            }
        return s.copy(
            tools =
                s.tools +
                    (
                        id to
                            prev.copy(
                                name = toolName,
                                partial = text,
                                args = e["args"] ?: prev.args,
                                gentleUi = newGentleUi ?: prev.gentleUi,
                            )
                    ),
        )
    }

    private fun toolEnd(
        s: ChatState,
        e: JsonObject,
        now: Long,
    ): ChatState {
        val id = e.str("toolCallId") ?: return s
        val prev = s.tools[id] ?: ToolRun(id, e.str("toolName") ?: "?", startedAt = now)
        val result = e["result"]
        val isError = e.bool("isError") ?: result.obj()?.bool("isError") ?: false
        val toolName = e.str("toolName") ?: prev.name
        val newImages = extractImages(result)
        val newGentleUi =
            if (toolName == "gentle_ui") {
                parseGentleUiSurface(result.obj()?.get("details"))
            } else {
                null
            }
        val run =
            prev.copy(
                name = toolName,
                status = if (isError) ToolStatus.ERROR else ToolStatus.OK,
                isError = isError,
                result = extractText(result) ?: prev.result,
                truncated = result.obj()?.bool("truncated") ?: e.bool("truncated") ?: false,
                partial = null,
                durationMs = if (prev.startedAt > 0 && now >= prev.startedAt) now - prev.startedAt else prev.durationMs,
                images = newImages.ifEmpty { prev.images },
                gentleUi = newGentleUi ?: prev.gentleUi,
            )
        return s.copy(tools = s.tools + (id to run))
    }

    private fun toolResultMessage(
        s: ChatState,
        msg: JsonObject,
    ): ChatState {
        val id = msg.str("toolCallId") ?: return s
        val prev = s.tools[id]
        val toolName = msg.str("toolName") ?: prev?.name ?: "?"
        val newImages = extractImages(msg["content"])
        val newGentleUi =
            if (toolName == "gentle_ui") {
                parseGentleUiSurface(msg["details"])
            } else {
                null
            }
        if (prev != null && prev.status != ToolStatus.RUNNING) {
            val needImages = newImages.isNotEmpty() && prev.images.isEmpty()
            val needGentleUi = newGentleUi != null && prev.gentleUi == null
            return if (needImages || needGentleUi) {
                s.copy(
                    tools =
                        s.tools +
                            (
                                id to
                                    prev.copy(
                                        images = if (needImages) newImages else prev.images,
                                        gentleUi = if (needGentleUi) newGentleUi else prev.gentleUi,
                                    )
                            ),
                )
            } else {
                s
            }
        }
        val isError = msg.bool("isError") ?: false
        val run =
            (prev ?: ToolRun(id, toolName)).copy(
                status = if (isError) ToolStatus.ERROR else ToolStatus.OK,
                isError = isError,
                result = extractText(msg["content"]),
                partial = null,
                images = newImages.ifEmpty { prev?.images.orEmpty() },
                gentleUi = newGentleUi ?: prev?.gentleUi,
            )
        return s.copy(tools = s.tools + (id to run))
    }

    private fun withCalls(
        tools: Map<String, ToolRun>,
        item: AssistantMsg,
        now: Long,
    ): Map<String, ToolRun> {
        var mutable: LinkedHashMap<String, ToolRun>? = null
        for (b in item.blocks) {
            if (b is Block.ToolCall && b.toolCallId != null) {
                val map = mutable ?: LinkedHashMap(tools).also { mutable = it }
                val prev = map[b.toolCallId]
                map[b.toolCallId] =
                    prev?.copy(args = b.args ?: prev.args, name = b.name ?: prev.name)
                        ?: ToolRun(b.toolCallId, b.name ?: "?", b.args, startedAt = now)
            }
        }
        return mutable ?: tools
    }

    private fun addCallsInto(
        tools: MutableMap<String, ToolRun>,
        item: AssistantMsg,
        now: Long,
    ) {
        for (b in item.blocks) {
            if (b is Block.ToolCall && b.toolCallId != null) {
                val prev = tools[b.toolCallId]
                tools[b.toolCallId] =
                    prev?.copy(args = b.args ?: prev.args, name = b.name ?: prev.name)
                        ?: ToolRun(b.toolCallId, b.name ?: "?", b.args, startedAt = now)
            }
        }
    }

    private fun applyToolResultInto(
        tools: MutableMap<String, ToolRun>,
        msg: JsonObject,
    ) {
        val id = msg.str("toolCallId") ?: return
        val prev = tools[id]
        val toolName = msg.str("toolName") ?: prev?.name ?: "?"
        val newImages = extractImages(msg["content"])
        val newGentleUi =
            if (toolName == "gentle_ui") {
                parseGentleUiSurface(msg["details"])
            } else {
                null
            }
        if (prev != null && prev.status != ToolStatus.RUNNING) {
            val needImages = newImages.isNotEmpty() && prev.images.isEmpty()
            val needGentleUi = newGentleUi != null && prev.gentleUi == null
            if (needImages || needGentleUi) {
                tools[id] =
                    prev.copy(
                        images = if (needImages) newImages else prev.images,
                        gentleUi = if (needGentleUi) newGentleUi else prev.gentleUi,
                    )
            }
            return
        }
        val isError = msg.bool("isError") ?: false
        tools[id] =
            (prev ?: ToolRun(id, toolName)).copy(
                status = if (isError) ToolStatus.ERROR else ToolStatus.OK,
                isError = isError,
                result = extractText(msg["content"]),
                partial = null,
                images = newImages.ifEmpty { prev?.images.orEmpty() },
                gentleUi = newGentleUi ?: prev?.gentleUi,
            )
    }

    // ─────────────────────── TODOs y Subagentes ───────────────────────

    private fun todoUpdate(
        s: ChatState,
        e: JsonObject,
    ): ChatState {
        val tasksElem = e.arr("tasks") ?: (e["tasks"] as? JsonArray)
        val tasks =
            tasksElem?.mapNotNull { el ->
                val o = el.obj() ?: return@mapNotNull null
                TodoItem(
                    id = o.str("id") ?: "0",
                    title = o.str("title") ?: "",
                    status = o.str("status") ?: "pending",
                    note = o.str("note"),
                )
            } ?: emptyList()
        return s.copy(todos = tasks)
    }

    private fun subagentUpdate(
        s: ChatState,
        e: JsonObject,
        now: Long,
    ): ChatState {
        val taskId = e.str("taskId") ?: e.str("id") ?: "subagent-${e.str("agent") ?: "unknown"}"
        val prev = s.subagents[taskId]
        val tokensObj = e.obj("tokens")
        val tokenUsage =
            if (tokensObj != null) {
                TokenUsage(
                    input = tokensObj.lenientLong("input") ?: 0L,
                    output = tokensObj.lenientLong("output") ?: 0L,
                    cacheRead = tokensObj.lenientLong("cacheRead") ?: 0L,
                    cacheWrite = tokensObj.lenientLong("cacheWrite") ?: 0L,
                    total = tokensObj.lenientLong("total") ?: 0L,
                    cost = tokensObj.double("cost"),
                )
            } else {
                prev?.tokens
            }

        val toolsList = (e.arr("tools") ?: (e["tools"] as? JsonArray))?.mapNotNull { it.str() } ?: emptyList()

        val resolvedStatus = e.str("status") ?: prev?.status ?: "running"
        val resolvedStartedAt = e.lenientLong("startedAt") ?: prev?.startedAt ?: now
        val resolvedEndedAt = e.lenientLong("endedAt") ?: prev?.endedAt
        val resolvedDurationMs =
            e.lenientLong("durationMs")
                ?: if (resolvedStatus != "running") {
                    when {
                        resolvedEndedAt != null && resolvedEndedAt >= resolvedStartedAt -> resolvedEndedAt - resolvedStartedAt
                        now > 0L && now >= resolvedStartedAt -> now - resolvedStartedAt
                        else -> prev?.durationMs
                    }
                } else {
                    prev?.durationMs
                }

        val info =
            SubagentInfo(
                taskId = taskId,
                agent = e.str("agent") ?: prev?.agent ?: "subagent",
                label = e.str("label") ?: prev?.label,
                status = resolvedStatus,
                model = e.str("model") ?: prev?.model,
                thinking = e.str("thinking") ?: prev?.thinking,
                startedAt = resolvedStartedAt,
                endedAt = resolvedEndedAt,
                durationMs = resolvedDurationMs,
                turns = e.int("turns") ?: prev?.turns ?: 0,
                toolCalls = e.int("toolCalls") ?: prev?.toolCalls ?: 0,
                tokens = tokenUsage,
                cost = e.double("cost") ?: prev?.cost,
                error = e.str("error") ?: prev?.error,
                result = e.str("result") ?: prev?.result,
                tools = if (toolsList.isNotEmpty()) toolsList else (prev?.tools ?: emptyList()),
                swarmRole = e.str("swarmRole") ?: prev?.swarmRole,
                workflowPhase = e.str("workflowPhase") ?: prev?.workflowPhase,
            )

        val prevTool = s.tools[taskId]
        val tools =
            if (prevTool != null) {
                s.tools + (taskId to prevTool.copy(subagent = info))
            } else {
                s.tools
            }

        val itemKey = "subagent:$taskId"
        val idx = s.items.indexOfFirst { it.key == itemKey }
        val card = SubagentCardItem(itemKey, info)
        val items =
            if (idx >= 0) {
                s.items.mapIndexed { i, itm -> if (i == idx) card else itm }
            } else {
                val hasTool = taskId in tools || hasInlineToolCall(s.items, taskId)
                when {
                    // Completed subagent whose ToolCall lives in an unloaded older page: keep cached in `subagents`
                    // so `prependOlderHistory` hydrates it in chronological order without piling cards at the bottom.
                    s.hasMoreOlder && info.status != "running" && !hasTool -> s.items
                    !hasTool -> insertSubagentCardChronologically(s.items, card)
                    else -> s.items + card
                }
            }

        return s.copy(
            subagents = s.subagents + (taskId to info),
            tools = tools,
            items = items,
        )
    }

    private fun hasInlineToolCall(
        items: List<ChatItem>,
        toolCallId: String,
    ): Boolean =
        items.any { item ->
            item is AssistantMsg && item.blocks.any { it is Block.ToolCall && it.toolCallId == toolCallId }
        }

    private fun collectInlineToolCallIds(items: List<ChatItem>): Set<String> {
        val ids = HashSet<String>()
        for (item in items) {
            if (item is AssistantMsg) {
                for (block in item.blocks) {
                    if (block is Block.ToolCall && block.toolCallId != null) {
                        ids.add(block.toolCallId)
                    }
                }
            }
        }
        return ids
    }

    private fun itemTimestampOf(item: ChatItem): Long? =
        when (item) {
            is UserMsg -> item.at.takeIf { it > 0L }
            is AssistantMsg -> item.at.takeIf { it > 0L }
            is SubagentCardItem -> item.info.startedAt.takeIf { it > 0L }
            is PromptCard -> item.prompt.openedAt?.takeIf { it > 0L }
            is SystemNote -> null
        }

    private fun insertSubagentCardChronologically(
        items: List<ChatItem>,
        card: SubagentCardItem,
    ): List<ChatItem> {
        val ts = card.info.startedAt
        if (ts <= 0L || items.isEmpty()) return items + card
        val insertIdx =
            items.indexOfFirst { item ->
                val itemTs = itemTimestampOf(item)
                itemTs != null && itemTs > ts
            }
        if (insertIdx < 0) return items + card
        return ArrayList<ChatItem>(items.size + 1).apply {
            addAll(items.subList(0, insertIdx))
            add(card)
            addAll(items.subList(insertIdx, items.size))
        }
    }

    private fun insertSubagentCardChronologicallyInto(
        items: ArrayList<ChatItem>,
        card: SubagentCardItem,
    ) {
        val ts = card.info.startedAt
        if (ts <= 0L || items.isEmpty()) {
            items.add(card)
            return
        }
        val insertIdx =
            items.indexOfFirst { item ->
                val itemTs = itemTimestampOf(item)
                itemTs != null && itemTs > ts
            }
        if (insertIdx < 0) {
            items.add(card)
        } else {
            items.add(insertIdx, card)
        }
    }

    // ─────────────────────── Historial ───────────────────────

    private fun upsertInto(
        items: MutableList<ChatItem>,
        keyToIndex: MutableMap<String, Int>,
        item: ChatItem,
    ) {
        val existingIdx = keyToIndex[item.key]
        if (existingIdx != null && existingIdx < items.size && items[existingIdx].key == item.key) {
            items[existingIdx] = item
            return
        }
        keyToIndex[item.key] = items.size
        items.add(item)
    }

    private fun applyUserEntryInto(
        items: MutableList<ChatItem>,
        keyToIndex: MutableMap<String, Int>,
        localSent: MutableSet<String>,
        msg: JsonObject,
        fallback: String,
        at: Long,
        previousAttachmentsByKey: Map<String, List<AttachmentRef>> = emptyMap(),
        hasPending: Boolean = true,
    ): Boolean {
        val parsed = parseUserContent(msg["content"])
        val text = parsed.text
        val images = parsed.images
        val hasMobileAttachment = parsed.hasMobileAttachment
        val trimmed = text.trim()
        val cId = msg.str("clientMsgId")
        val localIdx =
            if (!hasPending) {
                -1
            } else {
                items.indexOfFirst {
                    if (it !is UserMsg || (!it.key.startsWith("local:") && !it.key.startsWith("ack:"))) {
                        false
                    } else if (cId != null && (it.clientMsgId == cId || it.key == "local:$cId" || it.key == "ack:$cId")) {
                        true
                    } else if (it.failed || (cId != null && it.clientMsgId != null)) {
                        false
                    } else {
                        val localText = it.text.trim()
                        matchesLocalText(trimmed, localText) ||
                            (trimmed.isBlank() && images > 0 && it.imageCount == images) ||
                            (trimmed.isBlank() && hasMobileAttachment && it.attachments.isNotEmpty())
                    }
                }
            }
        val prevLocal = if (localIdx >= 0) items[localIdx] as? UserMsg else null
        val origin = msg.str("origin")
        val mobile =
            localIdx >= 0 ||
                hasMobileAttachment ||
                msg.bool("rp") == true ||
                origin == "rp" ||
                origin == "mobile" ||
                localSent.any { matchesLocalText(trimmed, it) } ||
                (cId != null && hasPending && items.any { it is UserMsg && (it.clientMsgId == cId || it.key == "local:$cId" || it.key == "ack:$cId") })
        val itemKey = keyOf(msg, "user", fallback)
        val fallbackAttachments =
            prevLocal?.attachments?.takeIf { it.isNotEmpty() }
                ?: previousAttachmentsByKey[itemKey]
                ?: emptyList()
        val restoredAttachments =
            mergeUserAttachments(
                parsedImages = parsed.imageRefs,
                parsedFiles = parsed.fileRefs,
                fallback = fallbackAttachments,
            )
        val item =
            UserMsg(
                key = itemKey,
                text = text,
                at = msg.lenientLong("timestamp") ?: at.takeIf { it > 0 } ?: prevLocal?.at ?: 0,
                fromMobile = mobile,
                imageCount = maxOf(images, prevLocal?.imageCount ?: 0, restoredAttachments.count { it.mime.startsWith("image/") }),
                clientMsgId = cId ?: prevLocal?.clientMsgId,
                attachments = restoredAttachments,
                delivery = prevLocal?.delivery ?: Delivery.AUTO,
                method = prevLocal?.method ?: DeliveryMethod.AUTO,
                asCommand = prevLocal?.asCommand ?: false,
            )
        val existingIdx = keyToIndex[item.key]
        if (existingIdx != null && existingIdx < items.size && items[existingIdx].key == item.key) {
            if (item.attachments.isNotEmpty()) {
                val existing = items[existingIdx] as? UserMsg
                if (existing != null && item.attachments.size > existing.attachments.size) {
                    items[existingIdx] =
                        existing.copy(attachments = item.attachments, imageCount = maxOf(existing.imageCount, item.imageCount))
                }
            }
            return false
        }
        val matchedPending = localIdx >= 0
        if (matchedPending) {
            val removed = items.removeAt(localIdx)
            keyToIndex.remove(removed.key)
            for (i in localIdx until items.size) {
                keyToIndex[items[i].key] = i
            }
        }
        keyToIndex[item.key] = items.size
        items.add(item)
        val prevTrimmed = prevLocal?.text?.trim().orEmpty()
        if (trimmed.isNotBlank()) localSent.remove(trimmed)
        if (prevTrimmed.isNotBlank()) localSent.remove(prevTrimmed)
        return matchedPending
    }

    private val MOBILE_ATTACHMENT_RE =
        Regex("""^\[Archivo adjunto desde el móvil:\s+(.+?)\s+\(([^,()]+),\s*([^()]+)\)\]$""")
    private val MOBILE_ATTACHMENT_UNAVAILABLE_RE =
        Regex("""^\[Adjunto no disponible:\s+(.+)\]$""")
    private val INBOX_TIMESTAMP_PREFIX_RE = Regex("""^\d{8}-\d{6}-""")
    private val FORMATTED_SIZE_RE = Regex("""^(\d+(?:\.\d+)?)\s*(B|KB|MB|GB)$""", RegexOption.IGNORE_CASE)

    private data class ParsedUserContent(
        val text: String,
        val images: Int,
        val hasMobileAttachment: Boolean,
        val imageRefs: List<AttachmentRef> = emptyList(),
        val fileRefs: List<AttachmentRef> = emptyList(),
    )

    private fun mergeUserAttachments(
        parsedImages: List<AttachmentRef>,
        parsedFiles: List<AttachmentRef>,
        fallback: List<AttachmentRef>,
    ): List<AttachmentRef> {
        val resolvedImages =
            parsedImages.takeIf { it.isNotEmpty() }
                ?: fallback.filter { it.mime.startsWith("image/", ignoreCase = true) }
        val fallbackFiles = fallback.filterNot { it.mime.startsWith("image/", ignoreCase = true) }
        val resolvedFiles =
            if (fallbackFiles.isNotEmpty() && fallbackFiles.size >= parsedFiles.size) {
                fallbackFiles
            } else {
                parsedFiles.ifEmpty { fallbackFiles }
            }
        return resolvedImages + resolvedFiles
    }

    private fun parseFormattedSizeBytes(raw: String): Long {
        val match = FORMATTED_SIZE_RE.matchEntire(raw.trim()) ?: return 0L
        val value = match.groupValues[1].toDoubleOrNull() ?: return 0L
        val mult =
            when (match.groupValues[2].uppercase()) {
                "B" -> 1.0
                "KB" -> 1024.0
                "MB" -> 1024.0 * 1024.0
                "GB" -> 1024.0 * 1024.0 * 1024.0
                else -> 1.0
            }
        return (value * mult).toLong().coerceAtLeast(0L)
    }

    private fun cleanMobileAttachmentName(rawPath: String): String {
        val base =
            rawPath
                .trim()
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .ifBlank { rawPath.trim() }
        return INBOX_TIMESTAMP_PREFIX_RE.replaceFirst(base, "").ifBlank { base }
    }

    private fun matchesLocalText(
        trimmed: String,
        localText: String,
    ): Boolean {
        if (trimmed.isBlank() || localText.isEmpty()) return false
        if (trimmed == localText) return true
        if (localText.length < 3 || !trimmed.endsWith(localText)) return false
        val boundaryIdx = trimmed.length - localText.length - 1
        return boundaryIdx < 0 || !trimmed[boundaryIdx].isLetterOrDigit()
    }

    private fun userMessage(
        s: ChatState,
        msg: JsonObject,
        fallback: String,
        at: Long = 0,
    ): ChatState {
        val parsed = parseUserContent(msg["content"])
        val text = parsed.text
        val images = parsed.images
        val hasMobileAttachment = parsed.hasMobileAttachment
        val trimmed = text.trim()
        val cId = msg.str("clientMsgId")
        val localIdx =
            s.items.indexOfFirst {
                if (it !is UserMsg || (!it.key.startsWith("local:") && !it.key.startsWith("ack:"))) {
                    false
                } else if (cId != null && (it.clientMsgId == cId || it.key == "local:$cId" || it.key == "ack:$cId")) {
                    true
                } else if (it.failed || (cId != null && it.clientMsgId != null)) {
                    false
                } else {
                    val localText = it.text.trim()
                    matchesLocalText(trimmed, localText) ||
                        (trimmed.isBlank() && images > 0 && it.imageCount == images) ||
                        (trimmed.isBlank() && hasMobileAttachment && it.attachments.isNotEmpty())
                }
            }
        val prevLocal = if (localIdx >= 0) s.items[localIdx] as? UserMsg else null
        val mobile =
            localIdx >= 0 ||
                hasMobileAttachment ||
                msg.bool("rp") == true ||
                msg.str("origin") in setOf("rp", "mobile") ||
                s.localSent.any { matchesLocalText(trimmed, it) } ||
                (cId != null && s.items.any { it is UserMsg && (it.clientMsgId == cId || it.key == "local:$cId" || it.key == "ack:$cId") })
        val itemKey = keyOf(msg, "user", fallback)
        val restoredAttachments =
            mergeUserAttachments(
                parsedImages = parsed.imageRefs,
                parsedFiles = parsed.fileRefs,
                fallback = prevLocal?.attachments ?: emptyList(),
            )
        val item =
            UserMsg(
                key = itemKey,
                text = text,
                at = msg.lenientLong("timestamp") ?: at.takeIf { it > 0 } ?: prevLocal?.at ?: 0,
                fromMobile = mobile,
                imageCount = maxOf(images, prevLocal?.imageCount ?: 0, restoredAttachments.count { it.mime.startsWith("image/") }),
                clientMsgId = cId ?: prevLocal?.clientMsgId,
                attachments = restoredAttachments,
                delivery = prevLocal?.delivery ?: Delivery.AUTO,
                method = prevLocal?.method ?: DeliveryMethod.AUTO,
                asCommand = prevLocal?.asCommand ?: false,
            )
        val existingIdx = s.items.indexOfFirst { it.key == item.key }
        if (existingIdx >= 0) {
            val existing = s.items[existingIdx] as? UserMsg
            return if (existing != null && item.attachments.size > existing.attachments.size) {
                val updated =
                    existing.copy(
                        attachments = item.attachments,
                        imageCount = maxOf(existing.imageCount, item.imageCount),
                    )
                s.copy(items = s.items.toMutableList().also { it[existingIdx] = updated })
            } else {
                s
            }
        }
        val nextItems =
            if (localIdx >= 0) {
                s.items.toMutableList().also { list ->
                    if (fallback.startsWith("eid")) {
                        list.removeAt(localIdx)
                        list.add(item)
                    } else {
                        list[localIdx] = item
                    }
                }
            } else {
                s.items + item
            }
        val prevTrimmed = prevLocal?.text?.trim().orEmpty()
        val nextLocalSent =
            s.localSent
                .let { if (trimmed.isNotBlank()) it - trimmed else it }
                .let { if (prevTrimmed.isNotBlank()) it - prevTrimmed else it }
        return s.copy(items = nextItems, localSent = nextLocalSent)
    }

    private fun assistantFrom(
        msg: JsonObject,
        key: String,
        at: Long = 0,
    ): AssistantMsg {
        val blocks = mutableListOf<Block>()
        val content = msg["content"]
        if (content is JsonPrimitive) {
            content.str()?.let { blocks.add(Block.Text(it)) }
        } else {
            for (b in content.arr().orEmpty()) {
                val o = b.obj() ?: continue
                when (o.str("type")) {
                    "text" -> {
                        blocks.add(Block.Text(o.str("text") ?: ""))
                    }

                    "thinking" -> {
                        blocks.add(Block.Thinking(o.str("thinking") ?: o.str("text") ?: ""))
                    }

                    "toolCall" -> {
                        blocks.add(
                            Block.ToolCall(o.str("id"), o.str("name"), o["arguments"] ?: o["args"]),
                        )
                    }

                    "image_ref", "image" -> {
                        blocks.add(parseImageRef(o))
                    }
                }
            }
        }
        return AssistantMsg(
            key = key,
            blocks = blocks,
            at = msg.lenientLong("timestamp") ?: at,
            model = msg.str("model"),
            stopReason = msg.str("stopReason"),
            error = msg.str("errorMessage"),
        )
    }

    // ─────────────────────── Utilidades ───────────────────────

    private fun keyOf(
        msg: JsonObject,
        role: String,
        fallback: String,
    ): String {
        val ts = msg.lenientLong("timestamp")
        return if (ts != null) "$role:$ts" else "$role:$fallback"
    }

    private fun upsert(
        items: List<ChatItem>,
        item: ChatItem,
    ): List<ChatItem> {
        if (items.isEmpty()) return listOf(item)
        if (items.last().key == item.key) return items.toMutableList().also { it[items.lastIndex] = item }
        val i = items.indexOfFirst { it.key == item.key }
        return if (i >= 0) items.toMutableList().also { it[i] = item } else items + item
    }

    private fun modelLabel(model: JsonObject?): String? = model?.str("id") ?: model?.str("name")

    private fun extractContextUsageValues(
        currentWindow: Int?,
        msg: JsonObject,
    ): Triple<Int, Int, Int>? {
        val usage = msg.obj("usage") ?: msg.obj("contextUsage") ?: return null
        val total =
            usage.int("totalTokens")
                ?: usage.int("tokens")
                ?: run {
                    val inp = usage.int("input") ?: usage.int("input_tokens") ?: 0
                    val out = usage.int("output") ?: usage.int("output_tokens") ?: 0
                    val cr =
                        usage.int("cacheRead")
                            ?: usage.int("cache_read_tokens")
                            ?: usage.int("cache_read_input_tokens")
                            ?: 0
                    val cw =
                        usage.int("cacheWrite")
                            ?: usage.int("cache_write_tokens")
                            ?: usage.int("cache_creation_input_tokens")
                            ?: 0
                    (inp + out + cr + cw).takeIf { it > 0 }
                }
                ?: return null
        if (total <= 0) return null
        val window = (usage.int("contextWindow") ?: currentWindow ?: 200_000).coerceAtLeast(1)
        val pct =
            usage.int("contextPercent")
                ?: kotlin.math
                    .round((total.toDouble() / window) * 100.0)
                    .toInt()
                    .coerceIn(0, 100)
        return Triple(total, window, pct)
    }

    private fun extractContextUsage(
        s: ChatState,
        msg: JsonObject,
    ): ChatState {
        val (total, window, pct) = extractContextUsageValues(s.contextWindow, msg) ?: return s
        return s.copy(contextTokens = total, contextWindow = window, contextPercent = pct)
    }

    /** Texto y número de imágenes de `content` (cadena o lista de bloques). */
    fun userContent(content: JsonElement?): Pair<String, Int> {
        val parsed = parseUserContent(content)
        return parsed.text to parsed.images
    }

    private fun parseImageRef(o: JsonObject): Block.Image =
        Block.Image(
            blobId = o.str("blobId")?.takeIf { it.isNotBlank() },
            mimeType = o.str("mimeType") ?: o.str("mime") ?: "image/png",
            bytes = o.lenientLong("bytes") ?: o.lenientLong("size") ?: 0L,
            filename = o.str("filename") ?: o.str("name"),
            width = o.int("width")?.takeIf { it > 0 },
            height = o.int("height")?.takeIf { it > 0 },
            sha256 = o.str("sha256")?.takeIf { it.isNotBlank() },
        )

    private fun extractImages(el: JsonElement?): List<Block.Image> =
        when (el) {
            null, is JsonPrimitive -> emptyList()
            is JsonArray ->
                el.mapNotNull { b ->
                    val o = b.obj() ?: return@mapNotNull null
                    val t = o.str("type")
                    if (t == "image_ref" || t == "image") parseImageRef(o) else null
                }
            is JsonObject -> extractImages(el["content"])
        }

    private fun parseUserContent(content: JsonElement?): ParsedUserContent {
        var blockImages = 0
        val imageRefs = mutableListOf<AttachmentRef>()
        val rawText =
            if (content is JsonPrimitive) {
                content.str() ?: ""
            } else {
                content
                    .arr()
                    .orEmpty()
                    .mapNotNull {
                        val o = it.obj() ?: return@mapNotNull null
                        when (o.str("type")) {
                            "text" -> {
                                o.str("text")
                            }

                            "image", "image_ref" -> {
                                blockImages++
                                parseImageRef(o).toAttachmentRef()?.let { ref ->
                                    if (imageRefs.none { existing -> existing.blobId == ref.blobId }) {
                                        imageRefs.add(ref)
                                    }
                                }
                                null
                            }

                            else -> {
                                null
                            }
                        }
                    }.joinToString("\n")
            }

        var tagImages = 0
        var hasMobileAttachment = false
        val fileRefs = mutableListOf<AttachmentRef>()
        val keptLines = mutableListOf<String>()
        for (line in rawText.lines()) {
            val trimmedLine = line.trim()
            val match = MOBILE_ATTACHMENT_RE.matchEntire(trimmedLine)
            if (match != null) {
                hasMobileAttachment = true
                val rawPath = match.groupValues[1].trim()
                val mime = match.groupValues[2].trim().ifBlank { "application/octet-stream" }
                val sizeBytes = parseFormattedSizeBytes(match.groupValues[3])
                if (mime.startsWith("image/", ignoreCase = true)) {
                    tagImages++
                } else {
                    val name = cleanMobileAttachmentName(rawPath)
                    fileRefs.add(
                        AttachmentRef(
                            blobId = "",
                            name = name,
                            mime = mime,
                            size = sizeBytes,
                        ),
                    )
                }
                continue
            }
            val unavailableMatch = MOBILE_ATTACHMENT_UNAVAILABLE_RE.matchEntire(trimmedLine)
            if (unavailableMatch != null) {
                hasMobileAttachment = true
                val unavailableName = unavailableMatch.groupValues[1].trim()
                if (unavailableName.isNotEmpty()) {
                    fileRefs.add(
                        AttachmentRef(
                            blobId = "",
                            name = unavailableName,
                            mime = "application/octet-stream",
                            size = 0L,
                        ),
                    )
                }
                continue
            }
            keptLines.add(line)
        }
        val cleanedText =
            if (hasMobileAttachment) {
                keptLines.joinToString("\n").trimEnd()
            } else {
                rawText
            }
        val totalImages =
            if (hasMobileAttachment && blockImages > 0 && tagImages > 0) {
                maxOf(blockImages, tagImages)
            } else {
                blockImages + tagImages
            }
        return ParsedUserContent(
            text = cleanedText,
            images = totalImages,
            hasMobileAttachment = hasMobileAttachment,
            imageRefs = imageRefs,
            fileRefs = fileRefs,
        )
    }

    /** Extrae texto de un resultado de herramienta: cadena, bloques `[{type:text,text}]` u objeto con `content`/`output`. */
    fun extractText(el: JsonElement?): String? =
        when (el) {
            null -> {
                null
            }

            is JsonPrimitive -> {
                el.str()
            }

            is kotlinx.serialization.json.JsonArray -> {
                el
                    .mapNotNull { b ->
                        val o = b.obj()
                        if (o != null) o.str("text") else b.str()
                    }.joinToString("\n")
                    .ifEmpty { null }
            }

            is JsonObject -> {
                extractText(el["content"]) ?: el.str("text") ?: el.str("output") ?: el.str("stdout")
            }
        }

    private fun appendUniqueSystemNote(
        items: List<ChatItem>,
        seq: Long,
        suffix: String,
        kind: NoteKind,
        title: String,
        detail: String? = null,
    ): List<ChatItem> {
        val baseKey = "note:$seq:$suffix"
        if (seq > 0) {
            val existingIdx = items.indexOfFirst { it.key == baseKey }
            val note = SystemNote(baseKey, kind, title, detail)
            return if (existingIdx >= 0) {
                items.toMutableList().apply { set(existingIdx, note) }
            } else {
                items + note
            }
        }
        val usedKeys = items.mapTo(HashSet(items.size)) { it.key }
        var key = baseKey
        var counter = 1
        while (key in usedKeys) {
            key = "$baseKey:$counter"
            counter++
        }
        return items + SystemNote(key, kind, title, detail)
    }

    /** Intenta parsear JSON de argumentos que puede estar incompleto; devuelve `null` si no es válido todavía. */
    private fun parsePartial(raw: String): JsonElement? {
        if (raw.isBlank() || raw.length > MAX_PARTIAL_PARSE_LEN) return null
        val trimmed = raw.trimEnd()
        val last = trimmed.lastOrNull()
        if (last == '}' || last == ']') {
            runCatching { lenient.parseToJsonElement(trimmed) }.getOrNull()?.let { return it }
        }
        return runCatching { lenient.parseToJsonElement(closeJson(raw)) }.getOrNull()
    }

    private fun closeJson(raw: String): String {
        val stack = CharArray(raw.length)
        var top = 0
        var inStr = false
        var esc = false
        for (i in 0 until raw.length) {
            val c = raw[i]
            if (inStr) {
                if (esc) {
                    esc = false
                } else if (c == '\\') {
                    esc = true
                } else if (c == '"') {
                    inStr = false
                }
            } else {
                when (c) {
                    '"' -> inStr = true
                    '{' -> stack[top++] = '}'
                    '[' -> stack[top++] = ']'
                    '}', ']' -> if (top > 0) top--
                }
            }
        }
        val sb = StringBuilder(raw.length + top + 1).append(raw)
        if (inStr) sb.append('"')
        while (top > 0) sb.append(stack[--top])
        return sb.toString()
    }
}
