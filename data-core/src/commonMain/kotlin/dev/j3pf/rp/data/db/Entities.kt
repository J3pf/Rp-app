package dev.j3pf.rp.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "machines", primaryKeys = ["relayId", "machineId"])
data class MachineEntity(
    val relayId: String,
    val machineId: String,
    val name: String,
    val context: String,
    val color: String,
    val icon: String?,
    val online: Boolean,
    val agentCount: Int,
    val openPromptCount: Int,
    val hostOnline: Boolean,
    val quotasJson: String? = null,
)

@Entity(
    tableName = "agents",
    primaryKeys = ["relayId", "agentId"],
    indices = [Index("relayId", "machineId"), Index("relayId", "online", "lastSeenAt")],
)
data class AgentEntity(
    val relayId: String,
    val agentId: String,
    val machineId: String,
    val machineName: String,
    val machineContext: String,
    val machineColor: String,
    val sessionName: String?,
    val cwd: String?,
    val gitBranch: String?,
    val model: String?,
    val status: String,
    val online: Boolean,
    val lastSeenAt: Long?,
    val lastMessagePreview: String?,
    val launcher: String?,
    val herdrPaneId: String?,
    val herdrTabId: String?,
    val herdrWorkspaceId: String?,
    val gentleMode: String?,
    val redacted: Boolean,
    val spawnedByHost: Boolean,
    val theme: String? = null,
    val todoCompleted: Int = 0,
    val todoTotal: Int = 0,
    val activeTask: String? = null,
)

/** Agente + contador de prompts abiertos calculado desde la tabla `prompts`. */
data class AgentWithCounts(
    @androidx.room.Embedded val agent: AgentEntity,
    val openPrompts: Int,
)

object PromptState {
    const val OPEN = "open"
    const val RESOLVED = "resolved"

    /**
     * Ventana durante la que un prompt ya respondido no puede resucitar: ni un `prompt.opened`
     * repetido, ni un `app.welcome` generado antes de la respuesta, ni un push duplicado.
     * Pasada la ventana, un id reutilizado legítimamente se vuelve a mostrar.
     */
    const val REPLAY_WINDOW_MS = 10 * 60_000L
}

@Entity(
    tableName = "prompts",
    primaryKeys = ["relayId", "promptId"],
    indices = [
        Index("relayId", "agentId"),
        Index("relayId", "state"),
        Index("relayId", "agentId", "state"),
        Index("state", "resolvedAt"),
    ],
)
data class PromptEntity(
    val relayId: String,
    val promptId: String,
    val agentId: String,
    /** JSON del `Prompt`. */
    val json: String,
    val state: String,
    /** 0 low · 1 medium · 2 high, para ordenar. */
    val dangerRank: Int,
    val openedAt: Long,
    val resolvedBy: String? = null,
    val resolvedAt: Long? = null,
)

object RecordKind {
    const val ENTRY = "entry"
    const val EVENT = "event"
    const val PAGINATION = "pagination"
}

/** Historial del chat persistido: entradas normalizadas y eventos finales (message_end, tool_execution_*...). */
@Entity(
    tableName = "chat_records",
    indices = [
        Index("relayId", "agentId", "kind", "seq"),
        Index("relayId", "agentId", "id"),
    ],
)
data class ChatRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val relayId: String,
    val agentId: String,
    val kind: String,
    val epoch: String?,
    val seq: Long,
    val json: String,
)

/** Mensajes pendientes de enviar (offline); `clientMsgId` es la clave de idempotencia. */
@Entity(tableName = "outbox", indices = [Index("relayId", "createdAt")])
data class OutboxEntity(
    @PrimaryKey val clientMsgId: String,
    val relayId: String,
    val agentId: String,
    val json: String,
    val attempts: Int = 0,
    val createdAt: Long,
)

/** Deduplicación de notificaciones por `promptId`/`pushId` durante 24 h. */
@Entity(tableName = "notification_dedup", indices = [Index("seenAt")])
data class DedupEntity(
    @PrimaryKey val key: String,
    val seenAt: Long,
)

/** Per-agent composer draft persisted locally (Room v5). */
@Entity(
    tableName = "agent_drafts",
    primaryKeys = ["relayId", "agentId"],
)
data class AgentDraftEntity(
    val relayId: String,
    val agentId: String,
    val text: String,
    val updatedAt: Long,
)

/** In-flight send record (`HeldDraft`) for send-hold and reconnect reconciliation (Room v5). */
@Entity(
    tableName = "held_drafts",
    indices = [Index("relayId", "agentId", "createdAt")],
)
data class HeldDraftEntity(
    @PrimaryKey val clientMsgId: String,
    val relayId: String,
    val agentId: String,
    val text: String,
    val baselineUserMsgCount: Int,
    val createdAt: Long,
    val lost: Boolean,
)

/** Per-agent local read cursor, strictly separate from `AgentEntity.lastSeenAt` (Room v5). */
@Entity(
    tableName = "agent_seen_state",
    primaryKeys = ["relayId", "agentId"],
)
data class AgentSeenEntity(
    val relayId: String,
    val agentId: String,
    val lastSeenSeq: Long,
    val lastSeenDoneSeq: Long,
    val lastSeenAt: Long,
)

/** Persisted ordered follow-up queue items per agent (Room v5). */
@Entity(
    tableName = "agent_queued_messages",
    indices = [Index("relayId", "agentId", "position")],
)
data class AgentQueuedMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val relayId: String,
    val agentId: String,
    val position: Int,
    val text: String,
    val createdAt: Long,
)
