package dev.j3pf.rp.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Delivery
import dev.j3pf.rp.protocol.HostFileEntry
import dev.j3pf.rp.ui.components.horizontalEdgeFade
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSurfaces
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Platform-neutral attachment state shown by the shared composer. */
data class ComposerAttachment(
    val id: String,
    val name: String,
    val size: Long,
    val state: AttachmentUploadState,
    val progress: Float,
    val error: String?,
    val isImage: Boolean = false,
    val thumbnail: ImageBitmap? = null,
)

@Composable
fun AutoDeliveryBanner() {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("AUTO · tus mensajes se envían como tecleados", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Immutable
data class ChatComposerState(
    val agent: AgentSummary?,
    val working: Boolean,
    val text: String,
    val attachments: List<ComposerAttachment>,
    val canSend: Boolean,
    val sending: Boolean,
    val choice: DeliveryChoice,
    val workingDelivery: String,
    val isVoiceAvailable: Boolean,
    val isListening: Boolean,
    val voiceAmplitude: Float = 0f,
    val voiceListeningText: String,
    val voiceInputDescription: String,
    val showShortcuts: Boolean = false,
    val fileSuggestions: List<HostFileEntry> = emptyList(),
    val queuedMessages: List<String> = emptyList(),
)

internal enum class ComposerPlusActionId {
    DOCUMENT,
    GALLERY,
    CAMERA,
    QUICK_TERMINAL,
    QUICK_SHORTCUTS,
    PROMPT_SNIPPETS,
}

internal fun resolveComposerPlusItems(
    canQuickTerm: Boolean,
    hasQuickShortcuts: Boolean,
    hasPromptSnippets: Boolean = false,
): List<ComposerPlusActionId> =
    buildList {
        add(ComposerPlusActionId.DOCUMENT)
        add(ComposerPlusActionId.GALLERY)
        add(ComposerPlusActionId.CAMERA)
        if (canQuickTerm) add(ComposerPlusActionId.QUICK_TERMINAL)
        if (hasQuickShortcuts) add(ComposerPlusActionId.QUICK_SHORTCUTS)
        if (hasPromptSnippets) add(ComposerPlusActionId.PROMPT_SNIPPETS)
    }

@Immutable
data class ChatComposerActions(
    val onTextChange: (String) -> Unit,
    val onChoice: (DeliveryChoice) -> Unit,
    val onWorkingDelivery: (String) -> Unit,
    val onPickDocuments: () -> Unit,
    val onPickImages: () -> Unit,
    val onCameraCapture: () -> Unit,
    val onRemoveAttachment: (String) -> Unit,
    val onRetryAttachment: (String) -> Unit,
    val onSend: () -> Unit,
    val onVoiceToggle: () -> Unit,
    val onVoiceStop: () -> Unit,
    val onAbort: () -> Unit = {},
    val onDismissShortcuts: () -> Unit = {},
    val onToggleQuickShortcuts: (() -> Unit)? = null,
    val onPreviewAttachment: (String) -> Unit = {},
    val onSendTerminalCommand: ((String) -> Unit)? = null,
    val onSelectFileSuggestion: ((String) -> Unit)? = null,
    val onOpenPromptSnippets: (() -> Unit)? = null,
    val onEditQueuedMessage: ((Int) -> Unit)? = null,
    val onSendQueuedNow: ((Int) -> Unit)? = null,
    val onRemoveQueuedMessage: ((Int) -> Unit)? = null,
)

@Composable
fun ChatComposer(
    agent: AgentSummary?,
    working: Boolean,
    text: String,
    onTextChange: (String) -> Unit,
    attachments: List<ComposerAttachment>,
    canSend: Boolean,
    sending: Boolean,
    choice: DeliveryChoice,
    onChoice: (DeliveryChoice) -> Unit,
    workingDelivery: String,
    onWorkingDelivery: (String) -> Unit,
    onPickDocuments: () -> Unit,
    onPickImages: () -> Unit,
    onCameraCapture: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onRetryAttachment: (String) -> Unit,
    onSend: () -> Unit,
    isVoiceAvailable: Boolean,
    isListening: Boolean,
    onVoiceToggle: () -> Unit,
    onVoiceStop: () -> Unit,
    voiceListeningText: String,
    voiceInputDescription: String,
    onAbort: () -> Unit = {},
    showShortcuts: Boolean = false,
    onDismissShortcuts: () -> Unit = {},
    onSendTerminalCommand: ((String) -> Unit)? = null,
) {
    ChatComposer(
        state =
            ChatComposerState(
                agent = agent,
                working = working,
                text = text,
                attachments = attachments,
                canSend = canSend,
                sending = sending,
                choice = choice,
                workingDelivery = workingDelivery,
                isVoiceAvailable = isVoiceAvailable,
                isListening = isListening,
                voiceListeningText = voiceListeningText,
                voiceInputDescription = voiceInputDescription,
                showShortcuts = showShortcuts,
            ),
        actions =
            ChatComposerActions(
                onTextChange = onTextChange,
                onChoice = onChoice,
                onWorkingDelivery = onWorkingDelivery,
                onPickDocuments = onPickDocuments,
                onPickImages = onPickImages,
                onCameraCapture = onCameraCapture,
                onRemoveAttachment = onRemoveAttachment,
                onRetryAttachment = onRetryAttachment,
                onSend = onSend,
                onVoiceToggle = onVoiceToggle,
                onVoiceStop = onVoiceStop,
                onAbort = onAbort,
                onDismissShortcuts = onDismissShortcuts,
                onSendTerminalCommand = onSendTerminalCommand,
            ),
    )
}

@Composable
fun ChatComposer(
    state: ChatComposerState,
    actions: ChatComposerActions,
) {
    val agent = state.agent
    val working = state.working
    val text = state.text
    val attachments = state.attachments
    val canSend = state.canSend
    val sending = state.sending
    val choice = state.choice
    val workingDelivery = state.workingDelivery
    val isVoiceAvailable = state.isVoiceAvailable
    val isListening = state.isListening
    val voiceListeningText = state.voiceListeningText
    val voiceInputDescription = state.voiceInputDescription
    val showShortcuts = state.showShortcuts
    val onTextChange = actions.onTextChange
    val onChoice = actions.onChoice
    val onWorkingDelivery = actions.onWorkingDelivery
    val onPickDocuments = actions.onPickDocuments
    val onPickImages = actions.onPickImages
    val onCameraCapture = actions.onCameraCapture
    val onRemoveAttachment = actions.onRemoveAttachment
    val onRetryAttachment = actions.onRetryAttachment
    val onPreviewAttachment = actions.onPreviewAttachment
    val onSend = actions.onSend
    val onVoiceToggle = actions.onVoiceToggle
    val onVoiceStop = actions.onVoiceStop
    val onAbort = actions.onAbort
    val onDismissShortcuts = actions.onDismissShortcuts
    val onToggleQuickShortcuts = actions.onToggleQuickShortcuts
    val onSendTerminalCommand = actions.onSendTerminalCommand

    var attachMenu by remember { mutableStateOf(false) }
    var choiceMenu by remember { mutableStateOf(false) }
    var showQuickTermBar by remember(agent?.agentId) { mutableStateOf(false) }
    var isInputFocused by remember { mutableStateOf(false) }
    val canQuickTerm = onSendTerminalCommand != null && supportsQuickTerminalBar(agent)

    val hasDraft = text.isNotBlank() || attachments.isNotEmpty()
    val canSendNow = canSend && hasDraft
    val isExpanded =
        isInputFocused ||
            hasDraft ||
            isListening ||
            sending ||
            showShortcuts ||
            state.queuedMessages.isNotEmpty() ||
            (showQuickTermBar && canQuickTerm)
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current
    val smoothVoiceAmplitude by animateFloatAsState(
        targetValue = if (isListening) state.voiceAmplitude.coerceIn(0f, 1f) else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
        label = "voiceAmplitude",
    )

    Surface(
        shape = RoundedCornerShape(if (isExpanded) 22.dp else 26.dp),
        color = surfaces.activeCard,
        tonalElevation = 1.dp,
        border =
            BorderStroke(
                width = 1.dp,
                brush =
                    Brush.verticalGradient(
                        listOf(
                            when {
                                isListening -> MaterialTheme.colorScheme.error.copy(alpha = 0.42f + 0.38f * smoothVoiceAmplitude)
                                canSendNow -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                isInputFocused -> MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                                else -> surfaces.topHighlight
                            },
                            if (isListening) {
                                MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
                            } else {
                                surfaces.hairline
                            },
                        ),
                    ),
            ),
        modifier =
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .animateContentSize(animationSpec = tween(durationMillis = 180)),
    ) {
        Column(
            Modifier.padding(horizontal = 8.dp, vertical = if (isExpanded) 8.dp else 5.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (state.queuedMessages.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text =
                            if (state.queuedMessages.size == 1) {
                                "En cola · toca para editar"
                            } else {
                                "${state.queuedMessages.size} en cola · toca para editar"
                            },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    state.queuedMessages.forEachIndexed { idx, queuedText ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = surfaces.insetBlock,
                            border = BorderStroke(1.dp, surfaces.hairline),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = actions.onEditQueuedMessage != null) {
                                            actions.onEditQueuedMessage?.invoke(idx)
                                        }.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = queuedText.replace('\n', ' '),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (actions.onSendQueuedNow != null) {
                                    Surface(
                                        shape = RpShapes.pill,
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                                        modifier =
                                            Modifier.clickable {
                                                actions.onSendQueuedNow.invoke(idx)
                                            },
                                    ) {
                                        Text(
                                            text = "Enviar ahora",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                                if (actions.onRemoveQueuedMessage != null) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Quitar de la cola",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier =
                                            Modifier
                                                .size(16.dp)
                                                .clickable { actions.onRemoveQueuedMessage.invoke(idx) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (state.fileSuggestions.isNotEmpty() && actions.onSelectFileSuggestion != null) {
                val fileSuggestionsScroll = rememberScrollState()
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(fileSuggestionsScroll),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    state.fileSuggestions.take(12).forEach { entry ->
                        Surface(
                            shape = RpShapes.pill,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.clickable { actions.onSelectFileSuggestion.invoke(entry.path) },
                        ) {
                            Text(
                                text = "@${entry.path}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
            if (attachments.isNotEmpty()) {
                val attachmentsScroll = rememberScrollState()
                Row(
                    Modifier
                        .horizontalEdgeFade(attachmentsScroll, edgeColor = MaterialTheme.colorScheme.surface)
                        .horizontalScroll(attachmentsScroll),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    attachments.forEach { attachment ->
                        AttachmentChip(
                            name = attachment.name,
                            size = attachment.size,
                            state = attachment.state,
                            progress = attachment.progress,
                            error = attachment.error,
                            thumbnail = attachment.thumbnail,
                            onPreview = if (attachment.isImage) ({ onPreviewAttachment(attachment.id) }) else null,
                            onRemove = { onRemoveAttachment(attachment.id) },
                            onRetry = { onRetryAttachment(attachment.id) },
                        )
                    }
                }
            }
            val isSlashText = text.trimStart().startsWith("/")
            val catalog =
                remember(agent?.launcher, agent?.model?.id, agent?.model?.provider) {
                    SlashCommandCatalogs.resolve(agent)
                }
            val suggestions: List<Pair<String, String>> =
                remember(text, catalog) {
                    val trimmed = text.trimStart()
                    val lowerTrimmed = trimmed.lowercase()
                    if (!lowerTrimmed.startsWith("/")) {
                        emptyList()
                    } else {
                        val subEntry =
                            catalog.subSuggestions.entries.firstOrNull { (cmd, _) ->
                                lowerTrimmed == cmd || lowerTrimmed.startsWith("$cmd ")
                            }
                        if (subEntry != null) {
                            val (cmd, levels) = subEntry
                            val arg = trimmed.substring(cmd.length).trimStart()
                            val matchingLevels =
                                if (arg.isEmpty()) {
                                    levels
                                } else {
                                    levels.filter { it.startsWith(arg.lowercase()) && it != arg.lowercase() }
                                }
                            matchingLevels.map { level -> level to "$cmd $level" }
                        } else if (!lowerTrimmed.contains(" ")) {
                            catalog.commands
                                .filter { it.startsWith(lowerTrimmed) && it != lowerTrimmed }
                                .map { cmd ->
                                    val desc = catalog.descriptions[cmd]
                                    val label = if (desc != null) "$cmd · $desc" else cmd
                                    val replacement = if (cmd == "/term") cmd else "$cmd "
                                    label to replacement
                                }
                        } else {
                            emptyList()
                        }
                    }
                }

            if (suggestions.isNotEmpty()) {
                val suggestionsScroll = rememberScrollState()
                Row(
                    Modifier
                        .horizontalEdgeFade(suggestionsScroll, edgeColor = MaterialTheme.colorScheme.surface)
                        .horizontalScroll(suggestionsScroll),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    suggestions.forEach { (label, replacement) ->
                        SuggestionChip(
                            onClick = { onTextChange(replacement) },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            shape = RoundedCornerShape(999.dp),
                        )
                    }
                }
            }
            val normalizedLauncher =
                agent
                    ?.launcher
                    ?.lowercase()
                    ?.trim()
                    .orEmpty()
            val isExternalAgent =
                normalizedLauncher in setOf("agy", "antigravity", "claude", "claude-code", "codex", "opencode", "gemini", "copilot")
            val isHerdrAgent = agent?.herdr != null || (agent != null && isExternalAgent)
            val showQuickShortcuts = showShortcuts && !isSlashText && attachments.isEmpty()
            if ((!isHerdrAgent && (isExpanded || working)) || isSlashText || showQuickShortcuts) {
                val composerScrollState = rememberScrollState()
                Row(
                    Modifier
                        .horizontalEdgeFade(composerScrollState, edgeColor = MaterialTheme.colorScheme.surface)
                        .horizontalScroll(composerScrollState),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!isHerdrAgent) {
                        Column {
                            AssistChip(
                                onClick = { choiceMenu = true },
                                shape = RoundedCornerShape(999.dp),
                                colors =
                                    if (isSlashText) {
                                        AssistChipDefaults.assistChipColors(
                                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                            labelColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                        )
                                    } else {
                                        AssistChipDefaults.assistChipColors(
                                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                                        )
                                    },
                                label = {
                                    Text(
                                        text = if (isSlashText) "⚡ Comando ${catalog.launcherLabel} (/)" else "Entrega: ${choice.label}",
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                },
                            )
                            DropdownMenu(choiceMenu, { choiceMenu = false }) {
                                DeliveryChoice.entries.forEach { deliveryChoice ->
                                    val enabled = deliveryChoice != DeliveryChoice.COMMAND || text.trimStart().startsWith("/")
                                    DropdownMenuItem(
                                        text = { Text(deliveryChoice.label) },
                                        enabled = enabled,
                                        onClick = {
                                            choiceMenu = false
                                            onChoice(deliveryChoice)
                                        },
                                    )
                                }
                            }
                        }
                        if (working) {
                            FilterChip(
                                selected = workingDelivery == Delivery.FOLLOW_UP,
                                onClick = { onWorkingDelivery(Delivery.FOLLOW_UP) },
                                shape = RoundedCornerShape(999.dp),
                                label = { Text("Encolar (follow‑up)", style = MaterialTheme.typography.labelSmall) },
                            )
                            FilterChip(
                                selected = workingDelivery == Delivery.STEER,
                                onClick = { onWorkingDelivery(Delivery.STEER) },
                                shape = RoundedCornerShape(999.dp),
                                label = { Text("Interrumpir y dirigir (steer)", style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    } else if (isSlashText) {
                        AssistChip(
                            onClick = {},
                            shape = RoundedCornerShape(999.dp),
                            colors =
                                AssistChipDefaults.assistChipColors(
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    labelColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                ),
                            label = {
                                Text(
                                    text = "⚡ Comando ${catalog.launcherLabel} (/)",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                        )
                    }
                    if (showQuickShortcuts) {
                        catalog.quickShortcuts.forEach { cmd ->
                            val desc = catalog.descriptions[cmd]
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable {
                                            onDismissShortcuts()
                                            val replacement = if (cmd == "/term") cmd else "$cmd "
                                            onTextChange(replacement)
                                        },
                            ) {
                                Text(
                                    text = if (desc != null) "$cmd · $desc" else cmd,
                                    style =
                                        MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = monoFont,
                                            fontSize = 11.sp,
                                        ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                )
                            }
                        }
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier.clip(CircleShape).clickable { onDismissShortcuts() },
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "Ocultar comandos rápidos",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(5.dp).size(14.dp),
                            )
                        }
                    }
                }
            }
            val haptic = LocalHapticFeedback.current
            AnimatedVisibility(
                visible = showQuickTermBar && canQuickTerm,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                val quickTermScroll = rememberScrollState()
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .horizontalEdgeFade(quickTermScroll, edgeColor = MaterialTheme.colorScheme.surface)
                            .horizontalScroll(quickTermScroll),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TERMINAL_QUICK_ACTIONS.forEach { action ->
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color =
                                if (action.isDestructive) {
                                    MaterialTheme.colorScheme.errorContainer
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer
                                },
                            border =
                                BorderStroke(
                                    1.dp,
                                    if (action.isDestructive) {
                                        MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                                    },
                                ),
                            modifier =
                                Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        haptic.performHapticFeedback(
                                            if (action.isDestructive) {
                                                HapticFeedbackType.LongPress
                                            } else {
                                                HapticFeedbackType.TextHandleMove
                                            },
                                        )
                                        onSendTerminalCommand?.invoke(action.command)
                                    },
                        ) {
                            Text(
                                text = action.label,
                                style =
                                    MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = monoFont,
                                        fontSize = 11.sp,
                                    ),
                                color =
                                    if (action.isDestructive) {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    },
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.clip(CircleShape).clickable { showQuickTermBar = false },
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Ocultar teclas rápidas de terminal",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(5.dp).size(14.dp),
                        )
                    }
                }
            }
            val hasQuickShortcutsAction = onToggleQuickShortcuts != null && catalog.quickShortcuts.isNotEmpty()
            val plusItems =
                resolveComposerPlusItems(
                    canQuickTerm = canQuickTerm,
                    hasQuickShortcuts = hasQuickShortcutsAction,
                    hasPromptSnippets = actions.onOpenPromptSnippets != null,
                )
            val hasActiveComposerTool = (showQuickTermBar && canQuickTerm) || showShortcuts
            val isAbortMode = working && !hasDraft && !sending && !isListening
            val isVoiceMode = !working && !hasDraft && !sending && isVoiceAvailable
            val showInlineVoiceAction =
                (isAbortMode && isVoiceAvailable) || (isExpanded && hasDraft && isVoiceAvailable && !isListening && !sending)

            val plusMenuButton: @Composable () -> Unit = {
                Box {
                    Surface(
                        shape = CircleShape,
                        color =
                            if (hasActiveComposerTool) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f)
                            } else {
                                Color.Transparent
                            },
                        border =
                            if (hasActiveComposerTool) {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
                            } else {
                                null
                            },
                    ) {
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                attachMenu = true
                            },
                            modifier = Modifier.size(38.dp),
                        ) {
                            Icon(
                                Icons.Filled.Add,
                                contentDescription = "Adjuntar y acciones rápidas",
                                tint =
                                    if (hasActiveComposerTool) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                modifier = Modifier.size(21.dp),
                            )
                        }
                    }
                    DropdownMenu(attachMenu, { attachMenu = false }) {
                        plusItems.forEachIndexed { idx, item ->
                            if (idx == 3) {
                                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                            }
                            when (item) {
                                ComposerPlusActionId.DOCUMENT ->
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                Icons.Filled.AttachFile,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        text = { Text("Archivo") },
                                        onClick = {
                                            attachMenu = false
                                            onPickDocuments()
                                        },
                                    )
                                ComposerPlusActionId.GALLERY ->
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                Icons.Filled.Image,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        text = { Text("Foto de la galería") },
                                        onClick = {
                                            attachMenu = false
                                            onPickImages()
                                        },
                                    )
                                ComposerPlusActionId.CAMERA ->
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                Icons.Filled.PhotoCamera,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        text = { Text("Cámara") },
                                        onClick = {
                                            attachMenu = false
                                            onCameraCapture()
                                        },
                                    )
                                ComposerPlusActionId.QUICK_TERMINAL ->
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                Icons.Filled.Terminal,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        text = {
                                            Text(
                                                if (showQuickTermBar) {
                                                    "Ocultar teclas de terminal"
                                                } else {
                                                    "Teclas de terminal (>_)"
                                                },
                                            )
                                        },
                                        onClick = {
                                            attachMenu = false
                                            showQuickTermBar = !showQuickTermBar
                                        },
                                    )
                                ComposerPlusActionId.QUICK_SHORTCUTS ->
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                Icons.Filled.Bolt,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        text = {
                                            Text(
                                                if (showShortcuts) {
                                                    "Ocultar comandos (/)"
                                                } else {
                                                    "Comandos rápidos (/)"
                                                },
                                            )
                                        },
                                        onClick = {
                                            attachMenu = false
                                            onToggleQuickShortcuts?.invoke()
                                        },
                                    )
                                ComposerPlusActionId.PROMPT_SNIPPETS ->
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(Icons.Filled.BookmarkBorder, contentDescription = null, modifier = Modifier.size(18.dp))
                                        },
                                        text = { Text("Plantillas de prompt") },
                                        onClick = {
                                            attachMenu = false
                                            actions.onOpenPromptSnippets?.invoke()
                                        },
                                    )
                            }
                        }
                    }
                }
            }

            val trailingActions: @Composable () -> Unit = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (showInlineVoiceAction) {
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onVoiceToggle()
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                Icons.Filled.Mic,
                                contentDescription = voiceInputDescription,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                    Box(contentAlignment = Alignment.Center) {
                        if (isListening) {
                            VoiceStopPulseHalo(amplitude = smoothVoiceAmplitude)
                        }
                        Surface(
                            shape = CircleShape,
                            color =
                                when {
                                    isListening || isAbortMode -> MaterialTheme.colorScheme.errorContainer
                                    canSendNow -> MaterialTheme.colorScheme.primary
                                    else -> Color.Transparent
                                },
                            contentColor =
                                when {
                                    isListening || isAbortMode -> MaterialTheme.colorScheme.onErrorContainer
                                    canSendNow -> MaterialTheme.colorScheme.onPrimary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            border =
                                when {
                                    isListening -> BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f))
                                    canSendNow -> BorderStroke(1.dp, Color.White.copy(alpha = 0.25f))
                                    else -> null
                                },
                        ) {
                            when {
                                isListening -> {
                                    IconButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onVoiceStop()
                                        },
                                        modifier = Modifier.size(38.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.MicOff,
                                            contentDescription = voiceInputDescription,
                                            modifier = Modifier.size(19.dp),
                                        )
                                    }
                                }
                                hasDraft || sending -> {
                                    IconButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onSend()
                                        },
                                        enabled = canSendNow && !sending,
                                        modifier = Modifier.size(38.dp),
                                    ) {
                                        if (sending) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(17.dp),
                                                strokeWidth = 2.dp,
                                                color = MaterialTheme.colorScheme.onPrimary,
                                            )
                                        } else {
                                            Icon(Icons.AutoMirrored.Filled.Send, "Enviar", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                                isAbortMode -> {
                                    IconButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            onAbort()
                                        },
                                        modifier = Modifier.size(38.dp),
                                    ) {
                                        Icon(Icons.Filled.Stop, contentDescription = "Interrumpir", modifier = Modifier.size(18.dp))
                                    }
                                }
                                isVoiceMode -> {
                                    IconButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onVoiceToggle()
                                        },
                                        modifier = Modifier.size(38.dp),
                                    ) {
                                        Icon(Icons.Filled.Mic, contentDescription = voiceInputDescription, modifier = Modifier.size(19.dp))
                                    }
                                }
                                else -> {
                                    IconButton(
                                        onClick = {},
                                        enabled = false,
                                        modifier = Modifier.size(38.dp),
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.Send, "Enviar", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Keep BasicTextField in one fixed Layout slot across 1-row and 2-row states so
            // Android never detaches its FocusTargetNode or hides the soft keyboard on focus.
            AdaptiveComposerLayout(
                expanded = isExpanded,
                modifier = Modifier.fillMaxWidth(),
                plus = plusMenuButton,
                field = {
                    val textColor = MaterialTheme.colorScheme.onSurface
                    val placeholderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                    val primaryColor = MaterialTheme.colorScheme.primary
                    val textStyle = MaterialTheme.typography.bodyLarge.copy(color = textColor)
                    BasicTextField(
                        value = text,
                        onValueChange = onTextChange,
                        modifier = Modifier.fillMaxWidth().onFocusChanged { isInputFocused = it.isFocused },
                        textStyle = textStyle,
                        cursorBrush = SolidColor(primaryColor),
                        maxLines = 6,
                        decorationBox = { innerTextField ->
                            Box(
                                contentAlignment = Alignment.CenterStart,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                if (text.isEmpty()) {
                                    Text(
                                        text =
                                            if (isListening) {
                                                voiceListeningText
                                            } else {
                                                "Escribe a tu agente…"
                                            },
                                        style = textStyle,
                                        color = placeholderColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                innerTextField()
                            }
                        },
                    )
                },
                toolbar = {
                    if (isListening) {
                        VoiceRecordingStrip(
                            amplitude = smoothVoiceAmplitude,
                            label = voiceListeningText.trimEnd('…', '.').ifBlank { "Escuchando" },
                        )
                    } else {
                        val toolbarScroll = rememberScrollState()
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalEdgeFade(toolbarScroll, edgeColor = surfaces.activeCard, length = 12.dp)
                                    .horizontalScroll(toolbarScroll),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (actions.onOpenPromptSnippets != null) {
                                ComposerToolbarChip(
                                    icon = Icons.Filled.BookmarkBorder,
                                    label = "Plantillas",
                                    active = false,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        actions.onOpenPromptSnippets.invoke()
                                    },
                                )
                            }
                            if (hasQuickShortcutsAction) {
                                ComposerToolbarChip(
                                    icon = Icons.Filled.Bolt,
                                    label = "/",
                                    active = showShortcuts,
                                    monospace = true,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onToggleQuickShortcuts.invoke()
                                    },
                                )
                            }
                            if (canQuickTerm) {
                                ComposerToolbarChip(
                                    icon = Icons.Filled.Terminal,
                                    label = ">_",
                                    active = showQuickTermBar,
                                    monospace = true,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        showQuickTermBar = !showQuickTermBar
                                    },
                                )
                            }
                        }
                    }
                },
                trailing = trailingActions,
            )
        }
    }
}

