package dev.j3pf.rp.data.db

import dev.j3pf.rp.client.ws.RelayLock
import dev.j3pf.rp.data.ports.AgentSeenRecord
import dev.j3pf.rp.data.ports.AgentSeenStore
import dev.j3pf.rp.data.ports.ChatQueueStore
import dev.j3pf.rp.data.ports.DraftRecord
import dev.j3pf.rp.data.ports.DraftStore
import dev.j3pf.rp.data.ports.HeldDraftRecord
import dev.j3pf.rp.data.ports.HeldDraftStore
import dev.j3pf.rp.data.secure.InMemorySecretKeyValueBacking
import dev.j3pf.rp.data.secure.SecretKeyValueBacking
import dev.j3pf.rp.protocol.RpJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

const val MAX_PERSISTED_TEXT_CHARS = 65_536
const val MAX_HELD_DRAFTS_PER_AGENT = 32
const val MAX_QUEUED_MESSAGES_PER_AGENT = 50

internal fun boundPersistedText(text: String): String {
    if (text.length <= MAX_PERSISTED_TEXT_CHARS) return text
    val cut =
        if (text[MAX_PERSISTED_TEXT_CHARS - 1].isHighSurrogate()) {
            MAX_PERSISTED_TEXT_CHARS - 1
        } else {
            MAX_PERSISTED_TEXT_CHARS
        }
    return text.substring(0, cut)
}

internal fun boundQueueItems(items: List<String>): List<String> =
    items
        .take(MAX_QUEUED_MESSAGES_PER_AGENT)
        .map { boundPersistedText(it) }

private fun trimHeldDraftMapLocked(
    map: LinkedHashMap<String, HeldDraftRecord>,
    relayId: String,
    agentId: String,
) {
    val forAgent =
        map.values.filter { it.relayId == relayId && it.agentId == agentId }
    if (forAgent.size <= MAX_HELD_DRAFTS_PER_AGENT) return
    val toEvict =
        forAgent
            .sortedWith(compareByDescending<HeldDraftRecord> { it.createdAt }.thenByDescending { it.clientMsgId })
            .drop(MAX_HELD_DRAFTS_PER_AGENT)
    for (evicted in toEvict) {
        map.remove(evicted.clientMsgId)
    }
}

// ───────────────────────────── Room Implementations ─────────────────────────────

class RoomDraftStore(
    private val dao: AgentDraftDao,
) : DraftStore {
    override suspend fun get(
        relayId: String,
        agentId: String,
    ): DraftRecord? =
        dao.get(relayId, agentId)?.let {
            DraftRecord(it.relayId, it.agentId, it.text, it.updatedAt)
        }

    override suspend fun put(
        relayId: String,
        agentId: String,
        text: String,
        updatedAt: Long,
    ) {
        dao.upsert(AgentDraftEntity(relayId, agentId, boundPersistedText(text), updatedAt))
    }

    override suspend fun delete(
        relayId: String,
        agentId: String,
    ) {
        dao.delete(relayId, agentId)
    }

    override suspend fun clearRelay(relayId: String) {
        dao.clearRelay(relayId)
    }

    override suspend fun clearAll() {
        dao.clearAll()
    }
}

