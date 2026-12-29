package dev.j3pf.rp.ui.chat

import dev.j3pf.rp.protocol.AgentModelInfo
import dev.j3pf.rp.protocol.GentleAgentDefinition
import dev.j3pf.rp.protocol.GentleProfileBinding
import dev.j3pf.rp.protocol.GentleProfileDraft
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Canonical thinking/effort levels ordered from lowest to highest, matching Gentle Shell core. */
val THINKING_LEVELS: List<String> = listOf("off", "minimal", "low", "medium", "high", "xhigh", "max")

private val DEFAULT_REASONING_LEVELS: List<String> = THINKING_LEVELS.filter { it != "xhigh" && it != "max" }

/**
 * Computes supported thinking levels for [model], mirroring `crates/core/src/profiles/routing.rs`.
 *
 * - Non-reasoning or null models only support `["off"]`.
 * - Reasoning models with a non-empty `thinkingLevelMap` support the ordered `THINKING_LEVELS`
 *   whose map value is non-null/non-blank.
 * - Reasoning models without a map support `THINKING_LEVELS` excluding `xhigh` and `max`.
 */
fun supportedThinkingLevels(model: AgentModelInfo?): List<String> {
    if (model?.reasoning != true) return listOf("off")
    val map = model.thinkingLevelMap
    if (!map.isNullOrEmpty()) {
        val filtered = THINKING_LEVELS.filter { level -> !map[level].isNullOrBlank() }
        if (filtered.isNotEmpty()) return filtered
    }
    return DEFAULT_REASONING_LEVELS
}

/**
 * Clamps [level] into [supported], mirroring `crates/core/src/profiles/routing.rs`:
 * keeps [level] if supported, else picks the nearest higher level in [THINKING_LEVELS],
 * then nearest lower level, else `supported.firstOrNull() ?: "off"`.
 */
fun clampThinkingLevel(
    level: String,
    supported: List<String>,
): String {
    if (supported.isEmpty()) return "off"
    val normalized = level.trim().lowercase()
    if (normalized in supported) return normalized
    val idx = THINKING_LEVELS.indexOf(normalized)
    if (idx >= 0) {
        for (i in (idx + 1) until THINKING_LEVELS.size) {
            val candidate = THINKING_LEVELS[i]
            if (candidate in supported) return candidate
        }
        for (i in (idx - 1) downTo 0) {
            val candidate = THINKING_LEVELS[i]
            if (candidate in supported) return candidate
        }
    }
    return supported.firstOrNull() ?: "off"
}

/**
 * Seven ordered job buckets for the Gentle Shell Profiles v2 editor.
 */
enum class ProfileJob(
    val displayName: String,
    val agentNames: List<String>,
    val alwaysShown: Boolean = false,
    val effortRequiresOwnModel: Boolean = false,
) {
    ORCHESTRATOR(
        displayName = "Orquestador",
        agentNames = listOf("orchestrator"),
        alwaysShown = true,
        effortRequiresOwnModel = true,
    ),
    EXPLORE(
        displayName = "Explorar",
        agentNames = listOf("gentle-ai-explore"),
    ),
    BUILD(
        displayName = "Construir",
        agentNames = listOf("gentle-ai-worker", "jd-fix-agent"),
    ),
    VERIFY(
        displayName = "Verificar",
        agentNames = listOf("gentle-ai-verify"),
    ),
    REVIEW(
        displayName = "Revisión",
        agentNames =
            listOf(
                "review-risk",
                "review-reliability",
                "review-resilience",
                "review-readability",
                "review-refuter",
                "review-validator",
            ),
    ),
    JUDGES(
        displayName = "Jueces",
        agentNames = listOf("jd-judge-a", "jd-judge-b"),
    ),
    OTHER(
        displayName = "Otros",
        agentNames = emptyList(),
    ),
    ;

    companion object {
        const val ALL_AGENTS_LABEL = "Todos los agentes"
    }
}

private val STANDARD_JOBS: List<ProfileJob> = ProfileJob.entries.filter { it != ProfileJob.OTHER }
private val AGENT_TO_JOB: Map<String, ProfileJob> =
    buildMap {
        for (job in STANDARD_JOBS) {
            for (agent in job.agentNames) {
                put(agent, job)
            }
        }
    }

