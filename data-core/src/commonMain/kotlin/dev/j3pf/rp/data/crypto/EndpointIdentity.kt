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

    /** Huella de una clave pública SPKI DER en base64url, o `null` si el valor no es base64url válido. */
    fun keyIdOfPubkey(pubkeyBase64Url: String?): String? {
        val text = pubkeyBase64Url?.trim().orEmpty()
        if (text.isEmpty()) return null
        return runCatching { base64Url.encode(Sha256.digest(base64Url.decode(text))).take(KEY_ID_LENGTH) }.getOrNull()
    }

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
