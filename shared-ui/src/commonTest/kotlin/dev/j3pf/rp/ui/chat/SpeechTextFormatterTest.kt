package dev.j3pf.rp.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpeechTextFormatterTest {
    @Test
    fun stripsCodeBlocksLinksUrlsAndMarkdown() {
        val input =
            """
            ## Resumen de cambios
            - Arreglé **el bug** en `src/app.ts` ([ver PR](https://example.com/pr/42))
            ```ts
            const secret = 123;
            console.log(secret);
            ```
            Más detalles en https://docs.example.com/guide/long/path
            """.trimIndent()
        val spoken = sanitizeForSpeech(input)
        assertFalse(spoken.contains("const secret"), "Fenced code should be replaced")
        assertFalse(spoken.contains("https://"), "Raw URLs should be removed")
        assertFalse(spoken.contains("**"), "Markdown bold markers should be removed")
        assertFalse(spoken.contains("`"), "Inline code backticks should be removed")
        assertTrue(spoken.contains("Resumen de cambios"))
        assertTrue(spoken.contains("bloque de código."))
        assertTrue(spoken.contains("ver PR"))
    }

    @Test
    fun truncatesLongReplyCleanlyWithinBudget() {
        val longText = "Primera oración clara y completa. " + "Palabra ".repeat(100)
        val spoken = sanitizeForSpeech(longText, maxChars = 120)
        assertTrue(spoken.length <= 121, "Spoken text exceeded cap: ${spoken.length}")
        assertTrue(spoken.startsWith("Primera oración clara y completa."))
    }

    @Test
    fun blankInputProducesEmptySpeech() {
        assertEquals("", sanitizeForSpeech("   \n\t  "))
    }

    @Test
    fun formatsPromptSpeechWithOptions() {
        val speech =
            buildPromptSpeech(
                title = "Confirmar deploy",
                body = "Se actualizará `Rp-relay` en producción",
                options = listOf("Sí, desplegar", "Cancelar"),
            )
        assertTrue(speech.contains("Pregunta del agente: Confirmar deploy."))
        assertTrue(speech.contains("Rp-relay"))
        assertTrue(speech.contains("Opciones: Sí, desplegar, Cancelar."))
    }
}