class RoomHeldDraftStore(
    private val dao: HeldDraftDao,
) : HeldDraftStore {
    override suspend fun list(
        relayId: String,
        agentId: String,
    ): List<HeldDraftRecord> = dao.list(relayId, agentId).map { it.toModel() }

    override suspend fun get(clientMsgId: String): HeldDraftRecord? = dao.get(clientMsgId)?.toModel()

    override suspend fun put(record: HeldDraftRecord) {
        dao.upsertBounded(
            item =
                HeldDraftEntity(
                    clientMsgId = record.clientMsgId,
                    relayId = record.relayId,
                    agentId = record.agentId,
                    text = boundPersistedText(record.text),
                    baselineUserMsgCount = record.baselineUserMsgCount,
                    createdAt = record.createdAt,
                    lost = record.lost,
                ),
            maxPerAgent = MAX_HELD_DRAFTS_PER_AGENT,
        )
    }

    override suspend fun markLost(
        clientMsgId: String,
        lost: Boolean,
    ) {
        dao.markLost(clientMsgId, lost)
    }

    override suspend fun markAllLost(
        relayId: String,
        agentId: String,
    ) {
        dao.markAllLost(relayId, agentId)
    }

    override suspend fun markAllLostForRelay(relayId: String) {
        dao.markAllLostForRelay(relayId)
    }

    override suspend fun markAllLost() {
        dao.markAllLostGlobal()
    }

    override suspend fun delete(clientMsgId: String) {
        dao.delete(clientMsgId)
    }

    override suspend fun clearAgent(
        relayId: String,
        agentId: String,
    ) {
        dao.clearAgent(relayId, agentId)
    }

    override suspend fun clearRelay(relayId: String) {
        dao.clearRelay(relayId)
    }

    override suspend fun clearAll() {
        dao.clearAll()
    }

    private fun HeldDraftEntity.toModel() =
        HeldDraftRecord(
            relayId = relayId,
            agentId = agentId,
            clientMsgId = clientMsgId,
            text = text,
            baselineUserMsgCount = baselineUserMsgCount,
            createdAt = createdAt,
            lost = lost,
        )
}

class RoomAgentSeenStore(
    private val dao: AgentSeenDao,
) : AgentSeenStore {
    override fun observe(relayId: String): Flow<List<AgentSeenRecord>> =
        dao.observe(relayId).map { rows ->
            rows.map { AgentSeenRecord(it.relayId, it.agentId, it.lastSeenSeq, it.lastSeenDoneSeq, it.lastSeenAt) }
        }

    override suspend fun get(
        relayId: String,
        agentId: String,
    ): AgentSeenRecord? =
        dao.get(relayId, agentId)?.let {
            AgentSeenRecord(it.relayId, it.agentId, it.lastSeenSeq, it.lastSeenDoneSeq, it.lastSeenAt)
        }

    override suspend fun markSeen(
        relayId: String,
        agentId: String,
        lastSeenSeq: Long,
        lastSeenDoneSeq: Long,
        lastSeenAt: Long,
    ) {
        dao.upsertMax(relayId, agentId, lastSeenSeq, lastSeenDoneSeq, lastSeenAt)
    }

    override suspend fun delete(
        relayId: String,
        agentId: String,
    ) {
        dao.delete(relayId, agentId)
    }

    override suspend fun clearRelay(relayId: String) {
        dao.clearRelay(relayId)
    }

    override suspend fun clearAll() {
        dao.clearAll()
    }
}

class RoomChatQueueStore(
    private val dao: AgentQueuedMessageDao,
) : ChatQueueStore {
    override fun observe(
        relayId: String,
        agentId: String,
    ): Flow<List<String>> = dao.observeTexts(relayId, agentId)

    override suspend fun list(
        relayId: String,
        agentId: String,
    ): List<String> = dao.listTexts(relayId, agentId)

    override suspend fun replace(
        relayId: String,
        agentId: String,
        items: List<String>,
        now: Long,
    ) {
        dao.replaceForAgent(relayId, agentId, boundQueueItems(items), now)
    }

    override suspend fun clearAgent(
        relayId: String,
        agentId: String,
    ) {
        dao.clearAgent(relayId, agentId)
    }

    override suspend fun clearRelay(relayId: String) {
        dao.clearRelay(relayId)
    }

    override suspend fun clearAll() {
        dao.clearAll()
    }
}

// ───────────────────────────── In-Memory Implementations ─────────────────────────────

class InMemoryDraftStore : DraftStore {
    private val lock = RelayLock()
    private val entries = LinkedHashMap<Pair<String, String>, DraftRecord>()

    override suspend fun get(
        relayId: String,
        agentId: String,
    ): DraftRecord? = lock.withLock { entries[relayId to agentId] }

    override suspend fun put(
        relayId: String,
        agentId: String,
        text: String,
        updatedAt: Long,
    ) {
        lock.withLock {
            entries[relayId to agentId] = DraftRecord(relayId, agentId, boundPersistedText(text), updatedAt)
        }
    }

    override suspend fun delete(
        relayId: String,
        agentId: String,
    ) {
        lock.withLock { entries.remove(relayId to agentId) }
    }

    override suspend fun clearRelay(relayId: String) {
        lock.withLock { entries.keys.removeAll { it.first == relayId } }
    }

