package dev.j3pf.rp.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
data class PairDeviceRequest(
    val code: String,
    val name: String,
    val fcmToken: String? = null,
    val pubkey: String? = null,
)

@Serializable
data class PairDeviceResponse(
    val deviceId: String,
    val deviceToken: String,
    val pushKey: String,
    val relayName: String = "",
    val relayId: String? = null,
)

@Serializable
data class PairCodeResponse(
    val code: String,
    @Serializable(with = LenientLongSerializer::class)
    val expiresAt: Long? = null,
)

@Serializable
data class PushChannelsRequest(
    val fcmToken: String? = null,
    val direct: Boolean,
    val platform: String? = null,
    /** Empty string explicitly clears BOTH APNs fields (the relay stores tokens per environment); null omits to keep the current value. */
    val apnsToken: String? = null,
    /** Valid only with a token; "sandbox"|"production" as the payload's delivery environment. */
    val apnsEnvironment: String? = null,
)

@Serializable
data class MachinePatch(
    val name: String? = null,
    val context: String? = null,
    val color: String? = null,
    val icon: String? = null,
    val quietHours: QuietHours? = null,
)

private val QUIET_HOURS_TIME_RE = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")

@Serializable
data class QuietHours(
    val from: String,
    val to: String,
    val tz: String? = null,
) {
    init {
        require(QUIET_HOURS_TIME_RE.matches(from)) { "Invalid QuietHours.from: $from" }
        require(QUIET_HOURS_TIME_RE.matches(to)) { "Invalid QuietHours.to: $to" }
        tz?.let { require(it.length <= 64) { "QuietHours.tz exceeds 64 chars" } }
    }
}

@Serializable
data class MachinePrefs(
    val mute: Boolean = false,
    val categories: Map<String, Boolean> = emptyMap(),
    val quietHours: QuietHours? = null,
)

@Serializable
data class NotifyPrefs(
    val categories: Map<String, Boolean> = emptyMap(),
    val machines: Map<String, MachinePrefs> = emptyMap(),
    val criticalAlways: Boolean? = null,
)

@Serializable
data class DeviceInfo(
    val deviceId: String,
    val name: String = "",
    @Serializable(with = LenientLongSerializer::class)
    val createdAt: Long? = null,
    @Serializable(with = LenientLongSerializer::class)
    val lastSeenAt: Long? = null,
    val revoked: Boolean = false,
    val current: Boolean = false,
    val direct: Boolean = false,
    val fcm: Boolean = false,
    val connected: Boolean = false,
)

@Serializable
data class DevicesResponse(
    val devices: List<DeviceInfo> = emptyList(),
)

@Serializable
data class MachinesResponse(
    val machines: List<MachineSummary> = emptyList(),
)

@Serializable
data class PromptsResponse(
    val prompts: List<Prompt> = emptyList(),
)

@Serializable
data class OkResponse(
    val ok: Boolean = true,
    val reason: String? = null,
)

@Serializable
data class AnswerPromptRequest(
    val answer: Answer,
)

@Serializable
data class BlobInfo(
    val blobId: String,
    val sha256: String? = null,
    @Serializable(with = LenientLongSerializer::class)
    val size: Long = 0,
    val mime: String? = null,
)

@Serializable
data class HealthResponse(
    val ok: Boolean = true,
    val version: String? = null,
    val uptime: Double? = null,
)

/** Cuerpos de los mensajes de rp-host (PROTOCOLO §9). */
@Serializable
data class HostBackends(
    val herdr: String? = null,
    val rex: String? = null,
    val tmux: String? = null,
    val wt: Boolean = false,
    val console: Boolean = false,
    val acp: String? = null,
)

@Serializable
data class HostInfo(
    val machineId: String,
    val hostname: String = "",
    val roots: List<String> = emptyList(),
    val online: Boolean = false,
    val backends: HostBackends? = null,
    val defaultBackend: String? = null,
    val launchers: List<String> = emptyList(),
    val defaultLauncher: String? = null,
)

@Serializable
data class HostsUpdate(
    val upsert: List<HostInfo> = emptyList(),
    val remove: List<String> = emptyList(),
)

@Serializable
data class HostListDirs(
    val machineId: String,
    val path: String,
)

