package com.puretv.twitch.desktop.player

import androidx.compose.ui.focus.focusProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color as ComposeColor
import java.awt.BorderLayout
import java.awt.Color
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseMotionAdapter
import javax.swing.JPanel
import javax.swing.SwingUtilities

/**
 * SECTION 08.4 [CRITICAL] — bridges VLCJ's AWT-based video surface into
 * Compose Desktop via `SwingPanel`.
 *
 * WHY A BRIDGE IS NEEDED: Compose Desktop renders through Skia, not AWT/Swing
 * — but `libvlc`'s embedded video output needs a native window handle, which
 * only AWT/Swing components expose on the JVM. `SwingPanel` punches a "hole"
 * in the Compose layer for an arbitrary `java.awt.Component`.
 *
 * WHY THE JPANEL WRAPPER: AWT Canvas is a heavyweight component; mixing it
 * directly with Compose's `SwingPanel` (which lives under a `JLayeredPane`)
 * causes z-order and sizing weirdness on Windows. Wrapping the Canvas in a
 * JPanel(BorderLayout) gives it a stable Swing parent and ensures predictable
 * resize behavior.
 *
 * WHY THE HIERARCHY LISTENER: libvlc binds to a Canvas's native window handle
 * (HWND on Windows) via `Component.addNotify()` — which only runs AFTER the
 * Canvas is added to a displayable container. Calling `attachToPanel` before
 * that produces a 0-handle binding and a silently-white video surface (the
 * exact symptom we shipped before this fix). HierarchyListener fires when
 * `DISPLAYABILITY_CHANGED`, which is the canonical signal that addNotify ran.
 *
 * THREADING: Compose runs `SwingPanel.factory` on the EDT, so component
 * construction is safe. HierarchyListener also fires on the EDT.
 *
 * INPUT (SECTION 08.4) — a heavyweight Canvas is a native window that paints
 * above Skia and swallows mouse + keyboard input before Compose sees it. In
 * fullscreen the Canvas fills the whole window, so without intervention the user
 * is trapped: mouse-moves never reach Compose (controls never reveal) and key
 * focus sits on the Canvas (F/Esc dead). Two fixes:
 *   1. `isFocusable = false` — the Canvas can never hold keyboard focus, so it
 *      stays with Compose and the F/Esc shortcuts keep working.
 *   2. a [MouseMotionAdapter] on the Canvas forwards genuine cursor movement
 *      back via [onUserActivity], so the controls can be revealed.
 *
 * @param onUserActivity invoked on real cursor movement over the video surface
 *   (used to un-hide the auto-hiding player controls).
 * @param onClick invoked when the video surface is clicked. The heavyweight surface
 *   swallows mouse clicks before Compose sees them, so multi-stream uses this to make
 *   a tile active.
 */
