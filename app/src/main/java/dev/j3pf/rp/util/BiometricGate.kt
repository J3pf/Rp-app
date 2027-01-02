package dev.j3pf.rp.util

import android.os.Build
import android.os.SystemClock
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

enum class AuthResult { OK, FAILED, UNAVAILABLE }

/**
 * Puerta biométrica (BiometricPrompt) con validez de 5 minutos. Se exige para enviar "como tecleado"
 * (cuenta como autorización humana en gentle-pi Auto), para aprobaciones críticas y para abrir la app (fase 4).
 */
@Singleton
class BiometricGate internal constructor(
    private val availabilityChecker: (FragmentActivity) -> Boolean,
    private val promptLauncher: suspend (FragmentActivity, String, String?) -> AuthResult,
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
) {
    @Inject
    constructor() : this(
        availabilityChecker = ::defaultIsAvailable,
        promptLauncher = ::defaultLaunchPrompt,
    )

    private val authMutex = Mutex()

    @Volatile private var hasAuthenticated = false

    @Volatile private var lastAuthAt = 0L

    fun isFresh(now: Long = clockMs()) = hasAuthenticated && now >= lastAuthAt && now - lastAuthAt < VALIDITY_MS

    fun invalidate() {
        hasAuthenticated = false
        lastAuthAt = 0L
    }

    internal fun recordSuccessForTest(atElapsedRealtimeMs: Long = clockMs()) {
        lastAuthAt = atElapsedRealtimeMs
        hasAuthenticated = true
    }

    internal val authenticators: Int
        get() = defaultAuthenticators()

    fun isAvailable(activity: FragmentActivity): Boolean = availabilityChecker(activity)

    suspend fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String? = null,
        force: Boolean = false,
        recordAuthTimestamp: Boolean = true,
    ): AuthResult =
        authMutex.withLock {
            if (!force && isFresh()) return@withLock AuthResult.OK
            withContext(Dispatchers.Main.immediate) {
                if (!isActivityEligibleForPrompt(activity)) {
                    return@withContext AuthResult.UNAVAILABLE
                }
                if (!availabilityChecker(activity)) return@withContext AuthResult.UNAVAILABLE
                val result =
                    try {
                        promptLauncher(activity, title, subtitle)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: IllegalStateException) {
                        AuthResult.UNAVAILABLE
                    } catch (_: Throwable) {
                        AuthResult.FAILED
                    }
                if (result == AuthResult.OK && recordAuthTimestamp) {
                    lastAuthAt = clockMs()
                    hasAuthenticated = true
                }
                result
            }
        }

    companion object {
        const val VALIDITY_MS = 5 * 60_000L

        internal fun defaultAuthenticators(): Int =
            if (Build.VERSION.SDK_INT >= 30) BIOMETRIC_STRONG or DEVICE_CREDENTIAL else BIOMETRIC_WEAK

        internal fun isActivityEligibleForPrompt(activity: FragmentActivity): Boolean =
            !activity.isFinishing &&
                !activity.isDestroyed &&
                activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                !activity.supportFragmentManager.isStateSaved

        private fun defaultIsAvailable(activity: FragmentActivity): Boolean {
            val bm = BiometricManager.from(activity)
            if (bm.canAuthenticate(defaultAuthenticators()) == BiometricManager.BIOMETRIC_SUCCESS) return true
            // Android 10: PIN/patrón como alternativa vía setDeviceCredentialAllowed.
            return Build.VERSION.SDK_INT < 30 &&
                activity.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceSecure == true
        }

        private suspend fun defaultLaunchPrompt(
            activity: FragmentActivity,
            title: String,
            subtitle: String?,
        ): AuthResult =
            suspendCancellableCoroutine { cont ->
                runCatching {
                    val prompt =
                        BiometricPrompt(
                            activity,
                            ContextCompat.getMainExecutor(activity),
                            object : BiometricPrompt.AuthenticationCallback() {
                                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                                    if (cont.isActive) cont.resume(AuthResult.OK)
                                }

                                override fun onAuthenticationError(
                                    errorCode: Int,
                                    errString: CharSequence,
                                ) {
                                    if (cont.isActive) cont.resume(AuthResult.FAILED)
                                }
                            },
                        )
                    val info =
                        BiometricPrompt.PromptInfo
                            .Builder()
                            .setTitle(title)
                            .apply {
                                subtitle?.let(::setSubtitle)
                                if (Build.VERSION.SDK_INT >= 30) {
                                    setAllowedAuthenticators(defaultAuthenticators())
                                } else {
                                    // Deprecated on newer Android, but required for API 29 device-credential fallback.
                                    @Suppress("DEPRECATION")
                                    setDeviceCredentialAllowed(true)
                                }
                            }.build()
                    cont.invokeOnCancellation { runCatching { prompt.cancelAuthentication() } }
                    prompt.authenticate(info)
                }.onFailure { err ->
                    if (cont.isActive) {
                        val result = if (err is IllegalStateException) AuthResult.UNAVAILABLE else AuthResult.FAILED
                        cont.resume(result)
                    }
                }
            }
    }
}