@Serializable
data class HostWorkspace(
    val name: String,
    val path: String,
    val active: Boolean? = null,
    val tabs: Int? = null,
    val source: String? = null,
)

@Serializable
data class HostDirs(
    val path: String,
    val dirs: List<String> = emptyList(),
    val workspaces: List<HostWorkspace> = emptyList(),
)

@Serializable
data class HostMachineRef(
    val machineId: String,
)

@Serializable
data class HerdrPane(
    val id: String,
    val agent: String? = null,
)

@Serializable
data class HerdrTab(
    val id: String,
    val label: String = "",
    val panes: List<HerdrPane> = emptyList(),
)

@Serializable
data class HerdrWorkspace(
    val id: String,
    val label: String = "",
    val cwd: String? = null,
    val tabs: List<HerdrTab> = emptyList(),
)

@Serializable
data class HerdrLayout(
    val workspaces: List<HerdrWorkspace> = emptyList(),
)

@Serializable
data class HerdrTarget(
    val type: String,
    val workspaceId: String? = null,
    val paneId: String? = null,
    val direction: String? = null,
)

@Serializable
data class HostWorktreeSpec(
    val branch: String,
    val baseRef: String? = null,
)

object AgyEffortLevels {
    val VALID: Set<String> = setOf("none", "low", "medium", "high", "xhigh", "max")
}

object AgyExecutionModes {
    val VALID: Set<String> = setOf("default", "accept-edits", "auto", "plan")
}

@Serializable
data class HostSpawn(
    val machineId: String,
    val cwd: String,
    val name: String? = null,
    val launcher: String? = null,
    val backend: String? = null,
    val herdrTarget: HerdrTarget? = null,
    val initialPrompt: String? = null,
    val sessionId: String? = null,
    val continueLast: Boolean? = null,
    val worktree: HostWorktreeSpec? = null,
    val model: String? = null,
    val effort: String? = null,
    val mode: String? = null,
    val sandbox: Boolean? = null,
    val agent: String? = null,
    val addDirs: List<String>? = null,
    val resumeConversationId: String? = null,
) {
    init {
        if (effort != null) {
            require(effort in AgyEffortLevels.VALID) { "Invalid AGY effort: $effort" }
        }
        if (mode != null) {
            require(mode in AgyExecutionModes.VALID) { "Invalid AGY mode: $mode" }
        }
    }
}

@Serializable
data class HostSpawned(
    val spawnId: String,
    val backend: String? = null,
    val herdr: HerdrSpawnLoc? = null,
    val tmuxSession: String? = null,
    val rex: RexSpawnLoc? = null,
    val worktreePath: String? = null,
    val worktreeBranch: String? = null,
)

@Serializable
data class HostKill(
    val machineId: String,
    val spawnId: String,
)

@Serializable
data class HerdrSpawnLoc(
    val workspaceId: String? = null,
    val paneId: String? = null,
)

@Serializable
data class RexSpawnLoc(
    val sessionId: String? = null,
    val windowId: String? = null,
    val blockId: String? = null,
)

@Serializable
data class HostFilesList(
    val machineId: String,
    val cwd: String,
    val query: String? = null,
    val limit: Int? = null,
)

@Serializable
data class HostFileEntry(
    val path: String,
    @Serializable(with = LenientLongSerializer::class)
    val size: Long? = null,
)

@Serializable
data class HostFilesListResult(
    val cwd: String = "",
    val files: List<HostFileEntry> = emptyList(),
    val truncated: Boolean = false,
)

@Serializable
data class HostFileRead(
    val machineId: String,
    val cwd: String,
    val path: String,
    val maxBytes: Int? = null,
)

@Serializable
data class HostFileReadResult(
    val path: String,
    val content: String = "",
    @Serializable(with = LenientLongSerializer::class)
    val size: Long = 0L,
    val truncated: Boolean = false,
    val binary: Boolean = false,
)

@Serializable
data class HostTermSnapshot(
    val machineId: String,
    val paneId: String,
    val backend: String? = null,
    val lines: Int? = null,
    val ifNoneMatch: String? = null,
)

@Serializable
data class HostTermSnapshotResult(
    val paneId: String,
    val content: String = "",
    val ok: Boolean = false,
    val truncated: Boolean = false,
    val etag: String? = null,
    val unchanged: Boolean = false,
    val error: String? = null,
)

