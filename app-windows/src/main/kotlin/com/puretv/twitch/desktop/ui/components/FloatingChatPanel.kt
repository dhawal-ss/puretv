package com.puretv.twitch.desktop.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.ChatOverlayBounds
import com.puretv.twitch.desktop.ui.DoubleClickDetector
import com.puretv.twitch.desktop.ui.chat.ChatLayout
import com.puretv.twitch.desktop.ui.chat.ChatLayout.Grip
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import java.awt.Cursor
import java.awt.Rectangle
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** Only the grips handle drags. Messages, tabs, sliders and the composer keep their normal input. */
@Composable
internal fun FloatingChatPanel(
    saved: ChatOverlayBounds?,
    initialWidth: Float,
    onSave: (ChatOverlayBounds?) -> Unit,
    onInteraction: (Boolean) -> Unit,
    opacity: Float,
    reveal: State<Float>,
    keepHeader: Boolean,
    adjustingOpacity: Boolean,
    content: @Composable (Boolean, Modifier) -> Unit,
) {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var headerShown by remember { mutableStateOf(true) }
    val save by rememberUpdatedState(onSave)
    val interactionChanged by rememberUpdatedState(onInteraction)
    DisposableEffect(Unit) { onDispose { interactionChanged(false) } }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth.value.roundToInt()
        val h = maxHeight.value.roundToInt()
        if (w <= 0 || h <= 0) return@BoxWithConstraints
        val start = remember(w, h, saved, initialWidth) { ChatLayout.overlayRect(w, h, saved, initialWidth) }
        var preview by remember(start) { mutableStateOf<Rectangle?>(null) }
        var active by remember(start) { mutableStateOf<Grip?>(null) }
        val interacting = hovered || active != null
        LaunchedEffect(interacting) { interactionChanged(interacting) }
        LaunchedEffect(interacting, keepHeader) {
            if (!interacting && !keepHeader) delay(1_500)
            headerShown = interacting || keepHeader
        }
        val fill = animateFloatAsState(
            targetValue = if (!adjustingOpacity && (interacting || keepHeader)) maxOf(opacity, 0.85f) else opacity,
            animationSpec = PureTvMotion.effects(),
            label = "overlayChatFill",
        )
        Box(
            Modifier.layout { measurable, constraints ->
                // Only layout reads the moving rectangle. New settings are published on release.
                val r = preview ?: start
                val width = r.width.dp.roundToPx().coerceAtMost(constraints.maxWidth)
                val height = r.height.dp.roundToPx().coerceAtMost(constraints.maxHeight)
                val panel = measurable.measure(Constraints.fixed(width, height))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    panel.place(
                        r.x.dp.roundToPx().coerceAtMost(constraints.maxWidth - width),
                        r.y.dp.roundToPx().coerceAtMost(constraints.maxHeight - height),
                    )
                }
            }
                .graphicsLayer { alpha = reveal.value }
                .hoverable(interaction)
                .clip(RoundedCornerShape(20.dp))
                .drawBehind { drawRect(c.surfaceContainer.copy(alpha = fill.value.coerceAtLeast(2f / 255f))) },
        ) {
            content(headerShown, Modifier.fillMaxSize().padding(start = 8.dp, end = 8.dp, top = 26.dp, bottom = 10.dp))
            for (grip in Grip.entries) {
                val alignment = when (grip) {
                    Grip.MOVE, Grip.TOP -> Alignment.TopCenter
                    Grip.BOTTOM -> Alignment.BottomCenter
                    Grip.LEFT -> Alignment.CenterStart
                    Grip.RIGHT -> Alignment.CenterEnd
                    Grip.TOP_LEFT -> Alignment.TopStart
                    Grip.TOP_RIGHT -> Alignment.TopEnd
                    Grip.BOTTOM_LEFT -> Alignment.BottomStart
                    Grip.BOTTOM_RIGHT -> Alignment.BottomEnd
                }
                val area = when {
                    grip == Grip.MOVE -> Modifier.padding(horizontal = 20.dp, vertical = 5.dp).fillMaxWidth().height(22.dp)
                    grip.horizontal == 0 -> Modifier.fillMaxWidth().height(6.dp)
                    grip.vertical == 0 -> Modifier.fillMaxHeight().width(7.dp)
                    else -> Modifier.size(19.dp)
                }
                val handle = Modifier.align(alignment).then(area).chatGrip(grip, w, h, start) { action, dx, dy ->
                    when (action) {
                        Action.DRAG -> {
                            active = grip
                            preview = ChatLayout.dragOverlay(w, h, start, grip, dx, dy)
                        }
                        Action.RELEASE -> {
                            // Keep the last preview until the persisted bounds reach this composition.
                            // A new start rectangle clears it without a one-frame jump on release.
                            val result = preview
                            if (result != null && result != start) {
                                save(ChatLayout.saveOverlay(w, h, result, saved, grip))
                            } else {
                                preview = null
                            }
                            active = null
                        }
                        Action.RESET -> save(null)
                    }
                }
                if (grip == Grip.MOVE) {
                    val hint = tr(Str.ChatOverlayGrip)
                    PlayerTooltip(hint, modifier = Modifier.align(alignment)) {
                        Box(handle.semantics { contentDescription = hint }, contentAlignment = Alignment.Center) {
                            Box(Modifier.size(48.dp, 4.dp).background(
                                if (active == grip) c.primary else c.onSurfaceVariant.copy(alpha = if (interacting) 0.9f else 0.4f),
                                PureTvTheme.shapes.pillShape,
                            ))
                        }
                    }
                } else {
                    Box(handle) {
                        if (grip == Grip.BOTTOM_RIGHT && interacting) {
                            Box(Modifier.fillMaxSize().drawBehind {
                                val edge = 14.dp.toPx()
                                for (i in 0..1) {
                                    val inset = (3 + i * 5).dp.toPx()
                                    drawLine(c.onSurfaceVariant, Offset(inset, edge), Offset(edge, inset), 1.5.dp.toPx())
                                }
                            })
                        }
                        if (grip == Grip.BOTTOM && interacting) {
                            Box(Modifier.align(Alignment.TopCenter).size(32.dp, 3.dp).background(c.outlineVariant, PureTvTheme.shapes.pillShape))
                        }
                    }
                }
            }
        }
    }
}

