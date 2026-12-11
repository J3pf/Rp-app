package dev.j3pf.rp.ui.agents

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.formatCompactTokens
import dev.j3pf.rp.protocol.parseHerdrTabMeta
import dev.j3pf.rp.ui.components.MetaTag
import dev.j3pf.rp.ui.components.StatusChip
import dev.j3pf.rp.ui.components.SurfaceCard
import dev.j3pf.rp.ui.components.TagChip
import dev.j3pf.rp.ui.theme.LocalReducedMotion
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import dev.j3pf.rp.ui.util.LocalSearchHighlight
import dev.j3pf.rp.ui.util.agentTitle
import dev.j3pf.rp.ui.util.formatInlinePreviewMarkdown
import dev.j3pf.rp.ui.util.highlightSearchQuery
import dev.j3pf.rp.ui.util.lastSegment
import dev.j3pf.rp.ui.util.relativeTime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal const val ACTIVE_CARD_FRAME_MS = 33L
internal const val DONE_CARD_FRAME_MS = 66L
internal const val ACTIVE_CARD_PREFERRED_FPS = 30f
internal const val DONE_CARD_PREFERRED_FPS = 24f

internal const val WORKING_ORBIT_PERIOD_MS = 4_200L
internal const val WORKING_PULSE_PERIOD_MS = 3_400L
internal const val WAITING_PULSE_PERIOD_MS = 2_400L
internal const val DONE_BREATH_PERIOD_MS = 5_200L

private val StaticZeroCardClock: State<Long> =
    object : State<Long> {
        override val value: Long = 0L
    }

/** Shared throttled animation clock (ms) for agent cards, read only in draw scope to avoid recomposition. */
internal val LocalCardAnimationClockMs = staticCompositionLocalOf<State<Long>> { StaticZeroCardClock }

internal fun resolveCardAnimationFrameMs(
    hasActive: Boolean,
    hasDone: Boolean,
    reducedMotion: Boolean,
    isForeground: Boolean,
): Long? {
    if (reducedMotion || !isForeground) return null
    if (hasActive) return ACTIVE_CARD_FRAME_MS
    if (hasDone) return DONE_CARD_FRAME_MS
    return null
}

internal fun cardOrbitPhase(
    clockMs: Long,
    periodMs: Long = WORKING_ORBIT_PERIOD_MS,
): Float = (clockMs.mod(periodMs)).toFloat() / periodMs.toFloat()

internal fun cardBreathPhase(
    clockMs: Long,
    periodMs: Long,
): Float {
    val phase = (clockMs.mod(periodMs)).toDouble() / periodMs.toDouble()
    return ((1.0 - cos(2.0 * PI * phase)) * 0.5).toFloat().coerceIn(0f, 1f)
}

