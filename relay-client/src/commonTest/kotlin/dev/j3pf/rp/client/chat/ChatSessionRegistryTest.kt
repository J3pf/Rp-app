package dev.j3pf.rp.client.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class ChatSessionRegistryTest {
    private class FakeSession(
        val id: String,
    ) {
        var started = 0
        var stopped = false
    }

    @Test
    fun openIncrementsRefsAndReturnsSameSession() {
        val registry =
            ChatSessionRegistry<FakeSession>(
                create = { FakeSession(it) },
                onStart = { it.started++ },
                onStop = { it.stopped = true },
            )

        val s1 = registry.open("agent-1")
        val s2 = registry.open("agent-1")

        assertSame(s1, s2, "Subsequent open must return identical session instance")
        assertEquals(1, s1.started, "onStart must be invoked only once on initial creation")
        assertEquals(mapOf("agent-1" to 2), registry.activeSessions())
    }

    @Test
    fun releaseDecrementsRefsAndOnlyStopsOnZeroRefs() {
        val registry =
            ChatSessionRegistry<FakeSession>(
                create = { FakeSession(it) },
                onStop = { it.stopped = true },
            )

        val s = registry.open("agent-1")
        registry.open("agent-1")

        val released1 = registry.release("agent-1")
        assertNull(released1, "Must not stop when refs > 0")
        assertEquals(false, s.stopped)
        assertEquals(mapOf("agent-1" to 1), registry.activeSessions())

        val released2 = registry.release("agent-1")
        assertSame(s, released2, "Must return and stop when refs reaches 0")
        assertEquals(true, s.stopped)
        assertEquals(emptyMap(), registry.activeSessions())
    }

    @Test
    fun subsequentOpenAfterZeroRefsCreatesNewSession() {
        val registry =
            ChatSessionRegistry<FakeSession>(
                create = { FakeSession(it) },
                onStop = { it.stopped = true },
            )

        val s1 = registry.open("agent-1")
        registry.release("agent-1")
        assertEquals(true, s1.stopped)

        val s2 = registry.open("agent-1")
        assertEquals(false, s2.stopped)
        assertEquals(false, s1 === s2, "Must create fresh session instance after previous was stopped")
    }

    @Test
    fun clearStopsAllActiveSessionsAndEmptiesRegistry() {
        val registry =
            ChatSessionRegistry<FakeSession>(
                create = { FakeSession(it) },
                onStop = { it.stopped = true },
            )

        val s1 = registry.open("agent-1")
        val s2 = registry.open("agent-2")

        val stopped = registry.clear()
        assertEquals(2, stopped.size)
        assertEquals(true, s1.stopped)
        assertEquals(true, s2.stopped)
        assertEquals(emptyMap(), registry.activeSessions())
    }

    @Test
    fun releaseOrClearDuringOnStartDefersOnStopUntilAfterOnStartCompletes() {
        val order = mutableListOf<String>()
        lateinit var registry: ChatSessionRegistry<FakeSession>
        registry =
            ChatSessionRegistry(
                create = { FakeSession(it) },
                onStart = { session ->
                    order += "start-enter:${session.id}"
                    if (session.id == "a-release") {
                        registry.release("a-release")
                    } else if (session.id == "a-clear") {
                        registry.clear()
                    }
                    order += "start-exit:${session.id}"
                },
                onStop = { session ->
                    session.stopped = true
                    order += "stop:${session.id}"
                },
            )

        val s1 = registry.open("a-release")
        assertEquals(true, s1.stopped)
        assertEquals(
            listOf("start-enter:a-release", "start-exit:a-release", "stop:a-release"),
            order,
        )

        order.clear()
        val s2 = registry.open("a-clear")
        assertEquals(true, s2.stopped)
        assertEquals(
            listOf("start-enter:a-clear", "start-exit:a-clear", "stop:a-clear"),
            order,
        )
    }
}
