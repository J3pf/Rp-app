package dev.j3pf.rp.protocol

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.element
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

@Serializable
data class QuotaWindow(
    val id: String,
    val label: String? = null,
    val usedPercent: Double = 0.0,
    val remainingPercent: Double = 100.0,
    val resetsAt: String? = null,
    val resetsInSec: Long? = null,
    val note: String? = null,
    val sparkline: String? = null,
    val burnPctPerHour: Double? = null,
    val paceStatus: String? = null,
    val runsOutInSec: Long? = null,
    val unlimited: Boolean = false,
)

@Serializable
data class QuotaSpend(
    val used: Double,
    val limit: Double? = null,
    val currency: String? = null,
)

@Serializable
data class MachineQuota(
    val family: String,
    val label: String,
    val plan: String? = null,
    val ok: Boolean = true,
    val notConfigured: Boolean = false,
    val error: String? = null,
    val primaryWindowId: String? = null,
    val windows: List<QuotaWindow> = emptyList(),
    val updatedAt: String? = null,
    val recommended: Boolean = false,
    val recommendedReason: String? = null,
    val resetCredits: Double? = null,
    val staleAgeSec: Long? = null,
    val incident: String? = null,
    val provenance: String? = null,
    val spend: QuotaSpend? = null,
)

@Serializable
data class MachineSummary(
    val machineId: String,
    val name: String,
    val context: String = "personal",
    val color: String = "#6750A4",
    val icon: String? = null,
    val online: Boolean = false,
    val agentCount: Int = 0,
    val openPromptCount: Int = 0,
    val hostOnline: Boolean = false,
    val quotas: List<MachineQuota>? = null,
    /** Clave pública P-256 (SPKI base64url) para el contenido sellado; opcional en v1 (PROTOCOLO-V2 §7). */
    val pubkey: String? = null,
    /** Capacidades que anuncia este extremo; `enc1` habilita el contenido sellado. */
    val caps: List<String>? = null,
    val relayId: String? = null,
)

@Serializable
data class HerdrInfo(
    val paneId: String? = null,
    val tabId: String? = null,
    val workspaceId: String? = null,
    val session: String? = null,
)

@Serializable(with = ModelInfoSerializer::class)
data class ModelInfo(
    val provider: String? = null,
    val id: String? = null,
) {
    val label: String get() = id ?: provider ?: ""
}

object ModelInfoSerializer : KSerializer<ModelInfo> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("ModelInfo", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): ModelInfo {
        val jsonDecoder =
            decoder as? JsonDecoder
                ?: return ModelInfo(id = decoder.decodeString())
        return when (val el = jsonDecoder.decodeJsonElement()) {
            is JsonPrimitive -> {
                val str = el.content
                if (str.contains('/')) {
                    val (p, id) = str.split('/', limit = 2)
                    ModelInfo(provider = p, id = id)
                } else {
                    ModelInfo(id = str)
                }
            }

            is JsonObject -> {
                val p = el["provider"]?.jsonPrimitive?.contentOrNull
                val id = el["id"]?.jsonPrimitive?.contentOrNull
                ModelInfo(provider = p, id = id)
            }

            else -> {
                ModelInfo()
            }
        }
    }

    override fun serialize(
        encoder: Encoder,
        value: ModelInfo,
    ) {
        val str = if (value.provider != null && value.id != null) "${value.provider}/${value.id}" else value.label
        encoder.encodeString(str)
    }
}

object AgentStatus {
    const val IDLE = "idle"
    const val WORKING = "working"
    const val WAITING_INPUT = "waiting_input"
    const val COMPACTING = "compacting"
    const val ERROR = "error"
    const val DONE = "done"
}

@Serializable
data class DevPort(
    val port: Int,
    val label: String? = null,
) {
    init {
        require(port in 1..65535) { "DevPort.port must be in 1..65535, got $port" }
    }
}

@Serializable
data class AgentSubagentSummary(
    val taskId: String,
    val agent: String,
    val label: String? = null,
    val status: String = "running",
    @Serializable(with = LenientLongSerializer::class)
    val startedAt: Long? = null,
    @Serializable(with = LenientLongSerializer::class)
    val endedAt: Long? = null,
)

