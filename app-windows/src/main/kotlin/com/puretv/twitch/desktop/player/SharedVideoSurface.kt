package com.puretv.twitch.desktop.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.onGloballyPositioned
import java.awt.Color
import java.awt.Component
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.HierarchyBoundsAdapter
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseMotionAdapter
import javax.swing.JLayeredPane
import javax.swing.JPanel
import javax.swing.RootPaneContainer
import javax.swing.SwingUtilities
import androidx.compose.ui.graphics.Color as ComposeColor

/**
 * One video surface that can be shown in more than one place of a window: the stream screen
 * and the mini player docked in the corner (see LivePlayerHost).
 *
 * A player draws into the native window of one Canvas. Giving a new place a new Canvas means
 * a new native window, and libVLC only binds its window when a stream starts, so the stream
 * had to start again: a second or two of black and buffering every time the viewer left the
 * stream or came back to it. Here the Canvas outlives the places that show it and is moved
 * between them with [java.awt.Container.setComponentZOrder], which AWT documents as keeping
 * a component's native peer when the old and new parents share a native window, as every
 * place in one PureTV window does. The player never notices: same window handle, same stream.
 *
 * Between one place letting go and the next taking it (a frame or two while Compose swaps
 * screens) the Canvas waits in a parking panel off the edge of the window, so it is never
 * removed and never seen. If the move cannot keep the peer after all (the window has no
 * layered pane, or the native window went away), the Canvas is replaced by a fresh one and
 * [onReplaced] lets the owner start the stream again on it: the old cost, never a black screen.
 *
 * [keepWhenFree] says whether a Canvas nobody shows should be parked (a stream still plays)
 * or let go. UI thread only.
 */
class SharedVideoSurface(private val player: DesktopPlayer) {
    /** Whether a Canvas nobody shows waits for the next place (a stream still plays) or goes. */
    var keepWhenFree: () -> Boolean = { false }

    /** Called when the Canvas had to be replaced while a stream was using it. */
    var onReplaced: () -> Unit = {}

    private var canvas: VideoCanvas? = null
    // The Canvas lost its native window under a stream (see [claim]).
    private var lost = false
    private var owner: SurfaceSlot? = null
    // A place that asked for the surface before it was on screen; it takes it once it is.
    private var waiting: SurfaceSlot? = null
    private var parking: JPanel? = null

    private val attach = HierarchyListener { e ->
        val c = e.component
        if (e.changeFlags and HierarchyEvent.DISPLAYABILITY_CHANGED.toLong() != 0L && c.isDisplayable) player.attachToPanel(c)
    }

    // One set of listeners on the Canvas, passing input on to whichever place shows it.
    private var lastX = Int.MIN_VALUE
    private var lastY = Int.MIN_VALUE
    private val motion = object : MouseMotionAdapter() {
        override fun mouseMoved(e: MouseEvent) = report(e)
        override fun mouseDragged(e: MouseEvent) = report(e)
        private fun report(e: MouseEvent) {
            // Screen coordinates: a Canvas resized under a still pointer is not a move (see VlcPlayerView).
            if (e.xOnScreen == lastX && e.yOnScreen == lastY) return
            lastX = e.xOnScreen
            lastY = e.yOnScreen
            owner?.onActivity?.invoke()
        }
    }
    private val clicks = object : MouseAdapter() {
        override fun mousePressed(e: MouseEvent) {
            owner?.onClick?.invoke()
        }
    }
    private var clicksOn = false

    /** [slot] shows the surface from now on. If it is not on screen yet, it takes it once it is. */
    internal fun claim(slot: SurfaceSlot) {
        if (!slot.isDisplayable) {
            waiting = slot
            return
        }
        if (waiting === slot) waiting = null
        val c = liveCanvas() ?: newCanvas()
        owner = slot
        when {
            c.parent === slot -> Unit
            // A Canvas that never had a window: added the ordinary way, and attached once it has one.
            c.parent == null -> slot.add(c)
            // Same native window: moved without losing it (see the class comment).
            else -> slot.setComponentZOrder(c, 0)
        }
        // The empty parking panel shrinks to nothing, so it never covers anything.
        parking?.takeIf { it.componentCount == 0 }?.setBounds(-1, -1, 0, 0)
        placedAt = null
        relocate(slot)
        updateClicks()
        // A past broadcast may have had the player meanwhile; for the same Canvas this is a no-op.
        if (c.isDisplayable) player.attachToPanel(c)
        slot.repaint()
        // The place may still be settling (Compose positions it after the frame): look again then.
        SwingUtilities.invokeLater { relocate(slot) }
    }

