package dev.j3pf.rp.ui.agents

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSubagentSummary
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.formatCompactTokens
import dev.j3pf.rp.protocol.parseHerdrTabMeta
import dev.j3pf.rp.ui.components.SurfaceCard
import dev.j3pf.rp.ui.theme.LocalReducedMotion
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import dev.j3pf.rp.ui.util.LocalSearchHighlight
import dev.j3pf.rp.ui.util.agentTitle
import dev.j3pf.rp.ui.util.currentTimeMillis
import dev.j3pf.rp.ui.util.formatInlinePreviewMarkdown
import dev.j3pf.rp.ui.util.highlightSearchQuery
import dev.j3pf.rp.ui.util.lastSegment
import dev.j3pf.rp.ui.util.relativeTime
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos

internal const val ACTIVE_CARD_FRAME_MS = 33L
internal const val DONE_CARD_FRAME_MS = 66L
internal const val ACTIVE_CARD_PREFERRED_FPS = 30f
internal const val DONE_CARD_PREFERRED_FPS = 24f

internal const val WORKING_ORBIT_PERIOD_MS = 4_200L
internal const val WORKING_PULSE_PERIOD_MS = 3_400L
internal const val WAITING_PULSE_PERIOD_MS = 2_400L
internal const val DONE_BREATH_PERIOD_MS = 5_200L
internal const val RECENT_DONE_ORBIT_WINDOW_MS = 5 * 60 * 60 * 1000L
internal const val DONE_FRESHNESS_REFRESH_MS = 60_000L

private val StaticZeroCardClock: State<Long> =
    object : State<Long> {
        override val value: Long = 0L
    }

/** Shared throttled animation clock (ms) for agent cards, read only in draw scope to avoid recomposition. */
internal val LocalCardAnimationClockMs = staticCompositionLocalOf<State<Long>> { StaticZeroCardClock }

/** Shared wall-clock timestamp (ms) refreshed lazily to retire stale `DONE` card orbits and save battery. */
internal val LocalDoneFreshnessNowMs = staticCompositionLocalOf { 0L }

/** Returns true when an online `DONE` or unread `DoneUnseen` agent finished recently enough to animate its emerald breath. */
internal fun isRecentlyDoneAgent(
    a: AgentSummary,
    nowMs: Long,
    isDoneUnseen: Boolean = false,
): Boolean {
    if (!a.online) return false
    val qualifies =
        a.status == AgentStatus.DONE ||
            (isDoneUnseen && resolveAgentVisualPriority(a, isDoneUnseen = true) == AgentVisualPriority.DONE_UNSEEN)
    if (!qualifies) return false
    val seenAt = a.lastSeenAt ?: return true
    return (nowMs - seenAt).coerceAtLeast(0L) <= RECENT_DONE_ORBIT_WINDOW_MS
}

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
    onClickWorking: (() -> Unit)? = null,
    onClickWaiting: (() -> Unit)? = null,
    onClickOnline: (() -> Unit)? = null,
    selectedWorking: Boolean = false,
    selectedWaiting: Boolean = false,
    selectedOnline: Boolean = false,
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
            selected = selectedWorking,
            onClick = onClickWorking,
        )
        HeroStatCounter(
            count = waiting,
            label = "por responder",
            dotColor = if (waiting > 0) semantic.warning else MaterialTheme.colorScheme.outline,
            selected = selectedWaiting,
            onClick = onClickWaiting,
        )
        HeroStatCounter(
            count = onlineAgents,
            label = "en línea",
            dotColor = if (onlineAgents > 0) semantic.success else MaterialTheme.colorScheme.outline,
            selected = selectedOnline,
            onClick = onClickOnline,
        )
    }
}

