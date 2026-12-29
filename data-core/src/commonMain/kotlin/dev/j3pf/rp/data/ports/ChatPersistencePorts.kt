package dev.j3pf.rp.data.ports

import kotlinx.coroutines.flow.Flow

/** Per-agent composer draft persisted across screen exits and app restarts. */
data class DraftRecord(
    val relayId: String,
    val agentId: String,
    val text: String,
    val updatedAt: Long,
)

/** Persistence port for per-`(relayId, agentId)` composer drafts. */
interface DraftStore {
    suspend fun get(
        relayId: String,
        agentId: String,
    ): DraftRecord?

    suspend fun put(
        relayId: String,
        agentId: String,
        text: String,
        updatedAt: Long,
    )

    suspend fun delete(
        relayId: String,
        agentId: String,
    )

    suspend fun clearRelay(relayId: String)

    suspend fun clearAll()
}

/**
 * In-flight send record kept until confirmed delivered, explicitly rejected, or reconciled
 * against a post-reconnect `agent.history` snapshot.
 */
data class HeldDraftRecord(
    val relayId: String,
    val agentId: String,
    val clientMsgId: String,
    val text: String,
    val baselineUserMsgCount: Int,
    val createdAt: Long,
    val lost: Boolean = false,
)

/** Persistence port for in-flight send-hold records (`HeldDraft`). */
interface HeldDraftStore {
    suspend fun list(
        relayId: String,
        agentId: String,
    ): List<HeldDraftRecord>

    suspend fun get(clientMsgId: String): HeldDraftRecord?

    suspend fun put(record: HeldDraftRecord)

    suspend fun markLost(
        clientMsgId: String,
        lost: Boolean = true,
    )

    suspend fun markAllLost(
        relayId: String,
        agentId: String,
    )

    suspend fun markAllLostForRelay(relayId: String)

    suspend fun markAllLost()

    suspend fun delete(clientMsgId: String)

    suspend fun clearAgent(
        relayId: String,
        agentId: String,
    )

    suspend fun clearRelay(relayId: String)

    suspend fun clearAll()
}

/**
 * Local read cursor for an agent, strictly separate from `AgentEntity.lastSeenAt`
 * (which is the server heartbeat).
 */
data class AgentSeenRecord(
    val relayId: String,
    val agentId: String,
    val lastSeenSeq: Long,
    val lastSeenDoneSeq: Long,
    val lastSeenAt: Long,
)

/** Persistence port for per-`(relayId, agentId)` local seen/read cursors. */
interface AgentSeenStore {
    fun observe(relayId: String): Flow<List<AgentSeenRecord>>

    suspend fun get(
        relayId: String,
        agentId: String,
    ): AgentSeenRecord?

    suspend fun markSeen(
        relayId: String,
        agentId: String,
        lastSeenSeq: Long,
        lastSeenDoneSeq: Long,
        lastSeenAt: Long,
    )

    suspend fun delete(
        relayId: String,
        agentId: String,
    )

    suspend fun clearRelay(relayId: String)

    suspend fun clearAll()
}

/** Persistence port for per-`(relayId, agentId)` ordered follow-up message queues. */
interface ChatQueueStore {
    fun observe(
        relayId: String,
        agentId: String,
    ): Flow<List<String>>

    suspend fun list(
        relayId: String,
        agentId: String,
    ): List<String>

    suspend fun replace(
        relayId: String,
        agentId: String,
        items: List<String>,
        now: Long,
    )

    suspend fun clearAgent(
        relayId: String,
        agentId: String,
    )

    suspend fun clearRelay(relayId: String)

    suspend fun clearAll()
}
