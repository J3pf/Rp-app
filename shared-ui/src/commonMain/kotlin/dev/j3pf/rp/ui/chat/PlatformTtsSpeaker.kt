package dev.j3pf.rp.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import dev.j3pf.rp.chat.AssistantMsg
import dev.j3pf.rp.chat.ChatItem
import dev.j3pf.rp.chat.PromptCard
import kotlinx.coroutines.flow.StateFlow

/** Platform text-to-speech bridge used by Hands-Free Voice Mode. */
interface PlatformTtsSpeaker {
    val isAvailable: Boolean
    val isSpeaking: StateFlow<Boolean>

    fun speak(
        text: String,
        onDone: (() -> Unit)? = null,
    )

    fun stop()

    fun release()
}

@Composable
expect fun rememberPlatformTtsSpeaker(): PlatformTtsSpeaker

/**
 * Watches chat items while [enabled] is true, speaking newly settled assistant replies
 * and newly opened agent prompts without re-reading historical messages.
 */
@Composable
fun HandsFreeVoiceEffect(
    agentId: String?,
    enabled: Boolean,
    working: Boolean,
    items: List<ChatItem>,
    speaker: PlatformTtsSpeaker,
    onSpeechFinished: (() -> Unit)? = null,
) {
    val currentOnFinished by rememberUpdatedState(onSpeechFinished)
    var lastAssistantKey by remember(agentId) { mutableStateOf<String?>(null) }
    var lastPromptKey by remember(agentId) { mutableStateOf<String?>(null) }
    var initializedForToggle by remember(agentId, enabled) { mutableStateOf(false) }

    LaunchedEffect(enabled) {
        if (!enabled) {
            speaker.stop()
        }
    }

    LaunchedEffect(agentId, enabled, working, items) {
        if (!enabled || !speaker.isAvailable) return@LaunchedEffect

        val latestAssistant = items.lastOrNull { it is AssistantMsg && !it.streaming && it.plainText.isNotBlank() } as? AssistantMsg
        val latestPrompt = items.lastOrNull { it is PromptCard && !it.resolved } as? PromptCard

        if (!initializedForToggle) {
            lastAssistantKey = latestAssistant?.key
            lastPromptKey = latestPrompt?.prompt?.promptId
            initializedForToggle = true
            return@LaunchedEffect
        }

        if (latestPrompt != null && latestPrompt.prompt.promptId != lastPromptKey) {
            lastPromptKey = latestPrompt.prompt.promptId
            val speech =
                buildPromptSpeech(
                    title = latestPrompt.prompt.title,
                    body = latestPrompt.prompt.message,
                    options = latestPrompt.prompt.options.map { it.label },
                )
            if (speech.isNotBlank()) {
                speaker.speak(speech) { currentOnFinished?.invoke() }
            }
            return@LaunchedEffect
        }

        if (!working && latestAssistant != null && latestAssistant.key != lastAssistantKey) {
            lastAssistantKey = latestAssistant.key
            val speech = sanitizeForSpeech(latestAssistant.plainText)
            if (speech.isNotBlank()) {
                speaker.speak(speech) { currentOnFinished?.invoke() }
            }
        }
    }
}
