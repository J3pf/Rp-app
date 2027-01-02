package dev.j3pf.rp.ui.push

import dev.j3pf.rp.client.session.ApnsTokenFormat
import dev.j3pf.rp.client.session.ApplePushRegistration
import dev.j3pf.rp.client.ws.RelayLock
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readBytes
import platform.Foundation.NSData
import kotlin.concurrent.Volatile

/**
 * iOS APNs registration bridge. Keep the environment aligned with the app's APNs entitlement: if
 * it is wrong, fix [DEFAULT_APNS_ENVIRONMENT] and issue registration again; never retry against
 * another environment.
 *
 * O4 Swift delegate-hook tripwire: call [register] from
 * `application(_:didRegisterForRemoteNotificationsWithDeviceToken:)`.
 * APNs token bytes are sent as lowercase, separator-free hexadecimal. [apnsTokenHex] bridges
 * native `NSData` to the JVM-tested common counterpart [ApnsTokenFormat.hexLowercase]. Relay-side
 * token normalization is a separate queued Rp-relay task.
 */
object IosPushRegistrationBridge {
    const val DEFAULT_APNS_ENVIRONMENT = "sandbox"

    private val lock = RelayLock()

    /** Current APNs environment ("sandbox" or "production"); defaults to [DEFAULT_APNS_ENVIRONMENT]. */
    @Volatile
    var apnsEnvironment: String = DEFAULT_APNS_ENVIRONMENT

    /**
     * Composition-root anchor for iOS APNs registration. Set once by the iOS composition root,
     * before first use; until then registration stays INERT BY DESIGN: [register] returns false
     * and sends nothing (no throw, no crash, no token logged).
     */
    @Volatile
    var registration: ApplePushRegistration? = null

    /** Cached lowercase hex APNs token when delivered before [registration] is attached or before pairing. */
    @Volatile
    var lastApnsTokenHex: String? = null
        internal set

    /** Lowercase hex APNs token awaiting a successful relay upload. */
    @Volatile
    var pendingApnsTokenHex: String? = null
        internal set

    /** Lowercase hex APNs token most recently confirmed uploaded for the active session. */
    @Volatile
    var registeredApnsTokenHex: String? = null
        internal set

    @Volatile
    private var notificationAuthorizationHook: (() -> Unit)? = null

    /** Swift-facing hook installed by `AppDelegate` to request notification authorization once paired. */
    fun configureNotificationAuthorization(onRequest: () -> Unit) {
        notificationAuthorizationHook = onRequest
    }

    internal fun requestNotificationAuthorizationIfNeeded() {
        notificationAuthorizationHook?.invoke()
    }

    /** Clears confirmed upload state (e.g. on logout) so a subsequent pairing re-registers the token. */
    internal fun clearRegisteredState() {
        lock.withLock {
            registeredApnsTokenHex = null
            pendingApnsTokenHex = lastApnsTokenHex
        }
    }

    /** Inert until [registration] is set by the iOS composition root, but caches [lastApnsTokenHex]. Never logs the token. */
    suspend fun register(apnsToken: NSData?): Boolean {
        val hex = apnsToken?.let { apnsTokenHex(it) }
        val env = apnsEnvironment
        lock.withLock {
            lastApnsTokenHex = hex
            pendingApnsTokenHex = hex
            if (hex != registeredApnsTokenHex) {
                registeredApnsTokenHex = null
            }
        }
        val activeRegistration = registration ?: return false
        val ok = activeRegistration.register(hex, env)
        lock.withLock {
            if (ok && pendingApnsTokenHex == hex) {
                registeredApnsTokenHex = hex
                pendingApnsTokenHex = null
            }
        }
        return ok
    }

    /** Retries uploading any cached/pending APNs token once a session is active or the app returns to foreground. */
    suspend fun retryPendingRegistrationIfNeeded(): Boolean {
        val tokenToRegister =
            lock.withLock {
                pendingApnsTokenHex ?: lastApnsTokenHex?.takeIf { it != registeredApnsTokenHex }
            } ?: return false
        val activeRegistration = registration ?: return false
        val env = apnsEnvironment
        val ok = activeRegistration.register(tokenToRegister, env)
        lock.withLock {
            if (ok && (pendingApnsTokenHex == tokenToRegister || lastApnsTokenHex == tokenToRegister)) {
                registeredApnsTokenHex = tokenToRegister
                pendingApnsTokenHex = null
            }
        }
        return ok
    }

    @OptIn(ExperimentalForeignApi::class)
    fun apnsTokenHex(data: NSData): String {
        val byteCount = data.length.toInt()
        if (byteCount == 0) return ApnsTokenFormat.hexLowercase(byteArrayOf())
        val bytes =
            checkNotNull(data.bytes) {
                "NSData bytes are unavailable for a non-empty APNs token"
            }
        return ApnsTokenFormat.hexLowercase(bytes.readBytes(byteCount))
    }

    suspend fun register(
        registration: ApplePushRegistration,
        apnsToken: NSData?,
    ): Boolean {
        val hex = apnsToken?.let { apnsTokenHex(it) }
        val env = apnsEnvironment
        lock.withLock {
            lastApnsTokenHex = hex
            pendingApnsTokenHex = hex
            if (hex != registeredApnsTokenHex) {
                registeredApnsTokenHex = null
            }
        }
        val ok = registration.register(hex, env)
        lock.withLock {
            if (ok && pendingApnsTokenHex == hex) {
                registeredApnsTokenHex = hex
                pendingApnsTokenHex = null
            }
        }
        return ok
    }
}
