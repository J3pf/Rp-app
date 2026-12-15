package dev.j3pf.rp.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.ui.theme.LocalReducedMotion
import dev.j3pf.rp.ui.theme.RpMotion
import dev.j3pf.rp.ui.theme.rpSurfaces

@Composable
fun SurfaceCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    shape: Shape = RoundedCornerShape(20.dp),
    color: Color = MaterialTheme.colorScheme.rpSurfaces.elevatedDeck,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    tonalElevation: Dp = 0.dp,
    border: BorderStroke? =
        BorderStroke(
            width = 1.dp,
            brush =
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.rpSurfaces.topHighlight,
                        MaterialTheme.colorScheme.rpSurfaces.hairline,
                    ),
                ),
        ),
    content: @Composable ColumnScope.() -> Unit,
) {
    if (onClick != null) {
        val interactionSource = remember { MutableInteractionSource() }
        val isPressed by interactionSource.collectIsPressedAsState()
        val reducedMotion = LocalReducedMotion.current
        val scale by animateFloatAsState(
            targetValue = if (isPressed && !reducedMotion) RpMotion.PRESSED_SCALE else 1.0f,
            animationSpec = RpMotion.springSnappy,
            label = "cardPressScale",
        )
        val cardModifier =
            if (scale != 1.0f) {
                modifier.graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
            } else {
                modifier
            }
        Surface(
            onClick = onClick,
            modifier = cardModifier,
            shape = shape,
            color = color,
            contentColor = contentColor,
            tonalElevation = tonalElevation,
            border = border,
            interactionSource = interactionSource,
            content = { Column(content = content) },
        )
    } else {
        Surface(
            modifier = modifier,
            shape = shape,
            color = color,
            contentColor = contentColor,
            tonalElevation = tonalElevation,
            border = border,
            content = { Column(content = content) },
        )
    }
}