@Serializable
data class HostTermInput(
    val machineId: String,
    val paneId: String,
    val backend: String? = null,
    val text: String? = null,
    val keys: List<String>? = null,
)

@Serializable
data class HostTermInputResult(
    val ok: Boolean = false,
    val error: String? = null,
)

@Serializable
data class HostPreviewOpen(
    val machineId: String,
    val agentId: String,
    val port: Int,
)

@Serializable
data class HostPreviewOpened(
    val url: String = "",
    val path: String = "",
    val port: Int = 0,
    @Serializable(with = LenientLongSerializer::class)
    val expiresAt: Long = 0L,
)

@Serializable
data class HostWorktreeRemove(
    val machineId: String,
    val path: String,
    val force: Boolean? = null,
)

@Serializable
data class HostWorktreeRemoveResult(
    val ok: Boolean = false,
    val path: String = "",
    val branch: String? = null,
    val dirty: Boolean = false,
    val error: String? = null,
)

@Serializable
data class HostMemoryQuery(
    val machineId: String,
    val cwd: String? = null,
    val project: String? = null,
    val allProjects: Boolean? = null,
    val query: String? = null,
    val limit: Int? = null,
)

@Serializable
data class HostMemoryObservation(
    val id: Long,
    val type: String = "observation",
    val title: String = "",
    val content: String = "",
    val project: String? = null,
    val scope: String? = null,
    val topicKey: String? = null,
    val revisionCount: Int? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

@Serializable
data class HostMemoryResult(
    val project: String? = null,
    val observations: List<HostMemoryObservation> = emptyList(),
    val hasMore: Boolean = false,
    val error: String? = null,
)

object HostGentleSessionActions {
    const val LIST = "list"
    const val WAKE = "wake"
    const val HIBERNATE = "hibernate"
    const val CLOSE = "close"
    const val UNDO = "undo"
    const val DETAILS = "details"
    const val GET_CLOSE_ASLEEP = "get_close_asleep"
    const val SET_CLOSE_ASLEEP = "set_close_asleep"
    const val HOLD = "hold"
    const val RESTART_IF_IDLE = "restart_if_idle"

    val VALID =
        setOf(
            LIST,
            WAKE,
            HIBERNATE,
            CLOSE,
            UNDO,
            DETAILS,
            GET_CLOSE_ASLEEP,
            SET_CLOSE_ASLEEP,
            HOLD,
            RESTART_IF_IDLE,
        )
}

@Serializable
data class HostGentleSessionsRequest(
    val machineId: String,
    val action: String,
    val sessionId: String? = null,
    val undoSeconds: Int? = null,
    val seconds: Int? = null,
    val subagentId: String? = null,
    val cwd: String? = null,
    val resume: String? = null,
) {
    init {
        require(action in HostGentleSessionActions.VALID) { "Invalid host.gentle_sessions action: $action" }
        undoSeconds?.let { require(it in 1..600) { "undoSeconds must be in 1..600, got $it" } }
        seconds?.let { require(it in 0..604_800) { "seconds must be in 0..604800, got $it" } }
    }
}

@Serializable
data class HostGentleSessionTodo(
    val done: Int = 0,
    val doing: Int = 0,
    val blocked: Int = 0,
    val total: Int = 0,
    val now: String? = null,
)

@Serializable
data class HostGentleSessionQuestion(
    val id: String,
    val method: String = "",
    val title: String = "",
)

@Serializable
data class HostGentleSessionSubagent(
    val id: String,
    val name: String = "",
    val agent: String = "",
    val state: String = "",
    val task: String? = null,
)

@Serializable
data class HostGentleSessionSubagents(
    val shown: List<HostGentleSessionSubagent> = emptyList(),
    val more: Int = 0,
)

@Serializable
data class HostGentleSessionItem(
    val id: String,
    val title: String = "",
    val cwd: String? = null,
    val state: String? = null,
    @Serializable(with = LenientLongSerializer::class)
    val since: Long? = null,
    val error: String? = null,
    val hibernated: Boolean = false,
    val restored: Boolean = false,
    val closed: Boolean = false,
    val failed: String? = null,
    val todo: HostGentleSessionTodo? = null,
    val question: HostGentleSessionQuestion? = null,
    val subagents: HostGentleSessionSubagents? = null,
    val sessionFile: String? = null,
)

@Serializable
data class HostGentleSessionDetails(
    val asked: String? = null,
    val did: JsonElement? = null,
    val said: String? = null,
    val context: JsonElement? = null,
    val todo: HostGentleSessionTodo? = null,
    val subagents: HostGentleSessionSubagents? = null,
    val question: HostGentleSessionQuestion? = null,
    val dialog: JsonElement? = null,
    val subagent: JsonElement? = null,
)

@Serializable
data class HostGentleSessionsCapabilities(
    val closeUndo: Boolean = false,
    val closeAsleep: Boolean = false,
    val holdsAsleep: Boolean = false,
    val restartIfIdle: Boolean = false,
)

@Serializable
data class HostGentleSessionsResult(
    val available: Boolean = false,
    val ok: Boolean = false,
    val action: String = "list",
    val sessions: List<HostGentleSessionItem> = emptyList(),
    val sessionId: String? = null,
    val details: HostGentleSessionDetails? = null,
    val closeAsleepSeconds: Int? = null,
    val capabilities: HostGentleSessionsCapabilities? = null,
    val error: String? = null,
)

@Serializable
data class HostGentleBotsRequest(
    val machineId: String,
    val action: String,
    val botId: String? = null,
    val name: String? = null,
    val instructions: String? = null,
    val cwd: String? = null,
    val assignmentId: String? = null,
    val text: String? = null,
    val workKey: String? = null,
    val time: String? = null,
    val days: List<Int>? = null,
    val enabled: Boolean? = null,
)

@Serializable
data class HostGentleBot(
    val id: String,
    val name: String = "",
    val instructions: String = "",
    val cwd: String = "",
)

@Serializable
data class HostGentleBotAssignment(
    val id: String,
    val botId: String = "",
    val text: String = "",
    val state: String = "queued",
    val runState: String? = null,
    val sessionId: String? = null,
    val sessionAvailable: Boolean = false,
    val reason: String? = null,
)

@Serializable
data class HostGentleBotReply(
    val id: String = "",
    val text: String = "",
    @Serializable(with = LenientLongSerializer::class)
    val createdAt: Long? = null,
)

@Serializable
data class HostGentleBotDaily(
    val enabled: Boolean = false,
    val workKey: String? = null,
    val text: String? = null,
    val time: String? = null,
    val days: List<Int> = emptyList(),
    val clockTime: String? = null,
)

@Serializable
data class HostGentleBotsResult(
    val available: Boolean = false,
    val ok: Boolean = false,
    val action: String = "list",
    val bots: List<HostGentleBot> = emptyList(),
    val bot: HostGentleBot? = null,
    val assignments: List<HostGentleBotAssignment> = emptyList(),
    val assignment: HostGentleBotAssignment? = null,
    val replies: List<HostGentleBotReply> = emptyList(),
    val daily: HostGentleBotDaily? = null,
    val error: String? = null,
)

@Serializable
data class GentleProfileDraft(
    val config: JsonObject = JsonObject(emptyMap()),
    val orchestratorMode: String? = null,
    val controlledEngineering: Boolean? = null,
)

@Serializable
data class AgentControlRequest(
    val agentId: String,
    val action: String,
    val mode: String? = null,
    val enabled: Boolean? = null,
    val scope: String? = null,
    val taskId: String? = null,
    val profile: String? = null,
    val profileMode: String? = null,
    val profileDraft: GentleProfileDraft? = null,
    val profileBase: JsonObject? = null,
    val confirmation: String? = null,
    val sessionScope: String? = null,
    val sessionId: String? = null,
    val jobId: String? = null,
    val rootId: String? = null,
    val filePath: String? = null,
    val sinceVersion: Int? = null,
    val policy: String? = null,
    val provider: String? = null,
    val modelId: String? = null,
    val queueKind: String? = null,
    val queueIndex: Int? = null,
    val effort: String? = null,
    val agyMode: String? = null,
    val name: String? = null,
    val conversationIds: List<String>? = null,
) {
    init {
        if (effort != null) {
            require(effort in AgyEffortLevels.VALID) { "Invalid AGY effort: $effort" }
        }
        if (agyMode != null) {
            require(agyMode in AgyExecutionModes.VALID) { "Invalid AGY mode: $agyMode" }
        }
    }
}

@Serializable
data class GentlePermissionsState(
    val available: Boolean = false,
    val mode: String? = null,
    val defaultMode: String? = null,
    val yolo: Boolean? = null,
)

@Serializable
data class GentleReviewScopes(
    val global: String = "unknown",
    val clone: String = "unknown",
)

@Serializable
data class GentleReviewState(
    val available: Boolean = false,
    val effective: String = "unknown",
    val source: String = "unknown",
    val scopes: GentleReviewScopes = GentleReviewScopes(),
)

@Serializable
data class GentleSubagentUsage(
    val total: Double = 0.0,
    val cost: Double = 0.0,
    val input: Double? = null,
    val output: Double? = null,
    val cache: Double? = null,
    val reasoning: Double? = null,
)

@Serializable
data class GentleSubagentItem(
    val id: String,
    val agent: String = "subagent",
    val status: String = "unknown",
    val model: String = "",
    val modelSource: String? = null,
    val fallbackFrom: String? = null,
    val thinking: String? = null,
    val lastStep: String = "",
    val usage: GentleSubagentUsage = GentleSubagentUsage(),
    val turns: Int? = null,
    val toolCalls: Int? = null,
    val activeTool: String? = null,
)

@Serializable
data class GentleSubagentsState(
    val available: Boolean = false,
    val items: List<GentleSubagentItem> = emptyList(),
)

@Serializable
data class GentleSubagentCancelResult(
    val taskId: String,
    val requested: Boolean = false,
    val changed: Boolean = false,
)

@Serializable
data class GentleProfileNote(
    val level: String = "info",
    val text: String = "",
)

@Serializable
data class GentleProfilesState(
    val available: Boolean = false,
    val active: String? = null,
    val items: List<String> = emptyList(),
)

@Serializable
data class GentleProfileApplyResult(
    val status: String = "",
    val profile: String? = null,
    val mode: String? = null,
    val title: String? = null,
    val message: String? = null,
    val confirmation: String? = null,
    val notes: List<GentleProfileNote> = emptyList(),
)

@Serializable
data class GentleSessionItem(
    val id: String,
    val name: String? = null,
    val modified: Double = 0.0,
    val messageCount: Int? = null,
    val firstMessage: String = "",
    val project: String = "unknown",
    val current: Boolean = false,
)

@Serializable
data class GentleSessionsState(
    val available: Boolean = false,
    val canSwitch: Boolean = false,
    val items: List<GentleSessionItem> = emptyList(),
)

@Serializable
data class GentleJobItem(
    val id: String,
    val label: String = "",
    val status: String = "running",
    @Serializable(with = LenientLongSerializer::class)
    val startedAt: Long? = null,
    @Serializable(with = LenientLongSerializer::class)
    val elapsedMs: Long? = null,
    @Serializable(with = LenientLongSerializer::class)
    val finishedAt: Long? = null,
    val exitCode: Int? = null,
)

@Serializable
data class GentleJobsState(
    val available: Boolean = false,
    val running: List<GentleJobItem> = emptyList(),
    val recent: List<GentleJobItem> = emptyList(),
)

@Serializable
data class GentleJobOutput(
    val id: String,
    val label: String? = null,
    val status: String? = null,
    val output: String = "",
    val truncated: Boolean = false,
)

@Serializable
data class GentleChangeRoot(
    val id: String,
    val label: String = "",
)

@Serializable
data class GentleChangeFile(
    val root: String,
    val path: String,
    val status: String = "modified",
    val added: Int? = null,
    val deleted: Int? = null,
)

@Serializable
data class GentleChangesState(
    val available: Boolean = false,
    val roots: List<GentleChangeRoot> = emptyList(),
    val files: List<GentleChangeFile> = emptyList(),
    val truncated: Boolean = false,
)

@Serializable
data class GentleChangeDiff(
    val root: String,
    val path: String,
    val diff: String = "",
    val truncated: Boolean = false,
)

@Serializable
data class GentleSubagentThreadItem(
    val kind: String = "text",
    val text: String? = null,
    val name: String? = null,
    val args: String? = null,
    val running: Boolean = false,
    val isError: Boolean = false,
    val output: String? = null,
)

@Serializable
data class GentleSubagentThread(
    val id: String,
    val version: Int = 0,
    val items: List<GentleSubagentThreadItem> = emptyList(),
    val dropped: Int? = null,
    val truncated: Boolean = false,
)

@Serializable
data class GentleBackgroundSubagentsState(
    val available: Boolean = false,
    val effective: Boolean = false,
    val source: String? = null,
    val capability: String? = null,
    val status: String? = null,
    val confirmation: String? = null,
    val message: String? = null,
)

@Serializable
data class GentleUpdateStatus(
    val available: Boolean = false,
    val current: String? = null,
    val latest: String? = null,
    val updateAvailable: Boolean = false,
    val notes: String? = null,
)

@Serializable
data class AgentModelInfo(
    val provider: String,
    val id: String,
    val name: String = "",
    val reasoning: Boolean = false,
    val thinkingLevelMap: Map<String, String>? = null,
    val inputCost: Double? = null,
    val outputCost: Double? = null,
    val cacheReadCost: Double? = null,
    val cacheWriteCost: Double? = null,
    val active: Boolean = false,
)

@Serializable
data class GentleProfileBinding(
    val session: String? = null,
    val default: String? = null,
    val repo: String? = null,
    val effective: String? = null,
    val source: String? = null,
)

@Serializable
data class GentleAgentDefinition(
    val name: String,
    val role: String? = null,
    val description: String? = null,
    val job: String? = null,
    val defaultModel: String? = null,
    val defaultThinking: String? = null,
)

@Serializable
data class GentleProfileEditorState(
    val canEdit: Boolean = false,
    val profiles: JsonObject = JsonObject(emptyMap()),
    val workflow: JsonElement? = null,
    val active: String? = null,
    val binding: GentleProfileBinding? = null,
    val agentDefinitions: List<GentleAgentDefinition> = emptyList(),
    val models: List<AgentModelInfo> = emptyList(),
    val revision: String? = null,
)

@Serializable
data class GentleProfileSaveResult(
    val profile: String? = null,
    val status: String = "",
    val notes: List<GentleProfileNote> = emptyList(),
) {
    init {
        if (status.isNotEmpty()) {
            require(status in setOf("saved", "stale", "not_saved")) {
                "Invalid GentleProfileSaveResult.status: $status"
            }
        }
    }
}

@Serializable
data class AgentModelsState(
    val available: Boolean = false,
    val activeProvider: String? = null,
    val activeModelId: String? = null,
    val items: List<AgentModelInfo> = emptyList(),
)

@Serializable
data class AgentQueueState(
    val available: Boolean = false,
    val canEdit: Boolean = false,
    val steering: List<String> = emptyList(),
    val followUp: List<String> = emptyList(),
    val poppedText: String? = null,
)

@Serializable
data class AgyControlState(
    val available: Boolean = false,
    val effort: String? = null,
    val availableEfforts: List<String> = emptyList(),
    val showThinking: Boolean? = null,
    val mode: String? = null,
    val conversationId: String? = null,
    val conversationTitle: String? = null,
    val acpBacked: Boolean? = null,
    val serverAvailable: Boolean? = null,
) {
    init {
        if (effort != null) {
            require(effort in AgyEffortLevels.VALID) { "Invalid AGY effort: $effort" }
        }
        require(availableEfforts.all { it in AgyEffortLevels.VALID }) {
            "Invalid AGY availableEfforts: $availableEfforts"
        }
        if (mode != null) {
            require(mode in AgyExecutionModes.VALID) { "Invalid AGY mode: $mode" }
        }
    }
}

@Serializable
data class HostAgyConversation(
    val id: String,
    val title: String = "",
    val status: String? = null,
    val sizeLabel: String? = null,
    val modifiedAt: String? = null,
)

@Serializable
data class HostAgyCatalogRequest(
    val machineId: String,
    val refresh: Boolean? = null,
)

@Serializable
data class HostAgyCatalogResult(
    val available: Boolean = false,
    val models: List<AgentModelInfo> = emptyList(),
    val agents: List<String> = emptyList(),
    val conversations: List<HostAgyConversation> = emptyList(),
    val acpAvailable: Boolean? = null,
    val serverRunning: Boolean? = null,
    val error: String? = null,
)

@Serializable
data class HostAgyArtifact(
    val name: String,
    val path: String,
    @Serializable(with = LenientLongSerializer::class)
    val size: Long = 0L,
    @Serializable(with = LenientLongSerializer::class)
    val mtimeMs: Long = 0L,
    val kind: String = "other",
)

@Serializable
data class HostAgyArtifactsRequest(
    val machineId: String,
    val conversationId: String,
)

@Serializable
data class HostAgyArtifactsResult(
    val available: Boolean = false,
    val conversationId: String = "",
    val artifacts: List<HostAgyArtifact> = emptyList(),
    val error: String? = null,
)

@Serializable
data class AgentControlResult(
    val reqId: String = "",
    val agentId: String? = null,
    val ok: Boolean = false,
    val action: String = "",
    val permissions: GentlePermissionsState? = null,
    val review: GentleReviewState? = null,
    val subagents: GentleSubagentsState? = null,
    val cancelled: GentleSubagentCancelResult? = null,
    val profiles: GentleProfilesState? = null,
    val profileResult: GentleProfileApplyResult? = null,
    val profileEditor: GentleProfileEditorState? = null,
    val profileSave: GentleProfileSaveResult? = null,
    val sessions: GentleSessionsState? = null,
    val jobs: GentleJobsState? = null,
    val jobOutput: GentleJobOutput? = null,
    val changes: GentleChangesState? = null,
    val changeDiff: GentleChangeDiff? = null,
    val subagentThread: GentleSubagentThread? = null,
    val backgroundSubagents: GentleBackgroundSubagentsState? = null,
    val updateStatus: GentleUpdateStatus? = null,
    val models: AgentModelsState? = null,
    val queue: AgentQueueState? = null,
    val agy: AgyControlState? = null,
    val desktopRpcAvailable: Boolean? = null,
    val error: String? = null,
)

/**
 * Returns true if [cwd] points to a direct child directory inside a RemotePi-managed `.rp-worktrees/` folder.
 */
fun isManagedWorktreePath(cwd: String?): Boolean {
    if (cwd.isNullOrBlank()) return false
    if (cwd.any { ch -> ch.code == 0 || ch.isISOControl() }) return false
    val normalized = cwd.trim().replace('\\', '/').trimEnd('/')
    val isAbsoluteUnix = normalized.startsWith("/")
    val isAbsoluteWindows =
        normalized.length >= 3 &&
            (normalized[0] in 'A'..'Z' || normalized[0] in 'a'..'z') &&
            normalized[1] == ':' &&
            normalized[2] == '/'
    if (!isAbsoluteUnix && !isAbsoluteWindows) return false
    val parts = normalized.split('/').filter { it.isNotEmpty() }
    if (parts.any { it == "." || it == ".." }) return false
    val idx = parts.lastIndexOf(".rp-worktrees")
    val minIdx = if (isAbsoluteWindows) 2 else 1
    if (idx < minIdx || idx != parts.lastIndex - 1) return false
    val child = parts.last()
    return child.isNotEmpty() && child != "." && child != ".."
}

private fun extractHttpHost(url: String): String? {
    val afterScheme =
        when {
            url.startsWith("https://", ignoreCase = true) -> url.substring(8)
            url.startsWith("http://", ignoreCase = true) -> url.substring(7)
            else -> return null
        }
    val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
    val hostPort = authority.substringAfterLast('@')
    if (hostPort.startsWith("[")) {
        val end = hostPort.indexOf(']')
        return if (end > 0) hostPort.substring(1, end).lowercase() else null
    }
    return hostPort.substringBefore(':').lowercase()
}

private fun isLoopbackHttpUrl(url: String): Boolean {
    val host = extractHttpHost(url) ?: return false
    return host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "10.0.2.2"
}

private fun isPrivateLanIpv4Host(host: String): Boolean {
    val parts = host.split('.')
    if (parts.size != 4) return false
    val octets = parts.map { it.toIntOrNull() ?: return false }
    if (octets.any { it !in 0..255 }) return false
    val (a, b) = octets[0] to octets[1]
    return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
}

private fun isLocalOrPrivateHttpUrl(url: String): Boolean {
    if (isLoopbackHttpUrl(url)) return true
    val host = extractHttpHost(url) ?: return false
    return isPrivateLanIpv4Host(host)
}

private fun hasForbiddenUrlChars(value: String): Boolean =
    value.any { ch -> ch <= ' ' || ch.isISOControl() || ch == '@' || ch == '\\' }

private fun extractOrigin(url: String): String? {
    val lower = url.lowercase()
    val scheme =
        when {
            lower.startsWith("https://") -> "https"
            lower.startsWith("http://") -> "http"
            else -> return null
        }
    val afterScheme = url.substring(scheme.length + 3)
    val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
    if (authority.isEmpty() || authority.contains('@')) return null
    val normalizedAuthority = authority.lowercase()
    val defaultPortSuffix = if (scheme == "https") ":443" else ":80"
    val canonicalAuthority =
        if (normalizedAuthority.endsWith(defaultPortSuffix)) {
            normalizedAuthority.removeSuffix(defaultPortSuffix)
        } else {
            normalizedAuthority
        }
    return "$scheme://$canonicalAuthority"
}

private fun isSafePreviewPath(path: String): Boolean {
    if (!path.startsWith("/preview/")) return false
    if (hasForbiddenUrlChars(path)) return false
    val pathOnly = path.substringBefore('?').substringBefore('#')
    val segments = pathOnly.split('/')
    return segments.none { seg ->
        seg == ".." || seg.equals("%2e%2e", ignoreCase = true) || seg.equals(".%2e", ignoreCase = true) || seg.equals("%2e.", ignoreCase = true)
    }
}

private fun extractUrlPath(absUrl: String): String {
    val schemeEnd = absUrl.indexOf("://")
    if (schemeEnd < 0) return ""
    val afterScheme = absUrl.substring(schemeEnd + 3)
    val delimIdx = afterScheme.indexOfFirst { it == '/' || it == '?' || it == '#' }
    if (delimIdx < 0 || afterScheme[delimIdx] != '/') return ""
    return afterScheme.substring(delimIdx)
}

/**
 * Resolves a safe HTTP(S) preview URL from a relay [HostPreviewOpened] response.
 * Constrains absolute URLs to [relayBaseUrl]'s origin, rejects non-local cleartext `http://`,
 * userinfo (`@`), whitespace/control characters, and path traversal (`..`).
 */
fun resolvePreviewUrl(
    opened: HostPreviewOpened,
    relayBaseUrl: String?,
): String? {
    val rawUrl = opened.url.trim()
    val explicitPath = opened.path.trim()
    if (hasForbiddenUrlChars(rawUrl) || hasForbiddenUrlChars(explicitPath)) return null

    val isAbsRaw = rawUrl.startsWith("https://", ignoreCase = true) || rawUrl.startsWith("http://", ignoreCase = true)
    val rawUrlPath = if (isAbsRaw) extractUrlPath(rawUrl) else rawUrl
    val rawPath = explicitPath.ifEmpty { rawUrlPath }
    if (!isSafePreviewPath(rawPath)) return null

    val base = relayBaseUrl?.trim()?.trimEnd('/')?.takeIf { !hasForbiddenUrlChars(it) }
    val baseOrigin = base?.let(::extractOrigin)
    val baseAllowed =
        base != null &&
            baseOrigin != null &&
            (base.startsWith("https://", ignoreCase = true) || isLocalOrPrivateHttpUrl(base))

    if (isAbsRaw) {
        val rawOrigin = extractOrigin(rawUrl) ?: return null
        if (!isSafePreviewPath(rawUrlPath)) return null
        if (isLoopbackHttpUrl(rawUrl) && baseAllowed && !isLoopbackHttpUrl(base)) {
            return base + rawPath
        }
        if (rawUrl.startsWith("http://", ignoreCase = true) && !isLocalOrPrivateHttpUrl(rawUrl)) {
            return null
        }
        if (baseOrigin != null) {
            if (rawOrigin != baseOrigin) return null
            if (!baseAllowed) return null
            return rawUrl
        }
        return if (isLoopbackHttpUrl(rawUrl)) rawUrl else null
    }

    if (!baseAllowed) return null
    return base + rawPath
}
