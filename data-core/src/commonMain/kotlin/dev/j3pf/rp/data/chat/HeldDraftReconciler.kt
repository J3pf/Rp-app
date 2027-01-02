package dev.j3pf.rp.data.chat

import dev.j3pf.rp.chat.ChatItem
import dev.j3pf.rp.chat.UserMsg
import dev.j3pf.rp.data.ports.HeldDraftRecord
import dev.j3pf.rp.data.ports.HeldDraftStore
import dev.j3pf.rp.data.repo.SendResult
import dev.j3pf.rp.protocol.UserMessageAck
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
 * - Snapshots matching confirmed user messages + currently active (non-lost) held drafts before send.
 * - On synchronous failure or async rejected ack, removes the held record, re-anchors subsequent
 *   matching held baselines, and returns the text to prepend back into the composer with
 *   [HeldDraftNotices.DELIVERY_FAILED]. Never auto-resends.
 * - On transport drop (`SendResult.Queued` / disconnect), marks held records `lost = true`.
 * - On post-reconnect `agent.history` snapshot arrival, defers records still present in
 *   `pendingOutboxClientMsgIds` before count-matching; otherwise drops silently when
 *   server-confirmed matching count exceeds `baselineUserMsgCount`, or restores with
 *   [HeldDraftNotices.UNCONFIRMED_RESTORED].
 * - Serializes all state transitions via [Mutex] so concurrent sends, acks, and history
 *   reconciliations cannot interleave.
 */
class HeldDraftReconciler(
    private val store: HeldDraftStore,
) {
    private val lock = Mutex()

    suspend fun holdBeforeSend(
        relayId: String,
        agentId: String,
        clientMsgId: String,
        text: String,
        visibleItems: List<ChatItem>,
        now: Long,
    ): HeldDraftRecord? =
        lock.withLock {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return@withLock null
            val existingHeld = store.list(relayId, agentId)
            val baseline =
                countConfirmedMatchingUserMessages(visibleItems, trimmed) +
                    existingHeld.count { !it.lost && it.text.trim() == trimmed }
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
            record
        }

    suspend fun onSendResult(
        clientMsgId: String,
        result: SendResult,
    ): HeldDraftReconcileResult =
        lock.withLock {
            val record = store.get(clientMsgId) ?: return@withLock HeldDraftReconcileResult()
            when (result) {
                is SendResult.Delivered -> {
                    if (result.ack?.isFailure == true) {
                        deleteFailedRecordLocked(record)
                        HeldDraftReconcileResult(
                            restoredTexts = listOf(record.text),
                            notice = HeldDraftNotices.DELIVERY_FAILED,
                        )
                    } else {
                        store.delete(clientMsgId)
                        HeldDraftReconcileResult()
                    }
                }

                is SendResult.Failed -> {
                    deleteFailedRecordLocked(record)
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

    suspend fun onAsyncAck(ack: UserMessageAck): HeldDraftReconcileResult =
        lock.withLock {
            val record = store.get(ack.clientMsgId) ?: return@withLock HeldDraftReconcileResult()
            if (ack.isFailure) {
                deleteFailedRecordLocked(record)
                HeldDraftReconcileResult(
                    restoredTexts = listOf(record.text),
                    notice = HeldDraftNotices.DELIVERY_FAILED,
                )
            } else {
                store.delete(ack.clientMsgId)
                HeldDraftReconcileResult()
            }
        }

    suspend fun markTransportDropped(
        relayId: String,
        agentId: String,
    ) = lock.withLock {
        store.markAllLost(relayId, agentId)
    }

    suspend fun markAllLostForRelay(relayId: String) =
        lock.withLock {
            store.markAllLostForRelay(relayId)
        }

    suspend fun markAllLost() =
        lock.withLock {
            store.markAllLost()
        }

    suspend fun reconcileOnHistorySnapshot(
        relayId: String,
        agentId: String,
        snapshotItems: List<ChatItem>,
        pendingOutboxClientMsgIds: Set<String> = emptySet(),
    ): HeldDraftReconcileResult =
        lock.withLock {
            val lostRecords =
                store
                    .list(relayId, agentId)
                    .filter { it.lost }
                    .sortedBy { it.createdAt }
            if (lostRecords.isEmpty()) return@withLock HeldDraftReconcileResult()

            val restored = mutableListOf<String>()
            for (record in lostRecords) {
                if (record.clientMsgId in pendingOutboxClientMsgIds) {
                    continue
                }
                val confirmedCount = countConfirmedMatchingUserMessages(snapshotItems, record.text)
                if (confirmedCount > record.baselineUserMsgCount) {
                    store.delete(record.clientMsgId)
                } else {
                    store.delete(record.clientMsgId)
                    restored += record.text
                }
            }
            if (restored.isNotEmpty()) {
                HeldDraftReconcileResult(
                    restoredTexts = restored,
                    notice = HeldDraftNotices.UNCONFIRMED_RESTORED,
                )
            } else {
                HeldDraftReconcileResult()
            }
        }

    private suspend fun deleteFailedRecordLocked(record: HeldDraftRecord) {
        store.delete(record.clientMsgId)
        if (record.lost) return
        val target = record.text.trim()
        val remaining = store.list(record.relayId, record.agentId)
        for (other in remaining) {
            if (
                other.clientMsgId != record.clientMsgId &&
                other.text.trim() == target &&
                other.createdAt >= record.createdAt &&
                other.baselineUserMsgCount > record.baselineUserMsgCount
            ) {
                store.put(other.copy(baselineUserMsgCount = other.baselineUserMsgCount - 1))
            }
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