@Serializable
data class AgentSummary(
    val agentId: String,
    val machineId: String,
    val machineName: String = "",
    val machineContext: String = "personal",
    val machineColor: String = "#6750A4",
    val sessionName: String? = null,
    val cwd: String? = null,
    val gitBranch: String? = null,
    val model: ModelInfo? = null,
    val status: String = AgentStatus.IDLE,
    val online: Boolean = false,
    @Serializable(with = LenientLongSerializer::class)
    val lastSeenAt: Long? = null,
    val openPromptCount: Int = 0,
    val lastMessagePreview: String? = null,
    val launcher: String? = null,
    val herdr: HerdrInfo? = null,
    val gentleMode: String? = null,
    val theme: String? = null,
    val redacted: Boolean = false,
    val spawnedByHost: Boolean = false,
    val todoCompleted: Int = 0,
    val todoTotal: Int = 0,
    val activeTask: String? = null,
    val contextTokens: Int? = null,
    val contextWindow: Int? = null,
    val contextPercent: Int? = null,
    val devPorts: List<DevPort> = emptyList(),
    val progress: Int? = null,
    val lastError: String? = null,
    @Serializable(with = LenientLongSerializer::class)
    val lastSeq: Long? = null,
    @Serializable(with = LenientLongSerializer::class)
    val lastDoneSeq: Long? = null,
    val subagentSummaries: List<AgentSubagentSummary> = emptyList(),
    val caps: List<String>? = null,
    val kind: String? = null,
) {
    init {
        if (progress != null) {
            require(progress in 0..100) { "AgentSummary.progress must be in 0..100, got $progress" }
        }
    }
}

data class HerdrTabMeta(
    val orderIndex: Int? = null,
    val isDone: Boolean = false,
    val contextTokens: Int? = null,
    val contextWindow: Int? = null,
    val contextPercent: Int? = null,
    val cleanTabId: String? = null,
)

private val HERDR_TAB_META_REGEX =
    Regex("^(?:#(\\d{1,6}))?(~done)?(?:@(\\d+)/(\\d+))?\\|(.*)$")

fun parseHerdrTabMeta(rawTabId: String?): HerdrTabMeta {
    if (rawTabId == null) return HerdrTabMeta()
    val match = HERDR_TAB_META_REGEX.matchEntire(rawTabId)
    if (match != null && (match.groupValues[1].isNotEmpty() || match.groupValues[2].isNotEmpty() || match.groupValues[3].isNotEmpty())) {
        val order = match.groupValues[1].toIntOrNull()
        val isDone = match.groupValues[2].isNotEmpty()
        val tokens = match.groupValues[3].toIntOrNull()
        val window = match.groupValues[4].toIntOrNull()
        val percent =
            if (tokens != null && window != null && window > 0) {
                ((tokens.toDouble() / window) * 100.0).let { kotlin.math.round(it).toInt().coerceIn(0, 100) }
            } else {
                null
            }
        val clean = match.groupValues[5].takeIf { it.isNotEmpty() }
        return HerdrTabMeta(
            orderIndex = order,
            isDone = isDone,
            contextTokens = tokens,
            contextWindow = window,
            contextPercent = percent,
            cleanTabId = clean,
        )
    }
    return HerdrTabMeta(cleanTabId = rawTabId.takeIf { it.isNotEmpty() })
}

fun AgentSummary.normalized(): AgentSummary {
    val tabMeta = parseHerdrTabMeta(herdr?.tabId)
    val effectiveStatus =
        if (status == AgentStatus.IDLE && tabMeta.isDone) {
            AgentStatus.DONE
        } else {
            status
        }
    val tokens = contextTokens ?: tabMeta.contextTokens
    val window = contextWindow ?: tabMeta.contextWindow
    val percent =
        contextPercent
            ?: tabMeta.contextPercent
            ?: if (tokens != null && window != null && window > 0) {
                kotlin.math.round((tokens.toDouble() / window) * 100.0).toInt().coerceIn(0, 100)
            } else {
                null
            }
    return if (
        effectiveStatus == status &&
            tokens == contextTokens &&
            window == contextWindow &&
            percent == contextPercent
    ) {
        this
    } else {
        copy(
            status = effectiveStatus,
            contextTokens = tokens,
            contextWindow = window,
            contextPercent = percent,
        )
    }
}

fun formatCompactTokens(tokens: Int): String {
    if (tokens >= 1_000_000) {
        val tenths = (tokens + 50_000) / 100_000
        return if (tenths % 10 == 0) "${tenths / 10}M" else "${tenths / 10}.${tenths % 10}M"
    }
    if (tokens >= 10_000) {
        return "${(tokens + 500) / 1_000}k"
    }
    if (tokens >= 1_000) {
        val tenths = (tokens + 50) / 100
        return if (tenths % 10 == 0) "${tenths / 10}k" else "${tenths / 10}.${tenths % 10}k"
    }
    return tokens.toString()
}

