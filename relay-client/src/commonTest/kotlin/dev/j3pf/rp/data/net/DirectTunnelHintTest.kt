package dev.j3pf.rp.data.net

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DirectTunnelHintTest {
    @Test
    fun detectsExpiredQuickTunnelAtAndAboveThresholdInDirectMode() {
        val url = "https://amber-tiger-42.trycloudflare.com"
        assertFalse(DirectTunnelHint.isLikelyExpiredQuickTunnel(url, isDirect = true, consecutiveFailures = 0))
        assertFalse(DirectTunnelHint.isLikelyExpiredQuickTunnel(url, isDirect = true, consecutiveFailures = 1))
        assertFalse(DirectTunnelHint.isLikelyExpiredQuickTunnel(url, isDirect = true, consecutiveFailures = 2))
        assertTrue(DirectTunnelHint.isLikelyExpiredQuickTunnel(url, isDirect = true, consecutiveFailures = 3))
        assertTrue(DirectTunnelHint.isLikelyExpiredQuickTunnel(url, isDirect = true, consecutiveFailures = 7))
    }

    @Test
    fun ignoresNonDirectSessionsAndNonQuickTunnelHosts() {
        assertFalse(
            DirectTunnelHint.isLikelyExpiredQuickTunnel(
                "https://amber-tiger-42.trycloudflare.com",
                isDirect = false,
                consecutiveFailures = 5,
            ),
        )
        assertFalse(
            DirectTunnelHint.isLikelyExpiredQuickTunnel(
                "https://relay.example.com",
                isDirect = true,
                consecutiveFailures = 5,
            ),
        )
        assertFalse(
            DirectTunnelHint.isLikelyExpiredQuickTunnel(
                "https://my-host.tail1234.ts.net",
                isDirect = true,
                consecutiveFailures = 5,
            ),
        )
        assertFalse(
            DirectTunnelHint.isLikelyExpiredQuickTunnel(
                "http://192.168.1.50:8787",
                isDirect = true,
                consecutiveFailures = 5,
            ),
        )
    }

    @Test
    fun handlesUppercasePortsPathsTrailingDotsAndWsSchemes() {
        assertTrue(
            DirectTunnelHint.isLikelyExpiredQuickTunnel(
                "HTTPS://My-Tunnel.TryCloudflare.COM:443/ws/app?mode=direct",
                isDirect = true,
                consecutiveFailures = 3,
            ),
        )
        assertTrue(
            DirectTunnelHint.isLikelyExpiredQuickTunnel(
                "wss://my-tunnel.trycloudflare.com./ws/app",
                isDirect = true,
                consecutiveFailures = 3,
            ),
        )
    }

    @Test
    fun rejectsMalformedSpoofedOrBareApexUrls() {
        val rejected =
            listOf(
                null,
                "",
                "   ",
                "amber-tiger.trycloudflare.com",
                "https://trycloudflare.com",
                "https://.trycloudflare.com",
                "https://a..trycloudflare.com",
                "https://a.trycloudflare.com.evil.com",
                "https://evil.com/?next=https://a.trycloudflare.com",
                "https://a.trycloudflare.com@evil.com",
                "https://[::1]:8787",
            )
        for (url in rejected) {
            assertFalse(
                DirectTunnelHint.isLikelyExpiredQuickTunnel(url, isDirect = true, consecutiveFailures = 5),
                "Expected false for URL: $url",
            )
        }
    }
}
