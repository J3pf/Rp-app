package dev.j3pf.rp.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
    }
}
