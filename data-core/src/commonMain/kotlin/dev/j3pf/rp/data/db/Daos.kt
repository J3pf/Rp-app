package dev.j3pf.rp.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import kotlin.concurrent.Volatile

private const val SQLITE_BIND_CHUNK_SIZE = 500
internal const val DEDUP_WINDOW_MS = 24L * 3600L * 1000L
internal const val DEDUP_PURGE_INTERVAL_MS = 3600L * 1000L

@Dao
interface MachineDao {
    @Query("SELECT * FROM machines WHERE relayId = :relayId ORDER BY name COLLATE NOCASE")
    fun observe(relayId: String): Flow<List<MachineEntity>>

    @Query("SELECT * FROM machines WHERE relayId = :relayId")
    suspend fun all(relayId: String): List<MachineEntity>

    @Query("SELECT machineId FROM machines WHERE relayId = :relayId")
    suspend fun listIds(relayId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(items: List<MachineEntity>)

    @Query("DELETE FROM machines WHERE relayId = :relayId AND machineId IN (:ids)")
    suspend fun deleteChunk(
        relayId: String,
        ids: List<String>,
    )

    @Transaction
    suspend fun delete(
        relayId: String,
        ids: List<String>,
    ) {
        if (ids.isEmpty()) return
        ids.distinct().chunked(SQLITE_BIND_CHUNK_SIZE).forEach { chunk ->
            deleteChunk(relayId, chunk)
        }
    }

    @Transaction
    suspend fun deleteNotIn(
        relayId: String,
        keep: List<String>,
    ) {
        if (keep.isEmpty()) {
            clear(relayId)
            return
        }
        val keepSet = keep.toHashSet()
        val stale = listIds(relayId).filterNot { it in keepSet }
        if (stale.isNotEmpty()) {
            delete(relayId, stale)
        }
    }

    @Transaction
    suspend fun syncWelcome(
        relayId: String,
        items: List<MachineEntity>,
        keep: List<String>,
    ) {
        if (items.isNotEmpty()) upsert(items)
        deleteNotIn(relayId, keep)
    }

    @Query("DELETE FROM machines WHERE relayId = :relayId")
    suspend fun clear(relayId: String)

    @Query("DELETE FROM machines")
    suspend fun clearAll()
}

@Dao
interface AgentDao {
    @Query(
        """SELECT a.*, (SELECT COUNT(*) FROM prompts p WHERE p.relayId = a.relayId AND p.agentId = a.agentId AND p.state = 'open') AS openPrompts
           FROM agents a WHERE a.relayId = :relayId
           ORDER BY a.online DESC, a.lastSeenAt DESC, a.agentId ASC""",
    )
    fun observe(relayId: String): Flow<List<AgentWithCounts>>

    @Query(
        """SELECT a.*, (SELECT COUNT(*) FROM prompts p WHERE p.relayId = a.relayId AND p.agentId = a.agentId AND p.state = 'open') AS openPrompts
           FROM agents a WHERE a.relayId = :relayId AND a.agentId = :agentId""",
    )
    fun observeOne(
        relayId: String,
        agentId: String,
    ): Flow<AgentWithCounts?>

    @Query("SELECT * FROM agents WHERE relayId = :relayId AND agentId = :agentId")
    suspend fun get(
        relayId: String,
        agentId: String,
    ): AgentEntity?

    @Query("SELECT * FROM agents WHERE relayId = :relayId AND agentId IN (:agentIds)")
    suspend fun getByIdsChunk(
        relayId: String,
        agentIds: List<String>,
    ): List<AgentEntity>

    suspend fun getByIds(
        relayId: String,
        agentIds: List<String>,
    ): List<AgentEntity> {
        if (agentIds.isEmpty()) return emptyList()
        return agentIds.distinct().chunked(SQLITE_BIND_CHUNK_SIZE).flatMap { chunk ->
            getByIdsChunk(relayId, chunk)
        }
    }

