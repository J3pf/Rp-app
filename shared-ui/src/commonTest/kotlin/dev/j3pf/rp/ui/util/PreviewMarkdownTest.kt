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

    @Test
    fun formatsTruncatedBoldAndInlineCodeWithTrailingEllipsis() {
        val boldTruncated = formatInlinePreviewMarkdown("menos wow: **en c...")
        assertEquals("menos wow: en c...", boldTruncated.text)
        assertTrue(boldTruncated.spanStyles.any { it.item.fontWeight == FontWeight.Bold })

        val codeTruncated = formatInlinePreviewMarkdown("si usás el VPS (`relay.i...")
        assertEquals("si usás el VPS (relay.i...", codeTruncated.text)
        assertTrue(codeTruncated.spanStyles.any { it.item.fontFamily == FontFamily.Monospace })
    }

    @Test
    fun highlightsAllCaseInsensitiveOccurrencesWhilePreservingMarkdownSpans() {
        val md = formatInlinePreviewMarkdown("Revisé **CliniFlow** y el flujo de cliniflow")
        val highlighted = highlightSearchQuery(md, "CLINIFLOW", isActiveItem = true)
        assertEquals("Revisé CliniFlow y el flujo de cliniflow", highlighted.text)
        val bgSpans = highlighted.spanStyles.filter { it.item.background.alpha > 0f }
        assertEquals(2, bgSpans.size)
        assertEquals(7, bgSpans[0].start)
        assertEquals(16, bgSpans[0].end)
        assertEquals(31, bgSpans[1].start)
        assertEquals(40, bgSpans[1].end)
    }
}