@Composable
private fun HeroStatCounter(
    count: Int,
    label: String,
    dotColor: Color,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    val baseModifier =
        if (onClick != null) {
            Modifier
                .clip(RpShapes.extraSmall)
                .background(
                    if (selected) {
                        dotColor.copy(alpha = 0.14f)
                    } else {
                        Color.Transparent
                    },
                ).clickable {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }.padding(horizontal = 6.dp, vertical = 3.dp)
        } else {
            Modifier
        }
    Row(
        modifier = baseModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
        Text(
            text = "$count $label",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color =
                if (selected) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
                },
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
            folder,
            a.gitBranch?.takeIf { it.isNotBlank() }?.let { "⎇ $it" },
        ).joinToString(" · ")
    return AgentCardDisplayMetadata(
        folder = folder,
        displayTopic = displayTopic,
        projectContext = projectContext,
        activeTask = a.activeTask,
    )
}

private val ProjectAccentPalette =
    listOf(
        Color(0xFF60A5FA), // sapphire
        Color(0xFF34D399), // emerald
        Color(0xFFA78BFA), // violet
        Color(0xFFFBBF24), // amber
        Color(0xFFFB7185), // rose
        Color(0xFF22D3EE), // cyan
        Color(0xFF818CF8), // indigo
    )

internal fun projectAccentColor(
    folder: String?,
    fallback: Color,
): Color {
    val key = folder?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return fallback
    val index = key.hashCode().mod(ProjectAccentPalette.size)
    return ProjectAccentPalette[index]
}

