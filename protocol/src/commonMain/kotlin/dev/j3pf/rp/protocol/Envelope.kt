package dev.j3pf.rp.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlin.time.Clock

const val PROTOCOL_VERSION = 1
const val MAX_FRAME_BYTES = 1024 * 1024
private const val MAX_ENVELOPE_TYPE_LENGTH = 64
private const val MAX_ENVELOPE_ID_LENGTH = 128

/** Códigos de cierre propios del WebSocket (PROTOCOLO §1). */
object CloseCodes {
    const val NORMAL = 1000
    const val SERVICE_RESTART = 1012
    const val TRY_AGAIN_LATER = 1013
    const val INVALID_TOKEN = 4001
    const val INCOMPATIBLE_VERSION = 4002
    const val REPLACED = 4003
    const val INVALID_FRAME = 4008

    /** Cierres tras los cuales no se debe reconectar. */
    fun isFatal(code: Int) = code == INVALID_TOKEN || code == INCOMPATIBLE_VERSION
}

/** Sobre común a todos los frames WS (PROTOCOLO §2). */
@Serializable
data class Envelope(
    val v: Int = PROTOCOL_VERSION,
    val t: String,
    val id: String? = null,
    val re: String? = null,
    @Serializable(with = LenientLongSerializer::class)
    val ts: Long? = null,
    val d: JsonElement = JsonObject(emptyMap()),
) {
    fun encode(): String = RpJson.encodeToString(serializer(), this)

    inline fun <reified T> body(): T = RpJson.decodeFromJsonElement(d)

    companion object {
        fun parse(text: String): Envelope {
            if (text.encodeToByteArray().size > MAX_FRAME_BYTES) {
                throw SerializationException("Envelope exceeds max frame size ($MAX_FRAME_BYTES bytes)")
            }
            val envelope = RpJson.decodeFromString(serializer(), text)
            if (envelope.v < 1) {
                throw SerializationException("Invalid envelope version: ${envelope.v}")
            }
            if (envelope.t.isEmpty() || envelope.t.length > MAX_ENVELOPE_TYPE_LENGTH) {
                throw SerializationException("Invalid envelope type length: ${envelope.t.length}")
            }
            if (envelope.id != null && (envelope.id.isEmpty() || envelope.id.length > MAX_ENVELOPE_ID_LENGTH)) {
                throw SerializationException("Invalid envelope id length: ${envelope.id.length}")
            }
            if (envelope.re != null && (envelope.re.isEmpty() || envelope.re.length > MAX_ENVELOPE_ID_LENGTH)) {
                throw SerializationException("Invalid envelope re length: ${envelope.re.length}")
            }
            val body = envelope.d as? JsonObject ?: return envelope
            val opened = ContentCodec.resolve(envelope.t, body, envelope.id)
            return if (opened === body) envelope else envelope.copy(d = opened)
        }

        fun parseOrNull(text: String): Envelope? = runCatching { parse(text) }.getOrNull()

        inline fun <reified T> of(
            type: String,
            body: T,
            id: String? = null,
            re: String? = null,
            ts: Long = Clock.System.now().toEpochMilliseconds(),
        ): Envelope = Envelope(t = type, id = id, re = re, ts = ts, d = RpJson.encodeToJsonElement(body))

        fun empty(
            type: String,
            id: String? = null,
        ) = Envelope(t = type, id = id, ts = Clock.System.now().toEpochMilliseconds())
    }
}

/** Cuerpo de un `error`. */
@Serializable
data class ErrorBody(
    val code: String,
    val message: String = "",
    val reason: String? = null,
)

object ErrorCodes {
    const val BAD_REQUEST = "bad_request"
    const val UNAUTHORIZED = "unauthorized"
    const val NOT_FOUND = "not_found"
    const val CONFLICT = "conflict"
    const val AGENT_OFFLINE = "agent_offline"
    const val AGENT_TIMEOUT = "agent_timeout"
    const val HOST_OFFLINE = "host_offline"
    const val TIMEOUT = "timeout"
    const val TOO_LARGE = "too_large"
    const val RATE_LIMITED = "rate_limited"
    const val INTERNAL = "internal"
    const val AGENT_CLOSE_UNSUPPORTED = "agent_close_unsupported"
}

