package dev.j3pf.rp.data.crypto

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Contenido sellado de extremo a extremo (PROTOCOLO-V2 §2-§3).
 *
 * Una sola clave `K` por par (dispositivo, máquina), derivada del secreto ECDH. El sentido y el mensaje
 * se atan con el AAD, no con claves distintas: reutilizar un cifrado en otro tipo, otro id o al revés
 * falla la autenticación y el mensaje se descarta.
 */
@OptIn(ExperimentalEncodingApi::class)
object SealedContent {
    /** `info` fija de la derivación; cambiarla invalida todas las claves existentes. */
    const val HKDF_INFO = "rp-e2e-v1"

    const val KEY_BYTES = 32
    private const val NONCE_BYTES = 12
    private val base64Url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

    /** Un campo que viaja en claro (v1) o sellado (v2). */
    sealed interface Field {
        data class Clear(
            val text: String,
        ) : Field

        data class Sealed(
            val keyId: String,
            val nonce: String,
            val ciphertext: String,
        ) : Field
    }

    /**
     * `K = HKDF-SHA256(ikm = ECDH, salt = SHA-256(keyIdA || keyIdB ordenados), info = "rp-e2e-v1", 32)`.
     *
     * La sal se calcula aquí para que ambos extremos no puedan discrepar en el orden.
     */
    fun deriveContentKey(
        ownKeyId: String,
        peerKeyId: String,
        sharedSecret: ByteArray,
    ): ByteArray {
        val ordered = if (ownKeyId <= peerKeyId) "$ownKeyId$peerKeyId" else "$peerKeyId$ownKeyId"
        val salt = Sha256.digest(ordered.encodeToByteArray())
        return HkdfSha256.derive(sharedSecret, salt, HKDF_INFO.encodeToByteArray(), KEY_BYTES)
    }

    /** AAD del contrato: `keyIdEmisor || 0x00 || t || 0x00 || (id ?? "")`. */
    fun aad(
        from: String,
        type: String,
        id: String? = null,
    ): ByteArray = ("$from\u0000$type\u0000${id ?: ""}").encodeToByteArray()

    fun seal(
        key: ByteArray,
        keyId: String,
        plaintext: String,
        type: String,
        id: String? = null,
        nonce: ByteArray = platformSecureRandom().nextBytes(NONCE_BYTES),
    ): Field.Sealed {
        val cipher = Aes256Gcm.encrypt(key, nonce, plaintext.encodeToByteArray(), aad(keyId, type, id))
        return Field.Sealed(
            keyId = keyId,
            nonce = base64Url.encode(nonce),
            ciphertext = base64Url.encode(cipher),
        )
    }

    /**
     * Abre un campo. El AAD se construye con el `keyId` que viaja **dentro** del propio valor sellado, así
     * que un emisor suplantado o un ciphertext movido a otro tipo/id falla la autenticación.
     *
     * Devuelve `null` en ese caso: el llamante descarta el mensaje, nunca muestra texto vacío como si fuera
     * bueno.
     */
    fun open(
        key: ByteArray,
        field: Field,
        type: String,
        id: String? = null,
    ): String? =
        when (field) {
            is Field.Clear -> field.text
            is Field.Sealed ->
                runCatching {
                    val nonce = base64Url.decode(field.nonce)
                    val cipher = base64Url.decode(field.ciphertext)
                    if (nonce.size != NONCE_BYTES || cipher.size < Aes256Gcm.TAG_BYTES) return null
                    Aes256Gcm.decrypt(key, nonce, cipher, aad(field.keyId, type, id))
                        ?.decodeToString(throwOnInvalidSequence = true)
                }.getOrNull()
        }
}