@OptIn(ExperimentalMaterial3Api::class)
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
    isDoneUnseen: Boolean = false,
    onClickSubagent: ((String) -> Unit)? = null,
) {
    val (menu, setMenu) = remember { mutableStateOf(false) }
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val surfaces = MaterialTheme.colorScheme.rpSurfaces

    val visualPriority = resolveAgentVisualPriority(a, isDoneUnseen)
    val isWorking = visualPriority == AgentVisualPriority.WORKING
    val isWaiting = visualPriority == AgentVisualPriority.NEEDS_YOU
    val isFailed = visualPriority == AgentVisualPriority.FAILED
    val isDoneUnseenPriority = visualPriority == AgentVisualPriority.DONE_UNSEEN
    val isDone = a.status == AgentStatus.DONE && a.online

    val statusColor =
        when (visualPriority) {
            AgentVisualPriority.NEEDS_YOU -> semantic.warning
            AgentVisualPriority.FAILED -> semantic.danger
            AgentVisualPriority.WORKING -> semantic.working
            AgentVisualPriority.DONE_UNSEEN -> semantic.success
            AgentVisualPriority.IDLE -> if (isDone) semantic.success else MaterialTheme.colorScheme.outline
        }

    val displayMetadata = resolveAgentCardDisplayMetadata(a)
    val displayTopic = displayMetadata.displayTopic

    val reducedMotion = LocalReducedMotion.current
    val cardClockState = LocalCardAnimationClockMs.current
    val doneFreshnessNowMs = LocalDoneFreshnessNowMs.current
    val monoFont = LocalRpMonoFontFamily.current
    val haptics = LocalHapticFeedback.current
    val isRecentlyDone =
        (isDone || isDoneUnseenPriority) &&
            isRecentlyDoneAgent(
                a = a,
                nowMs = if (doneFreshnessNowMs > 0L) doneFreshnessNowMs else currentTimeMillis(),
                isDoneUnseen = isDoneUnseenPriority,
            )
    val isActiveState = isWorking || isWaiting || isRecentlyDone
    val needsAnim = isActiveState && !reducedMotion

    val hairlineColor = surfaces.hairline
    val projectTint =
        remember(displayMetadata.folder, statusColor) {
            projectAccentColor(displayMetadata.folder, statusColor)
        }

    val staticBorder =
        when {
            needsAnim -> null
            selected -> BorderStroke(width = 1.5.dp, color = MaterialTheme.colorScheme.primary)
            isWaiting ->
                BorderStroke(
                    width = 1.dp,
                    brush =
                        Brush.verticalGradient(
                            listOf(semantic.warning.copy(alpha = 0.70f), hairlineColor),
                        ),
                )

            isFailed ->
                BorderStroke(
                    width = 1.dp,
                    brush =
                        Brush.verticalGradient(
                            listOf(semantic.danger.copy(alpha = 0.65f), hairlineColor),
                        ),
                )

            isWorking ->
                BorderStroke(
                    width = 1.dp,
                    brush =
                        Brush.verticalGradient(
                            listOf(semantic.working.copy(alpha = 0.65f), hairlineColor),
                        ),
                )

            isDoneUnseenPriority || isDone ->
                BorderStroke(
                    width = 1.dp,
                    brush =
                        Brush.verticalGradient(
                            listOf(semantic.success.copy(alpha = if (isDoneUnseenPriority) 0.62f else 0.48f), hairlineColor),
                        ),
                )

            else -> BorderStroke(width = 1.dp, color = hairlineColor)
        }

    val workingAccent = semantic.working
    val waitingAccent = semantic.warning
    val doneAccent = semantic.success
    val animatedBorderModifier =
        when {
            !needsAnim -> Modifier
            isWorking ->
                Modifier.perimeterOrbitBorder(
                    clockState = cardClockState,
                    accent = workingAccent,
                    tipColor = Color.White.copy(alpha = 0.95f),
                    baseStrokeColor = workingAccent.copy(alpha = 0.24f),
                    periodMs = 3_600L,
                    preferredFps = ACTIVE_CARD_PREFERRED_FPS,
                    coreWidthDp = 1.7f,
                    haloWidthDp = 3.6f,
                    haloAlpha = 0.34f,
                    beamFraction = 0.26f,
                )

            isWaiting -> {
                Modifier
                    .preferredFrameRate(ACTIVE_CARD_PREFERRED_FPS)
                    .drawWithCache {
                        val cornerPx = RpShapes.cardCornerRadius.toPx()
                        val cornerRadius = CornerRadius(cornerPx, cornerPx)
                        val haloStroke = Stroke(width = 3.5.dp.toPx())
                        val borderStroke = Stroke(width = 1.5.dp.toPx())
                        onDrawWithContent {
                            drawContent()
                            if (size.minDimension <= 0f) return@onDrawWithContent
                            val pulse = cardBreathPhase(cardClockState.value, WAITING_PULSE_PERIOD_MS)
                            drawRoundRect(
                                color = waitingAccent.copy(alpha = 0.14f + 0.22f * pulse),
                                cornerRadius = cornerRadius,
                                style = haloStroke,
                            )
                            drawRoundRect(
                                color = waitingAccent.copy(alpha = 0.50f + 0.42f * pulse),
                                cornerRadius = cornerRadius,
                                style = borderStroke,
                            )
                        }
                    }
            }

            isDone || isDoneUnseenPriority ->
                Modifier
                    .preferredFrameRate(DONE_CARD_PREFERRED_FPS)
                    .drawWithCache {
                        val cornerPx = RpShapes.cardCornerRadius.toPx()
                        val cornerRadius = CornerRadius(cornerPx, cornerPx)
                        val haloStroke = Stroke(width = 3.2.dp.toPx())
                        val borderStroke = Stroke(width = 1.3.dp.toPx())
                        onDrawWithContent {
                            drawContent()
                            if (size.minDimension <= 0f) return@onDrawWithContent
                            val pulse = cardBreathPhase(cardClockState.value, DONE_BREATH_PERIOD_MS)
                            drawRoundRect(
                                color = doneAccent.copy(alpha = 0.08f + 0.16f * pulse),
                                cornerRadius = cornerRadius,
                                style = haloStroke,
                            )
                            drawRoundRect(
                                color = doneAccent.copy(alpha = 0.28f + 0.44f * pulse),
                                cornerRadius = cornerRadius,
                                style = borderStroke,
                            )
                        }
                    }

            else -> Modifier
        }

    // Inner ambient glow painted AFTER SurfaceCard's opaque fill and BEHIND card content
    val innerGlowModifier =
        when {
            isWorking ->
                Modifier.drawBehind {
                    if (size.minDimension <= 0f) return@drawBehind
                    drawRect(
                        brush =
                            Brush.radialGradient(
                                colors =
                                    listOf(
                                        workingAccent.copy(alpha = 0.20f),
                                        workingAccent.copy(alpha = 0.05f),
                                        Color.Transparent,
                                    ),
                                center = Offset(size.width * 0.20f, 0f),
                                radius = (size.width * 0.72f).coerceAtLeast(1f),
                            ),
                    )
                }

            isWaiting ->
                Modifier.drawBehind {
                    if (size.minDimension <= 0f) return@drawBehind
                    drawRect(
                        brush =
                            Brush.radialGradient(
                                colors =
                                    listOf(
                                        waitingAccent.copy(alpha = 0.22f),
                                        waitingAccent.copy(alpha = 0.05f),
                                        Color.Transparent,
                                    ),
                                center = Offset(size.width * 0.20f, 0f),
                                radius = (size.width * 0.68f).coerceAtLeast(1f),
                            ),
                    )
                }

            isDone || isDoneUnseenPriority ->
                Modifier.drawBehind {
                    if (size.minDimension <= 0f) return@drawBehind
                    drawRect(
                        brush =
                            Brush.radialGradient(
                                colors =
                                    listOf(
                                        doneAccent.copy(alpha = 0.14f),
                                        Color.Transparent,
                                    ),
                                center = Offset(size.width * 0.20f, 0f),
                                radius = (size.width * 0.55f).coerceAtLeast(1f),
                            ),
                    )
                }

            else -> Modifier
        }

    val cardContainerColor =
        when {
            selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.24f)
            isActiveState -> surfaces.activeCard
            else -> surfaces.idleCard
        }

    val canSwipePin = onTogglePin != null
    val canSwipeForget = !a.online || !a.herdr?.paneId.isNullOrBlank()
    val latestCanSwipePin by rememberUpdatedState(canSwipePin)
    val latestCanSwipeForget by rememberUpdatedState(canSwipeForget)
    val latestOnTogglePin by rememberUpdatedState(onTogglePin)
    val latestOnForget by rememberUpdatedState(onForget)
    val cardContent: @Composable (Modifier) -> Unit = { cardMod ->
        SurfaceCard(
            onClick = onClick,
            modifier =
                cardMod
                    .fillMaxWidth()
                    .then(animatedBorderModifier),
            shape = RpShapes.card,
            color = cardContainerColor,
            tonalElevation = if (selected || isActiveState) 1.dp else 0.dp,
            border = staticBorder,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .then(innerGlowModifier)
                        .padding(start = 15.dp, end = 12.dp, top = 11.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                // Row 1: Deterministic project-tinted launcher badge + repo / git branch on left, live pulse & menu on right
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val isAgy = a.launcher == "agy"
                    val badgeTint = if (isActiveState) statusColor else projectTint
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier =
                            Modifier
                                .size(22.dp)
                                .clip(RpShapes.extraSmall)
                                .background(badgeTint.copy(alpha = if (isActiveState) 0.18f else 0.13f))
                                .drawBehind {
                                    drawRoundRect(
                                        color = badgeTint.copy(alpha = if (isActiveState) 0.40f else 0.24f),
                                        cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                                        style = Stroke(width = 0.8.dp.toPx()),
                                    )
                                },
                    ) {
                        Text(
                            text = if (isAgy) "✦" else "π",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = badgeTint,
                        )
                    }

                    val searchQuery = LocalSearchHighlight.current.query
                    val projectContext = displayMetadata.projectContext
                    val projectContextText = projectContext.ifEmpty { "Sesión" }

                    if (pinned) {
                        Icon(
                            imageVector = Icons.Filled.Star,
                            contentDescription = "Agente fijado",
                            tint = semantic.warning,
                            modifier = Modifier.size(13.dp),
                        )
                    }

                    Text(
                        text = remember(projectContextText, searchQuery) { highlightSearchQuery(projectContextText, searchQuery) },
                        modifier = Modifier.weight(1f),
                        style =
                            MaterialTheme.typography.labelSmall.copy(
                                fontFamily = monoFont,
                                fontSize = 11.5.sp,
                            ),
                        fontWeight = FontWeight.Medium,
                        color =
                            if (isActiveState) {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    // Dedicated right slot honoring strict visual priority: NeedsYou > Failed > Working > DoneUnseen > Idle
                    when {
                        isWaiting -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                LivingPulseDot(
                                    color = semantic.warning,
                                    clockState = cardClockState,
                                    animated = !reducedMotion,
                                )
                                Text(
                                    text = "⚠ esperando",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = semantic.warning,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }
                        }

                        isFailed -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(
                                    modifier =
                                        Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(semantic.danger),
                                )
                                Text(
                                    text = "✕ error",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = semantic.danger,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }
                        }

                        isWorking -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                LivingPulseDot(
                                    color = statusColor,
                                    clockState = cardClockState,
                                    animated = !reducedMotion,
                                )
                                Text(
                                    text = if (a.status == AgentStatus.COMPACTING) "compactando" else "activo ahora",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = statusColor,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }
                        }

                        isDoneUnseenPriority -> {
                            Surface(
                                shape = RpShapes.pill,
                                color = semantic.success.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, semantic.success.copy(alpha = 0.48f)),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(semantic.success),
                                    )
                                    Text(
                                        text = "Listo",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = semantic.success,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }

                        isDone -> {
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
                        }

                        else -> {
                            val timeText = relativeTime(a.lastSeenAt)
                            if (timeText.isNotBlank()) {
                                Text(
                                    text = timeText,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                )
                            }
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

                // Row 2: Conversation title
                val titleSearchQuery = LocalSearchHighlight.current.query
                Text(
                    text = remember(displayTopic, titleSearchQuery) { highlightSearchQuery(displayTopic, titleSearchQuery) },
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (isActiveState) FontWeight.Bold else FontWeight.SemiBold,
                    color =
                        if (isActiveState) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.90f)
                        },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                // Row 3: Borderless preview text directly on the card surface (no nested black box)
                val preview = if (a.redacted) "contenido oculto" else a.lastMessagePreview
                if (!preview.isNullOrBlank()) {
                    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
                    val onSurfaceVariantColor = MaterialTheme.colorScheme.onSurfaceVariant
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
                                            boldColor = onSurfaceColor.copy(alpha = 0.92f),
                                            codeColor = primaryColor,
                                            codeBgColor = codeBg,
                                        ),
                                    query = previewSearchQuery,
                                )
                            }
                        }
                    Text(
                        text = formattedPreview,
                        modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color =
                            if (a.redacted) {
                                MaterialTheme.colorScheme.outline
                            } else if (isActiveState) {
                                onSurfaceVariantColor.copy(alpha = 0.95f)
                            } else {
                                onSurfaceVariantColor.copy(alpha = 0.76f)
                            },
                    )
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
                                    .height(3.5.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                        )
                        Text(
                            text = "$oscProgress%",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                // Inline pending permission or question banner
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
                        color = promptTint.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, promptTint.copy(alpha = 0.28f)),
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

                val errorDetail =
                    if (!a.redacted && a.status == AgentStatus.ERROR) {
                        a.lastError?.trim()?.takeIf { it.isNotEmpty() && it != preview?.trim() }
                    } else {
                        null
                    }
                if (errorDetail != null) {
                    Surface(
                        shape = RpShapes.extraSmall,
                        color = semantic.danger.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.30f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = errorDetail,
                            style = MaterialTheme.typography.labelSmall,
                            color = semantic.danger,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }

                // Active task in progress if present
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

                if (a.subagentSummaries.isNotEmpty()) {
                    SubagentMiniChipsRow(
                        subagents = a.subagentSummaries,
                        redacted = a.redacted,
                        onClickSubagent = { taskId ->
                            val handler = onClickSubagent
                            if (handler != null) handler(taskId) else onClick()
                        },
                    )
                }

                // Row 4: Clean Linear metadata rail (status + model/tags on left, slim context bar + tokens on right)
                val statusLabel =
                    when {
                        !a.online -> "Desconectado ${relativeTime(a.lastSeenAt)}".trim()
                        a.openPromptCount > 0 || a.status == AgentStatus.WAITING_INPUT -> "Esperando respuesta"
                        a.status == AgentStatus.WORKING -> "Trabajando"
                        a.status == AgentStatus.COMPACTING -> "Compactando"
                        a.status == AgentStatus.ERROR -> "Error"
                        a.status == AgentStatus.DONE || isDoneUnseenPriority -> "Completado"
                        else -> "Inactivo"
                    }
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
                val tabMeta = parseHerdrTabMeta(a.herdr?.tabId)
                val ctxTokens = a.contextTokens ?: tabMeta.contextTokens
                val ctxPct = a.contextPercent ?: tabMeta.contextPercent
                val isManagedWorktree =
                    !a.redacted &&
                        dev.j3pf.rp.protocol
                            .isManagedWorktreePath(a.cwd)

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FlowRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isActiveState) FontWeight.SemiBold else FontWeight.Medium,
                            color = statusColor,
                            maxLines = 1,
                        )
                        modelTag?.let {
                            MetadataDotSeparator()
                            Text(
                                text = it,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        launcherTag?.let {
                            MetadataDotSeparator()
                            Text(
                                text = it,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        if (isManagedWorktree) {
                            MetadataDotSeparator()
                            Text(
                                text = "worktree",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary,
                                maxLines = 1,
                            )
                        }
                        modeTag?.let {
                            MetadataDotSeparator()
                            Text(
                                text = it,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color =
                                    if (a.gentleMode == "auto" || a.gentleMode == "yolo" || a.gentleMode == "super-yolo") {
                                        MaterialTheme.colorScheme.tertiary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                maxLines = 1,
                            )
                        }
                        if (a.todoTotal > 0) {
                            val percent = a.todoCompleted * 100 / a.todoTotal
                            MetadataDotSeparator()
                            Text(
                                text = "Tareas: ${a.todoCompleted}/${a.todoTotal} ($percent%)",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color =
                                    if (a.todoCompleted == a.todoTotal) {
                                        semantic.success
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                maxLines = 1,
                            )
                        }
                    }

                    if (ctxPct != null || ctxTokens != null) {
                        val pressureColor =
                            when {
                                (ctxPct ?: 0) >= 85 -> semantic.danger
                                (ctxPct ?: 0) >= 60 -> semantic.warning
                                isWorking -> semantic.working
                                else -> semantic.success
                            }
                        val ctxLabel =
                            when {
                                ctxPct != null && ctxTokens != null -> "$ctxPct% · ${formatCompactTokens(ctxTokens)}"
                                ctxPct != null -> "$ctxPct%"
                                else -> formatCompactTokens(ctxTokens!!)
                            }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (ctxPct != null) {
                                val clamped = (ctxPct / 100f).coerceIn(0.04f, 1f)
                                Box(
                                    modifier =
                                        Modifier
                                            .width(36.dp)
                                            .height(3.5.dp)
                                            .clip(RpShapes.pill)
                                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f)),
                                ) {
                                    Box(
                                        modifier =
                                            Modifier
                                                .fillMaxWidth(clamped)
                                                .height(3.5.dp)
                                                .clip(RpShapes.pill)
                                                .background(
                                                    if (isActiveState) {
                                                        pressureColor
                                                    } else {
                                                        MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)
                                                    },
                                                ),
                                    )
                                }
                            }
                            Text(
                                text = ctxLabel,
                                style =
                                    MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = monoFont,
                                        fontSize = 11.sp,
                                    ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }

    if (canSwipePin || canSwipeForget) {
        val dismissState = rememberSwipeToDismissBoxState()
        val swipeScope = rememberCoroutineScope()
        SwipeToDismissBox(
            state = dismissState,
            modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
            enableDismissFromStartToEnd = canSwipePin,
            enableDismissFromEndToStart = canSwipeForget,
            onDismiss = { direction ->
                when (direction) {
                    SwipeToDismissBoxValue.StartToEnd -> {
                        if (latestCanSwipePin) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            latestOnTogglePin?.invoke()
                        }
                    }

                    SwipeToDismissBoxValue.EndToStart -> {
                        if (latestCanSwipeForget) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            latestOnForget()
                        }
                    }

                    SwipeToDismissBoxValue.Settled -> Unit
                }
                swipeScope.launch { dismissState.reset() }
            },
            backgroundContent = {
                val direction = dismissState.dismissDirection
                val isPinSwipe = direction == SwipeToDismissBoxValue.StartToEnd
                val bgTint =
                    when {
                        isPinSwipe -> semantic.warning.copy(alpha = 0.16f)
                        direction == SwipeToDismissBoxValue.EndToStart -> semantic.danger.copy(alpha = 0.16f)
                        else -> Color.Transparent
                    }
                val iconTint = if (isPinSwipe) semantic.warning else semantic.danger
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .clip(RpShapes.card)
                            .background(bgTint)
                            .padding(horizontal = 18.dp),
                    contentAlignment = if (isPinSwipe) Alignment.CenterStart else Alignment.CenterEnd,
                ) {
                    if (direction != SwipeToDismissBoxValue.Settled) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = if (isPinSwipe) Icons.Filled.Star else Icons.Filled.Close,
                                contentDescription = null,
                                tint = iconTint,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text =
                                    when {
                                        isPinSwipe && pinned -> "Desfijar"
                                        isPinSwipe -> "Fijar"
                                        a.online -> "Cerrar"
                                        else -> "Olvidar"
                                    },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = iconTint,
                            )
                        }
                    }
                }
            },
            content = { cardContent(Modifier) },
        )
    } else {
        cardContent(modifier.padding(horizontal = 16.dp))
    }
}

