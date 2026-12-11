package dev.j3pf.rp.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PreviewContractTest {
    @Test
    fun resolvesSameOriginOrRelayRelativePreviewUrlAndRejectsCrossOriginCleartextAndTraversal() {
        val abs = HostPreviewOpened(url = "https://relay.example.com/preview/abc/", path = "/preview/abc/", port = 5173)
        assertEquals("https://relay.example.com/preview/abc/", resolvePreviewUrl(abs, "https://relay.example.com"))
        assertNull(resolvePreviewUrl(abs, "https://other.example.com"))

        val rel = HostPreviewOpened(url = "/preview/deadbeef/", path = "/preview/deadbeef/", port = 3000)
        assertEquals("https://relay.example.com/preview/deadbeef/", resolvePreviewUrl(rel, "https://relay.example.com/"))

        val badScheme = HostPreviewOpened(url = "javascript:alert(1)", path = "/evil", port = 3000)
        assertNull(resolvePreviewUrl(badScheme, "https://relay.example.com"))

        val cleartextPublic = HostPreviewOpened(url = "http://relay.example.com/preview/abc/", path = "/preview/abc/", port = 3000)
        assertNull(resolvePreviewUrl(cleartextPublic, "http://relay.example.com"))

        val userinfoSpoof = HostPreviewOpened(url = "https://relay.example.com@evil.example/preview/abc/", path = "/preview/abc/", port = 3000)
        assertNull(resolvePreviewUrl(userinfoSpoof, "https://relay.example.com"))

        val traversal = HostPreviewOpened(url = "/preview/../admin", path = "/preview/../admin", port = 3000)
        assertNull(resolvePreviewUrl(traversal, "https://relay.example.com"))

        val whitespace = HostPreviewOpened(url = "https://relay.example.com/preview/a b/", path = "/preview/a b/", port = 3000)
        assertNull(resolvePreviewUrl(whitespace, "https://relay.example.com"))

        val missingBase = HostPreviewOpened(url = "/preview/deadbeef/", path = "/preview/deadbeef/", port = 3000)
        assertNull(resolvePreviewUrl(missingBase, null))
    }

    @Test
    fun fallsBackToNonLoopbackRelayBaseUrlWhenOpenedUrlIsLoopback() {
        val loopbackIpv4 = HostPreviewOpened(url = "http://127.0.0.1:8787/preview/abc/", path = "/preview/abc/", port = 5173)
        assertEquals("https://relay.example.com/preview/abc/", resolvePreviewUrl(loopbackIpv4, "https://relay.example.com/"))

        val loopbackLocalhost = HostPreviewOpened(url = "http://localhost:8787/preview/abc/", path = "", port = 5173)
        assertEquals("https://relay.example.com/preview/abc/", resolvePreviewUrl(loopbackLocalhost, "https://relay.example.com"))

        val loopbackIpv6 = HostPreviewOpened(url = "http://[::1]:8787/preview/abc/", path = "/preview/abc/", port = 5173)
        assertEquals("http://192.168.1.10:8787/preview/abc/", resolvePreviewUrl(loopbackIpv6, "http://192.168.1.10:8787/"))

        // If relayBaseUrl is also loopback or absent, keep the opened loopback URL
        assertEquals("http://127.0.0.1:8787/preview/abc/", resolvePreviewUrl(loopbackIpv4, "http://127.0.0.1:8787"))
        assertEquals("http://127.0.0.1:8787/preview/abc/", resolvePreviewUrl(loopbackIpv4, null))
    }

    @Test
    fun rejectsAbsoluteUrlWhoseOwnPathIsUnsafeEvenWhenExplicitPathIsSafe() {
        val adminPath =
            HostPreviewOpened(
                url = "https://relay.example.com/v1/admin",
                path = "/preview/ok/",
                port = 3000,
            )
        assertNull(resolvePreviewUrl(adminPath, "https://relay.example.com"))

        val traversalInUrl =
            HostPreviewOpened(
                url = "https://relay.example.com/preview/../admin",
                path = "/preview/ok/",
                port = 3000,
            )
        assertNull(resolvePreviewUrl(traversalInUrl, "https://relay.example.com"))

        val queryBeforePath =
            HostPreviewOpened(
                url = "https://relay.example.com?x=/preview/ok/",
                path = "/preview/ok/",
                port = 3000,
            )
        assertNull(resolvePreviewUrl(queryBeforePath, "https://relay.example.com"))

        val loopbackAdminWithoutBase =
            HostPreviewOpened(
                url = "http://127.0.0.1:8787/v1/admin",
                path = "/preview/ok/",
                port = 3000,
            )
        assertNull(resolvePreviewUrl(loopbackAdminWithoutBase, null))
    }
}
