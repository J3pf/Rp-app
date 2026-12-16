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
    fun `a direct QR without f param is accepted as unpinned direct mode, while empty or malformed f is rejected`() {
        val clearDirect = PairingQrParser.parse("rp://pair?u=https://x&c=ABCD2345&k=direct")
        assertEquals(Session.ENDPOINT_DIRECT, clearDirect?.endpointKind)
        assertNull(clearDirect?.fingerprint)
        assertTrue(clearDirect?.isDirect == true)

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
}
