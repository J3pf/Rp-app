package dev.j3pf.rp.ui.shared

import dev.j3pf.rp.client.http.UrlSessionRelayTransport
import dev.j3pf.rp.client.session.ApplePushRegistration
import dev.j3pf.rp.client.session.SessionPushPlatform
import dev.j3pf.rp.client.ws.ReconnectingSocketPolicy
import dev.j3pf.rp.client.ws.RelayLock
import dev.j3pf.rp.client.ws.UrlSessionSocketDriver
import dev.j3pf.rp.data.crypto.Aes256Gcm
import dev.j3pf.rp.data.crypto.DEVICE_KEY_TAG
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.db.ChatPersistenceStorageKeys
import dev.j3pf.rp.data.db.KeyValueAgentSeenStore
import dev.j3pf.rp.data.db.KeyValueChatQueueStore
import dev.j3pf.rp.data.db.KeyValueDraftStore
import dev.j3pf.rp.data.db.KeyValueHeldDraftStore
import dev.j3pf.rp.data.net.WsReply
import dev.j3pf.rp.data.net.isRfc1918PrivateIpv4
import dev.j3pf.rp.data.ports.BiometricAuthResult
import dev.j3pf.rp.data.ports.BiometricAuthorizer
import dev.j3pf.rp.data.ports.NetworkMonitor
import dev.j3pf.rp.data.ports.NetworkObserver
import dev.j3pf.rp.data.secure.ClearableSecureCrypto
import dev.j3pf.rp.data.secure.EncryptedKeyValueSecretStore
import dev.j3pf.rp.data.secure.IosKeychainBridge
import dev.j3pf.rp.data.secure.IosNativeAeadBridge
import dev.j3pf.rp.data.secure.SecretKeyValueBacking
import dev.j3pf.rp.data.secure.SecretStoreIos
import dev.j3pf.rp.data.secure.TransientSecretStoreException
import dev.j3pf.rp.data.settings.SettingsKeys
import dev.j3pf.rp.protocol.HostFileExportResult
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.ui.nav.ChatRoute
import dev.j3pf.rp.ui.push.IosPushRegistrationBridge
import dev.j3pf.rp.ui.util.ContinuousMonotonicTimeSource
import dev.j3pf.rp.ui.util.continuousMonotonicMillis
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSDataWritingAtomic
import platform.Foundation.NSDataWritingFileProtectionCompleteUntilFirstUserAuthentication
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileProtectionCompleteUntilFirstUserAuthentication
import platform.Foundation.NSFileProtectionKey
import platform.Foundation.NSLog
import platform.Foundation.NSMutableData
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask
import platform.Foundation.appendBytes
import platform.Foundation.dataWithCapacity
import platform.Foundation.dataWithContentsOfURL
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.setValue
import platform.Foundation.writeToURL
import platform.LocalAuthentication.LAContext
import platform.LocalAuthentication.LAPolicyDeviceOwnerAuthentication
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.UIDevice
import platform.UIKit.UIPasteboard
import platform.UIKit.UIPasteboardOptionExpirationDate
import platform.UIKit.UIPasteboardOptionLocalOnly
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.popoverPresentationController
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_queue_create
import kotlin.concurrent.Volatile
import kotlin.coroutines.resume
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Swift-facing bridge in `SharedUi` so `iOSApp.swift` can register native `Security.framework`
 * (`kSecClassGenericPassword`) callbacks into [IosKeychainBridge] without needing to export
 * `:data-core` symbols directly in the Objective-C framework header.
 */
object IosKeychainStoreBridge {
    private const val K_NSE_E2E_KEYS = "rp_nse_e2e_keys"
    private const val K_NSE_STRICT_E2E = "rp_nse_strict_e2e"
    private const val K_NSE_PINNED_FINGERPRINT = "rp_nse_pinned_fingerprint"
    private const val K_NSE_MACHINE_PINS = "rp_nse_machine_pins"
    private const val K_NSE_LEGACY_DEVICE_E2E = "rp_nse_device_e2e"
    private const val K_NSE_LEGACY_MACHINE_PUBKEYS = "rp_nse_machine_pubkeys"
    private const val K_NSE_MUTED_AGENTS = "rp_nse_muted_agents"
    private const val K_NSE_CRITICAL_ALWAYS = "rp_nse_critical_always"

    private val mapSerializer = MapSerializer(String.serializer(), String.serializer())

    @Volatile
    private var getHook: ((key: String, accessGroup: String?) -> String?)? = null

    @Volatile
    private var putHook: ((key: String, value: String, accessGroup: String?) -> Boolean)? = null

    @Volatile
    private var removeHook: ((key: String, accessGroup: String?) -> Unit)? = null

    @Volatile
    internal var nseAccessGroup: String? = null

    fun configure(
        onGet: (key: String, accessGroup: String?) -> String?,
        onPut: (key: String, value: String, accessGroup: String?) -> Boolean,
        onRemove: (key: String, accessGroup: String?) -> Unit,
    ) {
        getHook = onGet
        putHook = onPut
        removeHook = onRemove
        IosKeychainBridge.backingFactory = { group ->
            SwiftHookSecretBacking(group)
        }
        IosKeychainBridge.onPushKeyChanged = { pushKey, group ->
            val targetGroup = group ?: nseAccessGroup ?: IosAppScope.resolveSharedKeychainAccessGroup()
            if (pushKey != null) {
                putHook?.invoke(EncryptedKeyValueSecretStore.K_NSE_PUSH_KEY, pushKey, targetGroup)
            } else {
                clearNseSecrets(targetGroup)
            }
        }
    }

    internal fun putNsePushKey(
        pushKey: String,
        accessGroup: String?,
    ): Boolean = putHook?.invoke(EncryptedKeyValueSecretStore.K_NSE_PUSH_KEY, pushKey, accessGroup) == true

