package dev.j3pf.rp.chat

import dev.j3pf.rp.protocol.AgentEvent
import dev.j3pf.rp.protocol.AgentHistory
import dev.j3pf.rp.protocol.AgentHistoryPage
import dev.j3pf.rp.protocol.Entry
import dev.j3pf.rp.protocol.EntryKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatReducerPaginationTest {
    private fun entry(
        idx: Int,
        text: String = "entry-$idx",
    ): Entry {
        val role = if (idx % 2 == 0) "user" else "assistant"
        val ts = 1_700_000_000_000L + idx * 1000L
        return Entry(
            eid = "e-$idx",
            kind = if (idx % 2 == 0) EntryKind.USER else EntryKind.ASSISTANT,
            at = ts,
            msg =
                JsonObject(
                    mapOf(
                        "role" to JsonPrimitive(role),
                        "timestamp" to JsonPrimitive(ts),
                        "content" to
                            JsonArray(
                                listOf(
                                    JsonObject(
                                        mapOf(
                                            "type" to JsonPrimitive("text"),
                                            "text" to JsonPrimitive(text),
                                        ),
                                    ),
                                ),
                            ),
                    ),
                ),
        )
    }

    private fun messageEndEvent(
        seq: Long,
        text: String = "ev-$seq",
        epoch: String = "ep-1",
    ): AgentEvent {
        val role = if (seq % 2L == 0L) "assistant" else "user"
        val ts = 1_700_001_000_000L + seq * 1000L
        return AgentEvent(
            agentId = "m:a",
            epoch = epoch,
            seq = seq,
            ts = ts,
            e =
                JsonObject(
                    mapOf(
                        "type" to JsonPrimitive("message_end"),
                        "message" to
                            JsonObject(
                                mapOf(
                                    "role" to JsonPrimitive(role),
                                    "timestamp" to JsonPrimitive(ts),
                                    "content" to
                                        JsonArray(
                                            listOf(
                                                JsonObject(
                                                    mapOf(
                                                        "type" to JsonPrimitive("text"),
                                                        "text" to JsonPrimitive(text),
                                                    ),
                                                ),
                                            ),
                                        ),
                                ),
                            ),
                    ),
                ),
        )
    }

    @Test
    fun `applyHistory captures pagination cursors and preserves them across incremental resume`() {
        val tailHistory =
            AgentHistory(
                agentId = "m:a",
                epoch = "ep-1",
                entries = emptyList(),
                events = listOf(messageEndEvent(11), messageEndEvent(12)),
                liveFromSeq = 12,
                truncated = true,
                hasMoreOlder = true,
                oldestSeq = 11,
                oldestEntryIndex = null,
            )

        val afterTail = ChatReducer.applyHistory(ChatState(), tailHistory)
        assertEquals(2, afterTail.items.size)
        assertTrue(afterTail.hasMoreOlder)
        assertEquals(11L, afterTail.oldestSeq)
        assertNull(afterTail.oldestEntryIndex)

        // Incremental resume appends seq 13 without resetting top pagination cursor
        val deltaHistory =
            AgentHistory(
                agentId = "m:a",
                epoch = "ep-1",
                entries = emptyList(),
                events = listOf(messageEndEvent(13)),
                liveFromSeq = 13,
                hasMoreOlder = false,
                oldestSeq = 13,
            )
        val afterDelta = ChatReducer.applyHistory(afterTail, deltaHistory)
        assertEquals(3, afterDelta.items.size)
        assertTrue(afterDelta.hasMoreOlder)
        assertEquals(11L, afterDelta.oldestSeq)
    }

    @Test
    fun `applyHistory replaces stale window when truncated resume has a sequence gap`() {
        val initial =
            ChatReducer.applyHistory(
                ChatState(),
                AgentHistory(
                    agentId = "m:a",
                    epoch = "ep-1",
                    events = listOf(messageEndEvent(1), messageEndEvent(2)),
                    liveFromSeq = 2,
                ),
            )
        assertEquals(2, initial.items.size)

        val overflowResume =
            AgentHistory(
                agentId = "m:a",
                epoch = "ep-1",
                events = listOf(messageEndEvent(14), messageEndEvent(15)),
                liveFromSeq = 15,
                truncated = true,
                hasMoreOlder = true,
                oldestSeq = 14,
            )
        val afterOverflow = ChatReducer.applyHistory(initial, overflowResume)
        assertEquals(2, afterOverflow.items.size)
        assertTrue(afterOverflow.hasMoreOlder)
        assertEquals(14L, afterOverflow.oldestSeq)
        assertEquals(15L, afterOverflow.lastSeq)
    }

    @Test
    fun `prependOlderHistory prepends chronologically, deduplicates keys, and ignores mismatched epoch`() {
        val tail =
            ChatReducer.applyHistory(
                ChatState(),
                AgentHistory(
                    agentId = "m:a",
                    epoch = "ep-1",
                    entries = listOf(entry(18), entry(19)),
                    events = listOf(messageEndEvent(1)),
                    liveFromSeq = 1,
                    hasMoreOlder = true,
                    oldestSeq = null,
                    oldestEntryIndex = 18,
                ),
            )
        assertEquals(3, tail.items.size)

        // Prepend entries 16, 17, plus duplicate 18 to verify deduplication
        val olderPage =
            AgentHistoryPage(
                agentId = "m:a",
                epoch = "ep-1",
                entries = listOf(entry(16), entry(17), entry(18)),
                events = emptyList(),
                hasMoreOlder = true,
                oldestSeq = null,
                oldestEntryIndex = 16,
            )
        val merged = ChatReducer.prependOlderHistory(tail, olderPage)
        assertEquals(5, merged.items.size)
        assertEquals("entry-16", (merged.items[0] as UserMsg).text)
        assertEquals("entry-17", (merged.items[1] as AssistantMsg).plainText)
        assertEquals("entry-18", (merged.items[2] as UserMsg).text)
        assertTrue(merged.hasMoreOlder)
        assertEquals(16, merged.oldestEntryIndex)

        // Mismatched epoch is ignored completely without polluting items or wiping current pagination
        val stalePage =
            AgentHistoryPage(
                agentId = "m:a",
                epoch = "ep-old",
                entries = listOf(entry(0)),
                hasMoreOlder = true,
                oldestEntryIndex = 0,
            )
        val afterStale = ChatReducer.prependOlderHistory(merged, stalePage)
        assertEquals(merged, afterStale)
        assertEquals(5, afterStale.items.size)
        assertTrue(afterStale.hasMoreOlder)
    }
}
