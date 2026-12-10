package dev.j3pf.rp.ui.diff

import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.ui.chat.ChatToolActionId
import dev.j3pf.rp.ui.chat.resolveAvailableChatToolActions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DiffHunkReviewTest {
    @Test
    fun parsesStandardAndSingleLineHunkRanges() {
        assertEquals("L42-L58", parseHunkLineRange("@@ -10,5 +42,17 @@ fun demo()"))
        assertEquals("L7", parseHunkLineRange("@@ -7 +7 @@"))
        assertEquals("L12", parseHunkLineRange("@@ -12,1 +12,1 @@"))
        assertNull(parseHunkLineRange("not a hunk header"))
    }

    @Test
    fun formatsHunkCommentPromptWithFileAndLineRange() {
        assertEquals(
            "En `src/App.kt` (L10-L14): ",
            formatHunkCommentPrompt("src/App.kt", "@@ -8,3 +10,5 @@ class App"),
        )
        assertEquals(
            "En `README.md`: ",
            formatHunkCommentPrompt("README.md", "@@ invalid @@"),
        )
    }

    @Test
    fun worktreeCleanToolActionAppearsOnlyForManagedWorktrees() {
        val worktreeAgent =
            AgentSummary(
                agentId = "m1:s1",
                machineId = "m1",
                cwd = "/work/.rp-worktrees/repo-feat",
                online = true,
                redacted = false,
            )
        val regularAgent = worktreeAgent.copy(cwd = "/work/repo")

        val wtActions =
            resolveAvailableChatToolActions(
                agent = worktreeAgent,
                readOnly = false,
                hasBrowseFiles = true,
                hasLiveTerminal = false,
                hasBrowseMemory = false,
                hasGentleControl = false,
                hasDownloadFile = false,
                canPeekTerminal = false,
                hasCleanWorktree = true,
            )
        assertTrue(ChatToolActionId.CLEAN_WORKTREE in wtActions)

        val regActions =
            resolveAvailableChatToolActions(
                agent = regularAgent,
                readOnly = false,
                hasBrowseFiles = true,
                hasLiveTerminal = false,
                hasBrowseMemory = false,
                hasGentleControl = false,
                hasDownloadFile = false,
                canPeekTerminal = false,
                hasCleanWorktree = true,
            )
        assertFalse(ChatToolActionId.CLEAN_WORKTREE in regActions)
    }
}