    @Query("SELECT agentId FROM agents WHERE relayId = :relayId")
    suspend fun listIds(relayId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(items: List<AgentEntity>)

    @Query("DELETE FROM agents WHERE relayId = :relayId AND agentId IN (:ids)")
    suspend fun deleteChunk(
        relayId: String,
        ids: List<String>,
    )

    @Transaction
    suspend fun delete(
        relayId: String,
        ids: List<String>,
    ) {
        if (ids.isEmpty()) return
        ids.distinct().chunked(SQLITE_BIND_CHUNK_SIZE).forEach { chunk ->
            deleteChunk(relayId, chunk)
        }
    }

    @Transaction
    suspend fun deleteNotIn(
        relayId: String,
        keep: List<String>,
    ) {
        if (keep.isEmpty()) {
            clear(relayId)
            return
        }
        val keepSet = keep.toHashSet()
        val stale = listIds(relayId).filterNot { it in keepSet }
        if (stale.isNotEmpty()) {
            delete(relayId, stale)
        }
    }

    @Transaction
    suspend fun syncWelcome(
        relayId: String,
        items: List<AgentEntity>,
        keep: List<String>,
    ) {
        if (items.isNotEmpty()) upsert(items)
        deleteNotIn(relayId, keep)
    }

    @Query("UPDATE agents SET lastSeenAt = :now WHERE relayId = :relayId AND agentId = :agentId")
    suspend fun touch(
        relayId: String,
        agentId: String,
        now: Long,
    )

    @Query(
        """UPDATE agents SET todoCompleted = :completed, todoTotal = :total, activeTask = :activeTask
           WHERE relayId = :relayId AND agentId = :agentId
           AND (todoCompleted != :completed OR todoTotal != :total OR activeTask IS NOT :activeTask)""",
    )
    suspend fun updateTelemetry(
        relayId: String,
        agentId: String,
        completed: Int,
        total: Int,
        activeTask: String?,
    )

    @Query("DELETE FROM agents WHERE relayId = :relayId")
    suspend fun clear(relayId: String)

    @Query("DELETE FROM agents")
    suspend fun clearAll()
}

@Dao
interface PromptDao {
    @Query("SELECT * FROM prompts WHERE relayId = :relayId AND state = 'open' ORDER BY dangerRank DESC, openedAt ASC")
    fun observeOpen(relayId: String): Flow<List<PromptEntity>>

    @Query("SELECT * FROM prompts WHERE relayId = :relayId AND agentId = :agentId AND state = 'open' ORDER BY openedAt ASC")
    fun observeOpenFor(
        relayId: String,
        agentId: String,
    ): Flow<List<PromptEntity>>

    @Query("SELECT * FROM prompts WHERE relayId = :relayId AND promptId = :promptId")
    suspend fun get(
        relayId: String,
        promptId: String,
    ): PromptEntity?

    @Query("SELECT * FROM prompts WHERE relayId = :relayId AND promptId IN (:promptIds)")
    suspend fun getByIds(
        relayId: String,
        promptIds: List<String>,
    ): List<PromptEntity>

    @Query("SELECT * FROM prompts WHERE relayId = :relayId AND promptId = :promptId")
    fun observeOne(
        relayId: String,
        promptId: String,
    ): Flow<PromptEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(items: List<PromptEntity>)

    @Query("UPDATE prompts SET state = 'resolved', resolvedBy = :by, resolvedAt = :at WHERE relayId = :relayId AND promptId = :promptId")
    suspend fun markResolved(
        relayId: String,
        promptId: String,
        by: String?,
        at: Long,
    )

    @Query("SELECT promptId FROM prompts WHERE relayId = :relayId AND state = 'open'")
    suspend fun listOpenIds(relayId: String): List<String>

    @Query(
        "UPDATE prompts SET state = 'resolved', resolvedBy = 'cancelled', resolvedAt = :at WHERE relayId = :relayId AND state = 'open' AND promptId IN (:ids)",
    )
    suspend fun resolveIdsChunk(
        relayId: String,
        ids: List<String>,
        at: Long,
    )