/**
 * Draws a constant-speed 360-degree light beam orbiting the full rounded card perimeter.
 * Uses [PathMeasure] so corners and edges travel smoothly with zero seams or per-frame path allocations.
 */
private fun Modifier.perimeterOrbitBorder(
    clockState: State<Long>,
    accent: Color,
    tipColor: Color,
    baseStrokeColor: Color,
    periodMs: Long,
    preferredFps: Float,
    coreWidthDp: Float,
    haloWidthDp: Float,
    haloAlpha: Float,
    beamFraction: Float,
): Modifier =
    this
        .preferredFrameRate(preferredFps)
        .drawWithCache {
            val cornerPx = RpShapes.cardCornerRadius.toPx()
            val cornerRadius = CornerRadius(cornerPx, cornerPx)
            val baseStroke = Stroke(width = 1.dp.toPx())
            val coreStroke = Stroke(width = coreWidthDp.dp.toPx(), cap = StrokeCap.Round)
            val haloStroke = Stroke(width = haloWidthDp.dp.toPx(), cap = StrokeCap.Round)
            val inset = (coreWidthDp / 2f).dp.toPx()
            val perimeterPath = Path()
            val pathMeasure = PathMeasure()
            val segmentPath = Path()
            if (size.width > inset * 2f && size.height > inset * 2f) {
                perimeterPath.addRoundRect(
                    RoundRect(
                        left = inset,
                        top = inset,
                        right = size.width - inset,
                        bottom = size.height - inset,
                        cornerRadius = cornerRadius,
                    ),
                )
                pathMeasure.setPath(perimeterPath, forceClosed = false)
            }
            val totalLen = pathMeasure.length
            val beamLen = (totalLen * beamFraction).coerceAtLeast(1f)
            val gradientRadius = (beamLen * 0.92f).coerceAtLeast(1f)
            val haloBrush =
                Brush.radialGradient(
                    colors =
                        listOf(
                            accent.copy(alpha = haloAlpha),
                            accent.copy(alpha = haloAlpha * 0.4f),
                            Color.Transparent,
                        ),
                    center = Offset.Zero,
                    radius = gradientRadius,
                )
            val coreBrush =
                Brush.radialGradient(
                    colors =
                        listOf(
                            tipColor,
                            accent.copy(alpha = 0.92f),
                            accent.copy(alpha = 0.35f),
                            Color.Transparent,
                        ),
                    center = Offset.Zero,
                    radius = gradientRadius,
                )
            onDrawWithContent {
                drawContent()
                if (size.minDimension <= 0f || totalLen <= 1f) return@onDrawWithContent
                drawRoundRect(
                    color = baseStrokeColor,
                    cornerRadius = cornerRadius,
                    style = baseStroke,
                )
                val phase = cardOrbitPhase(clockState.value, periodMs)
                val head = phase * totalLen
                val tail = head - beamLen
                segmentPath.reset()
                if (tail >= 0f) {
                    pathMeasure.getSegment(tail, head, segmentPath, startWithMoveTo = true)
                } else {
                    pathMeasure.getSegment(totalLen + tail, totalLen, segmentPath, startWithMoveTo = true)
                    pathMeasure.getSegment(0f, head, segmentPath, startWithMoveTo = true)
                }
                val headPos = pathMeasure.getPosition(head)
                segmentPath.translate(Offset(-headPos.x, -headPos.y))
                translate(left = headPos.x, top = headPos.y) {
                    drawPath(path = segmentPath, brush = haloBrush, style = haloStroke)
                    drawPath(path = segmentPath, brush = coreBrush, style = coreStroke)
                }
            }
        }

