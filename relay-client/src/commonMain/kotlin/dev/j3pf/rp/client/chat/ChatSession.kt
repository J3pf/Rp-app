package dev.j3pf.rp.client.chat

import dev.j3pf.rp.chat.ChatReducer
import dev.j3pf.rp.chat.ChatState
import dev.j3pf.rp.client.ws.RelayLock
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.net.WsReply
import dev.j3pf.rp.data.repo.SendResult
import dev.j3pf.rp.protocol.AgentHistoryOlder
import dev.j3pf.rp.protocol.AgentHistoryPage
import dev.j3pf.rp.protocol.AgentRef
import dev.j3pf.rp.protocol.AttachmentRef
import dev.j3pf.rp.protocol.Delivery
import dev.j3pf.rp.protocol.DeliveryMethod
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.UserMessageAck
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Shared chat session orchestration for an agent. */
class ChatSession(
    val agentId: String,
    private val scope: CoroutineScope,
    private val platform: ChatPlatform,
    private val connection: ChatSocketConnection,
    private val deliveryPolicy: ChatDeliveryPolicy,
    private val promptFlow: (agentId: String) -> Flow<List<Prompt>> = { emptyFlow() },
    private val newId: () -> String,
    private val now: () -> Long,
) {
    private val _state = MutableStateFlow(ChatState())
    val state: StateFlow<ChatState> = _state.asStateFlow()
    private val _syncing = MutableStateFlow(true)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()
    private val _loadingOlder = MutableStateFlow(false)
    val loadingOlder: StateFlow<Boolean> = _loadingOlder.asStateFlow()
    private val _historySnapshots = MutableSharedFlow<ChatState>(extraBufferCapacity = 16)
    val historySnapshots: SharedFlow<ChatState> = _historySnapshots.asSharedFlow()
    private val _rejectedAcks = MutableSharedFlow<UserMessageAck>(extraBufferCapacity = 16)
    val rejectedAcks: SharedFlow<UserMessageAck> = _rejectedAcks.asSharedFlow()
    private val olderLock = RelayLock()
    private val sessionScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))

    private var job: Job? = null

    val syncPolicy =
        ChatSyncPolicy(
            agentId = agentId,
            scope = sessionScope,
            requestWs = { connection.request(it) },
            newId = newId,
            getState = { _state.value },
            isSyncing = { _syncing.value },
            setSyncing = { _syncing.value = it },
        )

    val dispatcher =
        ChatMessageDispatcher(
            agentId = agentId,
            getState = { _state.value },
            updateState = { transform -> _state.update(transform) },
            onHistory = { h, epochChanged -> platform.persistHistory(agentId, h, epochChanged) },
            onPersistEvent = { ev -> platform.persistEvent(agentId, ev) },
            onResyncNeeded = { sessionScope.launch { subscribe() } },
            onHistoryApplied = {
                syncPolicy.onHistoryReceived()
                _historySnapshots.tryEmit(_state.value)
            },
            onSyncingResolved = { _syncing.value = false },
            onRejectedAck = { ack -> _rejectedAcks.tryEmit(ack) },
            now = now,
            scope = sessionScope,
        )

    fun start() {
        job?.cancel()
        job =
            sessionScope.launch {
                loadPersisted()
                launch(start = CoroutineStart.UNDISPATCHED) { connection.messages.collect { onMessage(it) } }
                launch(start = CoroutineStart.UNDISPATCHED) { promptFlow(agentId).collect { list -> list.forEach(::onPromptOpened) } }
                launch {
                    connection.state.collectLatest { st ->
                        if (st == ConnState.Connected) subscribe()
                    }
                }
            }
    }

    fun stop() {
        dispatcher.flushPending()
        syncPolicy.stop()
        job?.cancel()
        job = null
        sessionScope.cancel()
        if (connection.isConnected) {
            connection.send(Envelope.of(MsgType.AGENT_UNSUBSCRIBE, AgentRef(agentId)))
        }
    }

    suspend fun loadPersisted() {
        val s = platform.loadInitialState(agentId) ?: return
        _state.value = s.copy(needsResync = false, working = false, streaming = null)
        if (s.items.isNotEmpty()) _syncing.value = false
    }

    suspend fun subscribe() {
        syncPolicy.subscribe()
    }

    fun refresh() {
        sessionScope.launch { subscribe() }
    }

    fun requestLoadOlder() {
        sessionScope.launch { loadOlder() }
    }

    suspend fun loadOlder() {
        if (!connection.isConnected) return
        var st = ChatState()
        var canPageEvents = false
        var canPageEntries = false
        var canPageEarlier = false
        val acquired =
            olderLock.withLock {
                if (_loadingOlder.value) {
                    false
                } else {
                    st = _state.value
                    canPageEvents = st.hasMoreOlder && st.oldestSeq != null
                    canPageEntries = st.hasMoreOlder && st.oldestSeq == null && (st.oldestEntryIndex ?: 0) > 0
                    canPageEarlier = !canPageEvents && !canPageEntries && st.hasEarlierHistory && !st.historyBefore.isNullOrBlank()
                    if (!canPageEvents && !canPageEntries && !canPageEarlier) {
                        false
                    } else {
                        _loadingOlder.value = true
                        true
                    }
                }
            }
        if (!acquired) return
        try {
            val requestBody =
                if (canPageEvents || canPageEntries) {
                    AgentHistoryOlder(
                        agentId = agentId,
                        epoch = st.epoch,
                        beforeSeq = st.oldestSeq,
                        beforeEntryIndex = if (st.oldestSeq == null) st.oldestEntryIndex else null,
                        limit = DEFAULT_OLDER_PAGE_LIMIT,
                    )
                } else {
                    AgentHistoryOlder(
                        agentId = agentId,
                        epoch = st.epoch,
                        beforeCursor = st.historyBefore,
                        limit = DEFAULT_OLDER_PAGE_LIMIT,
                    )
                }
            val req =
                Envelope.of(
                    MsgType.AGENT_HISTORY_OLDER,
                    requestBody,
                    id = newId(),
                )
            when (val reply = connection.request(req)) {
                is WsReply.Ok -> {
                    if (reply.envelope.t == MsgType.AGENT_HISTORY_PAGE) {
                        val page = runCatching { reply.envelope.body<AgentHistoryPage>() }.getOrNull()
                        if (page != null && page.agentId == agentId) {
                            val ts = now()
                            val stalledEarlier =
                                canPageEarlier &&
                                    page.entries.isEmpty() &&
                                    page.historyBefore == st.historyBefore
                            val effectivePage =
                                if (stalledEarlier) {
                                    page.copy(hasEarlierHistory = false, historyBefore = null)
                                } else {
                                    page
                                }
                            _state.update { current ->
                                if (current.epoch != st.epoch) return@update current
                                if (canPageEarlier) {
                                    if (current.historyBefore != st.historyBefore) return@update current
                                } else {
                                    if (current.oldestSeq != st.oldestSeq || current.oldestEntryIndex != st.oldestEntryIndex) {
                                        return@update current
                                    }
                                }
                                ChatReducer.prependOlderHistory(current, effectivePage, ts)
                            }
                        }
                    }
                }

                is WsReply.Error -> {
                    if (reply.code == "bad_request" || reply.code == "not_found") {
                        _state.update { current ->
                            if (current.epoch != st.epoch) return@update current
                            if (canPageEarlier) {
                                if (current.historyBefore != st.historyBefore) return@update current
                                current.copy(hasEarlierHistory = false, historyBefore = null)
                            } else {
                                if (current.oldestSeq != st.oldestSeq || current.oldestEntryIndex != st.oldestEntryIndex) {
                                    return@update current
                                }
                                current.copy(hasMoreOlder = false)
                            }
                        }
                    }
                }

                else -> Unit
            }
        } finally {
            olderLock.withLock { _loadingOlder.value = false }
        }
    }

    companion object {
        const val DEFAULT_OLDER_PAGE_LIMIT = 50
    }

    suspend fun onMessage(env: Envelope) {
        dispatcher.dispatch(env)
    }

    fun onPromptOpened(p: Prompt) {
        dispatcher.dispatchPrompt(p)
    }

    suspend fun send(
        text: String,
        attachments: List<AttachmentRef> = emptyList(),
        delivery: String = Delivery.AUTO,
        method: String = DeliveryMethod.AUTO,
        asCommand: Boolean = false,
        clientMsgId: String? = null,
    ): SendResult =
        deliveryPolicy.send(
            agentId = agentId,
            getState = { _state.value },
            updateState = { transform -> _state.update(transform) },
            text = text,
            attachments = attachments,
            delivery = delivery,
            method = method,
            asCommand = asCommand,
            clientMsgId = clientMsgId,
        )

    fun abort() {
        deliveryPolicy.abort(agentId)
    }

    suspend fun abortAndWait(): WsReply = deliveryPolicy.abortAndWait(agentId)

    fun removeLocal(clientMsgId: String) {
        deliveryPolicy.removeLocal(clientMsgId) { transform -> _state.update(transform) }
    }

    suspend fun retry(clientMsgId: String): SendResult =
        deliveryPolicy.retry(
            agentId = agentId,
            clientMsgId = clientMsgId,
            getState = { _state.value },
            updateState = { transform -> _state.update(transform) },
        )
}