@Serializable
data class PromptOption(
    val id: String,
    val label: String,
    val description: String? = null,
    val preview: String? = null,
)

@Serializable
data class QuestionDef(
    val question: String,
    val header: String? = null,
    val multiSelect: Boolean = false,
    val allowFreeText: Boolean = false,
    val options: List<PromptOption> = emptyList(),
)

@Serializable
data class PromptSource(
    val extension: String? = null,
    val tool: String? = null,
    val subagent: Boolean = false,
)

@Serializable
data class PromptTool(
    val name: String,
    val args: JsonElement? = null,
)

object PromptKind {
    const val CONFIRM = "confirm"
    const val SELECT = "select"
    const val INPUT = "input"
    const val QUESTIONNAIRE = "questionnaire"
}

object PromptCategory {
    const val PERMISSION = "permission"
    const val QUESTION = "question"
    const val DIALOG = "dialog"
}

object Danger {
    const val LOW = "low"
    const val MEDIUM = "medium"
    const val HIGH = "high"

    fun rank(d: String?): Int =
        when (d) {
            HIGH -> 2
            MEDIUM -> 1
            else -> 0
        }
}

@Serializable
data class PromptContext(
    val happening: TextOrSealed? = null,
    val done: TextOrSealed? = null,
    val risk: TextOrSealed? = null,
    val recommendation: TextOrSealed? = null,
    val ifUnanswered: TextOrSealed? = null,
) {
    val happeningText: String? get() = happening?.clearText?.takeIf { it.isNotBlank() }
    val doneText: String? get() = done?.clearText?.takeIf { it.isNotBlank() }
    val riskText: String? get() = risk?.clearText?.takeIf { it.isNotBlank() }
    val recommendationText: String? get() = recommendation?.clearText?.takeIf { it.isNotBlank() }
    val ifUnansweredText: String? get() = ifUnanswered?.clearText?.takeIf { it.isNotBlank() }

    fun hasClearContent(): Boolean =
        happeningText != null ||
            doneText != null ||
            riskText != null ||
            recommendationText != null ||
            ifUnansweredText != null

    fun hasSealedFields(): Boolean =
        happening is TextOrSealed.Sealed ||
            done is TextOrSealed.Sealed ||
            risk is TextOrSealed.Sealed ||
            recommendation is TextOrSealed.Sealed ||
            ifUnanswered is TextOrSealed.Sealed
}

@Serializable
data class PromptOpenOption(
    val id: String,
    val label: TextOrSealed,
    val description: String? = null,
    val preview: String? = null,
)

@Serializable
data class PromptOpenQuestion(
    val question: TextOrSealed,
    val header: TextOrSealed? = null,
    val multiSelect: Boolean = false,
    val allowFreeText: Boolean = false,
    val options: List<PromptOpenOption> = emptyList(),
)

@Serializable
data class PromptSealedView(
    val deviceId: String,
    val title: TextOrSealed,
    val message: TextOrSealed? = null,
    val context: PromptContext? = null,
    val options: List<PromptOpenOption> = emptyList(),
    val questions: List<PromptOpenQuestion>? = null,
    val allowFreeText: Boolean = false,
)

@Serializable
data class PromptOpen(
    val promptId: String,
    val agentId: String? = null,
    val kind: String = PromptKind.SELECT,
    val category: String = PromptCategory.DIALOG,
    val title: TextOrSealed = TextOrSealed.Clear(""),
    val message: TextOrSealed? = null,
    val context: PromptContext? = null,
    val sealedFor: String? = null,
    val sealedViews: List<PromptSealedView>? = null,
    val options: List<PromptOpenOption> = emptyList(),
    val allowFreeText: Boolean = false,
    val placeholder: String? = null,
    val questions: List<PromptOpenQuestion>? = null,
    val source: PromptSource? = null,
    val tool: PromptTool? = null,
    val danger: String = Danger.LOW,
    @Serializable(with = LenientLongSerializer::class)
    val expiresAt: Long? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @JsonNames("createdAt")
    @Serializable(with = LenientLongSerializer::class)
    val openedAt: Long? = null,
    val redacted: Boolean = false,
)

