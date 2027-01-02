package dev.j3pf.rp.push

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.AndroidEntryPoint
import dev.j3pf.rp.client.session.PushRegistrationResult
import dev.j3pf.rp.data.repo.SessionRepository
import dev.j3pf.rp.data.secure.SecretStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * Recepción FCM (opcional): descifra `c` con AES‑256‑GCM (pushKey del Keystore, AAD "rp1") y delega en
 * [PushRouter], igual que el canal directo (deduplicación por `promptId`).
 */
@AndroidEntryPoint
class RpMessagingService : FirebaseMessagingService() {
    @Inject lateinit var router: PushRouter

    @Inject lateinit var secrets: SecretStore

    override fun onMessageReceived(message: RemoteMessage) {
        // El servicio dispone de ~20 s en segundo plano; el trabajo es corto (descifrar + notificar).
        runCatching {
            runBlocking {
                val handled =
                    withTimeoutOrNull(FCM_HANDLE_TIMEOUT_MS) {
                        if (::secrets.isInitialized) {
                            ensureSessionAndE2eReady(secrets)
                        }
                        router.handleFcm(message.data)
                    }
                if (handled == null) {
                    Log.w(TAG, "Timed out handling FCM message kind=${message.data["k"]}")
                }
            }
        }.onFailure { e ->
            Log.e(TAG, "Error handling FCM message", e)
        }
    }

    override fun onNewToken(token: String) {
        if (::secrets.isInitialized) {
            val recovery = ensureSessionAndE2eReady(secrets)
            if (recovery is SessionRecoveryResult.Ready && recovery.session.isDirect) {
                return
            }
        }
        // Omit raw FCM token from WorkManager Data so it is never persisted in androidx_work_db.
        val req =
            OneTimeWorkRequestBuilder<FcmTokenWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
        WorkManager.getInstance(applicationContext).enqueueUniqueWork("fcm-token", ExistingWorkPolicy.REPLACE, req)
    }

    private companion object {
        const val TAG = "RpMessagingService"
        const val FCM_HANDLE_TIMEOUT_MS = 15_000L
    }
}

/** `onNewToken` → `PUT /v1/devices/me/push` con reintentos acotados. */
@HiltWorker
class FcmTokenWorker : CoroutineWorker {
    private val session: SessionRepository
    private val secrets: SecretStore?
    private val pushTokenProvider: PushTokenProvider?

    @AssistedInject
    constructor(
        @Assisted context: Context,
        @Assisted params: WorkerParameters,
        session: SessionRepository,
        secrets: SecretStore,
        pushTokenProvider: PushTokenProvider,
    ) : super(context, params) {
        this.session = session
        this.secrets = secrets
        this.pushTokenProvider = pushTokenProvider
    }

    internal constructor(
        context: Context,
        params: WorkerParameters,
        session: SessionRepository,
    ) : super(context, params) {
        this.session = session
        this.secrets = null
        this.pushTokenProvider = null
    }

    private class TokenBox(
        val value: String?,
    )

    override suspend fun doWork(): Result {
        val secretStore = secrets
        if (secretStore != null) {
            when (val recovery = ensureSessionAndE2eReady(secretStore)) {
                is SessionRecoveryResult.TransientError ->
                    return if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
                SessionRecoveryResult.LoggedOut -> return Result.success()
                is SessionRecoveryResult.Ready -> {
                    if (recovery.session.isDirect) return Result.success()
                }
            }
        }
        val tokenProvider = pushTokenProvider
        val tokenBox =
            if (tokenProvider != null) {
                withTimeoutOrNull(TOKEN_FETCH_TIMEOUT_MS) {
                    try {
                        TokenBox(tokenProvider.currentToken())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed fetching FCM token at run time", e)
                        null
                    }
                }
            } else {
                TokenBox(inputData.getString("token"))
            }
        if (tokenBox == null) {
            Log.w(TAG, "Timed out or failed fetching FCM token")
            return if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
        }
        val token = tokenBox.value ?: return Result.success()
        return when (session.registerFcmTokenResult(token)) {
            PushRegistrationResult.OK -> Result.success()
            PushRegistrationResult.PERMANENT_FAILURE -> Result.failure()
            PushRegistrationResult.RETRYABLE_FAILURE ->
                if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val TAG = "FcmTokenWorker"
        const val MAX_ATTEMPTS = 8
        const val TOKEN_FETCH_TIMEOUT_MS = 5_000L
    }
}