/** Resolves which [ProfileJob] owns [agentName]. Unknown agents map to [ProfileJob.OTHER]. */
fun profileJobForAgent(agentName: String): ProfileJob = AGENT_TO_JOB[agentName.trim()] ?: ProfileJob.OTHER

/** Route configuration for a single agent or default route inside a Gentle Shell profile. */
data class AgentRoute(
    val model: String? = null,
    val thinking: String? = null,
    val fast: Boolean = false,
) {
    val isEmpty: Boolean get() = model.isNullOrBlank() && thinking.isNullOrBlank() && !fast
}

/** Shared-value indicator across a group of agents (a single job or ALL_AGENTS). */
sealed interface SharedRoute<out T> {
    data class Same<T>(
        val value: T,
    ) : SharedRoute<T>

    data class Mixed<T>(
        val majority: T?,
        val distinctCount: Int,
    ) : SharedRoute<T>
}

data class SharedAgentRoute(
    val model: SharedRoute<String?>,
    val thinking: SharedRoute<String?>,
    val fast: SharedRoute<Boolean>,
)

data class ProfileJobGroup(
    val job: ProfileJob,
    val agents: List<String>,
    val sharedRoute: SharedAgentRoute,
)

/** Parsed editable representation of a Gentle Shell profile entry. */
data class ParsedProfileConfig(
    val defaultRoute: AgentRoute = AgentRoute(),
    val agents: Map<String, AgentRoute> = emptyMap(),
    val orchestratorMode: String? = null,
    val controlledEngineering: Boolean? = null,
    val preservedExtras: Map<String, JsonElement> = emptyMap(),
) {
    fun routeForAgent(agentName: String): AgentRoute =
        if (agentName == "orchestrator") {
            agents["orchestrator"] ?: defaultRoute
        } else {
            agents[agentName] ?: AgentRoute()
        }

    fun effectiveModelIdForAgent(agentName: String): String? = routeForAgent(agentName).model?.takeIf { it.isNotBlank() }

    fun allConfiguredModelIds(): Set<String> =
        buildSet {
            defaultRoute.model?.takeIf { it.isNotBlank() }?.let(::add)
            for (route in agents.values) {
                route.model?.takeIf { it.isNotBlank() }?.let(::add)
            }
        }

    fun allConfiguredThinkingLevels(): Set<String> =
        buildSet {
            defaultRoute.thinking?.takeIf { it.isNotBlank() }?.let(::add)
            for (route in agents.values) {
                route.thinking?.takeIf { it.isNotBlank() }?.let(::add)
            }
        }
}

private val RESERVED_PROFILE_KEYS =
    setOf("default", "agents", "subagents", "workflow", "orchestratorMode", "controlledEngineering")

private fun JsonObject.trimmedString(key: String): String? =
    this[key]
        ?.jsonPrimitive
        ?.contentOrNull
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

private fun parseRouteObject(obj: JsonObject): AgentRoute {
    val directModel = obj.trimmedString("model")
    val splitModel =
        if (directModel == null) {
            val provider = obj.trimmedString("provider")
            val modelId = obj.trimmedString("modelId")
            when {
                provider != null && modelId != null -> "$provider/$modelId"
                modelId != null -> modelId
                else -> null
            }
        } else {
            null
        }
    val thinking =
        (
            obj["thinking"]?.jsonPrimitive?.contentOrNull
                ?: obj["thinkingLevel"]?.jsonPrimitive?.contentOrNull
        )?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    val fast =
        obj["fast"]?.jsonPrimitive?.booleanOrNull == true ||
            obj["serviceTier"]?.jsonPrimitive?.contentOrNull?.equals("fast", ignoreCase = true) == true
    return AgentRoute(
        model = directModel ?: splitModel,
        thinking = thinking,
        fast = fast,
    )
}

private fun looksLikeRouteObject(element: JsonElement): Boolean {
    val obj = element as? JsonObject ?: return false
    return "model" in obj ||
        "thinking" in obj ||
        "thinkingLevel" in obj ||
        "fast" in obj ||
        "serviceTier" in obj ||
        ("provider" in obj && "modelId" in obj)
}

