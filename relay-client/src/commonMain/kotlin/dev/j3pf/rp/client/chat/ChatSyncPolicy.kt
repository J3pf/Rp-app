package dev.j3pf.rp.client.chat

import dev.j3pf.rp.chat.ChatState
import dev.j3pf.rp.client.ws.RelayLock
import dev.j3pf.rp.data.net.WsReply
import dev.j3pf.rp.protocol.AgentSubscribe
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.MsgType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Subscription & resync policy for an agent session. */
class ChatSyncPolicy(
    private val agentId: String,
    private val scope: CoroutineScope,
    private val requestWs: suspend (Envelope) -> WsReply,
    private val newId: () -> String,
    private val getState: () -> ChatState,
    private val isSyncing: () -> Boolean,
    private val setSyncing: (Boolean) -> Unit,
    private val delayMs: suspend (Long) -> Unit = { delay(it) },
    private val initialHistoryLimit: Int = DEFAULT_INITIAL_HISTORY_LIMIT,
) {
    private val lock = RelayLock()
    private var syncTimeoutJob: Job? = null
    private var subscribeGeneration: Long = 0L

    suspend fun subscribe() {
        val generation =
            lock.withLock {
                subscribeGeneration += 1L
                syncTimeoutJob?.cancel()
                syncTimeoutJob = null
                subscribeGeneration
            }
        setSyncing(true)
        var keepSyncing = false
        try {
            var attempts = 0
            while (attempts < 3) {
                if (lock.withLock { subscribeGeneration != generation }) return
                val st = getState()
                val sinceSeq =
                    when {
                        st.needsResync -> null
                        st.lastSeq > 0 -> st.lastSeq
                        st.epoch != null && st.items.isNotEmpty() -> 0L
                        else -> null
                    }
                val req =
                    Envelope.of(
                        MsgType.AGENT_SUBSCRIBE,
                        AgentSubscribe(
                            agentId = agentId,
                            sinceSeq = sinceSeq,
                            epoch = if (st.needsResync) null else st.epoch,
                            limit = initialHistoryLimit,
                        ),
                        id = newId(),
                    )
                when (requestWs(req)) {
                    is WsReply.Ok -> {
                        lock.withLock {
                            if (subscribeGeneration != generation) return@withLock
                            syncTimeoutJob?.cancel()
                            syncTimeoutJob =
                                if (isSyncing()) {
                                    scope.launch {
                                        delayMs(6_000L)
                                        val isCurrent = lock.withLock { subscribeGeneration == generation }
                                        if (isCurrent) setSyncing(false)
                                    }
                                } else {
                                    null
                                }
                            keepSyncing = true
                        }
                        return
                    }

                    is WsReply.Error -> {
                        return // p. ej. not_found: nada que reintentar
                    }

                    else -> {
                        attempts++
                        if (lock.withLock { subscribeGeneration != generation }) return
                        delayMs(1500L * attempts)
                    }
                }
            }
        } finally {
            if (!keepSyncing) {
                val isCurrent =
                    lock.withLock {
                        if (subscribeGeneration != generation) {
                            false
                        } else {
                            syncTimeoutJob?.cancel()
                            syncTimeoutJob = null
                            true
                        }
                    }
                if (isCurrent) setSyncing(false)
            }
        }
    }

    fun onHistoryReceived() {
        cancelSyncTimeout()
        setSyncing(false)
    }

    /** Stops any active sync timeout and invalidates in-flight [subscribe] retries. */
    fun stop() {
        cancelSyncTimeout()
    }

    fun cancelSyncTimeout() {
        lock.withLock {
            subscribeGeneration += 1L
            syncTimeoutJob?.cancel()
            syncTimeoutJob = null
        }
    }

    companion object {
        const val DEFAULT_INITIAL_HISTORY_LIMIT = 50
    }
}
