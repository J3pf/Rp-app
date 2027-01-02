package dev.j3pf.rp.push

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dev.j3pf.rp.R
import dev.j3pf.rp.data.repo.ChatRepository
import dev.j3pf.rp.data.secure.SecretStore

/** Vacía la bandeja de salida (mensajes enviados sin red) con el mismo `clientMsgId` (idempotente). */
@HiltWorker
class SendMessageWorker : CoroutineWorker {
    private val chat: ChatRepository
    private val channels: NotificationChannels
    private val secrets: SecretStore?

    @AssistedInject
    constructor(
        @Assisted context: Context,
        @Assisted params: WorkerParameters,
        chat: ChatRepository,
        channels: NotificationChannels,
        secrets: SecretStore,
    ) : super(context, params) {
        this.chat = chat
        this.channels = channels
        this.secrets = secrets
    }

    internal constructor(
        context: Context,
        params: WorkerParameters,
        chat: ChatRepository,
        channels: NotificationChannels,
    ) : super(context, params) {
        this.chat = chat
        this.channels = channels
        this.secrets = null
    }

    override suspend fun doWork(): Result {
        val secretStore = secrets
        if (secretStore != null) {
            when (ensureSessionAndE2eReady(secretStore)) {
                is SessionRecoveryResult.TransientError ->
                    return if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
                SessionRecoveryResult.LoggedOut -> return Result.failure()
                is SessionRecoveryResult.Ready -> Unit
            }
        }
        return if (chat.flushOutbox()) {
            Result.success()
        } else if (runAttemptCount < MAX_ATTEMPTS) {
            Result.retry()
        } else {
            Result.failure()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        channels.ensureServiceChannel()
        val n =
            NotificationCompat
                .Builder(applicationContext, NotificationChannels.SERVICE_CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_rp)
                .setContentTitle(applicationContext.getString(R.string.notif_sending))
                .setOngoing(true)
                .build()
        return ForegroundInfo(FOREGROUND_ID, n)
    }

    companion object {
        const val MAX_ATTEMPTS = 8
        private const val FOREGROUND_ID = 4202
    }
}