    /** Tras `app.welcome`: lo que el relay ya no considera abierto se cierra localmente. */
    @Transaction
    open suspend fun resolveMissing(
        relayId: String,
        openIds: List<String>,
        at: Long,
    ) {
        val openSet = openIds.toHashSet()
        val stale = listOpenIds(relayId).filterNot { it in openSet }
        if (stale.isEmpty()) return
        stale.chunked(SQLITE_BIND_CHUNK_SIZE).forEach { chunk ->
            resolveIdsChunk(relayId, chunk, at)
        }
    }

    /**
     * Abre/actualiza prompts sin resucitar los respondidos hace menos de [PromptState.REPLAY_WINDOW_MS].
     * Un replay de `prompt.opened` (o un `app.welcome` anterior a la respuesta) cae aquí y no revive la fila.
     */
    @Transaction
    open suspend fun upsertOpen(
        relayId: String,
        items: List<PromptEntity>,
        now: Long,
    ) {
        if (items.isEmpty()) return
        val cutoff = now - PromptState.REPLAY_WINDOW_MS
        val existingById =
            items
                .map { it.promptId }
                .distinct()
                .chunked(SQLITE_BIND_CHUNK_SIZE)
                .flatMap { chunk -> getByIds(relayId, chunk) }
                .associateBy { it.promptId }
        val fresh =
            items.filterNot { item ->
                val row = existingById[item.promptId]
                val resolvedAt = row?.resolvedAt
                row != null && row.state == PromptState.RESOLVED && resolvedAt != null && resolvedAt in cutoff..now
            }
        if (fresh.isNotEmpty()) upsert(fresh)
    }

    /** `true` si el prompt ya fue respondido dentro de la ventana de replay. */
    suspend fun recentlyResolved(
        relayId: String,
        promptId: String,
        now: Long,
    ): Boolean {
        val row = get(relayId, promptId) ?: return false
        val resolvedAt = row.resolvedAt ?: return false
        return row.state == PromptState.RESOLVED && resolvedAt in (now - PromptState.REPLAY_WINDOW_MS)..now
    }

    @Transaction
    open suspend fun syncWelcome(
        relayId: String,
        items: List<PromptEntity>,
        openIds: List<String>,
        now: Long,
    ) {
        upsertOpen(relayId, items, now)
        resolveMissing(relayId, openIds, now)
    }

    @Query("DELETE FROM prompts WHERE state = 'resolved' AND (resolvedAt < :before OR resolvedAt > :now)")
    suspend fun purgeResolved(
        before: Long,
        now: Long,
    )

    suspend fun purgeResolved(before: Long) {
        purgeResolved(before = before, now = Long.MAX_VALUE)
    }

    @Query("DELETE FROM prompts WHERE relayId = :relayId")
    suspend fun clear(relayId: String)

    @Query("DELETE FROM prompts")
    suspend fun clearAll()
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_records WHERE relayId = :relayId AND agentId = :agentId AND kind != 'pagination' ORDER BY kind ASC, seq ASC, id ASC")
    suspend fun records(
        relayId: String,
        agentId: String,
    ): List<ChatRecordEntity>

    @Query(
        """SELECT * FROM (
               SELECT * FROM chat_records
               WHERE relayId = :relayId AND agentId = :agentId AND kind != 'pagination'
               ORDER BY kind DESC, seq DESC, id DESC
               LIMIT :limit
           ) ORDER BY kind ASC, seq ASC, id ASC""",
    )
    suspend fun recent(
        relayId: String,
        agentId: String,
        limit: Int,
    ): List<ChatRecordEntity>

    @Query("SELECT COUNT(*) FROM chat_records WHERE relayId = :relayId AND agentId = :agentId AND kind = 'entry'")
    suspend fun entryCount(
        relayId: String,
        agentId: String,
    ): Int

    @Query(
        "SELECT * FROM chat_records WHERE relayId = :relayId AND agentId = :agentId AND kind = 'pagination' ORDER BY id DESC LIMIT 1",
    )
    suspend fun paginationMeta(
        relayId: String,
        agentId: String,
    ): ChatRecordEntity?

    @Insert
    suspend fun insert(items: List<ChatRecordEntity>)

    @Query("DELETE FROM chat_records WHERE relayId = :relayId AND agentId = :agentId AND kind = :kind")
    suspend fun deleteKind(
        relayId: String,
        agentId: String,
        kind: String,
    )

