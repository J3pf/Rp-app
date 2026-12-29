package dev.j3pf.rp.ui.chat

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SandboxedHtmlPreviewTest {
    @Test
    fun sandboxedHtmlStripsScriptsAndMetaTagsAndInjectsStrictCsp() {
        val doc =
            buildSandboxedHtmlDocument(
                html =
                    "<meta http-equiv=\"refresh\" content=\"0;url=https://evil.example\">" +
                        "<h1>Hola</h1><script>alert(1)</script><script src=\"https://x.test/a.js\">",
                css = "body { color: red; } </style><script>evil()</script>",
            )
        assertTrue(doc.contains("default-src 'none'; base-uri 'none'; form-action 'none';"))
        assertTrue(doc.contains("object-src 'none'; frame-src 'none'; style-src 'unsafe-inline'; img-src data:; font-src data:;"))
        assertTrue(doc.contains("<h1>Hola</h1>"))
        assertFalse(doc.contains("<script"))
        assertFalse(doc.contains("https://evil.example"))
        assertFalse(doc.contains("</style><script>"))
    }

    @Test
    fun sandboxedHtmlCapsOversizedHtmlAndCssBeforeSanitization() {
        val oversizedHtml = "a".repeat(MAX_SANDBOXED_HTML_CHARS + 10_000) + "<script>alert(1)</script>"
        val oversizedCss = "/*x*/".repeat((MAX_SANDBOXED_CSS_CHARS / 5) + 500) + "</style><script>bad()</script>"
        val doc = buildSandboxedHtmlDocument(html = oversizedHtml, css = oversizedCss)
        assertFalse(doc.contains("<script"))
        assertTrue(doc.length <= MAX_SANDBOXED_HTML_CHARS + MAX_SANDBOXED_CSS_CHARS + 2_048)
    }
}
