package dev.j3pf.rp.ui.chat

import dev.j3pf.rp.protocol.AgentModelInfo
import dev.j3pf.rp.protocol.GentleAgentDefinition
import dev.j3pf.rp.protocol.GentleProfileBinding
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GentleProfileRoutingTest {
    private val nonReasoningModel =
        AgentModelInfo(
            provider = "openai",
            id = "gpt-4o-mini",
            name = "GPT-4o mini",
            reasoning = false,
        )

    private val reasoningNoMapModel =
        AgentModelInfo(
            provider = "anthropic",
            id = "claude-sonnet-4-5",
            name = "Claude Sonnet 4.5",
            reasoning = true,
            thinkingLevelMap = null,
        )

    private val reasoningMappedModel =
        AgentModelInfo(
            provider = "openai",
            id = "o3-pro",
            name = "o3 Pro",
            reasoning = true,
            thinkingLevelMap =
                mapOf(
                    "low" to "low",
                    "medium" to "medium",
                    "high" to "high",
                    "max" to "max",
                ),
        )

    @Test
    fun supportedThinkingLevelsMatchesRoutingRules() {
        assertEquals(listOf("off"), supportedThinkingLevels(null))
        assertEquals(listOf("off"), supportedThinkingLevels(nonReasoningModel))
        assertEquals(
            listOf("off", "minimal", "low", "medium", "high"),
            supportedThinkingLevels(reasoningNoMapModel),
        )
        assertEquals(
            listOf("off", "minimal", "low", "medium", "high"),
            supportedThinkingLevels(reasoningNoMapModel.copy(thinkingLevelMap = emptyMap())),
        )
        assertEquals(
            listOf("low", "medium", "high", "max"),
            supportedThinkingLevels(reasoningMappedModel),
        )
    }

    @Test
    fun clampThinkingLevelPrefersNearestHigherThenNearestLower() {
        val supported = listOf("low", "high")
        // Already supported stays as-is
        assertEquals("low", clampThinkingLevel("low", supported))
        assertEquals("high", clampThinkingLevel("HIGH", supported))
        // Nearest higher wins over nearest lower: off(0) -> low(2), minimal(1) -> low(2), medium(3) -> high(4)
        assertEquals("low", clampThinkingLevel("off", supported))
        assertEquals("low", clampThinkingLevel("minimal", supported))
        assertEquals("high", clampThinkingLevel("medium", supported))
        // No higher exists -> falls back to nearest lower: xhigh(5) -> high(4), max(6) -> high(4)
        assertEquals("high", clampThinkingLevel("xhigh", supported))
        assertEquals("high", clampThinkingLevel("max", supported))
        // Non-reasoning model clamps everything to off
        assertEquals("off", clampThinkingLevel("high", listOf("off")))
        // Unknown level falls back to first supported
        assertEquals("low", clampThinkingLevel("bogus", supported))
        assertEquals("off", clampThinkingLevel("high", emptyList()))
    }

    @Test
    fun profileJobsMatchExactOrderAndOmitEmptyOther() {
        assertEquals(
            listOf(
                ProfileJob.ORCHESTRATOR,
                ProfileJob.EXPLORE,
                ProfileJob.BUILD,
                ProfileJob.VERIFY,
                ProfileJob.REVIEW,
                ProfileJob.JUDGES,
                ProfileJob.OTHER,
            ),
            ProfileJob.entries,
        )
        assertEquals(listOf("orchestrator"), ProfileJob.ORCHESTRATOR.agentNames)
        assertTrue(ProfileJob.ORCHESTRATOR.alwaysShown)
        assertTrue(ProfileJob.ORCHESTRATOR.effortRequiresOwnModel)
        assertEquals(listOf("gentle-ai-explore"), ProfileJob.EXPLORE.agentNames)
        assertEquals(listOf("gentle-ai-worker", "jd-fix-agent"), ProfileJob.BUILD.agentNames)
        assertEquals(listOf("gentle-ai-verify"), ProfileJob.VERIFY.agentNames)
        assertEquals(
            listOf(
                "review-risk",
                "review-reliability",
                "review-resilience",
                "review-readability",
                "review-refuter",
                "review-validator",
            ),
            ProfileJob.REVIEW.agentNames,
        )
        assertEquals(listOf("jd-judge-a", "jd-judge-b"), ProfileJob.JUDGES.agentNames)

        // Without custom agents, OTHER is omitted
        val baseGroups = buildProfileJobGroups(ParsedProfileConfig())
        assertEquals(6, baseGroups.size)
        assertFalse(baseGroups.any { it.job == ProfileJob.OTHER })

        // With custom agent definitions / config entries, OTHER appears last
        val withCustom =
            buildProfileJobGroups(
                config = ParsedProfileConfig(agents = mapOf("custom-docs" to AgentRoute(model = "openai/gpt-4o-mini"))),
                agentDefinitions = listOf(GentleAgentDefinition(name = "custom-bench")),
            )
        assertEquals(7, withCustom.size)
        assertEquals(ProfileJob.OTHER, withCustom.last().job)
        assertEquals(listOf("custom-bench", "custom-docs"), withCustom.last().agents)
    }

    @Test
    fun orchestratorEffortRequiresOwnModelAndClampingAppliesOnJobAndBulkUpdates() {
        val models = listOf(nonReasoningModel, reasoningNoMapModel, reasoningMappedModel)
        val initial = ParsedProfileConfig()

        // Orchestrator without own model clears/blocks thinking effort
        assertFalse(canEditThinkingForJob(ProfileJob.ORCHESTRATOR, null))
        val blocked =
            updateAgentRoute(
                config = initial,
                agentName = "orchestrator",
                models = models,
                thinkingOverride = "high",
            )
        assertNull(blocked.routeForAgent("orchestrator").thinking)

        // Setting own model enables effort and clamps it to supported levels
        val withOrchModel =
            updateAgentRoute(
                config = initial,
                agentName = "orchestrator",
                models = models,
                modelOverride = "anthropic/claude-sonnet-4-5",
                thinkingOverride = "max",
            )
        assertEquals("anthropic/claude-sonnet-4-5", withOrchModel.routeForAgent("orchestrator").model)
        assertEquals("high", withOrchModel.routeForAgent("orchestrator").thinking)

        // Switching to non-reasoning model auto-clamps thinking down to "off"
        val downgraded =
            updateAgentRoute(
                config = withOrchModel,
                agentName = "orchestrator",
                models = models,
                modelOverride = "openai/gpt-4o-mini",
            )
        assertEquals("off", downgraded.routeForAgent("orchestrator").thinking)

        // Bulk update ("Todos los agentes") updates all buckets and produces SharedRoute.Same
        val groups = buildProfileJobGroups(initial)
        val allUpdated =
            updateAllAgentsRoute(
                config = initial,
                groups = groups,
                models = models,
                modelOverride = "openai/o3-pro",
                thinkingOverride = "minimal",
                fastOverride = true,
            )
        val refreshedGroups = buildProfileJobGroups(allUpdated)
        val allShared = resolveAllAgentsSharedRoute(allUpdated, refreshedGroups)
        assertEquals(SharedRoute.Same("openai/o3-pro"), allShared.model)
        assertEquals(SharedRoute.Same("low"), allShared.thinking) // minimal clamped up to low
        assertEquals(SharedRoute.Same(true), allShared.fast)
    }

    @Test
    fun mixedRouteDetectionAndComputeProfileDiffReportExactChanges() {
        val current =
            ParsedProfileConfig(
                defaultRoute = AgentRoute(model = "anthropic/claude-sonnet-4-5", thinking = "medium"),
                agents =
                    mapOf(
                        "orchestrator" to AgentRoute(model = "anthropic/claude-sonnet-4-5", thinking = "medium"),
                        "gentle-ai-worker" to AgentRoute(model = "openai/o3-pro", thinking = "high"),
                        "jd-fix-agent" to AgentRoute(model = "anthropic/claude-sonnet-4-5", thinking = "low"),
                    ),
                orchestratorMode = "guided",
                controlledEngineering = false,
            )
        val groups = buildProfileJobGroups(current)
        val buildGroup = groups.first { it.job == ProfileJob.BUILD }
        val buildModel = buildGroup.sharedRoute.model
        assertTrue(buildModel is SharedRoute.Mixed)
        assertEquals(2, buildModel.distinctCount)

        val candidate =
            current.copy(
                agents =
                    current.agents + (
                        "jd-fix-agent" to AgentRoute(model = "openai/o3-pro", thinking = "high", fast = true)
                    ),
                controlledEngineering = true,
            )
        val diff = computeProfileDiff(current, candidate)
        assertFalse(diff.isEmpty)
        assertEquals(listOf(ProfileJob.BUILD), diff.jobDiffs.map { it.job })
        assertEquals(listOf("jd-fix-agent"), diff.jobDiffs.single().changedAgents)
        assertEquals(SharedRoute.Same("openai/o3-pro"), diff.jobDiffs.single().afterModel)
        assertNull(diff.orchestratorModeChange)
        assertEquals(false to true, diff.controlledEngineeringChange)
    }

    @Test
    fun libraryOrganizationPinsInUseFiltersMakersAndAutoGroupsPrefixes() {
        val profiles =
            buildMap {
                put("claude-fast", ParsedProfileConfig(defaultRoute = AgentRoute(model = "anthropic/claude-sonnet-4-5", thinking = "low")))
                put("claude-deep", ParsedProfileConfig(defaultRoute = AgentRoute(model = "anthropic/claude-opus-4-5", thinking = "high")))
                put("openai-work", ParsedProfileConfig(defaultRoute = AgentRoute(model = "openai/o3-pro", thinking = "medium")))
                // 9 work-* profiles (> 8 collapse threshold, total >= 10 grouping threshold)
                for (i in 1..9) {
                    put("work-p$i", ParsedProfileConfig(defaultRoute = AgentRoute(model = "google/gemini-2.5-flash", thinking = "off")))
                }
            }
        val binding = GentleProfileBinding(session = "claude-fast", default = "openai-work", repo = "claude-deep")

        val organized =
            organizeProfileLibrary(
                profileNames = profiles.keys.toList(),
                parsedProfiles = profiles,
                binding = binding,
                unsavedProfileNames = setOf("claude-deep"),
            )

        // InUse pinning order: Session -> Default -> Repo
        assertEquals(listOf("claude-fast", "openai-work", "claude-deep"), organized.inUse.map { it.name })
        assertEquals(listOf(ProfileInUseBadge.SESSION), organized.inUse[0].badges)
        assertEquals(listOf(ProfileInUseBadge.DEFAULT), organized.inUse[1].badges)
        assertEquals(listOf(ProfileInUseBadge.REPO), organized.inUse[2].badges)
        assertTrue(organized.inUse[2].hasUnsavedDraft)

        // Maker chips sorted by frequency descending: Gemini(9), Claude(2), OpenAI(1)
        assertEquals(listOf("Gemini", "Claude", "OpenAI"), organized.availableMakers.map { it.maker })

        // Prefix auto-grouping active (>= 10 total) and "work" group (> 8 items) starts collapsed
        assertTrue(organized.ungrouped.isEmpty())
        assertEquals(1, organized.prefixGroups.size)
        val workGroup = organized.prefixGroups.single()
        assertEquals("work", workGroup.prefix)
        assertEquals(9, workGroup.entries.size)
        assertTrue(workGroup.defaultCollapsed)

        // Searching expands matching groups and matches by thinking level / model ID
        val searched =
            organizeProfileLibrary(
                profileNames = profiles.keys.toList(),
                parsedProfiles = profiles,
                binding = binding,
                query = "gemini",
            )
        assertEquals(9, searched.totalMatching)
        assertFalse(searched.prefixGroups.single().defaultCollapsed)

        // Maker filter isolates only OpenAI profiles
        val openAiOnly =
            organizeProfileLibrary(
                profileNames = profiles.keys.toList(),
                parsedProfiles = profiles,
                binding = binding,
                selectedMaker = "OpenAI",
            )
        assertEquals(listOf("openai-work"), openAiOnly.inUse.map { it.name })
        assertEquals(1, openAiOnly.totalMatching)
    }

    @Test
    fun parkedUnsavedDraftsSurviveNavigationAndRebaseOptimisticallyOnStale() {
        val baseJson =
            buildJsonObject {
                put(
                    "default",
                    buildJsonObject {
                        put("model", JsonPrimitive("anthropic/claude-sonnet-4-5"))
                        put("thinking", JsonPrimitive("medium"))
                    },
                )
            }
        val base = parseProfileConfig(baseJson)
        val userEdited =
            base.copy(
                agents =
                    mapOf(
                        "gentle-ai-explore" to AgentRoute(model = "google/gemini-2.5-flash", thinking = "low"),
                    ),
            )

        var parked = ProfileDraftParking.park(emptyMap(), "fast-local", base, baseJson, userEdited)
        assertTrue("fast-local" in parked)
        assertTrue(parked["fast-local"]!!.isDirty)
        assertFalse(parked["fast-local"]!!.stale)

        // Mark stale when desktop returned status == "stale"
        parked = ProfileDraftParking.markStale(parked, "fast-local", "Changed on desktop")
        assertTrue(parked["fast-local"]!!.stale)
        assertEquals("Changed on desktop", parked["fast-local"]!!.staleMessage)

        // Desktop modified gentle-ai-verify while user modified gentle-ai-explore
        val freshBaseJson =
            buildJsonObject {
                put(
                    "default",
                    buildJsonObject {
                        put("model", JsonPrimitive("anthropic/claude-sonnet-4-5"))
                        put("thinking", JsonPrimitive("medium"))
                    },
                )
                put(
                    "agents",
                    buildJsonObject {
                        put(
                            "gentle-ai-verify",
                            buildJsonObject {
                                put("model", JsonPrimitive("openai/o3-pro"))
                                put("thinking", JsonPrimitive("high"))
                            },
                        )
                    },
                )
            }
        val freshBase = parseProfileConfig(freshBaseJson)

        val rebased = ProfileDraftParking.rebaseOnReload(parked, "fast-local", freshBase, freshBaseJson)
        val entry = rebased["fast-local"]
        assertNotNull(entry)
        assertFalse(entry.stale)
        assertEquals(freshBase, entry.base)
        // User's edit preserved AND desktop's edit adopted
        assertEquals("google/gemini-2.5-flash", entry.draft.routeForAgent("gentle-ai-explore").model)
        assertEquals("openai/o3-pro", entry.draft.routeForAgent("gentle-ai-verify").model)

        // Round-trip serialization to GentleProfileDraft
        val wireDraft = entry.draft.toGentleProfileDraft()
        assertTrue("agents" in wireDraft.config)

        // Discard clears parked entry
        assertTrue(ProfileDraftParking.discard(rebased, "fast-local").isEmpty())
    }
}
