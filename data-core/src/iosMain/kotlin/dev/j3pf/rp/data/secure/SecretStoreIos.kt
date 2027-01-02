package dev.j3pf.rp.data.secure

import dev.j3pf.rp.client.ws.RelayLock
import dev.j3pf.rp.data.crypto.AesGcmSecureCrypto
import dev.j3pf.rp.data.crypto.DeviceKeyStore
import dev.j3pf.rp.data.crypto.MachineKeyCache
import dev.j3pf.rp.data.crypto.MachinePinStore
import dev.j3pf.rp.data.ports.SecretStore
import dev.j3pf.rp.data.ports.SecureCrypto
import dev.j3pf.rp.protocol.RpJson
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSDataWritingAtomic
import platform.Foundation.NSDataWritingFileProtectionCompleteUntilFirstUserAuthentication
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileProtectionCompleteUntilFirstUserAuthentication
import platform.Foundation.NSFileProtectionKey
import platform.Foundation.NSLog
import platform.Foundation.NSMutableData
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask
import platform.Foundation.appendBytes
import platform.Foundation.dataWithCapacity
import platform.Foundation.dataWithContentsOfURL
import platform.Foundation.writeToURL
import kotlin.concurrent.Volatile

/**
 * Bridge for the Swift host (`iOSApp.swift`) to register a native `Security.framework`
 * (`kSecClassGenericPassword`) Keychain backing and shared-access-group `pushKey` mirror
 * (O1 Move 3, S12/S18).
 *
 * When running in headless unit tests before the Swift host registers its Keychain hook,
 * [SecretStoreIos] falls back to a volatile in-memory [InMemorySecretKeyValueBacking] so key
 * material and credentials are never written to unencrypted `NSUserDefaults` on disk (S18).
 */
object IosKeychainBridge {
    @Volatile
    var backingFactory: ((accessGroup: String?) -> SecretKeyValueBacking)? = null

    @Volatile
    var onPushKeyChanged: ((pushKey: String?, accessGroup: String?) -> Unit)? = null

    /** Optional diagnostic hook notified when [SecretStoreIos] falls back to volatile in-memory backing outside tests. */
    @Volatile
    var onVolatileBackingFallback: ((diagnostic: String) -> Unit)? = null
}

/**
 * Bridge for the Swift host (`iOSApp.swift`) to register an Apple `CryptoKit` (`AES.GCM`)
 * [SecureCrypto] implementation for [SecretStoreIos].
 *
 * Registered ciphers must preserve the exact wire format of [AesGcmSecureCrypto]:
 * Base64-encoded `nonce (12 bytes) || ciphertext || tag (16 bytes)` with AAD = UTF-8 bytes of the
 * field name. When unregistered (e.g. headless unit tests), [SecretStoreIos] falls back to
 * pure-Kotlin [AesGcmSecureCrypto].
 */
object IosNativeAeadBridge {
    @Volatile
    var cryptoFactory: ((masterKey: ByteArray) -> SecureCrypto)? = null
}

private class VolatileFallbackBacking(
    private val delegate: InMemorySecretKeyValueBacking = InMemorySecretKeyValueBacking(),
) : SecretKeyValueBacking by delegate

/**
 * iOS implementation of [SecretStore] (O1 Move 3, ADR 0003 §3).
 *
 * Receives [accessGroup] as a constructor parameter (e.g. resolved from `RPKeychainAccessGroup`
 * in Info.plist) and delegates field-scoped AES-256-GCM encryption to
 * [EncryptedKeyValueSecretStore] using [IosNativeAeadBridge] when registered or pure-Kotlin
 * [AesGcmSecureCrypto] as fallback. Backing implementations should signal transient Keychain errors
 * (such as `errSecInteractionNotAllowed` while locked) by returning
 * [SecretReadResult.TransientError], returning
 * [EncryptedKeyValueSecretStore.TRANSIENT_READ_ERROR_SENTINEL], or throwing so persisted sessions
 * are never wiped on transient read failures.
 */
