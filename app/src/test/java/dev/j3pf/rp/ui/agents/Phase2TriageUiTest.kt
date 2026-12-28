package dev.j3pf.rp.ui.agents

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSubagentSummary
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptCategory
import dev.j3pf.rp.protocol.PromptContext
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.PromptOption
import dev.j3pf.rp.protocol.TextOrSealed
import dev.j3pf.rp.ui.promptsheet.PromptContent
import dev.j3pf.rp.ui.theme.RpTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class Phase2TriageUiTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun `PromptContent renders structured context card and omits still-sealed fields fail-closed`() {
        val prompt =
            Prompt(
                promptId = "p-ctx-1",
                agentId = "m1:a1",
                kind = PromptKind.SELECT,
                category = PromptCategory.QUESTION,
                title = "Apply database migration?",
                context =
                    PromptContext(
                        happening = TextOrSealed.Clear("Updating schema to v5"),
                        done = TextOrSealed.Sealed("k", "n", "CIPHERTEXT_NEVER_SHOWN"),
                        risk = TextOrSealed.Clear("Locks table for 2 seconds"),
                        recommendation = TextOrSealed.Clear("Approve now"),
                    ),
                options = listOf(PromptOption("yes", "Aprobar")),
            )

        rule.setContent {
            RpTheme {
                PromptContent(prompt = prompt, busy = false, onAnswer = {})
            }
        }

        rule.onNodeWithText("Contexto").assertIsDisplayed()
        rule.onNodeWithText("Qué está pasando").assertIsDisplayed()
        rule.onNodeWithText("Updating schema to v5").assertIsDisplayed()
        rule.onNodeWithText("Riesgo").assertIsDisplayed()
        rule.onNodeWithText("Locks table for 2 seconds").assertIsDisplayed()
        rule.onNodeWithText("Recomendación").assertIsDisplayed()
        rule.onNodeWithText("Approve now").assertIsDisplayed()
        rule.onNodeWithText("CIPHERTEXT_NEVER_SHOWN", substring = true).assertDoesNotExist()
    }

    @Test
    fun `AgentCard renders DoneUnseen badge and up to 3 subagent mini-chips with overflow`() {
        var clickedSubagent: String? = null
        val agent =
            AgentSummary(
                agentId = "m1:a1",
                machineId = "m1",
                sessionName = "Payments API",
                cwd = "/repo/payments",
                status = AgentStatus.DONE,
                online = true,
                lastDoneSeq = 42L,
                subagentSummaries =
                    listOf(
                        AgentSubagentSummary("s1", "verifier", label = "Tests", status = "running"),
                        AgentSubagentSummary("s2", "explorer", label = "Routes", status = "waiting"),
                        AgentSubagentSummary("s3", "builder", label = "Lint", status = "error"),
                        AgentSubagentSummary("s4", "docs", label = "Readme", status = "done"),
                        AgentSubagentSummary("s5", "extra", label = "Bench", status = "done"),
                    ),
            )

        rule.setContent {
            RpTheme {
                AgentCard(
                    a = agent,
                    onClick = {},
                    onForget = {},
                    isDoneUnseen = true,
                    onClickSubagent = { clickedSubagent = it },
                )
            }
        }

        rule.onNodeWithText("Listo").assertIsDisplayed()
        rule.onNodeWithText("verifier · Tests").assertIsDisplayed()
        rule.onNodeWithText("explorer · Routes").assertIsDisplayed()
        rule.onNodeWithText("builder · Lint").assertIsDisplayed()
        rule.onNodeWithText("+2").assertIsDisplayed()

        rule.onNodeWithText("verifier · Tests").performClick()
        assertEquals("s1", clickedSubagent)
    }

    @Test
    fun `HomeTriageBanner displays Te necesitan queue and Con error strip with jump to chat`() {
        var openedChatId: String? = null
        val agentOk =
            AgentSummary(
                agentId = "m1:a1",
                machineId = "m1",
                machineName = "Devbox",
                sessionName = "Frontend",
                online = true,
            )
        val agentErr =
            AgentSummary(
                agentId = "m1:err",
                machineId = "m1",
                machineName = "Devbox",
                sessionName = "Backend",
                status = AgentStatus.ERROR,
                online = true,
                lastError = "Connection refused on port 5432",
            )
        val prompts =
            listOf(
                Prompt(
                    promptId = "p1",
                    agentId = "m1:a1",
                    kind = PromptKind.CONFIRM,
                    category = PromptCategory.PERMISSION,
                    title = "Allow npm test?",
                    openedAt = 100L,
                ),
                Prompt(
                    promptId = "p2",
                    agentId = "m1:a1",
                    kind = PromptKind.CONFIRM,
                    title = "Second prompt",
                    openedAt = 200L,
                ),
            )

        rule.setContent {
            RpTheme {
                HomeTriageBanner(
                    openPrompts = prompts,
                    failedAgents = extractFailedAgents(listOf(agentErr)),
                    agentsById = mapOf(agentOk.agentId to agentOk, agentErr.agentId to agentErr),
                    busyPromptId = null,
                    onQuickAnswerPrompt = { _, _ -> },
                    onOpenPrompt = {},
                    onDeferPrompt = {},
                    onOpenChat = { openedChatId = it },
                )
            }
        }

        rule.onNodeWithText("Te necesitan").assertIsDisplayed()
        rule.onNodeWithText("1 de 2").assertIsDisplayed()
        rule.onNodeWithText("Allow npm test?").assertIsDisplayed()
        rule.onNodeWithText("Más tarde").assertIsDisplayed()
        rule.onNodeWithText("Con error").assertIsDisplayed()
        rule.onNodeWithText("Connection refused on port 5432").assertIsDisplayed()

        rule.onNodeWithText("Connection refused on port 5432").performClick()
        assertEquals("m1:err", openedChatId)
    }
}
