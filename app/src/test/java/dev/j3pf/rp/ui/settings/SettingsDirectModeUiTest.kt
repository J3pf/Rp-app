package dev.j3pf.rp.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.ui.components.ConnectionBanner
import dev.j3pf.rp.ui.theme.RpTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class SettingsDirectModeUiTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun directModeSettingsCardShowsModeBadgeFingerprintUnsealWarningExpiredHintAndRepairAction() {
        var repairClicks = 0
        val directSession =
            Session(
                relayId = "r-direct",
                relayUrl = "https://amber-tiger-42.trycloudflare.com",
                relayName = "Laptop Jorge",
                deviceId = "dev-1",
                deviceToken = "tok-1",
                pushKey = "key-1",
                endpointKind = Session.ENDPOINT_DIRECT,
                fingerprint = "qLNV4haRjb3tLsm-JOmlOP",
            )
        rule.setContent {
            RpTheme {
                SettingsContent(
                    state =
                        SettingsUiState(
                            session = directSession,
                            conn = ConnState.Disconnected,
                            unsealFailures = 2,
                            consecutiveFailures = 3,
                        ),
                    onNav = {},
                    onSelectTheme = {},
                    onLogout = {},
                    onRepair = { repairClicks++ },
                )
            }
        }

        assertTrue(rule.onAllNodesWithText("Modo Directo").fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithText("Laptop Jorge").assertIsDisplayed()
        rule.onNodeWithText("E2E · qLNV4h…JOmlOP").assertIsDisplayed()
        rule.onNodeWithText("⚠ 2 fallos al descifrar E2E").assertIsDisplayed()
        rule.onNodeWithText("⚠ túnel vencido").assertIsDisplayed()
        rule.onNodeWithText(EXPIRED_QUICK_TUNNEL_HINT).assertIsDisplayed()
        rule.onNodeWithText("Actualizar URL").assertIsDisplayed().performClick()
        assertEquals(1, repairClicks)
    }

    @Test
    fun relayModeSettingsCardShowsRePairActionWithoutDirectBadge() {
        var repairClicks = 0
        val relaySession =
            Session(
                relayId = "r-vps",
                relayUrl = "https://relay.example.com",
                relayName = "Relay Principal",
                deviceId = "dev-1",
                deviceToken = "tok-1",
                pushKey = "key-1",
                endpointKind = Session.ENDPOINT_RELAY,
                fingerprint = null,
            )
        rule.setContent {
            RpTheme {
                SettingsContent(
                    state = SettingsUiState(session = relaySession, conn = ConnState.Connected),
                    onNav = {},
                    onSelectTheme = {},
                    onLogout = {},
                    onRepair = { repairClicks++ },
                )
            }
        }

        rule.onNodeWithText("Relay Principal").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("Modo Directo").fetchSemanticsNodes().size)
        rule.onNodeWithText("Re-emparejar").assertIsDisplayed().performClick()
        assertEquals(1, repairClicks)
    }

    @Test
    fun connectionBannerShowsExpiredQuickTunnelHintAndRepairCallback() {
        var repairClicks = 0
        rule.setContent {
            RpTheme {
                ConnectionBanner(
                    state = ConnState.Disconnected,
                    expiredQuickTunnel = true,
                    onRepair = { repairClicks++ },
                )
            }
        }

        rule.onNodeWithText(EXPIRED_QUICK_TUNNEL_HINT).assertIsDisplayed()
        rule.onNodeWithText("Actualizar URL").assertIsDisplayed().performClick()
        assertEquals(1, repairClicks)
    }
}
