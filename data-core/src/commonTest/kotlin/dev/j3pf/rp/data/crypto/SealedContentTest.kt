package dev.j3pf.rp.data.crypto

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Interoperabilidad con la máquina y el relay (PROTOCOLO-V2 §2-§3).
 *
 * El vector lo produjo `@j3pf/rp-protocol`: par P-256 fijo, su secreto ECDH `Z`, y el `Sealed` que emitió
 * para el AAD (machineKeyId, "prompt.open", "PROMPT1"). La app debe derivar la misma clave y abrir ese
 * cifrado; si el `salt`, el `info` o el orden de los `keyId` cambian, este test falla.
 */
@OptIn(ExperimentalEncodingApi::class)
class SealedContentTest {
    private val machineKeyId = "qLNV4haRjb3tLsm-JOmlOP"
    private val deviceKeyId = "2nFPGhCFHJBUbpKjPh-31K"
    private val sharedSecret = "Yh0UVPoOR88k_sUooghsYIE1mdtiJqXaoVfmSWtKKVg"
    private val sealed = SealedContent.Field.Sealed(
        keyId = machineKeyId,
        nonce = "c69doD8UT9YLwPid",
        ciphertext = "TXbsXcn2ZbJ_g03e_pjYxrShu_52QJts2a1cFi-qP13USGGIOCw",
    )
    private val plain = "Hola desde la máquina"

    private val z = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).decode(sharedSecret)

    @Test
    fun `derives the same content key as the machine`() {
        val key = SealedContent.deriveContentKey(deviceKeyId, machineKeyId, z)
        assertEquals(32, key.size)
        // Order of the key ids must not matter: the salt sorts them.
        assertTrue(key.contentEquals(SealedContent.deriveContentKey(machineKeyId, deviceKeyId, z)))
    }

    @Test
    fun `opens a payload sealed by the machine`() {
        val key = SealedContent.deriveContentKey(deviceKeyId, machineKeyId, z)
        assertEquals(plain, SealedContent.open(key, sealed, "prompt.open", "PROMPT1"))
    }

    @Test
    fun `re-seals to the same ciphertext with the same nonce`() {
        val key = SealedContent.deriveContentKey(machineKeyId, deviceKeyId, z)
        val nonce = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).decode(sealed.nonce)
        assertEquals(sealed, SealedContent.seal(key, machineKeyId, plain, "prompt.open", "PROMPT1", nonce))
    }

    @Test
    fun `a different type, id or sender fails authentication instead of returning text`() {
        val key = SealedContent.deriveContentKey(deviceKeyId, machineKeyId, z)
        assertNull(SealedContent.open(key, sealed, "user.message", "PROMPT1"))
        assertNull(SealedContent.open(key, sealed, "prompt.open", "OTHER"))
        // A sender key id swapped inside the sealed value must not authenticate either.
        assertNull(SealedContent.open(key, sealed.copy(keyId = deviceKeyId), "prompt.open", "PROMPT1"))
    }

    @Test
    fun `plain v1 text passes through and malformed sealed values are discarded`() {
        val key = SealedContent.deriveContentKey(deviceKeyId, machineKeyId, z)
        assertEquals("texto en claro", SealedContent.open(key, SealedContent.Field.Clear("texto en claro"), "prompt.open", "PROMPT1"))
        assertNull(SealedContent.open(key, sealed.copy(nonce = "AAAA"), "prompt.open", "PROMPT1"))
        assertNull(SealedContent.open(key, sealed.copy(ciphertext = "AAAA"), "prompt.open", "PROMPT1"))
    }

    @Test
    fun `hkdf matches the rfc 5869 test case 1`() {
        val ikm = ByteArray(22) { 0x0b }
        val salt = ByteArray(13) { it.toByte() }
        val info = ByteArray(10) { (0xf0 + it).toByte() }
        val okm = HkdfSha256.derive(ikm, salt, info, 42)
        val expected = "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"
        assertEquals(expected, okm.joinToString("") { "%02x".format(it) })
    }
}