    // Where the Canvas's native window was last put, relative to the native window it lives in.
    private var placedAt: java.awt.Point? = null

    /**
     * Puts the Canvas's native window exactly over [slot], wherever the slot is now.
     *
     * AWT places a native child inside lightweight panels by adding up the panels' offsets,
     * but only when the child itself is moved or resized: when a panel above it moves, the
     * native window stays where it was. The mini player's card does move under it (it grew
     * upwards as its bar eased in, and moves with the window's corner), which left the video
     * a bar's height low, over the bar. So the slot reports every move of itself and its
     * ancestors here, and the Canvas follows.
     */
    internal fun relocate(slot: SurfaceSlot) {
        if (owner !== slot) return
        val c = canvas ?: return
        if (c.parent !== slot || !c.isDisplayable || !slot.isDisplayable) return
        val origin = SurfacePlacement.nativeOrigin(slot) { it.isLightweight }
        when (SurfacePlacement.step(placedAt, origin, c.bounds, slot.width, slot.height)) {
            SurfacePlacement.Step.NONE -> return
            SurfacePlacement.Step.RESHAPE -> c.setBounds(0, 0, slot.width, slot.height)
            SurfacePlacement.Step.NUDGE -> {
                // Same bounds inside the slot: AWT would skip the native call, so step aside
                // one pixel and back. Both land before anything is painted.
                c.setLocation(0, 1)
                c.setBounds(0, 0, slot.width, slot.height)
            }
        }
        placedAt = origin
    }

    /** [slot] no longer shows the surface (it is leaving the screen). */
    internal fun release(slot: SurfaceSlot) {
        if (waiting === slot) waiting = null
        if (owner !== slot) return
        owner = null
        placedAt = null
        updateClicks()
        val c = canvas ?: return
        if (!keepWhenFree()) {
            discard()
            return
        }
        val park = parkingFor(slot) ?: return // nowhere to wait: it goes with the slot, and the next place starts again
        if (c.parent !== park) {
            park.setBounds(-c.width - PARK_MARGIN, -c.height - PARK_MARGIN, c.width.coerceAtLeast(2), c.height.coerceAtLeast(2))
            park.setComponentZOrder(c, 0)
        }
    }

    /** A slot that asked before it was on screen is on screen now. */
    internal fun shown(slot: SurfaceSlot) {
        if (waiting === slot) claim(slot)
    }

    internal fun slotWantsClicks() = updateClicks()

    /** Lets go of the Canvas if nobody shows it, e.g. the stream ended while it was parked. */
    fun discardIfFree() {
        if (owner == null) discard()
    }

    /** The window is closing: everything goes. */
    fun dispose() {
        waiting = null
        owner = null
        discard()
        parking?.let { p -> p.parent?.remove(p) }
        parking = null
    }

    private fun discard() {
        val c = canvas ?: return
        canvas = null
        lost = false
        c.removeHierarchyListener(attach)
        c.removeMouseMotionListener(motion)
        if (clicksOn) c.removeMouseListener(clicks)
        clicksOn = false
        // Removing it ends its native window, and removeNotify detaches the player first.
        c.parent?.remove(c)
    }

    /** The Canvas if it still has its native window, or never had one; a lost one is dropped. */
    private fun liveCanvas(): VideoCanvas? {
        val c = canvas ?: return null
        if (!lost) return c
        // Its window went with an old place (the move could not keep it). A Canvas that gets a
        // new window keeps its identity, and the players skip re-binding a Canvas they know,
        // so they would keep drawing into the dead window: start over with a fresh one.
        discard()
        replacedPending = true
        return null
    }

    private var replacedPending = false