    internal fun putNseE2eKeys(
        derivedKeys: Map<String, String>,
        accessGroup: String?,
    ): Boolean {
        if (derivedKeys.isEmpty()) {
            val remove = removeHook ?: return false
            remove.invoke(K_NSE_E2E_KEYS, accessGroup)
            return true
        }
        val encoded = RpJson.encodeToString(mapSerializer, derivedKeys)
        return putHook?.invoke(K_NSE_E2E_KEYS, encoded, accessGroup) == true
    }

    internal fun putNseStrictE2e(
        strictE2e: Boolean,
        accessGroup: String?,
    ): Boolean = putHook?.invoke(K_NSE_STRICT_E2E, if (strictE2e) "1" else "0", accessGroup) == true

    internal fun putNsePinnedFingerprint(
        fingerprint: String?,
        accessGroup: String?,
    ): Boolean {
        val clean = fingerprint?.trim().orEmpty()
        if (clean.isEmpty()) {
            val remove = removeHook ?: return false
            remove.invoke(K_NSE_PINNED_FINGERPRINT, accessGroup)
            return true
        }
        return putHook?.invoke(K_NSE_PINNED_FINGERPRINT, clean, accessGroup) == true
    }

    internal fun putNseMachinePins(
        machinePins: Map<String, String>,
        accessGroup: String?,
    ): Boolean {
        if (machinePins.isEmpty()) {
            val remove = removeHook ?: return false
            remove.invoke(K_NSE_MACHINE_PINS, accessGroup)
            return true
        }
        val encoded = RpJson.encodeToString(mapSerializer, machinePins)
        return putHook?.invoke(K_NSE_MACHINE_PINS, encoded, accessGroup) == true
    }

    internal fun removeLegacyNseE2eKeys(accessGroup: String?) {
        removeHook?.invoke(K_NSE_LEGACY_DEVICE_E2E, accessGroup)
        removeHook?.invoke(K_NSE_LEGACY_MACHINE_PUBKEYS, accessGroup)
    }

    internal fun clearNseSecrets(accessGroup: String?) {
        removeHook?.invoke(EncryptedKeyValueSecretStore.K_NSE_PUSH_KEY, accessGroup)
        removeHook?.invoke(K_NSE_E2E_KEYS, accessGroup)
        removeHook?.invoke(K_NSE_STRICT_E2E, accessGroup)
        removeHook?.invoke(K_NSE_PINNED_FINGERPRINT, accessGroup)
        removeHook?.invoke(K_NSE_MACHINE_PINS, accessGroup)
        removeLegacyNseE2eKeys(accessGroup)
    }

    internal fun putMutedAgents(
        mutedAgentsCsv: String,
        accessGroup: String?,
    ) {
        putHook?.invoke(K_NSE_MUTED_AGENTS, mutedAgentsCsv, accessGroup)
    }

    internal fun putCriticalAlways(
        criticalAlways: Boolean,
        accessGroup: String?,
    ) {
        putHook?.invoke(K_NSE_CRITICAL_ALWAYS, criticalAlways.toString(), accessGroup)
    }

    private class SwiftHookSecretBacking(
        private val accessGroup: String?,
    ) : SecretKeyValueBacking {
        private val knownKeys =
            listOf(
                EncryptedKeyValueSecretStore.K_MASTER_KEY,
                EncryptedKeyValueSecretStore.K_SESSION_V2,
                EncryptedKeyValueSecretStore.K_RELAY_ID,
                EncryptedKeyValueSecretStore.K_URL,
                EncryptedKeyValueSecretStore.K_NAME,
                EncryptedKeyValueSecretStore.K_DEVICE_ID,
                EncryptedKeyValueSecretStore.K_TOKEN,
                EncryptedKeyValueSecretStore.K_PUSH_KEY,
                EncryptedKeyValueSecretStore.K_ENDPOINT_KIND,
                EncryptedKeyValueSecretStore.K_FINGERPRINT,
                EncryptedKeyValueSecretStore.K_NSE_PUSH_KEY,
                EncryptedKeyValueSecretStore.K_MACHINE_PINS,
                DEVICE_KEY_TAG,
            )

        override fun getString(key: String): String? = getHook?.invoke(key, accessGroup)

        override fun putString(
            key: String,
            value: String,
        ) {
            val hook = putHook ?: return
            if (!hook.invoke(key, value, accessGroup)) {
                throw TransientSecretStoreException("Keychain write failed for key=$key")
            }
        }

        override fun remove(key: String) {
            removeHook?.invoke(key, accessGroup)
        }

        override fun clear() {
            knownKeys.forEach { removeHook?.invoke(it, accessGroup) }
        }
    }
}

/**
 * Swift-facing bridge in `SharedUi` so `iOSApp.swift` can register Apple `CryptoKit` (`AES.GCM`)
 * seal/open callbacks into [IosNativeAeadBridge] without needing to export `:data-core` symbols
 * directly in the Objective-C framework header.
 *
 * Callbacks exchange the 32-byte master key and combined ciphertext
 * (`nonce (12 bytes) || ciphertext || tag (16 bytes)`) as standard Base64 strings, with [aad]
 * passed as the UTF-8 field name string.
 */
@OptIn(ExperimentalEncodingApi::class)
object IosAeadBridge {
    @Volatile
    private var sealHook: ((keyBase64: String, plaintext: String, aad: String) -> String?)? = null

    @Volatile
    private var openHook: ((keyBase64: String, combinedBase64: String, aad: String) -> String?)? = null

    fun configure(
        onSeal: (keyBase64: String, plaintext: String, aad: String) -> String?,
        onOpen: (keyBase64: String, combinedBase64: String, aad: String) -> String?,
    ) {
        sealHook = onSeal
        openHook = onOpen
        IosNativeAeadBridge.cryptoFactory = { masterKey ->
            SwiftHookSecureCrypto(masterKey)
        }
    }

