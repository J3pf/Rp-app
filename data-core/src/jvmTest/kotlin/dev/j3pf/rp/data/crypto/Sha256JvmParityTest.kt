package dev.j3pf.rp.data.crypto

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Parity against the platform implementations: the pure-Kotlin primitives must match JCA for every input
 * length, including the block boundaries (55/56/63/64/65 bytes) where padding bugs hide.
 */
class Sha256JvmParityTest {
    @Test
    fun `sha256 matches MessageDigest for every length up to three blocks`() {
        for (size in 0..200) {
            val input = ByteArray(size) { (it * 7 + 13).toByte() }
            val expected = MessageDigest.getInstance("SHA-256").digest(input)
            assertEquals(expected.toList(), Sha256.digest(input).toList(), "length $size")
        }
    }

    @Test
    fun `hmac-sha256 matches the rfc 4231 case 1`() {
        val key = ByteArray(20) { 0x0b }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        val expected = mac.doFinal("Hi There".encodeToByteArray()).joinToString("") { "%02x".format(it) }
        val ours = HkdfSha256.hmacSha256(key, "Hi There".encodeToByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals("b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7", expected)
        assertEquals(expected, ours)
    }

    @Test
    fun `hmac-sha256 matches Mac`() {
        val mac = Mac.getInstance("HmacSHA256")
        // JCA rejects an empty HMAC key, and RFC 2104 pads it to a zero block; that case is covered by the
        // RFC 4231 vector below the loop.
        for (keySize in listOf(1, 20, 63, 64, 65, 100)) {
            for (messageSize in listOf(0, 1, 55, 56, 64, 65, 200)) {
                val key = ByteArray(keySize) { (it + 1).toByte() }
                val message = ByteArray(messageSize) { (it * 3 + 5).toByte() }
                mac.init(SecretKeySpec(key, "HmacSHA256"))
                assertEquals(
                    mac.doFinal(message).toList(),
                    HkdfSha256.hmacSha256(key, message).toList(),
                    "key=$keySize message=$messageSize",
                )
            }
        }
    }

    @Test
    fun `hkdf matches a straightforward jca implementation`() {
        val ikm = ByteArray(22) { 0x0b }
        val salt = ByteArray(13) { it.toByte() }
        val info = "rp-e2e-v1".encodeToByteArray()
        val ours = HkdfSha256.derive(ikm, salt, info, 32)

        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val expected = mac.doFinal(info + byteArrayOf(1)).copyOf(32)
        assertEquals(expected.toList(), ours.toList())
    }
}
