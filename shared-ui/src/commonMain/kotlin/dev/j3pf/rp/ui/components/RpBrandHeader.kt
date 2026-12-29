package dev.j3pf.rp.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.j3pf.rp.ui.theme.LocalReducedMotion
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSurfaces

/**
 * Living RP brand mark ("Caret + Node" geometry from ic_launcher_foreground.xml).
 * The node breathes with [statusColor] whenever [pulseActive] is true.
 */
@Composable
fun RpBrandMark(
    statusColor: Color,
    pulseActive: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 34.dp,
) {
    val reducedMotion = LocalReducedMotion.current
    val pulseState: State<Float> =
        if (pulseActive && !reducedMotion) {
            val transition = rememberInfiniteTransition(label = "rpBrandNodePulse")
            transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec =
                    infiniteRepeatable(
                        animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                label = "rpBrandNodeAlpha",
            )
        } else {
            rememberUpdatedState(0.35f)
        }

    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val caretColor = MaterialTheme.colorScheme.onSurface
    val caretPath = remember { Path() }

    Surface(
        modifier = modifier.size(size),
        shape = RpShapes.small,
        color = surfaces.activeCard,
        border =
            BorderStroke(
                width = 1.dp,
                brush =
                    Brush.verticalGradient(
                        listOf(
                            statusColor.copy(alpha = if (pulseActive) 0.55f else 0.25f),
                            surfaces.hairline,
                        ),
                    ),
            ),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (this.size.minDimension <= 0f) return@Canvas
            val pulse = pulseState.value
            val sx = this.size.width / 108f
            val sy = this.size.height / 108f
            val scale = minOf(sx, sy)

            // Subtle ambient backdrop tint inside the logo tile
            drawRect(
                brush =
                    Brush.radialGradient(
                        colors =
                            listOf(
                                statusColor.copy(alpha = 0.14f + 0.12f * pulse),
                                Color.Transparent,
                            ),
                        center = Offset(71.5f * sx, 54f * sy),
                        radius = (48f * scale).coerceAtLeast(1f),
                    ),
            )

            // Caret ">" — M33.5,32 L59.5,54 L33.5,76
            caretPath.reset()
            caretPath.moveTo(30f * sx, 31f * sy)
            caretPath.lineTo(56f * sx, 54f * sy)
            caretPath.lineTo(30f * sx, 77f * sy)
            drawPath(
                path = caretPath,
                color = caretColor,
                style =
                    Stroke(
                        width = 10.5f * scale,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
            )

            // Living node halo + solid node "●" at (73, 54)
            val nodeCenter = Offset(73f * sx, 54f * sy)
            val haloRadius = ((15f + 8f * pulse) * scale).coerceAtLeast(1f)
            drawCircle(
                brush =
                    Brush.radialGradient(
                        colors =
                            listOf(
                                statusColor.copy(alpha = 0.48f * (0.4f + 0.6f * pulse)),
                                Color.Transparent,
                            ),
                        center = nodeCenter,
                        radius = haloRadius,
                    ),
                radius = haloRadius,
                center = nodeCenter,
            )
            drawCircle(
                color = statusColor,
                radius = 8.5f * scale,
                center = nodeCenter,
            )
        }
    }
}

/**
 * Branded top bar for the primary Agents dashboard: living `> ●` logo + RemotePi wordmark + live pill.
 */
@Composable
fun RpBrandHeader(
    statusColor: Color,
    pulseActive: Boolean,
    liveBadgeText: String?,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
) {
    val mono = LocalRpMonoFontFamily.current
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f),
        ) {
            RpBrandMark(
                statusColor = statusColor,
                pulseActive = pulseActive,
            )
            Text(
                text =
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface)) {
                            append("Remote")
                        }
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary)) {
                            append("Pi")
                        }
                    },
                style =
                    MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.5).sp,
                    ),
                maxLines = 1,
            )
            if (!liveBadgeText.isNullOrBlank()) {
                Surface(
                    shape = RpShapes.pill,
                    color = statusColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.36f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(statusColor),
                        )
                        Text(
                            text = liveBadgeText,
                            style =
                                MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = mono,
                                    fontSize = 10.5.sp,
                                ),
                            fontWeight = FontWeight.SemiBold,
                            color = statusColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        if (trailing != null) {
            trailing()
        }
    }
}