    private class SwiftHookSecureCrypto(
        masterKey: ByteArray,
    ) : ClearableSecureCrypto {
        private val keyLock = RelayLock()
        private val keyBytes: ByteArray = masterKey.copyOf()
        private var cleared = false

        init {
            require(keyBytes.size == Aes256Gcm.KEY_BYTES) { "Master key must be 32 bytes" }
        }

        override fun clear() {
            keyLock.withLock {
                cleared = true
                keyBytes.fill(0)
            }
        }

        private inline fun <T> withTransientKeyBase64(block: (String) -> T): T {
            val copy =
                keyLock.withLock {
                    check(!cleared) { "iOS CryptoKit AEAD key has been cleared" }
                    keyBytes.copyOf()
                }
            return try {
                block(Base64.encode(copy))
            } finally {
                copy.fill(0)
            }
        }

        override fun encrypt(
            field: String,
            value: String,
        ): String =
            withTransientKeyBase64 { keyBase64 ->
                sealHook?.invoke(keyBase64, value, field)
                    ?: throw IllegalStateException("iOS CryptoKit AEAD seal failed for field $field")
            }

        override fun decrypt(
            field: String,
            value: String,
        ): String? =
            withTransientKeyBase64 { keyBase64 ->
                openHook?.invoke(keyBase64, value, field)
            }
    }
}

/**
 * iOS [NetworkMonitor] driven by Apple's `Network.NWPathMonitor` via [IosNetworkMonitorBridge].
 *
 * Tracks reachability (`satisfied`) and active interface signature (`wifi`, `cellular`,
 * `wiredEthernet`, etc.) so connectivity loss triggers `networkLost()` and offline->online
 * recovery or WiFi <-> Cellular handoffs trigger an immediate forced reconnect.
 */
class IosNetworkMonitor : NetworkMonitor {
    private val lock = RelayLock()
    private val online = MutableStateFlow(false)
    private val observers = LinkedHashSet<NetworkObserver>()
    private var hasSeenPath = false
    private var lastSatisfied = false
    private var lastInterfaceSignature: String? = null

    override val isOnline: StateFlow<Boolean> = online.asStateFlow()

    override fun register(observer: NetworkObserver) {
        lock.withLock {
            observers.add(observer)
        }
    }

    override fun unregister(observer: NetworkObserver) {
        lock.withLock {
            observers.remove(observer)
        }
    }

    override fun unregister() {
        lock.withLock {
            observers.clear()
        }
    }

    fun updatePath(
        satisfied: Boolean,
        interfaceSignature: String,
    ) {
        val (action, snapshot) =
            lock.withLock {
                val previousHasSeen = hasSeenPath
                val previousSatisfied = lastSatisfied
                val previousSignature = lastInterfaceSignature
                hasSeenPath = true
                lastSatisfied = satisfied
                online.value = satisfied
                val nextAction =
                    if (!satisfied) {
                        if (!previousHasSeen || previousSatisfied) {
                            PathAction.LOST
                        } else {
                            PathAction.NONE
                        }
                    } else {
                        lastInterfaceSignature = interfaceSignature
                        val signatureChanged = previousSignature != null && previousSignature != interfaceSignature
                        val recoveredFromOffline = previousHasSeen && !previousSatisfied
                        if (signatureChanged || recoveredFromOffline) {
                            PathAction.IDENTITY_CHANGED
                        } else {
                            PathAction.AVAILABLE
                        }
                    }
                nextAction to observers.toList()
            }
        when (action) {
            PathAction.LOST -> snapshot.forEach { it.onAvailability(false) }
            PathAction.AVAILABLE -> snapshot.forEach { it.onAvailability(true) }
            PathAction.IDENTITY_CHANGED -> snapshot.forEach { it.onNetworkIdentityChange() }
            PathAction.NONE -> Unit
        }
    }

    private enum class PathAction {
        NONE,
        LOST,
        AVAILABLE,
        IDENTITY_CHANGED,
    }
}

/**
 * Swift-facing reachability bridge in `SharedUi` receiving updates from `Network.NWPathMonitor`
 * in `iOSApp.swift` and forwarding them to [monitor].
 */
object IosNetworkMonitorBridge {
    val monitor: IosNetworkMonitor = IosNetworkMonitor()

    fun updatePath(
        satisfied: Boolean,
        interfaceSignature: String,
    ) {
        monitor.updatePath(satisfied, interfaceSignature)
    }
}

private class NsUserDefaultsSettingsBacking : SecretKeyValueBacking {
    private val defaults: NSUserDefaults = NSUserDefaults.standardUserDefaults

    override fun getString(key: String): String? = defaults.stringForKey(key)

    override fun putString(
        key: String,
        value: String,
    ) {
        defaults.setObject(value, forKey = key)
    }

    override fun remove(key: String) {
        defaults.removeObjectForKey(key)
    }

    override fun clear() {
        SettingsKeys.ALL_NAMES.forEach { defaults.removeObjectForKey(it) }
    }
}

/**
 * Private file-backed [SecretKeyValueBacking] for iOS chat persistence (`DraftStore`,
 * `HeldDraftStore`, `ChatQueueStore`, `AgentSeenStore`) stored under `Application Support`
 * with `NSURLIsExcludedFromBackupKey = true` and `NSFileProtectionCompleteUntilFirstUserAuthentication`.
 *
 * Migrates and removes any legacy keys previously stored in `NSUserDefaults` on first load.
 */
@OptIn(ExperimentalForeignApi::class)
private class PrivateFileChatPersistenceBacking : SecretKeyValueBacking {
    private val lock = RelayLock()
    private val ioQueue = dispatch_queue_create("dev.j3pf.rp.chat_persistence", null)
    private val mapSerializer = MapSerializer(String.serializer(), String.serializer())
    private var loaded = false
    private var writeGeneration = 0L
    private val entries = mutableMapOf<String, String>()