@Composable
fun AgentsHeroStats(
    agents: List<AgentSummary>,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        shape = RpShapes.card,
        color = MaterialTheme.colorScheme.rpSurfaces.elevatedDeck,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.rpSurfaces.hairline),
    ) {
        AgentsHeroStatsRow(
            agents = agents,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

@Composable
internal fun AgentsHeroStatsRow(
    agents: List<AgentSummary>,
    modifier: Modifier = Modifier,
) {
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val working = agents.count { (it.status == "working" || it.status == "compacting") && it.online }
    val waiting = agents.sumOf { it.openPromptCount }
    val onlineAgents = agents.count { it.online }

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        HeroStatCounter(
            count = working,
            label = "en ejecución",
            dotColor = if (working > 0) semantic.working else MaterialTheme.colorScheme.outline,
        )
        HeroStatCounter(
            count = waiting,
            label = "por responder",
            dotColor = if (waiting > 0) semantic.warning else MaterialTheme.colorScheme.outline,
        )
        HeroStatCounter(
            count = onlineAgents,
            label = "en línea",
            dotColor = if (onlineAgents > 0) semantic.success else MaterialTheme.colorScheme.outline,
        )
    }
}

@Composable
private fun HeroStatCounter(
    count: Int,
    label: String,
    dotColor: Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
        Text(
            text = "$count $label",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

internal data class AgentCardDisplayMetadata(
    val folder: String?,
    val displayTopic: String,
    val projectContext: String,
    val activeTask: String?,
)

internal fun resolveAgentCardDisplayMetadata(a: AgentSummary): AgentCardDisplayMetadata {
    if (a.redacted) {
        return AgentCardDisplayMetadata(
            folder = null,
            displayTopic = "Sesión oculta",
            projectContext = "",
            activeTask = null,
        )
    }
    val folder = lastSegment(a.cwd).takeIf { it.isNotEmpty() }
    val rawTitle = agentTitle(a.sessionName, a.cwd, a.agentId)
    val displayTopic =
        if (folder != null && rawTitle.startsWith("$folder · ")) {
            rawTitle.removePrefix("$folder · ").trim().ifEmpty { rawTitle }
        } else {
            rawTitle
        }
    val projectContext =
        listOfNotNull(
            folder?.let { "📁 $it" },
            a.gitBranch?.takeIf { it.isNotBlank() }?.let { "⎇ $it" },
        ).joinToString(" · ")
    return AgentCardDisplayMetadata(
        folder = folder,
        displayTopic = displayTopic,
        projectContext = projectContext,
        activeTask = a.activeTask,
    )
}

@Composable
fun AgentCard(
    a: AgentSummary,
    onClick: () -> Unit,
    onForget: () -> Unit,
    modifier: Modifier = Modifier,
    canResume: Boolean = false,
    onResume: () -> Unit = {},
    openPrompt: Prompt? = null,
    onOpenPrompt: ((String) -> Unit)? = null,
    selected: Boolean = false,
    pinned: Boolean = false,
    onTogglePin: (() -> Unit)? = null,
) {
    val (menu, setMenu) = remember { mutableStateOf(false) }
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val surfaces = MaterialTheme.colorScheme.rpSurfaces

    val isWorking = (a.status == AgentStatus.WORKING || a.status == AgentStatus.COMPACTING) && a.online
    val isWaiting = (a.openPromptCount > 0 || a.status == AgentStatus.WAITING_INPUT) && a.online
    val isDone = a.status == AgentStatus.DONE && a.online

    val statusColor =
        when {
            !a.online -> MaterialTheme.colorScheme.outline
            isWaiting -> semantic.warning
            isWorking -> semantic.working
            a.status == AgentStatus.ERROR -> semantic.danger
            isDone -> semantic.success
            else -> MaterialTheme.colorScheme.outline
        }

    val displayMetadata = resolveAgentCardDisplayMetadata(a)
    val displayTopic = displayMetadata.displayTopic

    val reducedMotion = LocalReducedMotion.current
    val cardClockState = LocalCardAnimationClockMs.current
    val needsAnim = (isWorking || isWaiting || isDone) && !reducedMotion

    val staticBorder =
        when {
            needsAnim -> null
            selected -> BorderStroke(width = 2.dp, color = MaterialTheme.colorScheme.primary)
            isWorking -> BorderStroke(width = 1.6.dp, color = semantic.working.copy(alpha = 0.80f))
            isWaiting -> BorderStroke(width = 1.5.dp, color = semantic.warning.copy(alpha = 0.78f))
            isDone -> BorderStroke(width = 1.dp, color = semantic.success.copy(alpha = 0.55f))
            else -> BorderStroke(width = 1.dp, color = surfaces.hairline)
        }

    val doneBaseColor = semantic.success.copy(alpha = 0.35f)
    val animatedBorderModifier =
        when {
            !needsAnim -> Modifier
            isWorking -> {
                Modifier
                    .preferredFrameRate(ACTIVE_CARD_PREFERRED_FPS)
                    .drawWithCache {
                        val radius = maxOf(size.width, size.height) * 0.58f
                        val cornerRadius = CornerRadius(RpShapes.cardCornerRadius.toPx(), RpShapes.cardCornerRadius.toPx())
                        val glowStroke = Stroke(width = 5.dp.toPx())
                        val coreStroke = Stroke(width = 2.2.dp.toPx())
                        val glowBrush =
                            Brush.radialGradient(
                                colors =
                                    listOf(
                                        Color(0xFF00E5FF).copy(alpha = 0.45f),
                                        Color(0xFF7C4DFF).copy(alpha = 0.24f),
                                        Color.Transparent,
                                    ),
                                center = Offset.Zero,
                                radius = radius * 1.15f,
                            )
                        val coreBrush =
                            Brush.radialGradient(
                                colors =
                                    listOf(
                                        Color(0xFFFFFFFF),
                                        Color(0xFF00E5FF),
                                        Color(0xFF818CF8),
                                        Color(0xFF00B0FF).copy(alpha = 0.20f),
                                    ),
                                center = Offset.Zero,
                                radius = radius,
                            )
                        onDrawWithContent {
                            drawContent()
                            val clockMs = cardClockState.value
                            val orbit = cardOrbitPhase(clockMs, WORKING_ORBIT_PERIOD_MS)
                            val pulse = cardBreathPhase(clockMs, WORKING_PULSE_PERIOD_MS)
                            val angle = orbit * 2.0 * PI
                            val hx = size.width / 2f + cos(angle).toFloat() * (size.width / 2f)
                            val hy = size.height / 2f + sin(angle).toFloat() * (size.height / 2f)
                            val rectTopLeft = Offset(-hx, -hy)
                            translate(left = hx, top = hy) {
                                drawRoundRect(
                                    brush = glowBrush,
                                    topLeft = rectTopLeft,
                                    size = size,
                                    cornerRadius = cornerRadius,
                                    alpha = 0.55f + 0.45f * pulse,
                                    style = glowStroke,
                                )
                                drawRoundRect(
                                    brush = coreBrush,
                                    topLeft = rectTopLeft,
                                    size = size,
                                    cornerRadius = cornerRadius,
                                    style = coreStroke,
                                )
                            }
                        }
                    }
            }

            isWaiting -> {
                Modifier
                    .preferredFrameRate(ACTIVE_CARD_PREFERRED_FPS)
                    .drawWithCache {
                        val cornerRadius = CornerRadius(RpShapes.cardCornerRadius.toPx(), RpShapes.cardCornerRadius.toPx())
                        val haloStroke = Stroke(width = 4.5.dp.toPx())
                        val borderStroke = Stroke(width = 1.8.dp.toPx())
                        val startColor = Color(0xFFFF8F00).copy(alpha = 0.50f)
                        val peakColor = Color(0xFFFFD54F)
                        val haloBase = Color(0xFFFFB300)
                        onDrawWithContent {
                            drawContent()
                            val pulse = cardBreathPhase(cardClockState.value, WAITING_PULSE_PERIOD_MS)
                            drawRoundRect(
                                color = haloBase.copy(alpha = 0.08f + 0.24f * pulse),
                                cornerRadius = cornerRadius,
                                style = haloStroke,
                            )
                            drawRoundRect(
                                color = lerp(startColor, peakColor, pulse),
                                cornerRadius = cornerRadius,
                                style = borderStroke,
                            )
                        }
                    }
            }

            isDone -> {
                Modifier
                    .preferredFrameRate(DONE_CARD_PREFERRED_FPS)
                    .drawWithCache {
                        val cornerRadius = CornerRadius(RpShapes.cardCornerRadius.toPx(), RpShapes.cardCornerRadius.toPx())
                        val haloStroke = Stroke(width = 3.5.dp.toPx())
                        val borderStroke = Stroke(width = 1.4.dp.toPx())
                        val peakColor = Color(0xFF4ADE80).copy(alpha = 0.88f)
                        val haloBase = Color(0xFF00E676)
                        onDrawWithContent {
                            drawContent()
                            val breath = cardBreathPhase(cardClockState.value, DONE_BREATH_PERIOD_MS)
                            drawRoundRect(
                                color = haloBase.copy(alpha = 0.05f + 0.16f * breath),
                                cornerRadius = cornerRadius,
                                style = haloStroke,
                            )
                            drawRoundRect(
                                color = lerp(doneBaseColor, peakColor, breath),
                                cornerRadius = cornerRadius,
                                style = borderStroke,
                            )
                        }
                    }
            }

            else -> Modifier
        }

    SurfaceCard(
        onClick = onClick,
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .then(animatedBorderModifier),
        shape = RpShapes.card,
        color =
            if (selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.24f)
            } else {
                MaterialTheme.colorScheme.surface
            },
        tonalElevation = if (selected || isWorking || isWaiting) 2.dp else 1.dp,
        border = staticBorder,
    ) {
        Column(
            modifier = Modifier.padding(start = 14.dp, end = 12.dp, top = 7.dp, bottom = 9.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            // Fila 1: Badge de agente + Carpeta / Rama Git a la izquierda (sin repetir modelo), estado y acciones a la derecha
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val isAgy = a.launcher == "agy"
                Surface(
                    shape = RpShapes.extraSmall,
                    color = statusColor.copy(alpha = 0.14f),
                    modifier = Modifier.size(22.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = if (isAgy) "✦" else "π",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = statusColor,
                        )
                    }
                }

                val searchQuery = LocalSearchHighlight.current.query
                val projectContext = displayMetadata.projectContext
                val projectContextText = projectContext.ifEmpty { "Sesión" }

                if (pinned) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = "Agente fijado",
                        tint = semantic.warning,
                        modifier = Modifier.size(14.dp),
                    )
                }

                Text(
                    text = remember(projectContextText, searchQuery) { highlightSearchQuery(projectContextText, searchQuery) },
                    modifier = Modifier.weight(1f),
                    style =
                        MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                        ),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                // Slot dedicado y siempre visible para tiempo relativo de actividad / estado
                if (isWorking) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(statusColor),
                        )
                        Text(
                            text = if (a.status == AgentStatus.COMPACTING) "compactando" else "activo ahora",
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColor,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                } else if (isWaiting) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(semantic.warning),
                        )
                        Text(
                            text = "⚠ esperando",
                            style = MaterialTheme.typography.labelSmall,
                            color = semantic.warning,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                } else if (isDone) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(semantic.success),
                        )
                        Text(
                            text = "✓ completado",
                            style = MaterialTheme.typography.labelSmall,
                            color = semantic.success,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                } else {
                    val timeText = relativeTime(a.lastSeenAt)
                    if (timeText.isNotBlank()) {
                        Text(
                            text = timeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }

                if (a.openPromptCount > 0) {
                    BadgedBox(
                        modifier = Modifier.padding(top = 2.dp, end = 4.dp),
                        badge = {
                            Badge(containerColor = semantic.warning) {
                                Text("${a.openPromptCount}", color = semantic.onWarning)
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Notifications,
                            contentDescription = "Pendientes",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }

                if (onTogglePin != null || !a.online || !a.herdr?.paneId.isNullOrBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!a.online && canResume) {
                            IconButton(onClick = onResume, modifier = Modifier.size(28.dp)) {
                                Icon(
                                    Icons.Filled.PlayArrow,
                                    contentDescription = "Reanudar agente",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                        Box {
                            IconButton(onClick = { setMenu(true) }, modifier = Modifier.size(28.dp)) {
                                Icon(
                                    Icons.Filled.MoreVert,
                                    contentDescription = "Opciones",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { setMenu(false) }) {
                                if (onTogglePin != null) {
                                    DropdownMenuItem(
                                        text = { Text(if (pinned) "Quitar de fijados" else "Fijar arriba") },
                                        onClick = {
                                            setMenu(false)
                                            onTogglePin()
                                        },
                                    )
                                }
                                if (!a.online && canResume) {
                                    DropdownMenuItem(
                                        text = { Text("Reanudar agente (/resume)") },
                                        onClick = {
                                            setMenu(false)
                                            onResume()
                                        },
                                    )
                                }
                                if (!a.online || !a.herdr?.paneId.isNullOrBlank()) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (a.online) "Cerrar agente" else "Olvidar agente",
                                                color = MaterialTheme.colorScheme.error,
                                            )
                                        },
                                        onClick = {
                                            setMenu(false)
                                            onForget()
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Fila 2: Título / tema de la conversación
            val titleSearchQuery = LocalSearchHighlight.current.query
            Text(
                text = remember(displayTopic, titleSearchQuery) { highlightSearchQuery(displayTopic, titleSearchQuery) },
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            // Fila 3: Señales primarias y metadata técnica compacta en la misma fila
            val modelTag = a.model?.label?.takeIf { it.isNotBlank() && it != "default" && it != "antigravity" && it != a.launcher }
            val launcherTag =
                a.launcher
                    ?.takeIf {
                        it.isNotBlank() && !it.equals("agy", ignoreCase = true) && !it.equals("pi", ignoreCase = true)
                    }?.let { raw ->
                        when {
                            raw.equals("gentle-shell-desktop", ignoreCase = true) -> "desktop"
                            raw.equals("gentle-shell-server", ignoreCase = true) -> "server"
                            else -> raw
                        }
                    }
            val modeTag = a.gentleMode?.takeIf { it != "unknown" }?.uppercase()

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                StatusChip(a)
                val tabMeta = parseHerdrTabMeta(a.herdr?.tabId)
                val ctxTokens = a.contextTokens ?: tabMeta.contextTokens
                val ctxPct = a.contextPercent ?: tabMeta.contextPercent
                if (ctxPct != null || ctxTokens != null) {
                    val pressureColor =
                        when {
                            (ctxPct ?: 0) >= 85 -> semantic.danger
                            (ctxPct ?: 0) >= 60 -> semantic.warning
                            else -> semantic.success
                        }
                    val ctxLabel =
                        when {
                            ctxPct != null && ctxTokens != null -> "$ctxPct% · ${formatCompactTokens(ctxTokens)}"
                            ctxPct != null -> "$ctxPct%"
                            else -> formatCompactTokens(ctxTokens!!)
                        }
                    TagChip(
                        text = ctxLabel,
                        color = pressureColor,
                    )
                }
                if (a.todoTotal > 0) {
                    val percent = a.todoCompleted * 100 / a.todoTotal
                    TagChip(
                        text = "Tareas: ${a.todoCompleted}/${a.todoTotal} ($percent%)",
                        color = if (a.todoCompleted == a.todoTotal) semantic.success else MaterialTheme.colorScheme.primary,
                    )
                }
                modelTag?.let { MetaTag(text = it) }
                launcherTag?.let { MetaTag(text = it) }
                if (!a.redacted &&
                    dev.j3pf.rp.protocol
                        .isManagedWorktreePath(a.cwd)
                ) {
                    MetaTag(
                        text = "worktree",
                        contentColor = MaterialTheme.colorScheme.tertiary,
                    )
                }
                modeTag?.let {
                    MetaTag(
                        text = it,
                        contentColor =
                            if (a.gentleMode == "auto" || a.gentleMode == "yolo" || a.gentleMode == "super-yolo") {
                                MaterialTheme.colorScheme.tertiary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                    )
                }
            }

            val oscProgress = a.progress?.takeIf { a.online && it in 0..100 }
            if (oscProgress != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { oscProgress / 100f },
                        modifier =
                            Modifier
                                .weight(1f)
                                .height(4.dp)
                                .clip(RoundedCornerShape(999.dp)),
                    )
                    Text(
                        text = "$oscProgress%",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            // Alerta inline de permiso o pregunta pendiente (estilo Rex)
            if (openPrompt != null) {
                val promptText = inlinePromptBannerText(openPrompt, a.redacted)
                val promptTint =
                    if (openPrompt.danger.equals("high", ignoreCase = true)) {
                        semantic.danger
                    } else {
                        semantic.warning
                    }
                Surface(
                    shape = RpShapes.small,
                    color = promptTint.copy(alpha = 0.14f),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RpShapes.small)
                            .clickable {
                                val handler = onOpenPrompt
                                if (handler != null) handler(openPrompt.promptId) else onClick()
                            },
                ) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .drawBehind {
                                    drawRect(
                                        color = promptTint,
                                        topLeft = Offset.Zero,
                                        size = Size(width = 3.dp.toPx(), height = size.height),
                                    )
                                }.padding(start = 11.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "⚠",
                            style = MaterialTheme.typography.labelSmall,
                            color = promptTint,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = promptText,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = promptTint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // Tarea activa en curso si existe
            val active = displayMetadata.activeTask
            if (!active.isNullOrBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "▶",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        active,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Vista previa del último mensaje con barra de acento lateral
            val preview = if (a.redacted) "contenido oculto" else a.lastMessagePreview
            if (!preview.isNullOrBlank()) {
                val stripeColor = statusColor.copy(alpha = if (a.redacted) 0.30f else 0.70f)
                Surface(
                    shape = RpShapes.small,
                    color = surfaces.insetBlock,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .drawBehind {
                                    drawRect(
                                        color = stripeColor,
                                        topLeft = Offset.Zero,
                                        size = Size(width = 3.dp.toPx(), height = size.height),
                                    )
                                },
                    ) {
                        val onSurfaceColor = MaterialTheme.colorScheme.onSurface
                        val primaryColor = MaterialTheme.colorScheme.primary
                        val codeBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        val previewSearchQuery = LocalSearchHighlight.current.query
                        val formattedPreview =
                            remember(preview, a.redacted, onSurfaceColor, primaryColor, codeBg, previewSearchQuery) {
                                if (a.redacted) {
                                    AnnotatedString(preview)
                                } else {
                                    highlightSearchQuery(
                                        annotated =
                                            formatInlinePreviewMarkdown(
                                                raw = preview,
                                                boldColor = onSurfaceColor,
                                                codeColor = primaryColor,
                                                codeBgColor = codeBg,
                                            ),
                                        query = previewSearchQuery,
                                    )
                                }
                            }
                        Text(
                            text = formattedPreview,
                            modifier = Modifier.padding(PaddingValues(start = 13.dp, end = 12.dp, top = 6.dp, bottom = 6.dp)),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            color = if (a.redacted) MaterialTheme.colorScheme.outline else onSurfaceColor.copy(alpha = 0.90f),
                        )
                    }
                }
            }
        }
    }
}
