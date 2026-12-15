package dev.j3pf.rp.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSurfaces
import kotlinx.coroutines.launch

/**
 * Clamps vertical drag offsets for modal sheets strictly downward (`>= 0f`).
 * Upward drags and flings are absorbed at `0f` so Compose Material 3 `1.4.0`
 * `AnchoredDraggable` cannot enter an upward-overshoot oscillation loop.
 */
internal fun clampRpSheetDragOffset(
    currentOffsetPx: Float,
    deltaPx: Float,
): Float = (currentOffsetPx + deltaPx).coerceAtLeast(0f)

/**
 * Decides whether a released downward sheet drag should dismiss the sheet
 * based on distance (`>= dismissDistancePx`) or downward fling velocity.
 */
internal fun shouldDismissRpSheetDrag(
    offsetPx: Float,
    velocityPxPerSec: Float,
    dismissDistancePx: Float,
    dismissVelocityPxPerSec: Float = 900f,
): Boolean = offsetPx >= dismissDistancePx || (offsetPx > 0f && velocityPxPerSec >= dismissVelocityPxPerSec)

/**
 * Coordinates downward-only sheet drag and nested-scroll fling settlement so `onPreFling`
 * awaits/guards dismissal and a subsequent `onPostFling` never fires a second settle that
 * cancels an in-flight dismiss animation or double-invokes `onDismissRequest`.
 */
internal class RpSheetDragController(
    private val dismissDistancePx: Float,
    private val getOffsetPx: () -> Float,
    private val snapTo: (Float) -> Unit,
    private val animateTo: suspend (targetPx: Float, dismiss: Boolean) -> Unit,
    private val getSheetHeightPx: () -> Float,
    private val onDismissRequest: () -> Unit,
) {
    private var settling: Boolean = false
    private var dismissed: Boolean = false

    fun onDragDelta(deltaY: Float): Float {
        if (dismissed) return 0f
        val current = getOffsetPx()
        val next = clampRpSheetDragOffset(current, deltaY)
        val consumedY = next - current
        if (consumedY != 0f) {
            snapTo(next)
        }
        return consumedY
    }

    suspend fun settleOrDismiss(velocityY: Float) {
        if (settling || dismissed || getOffsetPx() <= 0f) return
        settling = true
        try {
            if (shouldDismissRpSheetDrag(getOffsetPx(), velocityY, dismissDistancePx)) {
                animateTo(getSheetHeightPx(), true)
                dismissed = true
                onDismissRequest()
            } else {
                animateTo(0f, false)
            }
        } finally {
            settling = false
        }
    }

    fun asNestedScrollConnection(): NestedScrollConnection =
        object : NestedScrollConnection {
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                // If the sheet is already pulled down and user drags back up, consume first.
                if (!dismissed && available.y < 0f && getOffsetPx() > 0f) {
                    val consumedY = onDragDelta(available.y)
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                // Only capture downward user drag left over after inner scroll hits top.
                if (!dismissed && source == NestedScrollSource.UserInput && available.y > 0f) {
                    val consumedY = onDragDelta(available.y)
                    if (consumedY != 0f) {
                        return Offset(0f, consumedY)
                    }
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!settling && !dismissed && getOffsetPx() > 0f) {
                    settleOrDismiss(available.y)
                    return available
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(
                consumed: Velocity,
                available: Velocity,
            ): Velocity {
                if (!settling && !dismissed && getOffsetPx() > 0f) {
                    settleOrDismiss(available.y)
                    return available
                }
                return Velocity.Zero
            }
        }
}

@Composable
private fun RpSheetDragHandle(modifier: Modifier = Modifier) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val pillColor =
        if (isDark) {
            surfaces.topHighlight.copy(alpha = 0.28f)
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.30f)
        }
    Box(
        modifier = modifier.padding(top = 12.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RpShapes.pill)
                    .background(pillColor),
        )
    }
}

/**
 * Shared `ModalBottomSheet` wrapper that disables Material 3's internal vertical
 * sheet gestures (`sheetGesturesEnabled = false`) and replaces them with a
 * downward-only clamped drag + nested-scroll handoff.
 *
 * - Dragging or flinging upward never moves or bounces the sheet.
 * - Dragging downward on the sheet header/handle or pulling down past the top of
 *   an inner scrollable list smoothly translates the sheet downward and either
 *   dismisses it or settles cleanly back to `0f` with `Spring.DampingRatioNoBouncy`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RpModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    shape: Shape = RpShapes.sheet,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    dragHandle: @Composable (() -> Unit)? = { RpSheetDragHandle() },
    content: @Composable ColumnScope.() -> Unit,
) {
    val topHighlight = MaterialTheme.colorScheme.rpSurfaces.topHighlight
    val dragOffsetY = remember { Animatable(0f) }
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissDistancePx = with(density) { 110.dp.toPx() }
    var sheetHeightPx by remember { mutableFloatStateOf(with(density) { 480.dp.toPx() }) }
    val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)

    val dragController =
        remember(dismissDistancePx) {
            RpSheetDragController(
                dismissDistancePx = dismissDistancePx,
                getOffsetPx = { dragOffsetY.value },
                snapTo = { next -> coroutineScope.launch { dragOffsetY.snapTo(next) } },
                animateTo = { targetPx, dismiss ->
                    if (dismiss) {
                        dragOffsetY.animateTo(
                            targetValue = targetPx,
                            animationSpec = tween(durationMillis = 160),
                        )
                    } else {
                        dragOffsetY.animateTo(
                            targetValue = targetPx,
                            animationSpec =
                                spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow,
                                ),
                        )
                    }
                },
                getSheetHeightPx = { sheetHeightPx },
                onDismissRequest = { currentOnDismissRequest() },
            )
        }

    val dragState =
        rememberDraggableState { delta ->
            dragController.onDragDelta(delta)
        }

    val nestedScrollConnection =
        remember(dragController) {
            dragController.asNestedScrollConnection()
        }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        sheetGesturesEnabled = false,
        shape = shape,
        containerColor = containerColor,
        dragHandle = dragHandle,
        modifier =
            modifier
                .onSizeChanged { size ->
                    if (size.height > 0) sheetHeightPx = size.height.toFloat()
                }.graphicsLayer { translationY = dragOffsetY.value }
                .drawWithContent {
                    drawContent()
                    val inset = 24.dp.toPx()
                    if (size.width > inset * 2f && size.height > 0f) {
                        val y = 0.5.dp.toPx()
                        drawLine(
                            brush =
                                Brush.horizontalGradient(
                                    colors =
                                        listOf(
                                            Color.Transparent,
                                            topHighlight,
                                            Color.Transparent,
                                        ),
                                    startX = inset,
                                    endX = size.width - inset,
                                ),
                            start = Offset(inset, y),
                            end = Offset(size.width - inset, y),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }
                }.nestedScroll(nestedScrollConnection)
                .draggable(
                    state = dragState,
                    orientation = Orientation.Vertical,
                    onDragStopped = { velocity ->
                        coroutineScope.launch { dragController.settleOrDismiss(velocity) }
                    },
                ),
        content = content,
    )
}
