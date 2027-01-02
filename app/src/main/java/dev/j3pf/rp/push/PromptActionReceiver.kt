package dev.j3pf.rp.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.RemoteInput
import dagger.hilt.android.AndroidEntryPoint
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.crypto.PromptAnswerSealResult
import dev.j3pf.rp.data.crypto.SealResult
import dev.j3pf.rp.data.crypto.userMessage
import dev.j3pf.rp.data.db.AgentDao
import dev.j3pf.rp.data.db.OutboxDao
import dev.j3pf.rp.data.db.OutboxEntity
import dev.j3pf.rp.data.db.PromptDao
import dev.j3pf.rp.data.net.AnswerOutcome
import dev.j3pf.rp.data.net.ApiResult
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.data.repo.ChatRepository
import dev.j3pf.rp.data.repo.PromptsRepository
import dev.j3pf.rp.data.secure.SecretStore
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.di.AppScope
import dev.j3pf.rp.domain.model.toModel
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.Danger
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.PromptCategory
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.ResolvedBy
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.protocol.Ulid
import dev.j3pf.rp.protocol.UserMessage
import dev.j3pf.rp.util.stableId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.SocketTimeoutException
import javax.inject.Inject

/**
 * Acciones de las notificaciones (PLAN-APP §5.3): `onReceive → goAsync → api.answer (HTTPS directo, 8 s)`.
 * La lógica vive en [PromptActionHandler] para poder probarla sin Hilt.
 */
@AndroidEntryPoint
class PromptActionReceiver : BroadcastReceiver() {
    @Inject lateinit var handler: PromptActionHandler

