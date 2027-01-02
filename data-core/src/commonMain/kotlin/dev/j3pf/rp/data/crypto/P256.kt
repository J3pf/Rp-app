package dev.j3pf.rp.data.crypto

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Representación en el cable de una clave P-256 (PROTOCOLO-V2 §1).
 *
 * El punto sin comprimir (65 bytes) es lo que produce el ECDH de plataforma; el sobre SPKI DER es lo que
 * viaja y lo que se hashea para la huella. Este objeto es la única traducción entre ambos, en Kotlin puro:
 * el ECDH en sí es de plataforma (Keystore / CryptoKit), la forma del cable no.
 */
@OptIn(ExperimentalEncodingApi::class)
object P256 {
    const val POINT_BYTES = 65

    private val base64Url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

    /** Cabecera DER de un SPKI de P-256; sólo depende de la curva, así que es constante. */
    private val SPKI_PREFIX: ByteArray =
        byteArrayOf(
            0x30, 0x59, 0x30, 0x13, 0x06, 0x07, 0x2a, 0x86.toByte(), 0x48, 0xce.toByte(), 0x3d, 0x02, 0x01, 0x06, 0x08,
            0x2a, 0x86.toByte(), 0x48, 0xce.toByte(), 0x3d, 0x03, 0x01, 0x07, 0x03, 0x42, 0x00,
        )

    private const val SPKI_BYTES = 91

    /** Envuelve un punto sin comprimir en un SPKI DER, que es lo que se publica y se hashea. */
    fun spkiFromPublicPoint(publicPoint: ByteArray): ByteArray? {
        if (publicPoint.size != POINT_BYTES || publicPoint[0] != 0x04.toByte()) return null
        return SPKI_PREFIX + publicPoint
    }

    /** Extrae el punto sin comprimir de un SPKI DER, o `null` si no es una clave P-256 de esta forma. */
    fun publicPointFromSpki(spki: ByteArray): ByteArray? {
        if (spki.size != SPKI_BYTES || !spki.copyOfRange(0, SPKI_PREFIX.size).contentEquals(SPKI_PREFIX)) return null
        val point = spki.copyOfRange(SPKI_PREFIX.size, spki.size)
        return if (point[0] == 0x04.toByte()) point else null
    }

    fun encode(publicPoint: ByteArray): String = base64Url.encode(publicPoint)

    fun decode(text: String): ByteArray? = runCatching { base64Url.decode(text) }.getOrNull()

    /** Punto del par, ya en base64url: lo que se intercambia con la máquina. */
    fun publicPointToSpkiBase64Url(publicPoint: ByteArray): String? = spkiFromPublicPoint(publicPoint)?.let { base64Url.encode(it) }

    /** Punto de un par a partir de su SPKI base64url publicado (estricto, sin espacios ni padding). */
    fun publicPointFromSpkiBase64Url(pubkeyBase64Url: String): ByteArray? {
        if (!isStrictBase64Url(pubkeyBase64Url)) return null
        val spki = runCatching { base64Url.decode(pubkeyBase64Url) }.getOrNull() ?: return null
        val point = publicPointFromSpki(spki) ?: return null
        if (base64Url.encode(spki) != pubkeyBase64Url) return null
        return point
    }

    internal fun isStrictBase64Url(value: String): Boolean =
        value.isNotEmpty() &&
            value.all { ch ->
                ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '_'
            }
}