    @Query(
        "DELETE FROM chat_records WHERE relayId = :relayId AND agentId = :agentId AND kind = 'event' AND (epoch IS NOT :epoch OR seq < :beforeSeq)",
    )
    suspend fun deleteEventsBefore(
        relayId: String,
        agentId: String,
        epoch: String?,
        beforeSeq: Long,
    )

    @Query(
        "DELETE FROM chat_records WHERE relayId = :relayId AND agentId = :agentId AND kind = 'event' AND epoch IS :epoch AND seq >= :fromSeq",
    )
    suspend fun deleteEventsFrom(
        relayId: String,
        agentId: String,
        epoch: String?,
        fromSeq: Long,
    )

    @Transaction
    suspend fun replaceHistory(
        relayId: String,
        agentId: String,
        epoch: String?,
        epochChanged: Boolean,
        entryRows: List<ChatRecordEntity>,
        liveFromSeq: Long?,
        eventRows: List<ChatRecordEntity>,
        keep: Int = 1000,
        paginationRow: ChatRecordEntity? = null,
    ) {
        if (epochChanged) clearAgent(relayId, agentId)
        if (entryRows.isNotEmpty()) {
            deleteKind(relayId, agentId, RecordKind.ENTRY)
            insert(entryRows)
            val beforeSeq =
                liveFromSeq?.let { if (it < Long.MAX_VALUE) it + 1L else Long.MAX_VALUE } ?: Long.MAX_VALUE
            deleteEventsBefore(relayId, agentId, epoch, beforeSeq)
        }
        val minEventSeq = eventRows.minOfOrNull { it.seq }
        if (minEventSeq != null) {
            deleteEventsFrom(relayId, agentId, epoch, minEventSeq)
        }
        if (eventRows.isNotEmpty()) {
            insert(eventRows)
        }
        if (entryRows.isNotEmpty() || eventRows.isNotEmpty()) {
            trim(relayId, agentId, keep)
        }
        if (paginationRow != null) {
            deleteKind(relayId, agentId, RecordKind.PAGINATION)
            insert(listOf(paginationRow))
        }
    }

    @Query("DELETE FROM chat_records WHERE relayId = :relayId AND agentId = :agentId")
    suspend fun clearAgent(
        relayId: String,
        agentId: String,
    )

    @Query("SELECT COUNT(*) FROM chat_records WHERE relayId = :relayId AND agentId = :agentId AND kind != 'pagination'")
    suspend fun count(
        relayId: String,
        agentId: String,
    ): Int

    /** Conserva sólo los `keep` registros más recientes de un agente (sin borrar metadatos de paginación). */
    @Query(
        """DELETE FROM chat_records WHERE relayId = :relayId AND agentId = :agentId AND kind != 'pagination' AND id NOT IN
           (SELECT id FROM chat_records WHERE relayId = :relayId AND agentId = :agentId AND kind != 'pagination'
            ORDER BY kind DESC, seq DESC, id DESC LIMIT :keep)""",
    )
    suspend fun trim(
        relayId: String,
        agentId: String,
        keep: Int,
    )

    @Query("DELETE FROM chat_records WHERE relayId = :relayId")
    suspend fun clear(relayId: String)

    @Query("DELETE FROM chat_records")
    suspend fun clearAll()
}

@Dao
interface OutboxDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(item: OutboxEntity)

    @Query("SELECT * FROM outbox WHERE clientMsgId = :id")
    suspend fun get(id: String): OutboxEntity?

    @Query("SELECT * FROM outbox WHERE relayId = :relayId ORDER BY createdAt")
    suspend fun all(relayId: String): List<OutboxEntity>

    @Query("SELECT clientMsgId FROM outbox WHERE relayId = :relayId AND agentId = :agentId")
    suspend fun listClientMsgIds(
        relayId: String,
        agentId: String,
    ): List<String>

    @Query("DELETE FROM outbox WHERE clientMsgId = :id")
    suspend fun delete(id: String)

    @Query("UPDATE outbox SET attempts = attempts + 1 WHERE clientMsgId = :id")
    suspend fun bump(id: String)

