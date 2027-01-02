package dev.j3pf.rp.platform

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.j3pf.rp.data.ports.BackgroundScheduler
import dev.j3pf.rp.protocol.PushCrypto
import dev.j3pf.rp.push.PendingAnswerStore
import dev.j3pf.rp.push.SendMessageWorker
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WorkManagerBackgroundScheduler
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : BackgroundScheduler {
        override fun enqueueOutboxFlush() = enqueueDrain()

        /**
         * Generic parameterless retry hook aligned with the outbox drain work chain
         * ([ExistingWorkPolicy.APPEND_OR_REPLACE]); per-prompt [dev.j3pf.rp.push.AnswerWorker]
         * retries are scheduled per `promptId` via `PromptsRepository.enqueueAnswer`.
         */
        override fun enqueueAnswerRetry() = enqueueDrain()

        override fun cancelAllWork() {
            WorkManager.getInstance(context).cancelAllWork()
            PendingAnswerStore.clearAll(context)
            PushCrypto.clearCachedKey()
        }

        private fun enqueueDrain() {
            WorkManager
                .getInstance(context)
                .enqueueUniqueWork(SEND_OUTBOX_WORK_NAME, SEND_OUTBOX_WORK_POLICY, buildSendRequest())
        }

        @VisibleForTesting
        internal fun buildSendRequest(): OneTimeWorkRequest =
            OneTimeWorkRequestBuilder<SendMessageWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()

        companion object {
            internal const val SEND_OUTBOX_WORK_NAME = "send-outbox"
            internal val SEND_OUTBOX_WORK_POLICY: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE
        }
    }
