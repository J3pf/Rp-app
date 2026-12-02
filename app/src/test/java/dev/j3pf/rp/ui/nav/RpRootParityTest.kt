package dev.j3pf.rp.ui.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.ui.theme.RpTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T1a Gate A: pins the pure top-level tab mapping. A full RpRoot render was attempted, but typed-route
 * registration throws JVM IllegalAccessException for private ArchivedAgentsRoute (RpRoot.kt:73,255),
 * so the start/session-target branches are reported as a Gate A gap rather than copied into a fake.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class RpRootParityTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun `NV-2 bottom tabs select the four typed top level routes in order`() {
        val selected = mutableListOf<AppTab>()
        rule.setContent {
            RpTheme {
                AppBottomBar(
                    selectedTab = AppTab.AGENTS,
                    onSelectTab = { selected += it },
                )
            }
        }

        listOf("Agentes", "Red", "Pendientes", "Ajustes").forEach { label ->
            rule.onNodeWithText(label).performClick()
        }

        assertEquals(listOf(AppTab.AGENTS, AppTab.MESH, AppTab.PENDING, AppTab.SETTINGS), selected)
        assertEquals(
            listOf(AgentsRoute, MeshRoute, PendingRoute, SettingsRoute),
            AppTab.entries.map { it.route },
        )
    }

    @Test
    fun `navigation rail selects the four top level tabs and displays pending badge`() {
        val selected = mutableListOf<AppTab>()
        rule.setContent {
            RpTheme {
                Box(modifier = Modifier.size(900.dp, 600.dp)) {
                    AppNavigationRail(
                        selectedTab = AppTab.AGENTS,
                        pending = 3,
                        onSelectTab = { selected += it },
                    )
                }
            }
        }

        rule.onNodeWithText("3", useUnmergedTree = true).assertIsDisplayed()
        listOf("Agentes", "Red", "Pendientes", "Ajustes").forEach { label ->
            rule.onNodeWithText(label).performClick()
        }

        assertEquals(listOf(AppTab.AGENTS, AppTab.MESH, AppTab.PENDING, AppTab.SETTINGS), selected)
    }

    @Test
    fun `master detail empty pane renders prompt and triggers new agent action`() {
        var clicked = false
        rule.setContent {
            RpTheme {
                MasterDetailEmptyPane(onNewAgent = { clicked = true })
            }
        }

        rule.onNodeWithText("Selecciona un agente").assertIsDisplayed()
        rule.onNodeWithText("Nuevo agente").performClick()
        assertTrue(clicked)
    }

    @Test
    fun `master detail transition preserves active split chat when folding to compact`() {
        val transition =
            resolveMasterDetailTransition(
                wasExpanded = true,
                isExpanded = false,
                isOnAgentsRoute = true,
                chatRoute = null,
                selectedSplitAgentId = "m1:agent-split",
                selectedSplitReadOnly = true,
            )
        assertEquals(
            MasterDetailTransition.ExitSplitToChat(agentId = "m1:agent-split", readOnly = true),
            transition,
        )
    }

    @Test
    fun `split selection clears when session is removed or replaced with a different identity`() {
        assertEquals(false, shouldClearSplitSelectionForSession("relay-1:dev-1", "relay-1:dev-1"))
        assertEquals(true, shouldClearSplitSelectionForSession("relay-1:dev-1", "relay-2:dev-1"))
        assertEquals(true, shouldClearSplitSelectionForSession("relay-1:dev-1", "relay-1:dev-2"))
        assertEquals(true, shouldClearSplitSelectionForSession("relay-1:dev-1", null))
        assertEquals(true, shouldClearSplitSelectionForSession(null, "relay-1:dev-1"))
    }
}
