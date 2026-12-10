package dev.j3pf.rp.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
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
    shape: Shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    containerColor: Color = BottomSheetDefaults.ContainerColor,
    dragHandle: @Composable (() -> Unit)? = { BottomSheetDefaults.DragHandle() },
    content: @Composable ColumnScope.() -> Unit,
) {
    val dragOffsetY = remember { Animatable(0f) }
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissDistancePx = with(density) { 110.dp.toPx() }
    var sheetHeightPx by remember { mutableFloatStateOf(with(density) { 480.dp.toPx() }) }

    fun settleOrDismiss(velocityY: Float) {
        if (dragOffsetY.value <= 0f) return
        coroutineScope.launch {
            if (shouldDismissRpSheetDrag(dragOffsetY.value, velocityY, dismissDistancePx)) {
                dragOffsetY.animateTo(
                    targetValue = sheetHeightPx,
                    animationSpec = tween(durationMillis = 160),
                )
                onDismissRequest()
            } else {
                dragOffsetY.animateTo(
                    targetValue = 0f,
                    animationSpec =
                        spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                )
            }
        }
    }

    val dragState =
        rememberDraggableState { delta ->
            val next = clampRpSheetDragOffset(dragOffsetY.value, delta)
            if (next != dragOffsetY.value) {
                coroutineScope.launch { dragOffsetY.snapTo(next) }
            }
        }

    val nestedScrollConnection =
        remember(dismissDistancePx) {
            object : NestedScrollConnection {
                override fun onPreScroll(
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    // If the sheet is already pulled down and user drags back up, consume first.
                    if (available.y < 0f && dragOffsetY.value > 0f) {
                        val current = dragOffsetY.value
                        val next = clampRpSheetDragOffset(current, available.y)
                        val consumedY = next - current
                        coroutineScope.launch { dragOffsetY.snapTo(next) }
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
                    if (source == NestedScrollSource.UserInput && available.y > 0f) {
                        val current = dragOffsetY.value
                        val next = clampRpSheetDragOffset(current, available.y)
                        val consumedY = next - current
                        if (consumedY != 0f) {
                            coroutineScope.launch { dragOffsetY.snapTo(next) }
                            return Offset(0f, consumedY)
                        }
                    }
                    return Offset.Zero
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (dragOffsetY.value > 0f) {
                        settleOrDismiss(available.y)
                        return available
                    }
                    return Velocity.Zero
                }

                override suspend fun onPostFling(
                    consumed: Velocity,
                    available: Velocity,
                ): Velocity {
                    if (dragOffsetY.value > 0f) {
                        settleOrDismiss(available.y)
                        return available
                    }
                    return Velocity.Zero
                }
            }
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
                .nestedScroll(nestedScrollConnection)
                .draggable(
                    state = dragState,
                    orientation = Orientation.Vertical,
                    onDragStopped = { velocity -> settleOrDismiss(velocity) },
                ),
        content = content,
    )
}
