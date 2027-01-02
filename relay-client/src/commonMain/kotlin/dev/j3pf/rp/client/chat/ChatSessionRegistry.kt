package dev.j3pf.rp.client.chat

import dev.j3pf.rp.client.ws.RelayLock

/** Active session reference counting policy. */
class ChatSessionRegistry<S>(
    private val create: (agentId: String) -> S,
    private val onStart: (S) -> Unit = {},
    private val onStop: (S) -> Unit,
) {
    private val lock = RelayLock()

    private class SessionEntry<S>(
        val session: S,
        var refs: Int = 0,
        var starting: Boolean = false,
        var stopPending: Boolean = false,
    )

    private val sessions = mutableMapOf<String, SessionEntry<S>>()

    fun open(agentId: String): S {
        var createdEntry: SessionEntry<S>? = null
        val session =
            lock.withLock {
                val entry =
                    sessions.getOrPut(agentId) {
                        SessionEntry(create(agentId), refs = 0, starting = true).also { createdEntry = it }
                    }
                entry.refs++
                entry.session
            }
        val entry = createdEntry ?: return session
        val cancelledBeforeStart =
            lock.withLock {
                if (entry.stopPending) {
                    entry.starting = false
                    entry.stopPending = false
                    true
                } else {
                    false
                }
            }
        if (cancelledBeforeStart) {
            onStop(session)
            return session
        }
        var deferredStop = false
        try {
            onStart(session)
        } finally {
            deferredStop =
                lock.withLock {
                    entry.starting = false
                    val pending = entry.stopPending
                    entry.stopPending = false
                    pending
                }
        }
        if (deferredStop) {
            onStop(session)
        }
        return session
    }

    fun release(agentId: String): S? {
        var removedSession: S? = null
        var stopNow = false
        lock.withLock {
            val entry = sessions[agentId] ?: return@withLock
            entry.refs--
            if (entry.refs <= 0) {
                sessions.remove(agentId)
                removedSession = entry.session
                if (entry.starting) {
                    entry.stopPending = true
                } else {
                    stopNow = true
                }
            }
        }
        if (stopNow) {
            removedSession?.let(onStop)
        }
        return removedSession
    }

    fun clear(): List<S> {
        val removed = mutableListOf<S>()
        val toStopNow = mutableListOf<S>()
        lock.withLock {
            for (entry in sessions.values) {
                removed += entry.session
                if (entry.starting) {
                    entry.stopPending = true
                } else {
                    toStopNow += entry.session
                }
            }
            sessions.clear()
        }
        toStopNow.forEach(onStop)
        return removed
    }

    fun activeSessions(): Map<String, Int> =
        lock.withLock {
            sessions.mapValues { it.value.refs }
        }

    fun getOrNull(agentId: String): S? = lock.withLock { sessions[agentId]?.session }
}
