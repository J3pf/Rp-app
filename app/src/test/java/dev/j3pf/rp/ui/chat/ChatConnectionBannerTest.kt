package dev.j3pf.rp.ui.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.ui.settings.EXPIRED_QUICK_TUNNEL_HINT
import dev.j3pf.rp.ui.theme.RpTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ChatConnectionBannerTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun chatContentForwardsExpiredQuickTunnelAndOnRepairToConnectionBanner() {
        var repairClicks = 0
        rule.setContent {
            RpTheme {
                ChatContent(
                    ui = ChatUiState(conn = ConnState.Disconnected),
                    expiredQuickTunnel = true,
                    onRepair = { repairClicks++ },
                )
            }
        }

        rule.onNodeWithText(EXPIRED_QUICK_TUNNEL_HINT).assertIsDisplayed()
        rule.onNodeWithText("Actualizar URL").assertIsDisplayed().performClick()
        assertEquals(1, repairClicks)
    }

    @Test
    fun chatContentHidesExpiredQuickTunnelActionWhenFlagIsFalse() {
        rule.setContent {
            RpTheme {
                ChatContent(
                    ui = ChatUiState(conn = ConnState.Disconnected),
                    expiredQuickTunnel = false,
                    onRepair = {},
                )
            }
        }

        assertEquals(0, rule.onAllNodesWithText(EXPIRED_QUICK_TUNNEL_HINT).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("Actualizar URL").fetchSemanticsNodes().size)
    }
}