    override suspend fun clearAll() {
        lock.withLock { entries.clear() }
    }
}

class InMemoryHeldDraftStore : HeldDraftStore {
    private val lock = RelayLock()
    private val entries = LinkedHashMap<String, HeldDraftRecord>()

    override suspend fun list(
        relayId: String,
        agentId: String,
    ): List<HeldDraftRecord> =
        lock.withLock {
            entries.values
                .filter { it.relayId == relayId && it.agentId == agentId }
                .sortedBy { it.createdAt }
        }

    override suspend fun get(clientMsgId: String): HeldDraftRecord? = lock.withLock { entries[clientMsgId] }

    override suspend fun put(record: HeldDraftRecord) {
        lock.withLock {
            val bounded = record.copy(text = boundPersistedText(record.text))
            entries[bounded.clientMsgId] = bounded
            trimHeldDraftMapLocked(entries, bounded.relayId, bounded.agentId)
        }
    }

    override suspend fun markLost(
        clientMsgId: String,
        lost: Boolean,
    ) {
        lock.withLock {
            entries[clientMsgId]?.let { entries[clientMsgId] = it.copy(lost = lost) }
        }
    }

    override suspend fun markAllLost(
        relayId: String,
        agentId: String,
    ) {
        lock.withLock {
            entries.entries.forEach { (k, v) ->
                if (v.relayId == relayId && v.agentId == agentId) {
                    entries[k] = v.copy(lost = true)
                }
            }
        }
    }

    override suspend fun markAllLostForRelay(relayId: String) {
        lock.withLock {
            entries.entries.forEach { (k, v) ->
                if (v.relayId == relayId && !v.lost) {
                    entries[k] = v.copy(lost = true)
                }
            }
        }
    }

    override suspend fun markAllLost() {
        lock.withLock {
            entries.entries.forEach { (k, v) ->
                if (!v.lost) {
                    entries[k] = v.copy(lost = true)
                }
            }
        }
    }

    override suspend fun delete(clientMsgId: String) {
        lock.withLock { entries.remove(clientMsgId) }
    }

    override suspend fun clearAgent(
        relayId: String,
        agentId: String,
    ) {
        lock.withLock { entries.values.removeAll { it.relayId == relayId && it.agentId == agentId } }
    }

    override suspend fun clearRelay(relayId: String) {
        lock.withLock { entries.values.removeAll { it.relayId == relayId } }
    }

    override suspend fun clearAll() {
        lock.withLock { entries.clear() }
    }
}

class InMemoryAgentSeenStore : AgentSeenStore {
    private val lock = RelayLock()
    private val state = MutableStateFlow<Map<Pair<String, String>, AgentSeenRecord>>(emptyMap())

    override fun observe(relayId: String): Flow<List<AgentSeenRecord>> =
        state.map { map -> map.values.filter { it.relayId == relayId } }

    override suspend fun get(
        relayId: String,
        agentId: String,
    ): AgentSeenRecord? = lock.withLock { state.value[relayId to agentId] }

    override suspend fun markSeen(
        relayId: String,
        agentId: String,
        lastSeenSeq: Long,
        lastSeenDoneSeq: Long,
        lastSeenAt: Long,
    ) {
        lock.withLock {
            val key = relayId to agentId
            val existing = state.value[key]
            val merged =
                if (existing == null) {
                    AgentSeenRecord(relayId, agentId, lastSeenSeq, lastSeenDoneSeq, lastSeenAt)
                } else {
                    AgentSeenRecord(
                        relayId = relayId,
                        agentId = agentId,
                        lastSeenSeq = maxOf(existing.lastSeenSeq, lastSeenSeq),
                        lastSeenDoneSeq = maxOf(existing.lastSeenDoneSeq, lastSeenDoneSeq),
                        lastSeenAt = maxOf(existing.lastSeenAt, lastSeenAt),
                    )
                }
            if (merged != existing) {
                state.value = state.value + (key to merged)
            }
        }
    }

    override suspend fun delete(
        relayId: String,
        agentId: String,
    ) {
        lock.withLock { state.value = state.value - (relayId to agentId) }
    }

    override suspend fun clearRelay(relayId: String) {
        lock.withLock { state.value = state.value.filterKeys { it.first != relayId } }
    }