/** Tipos de mensaje (`t`). */
object MsgType {
    // App → relay
    const val APP_HELLO = "app.hello"
    const val APP_STATE = "app.state"
    const val AGENT_SUBSCRIBE = "agent.subscribe"
    const val AGENT_HISTORY_OLDER = "agent.history.older"
    const val AGENT_UNSUBSCRIBE = "agent.unsubscribe"
    const val USER_MESSAGE = "user.message"
    const val AGENT_CONTROL = "agent.control"
    const val AGENT_ABORT = "agent.abort"
    const val PROMPT_ANSWER = "prompt.answer"
    const val AGENT_FORGET = "agent.forget"
    const val AGENT_CLOSE = "agent.close"
    const val AGENT_ARCHIVED = "agent.archived"
    const val AGENT_PURGE = "agent.purge"
    const val PUSH_ACK = "push.ack"
    const val HOST_LIST_DIRS = "host.list_dirs"
    const val HOST_HERDR_LAYOUT = "host.herdr_layout"
    const val HOST_SPAWN = "host.spawn"
    const val HOST_KILL = "host.kill"
    const val HOST_HERDR_CLOSE = "host.herdr_close"
    const val HOST_HERDR_CLOSED = "host.herdr_closed"
    const val HOST_GIT_DIFF = "host.git_diff"
    const val HOST_GIT_DISCARD = "host.git_discard"
    const val HOST_FILE_EXPORT = "host.file_export"
    const val HOST_FILES_LIST = "host.files.list"
    const val HOST_FILE_READ = "host.file.read"
    const val HOST_TERM_SNAPSHOT = "host.term.snapshot"
    const val HOST_TERM_INPUT = "host.term.input"
    const val HOST_PREVIEW_OPEN = "host.preview.open"
    const val HOST_WORKTREE_REMOVE = "host.worktree.remove"
    const val HOST_MEMORY_QUERY = "host.memory.query"
    const val HOST_GENTLE_SESSIONS = "host.gentle_sessions"
    const val HOST_GENTLE_BOTS = "host.gentle_bots"
    const val HOST_AGY_CATALOG = "host.agy_catalog"
    const val HOST_AGY_ARTIFACTS = "host.agy_artifacts"
    const val MESH_SUBSCRIBE = "mesh.subscribe"
    const val MESH_UNSUBSCRIBE = "mesh.unsubscribe"

    // Relay → app
    const val APP_WELCOME = "app.welcome"
    const val AGENT_HISTORY = "agent.history"
    const val AGENT_HISTORY_PAGE = "agent.history.page"
    const val AGENT_EVENT = "agent.event"
    const val MACHINES_UPDATE = "machines.update"
    const val AGENTS_UPDATE = "agents.update"
    const val PROMPT_OPENED = "prompt.opened"
    const val PROMPT_RESOLVED = "prompt.resolved"
    const val PROMPT_ANSWER_RESULT = "prompt.answer.result"
    const val USER_MESSAGE_ACK = "user.message.ack"
    const val AGENT_CONTROL_RESULT = "agent.control.result"
    const val TERMINAL_WAIT = "terminal_wait"
    const val PUSH_NOTIFY = "push.notify"
    const val HOSTS_UPDATE = "hosts.update"
    const val HOST_DIRS = "host.dirs"
    const val HOST_HERDR_LAYOUT_RESULT = "host.herdr_layout.result"
    const val HOST_SPAWNED = "host.spawned"
    const val HOST_GIT_DIFF_RESULT = "host.git_diff.result"
    const val HOST_GIT_DISCARD_RESULT = "host.git_discard.result"
    const val HOST_FILE_EXPORT_RESULT = "host.file_export.result"
    const val HOST_FILES_LIST_RESULT = "host.files.list.result"
    const val HOST_FILE_READ_RESULT = "host.file.read.result"
    const val HOST_TERM_SNAPSHOT_RESULT = "host.term.snapshot.result"
    const val HOST_TERM_INPUT_RESULT = "host.term.input.result"
    const val HOST_PREVIEW_OPENED = "host.preview.opened"
    const val HOST_WORKTREE_REMOVE_RESULT = "host.worktree.remove.result"
    const val HOST_MEMORY_RESULT = "host.memory.result"
    const val HOST_GENTLE_SESSIONS_RESULT = "host.gentle_sessions.result"
    const val HOST_GENTLE_BOTS_RESULT = "host.gentle_bots.result"
    const val HOST_AGY_CATALOG_RESULT = "host.agy_catalog.result"
    const val HOST_AGY_ARTIFACTS_RESULT = "host.agy_artifacts.result"
    const val AGENT_ARCHIVED_LIST = "agent.archived.list"
    const val AGENT_CLOSED = "agent.closed"
    const val MESH_SNAPSHOT = "mesh.snapshot"
    const val MESH_UPDATE = "mesh.update"
    const val MESH_COMM = "mesh.comm"
    const val ACK = "ack"
    const val ERROR = "error"
}