    private fun newCanvas(): VideoCanvas {
        var made: VideoCanvas? = null
        val c = VideoCanvas(onRemove = {
            player.detachFromPanel()
            // Only a Canvas still in use counts as lost; one being let go on purpose does not.
            if (canvas === made) lost = true
        })
        made = c
        c.addHierarchyListener(attach)
        c.addMouseMotionListener(motion)
        canvas = c
        if (replacedPending) {
            replacedPending = false
            // Once it is attached: started on the next UI turn, after the add below.
            SwingUtilities.invokeLater { if (canvas === c) onReplaced() }
        }
        return c
    }

    private fun updateClicks() {
        val c = canvas ?: return
        // Only while the place wants clicks: a heavyweight with a mouse listener keeps every
        // click for itself, as VlcPlayerView does.
        val want = owner?.onClick != null
        if (want == clicksOn) return
        clicksOn = want
        if (want) c.addMouseListener(clicks) else c.removeMouseListener(clicks)
    }

    /** A panel off the edge of [slot]'s window, in the same native window, for the Canvas to wait in. */
    private fun parkingFor(slot: SurfaceSlot): JPanel? {
        parking?.takeIf { it.isDisplayable }?.let { return it }
        val window = SwingUtilities.getWindowAncestor(slot) ?: return null
        val layers = (window as? RootPaneContainer)?.layeredPane ?: return null
        if (!layers.isDisplayable) return null
        val p = JPanel(null).apply {
            isOpaque = false
            isFocusable = false
            background = Color.BLACK
        }
        // Under the window's content: it is off the edge anyway, but never above anything.
        layers.add(p, (JLayeredPane.FRAME_CONTENT_LAYER - 1) as Any)
        parking = p
        return p.takeIf { it.isDisplayable }
    }

    private companion object {
        const val PARK_MARGIN = 64
    }
}

/**
 * A place the shared Canvas can be shown in: a black panel that sizes the Canvas to itself.
 * No layout manager, because moving a component in with setComponentZOrder does not tell one.
 */
internal class SurfaceSlot(private val surface: SharedVideoSurface) : JPanel(null) {
    var onActivity: (() -> Unit)? = null
    var onClick: (() -> Unit)? = null

    // As in VlcPlayerView: SwingPanel wraps this in a panel of its own that sizes this one a
    // frame late, showing Swing's light grey in between. Follow it in the same pass. A move
    // of that panel moves the video too (see [SharedVideoSurface.relocate]).
    private val followParent = object : ComponentAdapter() {
        override fun componentResized(e: ComponentEvent) {
            val p = e.component
            if (width != p.width || height != p.height) setBounds(0, 0, p.width, p.height)
            follow()
        }

        override fun componentMoved(e: ComponentEvent) = follow()
    }

    // This panel moving, and any panel above it moving (Compose places its interop panels
    // after layout, and the mini player's card moves with the window's corner).
    private val followSelf = object : ComponentAdapter() {
        override fun componentMoved(e: ComponentEvent) = follow()
        override fun componentResized(e: ComponentEvent) = follow()
    }
    private val followAncestors = object : HierarchyBoundsAdapter() {
        override fun ancestorMoved(e: HierarchyEvent) = follow()
        override fun ancestorResized(e: HierarchyEvent) = follow()
    }

    init {
        background = Color.BLACK
        // Neither this panel nor the Canvas may take the keyboard (see VlcPlayerView).
        isFocusable = false
        addComponentListener(followSelf)
        addHierarchyBoundsListener(followAncestors)
    }

    /** Puts the video back over this panel wherever it is now. */
    fun follow() = surface.relocate(this)

    override fun addNotify() {
        super.addNotify()
        parent?.let {
            it.removeComponentListener(followParent)
            it.addComponentListener(followParent)
        }
        var p: java.awt.Container? = parent
        while (p != null && p !is javax.swing.JRootPane && p !is Window) {
            p.background = Color.BLACK
            p = p.parent
        }
        // Not during addNotify itself: moving a component in while AWT is still adding this one.
        SwingUtilities.invokeLater { surface.shown(this) }
    }