    @Query("DELETE FROM outbox")
    suspend fun clear()
}

@Dao
abstract class DedupDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insert(item: DedupEntity): Long

    @Query("DELETE FROM notification_dedup WHERE seenAt < :before")
    abstract suspend fun purge(before: Long)

    @Query("DELETE FROM notification_dedup WHERE `key` = :key")
    abstract suspend fun remove(key: String)

    @Query("DELETE FROM notification_dedup")
    abstract suspend fun clear()

    @Query("SELECT seenAt FROM notification_dedup WHERE `key` = :key")
    abstract suspend fun seenAt(key: String): Long?

    /** `true` si [key] se registró dentro de [windowMs] (descarta marcas futuras por clock skew). */
    open suspend fun seenSince(
        key: String,
        windowMs: Long,
        now: Long,
    ): Boolean {
        val at = seenAt(key) ?: return false
        return at in (now - windowMs)..now
    }

    /** Registra [key] con la marca de tiempo más reciente. */
    @Transaction
    open suspend fun mark(
        key: String,
        now: Long,
    ) {
        remove(key)
        insert(DedupEntity(key, now))
    }

    @Query("DELETE FROM notification_dedup WHERE `key` = :key AND seenAt < :cutoff")
    abstract suspend fun removeIfExpired(
        key: String,
        cutoff: Long,
    )

    @Volatile
    private var lastPurgeAt: Long = Long.MIN_VALUE

    @Transaction
    open suspend fun firstSeen(
        key: String,
        now: Long,
    ): Boolean {
        val cutoff = now - DEDUP_WINDOW_MS
        val last = lastPurgeAt
        if (last == Long.MIN_VALUE || now < last || now - last >= DEDUP_PURGE_INTERVAL_MS) {
            lastPurgeAt = now
            purge(cutoff)
        } else {
            removeIfExpired(key, cutoff)
        }
        return insert(DedupEntity(key, now)) != -1L
    }
}

@Dao
interface AgentDraftDao {
    @Query("SELECT * FROM agent_drafts WHERE relayId = :relayId AND agentId = :agentId")
    suspend fun get(
        relayId: String,
        agentId: String,
    ): AgentDraftEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: AgentDraftEntity)

    @Query("DELETE FROM agent_drafts WHERE relayId = :relayId AND agentId = :agentId")
    suspend fun delete(
        relayId: String,
        agentId: String,
    )

    @Query("DELETE FROM agent_drafts WHERE relayId = :relayId")
    suspend fun clearRelay(relayId: String)

    @Query("DELETE FROM agent_drafts")
    suspend fun clearAll()
}

@Dao
interface HeldDraftDao {
    @Query("SELECT * FROM held_drafts WHERE relayId = :relayId AND agentId = :agentId ORDER BY createdAt ASC")
    suspend fun list(
        relayId: String,
        agentId: String,
    ): List<HeldDraftEntity>

    @Query("SELECT * FROM held_drafts WHERE clientMsgId = :clientMsgId")
    suspend fun get(clientMsgId: String): HeldDraftEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: HeldDraftEntity)

    @Query(
        """DELETE FROM held_drafts
           WHERE relayId = :relayId AND agentId = :agentId
           AND clientMsgId NOT IN (
               SELECT clientMsgId FROM held_drafts
               WHERE relayId = :relayId AND agentId = :agentId
               ORDER BY createdAt DESC, clientMsgId DESC
               LIMIT :keep
           )""",
    )
    suspend fun trimAgent(
        relayId: String,
        agentId: String,
        keep: Int,
    )

    @Transaction
    suspend fun upsertBounded(
        item: HeldDraftEntity,
        maxPerAgent: Int,
    ) {
        upsert(item)
        trimAgent(item.relayId, item.agentId, maxPerAgent)
    }

    @Query("UPDATE held_drafts SET lost = :lost WHERE clientMsgId = :clientMsgId")
    suspend fun markLost(
        clientMsgId: String,
        lost: Boolean,
    )

    @Query("UPDATE held_drafts SET lost = 1 WHERE relayId = :relayId AND agentId = :agentId")
    suspend fun markAllLost(
        relayId: String,
        agentId: String,
    )

    @Query("UPDATE held_drafts SET lost = 1 WHERE relayId = :relayId AND lost = 0")
    suspend fun markAllLostForRelay(relayId: String)

    @Query("UPDATE held_drafts SET lost = 1 WHERE lost = 0")
    suspend fun markAllLostGlobal()

    @Query("DELETE FROM held_drafts WHERE clientMsgId = :clientMsgId")
    suspend fun delete(clientMsgId: String)

    @Query("DELETE FROM held_drafts WHERE relayId = :relayId AND agentId = :agentId")
    suspend fun clearAgent(
        relayId: String,
        agentId: String,
    )

    @Query("DELETE FROM held_drafts WHERE relayId = :relayId")
    suspend fun clearRelay(relayId: String)

    @Query("DELETE FROM held_drafts")
    suspend fun clearAll()
}

