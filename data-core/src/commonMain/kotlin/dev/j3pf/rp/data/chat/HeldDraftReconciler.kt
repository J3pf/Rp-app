package dev.j3pf.rp.data.chat

import dev.j3pf.rp.chat.ChatItem
import dev.j3pf.rp.chat.UserMsg
import dev.j3pf.rp.data.ports.HeldDraftRecord
import dev.j3pf.rp.data.ports.HeldDraftStore
import dev.j3pf.rp.data.repo.SendResult
import dev.j3pf.rp.protocol.UserMessageAck

object HeldDraftNotices {
    const val DELIVERY_FAILED = "No se pudo entregar el mensaje"
    const val UNCONFIRMED_RESTORED = "No confirmado — revisa antes de reenviar"
}

data class HeldDraftReconcileResult(
    val restoredTexts: List<String> = emptyList(),
    val notice: String? = null,
) {
    val hasRestored: Boolean get() = restoredTexts.isNotEmpty()
}

/**
 * Send-hold and reconnect reconciliation coordinator (`HeldDraft`).
 *
 * Guarantees:
 * - Snapshots matching confirmed user messages + currently held drafts before send.
 * - On synchronous failure or async rejected ack, removes the held record and returns the
 *   text to prepend back into the composer with [HeldDraftNotices.DELIVERY_FAILED]. Never
 *   auto-resends.
 * - On transport drop (`SendResult.Queued` / disconnect), marks held records `lost = true`.
 * - On post-reconnect `agent.history` snapshot arrival, drops silently when server-confirmed
 *   matching count exceeds `baselineUserMsgCount`, otherwise restores with
 *   [HeldDraftNotices.UNCONFIRMED_RESTORED].
 */
class HeldDraftReconciler(
    private val store: HeldDraftStore,
) {
    suspend fun holdBeforeSend(
        relayId: String,
        agentId: String,
        clientMsgId: String,
        text: String,
        visibleItems: List<ChatItem>,
        now: Long,
    ): HeldDraftRecord? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val existingHeld = store.list(relayId, agentId)
        val baseline =
            countConfirmedMatchingUserMessages(visibleItems, trimmed) +
                existingHeld.count { it.text.trim() == trimmed }
        val record =
            HeldDraftRecord(
                relayId = relayId,
                agentId = agentId,
                clientMsgId = clientMsgId,
                text = text,
                baselineUserMsgCount = baseline,
                createdAt = now,
                lost = false,
            )
        store.put(record)
        return record
    }

    suspend fun onSendResult(
        clientMsgId: String,
        result: SendResult,
    ): HeldDraftReconcileResult {
        val record = store.get(clientMsgId) ?: return HeldDraftReconcileResult()
        return when (result) {
            is SendResult.Delivered -> {
                store.delete(clientMsgId)
                if (result.ack?.isFailure == true) {
                    HeldDraftReconcileResult(
                        restoredTexts = listOf(record.text),
                        notice = HeldDraftNotices.DELIVERY_FAILED,
                    )
                } else {
                    HeldDraftReconcileResult()
                }
            }

            is SendResult.Failed -> {
                store.delete(clientMsgId)
                HeldDraftReconcileResult(
                    restoredTexts = listOf(record.text),
                    notice = HeldDraftNotices.DELIVERY_FAILED,
                )
            }

            SendResult.Queued -> {
                store.markLost(clientMsgId, lost = true)
                HeldDraftReconcileResult()
            }
        }
    }

    suspend fun onAsyncAck(ack: UserMessageAck): HeldDraftReconcileResult {
        val record = store.get(ack.clientMsgId) ?: return HeldDraftReconcileResult()
        store.delete(ack.clientMsgId)
        return if (ack.isFailure) {
            HeldDraftReconcileResult(
                restoredTexts = listOf(record.text),
                notice = HeldDraftNotices.DELIVERY_FAILED,
            )
        } else {
            HeldDraftReconcileResult()
        }
    }

    suspend fun markTransportDropped(
        relayId: String,
        agentId: String,
    ) {
        store.markAllLost(relayId, agentId)
    }

    suspend fun markAllLostForRelay(relayId: String) {
        store.markAllLostForRelay(relayId)
    }

    suspend fun markAllLost() {
        store.markAllLost()
    }

    suspend fun reconcileOnHistorySnapshot(
        relayId: String,
        agentId: String,
        snapshotItems: List<ChatItem>,
        pendingOutboxClientMsgIds: Set<String> = emptySet(),
    ): HeldDraftReconcileResult {
        val lostRecords =
            store
                .list(relayId, agentId)
                .filter { it.lost }
                .sortedBy { it.createdAt }
        if (lostRecords.isEmpty()) return HeldDraftReconcileResult()

        val restored = mutableListOf<String>()
        for (record in lostRecords) {
            val confirmedCount = countConfirmedMatchingUserMessages(snapshotItems, record.text)
            if (confirmedCount > record.baselineUserMsgCount) {
                store.delete(record.clientMsgId)
            } else if (record.clientMsgId !in pendingOutboxClientMsgIds) {
                store.delete(record.clientMsgId)
                restored += record.text
            }
        }
        return if (restored.isNotEmpty()) {
            HeldDraftReconcileResult(
                restoredTexts = restored,
                notice = HeldDraftNotices.UNCONFIRMED_RESTORED,
            )
        } else {
            HeldDraftReconcileResult()
        }
    }

    companion object {
        /**
         * Counts server-confirmed [UserMsg] entries matching [text], ignoring optimistic
         * (`local:` / `ack:`) and failed client-only bubbles.
         */
        fun countConfirmedMatchingUserMessages(
            items: List<ChatItem>,
            text: String,
        ): Int {
            val target = text.trim()
            if (target.isEmpty()) return 0
            return items.count { item ->
                item is UserMsg &&
                    !item.failed &&
                    !item.key.startsWith("local:") &&
                    !item.key.startsWith("ack:") &&
                    item.text.trim() == target
            }
        }

        /** Prepends restored draft text(s) ahead of any existing composer draft without duplication. */
        fun prependRestoredToDraft(
            restoredTexts: List<String>,
            currentDraft: String,
        ): String {
            val block =
                restoredTexts
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString("\n\n")
            if (block.isEmpty()) return currentDraft
            val current = currentDraft.trim()
            return when {
                current.isEmpty() -> block
                current == block || current.startsWith("$block\n") -> currentDraft
                else -> "$block\n\n$current"
            }
        }
    }
}
