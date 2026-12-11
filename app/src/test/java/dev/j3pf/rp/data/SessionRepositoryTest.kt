package dev.j3pf.rp.data

import dev.j3pf.rp.data.repo.SessionRepository
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SessionRepositoryTest {
    @Test
    fun `QR rp pair`() {
        assertEquals(
            "https://relay.example.com" to "ABCD2345",
            SessionRepository.parsePairingUri("rp://pair?u=https://relay.example.com&c=ABCD2345"),
        )
        assertNull(SessionRepository.parsePairingUri("https://otra.cosa"))
        assertNull(SessionRepository.parsePairingUri("rp://pair?u=https://x"))
        assertNull(SessionRepository.parsePairingUri("rp://pair?c=ABCDEF"))
        assertEquals(
            "https://relay.example.com/path" to "ab-cd ef",
            SessionRepository.parsePairingUri(" rp://pair?u=https%3A%2F%2Frelay.example.com%2Fpath&c=ab-cd%20ef "),
        )
    }

    @Test
    fun `normaliza la url del relay`() {
        assertEquals("https://relay.example.com", SessionRepository.normalizeUrl(" relay.example.com/ "))
        assertEquals("https://relay.example.com:8443", SessionRepository.normalizeUrl("https://relay.example.com:8443/"))
        assertEquals("http://10.0.2.2:8080", SessionRepository.normalizeUrl("http://10.0.2.2:8080"))
        assertEquals("http://127.0.0.1:8080", SessionRepository.normalizeUrl("http://127.0.0.1:8080/"))
        assertNull(SessionRepository.normalizeUrl("http://evil.example.com"))
        assertNull(SessionRepository.normalizeUrl("http://localhost.evil.example.com"))
        assertNull(SessionRepository.normalizeUrl("http://10.0.2.2.evil.example.com"))
        assertNull(SessionRepository.normalizeUrl("https://user:pass@relay.example.com"))
        assertNull(SessionRepository.normalizeUrl("https://..."))
        assertNull(SessionRepository.normalizeUrl(""))
        assertEquals("http://localhost:8080", SessionRepository.normalizeUrl("http://localhost:8080///"))
        assertEquals("https://relay.example.com/path", SessionRepository.normalizeUrl("HTTPS://RELAY.EXAMPLE.COM/path/"))
        assertNull(SessionRepository.normalizeUrl("https://user@relay.example.com"))
        assertNull(SessionRepository.normalizeUrl("https://relay.example.com?code=ABCDEF"))
        assertNull(SessionRepository.normalizeUrl("https://relay.example.com#fragment"))
        assertNull(SessionRepository.normalizeUrl("https://.relay.example.com"))
        assertNull(SessionRepository.normalizeUrl("https://relay.example.com."))
        assertNull(SessionRepository.normalizeUrl("ftp://relay.example.com"))
    }

    @Test
    fun `normalizeUrl allows RFC1918 cleartext only in debug and rejects all http in release`() {
        // Debug builds allow RFC1918 LAN IPv4 cleartext for LAN Direct Mode
        assertEquals("http://10.0.0.42:8080", SessionRepository.normalizeUrl("http://10.0.0.42:8080/", allowCleartextLocalhost = true))
        assertEquals("http://172.16.5.9:8080", SessionRepository.normalizeUrl("http://172.16.5.9:8080", allowCleartextLocalhost = true))
        assertEquals("http://172.31.255.1:8080", SessionRepository.normalizeUrl("http://172.31.255.1:8080", allowCleartextLocalhost = true))
        assertEquals("http://192.168.1.50:8080", SessionRepository.normalizeUrl("http://192.168.1.50:8080", allowCleartextLocalhost = true))

        // Debug builds still reject public IPs, boundary-adjacent non-RFC1918 IPs, and spoofed hostnames
        assertNull(SessionRepository.normalizeUrl("http://8.8.8.8:8080", allowCleartextLocalhost = true))
        assertNull(SessionRepository.normalizeUrl("http://172.15.255.255:8080", allowCleartextLocalhost = true))
        assertNull(SessionRepository.normalizeUrl("http://172.32.0.1:8080", allowCleartextLocalhost = true))
        assertNull(SessionRepository.normalizeUrl("http://192.169.1.50:8080", allowCleartextLocalhost = true))
        assertNull(SessionRepository.normalizeUrl("http://192.168.1.50.evil.example:8080", allowCleartextLocalhost = true))
        assertNull(SessionRepository.normalizeUrl("http://192.168.1.256:8080", allowCleartextLocalhost = true))

        // Release builds (allowCleartextLocalhost = false) strictly reject ALL http:// URLs including RFC1918
        assertNull(SessionRepository.normalizeUrl("http://10.0.0.42:8080", allowCleartextLocalhost = false))
        assertNull(SessionRepository.normalizeUrl("http://172.16.5.9:8080", allowCleartextLocalhost = false))
        assertNull(SessionRepository.normalizeUrl("http://192.168.1.50:8080", allowCleartextLocalhost = false))
        assertNull(SessionRepository.normalizeUrl("http://localhost:8080", allowCleartextLocalhost = false))
        assertNull(SessionRepository.normalizeUrl("http://127.0.0.1:8080", allowCleartextLocalhost = false))
        assertEquals("https://192.168.1.50:8443", SessionRepository.normalizeUrl("https://192.168.1.50:8443", allowCleartextLocalhost = false))
    }
}
