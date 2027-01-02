package dev.j3pf.rp.push

import android.util.Log
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.secure.SecretStore
import dev.j3pf.rp.data.secure.Session
import kotlinx.coroutines.CancellationException
import java.lang.reflect.Field

/** Outcome of cold-start session and E2E hub recovery for background Android entrypoints. */
sealed interface SessionRecoveryResult {
    /** Session is active; [e2eReady] is true when [E2eContentHub.current] is installed. */
    data class Ready(
        val session: Session,
        val e2eReady: Boolean,
    ) : SessionRecoveryResult

    /** Confirmed absence of a persisted session (user logged out or never paired). */
    data object LoggedOut : SessionRecoveryResult

    /** Transient Android Keystore / IPC failure while loading persisted credentials. */
    data class TransientError(
        val cause: Throwable? = null,
    ) : SessionRecoveryResult
}

private const val SESSION_RECOVERY_TAG = "SessionRecovery"

private val lastLoadTransientErrorField: Field? by lazy {
    runCatching {
        SecretStore::class.java.getDeclaredField("lastLoadTransientError").apply {
            isAccessible = true
        }
    }.getOrNull()
}

internal fun hasTransientSecretLoadError(secrets: SecretStore): Boolean =
    runCatching {
        val field = lastLoadTransientErrorField ?: return false
        field.getBoolean(secrets)
    }.getOrDefault(false)

/**
 * Shared cold-start recovery for background services, broadcast receivers, and WorkManager workers.
 *
 * Calls [SecretStore.reloadIfNeeded] when RAM has no cached session, distinguishes transient
 * Android Keystore failures from a genuinely logged-out state, and ensures [E2eContentHub] is
 * installed with the persistent device key, machine pubkey cache, and TOFU pin store whenever
 * `E2eContentHub.current() == null`.
 */
fun ensureSessionAndE2eReady(secrets: SecretStore): SessionRecoveryResult {
    val session =
        try {
            secrets.current() ?: secrets.reloadIfNeeded()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(SESSION_RECOVERY_TAG, "Transient error recovering SecretStore session", t)
            return SessionRecoveryResult.TransientError(t)
        }

    if (session == null) {
        return if (hasTransientSecretLoadError(secrets)) {
            Log.w(SESSION_RECOVERY_TAG, "SecretStore still unavailable after transient Keystore error")
            SessionRecoveryResult.TransientError()
        } else {
            SessionRecoveryResult.LoggedOut
        }
    }

    var e2eReady = E2eContentHub.current() != null
    if (!e2eReady) {
        val installed =
            try {
                E2eContentHub.install(
                    store = secrets,
                    machineKeyCache = secrets,
                    machinePinStore = secrets,
                ) { secrets.current()?.fingerprint }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(SESSION_RECOVERY_TAG, "Transient error installing E2eContentHub", t)
                return SessionRecoveryResult.TransientError(t)
            }
        e2eReady = installed != null || E2eContentHub.current() != null
    }
    return SessionRecoveryResult.Ready(session = session, e2eReady = e2eReady)
}
