package dev.j3pf.rp.ui.chat

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ThinkingFoldLogicTest {
    @Test
    fun liveThinkingStartsOpenWhileStreamingAndAutoFoldsOnCompletionWhenDefaultIsFalse() {
        val initial = ThinkingFoldLogic.initial(isStreaming = true, showThinkingByDefault = false)
        assertTrue(initial.open)
        assertTrue(initial.wasStreaming)

        val completed = ThinkingFoldLogic.onUpdate(initial, isStreaming = false, showThinkingByDefault = false)
        assertFalse(completed.open)
        assertFalse(completed.wasStreaming)
    }

    @Test
    fun liveThinkingStaysOpenOnCompletionWhenShowThinkingByDefaultIsTrue() {
        val initial = ThinkingFoldLogic.initial(isStreaming = true, showThinkingByDefault = true)
        assertTrue(initial.open)

        val completed = ThinkingFoldLogic.onUpdate(initial, isStreaming = false, showThinkingByDefault = true)
        assertTrue(completed.open)
    }

    @Test
    fun manualUserToggleIsPreservedAcrossStreamingCompletionAndSettingChanges() {
        // User collapses while streaming -> stays collapsed.
        val streaming = ThinkingFoldLogic.initial(isStreaming = true, showThinkingByDefault = false)
        val collapsedByUser = ThinkingFoldLogic.onUserToggle(streaming)
        assertFalse(collapsedByUser.open)
        assertTrue(collapsedByUser.userManuallyToggled)

        val stillStreaming = ThinkingFoldLogic.onUpdate(collapsedByUser, isStreaming = true, showThinkingByDefault = true)
        assertFalse(stillStreaming.open)

        // User re-opens while streaming -> stays open even when streaming completes and default is false.
        val reopenedByUser = ThinkingFoldLogic.onUserToggle(stillStreaming)
        assertTrue(reopenedByUser.open)
        val afterCompletion = ThinkingFoldLogic.onUpdate(reopenedByUser, isStreaming = false, showThinkingByDefault = false)
        assertTrue(afterCompletion.open)
    }

    @Test
    fun nonStreamingHistoryMessageRespectsShowThinkingByDefault() {
        assertFalse(ThinkingFoldLogic.initial(isStreaming = false, showThinkingByDefault = false).open)
        assertTrue(ThinkingFoldLogic.initial(isStreaming = false, showThinkingByDefault = true).open)
    }
}
