package dev.j3pf.rp.ui.chat

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.j3pf.rp.protocol.AgentControlRequest
import dev.j3pf.rp.protocol.AgentControlResult
import dev.j3pf.rp.protocol.AgentModelInfo
import dev.j3pf.rp.protocol.GentlePermissionsState
import dev.j3pf.rp.protocol.GentleProfileBinding
import dev.j3pf.rp.protocol.GentleProfileEditorState
import dev.j3pf.rp.protocol.GentleProfileNote
import dev.j3pf.rp.protocol.GentleProfileSaveResult
import dev.j3pf.rp.protocol.GentleProfilesState
import dev.j3pf.rp.protocol.HostGentleBotsResult
import dev.j3pf.rp.protocol.HostGentleSessionDetails
import dev.j3pf.rp.protocol.HostGentleSessionItem
import dev.j3pf.rp.protocol.HostGentleSessionSubagent
import dev.j3pf.rp.protocol.HostGentleSessionSubagents
import dev.j3pf.rp.protocol.HostGentleSessionTodo
import dev.j3pf.rp.protocol.HostGentleSessionsCapabilities
import dev.j3pf.rp.protocol.HostGentleSessionsRequest
import dev.j3pf.rp.protocol.HostGentleSessionsResult
import dev.j3pf.rp.protocol.MachineSummary
import dev.j3pf.rp.ui.agents.GentleServerSheet
import dev.j3pf.rp.ui.components.LocalFreshInteractionArmingMs
import dev.j3pf.rp.ui.theme.RpTheme
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class Phase4And5UiTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun `GentleServerSheet renders undo banner, close_asleep chips, wake-free preview with hold, and restart_if_idle`() {
        val requests = mutableListOf<HostGentleSessionsRequest>()
        var closedStillPresent = true
        val caps =
            HostGentleSessionsCapabilities(
                closeUndo = true,
                closeAsleep = true,
                holdsAsleep = true,
                restartIfIdle = true,
            )

        rule.setContent {
            RpTheme {
                GentleServerSheet(
                    machines = listOf(MachineSummary("m1", "Workstation", online = true, hostOnline = true)),
                    onGentleSessions = { req ->
                        requests += req
                        when (req.action) {
                            "list" ->
                                Result.success(
                                    HostGentleSessionsResult(
                                        available = true,
                                        ok = true,
                                        action = "list",
                                        capabilities = caps,
                                        sessions =
                                            buildList {
                                                if (closedStillPresent) {
                                                    add(
                                                        HostGentleSessionItem(
                                                            id = "sess-closed",
                                                            title = "Closed API Refactor",
                                                            closed = true,
                                                        ),
                                                    )
                                                }
                                                add(
                                                    HostGentleSessionItem(
                                                        id = "sess-hib",
                                                        title = "Sleeping Migration",
                                                        cwd = "/repo/payments",
                                                        hibernated = true,
                                                        failed = "Last build failed",
                                                        todo = HostGentleSessionTodo(done = 2, doing = 1, total = 4),
                                                        subagents =
                                                            HostGentleSessionSubagents(
                                                                shown =
                                                                    listOf(
                                                                        HostGentleSessionSubagent(
                                                                            id = "sub-1",
                                                                            name = "explorer",
                                                                            agent = "gentle-ai-explore",
                                                                            state = "done",
                                                                        ),
                                                                    ),
                                                            ),
                                                    ),
                                                )
                                                add(
                                                    HostGentleSessionItem(
                                                        id = "sess-idle",
                                                        title = "Idle Frontend",
                                                        state = "idle",
                                                        hibernated = false,
                                                    ),
                                                )
                                            },
                                    ),
                                )
                            "get_close_asleep" ->
                                Result.success(
                                    HostGentleSessionsResult(
                                        available = true,
                                        ok = true,
                                        action = "get_close_asleep",
                                        closeAsleepSeconds = 7200,
                                        capabilities = caps,
                                    ),
                                )
                            "set_close_asleep" ->
                                Result.success(
                                    HostGentleSessionsResult(
                                        available = true,
                                        ok = true,
                                        action = "set_close_asleep",
                                        closeAsleepSeconds = req.seconds,
                                    ),
                                )
                            "undo" -> {
                                closedStillPresent = false
                                Result.success(HostGentleSessionsResult(available = true, ok = true, action = "undo"))
                            }
                            "hold" ->
                                Result.success(HostGentleSessionsResult(available = true, ok = true, action = "hold"))
                            "details" ->
                                Result.success(
                                    HostGentleSessionsResult(
                                        available = true,
                                        ok = true,
                                        action = "details",
                                        details =
                                            HostGentleSessionDetails(
                                                asked = "Verify Room migration v5",
                                                said = "All schema tests passed cleanly.",
                                                todo = HostGentleSessionTodo(done = 2, doing = 1, total = 4, now = "Check iOS parity"),
                                            ),
                                    ),
                                )
                            "restart_if_idle" ->
                                Result.success(HostGentleSessionsResult(available = true, ok = true, action = "restart_if_idle"))
                            else -> Result.success(HostGentleSessionsResult(available = true, ok = true, action = req.action))
                        }
                    },
                    onGentleBots = { Result.success(HostGentleBotsResult(available = true, ok = true)) },
                    onDismiss = {},
                )
            }
        }

        rule.waitForIdle()

        // Undo banner and metadata badges visible
        rule.onNodeWithText("Auto-cerrar dormidas").assertIsDisplayed()
        rule.onNodeWithText("Closed API Refactor").assertIsDisplayed()
        rule.onNodeWithText("Deshacer cierre").assertIsDisplayed()
        rule.onNodeWithText("Error: Last build failed").assertIsDisplayed()
        rule.onNodeWithText("Tareas 2/4").assertIsDisplayed()

        // Tap 6 h chip -> sends set_close_asleep(21600)
        rule.onNodeWithText("6 h").performClick()
        rule.waitForIdle()
        assertTrue(requests.any { it.action == "set_close_asleep" && it.seconds == 21600 })

        // Tap Deshacer cierre -> sends undo and reloads list
        rule.onNodeWithText("Deshacer cierre").performClick()
        rule.waitForIdle()
        assertTrue(requests.any { it.action == "undo" && it.sessionId == "sess-closed" })

        // Expand sleeping session preview -> calls BOTH hold AND details without calling wake
        rule.onNodeWithText("Sleeping Migration").performClick()
        rule.waitForIdle()
        assertTrue(requests.any { it.action == "hold" && it.sessionId == "sess-hib" })
        assertTrue(requests.any { it.action == "details" && it.sessionId == "sess-hib" })
        assertTrue(requests.none { it.action == "wake" })
        rule.onNodeWithText("Verify Room migration v5").assertIsDisplayed()
        rule.onNodeWithText("All schema tests passed cleanly.").assertIsDisplayed()
        rule.onNodeWithText("Ahora: Check iOS parity").assertIsDisplayed()

        // Idle awake session shows safe restart button
        rule.onNodeWithText("Reiniciar si está inactiva").performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(requests.any { it.action == "restart_if_idle" && it.sessionId == "sess-idle" })
    }

    @Test
    fun `ProfileQuickSwitchSheet displays InUse badges, applies session profile, and opens full editor`() {
        val applied = mutableListOf<String>()
        var openedFullEditor = false
        val editorState =
            GentleProfileEditorState(
                canEdit = true,
                profiles =
                    buildJsonObject {
                        put(
                            "claude-fast",
                            buildJsonObject {
                                put("default", buildJsonObject { put("model", JsonPrimitive("anthropic/claude-sonnet-4-5")) })
                            },
                        )
                        put(
                            "openai-deep",
                            buildJsonObject {
                                put("default", buildJsonObject { put("model", JsonPrimitive("openai/o3-pro")) })
                            },
                        )
                    },
                active = "claude-fast",
                binding = GentleProfileBinding(session = "claude-fast", default = "openai-deep"),
            )

        rule.setContent {
            RpTheme {
                ProfileQuickSwitchSheet(
                    onLoadEditor = {
                        Result.success(AgentControlResult(ok = true, action = "get_profile_editor", profileEditor = editorState))
                    },
                    onApplyProfileSession = { name, _ ->
                        applied += name
                        Result.success(AgentControlResult(ok = true, action = "apply_profile"))
                    },
                    unsavedProfileNames = setOf("openai-deep"),
                    onOpenFullEditor = { openedFullEditor = true },
                    onDismiss = {},
                )
            }
        }

        rule.waitForIdle()
        rule.onNodeWithText("En uso").assertIsDisplayed()
        rule.onNodeWithText("Sesión").assertIsDisplayed()
        rule.onNodeWithText("Por defecto").assertIsDisplayed()
        rule.onNodeWithText("Sin guardar").assertIsDisplayed()

        rule.onNodeWithText("openai-deep").performClick()
        rule.waitForIdle()
        assertEquals(listOf("openai-deep"), applied)

        rule.onNodeWithText("Editar perfiles").performClick()
        rule.waitForIdle()
        assertTrue(openedFullEditor)
    }

    @Test
    fun `GentleControlSheet Profiles v2 opens job editor, shows live diff, handles stale rebase, and hides edit when canEdit is false`() {
        val controlRequests = mutableListOf<AgentControlRequest>()
        val editorState =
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
                binding = GentleProfileBinding(session = "fast-local"),
                models =
                    listOf(
                        AgentModelInfo(
                            provider = "anthropic",
                            id = "claude-sonnet-4-5",
                            name = "Claude Sonnet 4.5",
                            reasoning = true,
                            thinkingLevelMap = mapOf("low" to "low", "medium" to "medium", "high" to "high"),
                        ),
                    ),
                revision = "rev-1",
            )

        rule.setContent {
            CompositionLocalProvider(LocalFreshInteractionArmingMs provides 0L) {
                RpTheme {
                    GentleControlSheet(
                        onLoadState = {
                            Result.success(
                                AgentControlResult(
                                    ok = true,
                                    action = "get_state",
                                    permissions = GentlePermissionsState(available = true, mode = "normal"),
                                    profiles = GentleProfilesState(available = true, active = "fast-local", items = listOf("fast-local")),
                                ),
                            )
                        },
                        onSetPermissionMode = { Result.success(AgentControlResult(ok = true)) },
                        onSetReviewMode = { _, _ -> Result.success(AgentControlResult(ok = true)) },
                        onCancelSubagent = { Result.success(AgentControlResult(ok = true)) },
                        onApplyProfile = { _, _, _ -> Result.success(AgentControlResult(ok = true)) },
                        onClearProfile = { Result.success(AgentControlResult(ok = true)) },
                        onControlAction = { req ->
                            controlRequests += req
                            when (req.action) {
                                "get_profile_editor" ->
                                    Result.success(
                                        AgentControlResult(ok = true, action = "get_profile_editor", profileEditor = editorState),
                                    )
                                "save_profile" ->
                                    Result.success(
                                        AgentControlResult(
                                            ok = false,
                                            action = "save_profile",
                                            profileSave =
                                                GentleProfileSaveResult(
                                                    profile = req.profile,
                                                    status = "stale",
                                                    notes = listOf(GentleProfileNote("warning", "Revision mismatch")),
                                                ),
                                        ),
                                    )
                                else -> Result.success(AgentControlResult(ok = true, action = req.action))
                            }
                        },
                        initialFocusProfiles = true,
                        onDismiss = {},
                    )
                }
            }
        }

        rule.waitForIdle()
        rule.onNodeWithText("Editar").performClick()
        rule.waitForIdle()

        // Job-grouped editor shows bulk row and job rows
        rule.onNodeWithText("Todos los agentes").assertIsDisplayed()
        rule.onNodeWithText("Orquestador").assertIsDisplayed()
        rule.onNodeWithText("Construir").performScrollTo().assertIsDisplayed()

        // Toggle workflow mode -> produces live diff preview and enables Guardar
        rule.onNodeWithText("sdd").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Cambios pendientes").performScrollTo().assertIsDisplayed()

        // Save returns stale -> displays neutral Spanish rebase banner
        rule.onNodeWithText("Guardar").performScrollTo().performClick()
        rule.waitForIdle()
        val saveReq = controlRequests.firstOrNull { it.action == "save_profile" && it.profile == "fast-local" }
        assertTrue(saveReq != null)
        assertEquals(editorState.profiles["fast-local"], saveReq!!.profileBase)
        assertTrue("revision" !in saveReq.profileBase!!)
        rule.onNodeWithText("El perfil cambió en escritorio — recarga y revisa tus cambios").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Recargar y mantener cambios").assertIsDisplayed()
    }

    @Test
    fun `GentleControlSheet omits edit button gracefully when canEdit is false`() {
        rule.setContent {
            RpTheme {
                GentleControlSheet(
                    onLoadState = {
                        Result.success(
                            AgentControlResult(
                                ok = true,
                                action = "get_state",
                                profiles = GentleProfilesState(available = true, active = "legacy", items = listOf("legacy")),
                            ),
                        )
                    },
                    onSetPermissionMode = { Result.success(AgentControlResult(ok = true)) },
                    onSetReviewMode = { _, _ -> Result.success(AgentControlResult(ok = true)) },
                    onCancelSubagent = { Result.success(AgentControlResult(ok = true)) },
                    onApplyProfile = { _, _, _ -> Result.success(AgentControlResult(ok = true)) },
                    onControlAction = { req ->
                        if (req.action == "get_profile_editor") {
                            Result.success(
                                AgentControlResult(
                                    ok = true,
                                    action = "get_profile_editor",
                                    profileEditor = GentleProfileEditorState(canEdit = false, active = "legacy"),
                                ),
                            )
                        } else {
                            Result.success(AgentControlResult(ok = true, action = req.action))
                        }
                    },
                    initialFocusProfiles = true,
                    onDismiss = {},
                )
            }
        }

        rule.waitForIdle()
        rule.onNodeWithText("legacy").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("Editar").fetchSemanticsNodes().size)
    }
}
