package dev.j3pf.rp.data.crypto

import dev.j3pf.rp.data.ports.SecureCrypto
import dev.j3pf.rp.data.secure.SecretKeyValueBacking
import kotlin.concurrent.Volatile

/**
 * Guarda el par E2E del dispositivo en el almacén cifrado del propio dispositivo.
 *
 * El blob va cifrado con la misma clave maestra (Keystore / Keychain) que protege el token del dispositivo:
 * si ese almacén se pierde, se pierde el par y hay que re-emparejar, exactamente como el histórico cifrado.
 */
class EncryptedDeviceKeyStore(
    private val backing: SecretKeyValueBacking,
    private val crypto: SecureCrypto,
) : DeviceKeyStore {
    override fun readDeviceKey(tag: String): String? {
        val raw = backing.getString(tag) ?: return null
        return runCatching { crypto.decrypt(tag, raw) }.getOrNull()
    }

    override fun writeDeviceKey(
        tag: String,
        value: String,
    ) {
        backing.putString(tag, crypto.encrypt(tag, value))
    }
}

/**
 * Punto de instalación del cifrado de contenido en la app.
 *
 * El protocolo parsea sobres y no puede conocer claves, así que aquí se registra el resolutor: a partir
 * de este momento los campos sellados llegan a los repositorios ya descifrados, y el contenido que no se
 * puede abrir (sin clave del par, AAD que no cuadra) se queda como vino.
 *
 * Es idempotente y silencioso: sin par de claves la app sigue funcionando en claro.
 */
object E2eContentHub {
    @Volatile
    private var codec: E2eContent? = null

    fun current(): E2eContent? = codec

    /**
     * Capacidades que la app puede anunciar en `app.hello`. `enc1` sólo se anuncia cuando hay una
     * identidad E2E instalada: si el codec no existe, la app no puede abrir contenido sellado y
     * anunciarlo la convertiría en un par que promete lo que no cumple.
     */
    fun advertisedCaps(): List<String>? = if (codec == null) null else listOf(CAP_ENC)

    /** Capacidad que habilita el contenido sellado (PROTOCOLO-V2 §6). */
    const val CAP_ENC = "enc1"

    fun install(
        store: DeviceKeyStore,
        pinnedFingerprint: () -> String? = { null },
    ): E2eContent? {
        val identity = loadOrCreateDeviceIdentity(store) ?: return null
        val installed = E2eContent(identity, pinnedFingerprint = pinnedFingerprint)
        codec = installed
        return installed
    }

    /**
     * Observa un cuerpo y descifra sus campos. La misma llamada alimenta el directorio de claves de las
     * máquinas (los resúmenes traen su `pubkey`), así que no hace falta una segunda pasada ni un almacén
     * aparte: el primer `machines.update` habilita el descifrado siguiente.
     */
    fun resolve(
        type: String,
        body: kotlinx.serialization.json.JsonObject,
        id: String? = null,
    ): kotlinx.serialization.json.JsonObject {
        val active = codec ?: return body
        active.observe(type, body)
        return active.unsealEnvelope(type, body, id)
    }

    fun reset() {
        codec = null
    }
}
