package dev.j3pf.rp.data.repo

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.j3pf.rp.chat.ChatReducer
import dev.j3pf.rp.chat.ChatState
import dev.j3pf.rp.client.chat.ChatDeliveryPolicy
import dev.j3pf.rp.client.chat.ChatPlatform
import dev.j3pf.rp.client.chat.ChatSessionRegistry
import dev.j3pf.rp.client.chat.ChatSocketConnection
import dev.j3pf.rp.client.chat.OutboxItem
import dev.j3pf.rp.client.chat.PERSISTED_EVENTS
import dev.j3pf.rp.client.chat.TextSealResult
import dev.j3pf.rp.data.chat.HeldDraftReconciler
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.crypto.SealResult
import dev.j3pf.rp.data.crypto.userMessage
import dev.j3pf.rp.data.db.AgentDao
import dev.j3pf.rp.data.db.ChatDao
import dev.j3pf.rp.data.db.ChatRecordEntity
import dev.j3pf.rp.data.db.InMemoryDraftStore
import dev.j3pf.rp.data.db.InMemoryHeldDraftStore
import dev.j3pf.rp.data.db.OutboxDao
import dev.j3pf.rp.data.db.OutboxEntity
import dev.j3pf.rp.data.db.RecordKind
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.net.MessageBus
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.data.net.RelayConnection
import dev.j3pf.rp.data.net.WsReply
import dev.j3pf.rp.data.ports.ChatSessionGate
import dev.j3pf.rp.data.ports.DraftStore
import dev.j3pf.rp.data.ports.HeldDraftStore
import dev.j3pf.rp.data.secure.SecretStore
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.di.AppScope
import dev.j3pf.rp.protocol.AgentEvent
import dev.j3pf.rp.protocol.AgentHistory
import dev.j3pf.rp.protocol.AttachmentRef
import dev.j3pf.rp.protocol.Delivery
import dev.j3pf.rp.protocol.DeliveryMethod
import dev.j3pf.rp.protocol.Entry
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.protocol.Ulid
import dev.j3pf.rp.protocol.UserMessage
import dev.j3pf.rp.protocol.str
import dev.j3pf.rp.push.SendMessageWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import dev.j3pf.rp.client.chat.ChatSession as SharedChatSession
import dev.j3pf.rp.data.ports.ChatSession as ChatSessionPort

