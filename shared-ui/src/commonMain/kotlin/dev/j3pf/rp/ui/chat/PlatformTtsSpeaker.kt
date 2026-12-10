package dev.j3pf.rp.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
        rate: Float = 1.0f,
        onDone: (() -> Unit)? = null,
    )

    fun stop()

    fun release()
}

@Composable
expect fun rememberPlatformTtsSpeaker(): PlatformTtsSpeaker

/**
 * Compact bar rendered below [ChatTopBar] while Hands-Free Voice Mode is enabled.
 * Provides TTS speed cycling, stop-speaking control, optional auto-send opt-in,
 * and a cancellable auto-send countdown indicator.
 */
@Composable
fun HandsFreeControlBar(
    speechRate: Float,
    onCycleSpeechRate: () -> Unit,
    isSpeaking: Boolean,
    onStopSpeaking: () -> Unit,
    autoSendSupported: Boolean = false,
    autoSendEnabled: Boolean = false,
    onToggleAutoSend: (() -> Unit)? = null,
    autoSendCountdownSec: Int? = null,
    onCancelAutoSend: (() -> Unit)? = null,
    voiceBufferEnabled: Boolean = false,
    onToggleVoiceBuffer: (() -> Unit)? = null,
    voiceBufferDraft: String = "",
    onVoiceBufferDraftChange: ((String) -> Unit)? = null,
    onDictateMoreVoiceBuffer: (() -> Unit)? = null,
    onClearVoiceBuffer: (() -> Unit)? = null,
    onSendVoiceBuffer: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val statusLabel =
                    when {
                        autoSendCountdownSec != null -> "Enviando en ${autoSendCountdownSec}s…"
                        isSpeaking -> "Hablando…"
                        voiceBufferEnabled -> "Borrador voz"
                        else -> "Manos libres"
                    }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (autoSendCountdownSec != null && onCancelAutoSend != null) {
                    TextButton(
                        onClick = onCancelAutoSend,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(30.dp),
                    ) {
                        Text("Cancelar", style = MaterialTheme.typography.labelMedium)
                    }
                } else if (isSpeaking) {
                    TextButton(
                        onClick = onStopSpeaking,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(30.dp),
                    ) {
                        Text("Parar", style = MaterialTheme.typography.labelMedium)
                    }
                }
                AssistChip(
                    onClick = onCycleSpeechRate,
                    label = {
                        Text(
                            text = formatHandsFreeSpeechRate(speechRate),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    modifier = Modifier.height(28.dp),
                )
                if (autoSendSupported && onToggleVoiceBuffer != null) {
                    FilterChip(
                        selected = voiceBufferEnabled,
                        onClick = onToggleVoiceBuffer,
                        label = {
                            Text(
                                text = "Borrador",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                        modifier = Modifier.height(28.dp),
                    )
                }
                if (autoSendSupported && onToggleAutoSend != null) {
                    FilterChip(
                        selected = autoSendEnabled,
                        onClick = onToggleAutoSend,
                        label = {
                            Text(
                                text = "Auto",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                        modifier = Modifier.height(28.dp),
                    )
                }
            }
            if (voiceBufferEnabled && voiceBufferDraft.isBlank() && onDictateMoreVoiceBuffer != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Dicta varias ideas y edítalas antes de enviar",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = onDictateMoreVoiceBuffer,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(30.dp),
                    ) {
                        Text("+ Dictar", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            if (voiceBufferEnabled && voiceBufferDraft.isNotBlank()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (onVoiceBufferDraftChange != null) {
                        OutlinedTextField(
                            value = voiceBufferDraft,
                            onValueChange = onVoiceBufferDraftChange,
                            textStyle = MaterialTheme.typography.bodySmall,
                            maxLines = 4,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = voiceBufferDraft,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (onDictateMoreVoiceBuffer != null) {
                            OutlinedButton(
                                onClick = onDictateMoreVoiceBuffer,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(32.dp),
                            ) {
                                Text("+ Dictar", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        if (onClearVoiceBuffer != null) {
                            TextButton(
                                onClick = onClearVoiceBuffer,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(32.dp),
                            ) {
                                Text("Limpiar", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        if (onSendVoiceBuffer != null) {
                            Button(
                                onClick = onSendVoiceBuffer,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier.height(32.dp),
                            ) {
                                Text("Enviar", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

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
    speechRate: Float = 1.0f,
    onSpeechFinished: (() -> Unit)? = null,
) {
    val currentOnFinished by rememberUpdatedState(onSpeechFinished)
    val currentSpeechRate by rememberUpdatedState(speechRate)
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
                speaker.speak(speech, rate = currentSpeechRate) { currentOnFinished?.invoke() }
            }
            return@LaunchedEffect
        }

        if (!working && latestAssistant != null && latestAssistant.key != lastAssistantKey) {
            lastAssistantKey = latestAssistant.key
            val speech = sanitizeForSpeech(latestAssistant.plainText)
            if (speech.isNotBlank()) {
                speaker.speak(speech, rate = currentSpeechRate) { currentOnFinished?.invoke() }
            }
        }
    }
}