@Composable
private fun LivingPulseDot(
    color: Color,
    clockState: State<Long>,
    animated: Boolean,
) {
    Box(
        modifier =
            Modifier
                .size(13.dp)
                .drawBehind {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    if (animated) {
                        val phase = (clockState.value.mod(1_500L)).toFloat() / 1_500f
                        val ringRadius = 3.2.dp.toPx() + phase * 4.dp.toPx()
                        val ringAlpha = ((1f - phase) * 0.65f).coerceIn(0f, 1f)
                        drawCircle(
                            color = color.copy(alpha = ringAlpha),
                            radius = ringRadius,
                            center = center,
                        )
                    }
                    drawCircle(
                        color = color,
                        radius = 3.4.dp.toPx(),
                        center = center,
                    )
                },
    )
}

@Composable
private fun SubagentMiniChipsRow(
    subagents: List<AgentSubagentSummary>,
    redacted: Boolean,
    onClickSubagent: (String) -> Unit,
) {
    val (visible, overflow) = remember(subagents) { selectCardSubagentChips(subagents, maxVisible = 3) }
    if (visible.isEmpty()) return
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current

    BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(top = 2.dp)) {
        val spacing = 6.dp
        val maxChipWidth = ((maxWidth - spacing - 2.dp) / 2f).coerceAtLeast(110.dp)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing),
            verticalArrangement = Arrangement.spacedBy(5.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            visible.forEach { sub ->
                val dotColor =
                    when (sub.status.lowercase()) {
                        "running" -> semantic.working
                        "waiting", "waiting_input" -> semantic.warning
                        "error", "failed" -> semantic.danger
                        "done", "completed" -> semantic.success
                        else -> MaterialTheme.colorScheme.outline
                    }
                val labelText =
                    if (!redacted && !sub.label.isNullOrBlank()) {
                        if (sub.label!!.length > 18) sub.label!! else "${sub.agent} · ${sub.label}"
                    } else {
                        sub.agent
                    }
                Surface(
                    modifier =
                        Modifier
                            .widthIn(max = maxChipWidth)
                            .clip(RpShapes.pill)
                            .clickable { onClickSubagent(sub.taskId) },
                    shape = RpShapes.pill,
                    color = dotColor.copy(alpha = 0.11f),
                    border = BorderStroke(1.dp, dotColor.copy(alpha = 0.30f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(5.5.dp)
                                    .clip(CircleShape)
                                    .background(dotColor),
                        )
                        Text(
                            text = labelText,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (overflow > 0) {
                Surface(
                    shape = RpShapes.pill,
                    color = surfaces.elevatedDeck,
                    border = BorderStroke(1.dp, surfaces.hairline),
                ) {
                    Text(
                        text = "+$overflow",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont, fontSize = 11.sp),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MetadataDotSeparator() {
    Text(
        text = "·",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.75f),
    )
}