private enum class Action { DRAG, RELEASE, RESET }

@Composable
private fun Modifier.chatGrip(
    grip: Grip,
    w: Int,
    h: Int,
    start: Rectangle,
    onAction: (Action, Int, Int) -> Unit,
): Modifier {
    val icon = remember(grip) {
        PointerIcon(Cursor(when (grip) {
            Grip.MOVE -> Cursor.MOVE_CURSOR
            Grip.LEFT, Grip.RIGHT -> Cursor.E_RESIZE_CURSOR
            Grip.TOP, Grip.BOTTOM -> Cursor.N_RESIZE_CURSOR
            Grip.TOP_LEFT, Grip.BOTTOM_RIGHT -> Cursor.NW_RESIZE_CURSOR
            Grip.TOP_RIGHT, Grip.BOTTOM_LEFT -> Cursor.NE_RESIZE_CURSOR
        }))
    }
    val action by rememberUpdatedState(onAction)
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return onGloballyPositioned { coords[0] = it }
        .pointerHoverIcon(icon)
        .pointerInput(grip, w, h, start) {
            val clicks = DoubleClickDetector(viewConfiguration.doubleTapTimeoutMillis)
            awaitEachGesture {
                val down = awaitFirstDown()
                if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                val anchor = coords[0] ?: return@awaitEachGesture
                // A moving handle's local coordinates change beneath the pointer.
                // Measure every delta in the stationary video window instead.
                val origin = anchor.positionInWindow() + down.position
                down.consume()
                var dragging = false
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        change.consume()
                        if (!dragging && clicks.click(change.uptimeMillis)) action(Action.RESET, 0, 0)
                        break
                    }
                    val current = coords[0]?.takeIf { it.isAttached } ?: break
                    val delta = current.positionInWindow() + change.position - origin
                    if (!dragging && delta.getDistance() < viewConfiguration.touchSlop) continue
                    dragging = true
                    change.consume()
                    action(Action.DRAG, (delta.x / density).roundToInt(), (delta.y / density).roundToInt())
                }
                if (dragging) action(Action.RELEASE, 0, 0)
            }
        }
}
