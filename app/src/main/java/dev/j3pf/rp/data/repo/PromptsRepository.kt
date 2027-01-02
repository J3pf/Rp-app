package dev.j3pf.rp.data.repo

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.crypto.PromptAnswerSealResult
import dev.j3pf.rp.data.crypto.userMessage
import dev.j3pf.rp.data.db.AgentDao
import dev.j3pf.rp.data.db.PromptDao
import dev.j3pf.rp.data.net.AnswerOutcome
import dev.j3pf.rp.data.net.ApiResult
import dev.j3pf.rp.data.net.MessageBus
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.data.net.RelayConnection
import dev.j3pf.rp.data.net.WsReply
import dev.j3pf.rp.data.ports.PromptSheetGate
import dev.j3pf.rp.data.secure.SecretStore
import dev.j3pf.rp.di.AppScope
import dev.j3pf.rp.domain.model.toEntity
import dev.j3pf.rp.domain.model.toModelOrNull
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.AppWelcome
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.ErrorCodes
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptAnswerRequest
import dev.j3pf.rp.protocol.PromptAnswerResult
import dev.j3pf.rp.protocol.PromptResolved
import dev.j3pf.rp.protocol.ResolvedBy
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.protocol.Ulid
import dev.j3pf.rp.push.AnswerWorker
import dev.j3pf.rp.push.NotificationFactory
import dev.j3pf.rp.push.PendingAnswerStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class PromptsRepository
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val dao: PromptDao,
        private val secrets: SecretStore,
        private val bus: MessageBus,
        private val connection: RelayConnection,
        private val api: RelayApi,
        private val notifications: NotificationFactory,
        @AppScope private val scope: CoroutineScope,
        private val agentDao: AgentDao? = null,
    ) : PromptSheetGate {
        internal constructor(
            context: Context,
            dao: PromptDao,
            secrets: SecretStore,
            bus: MessageBus,
            connection: RelayConnection,
            api: RelayApi,
            notifications: NotificationFactory,
            scope: CoroutineScope,
        ) : this(context, dao, secrets, bus, connection, api, notifications, scope, agentDao = null)
        /** Todos los prompts abiertos, ordenados por peligro y antigüedad. */
        override val open: Flow<List<Prompt>> =
            secrets.session
                .flatMapLatest { s ->
                    if (s == null) emptyFlow() else dao.observeOpen(s.relayId).map { l -> l.mapNotNull { it.toModelOrNull() } }
                }.distinctUntilChanged()

        override fun openFor(agentId: String): Flow<List<Prompt>> =
            secrets.session
                .flatMapLatest { s ->
                    if (s == null) emptyFlow() else dao.observeOpenFor(s.relayId, agentId).map { l -> l.mapNotNull { it.toModelOrNull() } }
                }.distinctUntilChanged()

        override fun observe(promptId: String): Flow<Prompt?> =
            secrets.session
                .flatMapLatest { s ->
                    if (s == null) emptyFlow() else dao.observeOne(s.relayId, promptId).map { it?.toModelOrNull() }
                }.distinctUntilChanged()

        suspend fun get(promptId: String): Prompt? = secrets.current()?.let { dao.get(it.relayId, promptId)?.toModelOrNull() }

        override suspend fun clear() {
            dao.clearAll()
            PendingAnswerStore.clearAll(context)
        }

        override fun start() {
            bus.messages
                .onEach { env ->
                    try {
                        val relayId = secrets.current()?.relayId ?: return@onEach
                        val now = System.currentTimeMillis()
                        when (env.t) {
                            MsgType.APP_WELCOME -> {
                                val w = runCatching { env.body<AppWelcome>() }.getOrNull() ?: return@onEach
                                dao.syncWelcome(
                                    relayId,
                                    w.openPrompts.map { it.toEntity(relayId, now) },
                                    w.openPrompts.map { it.promptId },
                                    now,
                                )
                            }

                            MsgType.PROMPT_OPENED -> {
                                val p = runCatching { env.body<Prompt>() }.getOrNull() ?: return@onEach
                                // upsertOpen: un replay de prompt.opened no reabre un prompt ya respondido.
                                dao.upsertOpen(relayId, listOf(p.toEntity(relayId, now)), now)
                            }

                            MsgType.PROMPT_RESOLVED -> {
                                val r = runCatching { env.body<PromptResolved>() }.getOrNull() ?: return@onEach
                                dao.markResolved(relayId, r.promptId, r.by, now)
                                notifications.cancelPrompt(r.promptId)
                            }
                        }
                        if (env.t == MsgType.APP_WELCOME) dao.purgeResolved(now - 24 * 3600_000L)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e("PromptsRepository", "Error handling envelope ${env.t}", e)
                    }
                }.launchIn(scope)
        }

        /** Sincroniza la bandeja por HTTP (fallback sin WS). */
        override suspend fun refresh() {
            val relayId = secrets.current()?.relayId ?: return
            val res = api.openPrompts()
            if (res is ApiResult.Ok) {
                val now = System.currentTimeMillis()
                dao.syncWelcome(
                    relayId,
                    res.value.map { it.toEntity(relayId, now) },
                    res.value.map { it.promptId },
                    now,
                )
            }
        }

        /**
         * Responde por WS si está conectado; si no (o falla) por HTTP; sin red → WorkManager expedited.
         * "La primera respuesta gana": 409 = [AnswerOutcome.AlreadyResolved].
         */
        override suspend fun answer(
            promptId: String,
            answer: Answer,
        ): AnswerOutcome {
            val session = secrets.current() ?: return AnswerOutcome.Failed("sin sesión")
            val relayId = session.relayId
            val requiresEncryption = session.isDirect || !session.fingerprint.isNullOrBlank()
            val prompt = dao.get(relayId, promptId)?.toModelOrNull()
            val agentId = prompt?.agentId.orEmpty()
            val machineId =
                if (agentId.isNotEmpty()) {
                    agentDao?.get(relayId, agentId)?.machineId
                } else {
                    null
                }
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
                        Log.w("PromptsRepository", "Refusing plaintext prompt.answer promptId=$promptId: ${sealed.reason}")
                        return AnswerOutcome.Failed(sealed.reason.userMessage())
                    }
                }
            var outcome: AnswerOutcome? = null
            if (connection.isConnected) {
                val reply =
                    connection.request(
                        Envelope.of(MsgType.PROMPT_ANSWER, PromptAnswerRequest(promptId, wireAnswer), id = Ulid.new()),
                    )
                outcome =
                    when (reply) {
                        is WsReply.Ok -> {
                            val r = runCatching { reply.envelope.body<PromptAnswerResult>() }.getOrNull()
                            when {
                                r == null || r.ok -> AnswerOutcome.Sent
                                r.alreadyResolved -> AnswerOutcome.AlreadyResolved
                                r.reason == "agent_offline_queued" -> AnswerOutcome.Sent
                                else -> null
                            }
                        }

                        is WsReply.Error ->
                            when (reply.code) {
                                ErrorCodes.CONFLICT -> AnswerOutcome.AlreadyResolved
                                ErrorCodes.BAD_REQUEST,
                                ErrorCodes.UNAUTHORIZED,
                                "forbidden",
                                ErrorCodes.NOT_FOUND,
                                -> AnswerOutcome.Failed(reply.message.ifBlank { reply.code })
                                else -> null
                            }

                        else -> {
                            null
                        }
                    }
            }
            val result = outcome ?: api.answerPrompt(promptId, wireAnswer)
            when (result) {
                AnswerOutcome.Sent, AnswerOutcome.AlreadyResolved -> {
                    dao.markResolved(relayId, promptId, ResolvedBy.REMOTE, System.currentTimeMillis())
                    notifications.cancelPrompt(promptId)
                }

                AnswerOutcome.Queued -> {
                    enqueueAnswer(
                        context = context,
                        promptId = promptId,
                        answer = wireAnswer,
                        agentId = agentId.ifEmpty { null },
                        machineId = machineId,
                        relayId = relayId,
                        pushKey = session.pushKey,
                    )
                }

                is AnswerOutcome.Failed -> {}
            }
            return result
        }

        companion object {
            /** Cola un reintento con red disponible (también lo usa el receiver de la notificación). */
            fun enqueueAnswer(
                context: Context,
                promptId: String,
                answer: Answer,
                agentId: String? = null,
                machineId: String? = null,
                relayId: String? = null,
                pushKey: String? = null,
            ) {
                PendingAnswerStore.save(
                    context = context,
                    relayId = relayId,
                    promptId = promptId,
                    answer = answer,
                    pushKey = pushKey,
                )
                val data =
                    Data
                        .Builder()
                        .putString(AnswerWorker.KEY_PROMPT_ID, promptId)
                        .apply {
                            relayId?.takeIf { it.isNotBlank() }?.let { putString(AnswerWorker.KEY_RELAY_ID, it) }
                            agentId?.takeIf { it.isNotBlank() }?.let { putString(AnswerWorker.KEY_AGENT_ID, it) }
                            machineId?.takeIf { it.isNotBlank() }?.let { putString(AnswerWorker.KEY_MACHINE_ID, it) }
                        }.build()
                val req =
                    OneTimeWorkRequestBuilder<AnswerWorker>()
                        .setInputData(data)
                        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
                        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                        .build()
                WorkManager.getInstance(context).enqueueUniqueWork("answer-$promptId", ExistingWorkPolicy.KEEP, req)
            }
        }
    }
