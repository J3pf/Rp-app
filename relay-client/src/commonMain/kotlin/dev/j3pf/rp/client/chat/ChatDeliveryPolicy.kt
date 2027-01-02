package dev.j3pf.rp.client.chat

import dev.j3pf.rp.chat.ChatReducer
import dev.j3pf.rp.chat.ChatState
import dev.j3pf.rp.chat.UserMsg
import dev.j3pf.rp.client.ws.RelayLock
import dev.j3pf.rp.data.net.ApiResult
import dev.j3pf.rp.data.net.WsReply
import dev.j3pf.rp.data.repo.SendResult
import dev.j3pf.rp.protocol.AgentRef
import dev.j3pf.rp.protocol.AttachmentRef
import dev.j3pf.rp.protocol.Delivery
import dev.j3pf.rp.protocol.DeliveryMethod
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.ErrorCodes
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.protocol.TextOrSealed
import dev.j3pf.rp.protocol.UserMessage
import dev.j3pf.rp.protocol.UserMessageAck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/**
 * Outcome of outbound text sealing before message enqueueing/delivery.
 * Returning [Refused] fails closed: no outbox record is persisted and no plaintext frame is sent.
 */
sealed interface TextSealResult {
    data class Ok(
        val value: TextOrSealed,
    ) : TextSealResult

    data class Refused(
        val reason: String,
    ) : TextSealResult
}