/** Parses a raw profile `JsonObject` (plus optional global/profile workflow element) into [ParsedProfileConfig]. */
fun parseProfileConfig(
    raw: JsonObject?,
    fallbackWorkflow: JsonElement? = null,
): ParsedProfileConfig {
    if (raw == null) return ParsedProfileConfig()
    val defaultRoute =
        (raw["default"] as? JsonObject)?.let(::parseRouteObject) ?: AgentRoute()
    val agents = linkedMapOf<String, AgentRoute>()
    (raw["agents"] as? JsonObject)?.forEach { (name, value) ->
        val obj = value as? JsonObject ?: return@forEach
        val key = name.trim()
        if (key.isNotEmpty()) agents[key] = parseRouteObject(obj)
    }
    (raw["subagents"] as? JsonObject)?.forEach { (name, value) ->
        val obj = value as? JsonObject ?: return@forEach
        val key = name.trim()
        if (key.isNotEmpty() && key !in agents) agents[key] = parseRouteObject(obj)
    }
    val preservedExtras = linkedMapOf<String, JsonElement>()
    for ((key, value) in raw) {
        if (key in RESERVED_PROFILE_KEYS) continue
        if (looksLikeRouteObject(value)) {
            if (key !in agents) agents[key] = parseRouteObject(value.jsonObject)
        } else {
            preservedExtras[key] = value
        }
    }
    val workflowObj = (raw["workflow"] as? JsonObject) ?: (fallbackWorkflow as? JsonObject)
    val orchestratorMode =
        (
            raw["orchestratorMode"]?.jsonPrimitive?.contentOrNull
                ?: workflowObj?.get("orchestratorMode")?.jsonPrimitive?.contentOrNull
        )?.trim()?.takeIf { it.isNotEmpty() }
    val controlledEngineering =
        raw["controlledEngineering"]?.jsonPrimitive?.booleanOrNull
            ?: workflowObj?.get("controlledEngineering")?.jsonPrimitive?.booleanOrNull
    return ParsedProfileConfig(
        defaultRoute = defaultRoute,
        agents = agents,
        orchestratorMode = orchestratorMode,
        controlledEngineering = controlledEngineering,
        preservedExtras = preservedExtras,
    )
}

private fun AgentRoute.toJsonObject(): JsonObject =
    buildJsonObject {
        model?.takeIf { it.isNotBlank() }?.let { put("model", JsonPrimitive(it)) }
        thinking?.takeIf { it.isNotBlank() }?.let { put("thinking", JsonPrimitive(it)) }
        if (fast) put("fast", JsonPrimitive(true))
    }

/** Serializes [ParsedProfileConfig] into a wire [GentleProfileDraft] payload for `save_profile`. */
fun ParsedProfileConfig.toGentleProfileDraft(): GentleProfileDraft {
    val effectiveDefault = agents["orchestrator"]?.takeUnless { it.isEmpty } ?: defaultRoute
    val configObj =
        buildJsonObject {
            for ((key, value) in preservedExtras) {
                put(key, value)
            }
            if (!effectiveDefault.isEmpty) {
                put("default", effectiveDefault.toJsonObject())
            }
            val nonEmptyAgents = agents.filterValues { !it.isEmpty }
            if (nonEmptyAgents.isNotEmpty()) {
                put(
                    "agents",
                    buildJsonObject {
                        for ((name, route) in nonEmptyAgents) {
                            put(name, route.toJsonObject())
                        }
                    },
                )
            }
        }
    return GentleProfileDraft(
        config = configObj,
        orchestratorMode = orchestratorMode,
        controlledEngineering = controlledEngineering,
    )
}

/** Finds an [AgentModelInfo] matching a `provider/id` or raw `id` model string. */
fun findModelInfo(
    modelSpec: String?,
    models: List<AgentModelInfo>,
): AgentModelInfo? {
    val clean = modelSpec?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val exactFull = models.firstOrNull { "${it.provider}/${it.id}".equals(clean, ignoreCase = true) }
    if (exactFull != null) return exactFull
    return models.firstOrNull { it.id.equals(clean, ignoreCase = true) }
}

/** Formats an [AgentModelInfo] as canonical `provider/id`. */
fun AgentModelInfo.canonicalId(): String = "$provider/$id"

/** Returns true if thinking/effort can be edited for [job] given [currentModel]. */
fun canEditThinkingForJob(
    job: ProfileJob,
    currentModel: String?,
): Boolean = !job.effortRequiresOwnModel || !currentModel.isNullOrBlank()