    private fun resolveStoreUrl(): NSURL? {
        val fm = NSFileManager.defaultManager
        val appSupport =
            fm.URLForDirectory(
                directory = NSApplicationSupportDirectory,
                inDomain = NSUserDomainMask,
                appropriateForURL = null,
                create = true,
                error = null,
            ) ?: return null
        val dirPath = appSupport.path
        if (dirPath != null) {
            fm.setAttributes(
                mapOf(NSFileProtectionKey to NSFileProtectionCompleteUntilFirstUserAuthentication),
                ofItemAtPath = dirPath,
                error = null,
            )
        }
        return appSupport.URLByAppendingPathComponent(CHAT_STATE_FILE_NAME)
    }

    private fun ensureLoadedLocked(): Pair<Long, String>? {
        if (loaded) return null
        loaded = true
        val url = resolveStoreUrl()
        if (url != null) {
            val rawData = NSData.dataWithContentsOfURL(url)
            val jsonText = rawData.toUtf8Text()
            if (jsonText.isNotBlank()) {
                runCatching { RpJson.decodeFromString(mapSerializer, jsonText) }
                    .getOrNull()
                    ?.let { entries.putAll(it) }
            }
        }
        // One-time migration from legacy iCloud-backed NSUserDefaults chat keys.
        val defaults = NSUserDefaults.standardUserDefaults
        var migrated = false
        for (key in ChatPersistenceStorageKeys.ALL) {
            val legacy = defaults.stringForKey(key)
            if (legacy != null) {
                if (key !in entries) {
                    entries[key] = legacy
                    migrated = true
                }
                defaults.removeObjectForKey(key)
            }
        }
        return if (migrated) {
            nextWritePayloadLocked()
        } else {
            null
        }
    }

    private fun nextWritePayloadLocked(): Pair<Long, String> {
        writeGeneration += 1L
        return writeGeneration to RpJson.encodeToString(mapSerializer, entries)
    }

