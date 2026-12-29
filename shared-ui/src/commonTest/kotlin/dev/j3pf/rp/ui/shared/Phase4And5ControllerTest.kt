package dev.j3pf.rp.ui.shared

import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.ports.BiometricAuthResult
import dev.j3pf.rp.data.ports.BiometricAuthorizer
import dev.j3pf.rp.data.secure.EncryptedKeyValueSecretStore
import dev.j3pf.rp.data.secure.InMemorySecretKeyValueBacking
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.protocol.AgentControlRequest
import dev.j3pf.rp.protocol.AgentControlResult
import dev.j3pf.rp.protocol.AgentHistory
import dev.j3pf.rp.protocol.AgentModelInfo
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.AgentsUpdate
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.GentleProfileBinding
import dev.j3pf.rp.protocol.GentleProfileEditorState
import dev.j3pf.rp.protocol.GentleProfileNote
import dev.j3pf.rp.protocol.GentleProfileSaveResult
import dev.j3pf.rp.protocol.HostGentleSessionDetails
import dev.j3pf.rp.protocol.HostGentleSessionsCapabilities
import dev.j3pf.rp.protocol.HostGentleSessionsRequest
import dev.j3pf.rp.protocol.HostGentleSessionsResult
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.ui.chat.AgentRoute
import dev.j3pf.rp.ui.chat.ParsedProfileConfig
import dev.j3pf.rp.ui.chat.toGentleProfileDraft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Phase4And5ControllerTest {
    private fun onlineGentleAgent() =
        AgentSummary(
            agentId = "m1:sess-1",
            machineId = "m1",
            machineName = "Devbox",
            status = AgentStatus.IDLE,
            online = true,
            launcher = "gentle-shell-desktop",
            gentleMode = "normal",
            redacted = false,
        )

    private fun createController(
        scope: CoroutineScope,
        biometricResult: BiometricAuthResult = BiometricAuthResult.OK,
        onBiometricCall: () -> Unit = {},
        onFrame: (Envelope, (Envelope) -> Unit) -> Unit = { _, _ -> },
    ): SharedAppController {
        val secrets = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking())
        secrets.save(
            Session(
                relayId = "r1",
                relayUrl = "https://relay.example.com",
                relayName = "Test",
                deviceId = "d1",
                deviceToken = "tok-1",
                pushKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
            ),
        )
        val conn = MutableStateFlow<ConnState>(ConnState.Connected)
        lateinit var controller: SharedAppController
        controller =
            SharedAppController(
                scope = scope,
                secrets = secrets,
                biometricAuthorizer =
                    object : BiometricAuthorizer {
                        override suspend fun authenticate(reason: String): BiometricAuthResult {
                            onBiometricCall()
                            return biometricResult
                        }
                    },
                isSocketConnected = { true },
                sendSocketText = { raw ->
                    val parsed = Envelope.parseOrNull(raw)
                    if (parsed != null) {
                        onFrame(parsed) { reply ->
                            controller.wsClient.onText(reply.encode())
                        }
                    }
                    true
                },
                connState = conn,
            )
        return controller
    }

    @Test
    fun gentleSessionsActionsWireUndoDetailsHoldCloseAsleepAndRestartIfIdle() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val seenRequests = mutableListOf<HostGentleSessionsRequest>()
            val controller =
                createController(
                    scope = scope,
                    onFrame = { env, respond ->
                        if (env.t == MsgType.HOST_GENTLE_SESSIONS && env.id != null) {
                            val req = env.body<HostGentleSessionsRequest>()
                            seenRequests += req
                            val body =
                                when (req.action) {
                                    "undo" ->
                                        HostGentleSessionsResult(
                                            available = true,
                                            ok = true,
                                            action = "undo",
                                            sessionId = req.sessionId,
                                        )
                                    "details" ->
                                        HostGentleSessionsResult(
                                            available = true,
                                            ok = true,
                                            action = "details",
                                            sessionId = req.sessionId,
                                            details = HostGentleSessionDetails(asked = "Fix CI", said = "All green"),
                                        )
                                    "hold" ->
                                        HostGentleSessionsResult(
                                            available = true,
                                            ok = true,
                                            action = "hold",
                                            sessionId = req.sessionId,
                                        )
                                    "get_close_asleep" ->
                                        HostGentleSessionsResult(
                                            available = true,
                                            ok = true,
                                            action = "get_close_asleep",
                                            closeAsleepSeconds = 7200,
                                            capabilities = HostGentleSessionsCapabilities(closeAsleep = true, holdsAsleep = true),
                                        )
                                    "set_close_asleep" ->
                                        HostGentleSessionsResult(
                                            available = true,
                                            ok = true,
                                            action = "set_close_asleep",
                                            closeAsleepSeconds = req.seconds,
                                        )
                                    "restart_if_idle" ->
                                        HostGentleSessionsResult(
                                            available = true,
                                            ok = true,
                                            action = "restart_if_idle",
                                            sessionId = req.sessionId,
                                        )
                                    else -> HostGentleSessionsResult(available = true, ok = false, action = req.action)
                                }
                            respond(Envelope.of(MsgType.HOST_GENTLE_SESSIONS_RESULT, body, re = env.id))
                        }
                    },
                )

            val undoRes = controller.undoGentleSession("m1", "s-closed").getOrThrow()
            assertTrue(undoRes.ok)
            assertEquals("s-closed", undoRes.sessionId)

            val holdRes = controller.holdGentleSession("m1", "s-hib").getOrThrow()
            assertTrue(holdRes.ok)

            val detailsRes = controller.getGentleSessionDetails("m1", "s-hib", subagentId = "sub-1").getOrThrow()
            assertEquals("Fix CI", detailsRes.details?.asked)
            assertEquals("All green", detailsRes.details?.said)

            val getCloseRes = controller.getGentleCloseAsleep("m1").getOrThrow()
            assertEquals(7200, getCloseRes.closeAsleepSeconds)

            val setCloseRes = controller.setGentleCloseAsleep("m1", 21600).getOrThrow()
            assertEquals(21600, setCloseRes.closeAsleepSeconds)

            val restartRes = controller.restartGentleSessionIfIdle("m1", "s-idle").getOrThrow()
            assertTrue(restartRes.ok)

            assertEquals(
                listOf("undo", "hold", "details", "get_close_asleep", "set_close_asleep", "restart_if_idle"),
                seenRequests.map { it.action },
            )
            assertEquals("sub-1", seenRequests[2].subagentId)
            assertEquals(21600, seenRequests[4].seconds)
        }

    @Test
    fun profileEditorLoadsWithoutBiometricWhileSaveProfileAndDefaultApplyEnforceBiometricGate() =
        runBlocking {
            assertNull(gentleControlBiometricPrompt("get_profile_editor"))
            assertNull(gentleControlBiometricPrompt("apply_profile", profileMode = "session"))
            assertNotNull(gentleControlBiometricPrompt("apply_profile", profileMode = "default"))
            assertNotNull(gentleControlBiometricPrompt("save_profile"))

            val scope = CoroutineScope(Dispatchers.Unconfined)
            val agent = onlineGentleAgent()

            for (deniedResult in listOf(BiometricAuthResult.FAILED, BiometricAuthResult.UNAVAILABLE)) {
                var authCalls = 0
                val sentControlActions = mutableListOf<String>()
                val controller =
                    createController(
                        scope = scope,
                        biometricResult = deniedResult,
                        onBiometricCall = { authCalls += 1 },
                        onFrame = { env, _ ->
                            if (env.t == MsgType.AGENT_CONTROL) {
                                sentControlActions += env.body<AgentControlRequest>().action
                            }
                        },
                    )
                val draft =
                    ParsedProfileConfig(
                        defaultRoute = AgentRoute(model = "openai/o3-pro", thinking = "high"),
                    ).toGentleProfileDraft()
                val saveRes = controller.saveGentleProfile(agent, "fast-local", draft)
                val defaultApplyRes = controller.applyGentleProfile(agent, "fast-local", profileMode = "default")

                assertTrue(saveRes.isFailure)
                assertTrue(defaultApplyRes.isFailure)
                assertEquals(2, authCalls)
                assertTrue(sentControlActions.isEmpty(), "Expected zero frames on $deniedResult, got $sentControlActions")
            }
        }

    @Test
    fun getProfileEditorAndSaveProfileHandleStaleRebaseAndSavedDraftClearing() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val agent = onlineGentleAgent()
            var nextSaveStatus = "stale"
            val sentRequests = mutableListOf<AgentControlRequest>()

            val controller =
                createController(
                    scope = scope,
                    biometricResult = BiometricAuthResult.OK,
                    onFrame = { env, respond ->
                        if (env.t == MsgType.AGENT_CONTROL && env.id != null) {
                            val req = env.body<AgentControlRequest>()
                            sentRequests += req
                            val resBody =
                                when (req.action) {
                                    "get_profile_editor" ->
                                        AgentControlResult(
                                            reqId = env.id!!,
                                            agentId = req.agentId,
                                            ok = true,
                                            action = "get_profile_editor",
                                            profileEditor =
                                                GentleProfileEditorState(
                                                    canEdit = true,
                                                    profiles =
                                                        buildJsonObject {
                                                            put(
                                                                "fast-local",
                                                                buildJsonObject {
                                                                    put(
                                                                        "default",
                                                                        buildJsonObject {
                                                                            put("model", JsonPrimitive("anthropic/claude-sonnet-4-5"))
                                                                            put("thinking", JsonPrimitive("medium"))
                                                                        },
                                                                    )
                                                                },
                                                            )
                                                        },
                                                    active = "fast-local",
                                                    binding = GentleProfileBinding(session = "fast-local", default = "default"),
                                                    models =
                                                        listOf(
                                                            AgentModelInfo(
                                                                provider = "anthropic",
                                                                id = "claude-sonnet-4-5",
                                                                reasoning = true,
                                                            ),
                                                        ),
                                                    revision = "rev-1",
                                                ),
                                        )
                                    "save_profile" ->
                                        AgentControlResult(
                                            reqId = env.id!!,
                                            agentId = req.agentId,
                                            ok = nextSaveStatus == "saved",
                                            action = "save_profile",
                                            profileSave =
                                                GentleProfileSaveResult(
                                                    profile = req.profile,
                                                    status = nextSaveStatus,
                                                    notes =
                                                        listOf(
                                                            GentleProfileNote(
                                                                level = if (nextSaveStatus == "saved") "info" else "warning",
                                                                text = if (nextSaveStatus == "saved") "Saved" else "Changed on disk",
                                                            ),
                                                        ),
                                                ),
                                        )
                                    else -> AgentControlResult(reqId = env.id!!, ok = false, action = req.action)
                                }
                            respond(Envelope.of(MsgType.AGENT_CONTROL_RESULT, resBody, re = env.id))
                        }
                    },
                )

            // Fetch profile editor state
            val editorRes = controller.getGentleProfileEditor(agent).getOrThrow()
            assertTrue(editorRes.profileEditor?.canEdit == true)
            assertEquals("rev-1", editorRes.profileEditor?.revision)

            // Park an unsaved draft scoped to the agent's machine
            val baseJson = editorRes.profileEditor!!.profiles["fast-local"] as JsonObject
            val base = ParsedProfileConfig(defaultRoute = AgentRoute(model = "anthropic/claude-sonnet-4-5", thinking = "medium"))
            val edited = base.copy(defaultRoute = AgentRoute(model = "anthropic/claude-sonnet-4-5", thinking = "high"))
            controller.parkProfileDraft("fast-local", base, baseJson, edited, machineId = agent.machineId)
            assertTrue("fast-local" in controller.parkedProfileDraftsForMachine(agent.machineId))
            assertTrue(controller.parkedProfileDraftsForMachine("other-machine").isEmpty())

            // First save returns "stale" -> parked draft is preserved and marked stale
            val staleSave = controller.saveGentleProfile(agent, "fast-local", edited.toGentleProfileDraft(), baseJson).getOrThrow()
            assertEquals("stale", staleSave.profileSave?.status)
            assertTrue(controller.parkedProfileDraftsForMachine(agent.machineId)["fast-local"]?.stale == true)
            assertEquals("Changed on disk", controller.parkedProfileDraftsForMachine(agent.machineId)["fast-local"]?.staleMessage)

            // Rebase clears stale flag while keeping user's edited route
            controller.rebaseProfileDraft("fast-local", base, baseJson, machineId = agent.machineId)
            assertFalse(controller.parkedProfileDraftsForMachine(agent.machineId)["fast-local"]?.stale == true)

            // Second save succeeds -> parked draft is cleared
            nextSaveStatus = "saved"
            val okSave = controller.saveGentleProfile(agent, "fast-local", edited.toGentleProfileDraft(), baseJson).getOrThrow()
            assertEquals("saved", okSave.profileSave?.status)
            assertFalse("fast-local" in controller.parkedProfileDraftsForMachine(agent.machineId))
            assertEquals(listOf("get_profile_editor", "save_profile", "save_profile"), sentRequests.map { it.action })
        }

    @Test
    fun switchGentleSessionDoesNotStickWhenHistoryArrivesBeforeRpcReturns() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val agent = onlineGentleAgent()
            lateinit var controller: SharedAppController
            controller =
                createController(
                    scope = scope,
                    onFrame = { env, respond ->
                        if (env.t == MsgType.AGENT_CONTROL && env.id != null) {
                            val req = env.body<AgentControlRequest>()
                            // Simulate server delivering AGENT_HISTORY BEFORE the AGENT_CONTROL_RESULT reply.
                            controller.wsClient.onText(
                                Envelope
                                    .of(
                                        MsgType.AGENT_HISTORY,
                                        AgentHistory(agentId = agent.agentId, epoch = "e-raced", entries = emptyList()),
                                    ).encode(),
                            )
                            respond(
                                Envelope.of(
                                    MsgType.AGENT_CONTROL_RESULT,
                                    AgentControlResult(reqId = env.id!!, ok = true, action = req.action),
                                    re = env.id,
                                ),
                            )
                        }
                    },
                )
            val chatSession = controller.chatSessions.open(agent.agentId)
            try {
                val res = controller.switchGentleSession(agent, "sess-raced").getOrThrow()
                assertTrue(res.ok)
                assertFalse(agent.agentId in controller.switchingSessionAgents.value)
            } finally {
                controller.chatSessions.release(chatSession.agentId)
            }
        }

    @Test
    fun logoutClearsParkedProfileDraftsAcrossSessions() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val controller = createController(scope = scope)
            val baseJson =
                buildJsonObject {
                    put("default", buildJsonObject { put("model", JsonPrimitive("anthropic/claude-sonnet-4-5")) })
                }
            val base = ParsedProfileConfig(defaultRoute = AgentRoute(model = "anthropic/claude-sonnet-4-5"))
            val edited = base.copy(defaultRoute = AgentRoute(model = "openai/o3-pro"))
            controller.parkProfileDraft("work", base, baseJson, edited)
            assertTrue("work" in controller.parkedProfileDrafts.value)

            controller.logout()
            assertTrue(controller.parkedProfileDrafts.value.isEmpty())
        }

    @Test
    fun switchGentleSessionTracksTransitionUntilHistoryOfflineTimeoutOrLogout() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val agent = onlineGentleAgent()
            var nextOk = false
            val controller =
                createController(
                    scope = scope,
                    onFrame = { env, respond ->
                        if (env.t == MsgType.AGENT_CONTROL && env.id != null) {
                            val req = env.body<AgentControlRequest>()
                            respond(
                                Envelope.of(
                                    MsgType.AGENT_CONTROL_RESULT,
                                    AgentControlResult(reqId = env.id!!, ok = nextOk, action = req.action),
                                    re = env.id,
                                ),
                            )
                        }
                    },
                )
            val chatSession = controller.chatSessions.open(agent.agentId)
            try {
                // Failed switch must not enter switching state.
                val failed = controller.switchGentleSession(agent, "sess-2").getOrThrow()
                assertFalse(failed.ok)
                assertFalse(agent.agentId in controller.switchingSessionAgents.value)

                // Successful switch marks switching, then AGENT_HISTORY clears it.
                nextOk = true
                val ok = controller.switchGentleSession(agent, "sess-2").getOrThrow()
                assertTrue(ok.ok)
                assertTrue(agent.agentId in controller.switchingSessionAgents.value)

                controller.wsClient.onText(
                    Envelope
                        .of(
                            MsgType.AGENT_HISTORY,
                            AgentHistory(agentId = agent.agentId, epoch = "e-switched", entries = emptyList()),
                        ).encode(),
                )
                assertFalse(agent.agentId in controller.switchingSessionAgents.value)

                // Agent going offline during switch clears switching immediately.
                controller.switchGentleSession(agent, "sess-3").getOrThrow()
                assertTrue(agent.agentId in controller.switchingSessionAgents.value)
                controller.wsClient.onText(
                    Envelope
                        .of(
                            MsgType.AGENTS_UPDATE,
                            AgentsUpdate(upsert = listOf(agent.copy(online = false))),
                        ).encode(),
                )
                assertFalse(agent.agentId in controller.switchingSessionAgents.value)

                // Safety timeout clears switching if no snapshot arrives.
                controller.sessionSwitchTimeoutMs = 40L
                controller.switchGentleSession(agent, "sess-4").getOrThrow()
                assertTrue(agent.agentId in controller.switchingSessionAgents.value)
                delay(120L)
                assertFalse(agent.agentId in controller.switchingSessionAgents.value)

                // Logout clears switching state as well.
                controller.sessionSwitchTimeoutMs = 10_000L
                controller.switchGentleSession(agent, "sess-5").getOrThrow()
                assertTrue(agent.agentId in controller.switchingSessionAgents.value)
                controller.logout()
                assertTrue(controller.switchingSessionAgents.value.isEmpty())
            } finally {
                controller.chatSessions.release(chatSession.agentId)
            }
        }
}
