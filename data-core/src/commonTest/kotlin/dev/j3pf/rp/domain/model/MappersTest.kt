package dev.j3pf.rp.domain.model

import dev.j3pf.rp.data.db.MachineEntity
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.HerdrInfo
import dev.j3pf.rp.protocol.MachineQuota
import dev.j3pf.rp.protocol.MachineSummary
import dev.j3pf.rp.protocol.ModelInfo
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.QuotaWindow
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.protocol.parseHerdrTabMeta
import kotlinx.serialization.builtins.ListSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MappersTest {
    @Test
    fun `machine summary quotas persist and map back`() {
        val quotas =
            listOf(
                MachineQuota(
                    family = "claude",
                    label = "Claude",
                    plan = "pro",
                    windows = listOf(QuotaWindow(id = "weekly", usedPercent = 37.5)),
                ),
            )
        val summary = MachineSummary(machineId = "machine-1", name = "Development", quotas = quotas)

        val entity = summary.toEntity(relayId = "relay-1")
        val quotasJson = assertNotNull(entity.quotasJson)

        assertEquals(quotas, RpJson.decodeFromString(ListSerializer(MachineQuota.serializer()), quotasJson))
        assertEquals("relay-1", entity.relayId)
        assertEquals(summary, entity.toModel())
    }

    @Test
    fun `null or invalid persisted quotas map to null`() {
        assertNull(machineEntity(quotasJson = null).toModel().quotas)
        assertNull(machineEntity(quotasJson = "not valid quota json").toModel().quotas)
        assertNull(machineEntity(quotasJson = "[{}]").toModel().quotas)
    }

    @Test
    fun `agent summary theme and todo fields persist and map back`() {
        val summary =
            dev.j3pf.rp.protocol.AgentSummary(
                agentId = "agent-1",
                machineId = "machine-1",
                machineName = "Development",
                theme = "gentle-sexy",
                todoCompleted = 3,
                todoTotal = 5,
                activeTask = "Implementing feature",
            )

        val entity = summary.toEntity(relayId = "relay-1")
        assertEquals("gentle-sexy", entity.theme)
        assertEquals(3, entity.todoCompleted)
        assertEquals(5, entity.todoTotal)
        assertEquals("Implementing feature", entity.activeTask)

        val mapped = entity.toModel()
        assertEquals(summary, mapped)
    }

    @Test
    fun `agent summary preserves plain herdr tabId containing pipe and model provider round-trip`() {
        val summary =
            AgentSummary(
                agentId = "agent-2",
                machineId = "machine-1",
                machineName = "Development",
                model = ModelInfo(provider = "anthropic", id = "claude-sonnet-4"),
                herdr = HerdrInfo(paneId = "p1", tabId = "work|feature", workspaceId = "w1"),
                contextTokens = 1000,
                contextWindow = 10_000,
            )

        val entity = summary.toEntity(relayId = "relay-1")
        assertEquals("anthropic/claude-sonnet-4", entity.model)
        assertEquals("@1000/10000|work|feature", entity.herdrTabId)

        val mapped = entity.toModel()
        assertEquals(ModelInfo(provider = "anthropic", id = "claude-sonnet-4"), mapped.model)
        assertEquals(1000, mapped.contextTokens)
        assertEquals(10_000, mapped.contextWindow)
        assertEquals(10, mapped.contextPercent)
        assertEquals("work|feature", parseHerdrTabMeta(mapped.herdr?.tabId).cleanTabId)
    }

    @Test
    fun `agent summary updates existing herdr meta header and preserves nested slash model id`() {
        val summary =
            AgentSummary(
                agentId = "agent-3",
                machineId = "machine-1",
                machineName = "Development",
                model = ModelInfo(provider = "openrouter", id = "anthropic/claude-sonnet-4"),
                herdr = HerdrInfo(paneId = "p1", tabId = "#2~done@100/1000|work|feature"),
                contextTokens = 400,
                contextWindow = 1_000,
            )

        val entity = summary.toEntity(relayId = "relay-1")
        assertEquals("openrouter/anthropic/claude-sonnet-4", entity.model)
        assertEquals("#2~done@400/1000|work|feature", entity.herdrTabId)

        val mapped = entity.toModel()
        assertEquals(
            ModelInfo(provider = "openrouter", id = "anthropic/claude-sonnet-4"),
            mapped.model,
        )
        assertEquals(400, mapped.contextTokens)
        assertEquals(1_000, mapped.contextWindow)
        assertEquals(40, mapped.contextPercent)
        assertEquals(AgentStatus.DONE, mapped.status)
        val tabMeta = parseHerdrTabMeta(mapped.herdr?.tabId)
        assertEquals(2, tabMeta.orderIndex)
        assertEquals("work|feature", tabMeta.cleanTabId)
    }

    @Test
    fun `prompt entity toModelOrNull returns null on malformed json without throwing`() {
        val valid =
            Prompt(
                promptId = "p-1",
                agentId = "a-1",
                kind = PromptKind.CONFIRM,
            ).toEntity(relayId = "r1", now = 100L)
        assertEquals("p-1", valid.toModelOrNull()?.promptId)
        assertEquals("p-1", valid.toModel().promptId)

        val corrupt = valid.copy(json = "{not valid json")
        assertNull(corrupt.toModelOrNull())
    }

    private fun machineEntity(quotasJson: String?) =
        MachineEntity(
            relayId = "relay-1",
            machineId = "machine-1",
            name = "Development",
            context = "personal",
            color = "#6750A4",
            icon = null,
            online = true,
            agentCount = 2,
            openPromptCount = 1,
            hostOnline = true,
            quotasJson = quotasJson,
        )
}
