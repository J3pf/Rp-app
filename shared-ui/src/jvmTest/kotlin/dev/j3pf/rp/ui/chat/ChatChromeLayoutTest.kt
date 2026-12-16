package dev.j3pf.rp.ui.chat

import dev.j3pf.rp.protocol.AgentSummary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatChromeLayoutTest {
    private fun sampleAgent(
        online: Boolean = true,
        redacted: Boolean = false,
        launcher: String? = "gentle-shell-desktop",
    ): AgentSummary =
        AgentSummary(
            agentId = "m1:a1",
            machineId = "m1",
            machineName = "devbox",
            cwd = "/tmp/demo",
            status = "idle",
            online = online,
            redacted = redacted,
            launcher = launcher,
        )

    @Test
    fun `formatGitBranchBadge embeds diff count and avoids duplicate asterisk`() {
        assertNull(formatGitBranchBadge(null, 0))
        assertNull(formatGitBranchBadge("   ", 2))
        assertEquals("⎇ main" to false, formatGitBranchBadge("main", 0))
        assertEquals("⎇ main *" to true, formatGitBranchBadge("main *", 0))
        assertEquals("⎇ main · 3" to true, formatGitBranchBadge("main *", 3))
        assertEquals("⎇ feat/ui · 1" to true, formatGitBranchBadge("feat/ui", 1))
    }

    @Test
    fun `shouldShowVoiceHeaderAction only shows in top bar while active or speaking`() {
        assertFalse(shouldShowVoiceHeaderAction(hasVoiceToggle = true, handsFreeVoice = false, isSpeaking = false))
        assertTrue(shouldShowVoiceHeaderAction(hasVoiceToggle = true, handsFreeVoice = true, isSpeaking = false))
        assertTrue(shouldShowVoiceHeaderAction(hasVoiceToggle = true, handsFreeVoice = false, isSpeaking = true))
        assertFalse(shouldShowVoiceHeaderAction(hasVoiceToggle = false, handsFreeVoice = true, isSpeaking = true))
    }

    @Test
    fun `resolveAvailableChatToolActions exposes all eligible grid actions and enforces guards`() {
        val full =
            resolveAvailableChatToolActions(
                agent = sampleAgent(online = true, redacted = false, launcher = "gentle-shell-desktop"),
                readOnly = false,
                hasBrowseFiles = true,
                hasLiveTerminal = true,
                hasBrowseMemory = true,
                hasGentleControl = true,
                hasDownloadFile = true,
                canPeekTerminal = true,
            )
        assertEquals(
            listOf(
                ChatToolActionId.DIFF,
                ChatToolActionId.FILES,
                ChatToolActionId.LIVE_TERMINAL,
                ChatToolActionId.MEMORY,
                ChatToolActionId.GENTLE_CONTROL,
                ChatToolActionId.SEARCH,
                ChatToolActionId.DOWNLOAD,
                ChatToolActionId.SNAPSHOT_TERM,
                ChatToolActionId.INFO,
            ),
            full,
        )

        val readOnly =
            resolveAvailableChatToolActions(
                agent = sampleAgent(online = true, redacted = false, launcher = "gentle-shell-desktop"),
                readOnly = true,
                hasBrowseFiles = true,
                hasLiveTerminal = true,
                hasBrowseMemory = true,
                hasGentleControl = true,
                hasDownloadFile = true,
                canPeekTerminal = false,
            )
        assertEquals(
            listOf(ChatToolActionId.DIFF, ChatToolActionId.SEARCH, ChatToolActionId.INFO),
            readOnly,
        )

        val nonGentle =
            resolveAvailableChatToolActions(
                agent = sampleAgent(online = true, redacted = false, launcher = "agy"),
                readOnly = false,
                hasBrowseFiles = true,
                hasLiveTerminal = false,
                hasBrowseMemory = true,
                hasGentleControl = true,
                hasDownloadFile = false,
                canPeekTerminal = false,
            )
        assertFalse(ChatToolActionId.GENTLE_CONTROL in nonGentle)
        assertTrue(ChatToolActionId.MEMORY in nonGentle)
        assertTrue(ChatToolActionId.FILES in nonGentle)
    }

    @Test
    fun `resolveComposerPlusItems unifies attachments with optional terminal and shortcuts`() {
        assertEquals(
            listOf(
                ComposerPlusActionId.DOCUMENT,
                ComposerPlusActionId.GALLERY,
                ComposerPlusActionId.CAMERA,
            ),
            resolveComposerPlusItems(canQuickTerm = false, hasQuickShortcuts = false),
        )
        assertEquals(
            listOf(
                ComposerPlusActionId.DOCUMENT,
                ComposerPlusActionId.GALLERY,
                ComposerPlusActionId.CAMERA,
                ComposerPlusActionId.QUICK_TERMINAL,
                ComposerPlusActionId.QUICK_SHORTCUTS,
            ),
            resolveComposerPlusItems(canQuickTerm = true, hasQuickShortcuts = true),
        )
    }

    @Test
    fun `tools sheet drag clamps upward movement at zero and dismisses only on downward threshold or fling`() {
        assertEquals(0f, clampSheetDragOffset(currentOffsetPx = 0f, deltaPx = -250f))
        assertEquals(40f, clampSheetDragOffset(currentOffsetPx = 100f, deltaPx = -60f))
        assertEquals(120f, clampSheetDragOffset(currentOffsetPx = 80f, deltaPx = 40f))

        assertFalse(shouldDismissSheetDrag(offsetPx = 0f, velocityPxPerSec = -3000f, dismissDistancePx = 300f))
        assertFalse(shouldDismissSheetDrag(offsetPx = 0f, velocityPxPerSec = 1500f, dismissDistancePx = 300f))
        assertFalse(shouldDismissSheetDrag(offsetPx = 100f, velocityPxPerSec = 200f, dismissDistancePx = 300f))
        assertTrue(shouldDismissSheetDrag(offsetPx = 300f, velocityPxPerSec = 0f, dismissDistancePx = 300f))
        assertTrue(shouldDismissSheetDrag(offsetPx = 40f, velocityPxPerSec = 1000f, dismissDistancePx = 300f))
    }

    @Test
    fun `computeAdaptiveComposerGeometry arranges 1-row collapsed and 2-row expanded without negative widths`() {
        val collapsed =
            computeAdaptiveComposerGeometry(
                expanded = false,
                maxWidth = 360,
                plusWidth = 38,
                trailingWidth = 38,
                horizontalGap = 6,
                expandedFieldHPad = 8,
                collapsedFieldHPad = 2,
            )
        assertEquals(268, collapsed.fieldWidth)
        assertEquals(0, collapsed.toolbarWidth)
        assertEquals(46, collapsed.fieldX)

        val expanded =
            computeAdaptiveComposerGeometry(
                expanded = true,
                maxWidth = 360,
                plusWidth = 38,
                trailingWidth = 78,
                horizontalGap = 6,
                expandedFieldHPad = 8,
                collapsedFieldHPad = 2,
            )
        assertEquals(344, expanded.fieldWidth)
        assertEquals(232, expanded.toolbarWidth)
        assertEquals(8, expanded.fieldX)

        val cramped =
            computeAdaptiveComposerGeometry(
                expanded = false,
                maxWidth = 40,
                plusWidth = 38,
                trailingWidth = 38,
                horizontalGap = 6,
                expandedFieldHPad = 8,
                collapsedFieldHPad = 2,
            )
        assertEquals(0, cramped.fieldWidth)
        assertEquals(0, cramped.toolbarWidth)
    }

    @Test
    fun `computeVoiceWaveBarFraction stays bounded, lifts with amplitude, and peaks near center`() {
        val quietCenter = computeVoiceWaveBarFraction(barIndex = 3, barCount = 7, amplitude = 0f, phase = 0f)
        val loudCenter = computeVoiceWaveBarFraction(barIndex = 3, barCount = 7, amplitude = 1f, phase = 0f)
        val loudEdge = computeVoiceWaveBarFraction(barIndex = 0, barCount = 7, amplitude = 1f, phase = 0f)
        val nanAmp = computeVoiceWaveBarFraction(barIndex = 3, barCount = 7, amplitude = Float.NaN, phase = 0f)

        assertTrue(quietCenter in 0.18f..0.4f)
        assertTrue(loudCenter > quietCenter)
        assertTrue(loudCenter in 0.18f..1f)
        assertTrue(loudCenter > loudEdge)
        assertEquals(quietCenter, nanAmp)
    }
}