private const val VOICE_WAVE_BAR_COUNT = 7

internal fun computeVoiceWaveBarFraction(
    barIndex: Int,
    barCount: Int,
    amplitude: Float,
    phase: Float,
): Float {
    val safeCount = barCount.coerceAtLeast(1)
    val clampedAmp = if (amplitude.isFinite()) amplitude.coerceIn(0f, 1f) else 0f
    val center = (safeCount - 1) / 2f
    val normalizedDist = if (center > 0f) abs(barIndex - center) / center else 0f
    val envelope = 1f - normalizedDist * 0.42f
    val wave = (sin(phase + barIndex * 0.92f) + 1f) * 0.5f
    val idleBreath = 0.18f + wave * 0.16f * envelope
    val reactiveLift = clampedAmp * (0.48f + wave * 0.34f) * envelope
    return (idleBreath + reactiveLift).coerceIn(0.18f, 1f)
}

@Composable
private fun VoiceRecordingStrip(
    amplitude: Float,
    label: String,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current
    val errorColor = MaterialTheme.colorScheme.error
    val amplitudeState = rememberUpdatedState(amplitude)
    val transition = rememberInfiniteTransition(label = "voiceWaveform")
    val phaseState =
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec =
                infiniteRepeatable(
                    animation = tween(durationMillis = 1050, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
            label = "voiceWavePhase",
        )
    val dotPulseState =
        transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec =
                infiniteRepeatable(
                    animation = tween(durationMillis = 650, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
            label = "voiceDotPulse",
        )

    Surface(
        shape = RpShapes.pill,
        color = surfaces.insetBlock,
        border = BorderStroke(1.dp, errorColor.copy(alpha = 0.28f + 0.22f * amplitude)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(7.dp)
                        .graphicsLayer { alpha = dotPulseState.value }
                        .clip(CircleShape)
                        .background(errorColor),
            )
            val totalWidthDp = (VOICE_WAVE_BAR_COUNT * 2.5f + (VOICE_WAVE_BAR_COUNT - 1) * 2.5f).dp
            Canvas(modifier = Modifier.width(totalWidthDp).height(18.dp)) {
                val amp = amplitudeState.value
                val phase = phaseState.value
                val barWidthPx = 2.5.dp.toPx()
                val spacingPx = 2.5.dp.toPx()
                val corner = CornerRadius(barWidthPx / 2f, barWidthPx / 2f)
                val centerIndex = VOICE_WAVE_BAR_COUNT / 2
                for (barIndex in 0 until VOICE_WAVE_BAR_COUNT) {
                    val fraction = computeVoiceWaveBarFraction(barIndex, VOICE_WAVE_BAR_COUNT, amp, phase)
                    val isCenter = abs(barIndex - centerIndex) <= 1
                    val barHeightPx = size.height * fraction
                    val left = barIndex * (barWidthPx + spacingPx)
                    val top = (size.height - barHeightPx) * 0.5f
                    drawRoundRect(
                        color = errorColor.copy(alpha = if (isCenter) 0.92f else 0.62f + 0.28f * amp),
                        topLeft = Offset(left, top),
                        size = Size(barWidthPx, barHeightPx),
                        cornerRadius = corner,
                    )
                }
            }
            Text(
                text = label,
                style =
                    MaterialTheme.typography.labelSmall.copy(
                        fontFamily = monoFont,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                color = errorColor.copy(alpha = 0.92f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun VoiceStopPulseHalo(amplitude: Float) {
    val errorColor = MaterialTheme.colorScheme.error
    val transition = rememberInfiniteTransition(label = "voiceStopHalo")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec =
            infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
        label = "voiceHaloPulse",
    )
    val scale = 1.04f + 0.14f * pulse + 0.14f * amplitude
    val haloAlpha = (0.16f + 0.18f * amplitude) * (1f - 0.35f * pulse)
    Box(
        modifier =
            Modifier
                .size(38.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    alpha = haloAlpha
                }.clip(CircleShape)
                .background(errorColor),
    )
}

internal data class AdaptiveComposerGeometry(
    val fieldWidth: Int,
    val fieldX: Int,
    val toolbarWidth: Int,
)

internal fun computeAdaptiveComposerGeometry(
    expanded: Boolean,
    maxWidth: Int,
    plusWidth: Int,
    trailingWidth: Int,
    horizontalGap: Int,
    expandedFieldHPad: Int,
    collapsedFieldHPad: Int,
): AdaptiveComposerGeometry {
    if (expanded) {
        val fieldWidth = (maxWidth - expandedFieldHPad * 2).coerceAtLeast(0)
        val toolbarWidth = (maxWidth - plusWidth - trailingWidth - horizontalGap * 2).coerceAtLeast(0)
        return AdaptiveComposerGeometry(
            fieldWidth = fieldWidth,
            fieldX = expandedFieldHPad,
            toolbarWidth = toolbarWidth,
        )
    }
    val fieldWidth =
        (maxWidth - plusWidth - trailingWidth - horizontalGap * 2 - collapsedFieldHPad * 2).coerceAtLeast(0)
    return AdaptiveComposerGeometry(
        fieldWidth = fieldWidth,
        fieldX = plusWidth + horizontalGap + collapsedFieldHPad,
        toolbarWidth = 0,
    )
}

@Composable
private fun AdaptiveComposerLayout(
    expanded: Boolean,
    plus: @Composable () -> Unit,
    field: @Composable () -> Unit,
    toolbar: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(
        content = {
            Box { plus() }
            Box(contentAlignment = Alignment.CenterStart) { field() }
            Box { toolbar() }
            Box { trailing() }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val horizontalGap = 6.dp.roundToPx()
        val rowGap = 6.dp.roundToPx()
        val collapsedMinHeight = 40.dp.roundToPx()
        val expandedFieldMinHeight = 28.dp.roundToPx()
        val collapsedFieldMinHeight = 32.dp.roundToPx()
        val expandedFieldHPad = 8.dp.roundToPx()
        val expandedFieldVPad = 4.dp.roundToPx()
        val collapsedFieldHPad = 2.dp.roundToPx()
        val collapsedFieldVPad = 4.dp.roundToPx()

        val plusPlaceable = measurables[0].measure(loose)
        val trailingPlaceable = measurables[3].measure(loose)
        val layoutWidth =
            if (constraints.hasBoundedWidth) {
                constraints.maxWidth
            } else {
                plusPlaceable.width + trailingPlaceable.width + horizontalGap * 2 + 200.dp.roundToPx()
            }

        val geometry =
            computeAdaptiveComposerGeometry(
                expanded = expanded,
                maxWidth = layoutWidth,
                plusWidth = plusPlaceable.width,
                trailingWidth = trailingPlaceable.width,
                horizontalGap = horizontalGap,
                expandedFieldHPad = expandedFieldHPad,
                collapsedFieldHPad = collapsedFieldHPad,
            )

        if (expanded) {
            val fieldPlaceable =
                measurables[1].measure(
                    Constraints(
                        minWidth = geometry.fieldWidth,
                        maxWidth = geometry.fieldWidth,
                        minHeight = expandedFieldMinHeight.coerceAtMost(loose.maxHeight),
                        maxHeight = loose.maxHeight,
                    ),
                )
            val toolbarPlaceable =
                measurables[2].measure(
                    Constraints(
                        minWidth = geometry.toolbarWidth,
                        maxWidth = geometry.toolbarWidth,
                        minHeight = 0,
                        maxHeight = loose.maxHeight,
                    ),
                )
            val row0Height = fieldPlaceable.height + expandedFieldVPad * 2
            val row1Height = maxOf(plusPlaceable.height, toolbarPlaceable.height, trailingPlaceable.height)
            val totalHeight = (row0Height + rowGap + row1Height).coerceAtLeast(constraints.minHeight)
            val row1Y = row0Height + rowGap

            layout(layoutWidth, totalHeight) {
                fieldPlaceable.placeRelative(geometry.fieldX, expandedFieldVPad)
                plusPlaceable.placeRelative(0, row1Y + (row1Height - plusPlaceable.height) / 2)
                toolbarPlaceable.placeRelative(
                    plusPlaceable.width + horizontalGap,
                    row1Y + (row1Height - toolbarPlaceable.height) / 2,
                )
                trailingPlaceable.placeRelative(
                    layoutWidth - trailingPlaceable.width,
                    row1Y + (row1Height - trailingPlaceable.height) / 2,
                )
            }
        } else {
            val fieldPlaceable =
                measurables[1].measure(
                    Constraints(
                        minWidth = geometry.fieldWidth,
                        maxWidth = geometry.fieldWidth,
                        minHeight = collapsedFieldMinHeight.coerceAtMost(loose.maxHeight),
                        maxHeight = loose.maxHeight,
                    ),
                )
            val totalHeight =
                maxOf(
                    collapsedMinHeight,
                    plusPlaceable.height,
                    fieldPlaceable.height + collapsedFieldVPad * 2,
                    trailingPlaceable.height,
                ).coerceAtLeast(constraints.minHeight)

            layout(layoutWidth, totalHeight) {
                plusPlaceable.placeRelative(0, (totalHeight - plusPlaceable.height) / 2)
                fieldPlaceable.placeRelative(geometry.fieldX, (totalHeight - fieldPlaceable.height) / 2)
                trailingPlaceable.placeRelative(
                    layoutWidth - trailingPlaceable.width,
                    (totalHeight - trailingPlaceable.height) / 2,
                )
            }
        }
    }
}

@Composable
private fun ComposerToolbarChip(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    monospace: Boolean = false,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current
    Surface(
        onClick = onClick,
        shape = RpShapes.pill,
        color =
            if (active) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.8f)
            } else {
                surfaces.insetBlock
            },
        border =
            BorderStroke(
                1.dp,
                if (active) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                } else {
                    surfaces.hairline
                },
            ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint =
                    if (active) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = if (monospace) monoFont else null,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                color =
                    if (active) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                maxLines = 1,
            )
        }
    }
}
