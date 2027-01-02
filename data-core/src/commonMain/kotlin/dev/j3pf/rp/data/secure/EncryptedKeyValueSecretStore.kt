package dev.j3pf.rp.data.secure

import dev.j3pf.rp.data.crypto.Aes256Gcm
import dev.j3pf.rp.data.crypto.AesGcmSecureCrypto
import dev.j3pf.rp.data.crypto.DEVICE_KEY_TAG
import dev.j3pf.rp.data.crypto.DeviceKeyStore
import dev.j3pf.rp.data.crypto.MachinePinStore
import dev.j3pf.rp.data.crypto.platformSecureRandom
import dev.j3pf.rp.data.ports.SecretStore
import dev.j3pf.rp.data.ports.SecureCrypto
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.protocol.obj
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.random.Random

/**
 * Signals a transient secure-storage error (for example, a locked iOS Keychain returning
 * `errSecInteractionNotAllowed` or a failed Keychain write) that must abort the operation without
 * regenerating or wiping persisted key material.
 */
class TransientSecretStoreException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/**
 * Read outcome from [SecretKeyValueBacking] distinguishing absent entries from transient
 * storage errors (such as a locked iOS Keychain returning `errSecInteractionNotAllowed`).
 */
sealed interface SecretReadResult {
    data class Found(
        val value: String,
    ) : SecretReadResult

    data object NotFound : SecretReadResult

    data class TransientError(
        val cause: Throwable? = null,
    ) : SecretReadResult
}

/**
 * Key-value storage abstraction for [EncryptedKeyValueSecretStore] (backed by Keychain on iOS or
 * in-memory/test storage in common tests).
 */
interface SecretKeyValueBacking {
    fun getString(key: String): String?

    fun read(key: String): SecretReadResult =
        try {
            when (val value = getString(key)) {
                null -> SecretReadResult.NotFound
                EncryptedKeyValueSecretStore.TRANSIENT_READ_ERROR_SENTINEL -> SecretReadResult.TransientError()
                else -> SecretReadResult.Found(value)
            }
        } catch (t: Throwable) {
            SecretReadResult.TransientError(t)
        }

    fun putString(
        key: String,
        value: String,
    )

    fun remove(key: String)

    fun clear()
}

/**
 * In-memory [SecretKeyValueBacking] implementation for common tests and unsigned fallback.
 */
class InMemorySecretKeyValueBacking : SecretKeyValueBacking {
    @Volatile
    private var map: Map<String, String> = emptyMap()

    override fun getString(key: String): String? = map[key]

    override fun putString(
        key: String,
        value: String,
    ) {
        map = map + (key to value)
    }

    override fun remove(key: String) {
        map = map - key
    }

    override fun clear() {
        map = emptyMap()
    }
}

/**
 * Optional [SecureCrypto] extension allowing callers (such as [EncryptedKeyValueSecretStore])
 * to zeroize in-memory key material on logout or master-key reset without depending on concrete
 * platform cipher classes.
 */
interface ClearableSecureCrypto : SecureCrypto {
    fun clear()
}

/**
 * Platform-neutral [SecretStore] implementation that encrypts each [Session] field with
 * field-scoped AEAD associated data (`relayId`, `relayUrl`, `relayName`, `deviceId`,
 * `deviceToken`, `pushKey`) via [SecureCrypto] and persists the ciphertext in [backing]
 * (O1 Move 3, S18).
 *
 * When a 32-byte master key is managed in [backing] (e.g. iOS Keychain `kSecClassGenericPassword`
 * under the S12 `keychain-access-groups` entitlement), [onPushKeyChanged] also mirrors the active
 * `pushKey` to the shared NSE keychain slot so the Notification Service Extension can decrypt
 * incoming `{k, n, c}` APNs envelopes.
 */