@Serializable
private data class PromptSurrogate(
    val promptId: String,
    val agentId: String,
    val kind: String = PromptKind.SELECT,
    val category: String = PromptCategory.DIALOG,
    val title: String = "",
    val message: String? = null,
    val context: PromptContext? = null,
    val options: List<PromptOption> = emptyList(),
    val allowFreeText: Boolean = false,
    val placeholder: String? = null,
    val questions: List<QuestionDef>? = null,
    val source: PromptSource? = null,
    val tool: PromptTool? = null,
    val danger: String = Danger.LOW,
    @Serializable(with = LenientLongSerializer::class)
    val expiresAt: Long? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @JsonNames("createdAt")
    @Serializable(with = LenientLongSerializer::class)
    val openedAt: Long? = null,
    val redacted: Boolean = false,
) {
    fun toPrompt(): Prompt =
        Prompt(
            promptId = promptId,
            agentId = agentId,
            kind = kind,
            category = category,
            title = title,
            message = message,
            context = context,
            options = options,
            allowFreeText = allowFreeText,
            placeholder = placeholder,
            questions = questions,
            source = source,
            tool = tool,
            danger = danger,
            expiresAt = expiresAt,
            openedAt = openedAt,
            redacted = redacted,
        )
}

object PromptSerializer : KSerializer<Prompt> {
    private val delegate = PromptSurrogate.serializer()
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun serialize(
        encoder: Encoder,
        value: Prompt,
    ) {
        delegate.serialize(
            encoder,
            PromptSurrogate(
                promptId = value.promptId,
                agentId = value.agentId,
                kind = value.kind,
                category = value.category,
                title = value.title,
                message = value.message,
                context = value.context,
                options = value.options,
                allowFreeText = value.allowFreeText,
                placeholder = value.placeholder,
                questions = value.questions,
                source = value.source,
                tool = value.tool,
                danger = value.danger,
                expiresAt = value.expiresAt,
                openedAt = value.openedAt,
                redacted = value.redacted,
            ),
        )
    }

    override fun deserialize(decoder: Decoder): Prompt {
        if (decoder is JsonDecoder) {
            val el = decoder.decodeJsonElement()
            val obj = el as? JsonObject ?: throw SerializationException("Prompt must be a JSON object")
            if ("push" in obj || "sealedViews" in obj) {
                throw SerializationException("Prompt must not contain leaked push or sealedViews fields")
            }
            return decoder.json.decodeFromJsonElement(delegate, obj).toPrompt()
        }
        return delegate.deserialize(decoder).toPrompt()
    }
}

/** Cuerpo de `prompt.open` / `prompt.opened` y elementos de `openPrompts`. */
@Serializable(with = PromptSerializer::class)
data class Prompt(
    val promptId: String,
    val agentId: String,
    val kind: String = PromptKind.SELECT,
    val category: String = PromptCategory.DIALOG,
    val title: String = "",
    val message: String? = null,
    val context: PromptContext? = null,
    val options: List<PromptOption> = emptyList(),
    val allowFreeText: Boolean = false,
    val placeholder: String? = null,
    val questions: List<QuestionDef>? = null,
    val source: PromptSource? = null,
    val tool: PromptTool? = null,
    val danger: String = Danger.LOW,
    @Serializable(with = LenientLongSerializer::class)
    val expiresAt: Long? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @JsonNames("createdAt")
    @Serializable(with = LenientLongSerializer::class)
    val openedAt: Long? = null,
    val redacted: Boolean = false,
)

/** Respuesta a un prompt (PROTOCOLO §5). Sólo se rellena el campo que corresponde. */
@Serializable
data class QuestionAnswer(
    val questionIndex: Int,
    val optionIds: List<String>? = null,
    /** Texto en claro (v1) o sellado (v2, PROTOCOLO-V2 §4). */
    val text: TextOrSealed? = null,
) {
    init {
        require(questionIndex >= 0) { "QuestionAnswer.questionIndex must be >= 0, got $questionIndex" }
        optionIds?.let { ids ->
            require(ids.size <= 64) { "QuestionAnswer.optionIds exceeds 64 items" }
            require(ids.all { it.length <= 256 }) { "QuestionAnswer.optionIds item exceeds 256 chars" }
        }
    }

    constructor(
        questionIndex: Int,
        optionIds: List<String>? = null,
        text: String,
    ) : this(
        questionIndex = questionIndex,
        optionIds = optionIds,
        text = TextOrSealed.Clear(text),
    )
}

