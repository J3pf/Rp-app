package dev.j3pf.rp.data.pairing

import dev.j3pf.rp.data.secure.Session
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** PROTOCOLO-V2 §9: el QR es lo único que autoriza el modo directo, así que se parsea con cuidado. */
class PairingQrParserTest {
    private val fingerprint = "qLNV4haRjb3tLsm-JOmlOP"

    @Test
    fun `reads a v2 direct QR with kind, fingerprint and name`() {
        val qr =
            PairingQrParser.parse(
                "rp://pair?u=https%3A%2F%2Fx.trycloudflare.com&c=DEVI2345&k=direct&f=$fingerprint&n=PC%20de%20Jorge",
            )
        assertEquals("https://x.trycloudflare.com", qr?.url)
        assertEquals("DEVI2345", qr?.code)
        assertEquals(Session.ENDPOINT_DIRECT, qr?.endpointKind)
        assertEquals(fingerprint, qr?.fingerprint)
        assertEquals("PC de Jorge", qr?.name)
        assertTrue(qr?.isDirect == true)
    }

    @Test
    fun `a v1 QR is still a valid relay pairing`() {
        val qr = PairingQrParser.parse("rp://pair?u=https%3A%2F%2Frelay.example&c=ABCD2345")
        assertEquals(Session.ENDPOINT_RELAY, qr?.endpointKind)
        assertNull(qr?.fingerprint)
        assertNull(qr?.name)
        assertEquals(Session.ENDPOINT_DIRECT, PairingQrParser.parse("rp://pair?u=https://x&c=ABCD&k=direct&f=$fingerprint")?.endpointKind)
    }

    @Test
    fun `a direct QR without f param or with empty or malformed f is rejected`() {
        assertNull(PairingQrParser.parse("rp://pair?u=https://x&c=ABCD2345&k=direct"))
        assertNull(PairingQrParser.parse("rp://pair?u=https://x&c=ABCD2345&k=direct&f=short"))
        assertNull(PairingQrParser.parse("rp://pair?u=https://x&c=ABCD2345&k=direct&f="))
    }

    @Test
    fun `an unknown endpoint kind is rejected instead of assumed to be a relay`() {
        assertNull(PairingQrParser.parse("rp://pair?u=https://x&c=ABCD2345&k=mesh"))
        assertNull(PairingQrParser.parse("rp://pair?u=https://x&c=ABCD2345&k=DIRECTX"))
    }

    @Test
    fun `rejects foreign QR codes and missing required fields`() {
        assertNull(PairingQrParser.parse("https://example.com"))
        assertNull(PairingQrParser.parse("rp://pair?u=https://x"))
        assertNull(PairingQrParser.parse("rp://pair?c=ABCD2345"))
        assertNull(PairingQrParser.parse(""))
    }

    @Test
    fun `decodes plus signs and keeps the first value of a repeated key`() {
        val qr = PairingQrParser.parse("rp://pair?u=https%3A%2F%2Frelay.example&c=AB+CD&u=https%3A%2F%2Fevil.example")
        assertEquals("https://relay.example", qr?.url)
        assertEquals("AB CD", qr?.code)
    }

    @Test
    fun `preserves literal multi-byte UTF-8 characters alongside percent escapes`() {
        val qr = PairingQrParser.parse("rp://pair?u=https%3A%2F%2Frelay.example&c=ABCD2345&n=Estación%20José%20🚀")
        assertEquals("Estación José 🚀", qr?.name)
    }

    @Test
    fun `enforces exact rp pair boundary and strips hash fragment`() {
        assertNull(PairingQrParser.parse("rp://pair-evil?u=https://relay.example&c=ABCD2345"))
        assertNull(PairingQrParser.parse("rp://pair.evil?u=https://relay.example&c=ABCD2345"))
        assertNull(PairingQrParser.parse("rp://pair/extra?u=https://relay.example&c=ABCD2345"))
        assertNull(PairingQrParser.parse("rp://pair#frag?u=https://relay.example&c=ABCD2345"))

        val slashQr = PairingQrParser.parse("rp://pair/?u=https://relay.example&c=ABCD2345&f=$fingerprint#section")
        assertEquals("https://relay.example", slashQr?.url)
        assertEquals("ABCD2345", slashQr?.code)
        assertEquals(fingerprint, slashQr?.fingerprint)
    }

    @Test
    fun `validates f strictly against base64url 22 chars whenever present`() {
        // Valid on relay QR too
        assertEquals(
            fingerprint,
            PairingQrParser.parse("rp://pair?u=https://relay.example&c=ABCD2345&f=$fingerprint")?.fingerprint,
        )
        // Invalid chars or length rejected even on relay QR
        assertNull(PairingQrParser.parse("rp://pair?u=https://relay.example&c=ABCD2345&f=short"))
        assertNull(PairingQrParser.parse("rp://pair?u=https://relay.example&c=ABCD2345&f=qLNV4haRjb3tLsm+JOml/="))
        assertNull(PairingQrParser.parse("rp://pair?u=https://relay.example&c=ABCD2345&f=!!!!!!!!!!!!!!!!!!!!!!"))
        assertNull(PairingQrParser.parse("rp://pair?u=https://relay.example&c=ABCD2345&k=direct&f=qLNV4haRjb3tLsm+JOml/="))
    }

    @Test
    fun `validates http or https scheme and host without userinfo and fatal UTF-8 percent decoding`() {
        assertNull(PairingQrParser.parse("rp://pair?u=javascript%3Aalert(1)&c=ABCD2345"))
        assertNull(PairingQrParser.parse("rp://pair?u=file%3A%2F%2F%2Fetc%2Fpasswd&c=ABCD2345"))
        assertNull(PairingQrParser.parse("rp://pair?u=ws%3A%2F%2Frelay.example&c=ABCD2345"))
        assertNull(PairingQrParser.parse("rp://pair?u=https%3A%2F%2Fuser%3Apass%40relay.example&c=ABCD2345"))
        assertNull(PairingQrParser.parse("rp://pair?u=https%3A%2F%2Fuser%40relay.example&c=ABCD2345"))
        assertNull(PairingQrParser.parse("rp://pair?u=https%3A%2F%2F&c=ABCD2345"))
        assertNull(PairingQrParser.parse("rp://pair?u=https%3A%2F%2F%3A8080&c=ABCD2345"))
        assertNull(PairingQrParser.parse("rp://pair?u=https%3A%2F%2Frelay.example%3A99999&c=ABCD2345"))
        // Fatal UTF-8 in percent-encoded values
        assertNull(PairingQrParser.parse("rp://pair?u=https://relay.example&c=ABCD2345&n=%FF%FE"))
        assertNull(PairingQrParser.parse("rp://pair?u=https://relay.example&c=ABCD2345&n=%C0%AF"))

        // Valid IPv4 and IPv6 hosts with port
        assertEquals("http://192.168.1.10:8080", PairingQrParser.parse("rp://pair?u=http%3A%2F%2F192.168.1.10%3A8080&c=ABCD")?.url)
        assertEquals("http://[::1]:8080", PairingQrParser.parse("rp://pair?u=http%3A%2F%2F%5B%3A%3A1%5D%3A8080&c=ABCD")?.url)
    }
}
