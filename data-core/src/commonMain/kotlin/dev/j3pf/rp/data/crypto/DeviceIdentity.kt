package dev.j3pf.rp.data.crypto

/**
 * Identidad E2E del dispositivo (PROTOCOLO-V2 §1): un par P-256 cuya privada nunca sale de la plataforma.
 *
 * El blob privado es opaco para este módulo: lo produce y lo consume el `actual` de cada plataforma
 * (JCA en Android/JVM, `Security.framework` en iOS). El ECDH es de plataforma a propósito: esa fue la
 * razón de elegir P-256 (Keystore y CryptoKit lo soportan) en vez de una curva implementada aquí.
 */
interface DeviceIdentity {
    /** Punto sin comprimir (65 bytes). */
    val publicPoint: ByteArray

    /** SPKI DER en base64url: lo que ve la máquina. */
    val pubkeyBase64Url: String

    /** Huella de 22 caracteres que va en el QR y con la que se fija la clave. */
    val keyId: String

    /** `Z` del ECDH con la clave pública publicada del par, o `null` si la clave no sirve. */
    fun sharedSecret(peerPubkeyBase64Url: String): ByteArray?
}

/** Par recién generado por la plataforma. */
class PlatformKeyPair(
    val privateBlob: ByteArray,
    val publicPoint: ByteArray,
)

/** ECDH P-256 del sistema operativo. */
expect object PlatformEcdh {
    fun generate(): PlatformKeyPair?

    fun sharedSecret(
        privateBlob: ByteArray,
        peerPublicPoint: ByteArray,
    ): ByteArray?
}

/**
 * Lo que se guarda en disco: punto público y blob privado, ambos en base64url.
 *
 * El punto se guarda junto a la privada porque en iOS no se puede recalcular desde ella; quien persiste
 * este texto (prefs cifradas en Android, Keychain en iOS) es responsable de protegerlo en reposo.
 */
class DeviceKeyRecord(
    val privateBlob: ByteArray,
    val publicPoint: ByteArray,
) {
    fun encode(): String = "${P256.encode(publicPoint)}.${P256.encode(privateBlob)}"

    companion object {
        fun decode(text: String): DeviceKeyRecord? {
            val parts = text.split('.')
            if (parts.size != 2) return null
            val publicPoint = P256.decode(parts[0]) ?: return null
            val privateBlob = P256.decode(parts[1]) ?: return null
            if (publicPoint.size != P256.POINT_BYTES || privateBlob.isEmpty()) return null
            return DeviceKeyRecord(privateBlob, publicPoint)
        }
    }
}

/** Dónde vive el par: el almacén cifrado del dispositivo (prefs cifradas o Keychain). */
interface DeviceKeyStore {
    fun readDeviceKey(tag: String): String?

    fun writeDeviceKey(
        tag: String,
        value: String,
    )
}

/** Implementación de [DeviceIdentity] sobre el par que da la plataforma. */
class PlatformDeviceIdentity internal constructor(
    private val record: DeviceKeyRecord,
    override val pubkeyBase64Url: String,
    override val keyId: String,
) : DeviceIdentity {
    override val publicPoint: ByteArray get() = record.publicPoint

    override fun sharedSecret(peerPubkeyBase64Url: String): ByteArray? {
        val point = P256.publicPointFromSpkiBase64Url(peerPubkeyBase64Url) ?: return null
        return PlatformEcdh.sharedSecret(record.privateBlob, point)
    }
}

const val DEVICE_KEY_TAG = "rp_device_e2e"

/**
 * Carga la identidad del dispositivo, creándola la primera vez.
 *
 * Devuelve `null` cuando la plataforma no puede generar o leer un par: la app sigue funcionando en claro
 * (exactamente como un cliente v1) y nunca se cae por no tener cifrado.
 */
fun loadOrCreateDeviceIdentity(
    store: DeviceKeyStore,
    tag: String = DEVICE_KEY_TAG,
): DeviceIdentity? {
    val existing =
        try {
            store.readDeviceKey(tag)
        } catch (_: Throwable) {
            // Abort without rotating/overwriting the persisted keypair on transient Keystore/Keychain errors.
            return null
        }
    existing?.let { stored -> identityFrom(DeviceKeyRecord.decode(stored))?.let { return it } }

    val generated = PlatformEcdh.generate() ?: return null
    val record = DeviceKeyRecord(generated.privateBlob, generated.publicPoint)
    val identity =
        identityFrom(record) ?: run {
            generated.privateBlob.fill(0)
            return null
        }
    return try {
        store.writeDeviceKey(tag, record.encode())
        identity
    } catch (_: Throwable) {
        generated.privateBlob.fill(0)
        null
    }
}

/** Identidad a partir de un par ya decodificado, o `null` si el punto no es P-256 válido. */
fun identityFrom(record: DeviceKeyRecord?): DeviceIdentity? {
    if (record == null) return null
    val pubkey = P256.publicPointToSpkiBase64Url(record.publicPoint) ?: return null
    val keyId = EndpointIdentity.keyIdOfPubkey(pubkey) ?: return null
    return PlatformDeviceIdentity(record, pubkey, keyId)
}