@Serializable
data class Answer(
    val optionIds: List<String>? = null,
    val confirmed: Boolean? = null,
    /** Texto en claro (v1) o sellado (v2, PROTOCOLO-V2 §4). */
    val text: TextOrSealed? = null,
    val cancelled: Boolean? = null,
    val answers: List<QuestionAnswer>? = null,
) {
    init {
        optionIds?.let { ids ->
            require(ids.size <= 64) { "Answer.optionIds exceeds 64 items" }
            require(ids.all { it.length <= 256 }) { "Answer.optionIds item exceeds 256 chars" }
        }
        answers?.let { list ->
            require(list.size in 1..16) { "Answer.answers must have 1..16 items, got ${list.size}" }
        }
    }
    constructor(
        optionIds: List<String>? = null,
        confirmed: Boolean? = null,
        text: String,
        cancelled: Boolean? = null,
        answers: List<QuestionAnswer>? = null,
    ) : this(
        optionIds = optionIds,
        confirmed = confirmed,
        text = TextOrSealed.Clear(text),
        cancelled = cancelled,
        answers = answers,
    )

    companion object {
        fun option(id: String) = Answer(optionIds = listOf(id))

        fun confirm(yes: Boolean) = Answer(confirmed = yes)

        fun text(t: String) = Answer(text = TextOrSealed.Clear(t))

        fun text(t: TextOrSealed) = Answer(text = t)

        val Cancelled = Answer(cancelled = true)

        fun questionnaire(items: List<QuestionAnswer>) = Answer(answers = items)
    }
}

object ResolvedBy {
    const val LOCAL = "local"
    const val REMOTE = "remote"
    const val TIMEOUT = "timeout"
    const val CANCELLED = "cancelled"
}

@Serializable
data class PromptResolved(
    val promptId: String,
    val by: String = ResolvedBy.LOCAL,
    val answer: Answer? = null,
    val byDeviceId: String? = null,
)

@Serializable
data class Entry(
    val eid: String,
    val kind: String,
    @Serializable(with = LenientLongSerializer::class)
    val at: Long = 0,
    val msg: JsonObject? = null,
)

object EntryKind {
    const val USER = "user"
    const val ASSISTANT = "assistant"
    const val TOOL_RESULT = "tool_result"
    const val BASH = "bash"
    const val CUSTOM = "custom"
    const val COMPACTION = "compaction"
    const val BRANCH_SUMMARY = "branch_summary"
    const val MODEL_CHANGE = "model_change"
}

object TolerantEntryListSerializer : TolerantListSerializer<Entry>({ Entry.serializer() })

object TolerantAgentEventListSerializer : TolerantListSerializer<AgentEvent>({ AgentEvent.serializer() })

object TolerantMachineSummaryListSerializer : TolerantListSerializer<MachineSummary>({ MachineSummary.serializer() })

object TolerantAgentSummaryListSerializer : TolerantListSerializer<AgentSummary>({ AgentSummary.serializer() })

object TolerantPromptListSerializer : TolerantListSerializer<Prompt>({ Prompt.serializer() })

/** Cuerpo de `agent.event` (relay → app) y de los eventos en `AgentHistory`. */
@Serializable
data class AgentEvent(
    val agentId: String = "",
    val epoch: String? = null,
    @Serializable(with = LenientLongSerializer::class)
    val seq: Long = 0,
    val e: JsonObject,
    @Serializable(with = LenientLongSerializer::class)
    val ts: Long? = null,
)

@Serializable
data class AgentHistory(
    val agentId: String,
    val epoch: String? = null,
    @Serializable(with = TolerantEntryListSerializer::class)
    val entries: List<Entry> = emptyList(),
    @Serializable(with = TolerantAgentEventListSerializer::class)
    val events: List<AgentEvent> = emptyList(),
    @Serializable(with = LenientLongSerializer::class)
    val liveFromSeq: Long? = null,
    val truncated: Boolean = false,
    val hasMoreOlder: Boolean = false,
    @Serializable(with = LenientLongSerializer::class)
    val oldestSeq: Long? = null,
    val oldestEntryIndex: Int? = null,
    val hasEarlierHistory: Boolean = false,
    val historyBefore: String? = null,
)

@Serializable
data class AgentHistoryOlder(
    val agentId: String,
    val epoch: String? = null,
    val beforeSeq: Long? = null,
    val beforeEntryIndex: Int? = null,
    val beforeCursor: String? = null,
    val limit: Int? = null,
)

@Serializable
data class AgentHistoryPage(
    val agentId: String,
    val epoch: String? = null,
    @Serializable(with = TolerantEntryListSerializer::class)
    val entries: List<Entry> = emptyList(),
    @Serializable(with = TolerantAgentEventListSerializer::class)
    val events: List<AgentEvent> = emptyList(),
    val hasMoreOlder: Boolean = false,
    @Serializable(with = LenientLongSerializer::class)
    val oldestSeq: Long? = null,
    val oldestEntryIndex: Int? = null,
    val hasEarlierHistory: Boolean = false,
    val historyBefore: String? = null,
)