private fun <T> resolveSharedValue(
    values: List<T>,
    emptyValue: T,
): SharedRoute<T> {
    if (values.isEmpty()) {
        return SharedRoute.Same(emptyValue)
    }
    val counts = linkedMapOf<T, Int>()
    for (v in values) {
        counts[v] = (counts[v] ?: 0) + 1
    }
    if (counts.size == 1) {
        return SharedRoute.Same(counts.keys.first())
    }
    val majority = counts.entries.maxByOrNull { it.value }?.key
    return SharedRoute.Mixed(majority = majority, distinctCount = counts.size)
}

/** Computes shared model, thinking, and fast-tier summary across [routes]. */
fun resolveSharedRoute(routes: List<AgentRoute>): SharedAgentRoute {
    if (routes.isEmpty()) {
        return SharedAgentRoute(
            model = SharedRoute.Same(null),
            thinking = SharedRoute.Same(null),
            fast = SharedRoute.Same(false),
        )
    }
    return SharedAgentRoute(
        model = resolveSharedValue(routes.map { it.model?.takeIf { m -> m.isNotBlank() } }, emptyValue = null),
        thinking = resolveSharedValue(routes.map { it.thinking?.takeIf { t -> t.isNotBlank() } }, emptyValue = null),
        fast = resolveSharedValue(routes.map { it.fast }, emptyValue = false),
    )
}

/**
 * Builds the ordered list of [ProfileJobGroup] buckets for the editor.
 *
 * - `ORCHESTRATOR` is always present (`["orchestrator"]`).
 * - `EXPLORE` through `JUDGES` are shown in exact canonical order.
 * - `OTHER` collects any extra agent names from [agentDefinitions] or [config] and is omitted when empty.
 */
fun buildProfileJobGroups(
    config: ParsedProfileConfig,
    agentDefinitions: List<GentleAgentDefinition> = emptyList(),
): List<ProfileJobGroup> {
    val extraAgents = linkedSetOf<String>()
    for (def in agentDefinitions) {
        val name = def.name.trim()
        if (name.isNotEmpty() && name !in AGENT_TO_JOB) extraAgents.add(name)
    }
    for (name in config.agents.keys) {
        val trimmed = name.trim()
        if (trimmed.isNotEmpty() && trimmed !in AGENT_TO_JOB) extraAgents.add(trimmed)
    }

    val groups = mutableListOf<ProfileJobGroup>()
    for (job in STANDARD_JOBS) {
        val routes = job.agentNames.map { config.routeForAgent(it) }
        groups.add(
            ProfileJobGroup(
                job = job,
                agents = job.agentNames,
                sharedRoute = resolveSharedRoute(routes),
            ),
        )
    }
    if (extraAgents.isNotEmpty()) {
        val sortedOthers = extraAgents.sorted()
        groups.add(
            ProfileJobGroup(
                job = ProfileJob.OTHER,
                agents = sortedOthers,
                sharedRoute = resolveSharedRoute(sortedOthers.map { config.routeForAgent(it) }),
            ),
        )
    }
    return groups
}

/** Computes the aggregate [SharedAgentRoute] across all active agents in [groups] (for `"Todos los agentes"`). */
fun resolveAllAgentsSharedRoute(
    config: ParsedProfileConfig,
    groups: List<ProfileJobGroup>,
): SharedAgentRoute {
    val allAgents = groups.flatMap { it.agents }.distinct()
    return resolveSharedRoute(allAgents.map { config.routeForAgent(it) })
}

/**
 * Updates a single agent route inside [config], clamping thinking level to the model's supported
 * levels and enforcing `effortRequiresOwnModel` for Orchestrator.
 */
