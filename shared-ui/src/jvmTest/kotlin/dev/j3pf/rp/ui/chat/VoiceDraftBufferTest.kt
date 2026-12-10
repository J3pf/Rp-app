package dev.j3pf.rp.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals

class VoiceDraftBufferTest {
    @Test
    fun cleansMultipleSpacesAndBlankLines() {
        assertEquals(
            "Agrega validacion Zod\nCorre los tests",
            cleanVoiceDraftText("  Agrega   validacion   Zod  \n\n   Corre   los   tests  "),
        )
    }

    @Test
    fun appendsMultipleSpokenBurstsWithCleanPunctuation() {
        val first = appendVoiceDraftFragment("", "cambia el endpoint de usuarios")
        assertEquals("cambia el endpoint de usuarios", first)

        val second = appendVoiceDraftFragment(first, "mejor primero agrega validacion")
        assertEquals("cambia el endpoint de usuarios.\nmejor primero agrega validacion", second)

        val third = appendVoiceDraftFragment("Ya corriste los tests?", "si no, correlos ahora")
        assertEquals("Ya corriste los tests?\nsi no, correlos ahora", third)
    }
}
