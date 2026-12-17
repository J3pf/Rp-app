package dev.j3pf.rp.ui.chat

import dev.j3pf.rp.ui.components.ParsedFileLink
import dev.j3pf.rp.ui.components.parseMarkdownFileUri
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FileMentionTest {
    @Test
    fun extractAtMentionQueryDetectsTrailingFileMentionsAndIgnoresEmails() {
        assertEquals("", extractAtMentionQuery("@"))
        assertEquals("Chat", extractAtMentionQuery("revisa @Chat"))
        assertEquals("src/App.kt", extractAtMentionQuery("mira (@src/App.kt"))
        assertNull(extractAtMentionQuery("hola mundo"))
        assertNull(extractAtMentionQuery("user@example.com"))
        assertNull(extractAtMentionQuery("revisa @Chat y sigue"))
    }

    @Test
    fun applyAtMentionReplacesTrailingQueryCleanly() {
        assertEquals("revisa @src/ChatScreen.kt ", applyAtMention("revisa @Chat", "src/ChatScreen.kt"))
        assertEquals("@README.md ", applyAtMention("@", "README.md"))
        assertEquals("hola @README.md ", applyAtMention("hola", "README.md"))
        assertEquals("@README.md ", applyAtMention("", "README.md"))
        assertEquals("hola @README.md ", applyAtMention("hola ", "README.md"))
        assertEquals("mira (@src/App.kt ", applyAtMention("mira (@src/App", "src/App.kt"))
    }

    @Test
    fun applyAtMentionPreservesPriorMentionsAndEmailsWhenNoActiveTrailingMention() {
        assertEquals(
            "revisa @a.kt y compara @b.kt ",
            applyAtMention("revisa @a.kt y compara", "b.kt"),
        )
        assertEquals(
            "revisa @a.kt @b.kt ",
            applyAtMention("revisa @a.kt ", "b.kt"),
        )
        assertEquals(
            "contact user@example.com @b.kt ",
            applyAtMention("contact user@example.com", "b.kt"),
        )
        assertEquals(
            "revisa @a.kt y @Chat.kt ",
            applyAtMention("revisa @a.kt y @Ch", "Chat.kt"),
        )
    }

    @Test
    fun parseMarkdownFileUriParsesPosixWindowsLineRangesAndRejectsUnsafeSchemes() {
        assertEquals(
            ParsedFileLink(
                path = "/home/luisc/.gemini/antigravity-cli/brain/uuid/competitive_new_features_audit.md",
                startLine = null,
                endLine = null,
            ),
            parseMarkdownFileUri(
                "file:///home/luisc/.gemini/antigravity-cli/brain/uuid/competitive_new_features_audit.md",
            ),
        )
        assertEquals(
            ParsedFileLink(path = "/mnt/repo/ChatViewModel.kt", startLine = 10, endLine = 25),
            parseMarkdownFileUri("file:///mnt/repo/ChatViewModel.kt#L10-L25"),
        )
        assertEquals(
            ParsedFileLink(path = "/mnt/repo/My File español.md", startLine = 42, endLine = 42),
            parseMarkdownFileUri("file://localhost/mnt/repo/My%20File%20espa%C3%B1ol.md#L42"),
        )
        assertEquals(
            ParsedFileLink(path = "C:/Users/dev/app/main.ts", startLine = 5, endLine = 9),
            parseMarkdownFileUri("file:///C:/Users/dev/app/main.ts#5-9"),
        )
        // Reject non-file schemes, remote host authorities, UNC/double-slash paths, malformed encodings, NUL bytes, and bare roots.
        assertNull(parseMarkdownFileUri("https://example.com/a.md"))
        assertNull(parseMarkdownFileUri("javascript:alert(1)"))
        assertNull(parseMarkdownFileUri("file://evil.example/share/a.md"))
        assertNull(parseMarkdownFileUri("file:////evil.com/share/a.md"))
        assertNull(parseMarkdownFileUri("file://localhost//evil.com/share/a.md"))
        assertNull(parseMarkdownFileUri("file:///%5C%5Cevil.com/share/a.md"))
        assertNull(parseMarkdownFileUri("file:///"))
        assertNull(parseMarkdownFileUri("file:////"))
        assertNull(parseMarkdownFileUri("file:///tmp/a%00b.md"))
        assertNull(parseMarkdownFileUri("file:///tmp/bad%ZZ.md"))
        assertNull(parseMarkdownFileUri("file:///tmp/bad%2"))
        assertNull(parseMarkdownFileUri("file:///tmp/bad%FF.md"))
    }

    @Test
    fun markdownAndLanguageHelpersIdentifyCommonFiles() {
        assertTrue(isMarkdownFilePath("competitive_new_features_audit.md"))
        assertTrue(isMarkdownFilePath("docs/PLAN.MDX"))
        assertFalse(isMarkdownFilePath("src/App.kt"))
        assertEquals("kotlin", inferCodeLanguageFromPath("ChatViewModel.kt"))
        assertEquals("ts", inferCodeLanguageFromPath("src/host/files.ts"))
        assertEquals("sql", inferCodeLanguageFromPath("migrations/0010.sql"))
        assertNull(inferCodeLanguageFromPath("LICENSE"))
    }

    @Test
    fun extractCopyableContentHandlesLineRangesCrlfAndOutOfBounds() {
        val crlf = "line1\r\nline2\r\nline3\r\nline4"
        assertEquals(crlf, extractCopyableContent(crlf, startLine = null, endLine = null))
        assertEquals("line2\nline3", extractCopyableContent(crlf, startLine = 2, endLine = 3))
        assertEquals("line4", extractCopyableContent(crlf, startLine = 4, endLine = 99))
        assertEquals(crlf, extractCopyableContent(crlf, startLine = 50, endLine = 60))
    }

    @Test
    fun fileViewerFontScaleStepsAndFormatsWithinBounds() {
        assertEquals(0.80f, stepFileViewerFontScale(0.90f, -0.10f))
        assertEquals(0.70f, stepFileViewerFontScale(0.70f, -0.10f))
        assertEquals(1.00f, stepFileViewerFontScale(0.90f, +0.10f))
        assertEquals(1.30f, stepFileViewerFontScale(1.30f, +0.10f))
        assertEquals("70%", formatFileViewerFontScalePercent(0.50f))
        assertEquals("90%", formatFileViewerFontScalePercent(0.90f))
        assertEquals("130%", formatFileViewerFontScalePercent(1.90f))
    }

    @Test
    fun previewableImagePathMatchesRasterImagesOnly() {
        assertTrue(isPreviewableImagePath("/brain/uuid/mockup.PNG"))
        assertTrue(isPreviewableImagePath("/brain/uuid/photo.jpg?v=1#top"))
        assertTrue(isPreviewableImagePath("assets/banner.webp"))
        assertTrue(isPreviewableImagePath("anim.gif"))
        assertFalse(isPreviewableImagePath("icon.svg"))
        assertFalse(isPreviewableImagePath("plan.md"))
    }
}