fun updateAgentRoute(
    config: ParsedProfileConfig,
    agentName: String,
    models: List<AgentModelInfo>,
    modelOverride: String? = UNCHANGED_STR,
    thinkingOverride: String? = UNCHANGED_STR,
    fastOverride: Boolean? = null,
): ParsedProfileConfig {
    val job = profileJobForAgent(agentName)
    val current = config.routeForAgent(agentName)
    val nextModel =
        if (modelOverride === UNCHANGED_STR) {
            current.model
        } else {
            modelOverride?.trim()?.takeIf { it.isNotEmpty() }
        }
    val rawThinking =
        if (thinkingOverride === UNCHANGED_STR) {
            current.thinking
        } else {
            thinkingOverride?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        }
    val nextThinking =
        if (!canEditThinkingForJob(job, nextModel)) {
            null
        } else if (rawThinking != null) {
            val modelInfo = findModelInfo(nextModel, models)
            if (modelInfo != null) {
                clampThinkingLevel(rawThinking, supportedThinkingLevels(modelInfo))
            } else {
                rawThinking
            }
        } else {
            null
        }
    val nextFast = fastOverride ?: current.fast
    val updated = AgentRoute(model = nextModel, thinking = nextThinking, fast = nextFast)
    val nextAgents = config.agents.toMutableMap()
    if (updated.isEmpty) {
        nextAgents.remove(agentName)
    } else {
        nextAgents[agentName] = updated
    }
    val nextDefault = if (agentName == "orchestrator") updated else config.defaultRoute
    return config.copy(defaultRoute = nextDefault, agents = nextAgents)
}

/** Sentinel used so callers can distinguish "leave field untouched" from "clear field to null". */
val UNCHANGED_STR: String = "\u0000__UNCHANGED__"

/** Updates every agent inside [jobGroup] with the given overrides (clamping thinking per model). */
fun updateJobRoute(
    config: ParsedProfileConfig,
    jobGroup: ProfileJobGroup,
    models: List<AgentModelInfo>,
    modelOverride: String? = UNCHANGED_STR,
    thinkingOverride: String? = UNCHANGED_STR,
    fastOverride: Boolean? = null,
): ParsedProfileConfig {
    var acc = config
    for (agent in jobGroup.agents) {
        acc =
            updateAgentRoute(
                config = acc,
                agentName = agent,
                models = models,
                modelOverride = modelOverride,
                thinkingOverride = thinkingOverride,
                fastOverride = fastOverride,
            )
    }
    return acc
}

/** Updates every agent across all [groups] (`"Todos los agentes"`). */
fun updateAllAgentsRoute(
    config: ParsedProfileConfig,
    groups: List<ProfileJobGroup>,
    models: List<AgentModelInfo>,
    modelOverride: String? = UNCHANGED_STR,
    thinkingOverride: String? = UNCHANGED_STR,
    fastOverride: Boolean? = null,
): ParsedProfileConfig {
    var acc = config
    for (group in groups) {
        acc =
            updateJobRoute(
                config = acc,
                jobGroup = group,
                models = models,
                modelOverride = modelOverride,
                thinkingOverride = thinkingOverride,
                fastOverride = fastOverride,
            )
    }
    return acc
}

/** Diff entry describing how a [ProfileJob] changes between two profile configurations. */
data class ProfileJobDiff(
    val job: ProfileJob,
    val beforeModel: SharedRoute<String?>,
    val afterModel: SharedRoute<String?>,
    val beforeThinking: SharedRoute<String?>,
    val afterThinking: SharedRoute<String?>,
    val beforeFast: SharedRoute<Boolean>,
    val afterFast: SharedRoute<Boolean>,
    val changedAgents: List<String>,
)

/** Full diff between [current] and [candidate] profile configurations. */
data class ProfileDiff(
    val jobDiffs: List<ProfileJobDiff> = emptyList(),
    val orchestratorModeChange: Pair<String?, String?>? = null,
    val controlledEngineeringChange: Pair<Boolean?, Boolean?>? = null,
) {
    val isEmpty: Boolean
        get() = jobDiffs.isEmpty() && orchestratorModeChange == null && controlledEngineeringChange == null
}

