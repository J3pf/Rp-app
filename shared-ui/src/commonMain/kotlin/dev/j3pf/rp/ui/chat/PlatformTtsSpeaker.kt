package dev.j3pf.rp.ui.chat

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.j3pf.rp.chat.AssistantMsg
import dev.j3pf.rp.chat.ChatItem
import dev.j3pf.rp.chat.PromptCard
import dev.j3pf.rp.ui.theme.LocalReducedMotion
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSurfaces
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.PI
import kotlin.math.sin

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
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current
    val speakingTint = MaterialTheme.colorScheme.tertiary
    val activeChipColors =
        FilterChipDefaults.filterChipColors(
            containerColor = surfaces.insetBlock,
            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    Surface(
        color = surfaces.activeCard,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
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
                if (isSpeaking) {
                    SpeakingWaveBars(
                        color = speakingTint,
                        maxHeight = 14.dp,
                    )
                }
                Text(
                    text = statusLabel,
                    style =
                        MaterialTheme.typography.labelMedium.copy(
                            fontFamily = monoFont,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                    color =
                        if (isSpeaking) {
                            speakingTint
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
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
                        Text("Parar", style = MaterialTheme.typography.labelMedium, color = speakingTint)
                    }
                }
                AssistChip(
                    onClick = onCycleSpeechRate,
                    shape = RpShapes.pill,
                    colors =
                        AssistChipDefaults.assistChipColors(
                            containerColor = surfaces.insetBlock,
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    border = BorderStroke(1.dp, surfaces.hairline),
                    label = {
                        Text(
                            text = formatHandsFreeSpeechRate(speechRate),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                        )
                    },
                    modifier = Modifier.height(28.dp),
                )
                if (autoSendSupported && onToggleVoiceBuffer != null) {
                    FilterChip(
                        selected = voiceBufferEnabled,
                        onClick = onToggleVoiceBuffer,
                        shape = RpShapes.pill,
                        colors = activeChipColors,
                        border =
                            FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = voiceBufferEnabled,
                                borderColor = surfaces.hairline,
                                selectedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                            ),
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
                        shape = RpShapes.pill,
                        colors = activeChipColors,
                        border =
                            FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = autoSendEnabled,
                                borderColor = surfaces.hairline,
                                selectedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                            ),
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
                HorizontalDivider(color = surfaces.hairline)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Dicta varias ideas y edítalas antes de enviar",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                HorizontalDivider(color = surfaces.hairline)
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
            HorizontalDivider(color = surfaces.hairline)
        }
    }
}

/** Compact 4-bar Dark Precision audio wave rendered while TTS is speaking. */
@Composable
internal fun SpeakingWaveBars(
    color: Color,
    maxHeight: Dp = 16.dp,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = LocalReducedMotion.current
    val phase =
        if (reducedMotion) {
            0.8f
        } else {
            val transition = rememberInfiniteTransition(label = "ttsSpeakingWave")
            transition
                .animateFloat(
                    initialValue = 0f,
                    targetValue = (2.0 * PI).toFloat(),
                    animationSpec =
                        infiniteRepeatable(
                            animation = tween(durationMillis = 920, easing = LinearEasing),
                            repeatMode = RepeatMode.Restart,
                        ),
                    label = "ttsSpeakingPhase",
                ).value
        }
    Row(
        modifier = modifier.height(maxHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (i in 0 until 4) {
            val wave = (sin(phase + i * 1.15f) + 1f) * 0.5f
            val fraction = (0.28f + wave * 0.72f).coerceIn(0.28f, 1f)
            Box(
                modifier =
                    Modifier
                        .width(2.5.dp)
                        .height(maxHeight * fraction)
                        .clip(RoundedCornerShape(999.dp))
                        .background(color.copy(alpha = if (i == 1 || i == 2) 0.95f else 0.72f)),
            )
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