@Dao
interface AgentSeenDao {
    @Query("SELECT * FROM agent_seen_state WHERE relayId = :relayId")
    fun observe(relayId: String): Flow<List<AgentSeenEntity>>

    @Query("SELECT * FROM agent_seen_state WHERE relayId = :relayId AND agentId = :agentId")
    suspend fun get(
        relayId: String,
        agentId: String,
    ): AgentSeenEntity?

    @Query(
        "INSERT INTO agent_seen_state (relayId, agentId, lastSeenSeq, lastSeenDoneSeq, lastSeenAt) " +
            "VALUES (:relayId, :agentId, :lastSeenSeq, :lastSeenDoneSeq, :lastSeenAt) " +
            "ON CONFLICT(relayId, agentId) DO UPDATE SET " +
            "lastSeenSeq = MAX(lastSeenSeq, excluded.lastSeenSeq), " +
            "lastSeenDoneSeq = MAX(lastSeenDoneSeq, excluded.lastSeenDoneSeq), " +
            "lastSeenAt = MAX(lastSeenAt, excluded.lastSeenAt)",
    )
    suspend fun upsertMax(
        relayId: String,
        agentId: String,
        lastSeenSeq: Long,
        lastSeenDoneSeq: Long,
        lastSeenAt: Long,
    )

    @Query("DELETE FROM agent_seen_state WHERE relayId = :relayId AND agentId = :agentId")
    suspend fun delete(
        relayId: String,
        agentId: String,
    )

    @Query("DELETE FROM agent_seen_state WHERE relayId = :relayId")
    suspend fun clearRelay(relayId: String)

    @Query("DELETE FROM agent_seen_state")
    suspend fun clearAll()
}

@Dao
interface AgentQueuedMessageDao {
    @Query(
        "SELECT text FROM agent_queued_messages WHERE relayId = :relayId AND agentId = :agentId ORDER BY position ASC, id ASC",
    )
    fun observeTexts(
        relayId: String,
        agentId: String,
    ): Flow<List<String>>

    @Query(
        "SELECT text FROM agent_queued_messages WHERE relayId = :relayId AND agentId = :agentId ORDER BY position ASC, id ASC",
    )
    suspend fun listTexts(
        relayId: String,
        agentId: String,
    ): List<String>

    @Insert
    suspend fun insertAll(items: List<AgentQueuedMessageEntity>)

    @Query("DELETE FROM agent_queued_messages WHERE relayId = :relayId AND agentId = :agentId")
    suspend fun clearAgent(
        relayId: String,
        agentId: String,
    )

    @Transaction
    suspend fun replaceForAgent(
        relayId: String,
        agentId: String,
        items: List<String>,
        now: Long,
    ) {
        clearAgent(relayId, agentId)
        if (items.isNotEmpty()) {
            insertAll(
                items.mapIndexed { index, text ->
                    AgentQueuedMessageEntity(
                        relayId = relayId,
                        agentId = agentId,
                        position = index,
                        text = text,
                        createdAt = now,
                    )
                },
            )
        }
    }

    @Query("DELETE FROM agent_queued_messages WHERE relayId = :relayId")
    suspend fun clearRelay(relayId: String)

    @Query("DELETE FROM agent_queued_messages")
    suspend fun clearAll()
}