/** Computes which jobs and workflow settings change between [current] and [candidate]. */
fun computeProfileDiff(
    current: ParsedProfileConfig,
    candidate: ParsedProfileConfig,
    agentDefinitions: List<GentleAgentDefinition> = emptyList(),
): ProfileDiff {
    val combinedAgents =
        buildSet {
            addAll(current.agents.keys)
            addAll(candidate.agents.keys)
            for (def in agentDefinitions) {
                val n = def.name.trim()
                if (n.isNotEmpty()) add(n)
            }
        }
    val extraOther = combinedAgents.filter { it !in AGENT_TO_JOB }.sorted()

    val jobDiffs = mutableListOf<ProfileJobDiff>()
    for (job in ProfileJob.entries) {
        val agents = if (job == ProfileJob.OTHER) extraOther else job.agentNames
        if (agents.isEmpty()) continue
        val changed = agents.filter { a -> current.routeForAgent(a) != candidate.routeForAgent(a) }
        if (changed.isNotEmpty()) {
            val beforeShared = resolveSharedRoute(agents.map { current.routeForAgent(it) })
            val afterShared = resolveSharedRoute(agents.map { candidate.routeForAgent(it) })
            jobDiffs.add(
                ProfileJobDiff(
                    job = job,
                    beforeModel = beforeShared.model,
                    afterModel = afterShared.model,
                    beforeThinking = beforeShared.thinking,
                    afterThinking = afterShared.thinking,
                    beforeFast = beforeShared.fast,
                    afterFast = afterShared.fast,
                    changedAgents = changed,
                ),
            )
        }
    }

    val orchChange =
        if (current.orchestratorMode != candidate.orchestratorMode) {
            current.orchestratorMode to candidate.orchestratorMode
        } else {
            null
        }
    val ceChange =
        if (current.controlledEngineering != candidate.controlledEngineering) {
            current.controlledEngineering to candidate.controlledEngineering
        } else {
            null
        }
    return ProfileDiff(
        jobDiffs = jobDiffs,
        orchestratorModeChange = orchChange,
        controlledEngineeringChange = ceChange,
    )
}

// ───────────────────────── Library Organization ─────────────────────────

/** Infers human-readable model maker name from a `provider/modelId` spec. */
fun inferModelMaker(modelSpec: String): String {
    val trimmed = modelSpec.trim()
    if (trimmed.isEmpty()) return "Otro"
    val lower = trimmed.lowercase()
    val provider = lower.substringBefore('/', "")
    val id = lower.substringAfter('/', lower)
    return when {
        provider.contains("anthropic") || id.contains("claude") -> "Claude"
        provider.contains("openai") ||
            id.startsWith("gpt") ||
            id.startsWith("o1") ||
            id.startsWith("o3") ||
            id.startsWith("o4") ||
            id.contains("codex") -> "OpenAI"
        provider.contains("google") || id.contains("gemini") -> "Gemini"
        provider.contains("deepseek") || id.contains("deepseek") -> "DeepSeek"
        provider.contains("xai") || provider.contains("x-ai") || id.contains("grok") -> "xAI"
        provider.contains("mistral") || id.contains("mistral") || id.contains("devstral") -> "Mistral"
        provider.contains("meta") || id.contains("llama") -> "Meta"
        provider.contains("qwen") || id.contains("qwen") -> "Qwen"
        provider.isNotEmpty() -> provider.replaceFirstChar { it.uppercaseChar() }
        else -> "Otro"
    }
}

enum class ProfileInUseBadge(
    val label: String,
) {
    SESSION("Sesión"),
    DEFAULT("Por defecto"),
    REPO("Repo"),
}

data class ProfileLibraryEntry(
    val name: String,
    val config: ParsedProfileConfig,
    val badges: List<ProfileInUseBadge>,
    val makers: Set<String>,
    val hasUnsavedDraft: Boolean,
) {
    val isInUse: Boolean get() = badges.isNotEmpty()
}

data class MakerChipCount(
    val maker: String,
    val count: Int,
)

data class ProfilePrefixGroup(
    val prefix: String,
    val entries: List<ProfileLibraryEntry>,
    val defaultCollapsed: Boolean,
)

data class OrganizedProfileLibrary(
    val inUse: List<ProfileLibraryEntry>,
    val ungrouped: List<ProfileLibraryEntry>,
    val prefixGroups: List<ProfilePrefixGroup>,
    val availableMakers: List<MakerChipCount>,
    val totalMatching: Int,
)

private val PREFIX_SPLIT_REGEX = Regex("[-_./\\s]+")
const val PROFILE_PREFIX_GROUPING_THRESHOLD = 10
const val PROFILE_GROUP_COLLAPSE_THRESHOLD = 8

internal fun profilePrefixKey(name: String): String {
    val token =
        name
            .trim()
            .split(PREFIX_SPLIT_REGEX)
            .firstOrNull { it.isNotEmpty() }
            ?: name.trim()
    return token.lowercase()
}

