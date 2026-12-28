package dev.j3pf.rp.ui.chat

import dev.j3pf.rp.protocol.Delivery

/** Pure queue helpers for editable follow-up drafts while an agent turn is running. */
object MessageQueueHelper {
    const val MAX_QUEUED_MESSAGES = 20

    fun shouldQueueLocally(
        working: Boolean,
        workingDelivery: String,
        body: String,
        hasAttachments: Boolean,
    ): Boolean =
        working &&
            workingDelivery == Delivery.FOLLOW_UP &&
            body.isNotBlank() &&
            !body.trimStart().startsWith("/") &&
            !hasAttachments

    fun enqueue(
        queue: List<String>,
        text: String,
    ): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return queue
        return (queue + clean).takeLast(MAX_QUEUED_MESSAGES)
    }

    fun popAt(
        queue: List<String>,
        index: Int,
    ): Pair<String?, List<String>> {
        if (index !in queue.indices) return null to queue
        val picked = queue[index]
        val rest = queue.filterIndexed { i, _ -> i != index }
        return picked to rest
    }

    /** Places a recalled queued message ahead of any existing composer draft. */
    fun putAheadOfDraft(
        queued: String,
        currentDraft: String,
    ): String {
        val q = queued.trim()
        val d = currentDraft.trim()
        return when {
            q.isEmpty() -> currentDraft
            d.isEmpty() -> q
            else -> "$q\n\n$d"
        }
    }

    /**
     * Safe Stop rescue: joins all pending queued messages in original order and places them ahead
     * of any existing composer draft so stopping an agent never silently dispatches follow-ups.
     */
    fun rescueAllAheadOfDraft(
        queued: List<String>,
        currentDraft: String,
    ): String {
        val combined =
            queued
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n\n")
        return putAheadOfDraft(combined, currentDraft)
    }
}
