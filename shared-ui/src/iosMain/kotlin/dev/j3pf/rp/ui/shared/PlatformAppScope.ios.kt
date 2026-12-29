package dev.j3pf.rp.ui.shared

import dev.j3pf.rp.client.http.UrlSessionRelayTransport
import dev.j3pf.rp.client.session.ApplePushRegistration
import dev.j3pf.rp.client.session.SessionPushPlatform
import dev.j3pf.rp.client.ws.ReconnectingSocketPolicy
import dev.j3pf.rp.client.ws.RelayLock
import dev.j3pf.rp.client.ws.UrlSessionSocketDriver
import dev.j3pf.rp.data.crypto.Aes256Gcm
import dev.j3pf.rp.data.crypto.DEVICE_KEY_TAG
import dev.j3pf.rp.data.db.ChatPersistenceStorageKeys
import dev.j3pf.rp.data.db.KeyValueAgentSeenStore
import dev.j3pf.rp.data.db.KeyValueChatQueueStore
import dev.j3pf.rp.data.db.KeyValueDraftStore
import dev.j3pf.rp.data.db.KeyValueHeldDraftStore
import dev.j3pf.rp.data.net.WsReply
import dev.j3pf.rp.data.ports.BiometricAuthResult
import dev.j3pf.rp.data.ports.BiometricAuthorizer
import dev.j3pf.rp.data.ports.NetworkMonitor
import dev.j3pf.rp.data.ports.NetworkObserver
import dev.j3pf.rp.data.ports.SecureCrypto
import dev.j3pf.rp.data.secure.EncryptedKeyValueSecretStore
import dev.j3pf.rp.data.secure.IosKeychainBridge
import dev.j3pf.rp.data.secure.IosNativeAeadBridge
import dev.j3pf.rp.data.secure.SecretKeyValueBacking
import dev.j3pf.rp.data.secure.SecretStoreIos
import dev.j3pf.rp.data.secure.TransientSecretStoreException
import dev.j3pf.rp.data.settings.SettingsKeys
import dev.j3pf.rp.protocol.HostFileExportResult
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.ui.push.IosPushRegistrationBridge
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
import platform.Foundation.NSMutableData
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLRequestUseProtocolCachePolicy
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
                removeHook?.invoke(EncryptedKeyValueSecretStore.K_NSE_PUSH_KEY, targetGroup)
            }
        }
    }

    internal fun putMutedAgents(
        mutedAgentsCsv: String,
        accessGroup: String?,
    ) {
        putHook?.invoke("rp_nse_muted_agents", mutedAgentsCsv, accessGroup)
    }

    internal fun putCriticalAlways(
        criticalAlways: Boolean,
        accessGroup: String?,
    ) {
        putHook?.invoke("rp_nse_critical_always", criticalAlways.toString(), accessGroup)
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
    ) : SecureCrypto {
        private val keyBase64: String

        init {
            require(masterKey.size == Aes256Gcm.KEY_BYTES) { "Master key must be 32 bytes" }
            keyBase64 = Base64.encode(masterKey)
        }

        override fun encrypt(
            field: String,
            value: String,
        ): String =
            sealHook?.invoke(keyBase64, value, field)
                ?: throw IllegalStateException("iOS CryptoKit AEAD seal failed for field $field")

        override fun decrypt(
            field: String,
            value: String,
        ): String? = openHook?.invoke(keyBase64, value, field)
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
    private val mapSerializer = MapSerializer(String.serializer(), String.serializer())
    private var loaded = false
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

    private fun ensureLoadedLocked() {
        if (loaded) return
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
        if (migrated) {
            persistLocked()
        }
    }

    private fun persistLocked() {
        val url = resolveStoreUrl() ?: return
        val encoded = RpJson.encodeToString(mapSerializer, entries).encodeToByteArray()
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

    override fun getString(key: String): String? =
        lock.withLock {
            ensureLoadedLocked()
            entries[key]
        }

    override fun putString(
        key: String,
        value: String,
    ) {
        lock.withLock {
            ensureLoadedLocked()
            entries[key] = value
            persistLocked()
        }
    }

    override fun remove(key: String) {
        lock.withLock {
            ensureLoadedLocked()
            if (entries.remove(key) != null) {
                persistLocked()
            }
        }
    }

    override fun clear() {
        lock.withLock {
            ensureLoadedLocked()
            entries.clear()
            val defaults = NSUserDefaults.standardUserDefaults
            ChatPersistenceStorageKeys.ALL.forEach { defaults.removeObjectForKey(it) }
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
    @OptIn(ExperimentalForeignApi::class)
    override suspend fun authenticate(reason: String): BiometricAuthResult =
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
                localizedReason = reason,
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

    @OptIn(ExperimentalForeignApi::class)
    internal fun presentDownloadedFile(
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
        val fm = NSFileManager.defaultManager
        val exportDir = NSTemporaryDirectory().trimEnd('/') + "/rp-exports"
        fm.createDirectoryAtPath(
            path = exportDir,
            withIntermediateDirectories = true,
            attributes = mapOf(NSFileProtectionKey to NSFileProtectionCompleteUntilFirstUserAuthentication),
            error = null,
        )
        pruneStaleExports(exportDir, keepFileName = safeName)
        val filePath = "$exportDir/$safeName"
        val fileUrl = NSURL.fileURLWithPath(filePath)
        val data = NSMutableData.dataWithCapacity(bytes.size.toULong()) ?: return false
        if (bytes.isNotEmpty()) {
            val count = bytes.size.toULong()
            bytes.usePinned { data.appendBytes(it.addressOf(0), count) }
        }
        val options = NSDataWritingAtomic or NSDataWritingFileProtectionCompleteUntilFirstUserAuthentication
        if (!data.writeToURL(fileUrl, options = options, error = null)) return false

        dispatch_async(dispatch_get_main_queue()) {
            val hook = exportHook
            if (hook != null) {
                hook(filePath, meta.mime, safeName)
                return@dispatch_async
            }
            val presenter = findTopViewController() ?: return@dispatch_async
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

    @Volatile
    var activeController: SharedAppController? = null
        private set

    fun onAppBackgrounded() {
        activeController?.onAppBackgrounded()
    }

    fun onAppForegrounded() {
        activeController?.onAppForegrounded()
    }

    fun onMemoryWarning() {
        activeController?.onMemoryWarning()
    }

    fun createController(
        @Suppress("UNUSED_PARAMETER") scope: CoroutineScope,
        accessGroup: String? = resolveSharedKeychainAccessGroup(),
    ): SharedAppController {
        val ownedScope =
            CoroutineScope(
                SupervisorJob() +
                    Dispatchers.Main.immediate +
                    CoroutineExceptionHandler { _, _ -> },
            )
        val sharedNseAccessGroup = accessGroup ?: resolveSharedKeychainAccessGroup()
        IosKeychainStoreBridge.nseAccessGroup = sharedNseAccessGroup
        // Main-app secrets stay in the app-private default Keychain group (accessGroup = null)
        // so NotificationService cannot read rp_master_key or deviceToken; only rp_nse_push_key,
        // rp_nse_muted_agents, and rp_nse_critical_always are mirrored to sharedNseAccessGroup.
        val secrets = SecretStoreIos(accessGroup = null)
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
        var socketPolicyRef: ReconnectingSocketPolicy<*, *>? = null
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
                onSocketOpen = { controllerRef?.sendAppHello() },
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
                    if (activeController === controllerRef) {
                        activeController = null
                    }
                    httpTransport.close()
                    socketDriver.shutdown()
                    ownedScope.cancel()
                },
                onSessionClearedPlatform = {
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
            )
        controllerRef = controller
        activeController = controller
        val applePushRegistration = ApplePushRegistration { controller.sessionPolicy }
        IosPushRegistrationBridge.registration = applePushRegistration
        val cachedToken = IosPushRegistrationBridge.lastApnsTokenHex
        if (cachedToken != null && secrets.current() != null) {
            ownedScope.launch {
                applePushRegistration.register(cachedToken, IosPushRegistrationBridge.apnsEnvironment)
            }
        }
        return controller
    }

    private fun buildWsRequest(
        relayUrl: String,
        deviceToken: String,
    ): NSURLRequest? {
        val trimmed = relayUrl.trimEnd('/')
        val wsUrlStr =
            when {
                trimmed.startsWith("https://", ignoreCase = true) ->
                    "wss://" + trimmed.substring("https://".length) + "/ws/app?mode=foreground"
                trimmed.startsWith("http://", ignoreCase = true) ->
                    "ws://" + trimmed.substring("http://".length) + "/ws/app?mode=foreground"
                else -> "wss://$trimmed/ws/app?mode=foreground"
            }
        val nsUrl = NSURL.URLWithString(wsUrlStr) ?: return null
        val req = NSMutableURLRequest(nsUrl, NSURLRequestUseProtocolCachePolicy, 15.0)
        req.setValue("Bearer $deviceToken", "Authorization")
        return req
    }
}

actual fun createPlatformAppController(scope: CoroutineScope): SharedAppController = IosAppScope.createController(scope)