/**
 * Organizes profiles for the Profiles v2 library and Quick-Switch sheet:
 * - Pins `InUse` profiles (`Session`, `Default`, `Repo` from [binding] / [active]).
 * - Computes maker filter chips sorted by frequency descending, then name ascending.
 * - Filters by [query] (matching profile name, model IDs, thinking levels, and makers) and [selectedMaker].
 * - Auto-groups remaining profiles by prefix when total profiles `>= 10`; groups with `> 8` items
 *   start collapsed unless [query] is non-blank.
 */
fun organizeProfileLibrary(
    profileNames: List<String>,
    parsedProfiles: Map<String, ParsedProfileConfig> = emptyMap(),
    binding: GentleProfileBinding? = null,
    active: String? = null,
    unsavedProfileNames: Set<String> = emptySet(),
    query: String = "",
    selectedMaker: String? = null,
): OrganizedProfileLibrary {
    val allNames = (profileNames + parsedProfiles.keys).distinct().sortedBy { it.lowercase() }
    val sessionProfile = binding?.session?.takeIf { it.isNotBlank() } ?: active?.takeIf { it.isNotBlank() }
    val defaultProfile = binding?.default?.takeIf { it.isNotBlank() }
    val repoProfile = binding?.repo?.takeIf { it.isNotBlank() }

    val allEntries =
        allNames.map { name ->
            val cfg = parsedProfiles[name] ?: ParsedProfileConfig()
            val badges =
                buildList {
                    if (sessionProfile == name) add(ProfileInUseBadge.SESSION)
                    if (defaultProfile == name) add(ProfileInUseBadge.DEFAULT)
                    if (repoProfile == name) add(ProfileInUseBadge.REPO)
                }
            val makers = cfg.allConfiguredModelIds().mapTo(linkedSetOf(), ::inferModelMaker)
            ProfileLibraryEntry(
                name = name,
                config = cfg,
                badges = badges,
                makers = makers,
                hasUnsavedDraft = name in unsavedProfileNames,
            )
        }

    val makerCounts = linkedMapOf<String, Int>()
    for (entry in allEntries) {
        for (maker in entry.makers) {
            makerCounts[maker] = (makerCounts[maker] ?: 0) + 1
        }
    }
    val availableMakers =
        makerCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
            .map { MakerChipCount(it.key, it.value) }

    val cleanQuery = query.trim().lowercase()
    val filtered =
        allEntries.filter { entry ->
            val makerOk = selectedMaker.isNullOrBlank() || entry.makers.any { it.equals(selectedMaker, ignoreCase = true) }
            if (!makerOk) return@filter false
            if (cleanQuery.isEmpty()) return@filter true
            entry.name.lowercase().contains(cleanQuery) ||
                entry.config.allConfiguredModelIds().any { it.lowercase().contains(cleanQuery) } ||
                entry.config.allConfiguredThinkingLevels().any { it.lowercase().contains(cleanQuery) } ||
                entry.makers.any { it.lowercase().contains(cleanQuery) }
        }

    val inUse =
        filtered
            .filter { it.isInUse }
            .sortedWith(
                compareBy<ProfileLibraryEntry> { entry ->
                    when {
                        ProfileInUseBadge.SESSION in entry.badges -> 0
                        ProfileInUseBadge.DEFAULT in entry.badges -> 1
                        else -> 2
                    }
                }.thenBy { it.name.lowercase() },
            )
    val others = filtered.filterNot { it.isInUse }

    val shouldGroupByPrefix = allEntries.size >= PROFILE_PREFIX_GROUPING_THRESHOLD && others.isNotEmpty()
    val prefixGroups =
        if (shouldGroupByPrefix) {
            val grouped = others.groupBy { profilePrefixKey(it.name) }
            grouped.entries
                .sortedBy { it.key }
                .map { (prefix, list) ->
                    ProfilePrefixGroup(
                        prefix = prefix,
                        entries = list,
                        defaultCollapsed = cleanQuery.isEmpty() && list.size > PROFILE_GROUP_COLLAPSE_THRESHOLD,
                    )
                }
        } else {
            emptyList()
        }

    return OrganizedProfileLibrary(
        inUse = inUse,
        ungrouped = if (shouldGroupByPrefix) emptyList() else others,
        prefixGroups = prefixGroups,
        availableMakers = availableMakers,
        totalMatching = filtered.size,
    )
}

