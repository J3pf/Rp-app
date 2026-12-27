package dev.j3pf.rp.chat

import dev.j3pf.rp.protocol.AgentEvent
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.TextOrSealed
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class ChatReducerAgyPhase4Test {
    @Test
    fun `subagent_update preserves swarmRole and workflowPhase across updates`() {
        val initial = ChatState()
        val first =
            ChatReducer.reduce(
                initial,
                AgentEvent(
                    epoch = "e1",
                    seq = 1,
                    e =
                        buildJsonObject {
                            put("type", "subagent_update")
                            put("taskId", "call-swarm-1")
                            put("agent", "swarm")
                            put("label", "reviewer-1")
                            put("status", "running")
                            put("swarmRole", "reviewer-1")
                        },
                ),
                now = 1_000L,
            )
        val updated =
            ChatReducer.reduce(
                first,
                AgentEvent(
                    epoch = "e1",
                    seq = 2,
                    e =
                        buildJsonObject {
                            put("type", "subagent_update")
                            put("taskId", "call-swarm-1")
                            put("status", "done")
                        },
                ),
                now = 2_000L,
            )
        val sub = updated.subagents["call-swarm-1"]
        assertNotNull(sub)
        assertEquals("reviewer-1", sub.swarmRole)
        assertEquals("done", sub.status)

        val wf =
            ChatReducer.reduce(
                updated,
                AgentEvent(
                    epoch = "e1",
                    seq = 3,
                    e =
                        buildJsonObject {
                            put("type", "subagent_update")
                            put("taskId", "call-wf-1")
                            put("agent", "workflow")
                            put("label", "Parallel audit")
                            put("status", "running")
                            put("workflowPhase", "Parallel audit")
                        },
                ),
                now = 3_000L,
            )
        assertEquals("Parallel audit", wf.subagents["call-wf-1"]?.workflowPhase)
    }

    @Test
    fun `Answer serializes optionIds alongside edited text`() {
        val ans = Answer(optionIds = listOf("0"), text = TextOrSealed.Clear("echo safe"))
        val json = Json.encodeToString(ans)
        val decoded = Json.decodeFromString<Answer>(json)
        assertEquals(listOf("0"), decoded.optionIds)
        assertEquals("echo safe", (decoded.text as? TextOrSealed.Clear)?.text)
    }
}
