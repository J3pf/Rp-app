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
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.crypto.PromptAnswerSealResult
import dev.j3pf.rp.data.db.PromptDao
import dev.j3pf.rp.data.net.AnswerOutcome
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.data.secure.SecretStore
import dev.j3pf.rp.domain.model.toModel
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.ResolvedBy
import dev.j3pf.rp.protocol.RpJson

/** Reintenta una respuesta a prompt cuando vuelve la red (WorkManager *expedited*, PLAN-APP §3.2). */
@HiltWorker
class AnswerWorker
    @AssistedInject
    constructor(
        @Assisted context: Context,
        @Assisted params: WorkerParameters,
        private val api: RelayApi,
        private val promptDao: PromptDao,
        private val secrets: SecretStore,
        private val notifications: NotificationFactory,
        private val channels: NotificationChannels,
    ) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            val promptId = inputData.getString(KEY_PROMPT_ID) ?: return Result.failure()
            val expectedRelayId = inputData.getString(KEY_RELAY_ID)?.takeIf { it.isNotBlank() }

            val (session, e2eReady) =
                when (val recovery = ensureSessionAndE2eReady(secrets)) {
                    is SessionRecoveryResult.TransientError -> {
                        return if (runAttemptCount < MAX_ATTEMPTS) {
                            Result.retry()
                        } else {
                            PendingAnswerStore.delete(applicationContext, expectedRelayId, promptId)
                            notifications.showAnswerFailed(promptId)
                            Result.failure()
                        }
                    }
                    SessionRecoveryResult.LoggedOut -> {
                        PendingAnswerStore.delete(applicationContext, expectedRelayId, promptId)
                        return Result.failure()
                    }
                    is SessionRecoveryResult.Ready -> recovery.session to recovery.e2eReady
                }

            if (expectedRelayId != null && session.relayId != expectedRelayId) {
                PendingAnswerStore.delete(applicationContext, expectedRelayId, promptId)
                return Result.failure()
            }

            val storedRelayKey = expectedRelayId ?: session.relayId
            val answer =
                PendingAnswerStore.load(
                    context = applicationContext,
                    relayId = storedRelayKey,
                    promptId = promptId,
                    pushKey = session.pushKey,
                ) ?: inputData
                    .getString(KEY_ANSWER)
                    ?.let { runCatching { RpJson.decodeFromString(Answer.serializer(), it) }.getOrNull() }
                    ?: return Result.failure()

            val requiresEncryption = session.requiresStrictE2e
            val storedPrompt = promptDao.get(session.relayId, promptId)?.toModel()
            val agentId = inputData.getString(KEY_AGENT_ID)?.takeIf { it.isNotBlank() } ?: storedPrompt?.agentId.orEmpty()
            val machineId = inputData.getString(KEY_MACHINE_ID)?.takeIf { it.isNotBlank() }
            val wireAnswer =
                when (
                    val sealed =
                        E2eContentHub.sealPromptAnswer(
                            agentId = agentId,
                            promptId = promptId,
                            answer = answer,
                            requiresEncryption = requiresEncryption,
                            machineId = machineId,
                        )
                ) {
                    is PromptAnswerSealResult.Ready -> sealed.answer
                    is PromptAnswerSealResult.Refused -> {
                        if (!e2eReady && runAttemptCount < MAX_ATTEMPTS) {
                            return Result.retry()
                        }
                        PendingAnswerStore.delete(applicationContext, storedRelayKey, promptId)
                        notifications.showAnswerFailed(promptId)
                        return Result.failure()
                    }
                }
            return when (api.answerPrompt(promptId, wireAnswer)) {
                AnswerOutcome.Sent, AnswerOutcome.AlreadyResolved -> {
                    PendingAnswerStore.delete(applicationContext, storedRelayKey, promptId)
                    promptDao.markResolved(session.relayId, promptId, ResolvedBy.REMOTE, System.currentTimeMillis())
                    notifications.cancelPrompt(promptId)
                    Result.success()
                }
                AnswerOutcome.Queued -> {
                    if (runAttemptCount < MAX_ATTEMPTS) {
                        Result.retry()
                    } else {
                        PendingAnswerStore.delete(applicationContext, storedRelayKey, promptId)
                        notifications.showAnswerFailed(promptId)
                        Result.failure()
                    }
                }
                is AnswerOutcome.Failed -> {
                    PendingAnswerStore.delete(applicationContext, storedRelayKey, promptId)
                    notifications.showAnswerFailed(promptId)
                    Result.failure()
                }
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
            const val KEY_PROMPT_ID = "promptId"
            const val KEY_RELAY_ID = "relayId"
            const val KEY_ANSWER = "answer"
            const val KEY_AGENT_ID = "agentId"
            const val KEY_MACHINE_ID = "machineId"
            const val MAX_ATTEMPTS = 8
            private const val FOREGROUND_ID = 4201
        }
    }