// ───────────────────────── Parked Unsaved Drafts & Optimistic Rebase ─────────────────────────

/** In-memory parked unsaved draft for a single profile, surviving sheet switches & navigation. */
data class ParkedProfileDraft(
    val profileName: String,
    val base: ParsedProfileConfig,
    val baseJson: JsonObject,
    val draft: ParsedProfileConfig,
    val stale: Boolean = false,
    val staleMessage: String? = null,
) {
    val isDirty: Boolean get() = draft != base
}

/**
 * Pure state-transition helpers for parking unsaved profile edits across navigation and rebasing
 * cleanly when `save_profile` returns `status == "stale"`.
 */
object ProfileDraftParking {
    fun park(
        current: Map<String, ParkedProfileDraft>,
        profileName: String,
        base: ParsedProfileConfig,
        baseJson: JsonObject,
        draft: ParsedProfileConfig,
    ): Map<String, ParkedProfileDraft> {
        if (draft == base) return current - profileName
        val existing = current[profileName]
        val keepStale = existing != null && existing.base == base && existing.stale
        return current + (
            profileName to
                ParkedProfileDraft(
                    profileName = profileName,
                    base = base,
                    baseJson = baseJson,
                    draft = draft,
                    stale = keepStale,
                    staleMessage = if (keepStale) existing.staleMessage else null,
                )
        )
    }

    fun markStale(
        current: Map<String, ParkedProfileDraft>,
        profileName: String,
        message: String? = null,
    ): Map<String, ParkedProfileDraft> {
        val existing = current[profileName] ?: return current
        return current + (
            profileName to
                existing.copy(
                    stale = true,
                    staleMessage = message?.takeIf { it.isNotBlank() },
                )
        )
    }

    /**
     * Performs a 3-way optimistic rebase of a parked draft onto a freshly reloaded [freshBase]:
     * - Agents modified by the user (where `draft.route != oldBase.route`) keep the user's edited route.
     * - Agents untouched by the user adopt [freshBase]'s latest route.
     * - Workflow fields modified by the user keep the user's edits; untouched fields adopt [freshBase].
     */
    fun rebaseOnReload(
        current: Map<String, ParkedProfileDraft>,
        profileName: String,
        freshBase: ParsedProfileConfig,
        freshBaseJson: JsonObject,
    ): Map<String, ParkedProfileDraft> {
        val existing = current[profileName] ?: return current
        val oldBase = existing.base
        val oldDraft = existing.draft

        val rebasedAgents = freshBase.agents.toMutableMap()
        val allTouchedKeys = (oldBase.agents.keys + oldDraft.agents.keys).distinct()
        for (agent in allTouchedKeys) {
            if (oldDraft.routeForAgent(agent) != oldBase.routeForAgent(agent)) {
                val edited = oldDraft.routeForAgent(agent)
                if (edited.isEmpty) rebasedAgents.remove(agent) else rebasedAgents[agent] = edited
            }
        }
        val rebasedDefault =
            if (oldDraft.defaultRoute != oldBase.defaultRoute) {
                oldDraft.defaultRoute
            } else {
                freshBase.defaultRoute
            }
        val rebasedOrchMode =
            if (oldDraft.orchestratorMode != oldBase.orchestratorMode) {
                oldDraft.orchestratorMode
            } else {
                freshBase.orchestratorMode
            }
        val rebasedControlledEng =
            if (oldDraft.controlledEngineering != oldBase.controlledEngineering) {
                oldDraft.controlledEngineering
            } else {
                freshBase.controlledEngineering
            }
        val rebasedDraft =
            freshBase.copy(
                defaultRoute = rebasedDefault,
                agents = rebasedAgents,
                orchestratorMode = rebasedOrchMode,
                controlledEngineering = rebasedControlledEng,
            )
        return if (rebasedDraft == freshBase) {
            current - profileName
        } else {
            current + (
                profileName to
                    ParkedProfileDraft(
                        profileName = profileName,
                        base = freshBase,
                        baseJson = freshBaseJson,
                        draft = rebasedDraft,
                        stale = false,
                        staleMessage = null,
                    )
            )
        }
    }

    fun discard(
        current: Map<String, ParkedProfileDraft>,
        profileName: String,
    ): Map<String, ParkedProfileDraft> = current - profileName
}
