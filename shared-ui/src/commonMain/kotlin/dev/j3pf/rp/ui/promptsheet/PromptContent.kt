package dev.j3pf.rp.ui.promptsheet

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.chat.prettyArgs
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.Danger
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptCategory
import dev.j3pf.rp.protocol.PromptContext
import dev.j3pf.rp.protocol.PromptKind
import dev.j3pf.rp.protocol.PromptOption
import dev.j3pf.rp.protocol.QuestionAnswer
import dev.j3pf.rp.protocol.QuestionDef
import dev.j3pf.rp.protocol.TextOrSealed
import dev.j3pf.rp.ui.components.RpMarkdown
import dev.j3pf.rp.ui.components.TagChip
import dev.j3pf.rp.ui.components.rememberFreshInteractionGuard
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces

/**
 * Contenido de un prompt; lo usan la hoja de respuesta (BottomSheet) y las tarjetas en línea del chat.
 *
 *  - permission: herramienta + comando completo en monoespaciado, peligro, [Permitir] [Permitir siempre (sesión)]
 *    [Denegar] [Denegar con motivo]
 *  - question: opciones como botones (con descripción) y texto libre si `allowFreeText`
 *  - questionnaire: 1–4 preguntas en páginas con progreso, opción única/múltiple y `preview` en markdown
 *  - dialog: confirm (Sí/No), select (lista), input (texto)
 */
internal enum class PromptRenderMode {
    REDACTED,
    REVIEW_CONSENT,
    QUESTIONNAIRE,
    PERMISSION,
    CONFIRM,
    INPUT,
    SELECT,
}

internal fun promptRenderMode(prompt: Prompt): PromptRenderMode =
    when {
        prompt.redacted -> PromptRenderMode.REDACTED
        isReviewConsent(prompt) -> PromptRenderMode.REVIEW_CONSENT
        prompt.kind == PromptKind.QUESTIONNAIRE && !prompt.questions.isNullOrEmpty() -> PromptRenderMode.QUESTIONNAIRE
        prompt.category == PromptCategory.PERMISSION -> PromptRenderMode.PERMISSION
        prompt.kind == PromptKind.CONFIRM && prompt.options.isEmpty() -> PromptRenderMode.CONFIRM
        prompt.kind == PromptKind.INPUT -> PromptRenderMode.INPUT
        else -> PromptRenderMode.SELECT
    }

@Composable
fun PromptContent(
    prompt: Prompt,
    busy: Boolean,
    onAnswer: (Answer) -> Unit,
    modifier: Modifier = Modifier,
) {
    val targetKey =
        listOf(
            prompt.promptId,
            prompt.kind,
            prompt.category,
            prompt.options.size,
            prompt.questions?.size ?: 0,
        )
    val interactionGuard = rememberFreshInteractionGuard(targetKey)
    val guardedOnAnswer: (Answer) -> Unit = { answer ->
        interactionGuard.tryAccept(targetKey) { onAnswer(answer) }
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (promptRenderMode(prompt)) {
            PromptRenderMode.REDACTED -> {
                RedactedPromptBody()
                return@Column
            }
            PromptRenderMode.REVIEW_CONSENT -> {
                // Superficie propia: no comparte header ni botones con la hoja de permisos de herramientas.
                ReviewConsentBody(prompt, busy, guardedOnAnswer)
                return@Column
            }
            PromptRenderMode.QUESTIONNAIRE -> {
                PromptHeader(prompt)
                QuestionnaireBody(prompt.promptId, prompt.questions!!, busy, onAnswer)
            }
            PromptRenderMode.PERMISSION -> {
                PromptHeader(prompt)
                PermissionBody(prompt, busy, guardedOnAnswer)
            }
            PromptRenderMode.CONFIRM -> {
                PromptHeader(prompt)
                ConfirmBody(busy, guardedOnAnswer)
            }
            PromptRenderMode.INPUT -> {
                PromptHeader(prompt)
                InputBody(prompt.placeholder, busy, guardedOnAnswer)
            }
            PromptRenderMode.SELECT -> {
                PromptHeader(prompt)
                SelectBody(prompt, busy, guardedOnAnswer)
            }
        }
    }
}

