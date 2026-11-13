package dev.j3pf.rp.data.crypto

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * SHA-256 en Kotlin puro: la app no introduce criptografía nativa propia en commonMain (misma regla
 * que [Aes256Gcm]) y lo necesita para derivar la huella de la clave del endpoint.
 */
class Sha256Test {
    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    @Test
    fun `matches the FIPS 180-4 vectors`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            hex(Sha256.digest(ByteArray(0))),
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            hex(Sha256.digest("abc".encodeToByteArray())),
        )
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            hex(Sha256.digest("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray())),
        )
    }

    @Test
    fun `hashes inputs that straddle the block boundary`() {
        val input = ByteArray(1000) { (it % 251).toByte() }
        assertEquals(32, Sha256.digest(input).size)
        // One byte added must change the digest: no silent truncation at 55/56/64 bytes.
        val a55 = ByteArray(55) { it.toByte() }
        val a56 = ByteArray(56) { it.toByte() }
        val a64 = ByteArray(64) { it.toByte() }
        assertTrue(!Sha256.digest(a55).contentEquals(Sha256.digest(a55 + byteArrayOf(1))))
        assertEquals(32, Sha256.digest(a56).size)
        assertEquals(32, Sha256.digest(a64).size)
    }
}

class EndpointIdentityTest {
    /** Real P-256 SPKI DER (base64url) published by a machine; its keyId is the pairing fingerprint. */
    private val machinePubkey =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEBpNgzSIKWvYRmsv643aOPjva7-nOoWjHenfLsHUrqpOas6QhTKYc9wcUCLmzxyvIP-cIEKyV5nSuPWiNLc-tMw"

    @Test
    fun `derives the 22 character fingerprint the QR carries`() {
        val keyId = EndpointIdentity.keyIdOfPubkey(machinePubkey)
        assertEquals("qLNV4haRjb3tLsm-JOmlOP", keyId)
        assertEquals(22, keyId!!.length)
    }

    @Test
    fun `rejects a key that does not match the pinned fingerprint`() {
        val pinned = EndpointIdentity.keyIdOfPubkey(machinePubkey)!!
        assertTrue(EndpointIdentity.matchesPinned(pinned, machinePubkey))
        val other =
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEdSiuop9zlQ75KkgLJGa9BxJg-1cQZNWzDgGBS-cgW5qOkAXT6SYq0aQliM9YN-NobvqUEkzQE_Kfj0fKWxRMxw"
        assertTrue(!EndpointIdentity.matchesPinned(pinned, other))
    }

    @Test
    fun `never accepts an absent or malformed fingerprint`() {
        assertTrue(!EndpointIdentity.matchesPinned(null, machinePubkey))
        assertTrue(!EndpointIdentity.matchesPinned("", machinePubkey))
        assertTrue(!EndpointIdentity.matchesPinned("qLNV4haRjb3tLsm-JOmlOP", null))
        assertNull(EndpointIdentity.keyIdOfPubkey("not base64 %%%"))
        assertNull(EndpointIdentity.keyIdOfPubkey(""))
    }
}