@OptIn(ExperimentalForeignApi::class)
class SecretStoreIos(
    val accessGroup: String? = null,
    backing: SecretKeyValueBacking = resolveDefaultBacking(accessGroup),
    cryptoFactory: (masterKey: ByteArray) -> SecureCrypto = { masterKey ->
        IosNativeAeadBridge.cryptoFactory?.invoke(masterKey) ?: AesGcmSecureCrypto(masterKey)
    },
    private val defaults: NSUserDefaults = NSUserDefaults.standardUserDefaults,
) : SecretStore,
    DeviceKeyStore,
    MachineKeyCache,
    MachinePinStore {
    private val pubkeysLock = RelayLock()

    /** True when [SecretStoreIos] fell back to volatile in-memory backing because [IosKeychainBridge.backingFactory] was unregistered. */
    val isUsingVolatileInMemoryBacking: Boolean = backing is VolatileFallbackBacking

    /** Non-null diagnostic message when running on volatile in-memory fallback backing. */
    val volatileFallbackDiagnostic: String? =
        if (isUsingVolatileInMemoryBacking) VOLATILE_FALLBACK_MESSAGE else null

    init {
        if (isUsingVolatileInMemoryBacking && !isRunningUnderTests()) {
            NSLog("%@", VOLATILE_FALLBACK_MESSAGE)
            IosKeychainBridge.onVolatileBackingFallback?.invoke(VOLATILE_FALLBACK_MESSAGE)
        }
    }

    private val delegate =
        EncryptedKeyValueSecretStore(
            backing = backing,
            accessGroup = accessGroup,
            onPushKeyChanged = { pushKey, group ->
                IosKeychainBridge.onPushKeyChanged?.invoke(pushKey, group)
            },
            cryptoFactory = cryptoFactory,
        )

    override val session: StateFlow<Session?> get() = delegate.session

    override fun current(): Session? = delegate.current()

    override fun reloadIfNeeded(): Session? = delegate.reloadIfNeeded()

    override fun save(session: Session) = delegate.save(session)

    override fun clear() {
        delegate.clear()
        clearMachinePubkeys()
    }

    override fun newRelayId(): String = delegate.newRelayId()

    override fun readDeviceKey(tag: String): String? = delegate.readDeviceKey(tag)

    override fun writeDeviceKey(
        tag: String,
        value: String,
    ) = delegate.writeDeviceKey(tag, value)

    override fun loadMachinePins(): Map<String, String> = delegate.loadMachinePins()

    override fun saveMachinePins(pins: Map<String, String>) = delegate.saveMachinePins(pins)

    override fun clearMachinePins() = delegate.clearMachinePins()

    override fun loadMachinePubkeys(): Map<String, String> =
        pubkeysLock.withLock {
            val fromFile = readPubkeysFileLocked()?.let(::parsePubkeysJson)
            val legacyRaw = defaults.stringForKey(K_MACHINE_PUBKEYS)
            if (legacyRaw != null) {
                defaults.removeObjectForKey(K_MACHINE_PUBKEYS)
                if (fromFile == null) {
                    val migrated = parsePubkeysJson(legacyRaw)
                    if (migrated.isNotEmpty()) {
                        writePubkeysFileLocked(migrated)
                    }
                    return@withLock migrated
                }
            }
            fromFile ?: emptyMap()
        }

    override fun saveMachinePubkeys(pubkeys: Map<String, String>) {
        pubkeysLock.withLock {
            defaults.removeObjectForKey(K_MACHINE_PUBKEYS)
            if (pubkeys.isEmpty()) {
                deletePubkeysFileLocked()
                return@withLock
            }
            writePubkeysFileLocked(pubkeys)
        }
    }

    override fun clearMachinePubkeys() {
        pubkeysLock.withLock {
            defaults.removeObjectForKey(K_MACHINE_PUBKEYS)
            deletePubkeysFileLocked()
        }
    }

    private fun resolvePubkeysFileUrl(): NSURL? {
        val fm = NSFileManager.defaultManager
        val appSupport =
            fm.URLForDirectory(
                directory = NSApplicationSupportDirectory,
                inDomain = NSUserDomainMask,
                appropriateForURL = null,
                create = true,
                error = null,
            ) ?: return null
        appSupport.path?.let { dirPath ->
            fm.setAttributes(
                mapOf(NSFileProtectionKey to NSFileProtectionCompleteUntilFirstUserAuthentication),
                ofItemAtPath = dirPath,
                error = null,
            )
        }
        return appSupport.URLByAppendingPathComponent(MACHINE_PUBKEYS_FILE_NAME)
    }

    private fun readPubkeysFileLocked(): String? {
        val url = resolvePubkeysFileUrl() ?: return null
        val data = NSData.dataWithContentsOfURL(url) ?: return null
        val len = data.length.toInt()
        if (len <= 0) return null
        val ptr = data.bytes?.reinterpret<ByteVar>() ?: return null
        return runCatching { ptr.readBytes(len).decodeToString(throwOnInvalidSequence = true) }.getOrNull()
    }

    private fun writePubkeysFileLocked(pubkeys: Map<String, String>) {
        val url = resolvePubkeysFileUrl() ?: return
        val json =
            buildJsonObject {
                pubkeys.forEach { (id, pubkey) ->
                    if (id.isNotBlank() && pubkey.isNotBlank()) {
                        put(id, JsonPrimitive(pubkey))
                    }
                }
            }.toString()
        val encoded = json.encodeToByteArray()
        val data = NSMutableData.dataWithCapacity(encoded.size.toULong()) ?: return
        if (encoded.isNotEmpty()) {
            val count = encoded.size.toULong()
            encoded.usePinned { data.appendBytes(it.addressOf(0), count) }
        }
        val options = NSDataWritingAtomic or NSDataWritingFileProtectionCompleteUntilFirstUserAuthentication
        if (data.writeToURL(url, options = options, error = null)) {
            url.setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
            url.path?.let { path ->
                NSFileManager.defaultManager.setAttributes(
                    mapOf(NSFileProtectionKey to NSFileProtectionCompleteUntilFirstUserAuthentication),
                    ofItemAtPath = path,
                    error = null,
                )
            }
        }
    }

    private fun deletePubkeysFileLocked() {
        val url = resolvePubkeysFileUrl() ?: return
        url.path?.let { path ->
            runCatching { NSFileManager.defaultManager.removeItemAtPath(path, error = null) }
        }
    }

    private fun parsePubkeysJson(raw: String): Map<String, String> {
        val obj = runCatching { RpJson.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return emptyMap()
        return buildMap {
            obj.forEach { (id, elem) ->
                val pubkey =
                    (elem as? JsonPrimitive)
                        ?.takeIf { it.isString }
                        ?.content
                        ?.trim()
                        .orEmpty()
                if (id.isNotBlank() && pubkey.isNotEmpty()) {
                    put(id, pubkey)
                }
            }
        }
    }

    private companion object {
        const val K_MACHINE_PUBKEYS = "rp_machine_pubkeys"
        const val MACHINE_PUBKEYS_FILE_NAME = "rp_machine_pubkeys.json"
        const val VOLATILE_FALLBACK_MESSAGE =
            "SecretStoreIos: IosKeychainBridge.backingFactory is not registered; falling back to volatile in-memory storage (credentials will not persist)"

        fun resolveDefaultBacking(accessGroup: String?): SecretKeyValueBacking =
            IosKeychainBridge.backingFactory?.invoke(accessGroup) ?: VolatileFallbackBacking()

        fun isRunningUnderTests(): Boolean {
            val env = NSProcessInfo.processInfo.environment
            if (env["XCTestConfigurationFilePath"] != null || env["XCTestBundlePath"] != null) {
                return true
            }
            return NSBundle.mainBundle.bundleIdentifier == null
        }
    }
}
