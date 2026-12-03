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
}
