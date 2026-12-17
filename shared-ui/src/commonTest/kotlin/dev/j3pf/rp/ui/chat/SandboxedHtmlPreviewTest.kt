package dev.j3pf.rp.ui.chat

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SandboxedHtmlPreviewTest {
    @Test
    fun sandboxedHtmlStripsScriptsAndMetaTagsAndInjectsStrictCsp() {
        val doc =
            buildSandboxedHtmlDocument(
                html = "<meta http-equiv=\"refresh\" content=\"0;url=https://evil.example\"><h1>Hola</h1><script>alert(1)</script>",
                css = "body { color: red; } </style><script>evil()</script>",
            )
        assertTrue(doc.contains("default-src 'none'; style-src 'unsafe-inline'; img-src data:; font-src data:;"))
        assertTrue(doc.contains("<h1>Hola</h1>"))
        assertFalse(doc.contains("<script>alert(1)</script>"))
        assertFalse(doc.contains("https://evil.example"))
        assertFalse(doc.contains("</style><script>"))
    }
}