    private fun enqueuePersist(
        generation: Long,
        encodedJson: String,
    ) {
        dispatch_async(ioQueue) {
            val isLatest = lock.withLock { writeGeneration == generation }
            if (!isLatest) return@dispatch_async
            val url = resolveStoreUrl() ?: return@dispatch_async
            val encoded = encodedJson.encodeToByteArray()
            val data = NSMutableData.dataWithCapacity(encoded.size.toULong()) ?: return@dispatch_async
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
    }

    override fun getString(key: String): String? {
        val (value, migratedPayload) =
            lock.withLock {
                val migrated = ensureLoadedLocked()
                entries[key] to migrated
            }
        if (migratedPayload != null) {
            enqueuePersist(migratedPayload.first, migratedPayload.second)
        }
        return value
    }

    override fun putString(
        key: String,
        value: String,
    ) {
        val payload =
            lock.withLock {
                ensureLoadedLocked()
                entries[key] = value
                nextWritePayloadLocked()
            }
        enqueuePersist(payload.first, payload.second)
    }

    override fun remove(key: String) {
        val payload =
            lock.withLock {
                val migrated = ensureLoadedLocked()
                if (entries.remove(key) != null) {
                    nextWritePayloadLocked()
                } else {
                    migrated
                }
            }
        if (payload != null) {
            enqueuePersist(payload.first, payload.second)
        }
    }

    override fun clear() {
        val generation =
            lock.withLock {
                loaded = true
                entries.clear()
                writeGeneration += 1L
                writeGeneration
            }
        dispatch_async(ioQueue) {
            val defaults = NSUserDefaults.standardUserDefaults
            ChatPersistenceStorageKeys.ALL.forEach { defaults.removeObjectForKey(it) }
            val isLatest = lock.withLock { writeGeneration == generation }
            if (!isLatest) return@dispatch_async
            val url = resolveStoreUrl()
            url?.path?.let { path ->
                runCatching { NSFileManager.defaultManager.removeItemAtPath(path, error = null) }
            }
        }
    }

    companion object {
        private const val CHAT_STATE_FILE_NAME = "rp_chat_state.json"
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData?.toUtf8Text(): String {
    val data = this ?: return ""
    val byteCount = data.length.toInt()
    if (byteCount <= 0) return ""
    val pointer = data.bytes ?: return ""
    return pointer.readBytes(byteCount).decodeToString()
}

/**
 * Sensitive clipboard helper for iOS using `UIPasteboard` with `localOnly = true` (no Universal
 * Clipboard Handoff) and a 120-second expiration.
 */
object IosSensitiveClipboardBridge {
    private const val EXPIRATION_SECONDS = 120.0

    fun copySensitive(text: String) {
        dispatch_async(dispatch_get_main_queue()) {
            val items: List<Map<Any?, Any?>> = listOf(mapOf("public.utf8-plain-text" to text))
            val options: Map<Any?, Any?> =
                mapOf(
                    UIPasteboardOptionLocalOnly to true,
                    UIPasteboardOptionExpirationDate to NSDate.dateWithTimeIntervalSinceNow(EXPIRATION_SECONDS),
                )
            UIPasteboard.generalPasteboard.setItems(items, options = options)
        }
    }
}

object IosBiometricAuthorizer : BiometricAuthorizer {
    private val stateLock = RelayLock()
    private val authMutex = Mutex()
    private var lastAuthMs: Long = -1L

    private fun isFreshLocked(nowMs: Long): Boolean =
        lastAuthMs >= 0L && nowMs >= lastAuthMs && (nowMs - lastAuthMs) < BiometricAuthorizer.VALIDITY_MS

    override fun invalidate() {
        stateLock.withLock {
            lastAuthMs = -1L
        }
    }

    override suspend fun authenticate(reason: String): BiometricAuthResult =
        authenticateInternal(title = null, reason = reason, force = false, recordTimestamp = true)

    override suspend fun authenticate(
        title: String,
        reason: String,
    ): BiometricAuthResult = authenticateInternal(title = title, reason = reason, force = false, recordTimestamp = true)

    override suspend fun authenticateFresh(
        title: String,
        reason: String,
    ): BiometricAuthResult = authenticateInternal(title = title, reason = reason, force = true, recordTimestamp = false)

    private suspend fun authenticateInternal(
        title: String?,
        reason: String,
        force: Boolean,
        recordTimestamp: Boolean,
    ): BiometricAuthResult {
        if (!force && stateLock.withLock { isFreshLocked(continuousMonotonicMillis()) }) {
            return BiometricAuthResult.OK
        }
        return authMutex.withLock {
            if (!force && stateLock.withLock { isFreshLocked(continuousMonotonicMillis()) }) {
                return@withLock BiometricAuthResult.OK
            }
            val localizedReason = formatLocalizedReason(title, reason)
            val result = evaluateLocalAuthentication(localizedReason)
            if (result == BiometricAuthResult.OK && recordTimestamp) {
                stateLock.withLock {
                    lastAuthMs = continuousMonotonicMillis()
                }
            }
            result
        }
    }

    private fun formatLocalizedReason(
        title: String?,
        reason: String,
    ): String {
        val cleanTitle = title?.trim().orEmpty()
        val cleanReason = reason.trim()
        return when {
            cleanTitle.isEmpty() -> cleanReason.ifEmpty { "Confirma tu identidad" }
            cleanReason.isEmpty() || cleanTitle.equals(cleanReason, ignoreCase = true) -> cleanTitle
            else -> "$cleanTitle — $cleanReason"
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    private suspend fun evaluateLocalAuthentication(localizedReason: String): BiometricAuthResult =
        suspendCancellableCoroutine { cont ->
            val context = LAContext()
            cont.invokeOnCancellation {
                context.invalidate()
            }
            val canEval = context.canEvaluatePolicy(LAPolicyDeviceOwnerAuthentication, error = null)
            if (!canEval) {
                if (cont.isActive) {
                    cont.resume(BiometricAuthResult.UNAVAILABLE)
                }
                return@suspendCancellableCoroutine
            }
            context.evaluatePolicy(
                policy = LAPolicyDeviceOwnerAuthentication,
                localizedReason = localizedReason,
            ) { success, _ ->
                if (cont.isActive) {
                    cont.resume(if (success) BiometricAuthResult.OK else BiometricAuthResult.FAILED)
                }
            }
        }
}

/**
 * Swift-facing & native UIKit file export bridge so downloaded host files on iOS are written
 * safely to a temporary file and presented via the system Share Sheet (`UIActivityViewController`),
 * or delegated to an optional Swift hook registered via [configure].
 */
object IosFileExportBridge {
    @Volatile
    private var exportHook: ((filePath: String, mime: String, filename: String) -> Unit)? = null

    fun configure(onExport: (filePath: String, mime: String, filename: String) -> Unit) {
        exportHook = onExport
    }

    @OptIn(ExperimentalForeignApi::class)
    internal fun clearExports() {
        val exportDir = NSTemporaryDirectory().trimEnd('/') + "/rp-exports"
        runCatching {
            NSFileManager.defaultManager.removeItemAtPath(exportDir, error = null)
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    private fun pruneStaleExports(
        exportDir: String,
        keepFileName: String,
    ) {
        runCatching {
            val fm = NSFileManager.defaultManager
            val contents = fm.contentsOfDirectoryAtPath(exportDir, error = null) ?: return
            for (item in contents) {
                val name = item as? String ?: continue
                if (name != keepFileName) {
                    fm.removeItemAtPath("$exportDir/$name", error = null)
                }
            }
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    internal suspend fun presentDownloadedFileAsync(
        meta: HostFileExportResult,
        bytes: ByteArray,
    ): Boolean {
        val safeName =
            meta.name
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .trimStart('.')
                .ifBlank { "export.bin" }
        val filePath =
            withContext(Dispatchers.Default) {
                val fm = NSFileManager.defaultManager
                val exportDir = NSTemporaryDirectory().trimEnd('/') + "/rp-exports"
                val created =
                    fm.createDirectoryAtPath(
                        path = exportDir,
                        withIntermediateDirectories = true,
                        attributes = mapOf(NSFileProtectionKey to NSFileProtectionCompleteUntilFirstUserAuthentication),
                        error = null,
                    )
                if (!created && !fm.fileExistsAtPath(exportDir)) {
                    return@withContext null
                }
                pruneStaleExports(exportDir, keepFileName = safeName)
                val path = "$exportDir/$safeName"
                val fileUrl = NSURL.fileURLWithPath(path)
                val data = NSMutableData.dataWithCapacity(bytes.size.toULong()) ?: return@withContext null
                if (bytes.isNotEmpty()) {
                    val count = bytes.size.toULong()
                    bytes.usePinned { data.appendBytes(it.addressOf(0), count) }
                }
                val options = NSDataWritingAtomic or NSDataWritingFileProtectionCompleteUntilFirstUserAuthentication
                if (!data.writeToURL(fileUrl, options = options, error = null)) {
                    return@withContext null
                }
                fm.setAttributes(
                    mapOf(NSFileProtectionKey to NSFileProtectionCompleteUntilFirstUserAuthentication),
                    ofItemAtPath = path,
                    error = null,
                )
                path
            } ?: return false

        dispatch_async(dispatch_get_main_queue()) {
            val hook = exportHook
            if (hook != null) {
                hook(filePath, meta.mime, safeName)
                return@dispatch_async
            }
            val presenter = findTopViewController() ?: return@dispatch_async
            val fileUrl = NSURL.fileURLWithPath(filePath)
            val sheet = UIActivityViewController(activityItems = listOf(fileUrl), applicationActivities = null)
            sheet.popoverPresentationController?.let { popover ->
                popover.sourceView = presenter.view
            }
            presenter.presentViewController(sheet, animated = true, completion = null)
        }
        return true
    }

    private fun findTopViewController(): UIViewController? {
        val scenes = UIApplication.sharedApplication.connectedScenes
        var keyWindow: UIWindow? = null
        for (scene in scenes) {
            val windowScene = scene as? UIWindowScene ?: continue
            if (windowScene.activationState != UISceneActivationStateForegroundActive) continue
            for (window in windowScene.windows) {
                val uiWindow = window as? UIWindow ?: continue
                if (uiWindow.isKeyWindow()) {
                    keyWindow = uiWindow
                    break
                }
            }
            if (keyWindow != null) break
        }
        var current = keyWindow?.rootViewController ?: return null
        while (true) {
            val presented = current.presentedViewController ?: break
            current = presented
        }
        return current
    }
}

/**
 * iOS composition root (`IosAppScope`, O3/O4) wiring `SecretStoreIos`, `NSUserDefaults`-backed
 * `SettingsStore`, `UrlSessionRelayTransport`, `UrlSessionSocketDriver`, `ReconnectingSocketPolicy`,
 * `SessionPolicy`, and `IosPushRegistrationBridge.registration`.
 */
object IosAppScope {
    fun resolveSharedKeychainAccessGroup(): String? {
        val raw = NSBundle.mainBundle.objectForInfoDictionaryKey("RPKeychainAccessGroup") as? String
        return raw?.trim()?.takeIf { it.isNotEmpty() && !it.contains("$(") }
    }

    fun resolveAppVersion(): String {
        val raw = NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String
        return raw?.trim()?.takeIf { it.isNotEmpty() && !it.contains("$(") } ?: SharedAppController.APP_VERSION
    }

    private val scopeLock = RelayLock()

    @Volatile
    var activeController: SharedAppController? = null
        private set

    @Volatile
    private var activeNseSync: (() -> Unit)? = null

    @Volatile
    private var pendingPairingUrl: String? = null

    @Volatile
    private var pendingNotificationTap: Pair<String?, String?>? = null

    fun onAppBackgrounded() {
        IosBiometricAuthorizer.invalidate()
        activeController?.onAppBackgrounded()
    }

    fun onAppForegrounded() {
        val controller = activeController
        controller?.onAppForegrounded()
        activeNseSync?.invoke()
        if (controller != null && controller.secrets.current() != null) {
            controller.scope.launch {
                IosPushRegistrationBridge.retryPendingRegistrationIfNeeded()
            }
        }
    }

    fun onMemoryWarning() {
        activeController?.onMemoryWarning()
    }

    /** Handles incoming `rp://pair?...` deep links forwarded from SwiftUI `.onOpenURL`. */
    fun handleIncomingUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("rp://", ignoreCase = true)) return false
        dispatch_async(dispatch_get_main_queue()) {
            val controller = activeController
            if (controller != null) {
                controller.onQrScanned(trimmed)
            } else {
                scopeLock.withLock {
                    pendingPairingUrl = trimmed
                }
            }
        }
        return true
    }

    /** Handles notification tap routing from `UNUserNotificationCenterDelegate`. */
    fun handleNotificationTap(
        promptId: String?,
        agentId: String?,
    ) {
        val cleanPromptId = promptId?.trim()?.takeIf { it.isNotEmpty() }
        val cleanAgentId = agentId?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanPromptId == null && cleanAgentId == null) return
        dispatch_async(dispatch_get_main_queue()) {
            val controller = activeController
            if (controller == null) {
                scopeLock.withLock {
                    pendingNotificationTap = cleanPromptId to cleanAgentId
                }
            } else {
                dispatchNotificationTap(controller, cleanPromptId, cleanAgentId)
            }
        }
    }

    private fun dispatchNotificationTap(
        controller: SharedAppController,
        promptId: String?,
        agentId: String?,
    ) {
        if (controller.secrets.current() == null) return
        if (agentId != null) {
            controller.navigateTo(ChatRoute(agentId))
        }
        if (promptId != null) {
            controller.openPromptSheet(promptId)
        }
    }

    private data class NseMirrorSnapshot(
        val pushKey: String,
        val strictE2e: Boolean,
        val pinnedFingerprint: String,
        val derivedKeys: Map<String, String>,
        val machinePins: Map<String, String>,
    )

    fun createController(
        @Suppress("UNUSED_PARAMETER") scope: CoroutineScope,
        accessGroup: String? = resolveSharedKeychainAccessGroup(),
    ): SharedAppController {
        val previous = activeController
        if (previous != null) {
            activeController = null
            previous.dispose()
        }
        val ownedScope =
            CoroutineScope(
                SupervisorJob() +
                    Dispatchers.Main.immediate +
                    CoroutineExceptionHandler { _, throwable ->
                        NSLog("IosAppScope: uncaught coroutine exception (%@)", throwable::class.simpleName ?: "Throwable")
                    },
            )
        val sharedNseAccessGroup = accessGroup ?: resolveSharedKeychainAccessGroup()
        IosKeychainStoreBridge.nseAccessGroup = sharedNseAccessGroup
        // Main-app secrets stay in the app-private default Keychain group (accessGroup = null)
        // so NotificationService cannot read rp_master_key, rp_device_e2e, or deviceToken; only
        // pushKey, derived per-machine symmetric push keys, strict E2E flags/pins, and mute prefs
        // are mirrored to sharedNseAccessGroup.
        val secrets = SecretStoreIos(accessGroup = null)
        val mirrorLock = RelayLock()
        var lastMirrorSnapshot: NseMirrorSnapshot? = null
        val syncNseMirror: () -> Unit = {
            val session = secrets.current()
            if (session != null) {
                val derivedKeys = E2eContentHub.exportDerivedPushKeys()
                var pinsUnavailable = E2eContentHub.isPinStoreUnavailable
                val machinePins: Map<String, String>? =
                    if (pinsUnavailable) {
                        null
                    } else {
                        val hubPins = E2eContentHub.pinnedMachineKeys()
                        if (hubPins.isNotEmpty()) {
                            hubPins
                        } else {
                            try {
                                secrets.loadMachinePins()
                            } catch (_: Throwable) {
                                pinsUnavailable = true
                                null
                            }
                        }
                    }
                val fingerprint = session.fingerprint?.trim().orEmpty()
                val snapshot =
                    NseMirrorSnapshot(
                        pushKey = session.pushKey,
                        strictE2e = session.requiresStrictE2e,
                        pinnedFingerprint = fingerprint,
                        derivedKeys = derivedKeys,
                        machinePins = machinePins.orEmpty(),
                    )
                val alreadyMirrored =
                    mirrorLock.withLock {
                        !pinsUnavailable && lastMirrorSnapshot == snapshot
                    }
                if (!alreadyMirrored) {
                    var allSucceeded = true
                    if (!IosKeychainStoreBridge.putNsePushKey(snapshot.pushKey, sharedNseAccessGroup)) {
                        allSucceeded = false
                    }
                    if (!IosKeychainStoreBridge.putNseStrictE2e(snapshot.strictE2e, sharedNseAccessGroup)) {
                        allSucceeded = false
                    }
                    if (!IosKeychainStoreBridge.putNsePinnedFingerprint(snapshot.pinnedFingerprint, sharedNseAccessGroup)) {
                        allSucceeded = false
                    }
                    if (!IosKeychainStoreBridge.putNseE2eKeys(snapshot.derivedKeys, sharedNseAccessGroup)) {
                        allSucceeded = false
                    }
                    if (machinePins != null) {
                        if (!IosKeychainStoreBridge.putNseMachinePins(machinePins, sharedNseAccessGroup)) {
                            allSucceeded = false
                        }
                    } else {
                        // Preserve existing NSE machine pins on transient pin-store error and retry next sync.
                        allSucceeded = false
                    }
                    IosKeychainStoreBridge.removeLegacyNseE2eKeys(sharedNseAccessGroup)
                    if (allSucceeded) {
                        mirrorLock.withLock { lastMirrorSnapshot = snapshot }
                    }
                }
            }
        }
        val settingsStore =
            KeyValueSettingsStore(
                backing = NsUserDefaultsSettingsBacking(),
                onMutedAgentsChanged = { muted ->
                    IosKeychainStoreBridge.putMutedAgents(muted.joinToString(","), sharedNseAccessGroup)
                },
                onCriticalAlwaysChanged = { criticalAlways ->
                    IosKeychainStoreBridge.putCriticalAlways(criticalAlways, sharedNseAccessGroup)
                },
            )
        val persistenceBacking = PrivateFileChatPersistenceBacking()
        val draftStore = KeyValueDraftStore(persistenceBacking)
        val heldDraftStore = KeyValueHeldDraftStore(persistenceBacking)
        val agentSeenStore = KeyValueAgentSeenStore(persistenceBacking)
        val chatQueueStore = KeyValueChatQueueStore(persistenceBacking)
        val httpTransport = UrlSessionRelayTransport()
        val socketDriver = UrlSessionSocketDriver()
        val socketLock = RelayLock()
        val networkMonitor = IosNetworkMonitorBridge.monitor
        var controllerRef: SharedAppController? = null
        var applePushRegistrationRef: ApplePushRegistration? = null
        var socketPolicyRef: ReconnectingSocketPolicy<*, *>? = null
        var unregisterDirectoryListener: (() -> Unit)? = null
        val networkObserver =
            object : NetworkObserver {
                override fun onAvailability(available: Boolean) {
                    socketLock.withLock {
                        if (available) {
                            socketPolicyRef?.retryNow(force = false)
                        } else {
                            socketPolicyRef?.networkLost()
                        }
                    }
                }

                override fun onNetworkIdentityChange() {
                    socketLock.withLock {
                        socketPolicyRef?.retryNow(force = true)
                    }
                }
            }

        val socketPolicy =
            ReconnectingSocketPolicy(
                scope = ownedScope,
                driver = socketDriver,
                requestProvider = {
                    val s = secrets.current() ?: return@ReconnectingSocketPolicy null
                    buildWsRequest(s.relayUrl, s.deviceToken)
                },
                onSocketOpen = {
                    controllerRef?.sendAppHello()
                    if (secrets.current() != null) {
                        ownedScope.launch {
                            IosPushRegistrationBridge.retryPendingRegistrationIfNeeded()
                        }
                    }
                },
                onSocketText = { text -> controllerRef?.wsClient?.onText(text) },
                onSocketClosed = { controllerRef?.wsClient?.failPending(WsReply.NotConnected) },
                onStart = { networkMonitor.register(networkObserver) },
                onStop = { networkMonitor.unregister(networkObserver) },
                lock = socketLock,
            )
        socketPolicyRef = socketPolicy

        val controller =
            SharedAppController(
                scope = ownedScope,
                secrets = secrets,
                settingsStore = settingsStore,
                httpTransport = httpTransport,
                biometricAuthorizer = IosBiometricAuthorizer,
                appVersion = resolveAppVersion(),
                pushPlatform = SessionPushPlatform.IOS,
                deviceNameProvider = {
                    val name = UIDevice.currentDevice.name
                    name.ifBlank { "iPhone" }
                },
                apnsEnvironmentProvider = { IosPushRegistrationBridge.apnsEnvironment },
                currentApnsTokenProvider = { IosPushRegistrationBridge.lastApnsTokenHex },
                startSocketConnection = { socketPolicy.start() },
                stopSocketConnection = { socketPolicy.stop() },
                retrySocketConnection = { socketPolicy.retryNow() },
                forceRetrySocketConnection = { socketPolicy.retryNow(force = true) },
                isSocketConnected = { socketPolicy.isConnected },
                sendSocketText = { socketPolicy.send(it) },
                connState = socketPolicy.state,
                onFileDownloadedSuspend = { meta, bytes -> IosFileExportBridge.presentDownloadedFileAsync(meta, bytes) },
                onCopySensitiveTextPlatform = { text -> IosSensitiveClipboardBridge.copySensitive(text) },
                consecutiveFailures = socketPolicy.consecutiveFailures,
                onDisposePlatform = {
                    unregisterDirectoryListener?.invoke()
                    unregisterDirectoryListener = null
                    if (activeNseSync === syncNseMirror) {
                        activeNseSync = null
                    }
                    if (activeController === controllerRef) {
                        activeController = null
                    }
                    if (IosPushRegistrationBridge.registration === applePushRegistrationRef) {
                        IosPushRegistrationBridge.registration = null
                    }
                    httpTransport.close()
                    socketDriver.shutdown()
                    ownedScope.cancel()
                },
                onSessionClearedPlatform = {
                    IosBiometricAuthorizer.invalidate()
                    IosPushRegistrationBridge.clearRegisteredState()
                    mirrorLock.withLock { lastMirrorSnapshot = null }
                    IosKeychainStoreBridge.clearNseSecrets(sharedNseAccessGroup)
                    persistenceBacking.clear()
                    IosFileExportBridge.clearExports()
                },
                onOpenSystemSettingsPlatform = {
                    dispatch_async(dispatch_get_main_queue()) {
                        NSURL.URLWithString(UIApplicationOpenSettingsURLString)?.let { url ->
                            UIApplication.sharedApplication.openURL(url)
                        }
                    }
                },
                showBatterySettings = false,
                draftStore = draftStore,
                heldDraftStore = heldDraftStore,
                agentSeenStore = agentSeenStore,
                chatQueueStore = chatQueueStore,
                monotonicTimeSource = ContinuousMonotonicTimeSource,
            )
        controllerRef = controller
        activeController = controller
        activeNseSync = syncNseMirror
        unregisterDirectoryListener = E2eContentHub.addDirectoryUsableListener { syncNseMirror() }

        val applePushRegistration = ApplePushRegistration { if (secrets.current() != null) controller.sessionPolicy else null }
        applePushRegistrationRef = applePushRegistration
        IosPushRegistrationBridge.registration = applePushRegistration

        // Mirror upgraded/preloaded NSE credentials and derived push keys immediately.
        syncNseMirror()

        ownedScope.launch {
            secrets.session.collect { session ->
                if (session != null) {
                    syncNseMirror()
                    IosPushRegistrationBridge.requestNotificationAuthorizationIfNeeded()
                    ownedScope.launch {
                        IosPushRegistrationBridge.retryPendingRegistrationIfNeeded()
                    }
                } else {
                    mirrorLock.withLock { lastMirrorSnapshot = null }
                }
            }
        }
        ownedScope.launch {
            controller.machines.collect { machines ->
                if (machines.isNotEmpty()) {
                    syncNseMirror()
                }
            }
        }

        val (queuedUrl, queuedTap) =
            scopeLock.withLock {
                val url = pendingPairingUrl
                val tap = pendingNotificationTap
                pendingPairingUrl = null
                pendingNotificationTap = null
                url to tap
            }
        if (queuedUrl != null) {
            controller.onQrScanned(queuedUrl)
        }
        if (queuedTap != null) {
            dispatchNotificationTap(controller, queuedTap.first, queuedTap.second)
        }
        return controller
    }

    internal fun resolveValidatedWsUrl(relayUrl: String): String? {
        val trimmed = relayUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null
        if (trimmed.any { ch -> ch.code < 0x20 || ch.code == 0x7F || ch.isWhitespace() || ch == '?' || ch == '#' || ch == '\\' }) {
            return null
        }
        val scheme =
            when {
                trimmed.startsWith("https://", ignoreCase = true) -> "https"
                trimmed.startsWith("http://", ignoreCase = true) -> "http"
                else -> return null
            }
        val rest = trimmed.substring(scheme.length + 3)
        if (rest.isEmpty() || rest.startsWith('/') || rest.startsWith(':')) return null
        val authority = rest.substringBefore('/')
        if (authority.isBlank() || authority.contains('@')) return null
        val host =
            if (authority.startsWith('[')) {
                val close = authority.indexOf(']')
                if (close <= 1) return null
                val suffix = authority.substring(close + 1)
                if (suffix.isNotEmpty()) {
                    if (!suffix.startsWith(':')) return null
                    val port = suffix.substring(1).toIntOrNull() ?: return null
                    if (port !in 1..65535) return null
                }
                authority.substring(1, close).lowercase()
            } else {
                val colonIdx = authority.indexOf(':')
                if (colonIdx >= 0) {
                    if (authority.indexOf(':', colonIdx + 1) >= 0) return null
                    val portStr = authority.substring(colonIdx + 1)
                    if (portStr.isEmpty() || portStr.any { !it.isDigit() }) return null
                    val port = portStr.toIntOrNull() ?: return null
                    if (port !in 1..65535) return null
                    authority.substring(0, colonIdx).lowercase()
                } else {
                    authority.lowercase()
                }
            }
        if (host.isBlank() || host.startsWith('.') || host.endsWith('.') || host.contains("..")) return null
        if (scheme == "http" && host != "localhost" && host != "127.0.0.1" && host != "::1" && !isRfc1918PrivateIpv4(host)) {
            return null
        }
        val wsScheme = if (scheme == "https") "wss" else "ws"
        return "$wsScheme://$rest/ws/app?mode=foreground"
    }

    private fun buildWsRequest(
        relayUrl: String,
        deviceToken: String,
    ): NSURLRequest? {
        val wsUrlStr = resolveValidatedWsUrl(relayUrl) ?: return null
        val nsUrl = NSURL.URLWithString(wsUrlStr) ?: return null
        val req = NSMutableURLRequest(nsUrl, NSURLRequestReloadIgnoringLocalCacheData, 15.0)
        req.setValue("Bearer $deviceToken", "Authorization")
        return req
    }
}

actual fun createPlatformAppController(scope: CoroutineScope): SharedAppController = IosAppScope.createController(scope)