@Composable
private fun RedactedPromptBody() {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        TagChip("Contenido protegido", color = semantic.warning)
    }
    Surface(
        color = surfaces.insetBlock,
        shape = RpShapes.card,
        border = BorderStroke(1.dp, surfaces.hairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = "El contenido de esta solicitud está oculto o sin cifrar. Revísala directamente en tu equipo.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(14.dp),
        )
    }
}

@Composable
private fun PromptHeader(p: Prompt) {
    val semantic = MaterialTheme.colorScheme.rpSemantic
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val (label, color) =
            when (p.category) {
                PromptCategory.PERMISSION -> "Autorización" to semantic.warning
                PromptCategory.QUESTION -> "Pregunta" to MaterialTheme.colorScheme.primary
                else -> "Diálogo" to MaterialTheme.colorScheme.secondary
            }
        TagChip(label, color = color)
        if (p.source?.subagent == true) TagChip("❀ subagente", MaterialTheme.colorScheme.tertiary)
        when (p.danger) {
            Danger.HIGH -> TagChip("Peligro alto", semantic.danger)
            Danger.MEDIUM -> TagChip("Peligro medio", semantic.warning)
        }
    }
    if (p.title.isNotBlank()) {
        Text(
            text = p.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
    if (!p.message.isNullOrBlank() &&
        p.category != PromptCategory.PERMISSION
    ) {
        Text(
            text = p.message!!,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    p.context?.let { ctx ->
        val sections = remember(ctx) { extractPromptContextSections(ctx) }
        if (sections.isNotEmpty()) {
            PromptContextCard(
                promptId = p.promptId,
                sections = sections,
            )
        }
    }
}

internal enum class PromptContextTone {
    NEUTRAL,
    WARNING,
    ACCENT,
}

internal data class PromptContextSection(
    val label: String,
    val body: String,
    val tone: PromptContextTone = PromptContextTone.NEUTRAL,
)

/**
 * Extracts only clearly unsealed, non-blank context sections in canonical display order.
 * Any still-sealed field returns null from `clearText` and is omitted fail-closed.
 */
internal fun extractPromptContextSections(context: PromptContext?): List<PromptContextSection> {
    if (context == null) return emptyList()
    return buildList {
        context.happeningText?.let {
            add(PromptContextSection(label = "Qué está pasando", body = it, tone = PromptContextTone.NEUTRAL))
        }
        context.doneText?.let {
            add(PromptContextSection(label = "Qué se hizo", body = it, tone = PromptContextTone.NEUTRAL))
        }
        context.riskText?.let {
            add(PromptContextSection(label = "Riesgo", body = it, tone = PromptContextTone.WARNING))
        }
        context.recommendationText?.let {
            add(PromptContextSection(label = "Recomendación", body = it, tone = PromptContextTone.ACCENT))
        }
        context.ifUnansweredText?.let {
            add(PromptContextSection(label = "Si no respondes", body = it, tone = PromptContextTone.NEUTRAL))
        }
    }
}

@Composable
internal fun PromptContextCard(
    promptId: String,
    sections: List<PromptContextSection>,
    modifier: Modifier = Modifier,
) {
    if (sections.isEmpty()) return
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    var expanded by rememberSaveable(promptId) { mutableStateOf(true) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RpShapes.card,
        color = surfaces.insetBlock,
        border = BorderStroke(1.dp, surfaces.hairline),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RpShapes.extraSmall)
                        .clickable { expanded = !expanded }
                        .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Contexto",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (expanded) "Ocultar" else "Mostrar (${sections.size})",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    sections.forEachIndexed { idx, section ->
                        if (idx > 0) {
                            HorizontalDivider(color = surfaces.hairline.copy(alpha = 0.7f))
                        }
                        val labelColor =
                            when (section.tone) {
                                PromptContextTone.WARNING -> semantic.warning
                                PromptContextTone.ACCENT -> MaterialTheme.colorScheme.primary
                                PromptContextTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = section.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = labelColor,
                            )
                            Text(
                                text = section.body,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ───────────────────────────── Autorización ─────────────────────────────

@Composable
private fun PermissionBody(
    p: Prompt,
    busy: Boolean,
    onAnswer: (Answer) -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    val onDanger = if (semantic.danger.luminance() > 0.3f) Color(0xFF1F0505) else Color.White
    val command =
        p.tool
            ?.args
            ?.let { prettyArgs(it) }
            ?.takeIf { it.isNotBlank() } ?: p.message.orEmpty()
    if (p.tool != null || command.isNotBlank()) {
        val borderColor =
            if (p.danger == Danger.HIGH) {
                semantic.danger.copy(alpha = 0.38f)
            } else {
                surfaces.hairline
            }
        Surface(
            color = surfaces.insetBlock,
            shape = RpShapes.card,
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                p.tool?.name?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = monoFont,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = command,
                    modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                    fontFamily = monoFont,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
    if (!p.message.isNullOrBlank() && p.tool == null && command != p.message) {
        Text(
            text = p.message!!,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    var reasonMode by rememberSaveable { mutableStateOf(false) }
    var reason by rememberSaveable { mutableStateOf("") }
    var editMode by rememberSaveable { mutableStateOf(false) }
    var editedCommand by rememberSaveable(command) { mutableStateOf(command) }

    val opts = p.options
    val allow = opts.firstOrNull { isAllow(it) } ?: opts.firstOrNull()
    val always = opts.firstOrNull { isAlways(it) }
    val deny = opts.firstOrNull { isDeny(it) } ?: opts.takeIf { it.size > 1 }?.last()
    val canEditCommand = canEditPermissionCommand(p, allow, command)

    fun allowAnswer(editedText: String? = null) =
        if (allow == null) {
            Answer.confirm(true)
        } else {
            Answer(optionIds = listOf(allow.id), text = editedText?.let(TextOrSealed::Clear))
        }

    fun denyAnswer(text: String? = null) =
        if (deny == null) {
            Answer(confirmed = false, text = text?.let(TextOrSealed::Clear))
        } else {
            Answer(optionIds = listOf(deny.id), text = text?.let(TextOrSealed::Clear))
        }

    if (editMode && canEditCommand) {
        OutlinedTextField(
            value = editedCommand,
            onValueChange = { editedCommand = it },
            modifier = Modifier.fillMaxWidth(),
            shape = RpShapes.small,
            label = { Text("Comando a ejecutar") },
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = monoFont),
            minLines = 2,
            maxLines = 6,
            enabled = !busy,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { editMode = false },
                enabled = !busy,
                shape = RpShapes.pill,
                border = BorderStroke(1.dp, surfaces.hairline),
            ) {
                Text("Volver")
            }
            Button(
                onClick = {
                    val trimmed = editedCommand.trim()
                    if (trimmed.isNotEmpty()) {
                        onAnswer(allowAnswer(trimmed))
                    }
                },
                enabled = !busy && editedCommand.isNotBlank(),
                shape = RpShapes.pill,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
            ) {
                Text("Permitir editado", fontWeight = FontWeight.SemiBold)
            }
        }
        return
    }

    if (reasonMode) {
        OutlinedTextField(
            value = reason,
            onValueChange = { reason = it },
            modifier = Modifier.fillMaxWidth(),
            shape = RpShapes.small,
            label = { Text("Motivo de la denegación") },
            minLines = 2,
            enabled = !busy,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { reasonMode = false },
                enabled = !busy,
                shape = RpShapes.pill,
                border = BorderStroke(1.dp, surfaces.hairline),
            ) {
                Text("Volver")
            }
            Button(
                onClick = { onAnswer(denyAnswer(reason.trim().ifEmpty { null })) },
                enabled = !busy,
                shape = RpShapes.pill,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = semantic.danger,
                        contentColor = onDanger,
                    ),
            ) {
                Text("Denegar", fontWeight = FontWeight.SemiBold)
            }
        }
        return
    }

    Button(
        onClick = { onAnswer(allowAnswer()) },
        enabled = !busy,
        shape = RpShapes.pill,
        colors =
            ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) {
        Text(allow?.label ?: "Permitir", fontWeight = FontWeight.SemiBold)
    }
    if (canEditCommand) {
        FilledTonalButton(
            onClick = {
                editedCommand = command
                editMode = true
            },
            enabled = !busy,
            shape = RpShapes.pill,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text("Editar y permitir", fontWeight = FontWeight.Medium)
        }
    }
    if (always != null && always != allow) {
        FilledTonalButton(
            onClick = { onAnswer(Answer.option(always.id)) },
            enabled = !busy,
            shape = RpShapes.pill,
            colors =
                ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(always.label, fontWeight = FontWeight.Medium)
        }
    }
    OutlinedButton(
        onClick = { onAnswer(denyAnswer()) },
        enabled = !busy,
        shape = RpShapes.pill,
        border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.5f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = semantic.danger),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) {
        Text(deny?.label ?: "Denegar", color = semantic.danger, fontWeight = FontWeight.Medium)
    }
    TextButton(
        onClick = { reasonMode = true },
        enabled = !busy,
        shape = RpShapes.pill,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
    ) {
        Text("Denegar con motivo…")
    }
}

internal fun canEditPermissionCommand(
    prompt: Prompt,
    allowOption: PromptOption?,
    command: String,
): Boolean =
    prompt.allowFreeText &&
        allowOption != null &&
        prompt.tool?.name in setOf("bash", "run_command") &&
        command.isNotBlank()

private fun isDeny(o: PromptOption) =
    o.label.lowercase().let {
        it.startsWith("deneg") ||
            it.startsWith("deny") ||
            it.startsWith("rechaz") ||
            it == "no"
    }

private fun isAlways(o: PromptOption) = o.label.lowercase().let { "siempre" in it || "always" in it }

private fun isAllow(o: PromptOption) =
    o.label.lowercase().let {
        (
            it.startsWith("permit") ||
                it.startsWith("allow") ||
                it.startsWith("acept") ||
                it == "sí" ||
                it == "si"
        ) &&
            !isAlways(o)
    }

// ───────────────────────────── Confirmación / entrada / selección ─────────────────────────────

@Composable
private fun ConfirmBody(
    busy: Boolean,
    onAnswer: (Answer) -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { onAnswer(Answer.confirm(false)) },
            enabled = !busy,
            shape = RpShapes.pill,
            border = BorderStroke(1.dp, surfaces.hairline),
            modifier = Modifier.weight(1f).heightIn(min = 52.dp),
        ) {
            Text("No")
        }
        Button(
            onClick = { onAnswer(Answer.confirm(true)) },
            enabled = !busy,
            shape = RpShapes.pill,
            modifier = Modifier.weight(1f).heightIn(min = 52.dp),
        ) {
            Text("Sí", fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun InputBody(
    placeholder: String?,
    busy: Boolean,
    onAnswer: (Answer) -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    var text by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        modifier = Modifier.fillMaxWidth(),
        shape = RpShapes.small,
        placeholder = placeholder?.let { { Text(it) } },
        minLines = 2,
        enabled = !busy,
        keyboardOptions = KeyboardOptions.Default,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { onAnswer(Answer.Cancelled) },
            enabled = !busy,
            shape = RpShapes.pill,
            border = BorderStroke(1.dp, surfaces.hairline),
        ) {
            Text("Omitir")
        }
        Button(
            onClick = { onAnswer(Answer.text(text.trim())) },
            enabled = !busy && text.isNotBlank(),
            shape = RpShapes.pill,
        ) {
            Text("Enviar", fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun SelectBody(
    p: Prompt,
    busy: Boolean,
    onAnswer: (Answer) -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    var text by rememberSaveable { mutableStateOf("") }
    p.options.forEach { o ->
        Surface(
            onClick = { onAnswer(Answer.option(o.id)) },
            enabled = !busy,
            shape = RpShapes.card,
            color = surfaces.activeCard,
            border = BorderStroke(1.dp, surfaces.hairline),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = o.label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (!o.description.isNullOrBlank()) {
                    Text(
                        text = o.description!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    if (p.allowFreeText) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            shape = RpShapes.small,
            label = { Text(p.placeholder ?: "Otra respuesta") },
            minLines = 1,
            enabled = !busy,
        )
        Button(
            onClick = { onAnswer(Answer.text(text.trim())) },
            enabled = !busy && text.isNotBlank(),
            shape = RpShapes.pill,
        ) {
            Text("Enviar texto", fontWeight = FontWeight.SemiBold)
        }
    }
    TextButton(
        onClick = { onAnswer(Answer.Cancelled) },
        enabled = !busy,
        shape = RpShapes.pill,
    ) {
        Text("Omitir")
    }
}

// ───────────────────────────── Cuestionario (ask_user_question) ─────────────────────────────

@Composable
private fun QuestionnaireBody(
    promptId: String,
    questions: List<QuestionDef>,
    busy: Boolean,
    onAnswer: (Answer) -> Unit,
) {
    if (questions.isEmpty()) return
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current
    var page by rememberSaveable(promptId, questions.size) { mutableIntStateOf(0) }
    val selected = remember(promptId, questions) { mutableStateMapOf<Int, List<String>>() }
    val texts = remember(promptId, questions) { mutableStateMapOf<Int, String>() }
    var focused by remember(promptId, questions) { mutableStateOf<PromptOption?>(null) }

    val safePage = page.coerceIn(0, questions.lastIndex)
    val q = questions[safePage]
    val pageTargetKey = listOf("questionnaire", promptId, safePage, q.options.size)
    val interactionGuard = rememberFreshInteractionGuard(pageTargetKey)
    val sel = selected[safePage].orEmpty()
    val answered = sel.isNotEmpty() || !texts[safePage].isNullOrBlank()

    LinearProgressIndicator(
        progress = { (safePage + 1f) / questions.size },
        color = MaterialTheme.colorScheme.primary,
        trackColor = surfaces.insetBlock,
        modifier = Modifier.fillMaxWidth().clip(RpShapes.pill),
    )
    Text(
        text =
            "Pregunta ${safePage + 1} de ${questions.size}" +
                (q.header?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
        style = MaterialTheme.typography.labelMedium,
        fontFamily = monoFont,
        color = MaterialTheme.colorScheme.primary,
    )
    Text(
        text = q.question,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
    )

    q.options.forEach { o ->
        val checked = o.id in sel
        Surface(
            onClick = {
                focused = o
                selected[safePage] =
                    when {
                        q.multiSelect -> if (checked) sel - o.id else sel + o.id
                        else -> listOf(o.id)
                    }
            },
            enabled = !busy,
            shape = RpShapes.card,
            color = if (checked) surfaces.activeCard else surfaces.idleCard,
            border =
                if (checked) {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
                } else {
                    BorderStroke(1.dp, surfaces.hairline)
                },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (q.multiSelect) Checkbox(checked, onCheckedChange = null) else RadioButton(checked, onClick = null)
                Column(Modifier.padding(start = 8.dp)) {
                    Text(
                        text = o.label,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (!o.description.isNullOrBlank()) {
                        Text(
                            text = o.description!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
    // Vista previa en markdown de la opción enfocada.
    val preview = (focused ?: q.options.firstOrNull { it.id in sel })?.preview
    if (!preview.isNullOrBlank() && q.options.any { it.preview == preview }) {
        Surface(
            color = surfaces.insetBlock,
            shape = RpShapes.card,
            border = BorderStroke(1.dp, surfaces.hairline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(12.dp).heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                RpMarkdown(preview)
            }
        }
    }
    if (q.allowFreeText) {
        OutlinedTextField(
            value = texts[safePage].orEmpty(),
            onValueChange = { texts[safePage] = it },
            modifier = Modifier.fillMaxWidth(),
            shape = RpShapes.small,
            label = { Text("Otra respuesta") },
            enabled = !busy,
        )
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = {
                interactionGuard.tryAccept(pageTargetKey) {
                    if (safePage > 0) {
                        page = safePage - 1
                        focused = null
                    } else {
                        onAnswer(Answer.Cancelled)
                    }
                }
            },
            enabled = !busy,
            shape = RpShapes.pill,
            border = BorderStroke(1.dp, surfaces.hairline),
        ) {
            Text(if (safePage > 0) "Atrás" else "Omitir")
        }
        if (safePage < questions.size - 1) {
            Button(
                onClick = {
                    interactionGuard.tryAccept(pageTargetKey) {
                        page = safePage + 1
                        focused = null
                    }
                },
                enabled = !busy && answered,
                shape = RpShapes.pill,
            ) {
                Text("Siguiente", fontWeight = FontWeight.SemiBold)
            }
        } else {
            val allAnswered =
                questions.indices.all { i ->
                    !selected[i].isNullOrEmpty() || !texts[i].isNullOrBlank()
                }
            Button(
                onClick = {
                    interactionGuard.tryAccept(pageTargetKey) {
                        onAnswer(
                            Answer.questionnaire(
                                questions.indices.map { i ->
                                    val ids = selected[i].orEmpty()
                                    if (ids.isNotEmpty()) {
                                        QuestionAnswer(i, optionIds = ids)
                                    } else {
                                        QuestionAnswer(i, text = texts[i].orEmpty())
                                    }
                                },
                            ),
                        )
                    }
                },
                enabled = !busy && answered && allAnswered,
                shape = RpShapes.pill,
            ) {
                Text("Enviar", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

// ───────────────────── Consentimiento de revisión ─────────────────────

/**
 * Forma exacta del prompt de consentimiento del proveedor de revisión: `select` + `permission` + `danger: high`.
 * Un permiso de herramienta llega como `confirm` con `tool`, así que esta rama no lo alcanza.
 */
private fun isReviewConsent(p: Prompt): Boolean =
    p.kind == PromptKind.SELECT &&
        p.category == PromptCategory.PERMISSION &&
        p.danger == Danger.HIGH &&
        p.tool == null &&
        !p.allowFreeText &&
        p.source?.tool != "agy-gate" &&
        p.source?.tool != "claude-gate"

@Composable
private fun ReviewConsentBody(
    p: Prompt,
    busy: Boolean,
    onAnswer: (Answer) -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "Consentimiento de revisión",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        TagChip("Peligro alto", semantic.danger)
    }

    // Texto de terminal a ancho 80: monoespaciado, saltos y espacios iniciales intactos, sin reflow.
    // Los dos scrolls existen para no truncar: una consecuencia ilegible es una decisión imposible.
    val hScroll = rememberScrollState()
    val vScroll = rememberScrollState()
    Surface(
        color = surfaces.insetBlock,
        shape = RpShapes.card,
        border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = p.message.orEmpty(),
            modifier =
                Modifier
                    .padding(12.dp)
                    .heightIn(max = 320.dp)
                    .verticalScroll(vScroll)
                    .horizontalScroll(hScroll),
            fontFamily = monoFont,
            softWrap = false,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }

    // Opciones en el orden del proveedor, con su efecto completo: nunca se reordenan ni se reinterpretan.
    p.options.forEach { option ->
        val sessionWide = option.id == "2"
        OutlinedButton(
            onClick = { onAnswer(Answer.option(option.id)) },
            enabled = !busy,
            shape = RpShapes.card,
            border =
                BorderStroke(
                    width = 1.dp,
                    color = if (sessionWide) semantic.warning.copy(alpha = 0.5f) else surfaces.hairline,
                ),
            colors =
                ButtonDefaults.outlinedButtonColors(
                    containerColor = surfaces.idleCard,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(option.label, style = MaterialTheme.typography.labelLarge)
                    if (sessionWide) TagChip("Permiso para toda la sesión", semantic.warning)
                }
                option.description?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    // Descartar es cancelar, nunca un rechazo silencioso.
    TextButton(
        onClick = { onAnswer(Answer.Cancelled) },
        enabled = !busy,
        shape = RpShapes.pill,
    ) {
        Text("Cancelar")
    }
}