    override fun removeNotify() {
        parent?.removeComponentListener(followParent)
        super.removeNotify()
    }

    @Deprecated("AWT's own deprecation; overridden so the Canvas follows every size change at once")
    override fun reshape(x: Int, y: Int, w: Int, h: Int) {
        @Suppress("DEPRECATION")
        super.reshape(x, y, w, h)
        follow()
    }

    override fun doLayout() = follow()
}

/**
 * Shows [surface]'s video here, like [VlcPlayerView] does for a Canvas of its own. When this
 * leaves the screen the video is not torn down: the next place to show [surface] takes it as
 * it is, still playing.
 */
@Composable
fun SharedVideoView(
    surface: SharedVideoSurface,
    modifier: Modifier = Modifier,
    onUserActivity: () -> Unit = {},
    onClick: (() -> Unit)? = null,
) {
    val slot = remember(surface) { SurfaceSlot(surface) }
    val activity by rememberUpdatedState(onUserActivity)
    val click by rememberUpdatedState(onClick)
    val wantsClicks = onClick != null
    SideEffect {
        slot.onActivity = { activity() }
        slot.onClick = if (wantsClicks) ({ click?.invoke() }) else null
        surface.slotWantsClicks()
    }
    SwingPanel(
        // Black, never SwingPanel's default white (see VlcPlayerView).
        background = ComposeColor.Black,
        modifier = modifier
            .focusProperties { canFocus = false }
            // Compose moves the panel after the frame: put the video over it once it has.
            .onGloballyPositioned { SwingUtilities.invokeLater(slot::follow) },
        factory = { slot },
    )
    // After SwingPanel, so that leaving the screen parks the Canvas before anything else of
    // this view goes. SwingPanel only takes its panel off the window after the frame, so the
    // Canvas is out of it by then.
    DisposableEffect(surface, slot) {
        surface.claim(slot)
        onDispose { surface.release(slot) }
    }
}

/** Whether a text field of [window] has the keyboard (Compose keeps an input method session for it). */
fun textEntryActive(window: Window?): Boolean {
    val owner: Component = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner ?: return false
    if (window != null && SwingUtilities.getWindowAncestor(owner) !== window && owner !== window) return false
    var c: Component? = owner
    while (c != null) {
        if (c is javax.swing.text.JTextComponent) return true
        // Compose's window content asks for input method requests only while a text field is focused.
        if (c.inputMethodRequests != null) return true
        c = c.parent
    }
    return false
}

/**
 * Where the shared Canvas's native window belongs, worked out the way AWT does it (see
 * [SharedVideoSurface.relocate]), apart from Swing so it can be tested.
 */
internal object SurfacePlacement {
    enum class Step {
        /** Already in place. */
        NONE,

        /** Its size in the slot changed: setting the bounds moves the native window too. */
        RESHAPE,

        /** Same size, but the panels above it moved: AWT needs a nudge to move it. */
        NUDGE,
    }

    /**
     * The offset of [slot] in its native window: its own position plus that of every
     * [lightweight] container above it, up to the first native one. This is what AWT adds
     * to a native child's bounds when it places it.
     */
    fun nativeOrigin(slot: Component, lightweight: (Component) -> Boolean): java.awt.Point {
        var x = 0
        var y = 0
        var c: Component? = slot
        while (c != null && c !is Window && lightweight(c)) {
            x += c.x
            y += c.y
            c = c.parent
        }
        return java.awt.Point(x, y)
    }

    /**
     * What it takes to put a Canvas with [canvasBounds] (in the slot) over a slot of
     * [slotWidth] x [slotHeight] at [origin], when it was last placed at [placedAt] (null:
     * never, or not since it moved in).
     */
    fun step(placedAt: java.awt.Point?, origin: java.awt.Point, canvasBounds: java.awt.Rectangle, slotWidth: Int, slotHeight: Int): Step {
        val fits = canvasBounds == java.awt.Rectangle(0, 0, slotWidth, slotHeight)
        return when {
            !fits -> Step.RESHAPE
            placedAt != origin -> Step.NUDGE
            else -> Step.NONE
        }
    }
}