@Composable
fun VlcPlayerView(
    vlcPlayer: DesktopPlayer,
    modifier: Modifier = Modifier,
    onUserActivity: () -> Unit = {},
    onClick: (() -> Unit)? = null,
) {
    // Override removeNotify so the backend releases this surface BEFORE the native
    // peer (HWND) is destroyed. mpv binds its `wid` once and keeps rendering into
    // that HWND on a native VO thread; when Compose unmounts the stream screen
    // (e.g. tab change) the HWND is torn down — and rendering into a dead window
    // wedges the GPU/render path, freezing the whole window. removeNotify runs on
    // the EDT immediately before peer disposal, so detaching here stops mpv in
    // time. For VLC this is a no-op (it tolerates re-attach).
    val canvas = remember { VideoCanvas(onRemove = { vlcPlayer.detachFromPanel() }) }
    val panel = remember {
        object : JPanel(BorderLayout()) {
            // SwingPanel puts this panel inside a wrapper of its own (a plain JPanel with no
            // layout and Swing's default light-grey background). SwingPanel's `background`
            // below only reaches THIS panel, and the wrapper sizes its child a frame after
            // it has resized itself, so on every resize (fullscreen, maximize, chat toggling)
            // the uncovered part of the wrapper showed as a light-grey slab beside the old
            // frame. Paint the wrapper black and have this panel follow its size in the same pass.
            private val followParent = object : ComponentAdapter() {
                override fun componentResized(e: ComponentEvent) {
                    val p = e.component
                    if (width != p.width || height != p.height) setBounds(0, 0, p.width, p.height)
                }
            }

            override fun addNotify() {
                super.addNotify()
                parent?.let {
                    it.removeComponentListener(followParent)
                    it.addComponentListener(followParent)
                }
                // The wrapper and Compose's interop containers above it, up to the window's
                // root: wherever the video lags a resize, what shows through is black, never
                // Swing's default light grey. Compose draws over all of them everywhere else.
                var p: java.awt.Container? = parent
                while (p != null && p !is javax.swing.JRootPane && p !is java.awt.Window) {
                    p.background = Color.BLACK
                    p = p.parent
                }
            }

            override fun removeNotify() {
                parent?.removeComponentListener(followParent)
                super.removeNotify()
            }
        }.apply {
            background = Color.BLACK
            // Neither the Canvas (above) nor its Swing wrapper may accept keyboard
            // focus. If AWT ever routes focus into this interop hierarchy, Compose's
            // Skia layer stops receiving keys — the mechanism behind the old
            // "stuck in fullscreen, F/Esc dead" bug. The window-level
            // KeyEventDispatcher in StreamContent is the primary guard; this is
            // belt-and-suspenders so focus never lands here in the first place.
            isFocusable = false
            add(canvas, BorderLayout.CENTER)
        }
    }

    val currentActivity by rememberUpdatedState(onUserActivity)
    DisposableEffect(canvas) {
        // Compare against SCREEN coordinates: when revealing controls resizes the
        // Canvas under a stationary cursor, component-relative coords shift and
        // would fire a phantom "move", re-triggering the controls in a flicker
        // loop. Screen coords stay put for a physically still cursor.
        var lastX = Int.MIN_VALUE
        var lastY = Int.MIN_VALUE
        val motionListener = object : MouseMotionAdapter() {
            override fun mouseMoved(e: MouseEvent) = report(e)
            override fun mouseDragged(e: MouseEvent) = report(e)
            private fun report(e: MouseEvent) {
                if (e.xOnScreen != lastX || e.yOnScreen != lastY) {
                    lastX = e.xOnScreen
                    lastY = e.yOnScreen
                    currentActivity()
                }
            }
        }
        canvas.addMouseMotionListener(motionListener)
        onDispose { canvas.removeMouseMotionListener(motionListener) }
    }

    val currentClick by rememberUpdatedState(onClick)
    DisposableEffect(canvas, onClick != null) {
        if (onClick == null) return@DisposableEffect onDispose {}
        val clickListener = object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                currentClick?.invoke()
            }
        }
        canvas.addMouseListener(clickListener)
        onDispose { canvas.removeMouseListener(clickListener) }
    }

    DisposableEffect(vlcPlayer, canvas) {
        val listener = HierarchyListener { e ->
            val flags = e.changeFlags
            if (flags and HierarchyEvent.DISPLAYABILITY_CHANGED.toLong() != 0L && canvas.isDisplayable) {
                vlcPlayer.attachToPanel(canvas)
            }
        }
        canvas.addHierarchyListener(listener)
        // If the canvas is already displayable when this DisposableEffect runs
        // (can happen on recomposition), attach immediately — the listener
        // won't fire because nothing has changed.
        if (canvas.isDisplayable) {
            SwingUtilities.invokeLater { vlcPlayer.attachToPanel(canvas) }
        }
        onDispose {
            canvas.removeHierarchyListener(listener)
            // The player backend is a Koin singleton — released at app shutdown, not
            // per-screen. But its SURFACE must be released now: belt-and-suspenders
            // alongside the Canvas's removeNotify, in case this composable leaves
            // without removeNotify firing. Idempotent — detach no-ops if already done.
            vlcPlayer.detachFromPanel()
        }
    }

    SwingPanel(
        // CMP 1.7's SwingPanel defaults `background` to Color.White, which Compose
        // paints into the interop "hole" whenever the heavyweight Canvas doesn't
        // fully/promptly cover it — before VLC's first frame, during resize, and
        // during z-order handoff. That is the literal white blank square. The
        // Canvas + JPanel are already BLACK; this is the one background Compose
        // itself paints, so it must be black too.
        background = ComposeColor.Black,
        // Out of keyboard traversal: nothing in the video panel takes focus (see above), so
        // Tab moving into it stopped there, and every control after a video (the Home hero's
        // Watch now, the stream page) was out of the keyboard's reach.
        modifier = modifier.focusProperties { canFocus = false },
        factory = { panel },
    )
}
