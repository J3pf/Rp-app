package dev.j3pf.rp.ui.chat

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ForjaT51JvmPreviewTest {
    @Test
    fun jvmPreviewBoundsInputAndStripsStyleAndScriptBodyText() {
        val html = "<style>.secret { color: red; }</style><script>alert('xss')</script><div>Visible</div>"
        val text = extractJvmSandboxedHtmlPreviewText(html, compact = true)
        assertTrue("Visible" in text)
        assertFalse("color: red" in text)
        assertFalse("alert" in text)
    }
}
