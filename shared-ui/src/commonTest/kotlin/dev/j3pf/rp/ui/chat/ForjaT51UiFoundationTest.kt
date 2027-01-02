package dev.j3pf.rp.ui.chat

import dev.j3pf.rp.ui.util.formatInlinePreviewMarkdown
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ForjaT51UiFoundationTest {
    @Test
    fun `TermUnlockWindow rejects clock rollback and expires cleanly at ttlMs`() {
        var now = 10_000L
        val win = TermUnlockWindow(ttlMs = 60_000L, nowMs = { now })
        win.grant("m1:a1", "p1")
        assertTrue(win.isUnlocked("m1:a1", "p1"))
        assertFalse(win.isUnlocked("m1:a1", "p2"))
        assertFalse(win.isUnlocked("m1:a2", "p1"))

        // Backward clock jump revokes unlock fail-closed
        now = 9_999L
        assertFalse(win.isUnlocked("m1:a1", "p1"))

        // Re-grant and verify strict upper bound at ttlMs
        now = 20_000L
        win.grant("m1:a1", "p1")
        now = 79_999L
        assertTrue(win.isUnlocked("m1:a1", "p1"))
        now = 80_000L
        assertFalse(win.isUnlocked("m1:a1", "p1"))
    }

    @Test
    fun `buildSandboxedHtmlDocument strips nested tag reassembly and dangerous elements to fixed point`() {
        val evil =
            "<scr<script>ipt>alert(1)</scr</script>ipt>" +
                "<me<meta>ta http-equiv=\"refresh\" content=\"0;url=https://evil.example\">" +
                "<link rel=\"dns-prefetch\" href=\"https://leak.example\">" +
                "<base href=\"https://evil.example/\">" +
                "<iframe srcdoc=\"<script>alert(2)</script>\"></iframe>" +
                "<object data=\"https://evil.example/x.swf\"></object>" +
                "<embed src=\"https://evil.example/x.swf\">" +
                "<p>Safe</p>"
        val doc = buildSandboxedHtmlDocument(html = evil, css = "</st</style>yle><scr<script>ipt>x()</script>")
        assertTrue(doc.contains("<p>Safe</p>"))
        assertFalse(doc.contains("<script", ignoreCase = true))
        assertFalse(doc.contains("evil.example", ignoreCase = true))
        assertFalse(doc.contains("leak.example", ignoreCase = true))
        assertFalse(doc.contains("<link", ignoreCase = true))
        assertFalse(doc.contains("<base", ignoreCase = true))
        assertFalse(doc.contains("<iframe", ignoreCase = true))
        assertFalse(doc.contains("<object", ignoreCase = true))
        assertFalse(doc.contains("<embed", ignoreCase = true))

        // Deep nesting (> 10 passes and > 64 passes fail-closed) must not reassemble <meta>/<script>/</style>
        val deepNestedMeta =
            "<me".repeat(12) + "<meta>" + "ta>".repeat(11) + "ta http-equiv=\"refresh\" content=\"0;url=https://evil.example\">"
        val deepNestedScript = "<scr".repeat(70) + "<script>" + "ipt>".repeat(70)
        val deepCss = "</st" + "<scr".repeat(12) + "<script></script>" + "ipt></script>".repeat(12) + "yle>"
        val deepDoc = buildSandboxedHtmlDocument(html = "$deepNestedMeta$deepNestedScript<p>Ok</p>", css = deepCss)
        assertFalse(deepDoc.contains("http-equiv=\"refresh\"", ignoreCase = true))
        assertFalse(deepDoc.contains("<script", ignoreCase = true))
        assertEquals(1, deepDoc.split("</style>").size - 1, "Attacker CSS must never close the document <style> block")

        // Unclosed EOF dangerous tags must NOT be closed by appended </body>
        val eofMeta =
            buildSandboxedHtmlDocument(
                html = "<p>Hi</p><meta http-equiv=\"refresh\" content=\"0;url=https://evil.example\" ",
                css = null,
            )
        assertTrue(eofMeta.contains("<p>Hi</p>"))
        assertFalse(eofMeta.contains("evil.example", ignoreCase = true))
        assertFalse(eofMeta.contains("http-equiv=\"refresh\"", ignoreCase = true))
    }

    @Test
    fun `formatInlinePreviewMarkdown stays linear on many unmatched delimiters`() {
        val pathological = "*a ".repeat(4_000) + "**unclosed `unclosed"
        val out = formatInlinePreviewMarkdown(pathological)
        assertEquals(pathological, out.text)
    }
}
