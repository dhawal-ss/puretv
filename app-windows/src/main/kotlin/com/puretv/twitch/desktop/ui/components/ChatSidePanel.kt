package com.puretv.twitch.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.puretv.twitch.desktop.data.DesktopSettingsStore
import com.puretv.twitch.desktop.ui.chat.ChatLayout
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.sidePanelReveal
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.awt.Cursor
import kotlin.math.roundToInt

/**
 * The chat column's width: the saved one, or the one being dragged to. A drag changes only
 * this (and through it the layout, never a recomposition); the width is saved once, when
 * the drag ends, so settings are not rewritten and re-sent to every screen at pointer rate.
 */
@Stable
class ChatWidthState internal constructor(private val store: DesktopSettingsStore) {
    internal var savedDp by mutableFloatStateOf(store.settings.value.desktopChatWidthDp)
    private var dragDp by mutableStateOf<Float?>(null)

    /** The one-time "drag the edge to resize" hint, until it has been seen or the viewer has used the handle. */
    var hintVisible by mutableStateOf(!store.settings.value.desktopChatWidthHintSeen)
        private set

    /** The hint is done with: shown long enough, or the handle was used. Never shown again. */
    fun dismissHint() {
        if (!hintVisible) return
        hintVisible = false
        store.updateSettings { it.copy(desktopChatWidthHintSeen = true) }
    }

    /** The widest the last layout allowed, so a drag stops where the video would get too narrow. */
    internal var maxDp: Float = ChatLayout.MAX_W

    /** The width chat asks for now, in dp. Reading it subscribes. */
    val widthDp: Float get() = dragDp ?: savedDp

    val isDragging: Boolean get() = dragDp != null

    /** Widens chat by [deltaDp] (negative narrows it). */
    fun drag(deltaDp: Float) {
        dismissHint()
        dragDp = ChatLayout.dragTo(widthDp, deltaDp, maxDp)
    }

    /** The drag is over: keep where it ended, snapped to the default when it is close. */
    fun endDrag() {
        val ended = dragDp ?: return
        val kept = ChatLayout.snap(ended)
        savedDp = kept
        dragDp = null
        store.updateSettings { it.copy(desktopChatWidthDp = kept) }
    }

    /** Back to the default width (a double click on the handle). */
    fun reset() {
        dismissHint()
        dragDp = null
        savedDp = ChatLayout.DEFAULT_W
        store.updateSettings { it.copy(desktopChatWidthDp = ChatLayout.DEFAULT_W) }
    }
}

/** The chat width for one screen, following a reset made in Settings too. */
@Composable
fun rememberChatWidth(store: DesktopSettingsStore): ChatWidthState {
    val state = remember(store) { ChatWidthState(store) }
    LaunchedEffect(state) {
        store.settings.map { it.desktopChatWidthDp }.distinctUntilChanged().collect {
            if (!state.isDragging) state.savedDp = it
        }
    }
    return state
}

/**
 * The chat column beside a video, shared by the live, past-video and multi-stream screens.
 *
 * It takes its width in one step (see [PureTvMotion.sidePanelSize]), so the native video
 * beside it resizes once per toggle, while the card inside slides and fades. Open, it is
 * [gap] wide plus chat at [width], never leaving the video less than
 * [ChatLayout.MIN_VIDEO_W]; the gap holds the resize handle. Both the width and the fade are
 * read where they are laid out and drawn, so neither recomposes the screen around it.
 *
 * [content] is composed only while chat can be seen, with the modifier that fades it.
 */
