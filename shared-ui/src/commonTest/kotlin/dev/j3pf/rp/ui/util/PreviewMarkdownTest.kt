package dev.j3pf.rp.ui.util

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PreviewMarkdownTest {
    @Test
    fun parsesBoldInlineCodeAndItalicWithoutRawMarkers() {
        val formatted = formatInlinePreviewMarkdown("Encontré **3 casos concretos** en `ChatScreen.kt` y *más* detalles.")
        assertEquals("Encontré 3 casos concretos en ChatScreen.kt y más detalles.", formatted.text)
        assertTrue(formatted.spanStyles.any { it.item.fontWeight == FontWeight.Bold })
        assertTrue(formatted.spanStyles.any { it.item.fontFamily == FontFamily.Monospace })
        assertTrue(formatted.spanStyles.any { it.item.fontStyle == FontStyle.Italic })
    }

    @Test
    fun preservesUnclosedDelimitersAndBulletAsterisksSafely() {
        val raw = "2 * 3 = 6 y **sin cerrar"
        val formatted = formatInlinePreviewMarkdown(raw)
        assertEquals(raw, formatted.text)
    }
}