@Serializable
data class AppHello(
    val deviceId: String,
    val app: AppInfo,
    val subscriptions: String = "all",
    /**
     * Capacidades del cliente (PROTOCOLO-V2 §6). `enc1` habilita que el relay entregue contenido
     * sellado a este dispositivo: sin anunciarla, el relay sólo manda la variante sin contenido.
     * Se anuncia únicamente cuando la app puede abrir de verdad lo sellado (hay identidad E2E),
     * porque anunciar de más es peor que no anunciar.
     */
    val caps: List<String>? = null,
)

@Serializable
data class AppInfo(
    val version: String,
)

@Serializable
data class AppState(
    val screenOn: Boolean,
)

@Serializable
data class AppWelcome(
    @Serializable(with = TolerantMachineSummaryListSerializer::class)
    val machines: List<MachineSummary> = emptyList(),
    @Serializable(with = TolerantAgentSummaryListSerializer::class)
    val agents: List<AgentSummary> = emptyList(),
    @Serializable(with = TolerantPromptListSerializer::class)
    val openPrompts: List<Prompt> = emptyList(),
    val relayId: String? = null,
    val relayName: String? = null,
    @Serializable(with = LenientLongSerializer::class)
    val serverTime: Long? = null,
    val caps: List<String>? = null,
)

@Serializable
data class MachinesUpdate(
    @Serializable(with = TolerantMachineSummaryListSerializer::class)
    val upsert: List<MachineSummary> = emptyList(),
    val remove: List<String> = emptyList(),
)

@Serializable
data class AgentsUpdate(
    @Serializable(with = TolerantAgentSummaryListSerializer::class)
    val upsert: List<AgentSummary> = emptyList(),
    val remove: List<String> = emptyList(),
)

