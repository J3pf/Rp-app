package dev.j3pf.rp.data.crypto

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Identidad de un endpoint (PROTOCOLO-V2 §1, §7): la app calcula la huella de la clave pública que
 * anuncia la máquina y la compara con la que venía en el QR.
 *
 * `keyId` = primeros 22 caracteres de base64url(SHA-256(SPKI DER)). Es lo único que se pinta como
 * huella, y una discrepancia significa que el endpoint cambió de clave: se rechaza el emparejamiento.
 */
object EndpointIdentity {
    const val KEY_ID_LENGTH = 22

    @OptIn(ExperimentalEncodingApi::class)
    private val base64Url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

    /**
     * Huella de una clave pública P-256 SPKI DER (91 bytes) en base64url estricto (sin espacios),
     * o `null` si el valor no es una clave P-256 SPKI válida.
     */
    fun keyIdOfPubkey(pubkeyBase64Url: String?): String? {
        val text = pubkeyBase64Url ?: return null
        if (P256.publicPointFromSpkiBase64Url(text) == null) return null
        val spki = runCatching { base64Url.decode(text) }.getOrNull() ?: return null
        return base64Url.encode(Sha256.digest(spki)).take(KEY_ID_LENGTH)
    }

    /** True when [value] matches the canonical 22-character unpadded base64url `keyId` format. */
    fun isValidKeyId(value: String?): Boolean =
        value != null && value.length == KEY_ID_LENGTH && P256.isStrictBase64Url(value)

    /**
     * `true` sólo si hay huella fijada y la clave observada la reproduce.
     * Sin huella no hay confianza: es la regla del modo directo (el QR trae `f`, no hay TOFU).
     */
    fun matchesPinned(
        pinnedKeyId: String?,
        pubkeyBase64Url: String?,
    ): Boolean {
        val pinned = pinnedKeyId?.trim().orEmpty()
        if (pinned.isEmpty()) return false
        return keyIdOfPubkey(pubkeyBase64Url) == pinned
    }
}