class ChatDeliveryPolicy(
    private val scope: CoroutineScope,
    private val platform: ChatPlatform,
    private val isWsConnected: () -> Boolean,
    private val requestWs: suspend (Envelope) -> WsReply,
    private val httpSendMessage: suspend (UserMessage) -> ApiResult<*>,
    private val newId: () -> String,
    private val now: () -> Long,
    /** Sella el texto según las claves disponibles del par (PROTOCOLO-V2 §4). */
    private val sealText: (agentId: String, text: String, clientMsgId: String) -> TextOrSealed = { _, text, _ ->
        TextOrSealed.Clear(text)
    },
    private val delayMs: suspend (Long) -> Unit = { delay(it) },
    private val bumpOutboxAttempt: (suspend (String) -> Int?)? = null,
    private val maxOutboxAttempts: Int = MAX_OUTBOX_ATTEMPTS,
    /**
     * Fail-closed sealing hook (PROTOCOLO-V2 §4). When provided, replaces [sealText] and can refuse
     * sending before writing to the outbox or touching the network.
     */
    private val sealTextResult: ((agentId: String, text: String, clientMsgId: String) -> TextSealResult)? = null,
    /** Optional hook invoked when [flushOutbox] receives a rejected HTTP [UserMessageAck]. */
    private val onOutboxRejected: (suspend (UserMessage, UserMessageAck) -> Unit)? = null,
) {
    private val attemptLock = RelayLock()
    private val outboxAttempts = mutableMapOf<String, Int>()
    private val _rejectedOutboxAcks = MutableSharedFlow<UserMessageAck>(extraBufferCapacity = 16)
    val rejectedOutboxAcks: SharedFlow<UserMessageAck> = _rejectedOutboxAcks.asSharedFlow()

    suspend fun send(
        agentId: String,
        getState: () -> ChatState,
        updateState: ((ChatState) -> ChatState) -> Unit,
        text: String,
        attachments: List<AttachmentRef> = emptyList(),
        delivery: String = Delivery.AUTO,
        method: String = DeliveryMethod.AUTO,
        asCommand: Boolean = false,
        clientMsgId: String? = null,
    ): SendResult {
        val s = platform.currentSession() ?: return SendResult.Failed("sin sesión")
        val cId = clientMsgId ?: newId()
        val sealedText =
            when (val res = sealTextResult?.invoke(agentId, text, cId)) {
                null -> sealText(agentId, text, cId)
                is TextSealResult.Ok -> res.value
                is TextSealResult.Refused -> return SendResult.Failed(res.reason)
            }
        val msg =
            UserMessage(
                agentId = agentId,
                clientMsgId = cId,
                text = sealedText,
                attachments = attachments,
                delivery = delivery,
                method = method,
                asCommand = asCommand,
                deviceId = s.deviceId,
            )
        val timestamp = now()
        val imgCount = attachments.count { it.mime.startsWith("image/") }
        updateState {
            val targetKey = if (cId.startsWith("local:")) cId else "local:$cId"
            val ackKey = "ack:${cId.removePrefix("local:")}"
            val hasExisting =
                clientMsgId != null &&
                    it.items.any { item ->
                        item is UserMsg && (item.clientMsgId == cId || item.key == targetKey || item.key == ackKey)
                    }
            if (hasExisting) {
                val nextItems =
                    it.items.map { item ->
                        if (item is UserMsg && (item.clientMsgId == cId || item.key == targetKey || item.key == ackKey)) {
                            item.copy(
                                key = targetKey,
                                at = timestamp,
                                failed = false,
                                attachments = attachments,
                                delivery = delivery,
                                method = method,
                                asCommand = asCommand,
                            )
                        } else {
                            item
                        }
                    }
                val trimmed = text.trim()
                val nextLocalSent = if (trimmed.isNotBlank()) it.localSent + trimmed else it.localSent
                it.copy(items = nextItems, localSent = nextLocalSent, working = true)
            } else {
                ChatReducer.markLocalSent(
                    it,
                    text,
                    clientMsgId = msg.clientMsgId,
                    at = timestamp,
                    imageCount = imgCount,
                    attachments = attachments,
                    delivery = delivery,
                    method = method,
                    asCommand = asCommand,
                )
            }
        }
        platform.touchAgent(s.relayId, agentId, timestamp)
        platform.putOutbox(s.relayId, msg, timestamp)

        scope.launch {
            delayMs(OPTIMISTIC_EXPIRY_DELAY_MS)
            updateState { ChatReducer.expireOptimisticSends(it, now = now()) }
        }
        return try {
            deliver(msg, updateState)
        } catch (e: CancellationException) {
            platform.enqueueBackgroundSend()
            throw e
        }
    }

    suspend fun deliver(
        msg: UserMessage,
        updateState: ((ChatState) -> ChatState) -> Unit,
    ): SendResult {
        for (attempt in 0 until WS_DELIVERY_ATTEMPTS) {
            if (!isWsConnected()) break
            val reply = requestWs(Envelope.of(MsgType.USER_MESSAGE, msg, id = newId()))
            when (reply) {
                is WsReply.Ok -> {
                    val ack = runCatching { reply.envelope.body<UserMessageAck>() }.getOrNull()
                    platform.deleteOutbox(msg.clientMsgId)
                    clearOutboxAttempt(msg.clientMsgId)
                    if (ack != null) {
                        updateState { ChatReducer.applyUserMessageAck(it, ack) }
                        return if (ack.isFailure) SendResult.Failed(ack.error ?: "rechazado") else SendResult.Delivered(ack)
                    }
                    updateState {
                        ChatReducer.applyUserMessageAck(
                            it,
                            UserMessageAck(clientMsgId = msg.clientMsgId, disposition = "delivered"),
                        )
                    }
                    return SendResult.Delivered(null)
                }

                is WsReply.Error -> {
                    if (reply.code == ErrorCodes.AGENT_OFFLINE) {
                        platform.deleteOutbox(msg.clientMsgId)
                        clearOutboxAttempt(msg.clientMsgId)
                        updateState { ChatReducer.markLocalFailed(it, msg.clientMsgId) }
                        return SendResult.Failed("El agente está desconectado")
                    }
                    if (reply.code == ErrorCodes.NOT_FOUND) {
                        platform.deleteOutbox(msg.clientMsgId)
                        clearOutboxAttempt(msg.clientMsgId)
                        updateState { ChatReducer.markLocalFailed(it, msg.clientMsgId) }
                        return SendResult.Failed(reply.message.ifEmpty { "El agente ya no existe" })
                    }
                    if (reply.code == ErrorCodes.BAD_REQUEST || reply.code == ErrorCodes.TOO_LARGE) {
                        platform.deleteOutbox(msg.clientMsgId)
                        clearOutboxAttempt(msg.clientMsgId)
                        updateState { ChatReducer.markLocalFailed(it, msg.clientMsgId) }
                        return SendResult.Failed(reply.message.ifEmpty { reply.code })
                    }
                }

                else -> {}
            }
            if (attempt < WS_DELIVERY_ATTEMPTS - 1) {
                delayMs(1000)
            }
        }

        // Fallback HTTP (también cubre WS caído).
        return when (val r = httpSendMessage(msg)) {
            is ApiResult.Ok -> {
                val ack = decodeHttpAck(r.value)
                platform.deleteOutbox(msg.clientMsgId)
                clearOutboxAttempt(msg.clientMsgId)
                if (ack != null) {
                    updateState { ChatReducer.applyUserMessageAck(it, ack) }
                    if (ack.isFailure) {
                        SendResult.Failed(ack.error ?: "rejected")
                    } else {
                        SendResult.Delivered(ack)
                    }
                } else {
                    updateState {
                        ChatReducer.applyUserMessageAck(
                            it,
                            UserMessageAck(clientMsgId = msg.clientMsgId, disposition = "delivered"),
                        )
                    }
                    SendResult.Delivered(null)
                }
            }

            is ApiResult.Http -> {
                if (r.code in 400..499 && r.code != 408 && r.code != 429 && r.code != 401 && r.code != 403) {
                    platform.deleteOutbox(msg.clientMsgId)
                    clearOutboxAttempt(msg.clientMsgId)
                    updateState { ChatReducer.markLocalFailed(it, msg.clientMsgId) }
                    SendResult.Failed(if (r.code == 404) "El agente ya no existe" else "HTTP ${r.code}")
                } else {
                    platform.enqueueBackgroundSend()
                    updateState { state ->
                        val hasAcked = state.items.any { it is UserMsg && it.key.startsWith("ack:") && !it.failed }
                        state.copy(working = hasAcked)
                    }
                    SendResult.Queued
                }
            }

            is ApiResult.Network -> {
                platform.enqueueBackgroundSend()
                updateState { state ->
                    val hasAcked = state.items.any { it is UserMsg && it.key.startsWith("ack:") && !it.failed }
                    state.copy(working = hasAcked)
                }
                SendResult.Queued
            }
        }
    }

    suspend fun retry(
        agentId: String,
        clientMsgId: String,
        getState: () -> ChatState,
        updateState: ((ChatState) -> ChatState) -> Unit,
    ): SendResult {
        val s = platform.currentSession() ?: return SendResult.Failed("sin sesión")
        val msg = platform.findOutboxMessage(s.relayId, clientMsgId)
        if (msg != null) {
            val timestamp = now()
            updateState { state ->
                val targetKey = if (clientMsgId.startsWith("local:")) clientMsgId else "local:$clientMsgId"
                val ackKey = "ack:${clientMsgId.removePrefix("local:")}"
                val nextItems =
                    state.items.map { item ->
                        if (item is UserMsg && (item.clientMsgId == clientMsgId || item.key == targetKey || item.key == ackKey)) {
                            item.copy(key = targetKey, at = timestamp, failed = false)
                        } else {
                            item
                        }
                    }
                // El mensaje de la cola viaja como [TextOrSealed]: con sellado activo no hay texto
                // en claro que comparar, así que el eco local sólo se registra cuando lo hay.
                val trimmed = msg.text.clearText?.trim().orEmpty()
                val nextLocalSent = if (trimmed.isNotBlank()) state.localSent + trimmed else state.localSent
                state.copy(items = nextItems, localSent = nextLocalSent, working = true)
            }
            scope.launch {
                delayMs(OPTIMISTIC_EXPIRY_DELAY_MS)
                updateState { ChatReducer.expireOptimisticSends(it, now = now()) }
            }
            return try {
                deliver(msg, updateState)
            } catch (e: CancellationException) {
                platform.enqueueBackgroundSend()
                throw e
            }
        }
        val localMsg =
            getState().items.filterIsInstance<UserMsg>().firstOrNull {
                it.clientMsgId == clientMsgId || it.key == "local:$clientMsgId" || it.key == "ack:$clientMsgId"
            }
        if (localMsg != null) {
            return send(
                agentId = agentId,
                getState = getState,
                updateState = updateState,
                text = localMsg.text,
                attachments = localMsg.attachments,
                delivery = localMsg.delivery,
                method = localMsg.method,
                asCommand = localMsg.asCommand,
                clientMsgId = clientMsgId,
            )
        }
        return SendResult.Failed("Mensaje no encontrado")
    }

    fun removeLocal(
        clientMsgId: String,
        updateState: ((ChatState) -> ChatState) -> Unit,
    ) {
        clearOutboxAttempt(clientMsgId)
        scope.launch { platform.deleteOutbox(clientMsgId) }
        updateState { ChatReducer.removeLocal(it, clientMsgId) }
    }

    fun abort(agentId: String) {
        scope.launch {
            abortAndWait(agentId)
        }
    }

    suspend fun abortAndWait(agentId: String): WsReply =
        requestWs(Envelope.of(MsgType.AGENT_ABORT, AgentRef(agentId), id = newId()))

    suspend fun flushOutbox(relayId: String? = null): Boolean {
        val rid = relayId ?: platform.currentSession()?.relayId ?: return true
        var allDone = true
        for (item in platform.allPendingOutbox(rid)) {
            val msg = item.message
            if (msg == null) {
                platform.deleteOutbox(item.clientMsgId)
                clearOutboxAttempt(item.clientMsgId)
                continue
            }
            when (val r = httpSendMessage(msg)) {
                is ApiResult.Ok -> {
                    val ack = decodeHttpAck(r.value)
                    if (ack != null && ack.isFailure) {
                        _rejectedOutboxAcks.tryEmit(ack)
                        if (onOutboxRejected != null) {
                            onOutboxRejected.invoke(msg, ack)
                            platform.deleteOutbox(item.clientMsgId)
                            clearOutboxAttempt(item.clientMsgId)
                        } else if (!recordRetryableFailure(item.clientMsgId)) {
                            allDone = false
                        }
                    } else {
                        platform.deleteOutbox(item.clientMsgId)
                        clearOutboxAttempt(item.clientMsgId)
                    }
                }

                is ApiResult.Http -> {
                    if (r.code in 400..499 &&
                        r.code != 408 &&
                        r.code != 429 &&
                        r.code != 401 &&
                        r.code != 403
                    ) {
                        platform.deleteOutbox(item.clientMsgId)
                        clearOutboxAttempt(item.clientMsgId)
                    } else if (!recordRetryableFailure(item.clientMsgId)) {
                        allDone = false
                    }
                }

                is ApiResult.Network -> {
                    if (!recordRetryableFailure(item.clientMsgId)) {
                        allDone = false
                    }
                }
            }
        }
        return allDone
    }

    /**
     * Records a retryable outbox delivery failure. Returns `true` if the item reached
     * [maxOutboxAttempts] and was pruned from the outbox, or `false` if it remains pending.
     */
    private suspend fun recordRetryableFailure(clientMsgId: String): Boolean {
        val persistedAttempts = bumpOutboxAttempt?.invoke(clientMsgId)
        val attempts =
            persistedAttempts ?: attemptLock.withLock {
                val next = (outboxAttempts[clientMsgId] ?: 0) + 1
                outboxAttempts[clientMsgId] = next
                next
            }
        if (attempts >= maxOutboxAttempts) {
            platform.deleteOutbox(clientMsgId)
            clearOutboxAttempt(clientMsgId)
            return true
        }
        return false
    }

    private fun clearOutboxAttempt(clientMsgId: String) {
        attemptLock.withLock {
            outboxAttempts.remove(clientMsgId)
        }
    }

    private fun decodeHttpAck(value: Any?): UserMessageAck? =
        when (value) {
            is UserMessageAck -> value
            is JsonObject -> {
                if (value.isEmpty()) {
                    null
                } else {
                    runCatching { RpJson.decodeFromJsonElement(UserMessageAck.serializer(), value) }.getOrNull()
                }
            }
            is String -> {
                if (value.isBlank()) {
                    null
                } else {
                    runCatching { RpJson.decodeFromString(UserMessageAck.serializer(), value) }.getOrNull()
                }
            }
            else -> null
        }

    companion object {
        const val MAX_OUTBOX_ATTEMPTS = 8
        private const val WS_DELIVERY_ATTEMPTS = 3
        private const val OPTIMISTIC_EXPIRY_DELAY_MS = 30_001L
    }
}
