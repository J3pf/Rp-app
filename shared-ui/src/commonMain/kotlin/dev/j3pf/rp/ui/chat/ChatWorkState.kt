package dev.j3pf.rp.ui.chat

import dev.j3pf.rp.chat.ChatState
import dev.j3pf.rp.chat.UserMsg
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.parseHerdrTabMeta

/**
 * Returns true when an agent should be rendered as actively working based on its reported [status]
 * or unresolved local/streaming work ([hasActiveWork]).
 */
fun isEffectivelyWorking(
    status: String?,
    hasActiveWork: Boolean,
): Boolean = status == AgentStatus.WORKING || hasActiveWork

/**
 * Computes whether a chat screen should display the agent as actively working, reconciling the
 * summary [agent] status, pending local/acked user messages, [sending] lock, and [chat] state.
 */
fun isEffectivelyWorking(
    agent: AgentSummary?,
    chat: ChatState,
    sending: Boolean = false,
): Boolean {
    val hasPendingLocalMessage =
        chat.items.any {
            it is UserMsg &&
                (it.key.startsWith("local:") || it.key.startsWith("ack:")) &&
                !it.failed
        }
    val isAgentSettled =
        agent != null &&
            (
                agent.status == AgentStatus.DONE ||
                    agent.status == AgentStatus.IDLE ||
                    agent.status == AgentStatus.WAITING_INPUT ||
                    agent.status == AgentStatus.ERROR ||
                    parseHerdrTabMeta(agent.herdr?.tabId).isDone
            ) &&
            !hasPendingLocalMessage
    return sending || isEffectivelyWorking(agent?.status, !isAgentSettled && chat.working)
}
