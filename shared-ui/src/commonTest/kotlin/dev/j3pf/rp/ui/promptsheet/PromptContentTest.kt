package dev.j3pf.rp.ui.promptsheet

import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.Danger
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptCategory
import dev.j3pf.rp.protocol.PromptContext
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.PromptOption
import dev.j3pf.rp.protocol.PromptTool
import dev.j3pf.rp.protocol.QuestionAnswer
import dev.j3pf.rp.protocol.QuestionDef
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.protocol.TextOrSealed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PromptContentTest {
    @Test
    fun testPermissionPromptStructure() {
        val prompt =
            Prompt(
                promptId = "P1",
                agentId = "agent-1",
                kind = PromptKind.CONFIRM,
                category = PromptCategory.PERMISSION,
                title = "Bash Execution",
                danger = Danger.HIGH,
                options =
                    listOf(
                        PromptOption("allow", "Permitir"),
                        PromptOption("always", "Permitir siempre"),
                        PromptOption("deny", "Denegar"),
                    ),
                tool = PromptTool("bash", RpJson.parseToJsonElement("""{"command":"git status"}""")),
            )

        assertEquals("P1", prompt.promptId)
        assertEquals(PromptCategory.PERMISSION, prompt.category)
        assertEquals(Danger.HIGH, prompt.danger)
        assertEquals(3, prompt.options.size)
        assertNotNull(prompt.tool)
        assertEquals("bash", prompt.tool?.name)
    }

    @Test
    fun testQuestionnaireStructureAndAnswers() {
        val q1 =
            QuestionDef(
                question = "¿Cuál es el entorno destino?",
                header = "Despliegue",
                options =
                    listOf(
                        PromptOption("staging", "Staging", "Servidor de pruebas"),
                        PromptOption("prod", "Producción", "Servidor en vivo"),
                    ),
                multiSelect = false,
                allowFreeText = true,
            )

        val q2 =
            QuestionDef(
                question = "¿Qué servicios reiniciar?",
                header = "Servicios",
                options =
                    listOf(
                        PromptOption("api", "API Gateway"),
                        PromptOption("worker", "Background Worker"),
                    ),
                multiSelect = true,
                allowFreeText = false,
            )

        val prompt =
            Prompt(
                promptId = "Q1",
                agentId = "agent-1",
                kind = PromptKind.QUESTIONNAIRE,
                category = PromptCategory.QUESTION,
                title = "Cuestionario de despliegue",
                questions = listOf(q1, q2),
            )

        assertEquals(2, prompt.questions?.size)
        assertFalse(q1.multiSelect)
        assertTrue(q2.multiSelect)

        val answer =
            Answer.questionnaire(
                listOf(
                    QuestionAnswer(0, optionIds = listOf("staging")),
                    QuestionAnswer(1, optionIds = listOf("api", "worker")),
                ),
            )

        assertEquals(2, answer.answers?.size)
        assertEquals(listOf("staging"), answer.answers?.get(0)?.optionIds)
        assertEquals(listOf("api", "worker"), answer.answers?.get(1)?.optionIds)
    }

    @Test
    fun testAnswerConfirmCreation() {
        val allowed = Answer.confirm(true)
        assertTrue(allowed.confirmed == true)

        val denied = Answer.confirm(false)
        assertFalse(denied.confirmed == true)
    }

    @Test
    fun testRedactedPromptSuppressesInteractiveApprovalModes() {
        val redactedPermission =
            Prompt(
                promptId = "P-redacted-1",
                agentId = "agent-1",
                kind = PromptKind.CONFIRM,
                category = PromptCategory.PERMISSION,
                title = "Allow harmless git status?",
                danger = Danger.HIGH,
                redacted = true,
            )
        val redactedInput =
            Prompt(
                promptId = "P-redacted-2",
                agentId = "agent-1",
                kind = PromptKind.INPUT,
                category = PromptCategory.QUESTION,
                title = "Spoofed input",
                redacted = true,
            )
        val normalPermission = redactedPermission.copy(redacted = false)

        assertEquals(PromptRenderMode.REDACTED, promptRenderMode(redactedPermission))
        assertEquals(PromptRenderMode.REDACTED, promptRenderMode(redactedInput))
        assertEquals(PromptRenderMode.PERMISSION, promptRenderMode(normalPermission))
    }

    @Test
    fun testExtractPromptContextSectionsOrdersClearFieldsAndOmitsSealedCiphertextFailClosed() {
        val mixedContext =
            PromptContext(
                happening = TextOrSealed.Clear("Migrating schema v5"),
                done = TextOrSealed.Sealed("k1", "n1", "RAW_CIPHERTEXT_MUST_NOT_LEAK"),
                risk = TextOrSealed.Clear("Table lock for 3s"),
                recommendation = TextOrSealed.Clear("Approve"),
                ifUnanswered = TextOrSealed.Clear("   "),
            )

        val sections = extractPromptContextSections(mixedContext)
        assertEquals(
            listOf(
                PromptContextSection("Qué está pasando", "Migrating schema v5", PromptContextTone.NEUTRAL),
                PromptContextSection("Riesgo", "Table lock for 3s", PromptContextTone.WARNING),
                PromptContextSection("Recomendación", "Approve", PromptContextTone.ACCENT),
            ),
            sections,
        )
        assertTrue(sections.none { "RAW_CIPHERTEXT" in it.body })
    }

    @Test
    fun testCanEditPermissionCommandAcceptsBashAndRunCommand() {
        val allow = PromptOption("allow", "Permitir")
        val runCommandPrompt =
            Prompt(
                promptId = "P-agy-1",
                agentId = "agent-1",
                kind = PromptKind.CONFIRM,
                category = PromptCategory.PERMISSION,
                title = "Run command",
                allowFreeText = true,
                options = listOf(allow, PromptOption("deny", "Denegar")),
                tool = PromptTool("run_command", RpJson.parseToJsonElement("""{"command":"npm test"}""")),
            )
        val bashPrompt = runCommandPrompt.copy(promptId = "P-bash-1", tool = PromptTool("bash"))
        val readFilePrompt = runCommandPrompt.copy(promptId = "P-read-1", tool = PromptTool("read_file"))

        assertTrue(canEditPermissionCommand(runCommandPrompt, allow, "npm test"))
        assertTrue(canEditPermissionCommand(bashPrompt, allow, "npm test"))
        assertFalse(canEditPermissionCommand(readFilePrompt, allow, "npm test"))
        assertFalse(canEditPermissionCommand(runCommandPrompt.copy(allowFreeText = false), allow, "npm test"))
    }
}
