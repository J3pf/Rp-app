package dev.j3pf.rp.ui.chat

import dev.j3pf.rp.protocol.AgentModelInfo
import dev.j3pf.rp.protocol.AgentSummary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelPickerTest {
    @Test
    fun `groupAndFilterModels groups by provider with active provider and model first`() {
        val items =
            listOf(
                AgentModelInfo(provider = "openai", id = "gpt-5", name = "GPT-5", inputCost = 5.0, outputCost = 15.0),
                AgentModelInfo(
                    provider = "anthropic",
                    id = "claude-sonnet-4",
                    name = "Claude Sonnet 4",
                    reasoning = true,
                    inputCost = 3.0,
                    outputCost = 15.0,
                    cacheReadCost = 0.3,
                ),
                AgentModelInfo(
                    provider = "google",
                    id = "gemini-2.5-pro",
                    name = "Gemini 2.5 Pro",
                    active = true,
                    inputCost = 1.25,
                    outputCost = 10.0,
                ),
                AgentModelInfo(
                    provider = "google",
                    id = "gemini-2.5-flash",
                    name = "Gemini 2.5 Flash",
                    inputCost = 0.15,
                    outputCost = 0.6,
                ),
            )

        val groups = groupAndFilterModels(items, query = "")
        assertEquals(listOf("google", "anthropic", "openai"), groups.map { it.provider })
        assertTrue(groups.first().hasActive)
        assertEquals(
            listOf("gemini-2.5-pro", "gemini-2.5-flash"),
            groups.first().models.map { it.id },
        )

        val filtered = groupAndFilterModels(items, query = "sonnet")
        assertEquals(1, filtered.size)
        assertEquals("anthropic", filtered.single().provider)
        assertEquals(
            "claude-sonnet-4",
            filtered
                .single()
                .models
                .single()
                .id,
        )
    }

    @Test
    fun `formatModelPricing formats input, output, and optional cache cost`() {
        val withCache =
            AgentModelInfo(
                provider = "anthropic",
                id = "claude-sonnet-4",
                inputCost = 3.0,
                outputCost = 15.0,
                cacheReadCost = 0.30,
            )
        assertEquals("$3 / $15 · cache $0.3", formatModelPricing(withCache))

        val decimal =
            AgentModelInfo(
                provider = "google",
                id = "gemini-2.5-flash",
                inputCost = 0.15,
                outputCost = 0.65,
            )
        assertEquals("$0.15 / $0.65", formatModelPricing(decimal))

        val free = AgentModelInfo(provider = "local", id = "llama")
        assertNull(formatModelPricing(free))
    }

    @Test
    fun `supportsModelPicker allows online pi, gentle-shell, and agy agents and excludes claude and codex`() {
        val pi = AgentSummary(agentId = "a1", machineId = "m1", online = true, launcher = "pi")
        val gentle = AgentSummary(agentId = "a2", machineId = "m1", online = true, launcher = "gentle-shell")
        val agy = AgentSummary(agentId = "a3", machineId = "m1", online = true, launcher = "agy")
        val claude = AgentSummary(agentId = "a4", machineId = "m1", online = true, launcher = "claude")
        val offline = AgentSummary(agentId = "a5", machineId = "m1", online = false, launcher = "pi")

        assertTrue(supportsModelPicker(pi))
        assertTrue(supportsModelPicker(gentle))
        assertTrue(supportsModelPicker(agy))
        assertFalse(supportsModelPicker(claude))
        assertFalse(supportsModelPicker(offline))
    }
}
