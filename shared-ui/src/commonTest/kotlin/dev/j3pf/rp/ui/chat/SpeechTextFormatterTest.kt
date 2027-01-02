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
    fun addsSentenceBoundaryBetweenUnpunctuatedLines() {
        val input =
            """
            ### Primero, sobre tu pregunta de los límites de audio
            Verifiqué el código real y SÍ existe un tope.
            """.trimIndent()
        val spoken = sanitizeForSpeech(input)
        assertEquals(
            "Primero, sobre tu pregunta de los límites de audio. Verifiqué el código real y SÍ existe un tope.",
            spoken,
        )
    }

    @Test
    fun stripsFlattenedInlineHeadingsAndTruncatedLinks() {
        val flattened =
            "¡Listo! Ya quedó instalada en tu S25 Ultra (One UI 9). ### Qué se pulió --- En [Notific..."
        val spoken = sanitizeForSpeech(flattened)
        assertEquals(
            "¡Listo! Ya quedó instalada en tu S25 Ultra (One UI 9). Qué se pulió En Notific...",
            spoken,
        )

        val truncatedUrl = "Revisá [NotificationFactory.kt](file:///mnt/datos/Notif..."
        assertEquals("Revisá NotificationFactory.kt", sanitizeForSpeech(truncatedUrl))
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
    fun stripsUnclosedFencedCodeBlocks() {
        val truncated =
            """
            Resumen listo.
            ```kotlin
            val secretToken = "sk-live-123456"
            println(secretToken)
            """.trimIndent()
        val spoken = sanitizeForSpeech(truncated)
        assertTrue(spoken.contains("Resumen listo."))
        assertTrue(spoken.contains("bloque de código."))
        assertFalse(spoken.contains("secretToken"), "Unclosed code fence must not leak code into speech")
        assertFalse(spoken.contains("```"), "Unclosed fence backticks must be stripped")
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

    @Test
    fun cyclesAndFormatsHandsFreeSpeechRates() {
        assertEquals(1.25f, nextHandsFreeSpeechRate(1.0f))
        assertEquals(1.5f, nextHandsFreeSpeechRate(1.25f))
        assertEquals(1.0f, nextHandsFreeSpeechRate(1.5f))
        assertEquals(1.0f, nextHandsFreeSpeechRate(2.0f))

        assertEquals("1.0×", formatHandsFreeSpeechRate(1.0f))
        assertEquals("1.25×", formatHandsFreeSpeechRate(1.25f))
        assertEquals("1.5×", formatHandsFreeSpeechRate(1.5f))
    }

    @Test
    fun gatesVoiceAutoSendSafely() {
        assertTrue(
            shouldAutoSendVoiceTranscript(
                transcript = "Corre los tests del módulo protocol",
                handsFreeEnabled = true,
                autoSendEnabled = true,
                readOnly = false,
                requiresAuth = false,
            ),
        )
        assertFalse(
            shouldAutoSendVoiceTranscript(
                transcript = "Hola",
                handsFreeEnabled = false,
                autoSendEnabled = true,
                readOnly = false,
                requiresAuth = false,
            ),
        )
        assertFalse(
            shouldAutoSendVoiceTranscript(
                transcript = "Hola",
                handsFreeEnabled = true,
                autoSendEnabled = false,
                readOnly = false,
                requiresAuth = false,
            ),
        )
        assertFalse(
            shouldAutoSendVoiceTranscript(
                transcript = "Hola",
                handsFreeEnabled = true,
                autoSendEnabled = true,
                readOnly = true,
                requiresAuth = false,
            ),
        )
        assertFalse(
            shouldAutoSendVoiceTranscript(
                transcript = "Hola",
                handsFreeEnabled = true,
                autoSendEnabled = true,
                readOnly = false,
                requiresAuth = true,
            ),
        )
        assertFalse(
            shouldAutoSendVoiceTranscript(
                transcript = "   ",
                handsFreeEnabled = true,
                autoSendEnabled = true,
                readOnly = false,
                requiresAuth = false,
            ),
        )
        assertFalse(
            shouldAutoSendVoiceTranscript(
                transcript = "  /quit",
                handsFreeEnabled = true,
                autoSendEnabled = true,
                readOnly = false,
                requiresAuth = false,
            ),
        )
    }
}