    override suspend fun clearAll() {
        lock.withLock { state.value = emptyMap() }
    }
}

class InMemoryChatQueueStore : ChatQueueStore {
    private val lock = RelayLock()
    private val state = MutableStateFlow<Map<Pair<String, String>, List<String>>>(emptyMap())

    override fun observe(
        relayId: String,
        agentId: String,
    ): Flow<List<String>> = state.map { it[relayId to agentId].orEmpty() }

    override suspend fun list(
        relayId: String,
        agentId: String,
    ): List<String> = lock.withLock { state.value[relayId to agentId].orEmpty() }

    override suspend fun replace(
        relayId: String,
        agentId: String,
        items: List<String>,
        now: Long,
    ) {
        lock.withLock {
            val bounded = boundQueueItems(items)
            state.value =
                if (bounded.isEmpty()) {
                    state.value - (relayId to agentId)
                } else {
                    state.value + ((relayId to agentId) to bounded)
                }
        }
    }

    override suspend fun clearAgent(
        relayId: String,
        agentId: String,
    ) {
        lock.withLock { state.value = state.value - (relayId to agentId) }
    }

    override suspend fun clearRelay(relayId: String) {
        lock.withLock { state.value = state.value.filterKeys { it.first != relayId } }
    }

    override suspend fun clearAll() {
        lock.withLock { state.value = emptyMap() }
    }
}

// ───────────────────────────── Key-Value JSON Implementations (iOS / KMP) ─────────────────────────────

object ChatPersistenceStorageKeys {
    const val K_DRAFTS = "rp_persist_agent_drafts_v1"
    const val K_HELD_DRAFTS = "rp_persist_held_drafts_v1"
    const val K_AGENT_SEEN = "rp_persist_agent_seen_v1"
    const val K_CHAT_QUEUES = "rp_persist_chat_queues_v1"
    val ALL = listOf(K_DRAFTS, K_HELD_DRAFTS, K_AGENT_SEEN, K_CHAT_QUEUES)
}

