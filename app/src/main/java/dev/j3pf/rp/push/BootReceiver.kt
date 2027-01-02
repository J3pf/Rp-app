package dev.j3pf.rp.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import dagger.hilt.android.AndroidEntryPoint
import dev.j3pf.rp.data.repo.SettingsRepository
import dev.j3pf.rp.data.secure.SecretStore
import dev.j3pf.rp.di.AppScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** Arranca el canal directo al encender el teléfono o actualizar la app. */
@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {
    @Inject lateinit var secrets: SecretStore

    @Inject lateinit var settings: SettingsRepository

    @Inject @AppScope
    lateinit var scope: CoroutineScope

    internal var broadcastTimeoutMs: Long = BROADCAST_TIMEOUT_MS

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        val app = context.applicationContext
        scope.launch {
            try {
                val completed =
                    withTimeoutOrNull(broadcastTimeoutMs) {
                        when (val recovery = ensureSessionAndE2eReady(secrets)) {
                            is SessionRecoveryResult.Ready -> {
                                if (settings.current().directPush) {
                                    DirectPushService.start(app)
                                }
                            }
                            is SessionRecoveryResult.TransientError -> {
                                Log.w(TAG, "Deferred DirectPushService start after transient Keystore error", recovery.cause)
                            }
                            SessionRecoveryResult.LoggedOut -> Unit
                        }
                        true
                    }
                if (completed == null) {
                    Log.w(TAG, "Timed out handling boot broadcast action=${intent.action}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Unhandled error handling boot broadcast", e)
            } finally {
                pending.finish()
            }
        }
    }

    internal companion object {
        private const val TAG = "BootReceiver"
        internal const val BROADCAST_TIMEOUT_MS = 8_500L
    }
}