@OptIn(ExperimentalEncodingApi::class)
class EncryptedKeyValueSecretStore(
    private val backing: SecretKeyValueBacking,
    private val accessGroup: String? = null,
    private val random: Random = platformSecureRandom(),
    private val onPushKeyChanged: (pushKey: String?, accessGroup: String?) -> Unit = { _, _ -> },
    private val cryptoFactory: (masterKey: ByteArray) -> SecureCrypto = { masterKey ->
        AesGcmSecureCrypto(masterKey, random)
    },
) : SecretStore,
    DeviceKeyStore,
    MachinePinStore {
    @Volatile
    private var cachedCrypto: SecureCrypto? = null

    @Volatile
    private var lastLoadTransientError: Boolean = false

    private fun clearCachedCrypto() {
        val prev = cachedCrypto
        cachedCrypto = null
        when (prev) {
            is ClearableSecureCrypto -> prev.clear()
            is AesGcmSecureCrypto -> prev.clear()
        }
    }

    private fun getOrCreateCrypto(): SecureCrypto {
        cachedCrypto?.let { return it }
        val masterKey =
            when (val res = backing.read(K_MASTER_KEY)) {
                is SecretReadResult.TransientError ->
                    throw TransientSecretStoreException("Transient error reading master key", res.cause)
                is SecretReadResult.Found ->
                    runCatching { Base64.decode(res.value) }
                        .getOrNull()
                        ?.takeIf { bytes -> bytes.size == Aes256Gcm.KEY_BYTES }
                        ?: run {
                            // Master key ciphertext/value is confirmed corrupt: clear dependent ciphertexts before replacing.
                            clearDependentCiphertexts()
                            random.nextBytes(Aes256Gcm.KEY_BYTES).also { generated ->
                                backing.putString(K_MASTER_KEY, Base64.encode(generated))
                            }
                        }
                SecretReadResult.NotFound ->
                    random.nextBytes(Aes256Gcm.KEY_BYTES).also { generated ->
                        backing.putString(K_MASTER_KEY, Base64.encode(generated))
                    }
            }
        return cryptoFactory(masterKey).also { cachedCrypto = it }
    }

    @Volatile
    private var loadedFromLegacy: Boolean = false

    private fun isMasterKeyConfirmedCorrupt(): Boolean =
        when (val res = backing.read(K_MASTER_KEY)) {
            is SecretReadResult.Found ->
                runCatching { Base64.decode(res.value) }
                    .getOrNull()
                    ?.let { bytes -> bytes.size != Aes256Gcm.KEY_BYTES }
                    ?: true
            else -> false
        }

    private fun clearDependentCiphertexts() {
        loadedFromLegacy = false
        backing.remove(K_SESSION_V2)
        SESSION_KEYS.forEach { backing.remove(it) }
        backing.remove(DEVICE_KEY_TAG)
        backing.remove(K_MACHINE_PINS)
    }

    private fun resetCorruptedMasterKey() {
        clearCachedCrypto()
        clearDependentCiphertexts()
        backing.remove(K_MASTER_KEY)
    }

    private fun clearEncryptedSessionEntries() {
        loadedFromLegacy = false
        backing.remove(K_SESSION_V2)
        SESSION_KEYS.forEach { backing.remove(it) }
    }

    private val _session: MutableStateFlow<Session?> = MutableStateFlow(load())
    override val session: StateFlow<Session?> = _session.asStateFlow()

    override fun current(): Session? = _session.value

    override fun reloadIfNeeded(): Session? {
        _session.value?.let { return it }
        if (!lastLoadTransientError) return null
        val loaded = load()
        if (loaded != null) {
            _session.value = loaded
        }
        return loaded
    }

    override fun save(session: Session) {
        runCatching { writeEncryptedSession(session) }
            .recoverCatching { err ->
                if (err is TransientSecretStoreException) throw err
                if (!isMasterKeyConfirmedCorrupt()) throw err
                resetCorruptedMasterKey()
                writeEncryptedSession(session)
            }.getOrThrow()
        lastLoadTransientError = false
        onPushKeyChanged(session.pushKey, accessGroup)
        _session.value = session
    }

    private fun writeEncryptedSession(session: Session) {
        val crypto = getOrCreateCrypto()
        backing.putString(K_SESSION_V2, crypto.encrypt(K_SESSION_V2, encodeSessionJson(session)))
        if (loadedFromLegacy) {
            SESSION_KEYS.forEach { runCatching { backing.remove(it) } }
            loadedFromLegacy = false
        }
    }

    /** Par E2E del dispositivo (PROTOCOLO-V2 §1): cifrado con la misma clave maestra que el token. */
    override fun readDeviceKey(tag: String): String? =
        when (val res = backing.read(tag)) {
            is SecretReadResult.TransientError ->
                throw TransientSecretStoreException("Transient error reading device key", res.cause)
            SecretReadResult.NotFound -> null
            is SecretReadResult.Found ->
                when (val masterResult = loadExistingCrypto()) {
                    MasterKeyRead.TransientError ->
                        throw TransientSecretStoreException("Transient error reading master key for device key")
                    MasterKeyRead.CorruptedOrMissing ->
                        throw TransientSecretStoreException(
                            "Master key missing or corrupted while persisted device key ciphertext exists",
                        )
                    is MasterKeyRead.Ready -> {
                        val decrypted =
                            try {
                                decryptValue(masterResult.crypto, tag, res.value)
                            } catch (err: TransientSecretStoreException) {
                                throw err
                            } catch (err: Throwable) {
                                throw TransientSecretStoreException("Failed to decrypt persisted device key", err)
                            }
                        decrypted ?: throw TransientSecretStoreException("Failed to decrypt persisted device key")
                    }
                }
        }

    override fun writeDeviceKey(
        tag: String,
        value: String,
    ) {
        val crypto = getOrCreateCrypto()
        backing.putString(tag, crypto.encrypt(tag, value))
    }

    override fun loadMachinePins(): Map<String, String> =
        when (val res = backing.read(K_MACHINE_PINS)) {
            SecretReadResult.NotFound -> emptyMap()
            is SecretReadResult.TransientError ->
                throw TransientSecretStoreException("Transient error reading machine pins", res.cause)
            is SecretReadResult.Found -> {
                val crypto =
                    when (val masterResult = loadExistingCrypto()) {
                        is MasterKeyRead.Ready -> masterResult.crypto
                        MasterKeyRead.TransientError ->
                            throw TransientSecretStoreException("Transient error reading master key for machine pins")
                        MasterKeyRead.CorruptedOrMissing -> return emptyMap()
                    }
                val plain =
                    try {
                        decryptValue(crypto, K_MACHINE_PINS, res.value)
                    } catch (err: TransientSecretStoreException) {
                        throw err
                    } catch (_: Throwable) {
                        null
                    } ?: return emptyMap()
                val obj = runCatching { RpJson.parseToJsonElement(plain).obj() }.getOrNull() ?: return emptyMap()
                buildMap {
                    obj.forEach { (machineId, elem) ->
                        val keyId =
                            (elem as? JsonPrimitive)
                                ?.takeIf { it.isString }
                                ?.content
                                ?.trim()
                                .orEmpty()
                        if (machineId.isNotBlank() && keyId.isNotEmpty()) {
                            put(machineId, keyId)
                        }
                    }
                }
            }
        }

    override fun saveMachinePins(pins: Map<String, String>) {
        if (pins.isEmpty()) {
            backing.remove(K_MACHINE_PINS)
            return
        }
        val crypto = getOrCreateCrypto()
        val json =
            buildJsonObject {
                pins.forEach { (machineId, keyId) ->
                    if (machineId.isNotBlank() && keyId.isNotBlank()) {
                        put(machineId, keyId)
                    }
                }
            }.toString()
        backing.putString(K_MACHINE_PINS, crypto.encrypt(K_MACHINE_PINS, json))
    }

    override fun clearMachinePins() {
        backing.remove(K_MACHINE_PINS)
    }

    override fun clear() {
        when (val res = backing.read(K_MASTER_KEY)) {
            is SecretReadResult.TransientError ->
                throw TransientSecretStoreException("Transient error reading master key during clear", res.cause)
            is SecretReadResult.Found, SecretReadResult.NotFound -> Unit
        }
        clearCachedCrypto()
        loadedFromLegacy = false
        lastLoadTransientError = false
        // Delete explicit non-master keys without touching K_MASTER_KEY or invoking backing.clear().
        EXPLICIT_NON_MASTER_KEYS.forEach { backing.remove(it) }
        onPushKeyChanged(null, accessGroup)
        _session.value = null
    }

    override fun newRelayId(): String {
        val bytes = random.nextBytes(8)
        val sb = StringBuilder(16)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX_DIGITS[v ushr 4])
            sb.append(HEX_DIGITS[v and 0x0F])
        }
        return sb.toString()
    }

    private fun load(): Session? {
        lastLoadTransientError = false
        val loaded =
            when (val v2Res = backing.read(K_SESSION_V2)) {
                is SecretReadResult.TransientError -> {
                    lastLoadTransientError = true
                    null
                }
                is SecretReadResult.Found -> loadV2(v2Res.value)
                SecretReadResult.NotFound -> loadLegacy()
            }
        if (loaded != null) {
            runCatching { onPushKeyChanged(loaded.pushKey, accessGroup) }
        }
        return loaded
    }

    private fun loadV2(rawCiphertext: String): Session? {
        val crypto =
            when (val masterResult = loadExistingCrypto()) {
                is MasterKeyRead.Ready -> masterResult.crypto
                MasterKeyRead.TransientError -> {
                    lastLoadTransientError = true
                    return null
                }
                MasterKeyRead.CorruptedOrMissing -> {
                    runCatching { clearEncryptedSessionEntries() }
                    return null
                }
            }
        return try {
            val decrypted = crypto.decrypt(K_SESSION_V2, rawCiphertext)
            val parsed = decrypted?.let(::decodeSessionJson)
            if (parsed == null) {
                runCatching { clearEncryptedSessionEntries() }
                null
            } else {
                loadedFromLegacy = false
                parsed
            }
        } catch (_: TransientSecretStoreException) {
            lastLoadTransientError = true
            null
        } catch (_: IllegalArgumentException) {
            runCatching { clearEncryptedSessionEntries() }
            null
        } catch (_: Throwable) {
            runCatching { clearEncryptedSessionEntries() }
            null
        }
    }

    private fun loadLegacy(): Session? {
        val rawEntries = mutableMapOf<String, String?>()
        for (key in SESSION_KEYS) {
            when (val res = backing.read(key)) {
                is SecretReadResult.Found -> rawEntries[key] = res.value
                SecretReadResult.NotFound -> rawEntries[key] = null
                is SecretReadResult.TransientError -> {
                    lastLoadTransientError = true
                    return null
                }
            }
        }
        val hasStoredEntries = rawEntries.values.any { it != null }
        if (!hasStoredEntries) return null

        val crypto =
            when (val masterResult = loadExistingCrypto()) {
                is MasterKeyRead.Ready -> masterResult.crypto
                MasterKeyRead.TransientError -> {
                    lastLoadTransientError = true
                    return null
                }
                MasterKeyRead.CorruptedOrMissing -> {
                    runCatching { clearEncryptedSessionEntries() }
                    return null
                }
            }

        return try {
            val relayId = decryptValue(crypto, K_RELAY_ID, rawEntries[K_RELAY_ID])
            val relayUrl = decryptValue(crypto, K_URL, rawEntries[K_URL])
            val relayNameRaw = rawEntries[K_NAME]
            val relayName =
                if (relayNameRaw == null) {
                    ""
                } else {
                    decryptValue(crypto, K_NAME, relayNameRaw) ?: run {
                        runCatching { clearEncryptedSessionEntries() }
                        return null
                    }
                }
            val deviceId = decryptValue(crypto, K_DEVICE_ID, rawEntries[K_DEVICE_ID])
            val deviceToken = decryptValue(crypto, K_TOKEN, rawEntries[K_TOKEN])
            val pushKey = decryptValue(crypto, K_PUSH_KEY, rawEntries[K_PUSH_KEY])
            if (relayId == null || relayUrl == null || deviceId == null || deviceToken == null || pushKey == null) {
                runCatching { clearEncryptedSessionEntries() }
                return null
            }
            val endpointKindRaw = rawEntries[K_ENDPOINT_KIND]
            val endpointKind =
                if (endpointKindRaw == null) {
                    Session.ENDPOINT_RELAY
                } else {
                    decryptValue(crypto, K_ENDPOINT_KIND, endpointKindRaw) ?: run {
                        runCatching { clearEncryptedSessionEntries() }
                        return null
                    }
                }
            val fingerprintRaw = rawEntries[K_FINGERPRINT]
            val fingerprint =
                if (fingerprintRaw == null) {
                    null
                } else {
                    (
                        decryptValue(crypto, K_FINGERPRINT, fingerprintRaw) ?: run {
                            runCatching { clearEncryptedSessionEntries() }
                            return null
                        }
                    ).takeIf { it.isNotBlank() }
                }
            loadedFromLegacy = true
            Session(
                relayId = relayId,
                relayUrl = relayUrl,
                relayName = relayName,
                deviceId = deviceId,
                deviceToken = deviceToken,
                pushKey = pushKey,
                // Sessions stored before v2 have neither field: they are plain relay pairings.
                endpointKind = endpointKind,
                fingerprint = fingerprint,
            )
        } catch (_: TransientSecretStoreException) {
            lastLoadTransientError = true
            null
        } catch (_: IllegalArgumentException) {
            runCatching { clearEncryptedSessionEntries() }
            null
        } catch (_: Throwable) {
            // Unexpected crypto corruption on already-read ciphertext; clear corrupted session fields.
            runCatching { clearEncryptedSessionEntries() }
            null
        }
    }

    private fun encodeSessionJson(session: Session): String =
        buildJsonObject {
            put(K_RELAY_ID, session.relayId)
            put(K_URL, session.relayUrl)
            put(K_NAME, session.relayName)
            put(K_DEVICE_ID, session.deviceId)
            put(K_TOKEN, session.deviceToken)
            put(K_PUSH_KEY, session.pushKey)
            put(K_ENDPOINT_KIND, session.endpointKind)
            session.fingerprint?.let { put(K_FINGERPRINT, it) }
        }.toString()

    private fun decodeSessionJson(rawJson: String): Session? {
        val obj = runCatching { RpJson.parseToJsonElement(rawJson).obj() }.getOrNull() ?: return null
        val relayId = obj.stringField(K_RELAY_ID) ?: return null
        val relayUrl = obj.stringField(K_URL) ?: return null
        val relayName = obj.stringField(K_NAME) ?: ""
        val deviceId = obj.stringField(K_DEVICE_ID) ?: return null
        val deviceToken = obj.stringField(K_TOKEN) ?: return null
        val pushKey = obj.stringField(K_PUSH_KEY) ?: return null
        // Sessions written before v2 carry neither field: they are plain relay pairings.
        val endpointKind = obj.stringField(K_ENDPOINT_KIND) ?: Session.ENDPOINT_RELAY
        val fingerprint = obj.stringField(K_FINGERPRINT)?.takeIf { it.isNotBlank() }
        return Session(
            relayId = relayId,
            relayUrl = relayUrl,
            relayName = relayName,
            deviceId = deviceId,
            deviceToken = deviceToken,
            pushKey = pushKey,
            endpointKind = endpointKind,
            fingerprint = fingerprint,
        )
    }

    private fun JsonObject.stringField(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private sealed interface MasterKeyRead {
        data class Ready(
            val crypto: SecureCrypto,
        ) : MasterKeyRead

        data object TransientError : MasterKeyRead

        data object CorruptedOrMissing : MasterKeyRead
    }

    private fun loadExistingCrypto(): MasterKeyRead {
        cachedCrypto?.let { return MasterKeyRead.Ready(it) }
        return when (val res = backing.read(K_MASTER_KEY)) {
            is SecretReadResult.TransientError -> MasterKeyRead.TransientError
            SecretReadResult.NotFound -> MasterKeyRead.CorruptedOrMissing
            is SecretReadResult.Found -> {
                val masterKey =
                    runCatching { Base64.decode(res.value) }
                        .getOrNull()
                        ?.takeIf { bytes -> bytes.size == Aes256Gcm.KEY_BYTES }
                        ?: return MasterKeyRead.CorruptedOrMissing
                val crypto = cryptoFactory(masterKey).also { cachedCrypto = it }
                MasterKeyRead.Ready(crypto)
            }
        }
    }

    private fun decryptValue(
        crypto: SecureCrypto,
        key: String,
        raw: String?,
    ): String? {
        if (raw == null) return null
        return crypto.decrypt(key, raw)
    }

    companion object {
        const val K_MASTER_KEY = "rp_master_key"
        const val K_SESSION_V2 = "session_v2"
        const val K_RELAY_ID = "relayId"
        const val K_URL = "relayUrl"
        const val K_NAME = "relayName"
        const val K_DEVICE_ID = "deviceId"
        const val K_TOKEN = "deviceToken"
        const val K_PUSH_KEY = "pushKey"
        const val K_ENDPOINT_KIND = "endpointKind"
        const val K_FINGERPRINT = "fingerprint"
        const val K_NSE_PUSH_KEY = "rp_nse_push_key"
        const val K_MACHINE_PINS = "rp_machine_pins"
        const val TRANSIENT_READ_ERROR_SENTINEL = "__RP_TRANSIENT_KEYCHAIN_ERROR__"
        private val SESSION_KEYS =
            listOf(
                K_RELAY_ID,
                K_URL,
                K_NAME,
                K_DEVICE_ID,
                K_TOKEN,
                K_PUSH_KEY,
                K_ENDPOINT_KIND,
                K_FINGERPRINT,
            )
        private val EXPLICIT_NON_MASTER_KEYS =
            listOf(K_SESSION_V2) + SESSION_KEYS + listOf(DEVICE_KEY_TAG, K_MACHINE_PINS, K_NSE_PUSH_KEY)
        private const val HEX_DIGITS = "0123456789abcdef"
    }
}
