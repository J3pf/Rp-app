package dev.j3pf.rp.ui.agents

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.Danger
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptCategory
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.PromptOption
import dev.j3pf.rp.ui.components.ColorDot
import dev.j3pf.rp.ui.components.SurfaceCard
import dev.j3pf.rp.ui.components.TagChip
import dev.j3pf.rp.ui.components.rememberFreshInteractionGuard
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import dev.j3pf.rp.ui.util.agentTitle
import dev.j3pf.rp.ui.util.parseColor

internal enum class TriagePromptActionKind {
    OPEN_ONLY,
    PERMISSION,
    CONFIRM,
    SELECT_OPTIONS,
}

internal fun resolveTriagePromptActionKind(prompt: Prompt): TriagePromptActionKind {
    if (prompt.redacted) return TriagePromptActionKind.OPEN_ONLY
    val isReviewConsent =
        prompt.kind == PromptKind.SELECT &&
            prompt.category == PromptCategory.PERMISSION &&
            prompt.danger == Danger.HIGH &&
            prompt.tool == null &&
            !prompt.allowFreeText &&
            prompt.source?.tool != "agy-gate" &&
            prompt.source?.tool != "claude-gate"
    if (isReviewConsent) return TriagePromptActionKind.OPEN_ONLY
    if (prompt.kind == PromptKind.QUESTIONNAIRE || prompt.kind == PromptKind.INPUT) {
        return TriagePromptActionKind.OPEN_ONLY
    }
    if (prompt.category == PromptCategory.PERMISSION) {
        val isEditableCommand = prompt.allowFreeText && prompt.tool?.name in setOf("bash", "run_command")
        return if (isEditableCommand) TriagePromptActionKind.OPEN_ONLY else TriagePromptActionKind.PERMISSION
    }
    if (prompt.kind == PromptKind.CONFIRM && prompt.options.isEmpty()) {
        return TriagePromptActionKind.CONFIRM
    }
    if (prompt.options.isNotEmpty()) {
        return TriagePromptActionKind.SELECT_OPTIONS
    }
    return TriagePromptActionKind.OPEN_ONLY
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeTriageBanner(
    openPrompts: List<Prompt>,
    failedAgents: List<FailedAgentTriageItem>,
    agentsById: Map<String, AgentSummary>,
    busyPromptId: String?,
    onQuickAnswerPrompt: ((Prompt, Answer) -> Unit)?,
    onOpenPrompt: ((String) -> Unit)?,
    onDeferPrompt: ((String) -> Unit)?,
    onOpenChat: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (openPrompts.isEmpty() && failedAgents.isEmpty()) return

    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current

    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val headPrompt = openPrompts.firstOrNull()
        if (headPrompt != null) {
            val agent = agentsById[headPrompt.agentId]
            val targetKey = listOf("triage", headPrompt.promptId, headPrompt.kind, headPrompt.options.size)
            val guard = rememberFreshInteractionGuard(targetKey)
            val isHighDanger = headPrompt.danger == Danger.HIGH
            val accentColor = if (isHighDanger) semantic.danger else semantic.warning
            val busy = busyPromptId == headPrompt.promptId
            val actionKind = remember(headPrompt) { resolveTriagePromptActionKind(headPrompt) }

            SurfaceCard(
                onClick = { onOpenPrompt?.invoke(headPrompt.promptId) ?: onOpenChat(headPrompt.agentId) },
                modifier = Modifier.fillMaxWidth(),
                shape = RpShapes.card,
                color = surfaces.activeCard,
                tonalElevation = 1.dp,
                border =
                    BorderStroke(
                        width = 1.dp,
                        brush = Brush.verticalGradient(listOf(accentColor.copy(alpha = 0.65f), surfaces.hairline)),
                    ),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(accentColor),
                        )
                        Text(
                            text = "Te necesitan",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = accentColor,
                        )
                        if (openPrompts.size > 1) {
                            Surface(
                                shape = RpShapes.pill,
                                color = accentColor.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
                            ) {
                                Text(
                                    text = "1 de ${openPrompts.size}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                    fontWeight = FontWeight.Bold,
                                    color = accentColor,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
                                )
                            }
                        }
                        if (isHighDanger) {
                            TagChip("Peligro alto", semantic.danger)
                        } else if (headPrompt.category == PromptCategory.PERMISSION) {
                            TagChip("Permiso", semantic.warning)
                        }
                        Box(modifier = Modifier.weight(1f))
                        if (onDeferPrompt != null) {
                            TextButton(
                                onClick = {
                                    guard.tryAccept(targetKey) { onDeferPrompt(headPrompt.promptId) }
                                },
                                enabled = !busy,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Text(
                                    text = "Más tarde",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        agent?.let {
                            ColorDot(parseColor(it.machineColor), size = 7)
                        }
                        val sourceLabel =
                            agent?.let {
                                "${it.machineName} · ${agentTitle(it.sessionName, it.cwd, it.agentId)}"
                            } ?: headPrompt.agentId
                        Text(
                            text = sourceLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    val titleText =
                        if (headPrompt.redacted) {
                            "Contenido protegido · revisar en tu equipo"
                        } else {
                            headPrompt.title.trim().ifEmpty { "Solicitud pendiente" }
                        }
                    Text(
                        text = titleText,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    val detailText =
                        if (headPrompt.redacted) {
                            null
                        } else {
                            headPrompt.context?.recommendationText
                                ?: headPrompt.context?.riskText
                                ?: headPrompt.context?.happeningText
                                ?: headPrompt.tool?.name?.let { "$it: ${headPrompt.message.orEmpty()}".trimEnd(':', ' ') }
                                ?: headPrompt.message?.trim()?.takeIf { it.isNotEmpty() }
                        }
                    if (!detailText.isNullOrBlank()) {
                        Text(
                            text = detailText,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = if (headPrompt.tool != null && headPrompt.context?.hasClearContent() != true) monoFont else null,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        when {
                            onQuickAnswerPrompt == null || actionKind == TriagePromptActionKind.OPEN_ONLY -> {
                                Button(
                                    onClick = { onOpenPrompt?.invoke(headPrompt.promptId) ?: onOpenChat(headPrompt.agentId) },
                                    enabled = !busy,
                                    shape = RpShapes.pill,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                    modifier = Modifier.height(34.dp),
                                ) {
                                    Text("Abrir", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                }
                            }

                            actionKind == TriagePromptActionKind.PERMISSION -> {
                                val opts = headPrompt.options
                                val allow = opts.firstOrNull { isTriageAllow(it) } ?: opts.firstOrNull()
                                val deny = opts.lastOrNull { isTriageDeny(it) } ?: opts.takeIf { it.size > 1 }?.last()
                                val allowAnswer = if (allow == null) Answer.confirm(true) else Answer.option(allow.id)
                                val denyAnswer = if (deny == null) Answer.confirm(false) else Answer.option(deny.id)

                                Button(
                                    onClick = { guard.tryAccept(targetKey) { onQuickAnswerPrompt(headPrompt, allowAnswer) } },
                                    enabled = !busy,
                                    shape = RpShapes.pill,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                    modifier = Modifier.height(34.dp),
                                ) {
                                    Text(
                                        text = allow?.label ?: "Permitir",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                OutlinedButton(
                                    onClick = { guard.tryAccept(targetKey) { onQuickAnswerPrompt(headPrompt, denyAnswer) } },
                                    enabled = !busy,
                                    shape = RpShapes.pill,
                                    border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.5f)),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = semantic.danger),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                    modifier = Modifier.height(34.dp),
                                ) {
                                    Text(deny?.label ?: "Denegar", style = MaterialTheme.typography.labelMedium)
                                }
                                if (onOpenPrompt != null) {
                                    TextButton(
                                        onClick = { onOpenPrompt(headPrompt.promptId) },
                                        enabled = !busy,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                        modifier = Modifier.height(34.dp),
                                    ) {
                                        Text("Abrir", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }

                            actionKind == TriagePromptActionKind.CONFIRM -> {
                                Button(
                                    onClick = { guard.tryAccept(targetKey) { onQuickAnswerPrompt(headPrompt, Answer.confirm(true)) } },
                                    enabled = !busy,
                                    shape = RpShapes.pill,
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                                    modifier = Modifier.height(34.dp),
                                ) {
                                    Text("Sí", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                }
                                OutlinedButton(
                                    onClick = { guard.tryAccept(targetKey) { onQuickAnswerPrompt(headPrompt, Answer.confirm(false)) } },
                                    enabled = !busy,
                                    shape = RpShapes.pill,
                                    border = BorderStroke(1.dp, surfaces.hairline),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                                    modifier = Modifier.height(34.dp),
                                ) {
                                    Text("No", style = MaterialTheme.typography.labelMedium)
                                }
                            }

                            actionKind == TriagePromptActionKind.SELECT_OPTIONS -> {
                                val inlineOptions = headPrompt.options.take(3)
                                inlineOptions.forEachIndexed { idx, opt ->
                                    if (idx == 0) {
                                        Button(
                                            onClick = {
                                                guard.tryAccept(targetKey) { onQuickAnswerPrompt(headPrompt, Answer.option(opt.id)) }
                                            },
                                            enabled = !busy,
                                            shape = RpShapes.pill,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                            modifier = Modifier.height(34.dp),
                                        ) {
                                            Text(
                                                text = opt.label,
                                                style = MaterialTheme.typography.labelMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    } else {
                                        OutlinedButton(
                                            onClick = {
                                                guard.tryAccept(targetKey) { onQuickAnswerPrompt(headPrompt, Answer.option(opt.id)) }
                                            },
                                            enabled = !busy,
                                            shape = RpShapes.pill,
                                            border = BorderStroke(1.dp, surfaces.hairline),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                            modifier = Modifier.height(34.dp),
                                        ) {
                                            Text(
                                                text = opt.label,
                                                style = MaterialTheme.typography.labelMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                                if ((headPrompt.options.size > 3 || headPrompt.allowFreeText) && onOpenPrompt != null) {
                                    TextButton(
                                        onClick = { onOpenPrompt(headPrompt.promptId) },
                                        enabled = !busy,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                        modifier = Modifier.height(34.dp),
                                    ) {
                                        Text("Abrir", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (failedAgents.isNotEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RpShapes.card,
                color = semantic.danger.copy(alpha = 0.09f),
                border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.35f)),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(semantic.danger),
                        )
                        Text(
                            text = if (failedAgents.size == 1) "Con error" else "Con error (${failedAgents.size})",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = semantic.danger,
                        )
                    }
                    failedAgents.take(3).forEach { item ->
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RpShapes.extraSmall)
                                    .clickable { onOpenChat(item.agent.agentId) }
                                    .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = agentTitle(item.agent.sessionName, item.agent.cwd, item.agent.agentId),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = item.errorText,
                                style = MaterialTheme.typography.bodySmall,
                                color = semantic.danger,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun isTriageAlways(o: PromptOption): Boolean = o.label.lowercase().let { "siempre" in it || "always" in it }

private fun isTriageDeny(o: PromptOption): Boolean =
    o.label.lowercase().let {
        it.startsWith("deneg") ||
            it.startsWith("deny") ||
            it.startsWith("rechaz") ||
            it == "no"
    }

private fun isTriageAllow(o: PromptOption): Boolean =
    o.label.lowercase().let {
        (
            it.startsWith("permit") ||
                it.startsWith("allow") ||
                it.startsWith("acept") ||
                it == "sí" ||
                it == "si"
        ) &&
            !isTriageAlways(o)
    }