object AgentSubscribeSerializer : KSerializer<AgentSubscribe> {
    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("dev.j3pf.rp.protocol.AgentSubscribe") {
            element<String>("agentId")
            element<Long?>("sinceSeq")
            element<String?>("epoch")
            element<Int?>("limit", isOptional = true)
        }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    override fun serialize(
        encoder: Encoder,
        value: AgentSubscribe,
    ) {
        if (encoder is JsonEncoder) {
            val jsonObject =
                buildJsonObject {
                    put("agentId", JsonPrimitive(value.agentId))
                    put("sinceSeq", value.sinceSeq?.let { JsonPrimitive(it) } ?: JsonNull)
                    put("epoch", value.epoch?.let { JsonPrimitive(it) } ?: JsonNull)
                    value.limit?.let { put("limit", JsonPrimitive(it)) }
                }
            encoder.encodeJsonElement(jsonObject)
        } else {
            val composite = encoder.beginStructure(descriptor)
            composite.encodeStringElement(descriptor, 0, value.agentId)
            composite.encodeNullableSerializableElement(descriptor, 1, Long.serializer().nullable, value.sinceSeq)
            composite.encodeNullableSerializableElement(descriptor, 2, String.serializer().nullable, value.epoch)
            if (value.limit != null) {
                composite.encodeNullableSerializableElement(descriptor, 3, Int.serializer().nullable, value.limit)
            }
            composite.endStructure(descriptor)
        }
    }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    override fun deserialize(decoder: Decoder): AgentSubscribe =
        if (decoder is JsonDecoder) {
            val element = decoder.decodeJsonElement().jsonObject
            val agentId = element["agentId"]?.jsonPrimitive?.content.orEmpty()
            val sinceSeq = element["sinceSeq"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.longOrNull
            val epoch = element["epoch"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull
            val limit = element["limit"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.intOrNull
            AgentSubscribe(agentId, sinceSeq, epoch, limit)
        } else {
            val composite = decoder.beginStructure(descriptor)
            var agentId = ""
            var sinceSeq: Long? = null
            var epoch: String? = null
            var limit: Int? = null
            loop@ while (true) {
                when (val index = composite.decodeElementIndex(descriptor)) {
                    CompositeDecoder.DECODE_DONE -> break@loop
                    0 -> agentId = composite.decodeStringElement(descriptor, 0)
                    1 -> sinceSeq = composite.decodeNullableSerializableElement(descriptor, 1, Long.serializer().nullable)
                    2 -> epoch = composite.decodeNullableSerializableElement(descriptor, 2, String.serializer().nullable)
                    3 -> limit = composite.decodeNullableSerializableElement(descriptor, 3, Int.serializer().nullable)
                }
            }
            composite.endStructure(descriptor)
            AgentSubscribe(agentId, sinceSeq, epoch, limit)
        }
}

@Serializable(with = AgentSubscribeSerializer::class)
data class AgentSubscribe(
    val agentId: String,
    val sinceSeq: Long? = null,
    val epoch: String? = null,
    val limit: Int? = null,
)

@Serializable
data class AgentRef(
    val agentId: String,
)

/**
 * `agent.archived` (app→relay): lista paginada de agentes archivados.
 * Réplica de `AgentArchived` en rp-relay (`app.ts`); todos los campos son opcionales en el contrato.
 */
@Serializable
data class AgentArchivedRequest(
    val machineId: String? = null,
    @Serializable(with = LenientLongSerializer::class)
    val before: Long? = null,
    val limit: Int? = null,
)

/**
 * `agent.archived.list` (relay→app): agentes archivados, paginados por `nextBefore`.
 * Réplica de `ArchivedAgentSummary` / `AgentArchivedList` en rp-relay (`app.ts:54-65`).
 */
@Serializable
data class ArchivedAgentSummary(
    val agentId: String,
    val machineId: String,
    val machineName: String = "",
    val sessionName: String? = null,
    val cwd: String? = null,
    @Serializable(with = LenientLongSerializer::class)
    val archivedAt: Long,
    @Serializable(with = LenientLongSerializer::class)
    val lastSeenAt: Long,
    val lastMessagePreview: String? = null,
    val messageCount: Int = 0,
)

@Serializable
data class AgentArchivedList(
    val agents: List<ArchivedAgentSummary> = emptyList(),
    @Serializable(with = LenientLongSerializer::class)
    val nextBefore: Long? = null,
)

/** `agent.closed` (bridge→relay): un agente desaparece porque su pane de Herdr se cerró. */
@Serializable
data class AgentClosed(
    val reason: String = "pane_closed",
)

/** `host.herdr_close` (relay→host): cierra el pane que aloja al agente. */
@Serializable
data class HerdrClose(
    val machineId: String,
    val paneId: String,
)

/** `host.herdr_closed` (host→relay): resultado del cierre del pane. */
@Serializable
data class HerdrClosed(
    val paneId: String,
    val ok: Boolean,
    val error: String? = null,
)

object Delivery {
    const val AUTO = "auto"
    const val STEER = "steer"
    const val FOLLOW_UP = "followUp"
}

object DeliveryMethod {
    const val AUTO = "auto"
    const val API = "api"
    const val INTERACTIVE = "interactive"
    const val HERDR = "herdr"
}

@Serializable
data class AttachmentRef(
    val blobId: String,
    val name: String,
    val mime: String,
    @Serializable(with = LenientLongSerializer::class)
    val size: Long,
    val sha256: String? = null,
)

@Serializable
data class UserMessage(
    val agentId: String,
    val clientMsgId: String,
    /** Texto en claro (v1) o sellado (v2); PROTOCOLO-V2 §4. */
    val text: TextOrSealed,
    val attachments: List<AttachmentRef> = emptyList(),
    val delivery: String = Delivery.AUTO,
    val method: String = DeliveryMethod.AUTO,
    val asCommand: Boolean = false,
    val deviceId: String? = null,
)

@Serializable
data class UserMessageAck(
    val clientMsgId: String,
    val disposition: String,
    val method: String? = null,
    val error: String? = null,
) {
    val isFailure: Boolean get() = disposition == "rejected"
}

@Serializable
data class PromptAnswerRequest(
    val promptId: String,
    val answer: Answer,
)

@Serializable
data class PromptAnswerResult(
    val ok: Boolean,
    val reason: String? = null,
) {
    val alreadyResolved: Boolean get() = reason == "already_resolved"
}

@Serializable
data class TerminalWait(
    val agentId: String,
    val kind: String? = null,
    val title: String? = null,
    val active: Boolean = true,
)

/** `push.notify` del canal directo: mismo cuerpo que el FCM descifrado. */
@Serializable
data class PushNotify(
    val k: String,
    val pushId: String? = null,
    /** Cuerpo en claro (v1 o push sin `enc1`). */
    val body: JsonObject = JsonObject(emptyMap()),
    /** Cuerpo sellado por la máquina para este dispositivo (PROTOCOLO-V2 §10); sustituye a `body`. */
    val enc: JsonObject? = null,
)

@Serializable
data class PushAck(
    val pushId: String,
)

object PushKind {
    const val PROMPT = "prompt"
    const val CANCEL = "cancel"
    const val SETTLED = "settled"
    const val ERROR = "error"
    const val TERMINAL_WAIT = "terminal_wait"
    const val TEST = "test"
}

/** Cuerpo descifrado de un push `k=prompt` (PROTOCOLO §8.1). */
@Serializable
data class PushPromptBody(
    val promptId: String,
    val agentId: String,
    val agentLabel: String = "",
    val machineId: String = "",
    val machineName: String = "",
    val machineContext: String = "personal",
    val kind: String = PromptKind.SELECT,
    val category: String = PromptCategory.DIALOG,
    val title: String = "",
    val message: String? = null,
    val options: List<PromptOption> = emptyList(),
    val allowFreeText: Boolean = false,
    val danger: String = Danger.LOW,
    @Serializable(with = LenientLongSerializer::class)
    val expiresAt: Long? = null,
    val redacted: Boolean = false,
)

@Serializable
data class PushCancelBody(
    val promptId: String,
)

@Serializable
data class PushSettledBody(
    val agentId: String,
    val agentLabel: String = "",
    val preview: String? = null,
    val machineId: String = "",
    val machineName: String = "",
    val machineContext: String = "personal",
    val message: String? = null,
    val redacted: Boolean = false,
)

@Serializable
data class PushErrorBody(
    val agentId: String? = null,
    val agentLabel: String? = null,
    val machineId: String? = null,
    val machineName: String? = null,
    val machineContext: String? = null,
    val detail: String? = null,
    val message: String? = null,
    val title: String? = null,
    val redacted: Boolean = false,
)

// ───────────────────────────── TODOs y Subagentes ─────────────────────────────

@Serializable
data class TodoItem(
    @Serializable(with = LenientStringSerializer::class)
    val id: String,
    val title: String,
    val status: String = "pending", // pending, in_progress, blocked, done, dropped
    val note: String? = null,
) {
    constructor(
        id: Int,
        title: String,
        status: String = "pending",
        note: String? = null,
    ) : this(id.toString(), title, status, note)
}

@Serializable
data class TodoState(
    val tasks: List<TodoItem> = emptyList(),
) {
    val total: Int get() = tasks.size
    val completed: Int get() = tasks.count { it.status == "done" }
    val inProgress: TodoItem? get() = tasks.firstOrNull { it.status == "in_progress" }
}

@Serializable
data class TokenUsage(
    @Serializable(with = LenientLongSerializer::class)
    val input: Long = 0,
    @Serializable(with = LenientLongSerializer::class)
    val output: Long = 0,
    @Serializable(with = LenientLongSerializer::class)
    val cacheRead: Long = 0,
    @Serializable(with = LenientLongSerializer::class)
    val cacheWrite: Long = 0,
    @Serializable(with = LenientLongSerializer::class)
    val total: Long = 0,
    val cost: Double? = null,
)

@Serializable
data class SubagentInfo(
    val taskId: String,
    val agent: String,
    val label: String? = null,
    val status: String = "running", // running, done, error, interrupted
    val model: String? = null,
    val thinking: String? = null,
    @Serializable(with = LenientLongSerializer::class)
    val startedAt: Long = 0,
    @Serializable(with = LenientLongSerializer::class)
    val endedAt: Long? = null,
    @Serializable(with = LenientLongSerializer::class)
    val durationMs: Long? = null,
    val turns: Int = 0,
    val toolCalls: Int = 0,
    val tokens: TokenUsage? = null,
    val cost: Double? = null,
    val error: String? = null,
    val result: String? = null,
    val tools: List<String> = emptyList(),
    val swarmRole: String? = null,
    val workflowPhase: String? = null,
)

@Serializable
data class HostGitDiff(
    val machineId: String,
    val cwd: String,
    val path: String? = null,
)

@Serializable
data class HostGitDiffFile(
    val path: String,
    val status: String,
    val additions: Int = 0,
    val deletions: Int = 0,
    val patch: String = "",
)

@Serializable
data class HostGitDiffResult(
    val branch: String? = null,
    val files: List<HostGitDiffFile> = emptyList(),
    val totalAdditions: Int = 0,
    val totalDeletions: Int = 0,
)

@Serializable
data class HostGitDiscard(
    val machineId: String,
    val cwd: String,
    val path: String,
)

@Serializable
data class HostGitDiscardResult(
    val ok: Boolean = true,
    val path: String,
)

@Serializable
data class HostFileExport(
    val machineId: String,
    val cwd: String,
    val path: String,
)

@Serializable
data class HostFileExportResult(
    val blobId: String,
    val name: String,
    val mime: String,
    @Serializable(with = LenientLongSerializer::class)
    val size: Long,
    val sha256: String,
)
