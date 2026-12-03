package dev.j3pf.rp.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PreviewContractTest {
    @Test
    fun resolvesAbsoluteOrRelayRelativePreviewUrlAndRejectsUnsafeSchemes() {
        val abs = HostPreviewOpened(url = "https://relay.example.com/preview/abc/", path = "/preview/abc/", port = 5173)
        assertEquals("https://relay.example.com/preview/abc/", resolvePreviewUrl(abs, "https://other.example.com"))

        val rel = HostPreviewOpened(url = "/preview/deadbeef/", path = "/preview/deadbeef/", port = 3000)
        assertEquals("https://relay.example.com/preview/deadbeef/", resolvePreviewUrl(rel, "https://relay.example.com/"))

        val badScheme = HostPreviewOpened(url = "javascript:alert(1)", path = "/evil", port = 3000)
        assertNull(resolvePreviewUrl(badScheme, "https://relay.example.com"))

        val missingBase = HostPreviewOpened(url = "/preview/deadbeef/", path = "/preview/deadbeef/", port = 3000)
        assertNull(resolvePreviewUrl(missingBase, null))
    }
}