@Composable
fun ChatSidePanel(
    open: Boolean,
    width: ChatWidthState,
    gap: Dp,
    instant: Boolean = false,
    content: @Composable (Modifier) -> Unit,
) {
    val slot = animateFloatAsState(
        targetValue = if (open) 1f else 0f,
        animationSpec = PureTvMotion.sidePanelSize(open, instant),
        label = "chatSlot",
    )
    val reveal = animateFloatAsState(
        targetValue = if (open) 1f else 0f,
        animationSpec = PureTvMotion.sidePanelReveal(open, instant),
        label = "chatReveal",
    )
    val latestOpen = rememberUpdatedState(open)
    // Changes twice per toggle, not on every frame of the fade.
    val composed by remember { derivedStateOf { latestOpen.value || reveal.value > 0f } }
    Row(
        Modifier
            .fillMaxHeight()
            .layout { measurable, constraints ->
                val gapPx = gap.roundToPx()
                val availableDp = (constraints.maxWidth - gapPx).coerceAtLeast(0) / density
                // Only while it is the chat being shown: over the video the limit is the video's.
                if (slot.value > 0f) width.maxDp = ChatLayout.maxWidth(availableDp)
                val w = if (slot.value <= 0f) {
                    0
                } else {
                    gapPx + (ChatLayout.clampWidth(width.widthDp, availableDp) * density).roundToInt()
                }.coerceAtMost(constraints.maxWidth)
                val placeable = measurable.measure(Constraints(w, w, constraints.minHeight, constraints.maxHeight))
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            },
    ) {
        // Drawn above the chat card so the handle's grip area can reach a little into it
        // (never into the video, a native surface that would take the clicks).
        Box(Modifier.width(gap).fillMaxHeight().zIndex(1f)) {
            if (open) {
                ChatResizeHandle(
                    onDrag = width::drag,
                    onDragEnd = width::endDrag,
                    onReset = width::reset,
                    modifier = Modifier.requiredWidth(HANDLE_HIT_WIDTH).offset(x = (HANDLE_HIT_WIDTH - gap) / 2),
                    // In the middle of the gap, not of the wider grip area.
                    gripStart = (gap - GRIP_WIDTH) / 2,
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
            if (composed) content(Modifier.fillMaxSize().sidePanelReveal { reveal.value })
            // First time only: say that the edge can be dragged. It goes after a few seconds
            // of chat being open, or the moment the handle is used.
            if (open && width.hintVisible) {
                LaunchedEffect(Unit) {
                    kotlinx.coroutines.delay(HINT_MS)
                    width.dismissHint()
                }
                val c = PureTvTheme.colors
                Text(
                    tr(Str.ChatWidthHint),
                    style = MaterialTheme.typography.labelMedium,
                    color = c.onPrimaryContainer,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 10.dp, start = 10.dp, end = 10.dp)
                        .clip(PureTvTheme.shapes.pillShape)
                        .background(c.primaryContainer)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/** How long the first-run resize hint stays up. */
private const val HINT_MS = 9_000L

private val HANDLE_HIT_WIDTH = 14.dp
private val GRIP_WIDTH = 4.dp

private val ResizeCursor = PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR))

/**
 * The grip for dragging chat wider or narrower. Dragging toward [growTowardStart] widens it
 * (chat on the right grows to the left); a double click goes back to the default width.
 * [onDrag] gets the change in dp, positive for wider.
 */
@Composable
fun ChatResizeHandle(
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    growTowardStart: Boolean = true,
    /** Where the grip sits from the handle's start; centred when null. */
    gripStart: Dp? = null,
) {
    val c = PureTvTheme.colors
    val latestDrag by rememberUpdatedState(onDrag)
    val latestEnd by rememberUpdatedState(onDragEnd)
    val latestReset by rememberUpdatedState(onReset)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val grip by animateColorAsState(
        if (hovered || dragging) c.primary else c.outlineVariant,
        PureTvMotion.effectsFast(),
        label = "chatGrip",
    )
    Box(
        modifier
            .fillMaxHeight()
            .hoverable(interaction)
            .pointerHoverIcon(ResizeCursor)
            // The player's keys are read at the AWT level; the handle must never take focus from them.
            .focusProperties { canFocus = false }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { latestReset() }) }
            .pointerInput(Unit) {
                val sign = if (growTowardStart) -1f else 1f
                detectHorizontalDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = { dragging = false; latestEnd() },
                    onDragCancel = { dragging = false; latestEnd() },
                ) { change, dx ->
                    change.consume()
                    latestDrag(sign * dx / density)
                }
            },
        contentAlignment = if (gripStart == null) Alignment.Center else Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .padding(start = gripStart ?: 0.dp)
                .size(width = GRIP_WIDTH, height = 40.dp)
                .clip(PureTvTheme.shapes.pillShape)
                .background(grip),
        )
    }
}
