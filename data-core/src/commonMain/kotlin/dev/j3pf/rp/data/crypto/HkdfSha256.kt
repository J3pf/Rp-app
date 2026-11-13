package dev.j3pf.rp.data.crypto

/**
 * HKDF-SHA256 (RFC 5869) en Kotlin puro, sobre [Sha256].
 *
 * Es la pieza que convierte el secreto compartido de un ECDH en la clave de contenido del par
 * (PROTOCOLO-V2 §2). El ECDH en sí es de plataforma (Keystore / CryptoKit); aquí no hay curva propia.
 */
object HkdfSha256 {
    /**
     * Deriva [length] bytes.
     *
     * @param ikm material de entrada (el secreto ECDH).
     * @param salt sal de la derivación (aquí `SHA-256(keyIdA || keyIdB)` ordenados).
     * @param info etiqueta del protocolo; cambiarla invalida todas las claves existentes.
     */
    fun derive(
        ikm: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        length: Int,
    ): ByteArray {
        require(length in 1..(255 * Sha256.DIGEST_BYTES)) { "HKDF length out of range: $length" }
        val prk = extract(salt, ikm)
        val out = ByteArray(length)
        var previous = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val input = previous + info + byteArrayOf(counter.toByte())
            previous = hmacSha256(prk, input)
            val take = minOf(previous.size, length - offset)
            previous.copyInto(out, offset, 0, take)
            offset += take
            counter += 1
        }
        return out
    }

    private fun extract(
        salt: ByteArray,
        ikm: ByteArray,
    ): ByteArray {
        // RFC 5869 §2.2: with an empty salt, HMAC's key is a zero block of the hash length.
        val key = if (salt.isEmpty()) ByteArray(Sha256.DIGEST_BYTES) else salt
        return hmacSha256(key, ikm)
    }

    /** HMAC-SHA256 (RFC 2104) built on [Sha256]; only used with the HKDF shapes above. */
    fun hmacSha256(
        key: ByteArray,
        message: ByteArray,
    ): ByteArray {
        val blockSize = 64
        val normalized = if (key.size > blockSize) Sha256.digest(key) else key
        val padded = ByteArray(blockSize)
        normalized.copyInto(padded)
        val inner = ByteArray(blockSize)
        val outer = ByteArray(blockSize)
        for (i in 0 until blockSize) {
            inner[i] = (padded[i].toInt() xor 0x36).toByte()
            outer[i] = (padded[i].toInt() xor 0x5c).toByte()
        }
        return Sha256.digest(outer + Sha256.digest(inner + message))
    }
}