class KeyValueDraftStore(
    private val backing: SecretKeyValueBacking = InMemorySecretKeyValueBacking(),
) : DraftStore {
    private val lock = RelayLock()
    private val cache = LinkedHashMap<Pair<String, String>, DraftRecord>()

    init {
        loadFromBacking()
    }

    override suspend fun get(
        relayId: String,
        agentId: String,
    ): DraftRecord? = lock.withLock { cache[relayId to agentId] }

    override suspend fun put(
        relayId: String,
        agentId: String,
        text: String,
        updatedAt: Long,
    ) {
        lock.withLock {
            cache[relayId to agentId] = DraftRecord(relayId, agentId, boundPersistedText(text), updatedAt)
            saveLocked()
        }
    }

    override suspend fun delete(
        relayId: String,
        agentId: String,
    ) {
        lock.withLock {
            if (cache.remove(relayId to agentId) != null) saveLocked()
        }
    }

    override suspend fun clearRelay(relayId: String) {
        lock.withLock {
            if (cache.keys.removeAll { it.first == relayId }) saveLocked()
        }
    }

    override suspend fun clearAll() {
        lock.withLock {
            cache.clear()
            backing.remove(ChatPersistenceStorageKeys.K_DRAFTS)
        }
    }

    private fun loadFromBacking() {
        val raw = backing.getString(ChatPersistenceStorageKeys.K_DRAFTS) ?: return
        val array = runCatching { RpJson.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return
        for (el in array) {
            val obj = el as? JsonObject ?: continue
            val relayId = obj.strField("relayId") ?: continue
            val agentId = obj.strField("agentId") ?: continue
            val text = obj.strField("text") ?: continue
            val updatedAt = obj.longField("updatedAt") ?: 0L
            cache[relayId to agentId] = DraftRecord(relayId, agentId, text, updatedAt)
        }
    }

    private fun saveLocked() {
        if (cache.isEmpty()) {
            backing.remove(ChatPersistenceStorageKeys.K_DRAFTS)
            return
        }
        val arr =
            buildJsonArray {
                for (r in cache.values) {
                    add(
                        buildJsonObject {
                            put("relayId", JsonPrimitive(r.relayId))
                            put("agentId", JsonPrimitive(r.agentId))
                            put("text", JsonPrimitive(r.text))
                            put("updatedAt", JsonPrimitive(r.updatedAt))
                        },
                    )
                }
            }
        backing.putString(ChatPersistenceStorageKeys.K_DRAFTS, arr.toString())
    }
}

class KeyValueHeldDraftStore(
    private val backing: SecretKeyValueBacking = InMemorySecretKeyValueBacking(),
) : HeldDraftStore {
    private val lock = RelayLock()
    private val cache = LinkedHashMap<String, HeldDraftRecord>()

    init {
        loadFromBacking()
    }

    override suspend fun list(
        relayId: String,
        agentId: String,
    ): List<HeldDraftRecord> =
        lock.withLock {
            cache.values
                .filter { it.relayId == relayId && it.agentId == agentId }
                .sortedBy { it.createdAt }
        }

    override suspend fun get(clientMsgId: String): HeldDraftRecord? = lock.withLock { cache[clientMsgId] }

    override suspend fun put(record: HeldDraftRecord) {
        lock.withLock {
            val bounded = record.copy(text = boundPersistedText(record.text))
            cache[bounded.clientMsgId] = bounded
            trimHeldDraftMapLocked(cache, bounded.relayId, bounded.agentId)
            saveLocked()
        }
    }

    override suspend fun markLost(
        clientMsgId: String,
        lost: Boolean,
    ) {
        lock.withLock {
            cache[clientMsgId]?.let {
                cache[clientMsgId] = it.copy(lost = lost)
                saveLocked()
            }
        }
    }

    override suspend fun markAllLost(
        relayId: String,
        agentId: String,
    ) {
        lock.withLock {
            var changed = false
            cache.entries.forEach { (k, v) ->
                if (v.relayId == relayId && v.agentId == agentId && !v.lost) {
                    cache[k] = v.copy(lost = true)
                    changed = true
                }
            }
            if (changed) saveLocked()
        }
    }

    override suspend fun markAllLostForRelay(relayId: String) {
        lock.withLock {
            var changed = false
            cache.entries.forEach { (k, v) ->
                if (v.relayId == relayId && !v.lost) {
                    cache[k] = v.copy(lost = true)
                    changed = true
                }
            }
            if (changed) saveLocked()
        }
    }

    override suspend fun markAllLost() {
        lock.withLock {
            var changed = false
            cache.entries.forEach { (k, v) ->
                if (!v.lost) {
                    cache[k] = v.copy(lost = true)
                    changed = true
                }
            }
            if (changed) saveLocked()
        }
    }

    override suspend fun delete(clientMsgId: String) {
        lock.withLock {
            if (cache.remove(clientMsgId) != null) saveLocked()
        }
    }

    override suspend fun clearAgent(
        relayId: String,
        agentId: String,
    ) {
        lock.withLock {
            if (cache.values.removeAll { it.relayId == relayId && it.agentId == agentId }) saveLocked()
        }
    }

    override suspend fun clearRelay(relayId: String) {
        lock.withLock {
            if (cache.values.removeAll { it.relayId == relayId }) saveLocked()
        }
    }

    override suspend fun clearAll() {
        lock.withLock {
            cache.clear()
            backing.remove(ChatPersistenceStorageKeys.K_HELD_DRAFTS)
        }
    }

    private fun loadFromBacking() {
        val raw = backing.getString(ChatPersistenceStorageKeys.K_HELD_DRAFTS) ?: return
        val array = runCatching { RpJson.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return
        for (el in array) {
            val obj = el as? JsonObject ?: continue
            val clientMsgId = obj.strField("clientMsgId") ?: continue
            val relayId = obj.strField("relayId") ?: continue
            val agentId = obj.strField("agentId") ?: continue
            val text = obj.strField("text") ?: continue
            val baseline = obj.intField("baselineUserMsgCount") ?: 0
            val createdAt = obj.longField("createdAt") ?: 0L
            val lost = obj.boolField("lost") ?: false
            cache[clientMsgId] =
                HeldDraftRecord(
                    relayId = relayId,
                    agentId = agentId,
                    clientMsgId = clientMsgId,
                    text = text,
                    baselineUserMsgCount = baseline,
                    createdAt = createdAt,
                    lost = lost,
                )
        }
    }

    private fun saveLocked() {
        if (cache.isEmpty()) {
            backing.remove(ChatPersistenceStorageKeys.K_HELD_DRAFTS)
            return
        }
        val arr =
            buildJsonArray {
                for (r in cache.values) {
                    add(
                        buildJsonObject {
                            put("clientMsgId", JsonPrimitive(r.clientMsgId))
                            put("relayId", JsonPrimitive(r.relayId))
                            put("agentId", JsonPrimitive(r.agentId))
                            put("text", JsonPrimitive(r.text))
                            put("baselineUserMsgCount", JsonPrimitive(r.baselineUserMsgCount))
                            put("createdAt", JsonPrimitive(r.createdAt))
                            put("lost", JsonPrimitive(r.lost))
                        },
                    )
                }
            }
        backing.putString(ChatPersistenceStorageKeys.K_HELD_DRAFTS, arr.toString())
    }
}

class KeyValueAgentSeenStore(
    private val backing: SecretKeyValueBacking = InMemorySecretKeyValueBacking(),
) : AgentSeenStore {
    private val lock = RelayLock()
    private val state = MutableStateFlow(loadInitial())

    override fun observe(relayId: String): Flow<List<AgentSeenRecord>> =
        state.map { map -> map.values.filter { it.relayId == relayId } }

    override suspend fun get(
        relayId: String,
        agentId: String,
    ): AgentSeenRecord? = lock.withLock { state.value[relayId to agentId] }

    override suspend fun markSeen(
        relayId: String,
        agentId: String,
        lastSeenSeq: Long,
        lastSeenDoneSeq: Long,
        lastSeenAt: Long,
    ) {
        lock.withLock {
            val key = relayId to agentId
            val existing = state.value[key]
            val merged =
                if (existing == null) {
                    AgentSeenRecord(relayId, agentId, lastSeenSeq, lastSeenDoneSeq, lastSeenAt)
                } else {
                    AgentSeenRecord(
                        relayId = relayId,
                        agentId = agentId,
                        lastSeenSeq = maxOf(existing.lastSeenSeq, lastSeenSeq),
                        lastSeenDoneSeq = maxOf(existing.lastSeenDoneSeq, lastSeenDoneSeq),
                        lastSeenAt = maxOf(existing.lastSeenAt, lastSeenAt),
                    )
                }
            if (merged != existing) {
                val next = state.value + (key to merged)
                state.value = next
                saveLocked(next)
            }
        }
    }

    override suspend fun delete(
        relayId: String,
        agentId: String,
    ) {
        lock.withLock {
            val next = state.value - (relayId to agentId)
            if (next.size != state.value.size) {
                state.value = next
                saveLocked(next)
            }
        }
    }

    override suspend fun clearRelay(relayId: String) {
        lock.withLock {
            val next = state.value.filterKeys { it.first != relayId }
            if (next.size != state.value.size) {
                state.value = next
                saveLocked(next)
            }
        }
    }

    override suspend fun clearAll() {
        lock.withLock {
            state.value = emptyMap()
            backing.remove(ChatPersistenceStorageKeys.K_AGENT_SEEN)
        }
    }

    private fun loadInitial(): Map<Pair<String, String>, AgentSeenRecord> {
        val raw = backing.getString(ChatPersistenceStorageKeys.K_AGENT_SEEN) ?: return emptyMap()
        val array = runCatching { RpJson.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<Pair<String, String>, AgentSeenRecord>()
        for (el in array) {
            val obj = el as? JsonObject ?: continue
            val relayId = obj.strField("relayId") ?: continue
            val agentId = obj.strField("agentId") ?: continue
            val lastSeenSeq = obj.longField("lastSeenSeq") ?: 0L
            val lastSeenDoneSeq = obj.longField("lastSeenDoneSeq") ?: 0L
            val lastSeenAt = obj.longField("lastSeenAt") ?: 0L
            out[relayId to agentId] = AgentSeenRecord(relayId, agentId, lastSeenSeq, lastSeenDoneSeq, lastSeenAt)
        }
        return out
    }

    private fun saveLocked(map: Map<Pair<String, String>, AgentSeenRecord>) {
        if (map.isEmpty()) {
            backing.remove(ChatPersistenceStorageKeys.K_AGENT_SEEN)
            return
        }
        val arr =
            buildJsonArray {
                for (r in map.values) {
                    add(
                        buildJsonObject {
                            put("relayId", JsonPrimitive(r.relayId))
                            put("agentId", JsonPrimitive(r.agentId))
                            put("lastSeenSeq", JsonPrimitive(r.lastSeenSeq))
                            put("lastSeenDoneSeq", JsonPrimitive(r.lastSeenDoneSeq))
                            put("lastSeenAt", JsonPrimitive(r.lastSeenAt))
                        },
                    )
                }
            }
        backing.putString(ChatPersistenceStorageKeys.K_AGENT_SEEN, arr.toString())
    }
}

class KeyValueChatQueueStore(
    private val backing: SecretKeyValueBacking = InMemorySecretKeyValueBacking(),
) : ChatQueueStore {
    private val lock = RelayLock()
    private val state = MutableStateFlow(loadInitial())

    override fun observe(
        relayId: String,
        agentId: String,
    ): Flow<List<String>> = state.map { it[relayId to agentId].orEmpty() }

    override suspend fun list(
        relayId: String,
        agentId: String,
    ): List<String> = lock.withLock { state.value[relayId to agentId].orEmpty() }

    override suspend fun replace(
        relayId: String,
        agentId: String,
        items: List<String>,
        now: Long,
    ) {
        lock.withLock {
            val bounded = boundQueueItems(items)
            val next =
                if (bounded.isEmpty()) {
                    state.value - (relayId to agentId)
                } else {
                    state.value + ((relayId to agentId) to bounded)
                }
            state.value = next
            saveLocked(next)
        }
    }

    override suspend fun clearAgent(
        relayId: String,
        agentId: String,
    ) {
        lock.withLock {
            val next = state.value - (relayId to agentId)
            if (next.size != state.value.size) {
                state.value = next
                saveLocked(next)
            }
        }
    }

    override suspend fun clearRelay(relayId: String) {
        lock.withLock {
            val next = state.value.filterKeys { it.first != relayId }
            if (next.size != state.value.size) {
                state.value = next
                saveLocked(next)
            }
        }
    }

    override suspend fun clearAll() {
        lock.withLock {
            state.value = emptyMap()
            backing.remove(ChatPersistenceStorageKeys.K_CHAT_QUEUES)
        }
    }

    private fun loadInitial(): Map<Pair<String, String>, List<String>> {
        val raw = backing.getString(ChatPersistenceStorageKeys.K_CHAT_QUEUES) ?: return emptyMap()
        val array = runCatching { RpJson.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<Pair<String, String>, List<String>>()
        for (el in array) {
            val obj = el as? JsonObject ?: continue
            val relayId = obj.strField("relayId") ?: continue
            val agentId = obj.strField("agentId") ?: continue
            val itemsArr = obj["items"] as? JsonArray ?: continue
            val items = itemsArr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            if (items.isNotEmpty()) {
                out[relayId to agentId] = items
            }
        }
        return out
    }

    private fun saveLocked(map: Map<Pair<String, String>, List<String>>) {
        if (map.isEmpty()) {
            backing.remove(ChatPersistenceStorageKeys.K_CHAT_QUEUES)
            return
        }
        val arr =
            buildJsonArray {
                for ((key, items) in map) {
                    if (items.isEmpty()) continue
                    add(
                        buildJsonObject {
                            put("relayId", JsonPrimitive(key.first))
                            put("agentId", JsonPrimitive(key.second))
                            put("items", buildJsonArray { items.forEach { add(JsonPrimitive(it)) } })
                        },
                    )
                }
            }
        backing.putString(ChatPersistenceStorageKeys.K_CHAT_QUEUES, arr.toString())
    }
}

private fun JsonObject.strField(key: String): String? =
    runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

private fun JsonObject.longField(key: String): Long? =
    runCatching { this[key]?.jsonPrimitive?.longOrNull }.getOrNull()

private fun JsonObject.intField(key: String): Int? =
    runCatching { this[key]?.jsonPrimitive?.intOrNull }.getOrNull()

private fun JsonObject.boolField(key: String): Boolean? =
    runCatching { this[key]?.jsonPrimitive?.booleanOrNull }.getOrNull()