@Singleton
class ChatRepository
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val chatDao: ChatDao,
        private val outboxDao: OutboxDao,
        private val connection: RelayConnection,
        private val bus: MessageBus,
        private val secrets: SecretStore,
        private val prompts: PromptsRepository,
        private val api: RelayApi,
        @AppScope private val scope: CoroutineScope,
        private val agentDao: AgentDao,
        private val heldDraftStore: HeldDraftStore,
        private val draftStore: DraftStore,
    ) : ChatSessionGate {
        internal constructor(
            context: Context,
            chatDao: ChatDao,
            outboxDao: OutboxDao,
            connection: RelayConnection,
            bus: MessageBus,
            secrets: SecretStore,
            prompts: PromptsRepository,
            api: RelayApi,
            scope: CoroutineScope,
            agentDao: AgentDao,
        ) : this(
            context = context,
            chatDao = chatDao,
            outboxDao = outboxDao,
            connection = connection,
            bus = bus,
            secrets = secrets,
            prompts = prompts,
            api = api,
            scope = scope,
            agentDao = agentDao,
            heldDraftStore = InMemoryHeldDraftStore(),
            draftStore = InMemoryDraftStore(),
        )

        private val persisted = AtomicInteger(0)
        private val agentMachineIdsLock = Any()
        private val agentMachineIds =
            object : LinkedHashMap<String, String>(64, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
                    size > MAX_CACHED_AGENT_MACHINE_IDS
            }

        internal fun cachedAgentMachineId(agentId: String): String? =
            synchronized(agentMachineIdsLock) { agentMachineIds[agentId] }

        internal fun forgetAgentMachineId(agentId: String) {
            synchronized(agentMachineIdsLock) { agentMachineIds.remove(agentId) }
        }

        private suspend fun cacheAgentMachineId(agentId: String) {
            val relayId = secrets.current()?.relayId ?: return
            val machineId = agentDao.get(relayId, agentId)?.machineId?.takeIf { it.isNotBlank() }
            synchronized(agentMachineIdsLock) {
                if (machineId != null) {
                    agentMachineIds[agentId] = machineId
                } else {
                    agentMachineIds.remove(agentId)
                }
            }
        }
        private val bufferMutex = Mutex()
        private val flushMutex = Mutex()
        private val pendingEvents = ArrayList<ChatRecordEntity>(EVENT_BATCH_MAX_SIZE)
        private var flushJob: Job? = null

        internal suspend fun flushPendingEvents() {
            flushMutex.withLock {
                val batch =
                    bufferMutex.withLock {
                        val jobToCancel = flushJob
                        flushJob = null
                        if (jobToCancel != currentCoroutineContext()[Job]) {
                            jobToCancel?.cancel()
                        }
                        if (pendingEvents.isEmpty()) {
                            emptyList()
                        } else {
                            ArrayList(pendingEvents).also { pendingEvents.clear() }
                        }
                    }
                if (batch.isEmpty()) return@withLock
                chatDao.insert(batch)
                val previousBucket = persisted.get() / TRIM_EVERY_N_EVENTS
                val newTotal = persisted.addAndGet(batch.size)
                if (newTotal / TRIM_EVERY_N_EVENTS > previousBucket) {
                    batch
                        .map { it.relayId to it.agentId }
                        .distinct()
                        .forEach { (rId, aId) -> chatDao.trim(rId, aId, MAX_PERSISTED_RECORDS) }
                }
            }
        }

        internal suspend fun persistEventDirect(
            agentId: String,
            event: AgentEvent,
        ) = chatPlatform.persistEvent(agentId, event)

        internal suspend fun loadInitialStateDirect(agentId: String): ChatState? = chatPlatform.loadInitialState(agentId)

        private val chatPlatform =
            object : ChatPlatform {
                override fun currentSession(): Session? = secrets.current()

                override suspend fun touchAgent(
                    relayId: String,
                    agentId: String,
                    timestamp: Long,
                ) {
                    // Do not overwrite server heartbeat `AgentEntity.lastSeenAt` with local device wall clock.
                }

                override suspend fun putOutbox(
                    relayId: String,
                    msg: UserMessage,
                    createdAt: Long,
                ) {
                    outboxDao.put(
                        OutboxEntity(
                            clientMsgId = msg.clientMsgId,
                            relayId = relayId,
                            agentId = msg.agentId,
                            json = RpJson.encodeToString(UserMessage.serializer(), msg),
                            attempts = 0,
                            createdAt = createdAt,
                        ),
                    )
                }

                override suspend fun deleteOutbox(clientMsgId: String) {
                    outboxDao.delete(clientMsgId)
                }

                override suspend fun isOutboxPending(
                    relayId: String,
                    clientMsgId: String,
                ): Boolean = outboxDao.get(clientMsgId)?.relayId == relayId

                override suspend fun findOutboxMessage(
                    relayId: String,
                    clientMsgId: String,
                ): UserMessage? {
                    val item = outboxDao.get(clientMsgId)?.takeIf { it.relayId == relayId } ?: return null
                    return runCatching { RpJson.decodeFromString(UserMessage.serializer(), item.json) }.getOrNull()
                }

                override suspend fun allPendingOutbox(relayId: String): List<OutboxItem> =
                    outboxDao.all(relayId).map { o ->
                        OutboxItem(
                            clientMsgId = o.clientMsgId,
                            message = runCatching { RpJson.decodeFromString(UserMessage.serializer(), o.json) }.getOrNull(),
                        )
                    }

                override suspend fun clearOutbox() {
                    outboxDao.clear()
                }

                override suspend fun loadInitialState(agentId: String): ChatState? {
                    val relayId = secrets.current()?.relayId ?: return null
                    cacheAgentMachineId(agentId)
                    flushPendingEvents()
                    val fetched = chatDao.recent(relayId, agentId, INITIAL_ROOM_RECORDS + 1)
                    if (fetched.isEmpty()) return null
                    val roomTruncated = fetched.size > INITIAL_ROOM_RECORDS
                    val records = if (roomTruncated) fetched.takeLast(INITIAL_ROOM_RECORDS) else fetched
                    var s = ChatState()
                    val entryRecords = records.filter { it.kind == RecordKind.ENTRY }
                    val eventRecords = records.filter { it.kind == RecordKind.EVENT }.sortedBy { it.seq }
                    val entries =
                        entryRecords
                            .mapNotNull { runCatching { RpJson.decodeFromString(Entry.serializer(), it.json) }.getOrNull() }
                    val epoch = records.lastOrNull { it.epoch != null }?.epoch
                    if (entries.isNotEmpty()) {
                        val maxEntrySeq = entryRecords.maxOfOrNull { it.seq } ?: 0L
                        s = ChatReducer.applyEntries(s, entries, epoch)
                        if (maxEntrySeq > s.lastSeq) s = s.copy(lastSeq = maxEntrySeq)
                    }
                    for (r in eventRecords) {
                        val ev = runCatching { RpJson.decodeFromString(AgentEvent.serializer(), r.json) }.getOrNull() ?: continue
                        s = ChatReducer.reduce(s, ev)
                    }
                    val metaRow = chatDao.paginationMeta(relayId, agentId)
                    val meta =
                        metaRow
                            ?.takeIf { epoch == null || it.epoch == null || it.epoch == epoch }
                            ?.let { runCatching { RpJson.decodeFromString(ChatPaginationMeta.serializer(), it.json) }.getOrNull() }
                    val earliestEventSeq = eventRecords.firstOrNull()?.seq
                    val totalEntries = if (roomTruncated && earliestEventSeq == null) chatDao.entryCount(relayId, agentId) else entryRecords.size
                    val droppedEntries = (totalEntries - entryRecords.size).coerceAtLeast(0)
                    s =
                        when {
                            roomTruncated && earliestEventSeq != null -> {
                                s.copy(
                                    hasMoreOlder = true,
                                    oldestSeq = earliestEventSeq,
                                    oldestEntryIndex = null,
                                    hasEarlierHistory = meta?.hasEarlierHistory == true,
                                    historyBefore = meta?.historyBefore,
                                )
                            }

                            roomTruncated -> {
                                val baseIndex = meta?.oldestEntryIndex ?: 0
                                val computedOldestEntryIndex = (baseIndex + droppedEntries).coerceAtLeast(1)
                                s.copy(
                                    hasMoreOlder = true,
                                    oldestSeq = null,
                                    oldestEntryIndex = computedOldestEntryIndex,
                                    hasEarlierHistory = meta?.hasEarlierHistory == true,
                                    historyBefore = meta?.historyBefore,
                                )
                            }

                            meta != null -> {
                                s.copy(
                                    hasMoreOlder = meta.hasMoreOlder,
                                    oldestSeq = meta.oldestSeq,
                                    oldestEntryIndex = meta.oldestEntryIndex,
                                    hasEarlierHistory = meta.hasEarlierHistory,
                                    historyBefore = meta.historyBefore,
                                )
                            }

                            else -> s
                        }
                    return s
                }

                override suspend fun persistHistory(
                    agentId: String,
                    history: AgentHistory,
                    epochChanged: Boolean,
                ) {
                    val relayId = secrets.current()?.relayId ?: return
                    flushPendingEvents()
                    val existingCount = chatDao.count(relayId, agentId)
                    val earliestEventSeq = history.events.minOfOrNull { it.seq }
                    val snapshotSeq =
                        earliestEventSeq?.let { (it - 1L).coerceAtLeast(0L) }
                            ?: (history.liveFromSeq ?: 0L).coerceAtLeast(0L)
                    val entryRows =
                        history.entries.map {
                            ChatRecordEntity(
                                relayId = relayId,
                                agentId = agentId,
                                kind = RecordKind.ENTRY,
                                epoch = history.epoch,
                                seq = snapshotSeq,
                                json = RpJson.encodeToString(Entry.serializer(), it),
                            )
                        }
                    val eventRows =
                        history.events
                            .filter { it.e.str("type") in PERSISTED_EVENTS }
                            .map { ev ->
                                val normalized = ev.copy(epoch = ev.epoch ?: history.epoch)
                                ChatRecordEntity(
                                    relayId = relayId,
                                    agentId = agentId,
                                    kind = RecordKind.EVENT,
                                    epoch = normalized.epoch,
                                    seq = normalized.seq,
                                    json = RpJson.encodeToString(AgentEvent.serializer(), normalized),
                                )
                            }
                    val updatePagination = epochChanged || entryRows.isNotEmpty() || existingCount == 0
                    val paginationRow =
                        if (updatePagination) {
                            ChatRecordEntity(
                                relayId = relayId,
                                agentId = agentId,
                                kind = RecordKind.PAGINATION,
                                epoch = history.epoch,
                                seq = snapshotSeq,
                                json =
                                    RpJson.encodeToString(
                                        ChatPaginationMeta.serializer(),
                                        ChatPaginationMeta(
                                            hasMoreOlder = history.hasMoreOlder,
                                            oldestSeq = history.oldestSeq,
                                            oldestEntryIndex = history.oldestEntryIndex,
                                            hasEarlierHistory = history.hasEarlierHistory,
                                            historyBefore = history.historyBefore,
                                        ),
                                    ),
                            )
                        } else {
                            null
                        }
                    chatDao.replaceHistory(
                        relayId = relayId,
                        agentId = agentId,
                        epoch = history.epoch,
                        epochChanged = epochChanged,
                        entryRows = entryRows,
                        liveFromSeq = history.liveFromSeq,
                        eventRows = eventRows,
                        keep = MAX_PERSISTED_RECORDS,
                        paginationRow = paginationRow,
                    )
                }

                override suspend fun persistEvent(
                    agentId: String,
                    event: AgentEvent,
                ) {
                    val relayId = secrets.current()?.relayId ?: return
                    val record =
                        ChatRecordEntity(
                            relayId = relayId,
                            agentId = agentId,
                            kind = RecordKind.EVENT,
                            epoch = event.epoch,
                            seq = event.seq,
                            json = RpJson.encodeToString(AgentEvent.serializer(), event),
                        )
                    val evType = event.e.str("type")
                    val shouldFlushNow =
                        bufferMutex.withLock {
                            pendingEvents.add(record)
                            val immediate =
                                pendingEvents.size >= EVENT_BATCH_MAX_SIZE ||
                                    evType in IMMEDIATE_FLUSH_EVENTS
                            if (!immediate && flushJob?.isActive != true) {
                                flushJob =
                                    scope.launch {
                                        delay(EVENT_FLUSH_DELAY_MS)
                                        flushPendingEvents()
                                    }
                            }
                            immediate
                        }
                    if (shouldFlushNow) {
                        flushPendingEvents()
                    }
                }

                override suspend fun clearChat(relayId: String) {
                    flushMutex.withLock {
                        bufferMutex.withLock {
                            pendingEvents.removeAll { it.relayId == relayId }
                            if (pendingEvents.isEmpty()) {
                                val jobToCancel = flushJob
                                flushJob = null
                                if (jobToCancel != currentCoroutineContext()[Job]) {
                                    jobToCancel?.cancel()
                                }
                            }
                        }
                        chatDao.clear(relayId)
                    }
                }

                override fun enqueueBackgroundSend() {
                    enqueueSend(context)
                }
            }

        private val chatConnection =
            object : ChatSocketConnection {
                override val isConnected: Boolean get() = connection.isConnected
                override val state: StateFlow<ConnState> get() = connection.state
                override val messages: Flow<Envelope> get() = bus.messages

                override fun send(env: Envelope): Boolean = connection.send(env)

                override suspend fun request(
                    env: Envelope,
                    timeoutMs: Long,
                ): WsReply = connection.request(env, timeoutMs)
            }

        private val deliveryPolicy =
            ChatDeliveryPolicy(
                scope = scope,
                platform = chatPlatform,
                isWsConnected = { connection.isConnected },
                requestWs = { connection.request(it) },
                httpSendMessage = { api.sendMessage(it) },
                newId = { Ulid.new() },
                now = { System.currentTimeMillis() },
                bumpOutboxAttempt = { clientMsgId ->
                    outboxDao.bump(clientMsgId)
                    outboxDao.get(clientMsgId)?.attempts
                },
                // Direct mode / enc1: fail closed whenever a pinned or enc1 peer cannot derive a valid key.
                sealTextResult = { agentId, text, clientMsgId ->
                    val session = secrets.current()
                    val requiresEncryption = session?.isDirect == true || !session?.fingerprint.isNullOrBlank()
                    val machineId = cachedAgentMachineId(agentId)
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
                        is SealResult.Sealed -> TextSealResult.Ok(res.value)
                        is SealResult.Clear -> TextSealResult.Ok(res.value)
                        is SealResult.Refused -> TextSealResult.Refused(res.reason.userMessage())
                    }
                },
                onOutboxRejected = { msg, ack ->
                    val reconciled = HeldDraftReconciler(heldDraftStore).onAsyncAck(ack)
                    if (reconciled.hasRestored) {
                        val relayId = currentRelayId()
                        val existing = draftStore.get(relayId, msg.agentId)?.text.orEmpty()
                        val merged = HeldDraftReconciler.prependRestoredToDraft(reconciled.restoredTexts, existing)
                        if (merged.isNotBlank()) {
                            draftStore.put(relayId, msg.agentId, merged, System.currentTimeMillis())
                        }
                    }
                },
            )

        /** Runs an operation on the repository scope so navigating back mid-send does not strand the outbox. */
        internal fun <T> runInRepositoryScope(block: suspend () -> T): Deferred<T> = scope.async { block() }

        internal fun currentRelayId(): String = secrets.current()?.relayId ?: "local"

        internal suspend fun pendingOutboxClientMsgIds(agentId: String): Set<String> =
            outboxDao.listClientMsgIds(currentRelayId(), agentId).toSet()

        private val registry =
            ChatSessionRegistry<ChatSession>(
                create = { agentId -> ChatSession(agentId) },
                onStart = { it.start() },
                onStop = { it.stop() },
            )

        /** Sesión de chat de un agente; la primera llamada la crea y la arranca. */
        override fun open(agentId: String): ChatSession = registry.open(agentId)

        override fun release(agentId: String) {
            registry.release(agentId)
            forgetAgentMachineId(agentId)
        }

        inner class ChatSession(
            override val agentId: String,
        ) : ChatSessionPort {
            private val core =
                SharedChatSession(
                    agentId = agentId,
                    scope = scope,
                    platform = chatPlatform,
                    connection = chatConnection,
                    deliveryPolicy = deliveryPolicy,
                    promptFlow = { id -> prompts.openFor(id) },
                    newId = { Ulid.new() },
                    now = { System.currentTimeMillis() },
                )

            private var telemetryJob: Job? = null

            override val state: StateFlow<ChatState> get() = core.state
            override val syncing: StateFlow<Boolean> get() = core.syncing
            override val loadingOlder: StateFlow<Boolean> get() = core.loadingOlder
            override val historySnapshots: Flow<ChatState> get() = core.historySnapshots
            override val rejectedAcks: Flow<dev.j3pf.rp.protocol.UserMessageAck> get() = core.rejectedAcks

            override fun start() {
                core.start()
                if (telemetryJob == null) {
                    telemetryJob =
                        core.state
                            .filter { st -> !(st.epoch == null && st.items.isEmpty() && st.todos.isEmpty() && st.tools.isEmpty()) }
                            .distinctUntilChanged { a, b -> a.todos === b.todos && a.tools === b.tools && a.working == b.working }
                            .map { st -> Triple(st.todoCompletedCount, st.todoTotalCount, st.activeTaskLabel()) }
                            .distinctUntilChanged()
                            .onEach { (completed, total, activeTask) ->
                                val relayId = secrets.current()?.relayId ?: return@onEach
                                agentDao.updateTelemetry(relayId, agentId, completed, total, activeTask)
                            }.launchIn(scope)
                }
            }

            override fun stop() {
                telemetryJob?.cancel()
                telemetryJob = null
                core.stop()
                scope.launch { flushPendingEvents() }
            }

            override suspend fun subscribe() = core.subscribe()

            override suspend fun loadOlder() = core.loadOlder()

            override suspend fun send(
                text: String,
                attachments: List<AttachmentRef>,
                delivery: String,
                method: String,
                asCommand: Boolean,
                clientMsgId: String?,
            ): SendResult {
                cacheAgentMachineId(agentId)
                return core.send(text, attachments, delivery, method, asCommand, clientMsgId)
            }

            override fun abort() = core.abort()

            override suspend fun abortAndWait(): WsReply = core.abortAndWait()

            override fun removeLocal(clientMsgId: String) = core.removeLocal(clientMsgId)

            override suspend fun retry(clientMsgId: String): SendResult {
                cacheAgentMachineId(agentId)
                return core.retry(clientMsgId)
            }
        }

        /** Vuelca la bandeja de salida (lo llama el Worker). Devuelve `true` si no queda nada pendiente. */
        override suspend fun flushOutbox(): Boolean {
            val relayId = secrets.current()?.relayId
            if (relayId != null) {
                outboxDao
                    .all(relayId)
                    .map { it.agentId }
                    .distinct()
                    .forEach { cacheAgentMachineId(it) }
            }
            return deliveryPolicy.flushOutbox()
        }

        /**
         * Sends a one-shot quick message from Home directly via [deliveryPolicy] + optional [HeldDraftStore],
         * preserving E2E fail-closed sealing without requiring a full chat subscription.
         */
        suspend fun sendQuickMessage(
            agentId: String,
            text: String,
            heldDraftStore: HeldDraftStore? = null,
        ): SendResult {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return SendResult.Failed("Mensaje vacío")
            cacheAgentMachineId(agentId)
            val isSlash = trimmed.startsWith("/")
            val clientMsgId = Ulid.new()
            val relayId = currentRelayId()
            val activeSession = registry.getOrNull(agentId)
            val reconciler = heldDraftStore?.let(::HeldDraftReconciler)
            val baselineItems =
                activeSession?.state?.value?.items
                    ?: chatPlatform.loadInitialState(agentId)?.items.orEmpty()
            reconciler?.holdBeforeSend(
                relayId = relayId,
                agentId = agentId,
                clientMsgId = clientMsgId,
                text = trimmed,
                visibleItems = baselineItems,
                now = System.currentTimeMillis(),
            )
            val result =
                if (activeSession != null) {
                    activeSession.send(
                        text = trimmed,
                        delivery = Delivery.AUTO,
                        method = DeliveryMethod.AUTO,
                        asCommand = isSlash,
                        clientMsgId = clientMsgId,
                    )
                } else {
                    var scratch = ChatState()
                    deliveryPolicy.send(
                        agentId = agentId,
                        getState = { scratch },
                        updateState = { transform -> scratch = transform(scratch) },
                        text = trimmed,
                        delivery = Delivery.AUTO,
                        method = DeliveryMethod.AUTO,
                        asCommand = isSlash,
                        clientMsgId = clientMsgId,
                    )
                }
            reconciler?.onSendResult(clientMsgId, result)
            return result
        }

        override suspend fun clear() {
            registry.clear()
            synchronized(agentMachineIdsLock) { agentMachineIds.clear() }
            flushMutex.withLock {
                bufferMutex.withLock {
                    pendingEvents.clear()
                    val jobToCancel = flushJob
                    flushJob = null
                    if (jobToCancel != currentCoroutineContext()[Job]) {
                        jobToCancel?.cancel()
                    }
                }
                chatDao.clearAll()
            }
            chatPlatform.clearOutbox()
        }

        companion object {
            internal const val EVENT_BATCH_MAX_SIZE = 32
            internal const val EVENT_FLUSH_DELAY_MS = 500L
            internal const val INITIAL_ROOM_RECORDS = 200
            internal const val MAX_PERSISTED_RECORDS = 1000
            private const val MAX_CACHED_AGENT_MACHINE_IDS = 256
            private const val TRIM_EVERY_N_EVENTS = 100
            private val IMMEDIATE_FLUSH_EVENTS = setOf("agent_settled", "agent_end", "message_end")

            fun enqueueSend(context: Context) {
                val req =
                    OneTimeWorkRequestBuilder<SendMessageWorker>()
                        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                        .build()
                WorkManager.getInstance(context).enqueueUniqueWork("send-outbox", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
            }
        }
    }

@Serializable
private data class ChatPaginationMeta(
    val hasMoreOlder: Boolean,
    val oldestSeq: Long? = null,
    val oldestEntryIndex: Int? = null,
    val hasEarlierHistory: Boolean = false,
    val historyBefore: String? = null,
)
