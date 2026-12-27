package dev.j3pf.rp.chat

import dev.j3pf.rp.protocol.AgentEvent
import dev.j3pf.rp.protocol.Entry
import dev.j3pf.rp.protocol.EntryKind
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ChatReducerAgyErrorTest {
    @Test
    fun reducesLiveErrorEventIntoErrorSystemNote() {
        val state = ChatState(epoch = "e1")
        val next =
            ChatReducer.reduce(
                state,
                AgentEvent(
                    epoch = "e1",
                    seq = 1,
                    e =
                        buildJsonObject {
                            put("type", JsonPrimitive("error"))
                            put("message", JsonPrimitive("API error: connection reset by peer"))
                        },
                ),
            )
        assertEquals(1, next.items.size)
        val note = assertIs<SystemNote>(next.items.first())
        assertEquals(NoteKind.ERROR, note.kind)
        assertEquals("API error: connection reset by peer", note.text)
    }

    @Test
    fun appliesSnapshotCustomErrorEntryIntoErrorSystemNote() {
        val state = ChatState(epoch = "e1")
        val next =
            ChatReducer.applyEntries(
                state,
                listOf(
                    Entry(
                        eid = "agy:42",
                        kind = EntryKind.CUSTOM,
                        at = 1000L,
                        msg =
                            buildJsonObject {
                                put("kind", JsonPrimitive("error"))
                                put("text", JsonPrimitive("Rate limit exceeded"))
                            },
                    ),
                ),
                epoch = "e1",
            )
        assertEquals(1, next.items.size)
        val note = assertIs<SystemNote>(next.items.first())
        assertEquals(NoteKind.ERROR, note.kind)
        assertEquals("Rate limit exceeded", note.text)
    }
}