    @Inject @AppScope
    lateinit var scope: CoroutineScope

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val pending = goAsync()
        val app = context.applicationContext
        scope.launch {
            try {
                val completed =
                    withTimeoutOrNull(BROADCAST_TIMEOUT_MS) {
                        handler.handle(app, intent)
                        true
                    }
                if (completed == null) {
                    Log.w("PromptActionReceiver", "Timed out handling notification action=${intent.action}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("PromptActionReceiver", "Unhandled error handling notification action=${intent.action}", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val BROADCAST_TIMEOUT_MS = 8_500L
        const val ACTION_ANSWER = "dev.j3pf.rp.action.ANSWER"
        const val ACTION_REPLY_AGENT = "dev.j3pf.rp.action.REPLY_AGENT"
        const val ACTION_MARK_READ = "dev.j3pf.rp.action.MARK_AS_READ"
        const val EXTRA_PROMPT_ID = "promptId"
        const val EXTRA_AGENT_ID = "agentId"
        const val EXTRA_AGENT_LABEL = "agentLabel"
        const val EXTRA_MACHINE_ID = "machineId"
        const val EXTRA_PROMPT_CATEGORY = "promptCategory"
        const val EXTRA_PROMPT_DANGER = "promptDanger"
        const val EXTRA_PROMPT_KIND = "promptKind"
        const val EXTRA_ALLOW_FREE_TEXT = "allowFreeText"
        const val EXTRA_NOTIF_ID = "notifId"
        const val EXTRA_NOTIF_TAG = "notifTag"
        const val EXTRA_ANSWER_KIND = "answerKind"
        const val EXTRA_OPTION_ID = "optionId"
        const val KEY_TEXT = "rp_reply_text"
        const val ANSWER_CONFIRM_YES = "confirm_yes"
        const val ANSWER_CONFIRM_NO = "confirm_no"
        const val ANSWER_OPTION = "option"
        const val ANSWER_TEXT = "text"
    }
}

/**
 * ```
 * handle(intent) → api.answer
 *   ok o 409 → se quita la notificación
 *   sin red  → "Sin conexión · se reintentará" + WorkManager expedited
 * ```
 * Tras pulsar, la notificación pasa a "Enviando…" de inmediato.
 */
class PromptActionHandler internal constructor(
    private val api: RelayApi,
    private val factory: NotificationFactory,
    private val promptDao: PromptDao,
    private val outboxDao: OutboxDao,
    private val secrets: SecretStore,
    private val agentDao: AgentDao?,
    private val httpTimeoutMs: Long,
) {
    @Inject
    constructor(
        api: RelayApi,
        factory: NotificationFactory,
        promptDao: PromptDao,
        outboxDao: OutboxDao,
        secrets: SecretStore,
        agentDao: AgentDao? = null,
    ) : this(api, factory, promptDao, outboxDao, secrets, agentDao = agentDao, httpTimeoutMs = HTTP_TIMEOUT_MS)

    internal constructor(
        api: RelayApi,
        factory: NotificationFactory,
        promptDao: PromptDao,
        outboxDao: OutboxDao,
        secrets: SecretStore,
    ) : this(api, factory, promptDao, outboxDao, secrets, agentDao = null, httpTimeoutMs = HTTP_TIMEOUT_MS)

    suspend fun handle(
        context: Context,
        intent: Intent,
    ) {
        when (intent.action) {
            PromptActionReceiver.ACTION_ANSWER -> handleAnswer(context, intent)
            PromptActionReceiver.ACTION_REPLY_AGENT -> handleReply(context, intent)
            PromptActionReceiver.ACTION_MARK_READ -> handleMarkRead(intent)
        }
    }

    private fun resolveSessionAndEnsureE2e(
        tag: String,
        notifId: Int,
        agentLabel: String,
        promptId: String?,
        agentId: String?,
    ): Session? =
        when (val recovery = ensureSessionAndE2eReady(secrets)) {
            is SessionRecoveryResult.Ready -> {
                if (!recovery.e2eReady) {
                    factory.showStatus(
                        tag = tag,
                        notifId = notifId,
                        agentLabel = agentLabel,
                        text = "No se pudo preparar el cifrado E2E; abre la app",
                        ongoing = false,
                        contentIntent = factory.openIntent(promptId, agentId, notifId),
                    )
                    null
                } else {
                    recovery.session
                }
            }
            is SessionRecoveryResult.TransientError -> {
                factory.showStatus(
                    tag = tag,
                    notifId = notifId,
                    agentLabel = agentLabel,
                    text = "Error temporal de credenciales; reintenta en la app",
                    ongoing = false,
                    contentIntent = factory.openIntent(promptId, agentId, notifId),
                )
                null
            }
            SessionRecoveryResult.LoggedOut -> null
        }

    private fun handleMarkRead(intent: Intent) {
        val tag = intent.getStringExtra(PromptActionReceiver.EXTRA_NOTIF_TAG) ?: return
        if (tag != NotificationFactory.SETTLED_TAG && tag != NotificationFactory.PROMPT_TAG) return
        val notifId = intent.getIntExtra(PromptActionReceiver.EXTRA_NOTIF_ID, -1)
        if (notifId < 0) return
        factory.cancelNotification(tag, notifId)
    }

    private suspend fun handleAnswer(
        context: Context,
        intent: Intent,
    ) {
        val promptId = intent.getStringExtra(PromptActionReceiver.EXTRA_PROMPT_ID) ?: return
        val answerKind = intent.getStringExtra(PromptActionReceiver.EXTRA_ANSWER_KIND)
        val fallbackCategory = intent.getStringExtra(PromptActionReceiver.EXTRA_PROMPT_CATEGORY)
        val fallbackDanger = intent.getStringExtra(PromptActionReceiver.EXTRA_PROMPT_DANGER)
        val fallbackKind = intent.getStringExtra(PromptActionReceiver.EXTRA_PROMPT_KIND)
        val fallbackAllowFreeText = intent.getBooleanExtra(PromptActionReceiver.EXTRA_ALLOW_FREE_TEXT, false)
        val notifId = intent.getIntExtra(PromptActionReceiver.EXTRA_NOTIF_ID, NotificationFactory.notificationId(promptId))
        val label = intent.getStringExtra(PromptActionReceiver.EXTRA_AGENT_LABEL).orEmpty()
        val intentAgentId = intent.getStringExtra(PromptActionReceiver.EXTRA_AGENT_ID)?.takeIf { it.isNotBlank() }
        val session =
            resolveSessionAndEnsureE2e(
                tag = NotificationFactory.PROMPT_TAG,
                notifId = notifId,
                agentLabel = label,
                promptId = promptId,
                agentId = intentAgentId,
            ) ?: return
        val storedPrompt = promptDao.get(session.relayId, promptId)?.toModel()
        val agentId = intentAgentId ?: storedPrompt?.agentId.orEmpty()
        if (
            isLockedAndAuthRequired(
                context = context,
                relayId = session.relayId,
                promptId = promptId,
                alwaysRequireWhenSettingEnabled = (answerKind == PromptActionReceiver.ANSWER_TEXT),
                fallbackCategory = fallbackCategory,
                fallbackDanger = fallbackDanger,
            )
        ) {
            factory.showStatus(
                tag = NotificationFactory.PROMPT_TAG,
                notifId = notifId,
                agentLabel = label,
                text = "Desbloquea para responder",
                ongoing = false,
                contentIntent = factory.openIntent(promptId, agentId.ifEmpty { null }, notifId),
            )
            return
        }
        if (
            requiresInAppApproval(
                storedPrompt = storedPrompt,
                answerKind = answerKind,
                fallbackCategory = fallbackCategory,
                fallbackDanger = fallbackDanger,
                fallbackKind = fallbackKind,
                fallbackAllowFreeText = fallbackAllowFreeText,
            )
        ) {
            factory.showStatus(
                tag = NotificationFactory.PROMPT_TAG,
                notifId = notifId,
                agentLabel = label,
                text = "Abre la app para aprobar",
                ongoing = false,
                contentIntent = factory.openIntent(promptId, agentId.ifEmpty { null }, notifId),
            )
            return
        }
        val answer =
            when (answerKind) {
                PromptActionReceiver.ANSWER_CONFIRM_YES -> {
                    Answer.confirm(true)
                }

                PromptActionReceiver.ANSWER_CONFIRM_NO -> {
                    Answer.confirm(false)
                }

                PromptActionReceiver.ANSWER_OPTION -> {
                    Answer.option(intent.getStringExtra(PromptActionReceiver.EXTRA_OPTION_ID) ?: return)
                }

                PromptActionReceiver.ANSWER_TEXT -> {
                    val text =
                        RemoteInput
                            .getResultsFromIntent(intent)
                            ?.getCharSequence(PromptActionReceiver.KEY_TEXT)
                            ?.toString()
                            ?.trim()
                    if (text.isNullOrEmpty()) return
                    Answer.text(text)
                }

                else -> {
                    return
                }
            }
        val requiresEncryption = session.requiresStrictE2e
        val machineId =
            intent.getStringExtra(PromptActionReceiver.EXTRA_MACHINE_ID)?.takeIf { it.isNotBlank() }
                ?: if (agentId.isNotEmpty()) agentDao?.get(session.relayId, agentId)?.machineId else null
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
                    Log.w("PromptActionHandler", "Refusing plaintext prompt.answer promptId=$promptId: ${sealed.reason}")
                    factory.showStatus(
                        tag = NotificationFactory.PROMPT_TAG,
                        notifId = notifId,
                        agentLabel = label,
                        text = sealed.reason.userMessage(),
                        ongoing = false,
                        contentIntent = factory.openIntent(promptId, agentId.ifEmpty { null }, notifId),
                    )
                    return
                }
            }
        factory.showSending(notifId, label)
        val outcome =
            withTimeoutOrNull(httpTimeoutMs) {
                api.answerPrompt(promptId, wireAnswer)
            } ?: AnswerOutcome.Queued
        when (outcome) {
            AnswerOutcome.Sent, AnswerOutcome.AlreadyResolved -> {
                // 409 = ya respondido en otro lugar → también se asienta.
                promptDao.markResolved(session.relayId, promptId, ResolvedBy.REMOTE, System.currentTimeMillis())
                factory.cancelPrompt(promptId)
            }

            AnswerOutcome.Queued -> {
                factory.showRetrying(notifId, label)
                PromptsRepository.enqueueAnswer(
                    context,
                    promptId,
                    wireAnswer,
                    agentId = agentId.ifEmpty { null },
                    machineId = machineId,
                    relayId = session.relayId,
                    pushKey = session.pushKey,
                )
            }

            is AnswerOutcome.Failed -> {
                factory.showAnswerFailed(promptId)
            }
        }
    }

    /** "Responder" en la notificación de agente terminado → `POST /v1/agents/{id}/messages`. */
    private suspend fun handleReply(
        context: Context,
        intent: Intent,
    ) {
        val agentId = intent.getStringExtra(PromptActionReceiver.EXTRA_AGENT_ID) ?: return
        val notifId = intent.getIntExtra(PromptActionReceiver.EXTRA_NOTIF_ID, stableId("settled:$agentId"))
        val label = intent.getStringExtra(PromptActionReceiver.EXTRA_AGENT_LABEL).orEmpty()
        val s =
            resolveSessionAndEnsureE2e(
                tag = NotificationFactory.SETTLED_TAG,
                notifId = notifId,
                agentLabel = label,
                promptId = null,
                agentId = agentId,
            ) ?: return
        if (isLockedAndAuthRequired(context, relayId = s.relayId, alwaysRequireWhenSettingEnabled = true)) {
            factory.showStatus(
                tag = NotificationFactory.SETTLED_TAG,
                notifId = notifId,
                agentLabel = label,
                text = "Desbloquea para responder",
                ongoing = false,
                contentIntent = factory.openIntent(null, agentId, notifId),
            )
            return
        }
        val text =
            RemoteInput
                .getResultsFromIntent(intent)
                ?.getCharSequence(PromptActionReceiver.KEY_TEXT)
                ?.toString()
                ?.trim()
        if (text.isNullOrEmpty()) return
        val targetAgent = agentDao?.get(s.relayId, agentId)
        if (factory.requireUnlockToApprove() && targetAgent?.gentleMode == "auto") {
            factory.showStatus(
                tag = NotificationFactory.SETTLED_TAG,
                notifId = notifId,
                agentLabel = label,
                text = "Abre la app para responder",
                ongoing = false,
                contentIntent = factory.openIntent(null, agentId, notifId),
            )
            return
        }
        // Fail closed on pinned or enc1 peers: never downgrade to plaintext or enqueue unsealed text.
        val clientMsgId = Ulid.new()
        val requiresEncryption = s.requiresStrictE2e
        val machineId =
            intent.getStringExtra(PromptActionReceiver.EXTRA_MACHINE_ID)?.takeIf { it.isNotBlank() }
                ?: targetAgent?.machineId
        val sealedText =
            when (
                val res =
                    E2eContentHub.sealForAgentChecked(
                        agentId = agentId,
                        plain = text,
                        type = MsgType.USER_MESSAGE,
                        id = clientMsgId,
                        requiresEncryption = requiresEncryption,
                        machineId = machineId,
                    )
            ) {
                is SealResult.Sealed -> res.value
                is SealResult.Clear -> res.value
                is SealResult.Refused -> {
                    Log.w("PromptActionHandler", "Refusing plaintext reply to agent=$agentId: ${res.reason}")
                    factory.showStatus(
                        tag = NotificationFactory.SETTLED_TAG,
                        notifId = notifId,
                        agentLabel = label,
                        text = res.reason.userMessage(),
                        ongoing = false,
                        contentIntent = factory.openIntent(null, agentId, notifId),
                    )
                    return
                }
            }
        factory.showSending(notifId, label, tag = NotificationFactory.SETTLED_TAG)
        val msg =
            UserMessage(
                agentId = agentId,
                clientMsgId = clientMsgId,
                text = sealedText,
                deviceId = s.deviceId,
            )
        outboxDao.put(
            OutboxEntity(
                msg.clientMsgId,
                s.relayId,
                agentId,
                RpJson.encodeToString(UserMessage.serializer(), msg),
                0,
                System.currentTimeMillis(),
            ),
        )
        val r =
            withTimeoutOrNull(httpTimeoutMs) {
                api.sendMessage(msg)
            } ?: ApiResult.Network(SocketTimeoutException("Prompt reply HTTP timeout"))
        when (r) {
            is ApiResult.Ok -> {
                outboxDao.delete(msg.clientMsgId)
                factory.cancelNotification(NotificationFactory.SETTLED_TAG, notifId)
            }

            is ApiResult.Http -> {
                if (r.code in 400..499 && r.code != 429 && r.code != 401 && r.code != 403) {
                    outboxDao.delete(msg.clientMsgId)
                    factory.showStatus(
                        tag = NotificationFactory.SETTLED_TAG,
                        notifId = notifId,
                        agentLabel = label,
                        text = "No se pudo enviar el mensaje",
                        ongoing = false,
                        contentIntent = factory.openIntent(null, agentId, notifId),
                    )
                } else {
                    factory.showRetrying(notifId, label, tag = NotificationFactory.SETTLED_TAG)
                    ChatRepository.enqueueSend(context)
                }
            }

            is ApiResult.Network -> {
                factory.showRetrying(notifId, label, tag = NotificationFactory.SETTLED_TAG)
                ChatRepository.enqueueSend(context)
            }
        }
    }

    private fun requiresInAppApproval(
        storedPrompt: dev.j3pf.rp.protocol.Prompt?,
        answerKind: String?,
        fallbackCategory: String?,
        fallbackDanger: String?,
        fallbackKind: String?,
        fallbackAllowFreeText: Boolean,
    ): Boolean {
        if (storedPrompt?.redacted == true) return true
        val effectiveCategory = storedPrompt?.category ?: fallbackCategory
        val effectiveDanger = storedPrompt?.danger ?: fallbackDanger
        val effectiveKind = storedPrompt?.kind ?: fallbackKind
        val effectiveAllowFreeText = storedPrompt?.allowFreeText ?: fallbackAllowFreeText
        val isHighDanger = effectiveDanger == Danger.HIGH
        val isQuestionnaire = effectiveKind == PromptKind.QUESTIONNAIRE
        val isReviewConsent =
            effectiveKind == PromptKind.SELECT &&
                effectiveCategory == PromptCategory.PERMISSION &&
                !effectiveAllowFreeText
        val isEditablePermission =
            effectiveCategory == PromptCategory.PERMISSION &&
                (effectiveAllowFreeText || answerKind == PromptActionReceiver.ANSWER_TEXT)
        return isHighDanger || isQuestionnaire || isReviewConsent || isEditablePermission
    }

    private suspend fun isLockedAndAuthRequired(
        context: Context,
        relayId: String? = null,
        promptId: String? = null,
        alwaysRequireWhenSettingEnabled: Boolean = false,
        fallbackCategory: String? = null,
        fallbackDanger: String? = null,
    ): Boolean {
        val km = runCatching { context.getSystemService(android.app.KeyguardManager::class.java) }.getOrNull()
        if (km?.isDeviceLocked != true) return false
        if (!factory.requireUnlockToApprove()) return false
        if (alwaysRequireWhenSettingEnabled) return true
        if (promptId == null) return true
        val activeRelayId = relayId ?: secrets.current()?.relayId ?: return true
        val prompt = promptDao.get(activeRelayId, promptId)?.toModel()
        if (prompt != null) {
            return prompt.category == PromptCategory.PERMISSION || prompt.danger == Danger.HIGH
        }
        if (fallbackCategory == null && fallbackDanger == null) return true
        return fallbackCategory == PromptCategory.PERMISSION || fallbackDanger == Danger.HIGH
    }

    companion object {
        internal const val HTTP_TIMEOUT_MS = 6_000L
    }
}
