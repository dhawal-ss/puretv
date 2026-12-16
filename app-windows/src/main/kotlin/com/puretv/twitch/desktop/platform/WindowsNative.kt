package com.puretv.twitch.desktop.platform

import com.sun.jna.CallbackReference
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import java.awt.Rectangle
import java.awt.Window
import java.util.concurrent.ConcurrentHashMap

/**
 * SECTION 08.5 — native Win32 window-chrome integration.
 *
 * Our top-level window is `undecorated = true` so we can paint a custom title
 * bar (see `App.CustomTitleBar`). The cost of dropping the native non-client
 * area is that Windows' window-management gestures — Aero Snap (drag-to-top to
 * maximize, drag-to-edge to half-tile), Win11 Snap Layouts, and Aero Shake —
 * are wired to the *native* title-bar drag, which no longer exists.
 *
 * Repositioning the frame manually with `Window.setLocation` never tells the OS
 * a move is in progress, so the DWM snap engine never engages. The canonical
 * Win32 fix is to hand the drag back to the OS: release our mouse capture and
 * post a non-client left-button-down on the caption. `DefWindowProc` then runs
 * the standard modal move loop — with all snap behavior included — exactly as
 * if the user had grabbed a real title bar.
 *
 *   ReleaseCapture();
 *   SendMessage(hwnd, WM_NCLBUTTONDOWN, HTCAPTION, 0);
 *
 * JNA (already on the classpath via VLCJ) gives us `user32.dll` and the HWND of
 * the AWT window. The SendMessage call is *blocking* — it runs the OS move loop
 * inline on the EDT and returns only when the user releases the mouse, by which
 * point the window has been moved/snapped natively.
 */
object WindowsNative {

    private const val WM_NCLBUTTONDOWN = 0x00A1
    private const val HTCAPTION = 0x2

    // ── Win32 constants for borderless Aero-Snap (see enableBorderlessSnap) ──────
    private const val GWLP_WNDPROC = -4
    private const val WM_NCCALCSIZE = 0x0083
    private const val WM_NCHITTEST = 0x0084
    private const val WM_NCDESTROY = 0x0082

    // Window styles. AWT undecorated frames are WS_POPUP with no WS_CAPTION — and
    // the DWM snap engine refuses to snap WS_POPUP windows. enableBorderlessSnap
    // clears WS_POPUP and rebuilds the style as a normal overlapped window
    // (WS_CAPTION|WS_THICKFRAME|WS_SYSMENU|WS_MIN/MAXIMIZEBOX); the WM_NCCALCSIZE
    // subclass then hides the frame so it still looks borderless.
    private const val WS_POPUP = Int.MIN_VALUE // 0x80000000 — the sign bit
    private const val WS_CAPTION = 0x00C00000
    private const val WS_SYSMENU = 0x00080000
    private const val WS_MAXIMIZE = 0x01000000
    private const val WS_THICKFRAME = 0x00040000
    private const val WS_MINIMIZEBOX = 0x00020000
    private const val WS_MAXIMIZEBOX = 0x00010000

    private const val WS_MINIMIZE = 0x20000000

    // Extended styles that draw an edge; a fullscreen window has none.
    private const val WS_EX_DLGMODALFRAME = 0x00000001
    private const val WS_EX_WINDOWEDGE = 0x00000100
    private const val WS_EX_CLIENTEDGE = 0x00000200
    private const val WS_EX_STATICEDGE = 0x00020000

    // SetWindowPos flags.
    private const val SWP_NOSIZE = 0x0001
    private const val SWP_NOMOVE = 0x0002
    private const val SWP_NOZORDER = 0x0004
    private const val SWP_NOACTIVATE = 0x0010
    private const val SWP_FRAMECHANGED = 0x0020
    private const val SWP_NOOWNERZORDER = 0x0200

    // GetSystemMetrics indices for the maximized-frame inset.
    private const val SM_CXFRAME = 32
    private const val SM_CYFRAME = 33
    private const val SM_CXPADDEDBORDER = 92

    // WM_NCHITTEST return codes.
    private const val HTLEFT = 10
    private const val HTRIGHT = 11
    private const val HTTOP = 12
    private const val HTTOPLEFT = 13
    private const val HTTOPRIGHT = 14
    private const val HTBOTTOM = 15
    private const val HTBOTTOMLEFT = 16
    private const val HTBOTTOMRIGHT = 17

    /** Width, in px, of the invisible resize grab band along each window edge. */
    private const val RESIZE_BORDER = 6

    /**
     * Installed window procedures, keyed by HWND value. Two jobs:
     *  - prevents double-subclassing if [enableBorderlessSnap] is called twice;
     *  - keeps a strong reference to each [WinUser.WindowProc] so the JVM can't
     *    GC the callback out from under the live native subclass (which would
     *    crash the EDT the next time Windows dispatched a message to it).
     */
    private val installedProcs = ConcurrentHashMap<Long, WinUser.WindowProc>()

    private val isWindows: Boolean =
        System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)

    /**
     * `ReleaseCapture` isn't declared on this JNA version's `User32` interface,
     * so we map the single export we need directly from user32.dll. Lazily loaded
     * so non-Windows hosts (or a missing native lib) never trigger the bind.
     */
    private interface User32Ext : Library {
        fun ReleaseCapture(): Boolean
    }

    private val user32Ext: User32Ext? by lazy {
        runCatching { Native.load("user32", User32Ext::class.java) }.getOrNull()
    }

    /**
     * Initiates an OS-driven window move for [window]. Call this on mouse-press
     * inside the custom title bar's drag region; the OS takes over until release,
     * providing full Aero Snap / Snap Layouts support.
     *
     * @return true if the native move loop was started; false on non-Windows or
     *   if the native call failed (caller should fall back to manual dragging).
     */
    fun startWindowDrag(window: Window): Boolean {
        if (!isWindows) return false
        return runCatching {
            val pointer = Native.getWindowPointer(window) ?: return false
            val hwnd = WinDef.HWND(pointer)
            user32Ext?.ReleaseCapture()
            User32.INSTANCE.SendMessage(
                hwnd,
                WM_NCLBUTTONDOWN,
                WinDef.WPARAM(HTCAPTION.toLong()),
                WinDef.LPARAM(0),
            )
            true
        }.getOrDefault(false)
    }

    /**
     * Makes the undecorated top-level [window] participate in Windows' native
     * window management — Aero Snap (drag-to-edge tiling, drag-to-top maximize),
     * Win11 Snap Layouts, Win+Arrow keyboard snapping, and edge-drag resize —
     * while keeping the borderless, custom-title-bar look.
     *
     * Two native operations:
     *
     *  1. **Add the styles snap requires.** The DWM snap engine refuses to tile a
     *     window that lacks `WS_THICKFRAME` (resizable) and `WS_MAXIMIZEBOX`.
     *     `undecorated = true` strips both, which is why [startWindowDrag]'s move
     *     loop never actually snapped before — the gesture ran but the OS had
     *     nothing to snap.
     *
     *  2. **Subclass the window procedure** so adding `WS_THICKFRAME` doesn't ruin
     *     the look:
     *       - `WM_NCCALCSIZE` → 0 keeps the *client* area covering the entire
     *         frame, so the window stays visually borderless (no OS-drawn border)
     *         and AWT's zero-inset assumption stays correct. When maximized we
     *         inset by the frame metrics so the window doesn't bleed over the
     *         monitor edge and hide the taskbar.
     *       - `WM_NCHITTEST` re-adds the edge/corner resize regions that
     *         `WM_NCCALCSIZE → 0` would otherwise remove.
     *     Everything else is forwarded to the original proc.
     *
     * Idempotent and self-contained: any failure (non-Windows, missing HWND, JNA
     * fault) leaves the window exactly as it was. Call on the EDT once the window has
     * its native handle, ideally before it is first shown: a window that opens maximized
     * then already has the frame Windows maximizes with.
     *
     * @return true if the native styling was applied (or already had been).
     */
    fun enableBorderlessSnap(window: Window): Boolean {
        if (!isWindows) return false
        return runCatching {
            val ptr = Native.getWindowPointer(window) ?: return false
            val key = Pointer.nativeValue(ptr)
            if (installedProcs.containsKey(key)) return true

            val hwnd = WinDef.HWND(ptr)
            val u = User32.INSTANCE

            // Capture the stock proc so our subclass can delegate to it. This JNA
            // build types CallWindowProc's prev-proc arg as Pointer, so wrap the
            // LONG_PTR address once.
            val originalPtr = Pointer(u.GetWindowLongPtr(hwnd, GWLP_WNDPROC).toLong())
            val proc = object : WinUser.WindowProc {
                override fun callback(
                    h: WinDef.HWND,
                    msg: Int,
                    wParam: WinDef.WPARAM,
                    lParam: WinDef.LPARAM,
                ): WinDef.LRESULT = runCatching {
                    when (msg) {
                        WM_NCCALCSIZE -> if (wParam.toInt() != 0) {
                            trimMaximizedClientRect(h, lParam)
                            WinDef.LRESULT(0L) // client area == window area → borderless
                        } else {
                            u.CallWindowProc(originalPtr, h, msg, wParam, lParam)
                        }
                        // No resize edges while fullscreen or maximized: the window fills its
                        // monitor, and its edges belong to whatever is drawn there.
                        WM_NCHITTEST -> (if (resizable(h)) resizeHitTest(h, lParam) else null)
                            ?: u.CallWindowProc(originalPtr, h, msg, wParam, lParam)
                        else -> {
                            // A closed window's handle value can come back for another window,
                            // which must inherit neither its fullscreen state nor its entry
                            // here (that would make enableBorderlessSnap skip subclassing it).
                            // This proc is still on the stack, so dropping the reference to it
                            // is safe: no message comes after WM_NCDESTROY.
                            if (msg == WM_NCDESTROY) {
                                val key = Pointer.nativeValue(h.pointer)
                                fullscreen.remove(key)
                                installedProcs.remove(key, this)
                            }
                            u.CallWindowProc(originalPtr, h, msg, wParam, lParam)
                        }
                    }
                }.getOrElse {
                    // Never let a bug in our handling crash the EDT — fall back to
                    // the OS default behavior for this message.
                    u.CallWindowProc(originalPtr, h, msg, wParam, lParam)
                }
            }
            // Reference BEFORE install so it can't be GC'd between the two calls.
            installedProcs[key] = proc
            u.SetWindowLongPtr(hwnd, GWLP_WNDPROC, CallbackReference.getFunctionPointer(proc))

            // Add the snap-enabling styles, then force a frame recalculation so the
            // new WM_NCCALCSIZE handling takes effect immediately.
            // Convert the AWT undecorated WS_POPUP frame into a normal overlapped
            // window: the DWM snap engine (and Win+Arrow keyboard snapping) ignore
            // WS_POPUP windows, so WS_THICKFRAME/WS_MAXIMIZEBOX alone never sufficed.
            // The WM_NCCALCSIZE subclass (installed above) hides the frame so it
            // still looks borderless.
            val style = u.GetWindowLong(hwnd, WinUser.GWL_STYLE)
            val newStyle = (style and WS_POPUP.inv()) or
                WS_CAPTION or WS_THICKFRAME or WS_SYSMENU or WS_MAXIMIZEBOX or WS_MINIMIZEBOX
            u.SetWindowLong(hwnd, WinUser.GWL_STYLE, newStyle)
            u.SetWindowPos(
                hwnd, null, 0, 0, 0, 0,
                SWP_NOMOVE or SWP_NOSIZE or SWP_NOZORDER or SWP_NOACTIVATE or SWP_FRAMECHANGED,
            )
            true
        }.getOrDefault(false)
    }

    /** `dwmapi.dll`'s one export we need; this JNA version has no binding for it. */
    private interface Dwmapi : Library {
        fun DwmSetWindowAttribute(hwnd: WinDef.HWND, attribute: Int, value: IntByReference, size: Int): Int
    }

    private val dwmapi: Dwmapi? by lazy {
        if (!isWindows) null else runCatching { Native.load("dwmapi", Dwmapi::class.java) }.getOrNull()
    }

    private const val DWMWA_TRANSITIONS_FORCEDISABLED = 3

    /** How long Windows' window animations stay off after [suppressTransitions]: past the CMP placement pass that follows. */
    private const val TRANSITIONS_OFF_MS = 450

    private val transitionTimers = ConcurrentHashMap<Long, javax.swing.Timer>()

    /**
     * Turns off Windows' own minimize/maximize/restore animation for [window] for a moment.
     * Going fullscreen from a maximized window restores it first, and Windows animates that
     * restore (the window visibly shrinks, then jumps to cover the monitor): the "flash"
     * on F. With the animation off the change is one frame. The animation comes back on
     * by itself, so the title bar's own maximize keeps the system's feel. Call on the EDT.
     */
    fun suppressTransitions(window: Window) {
        val dwm = dwmapi ?: return
        runCatching {
            val ptr = Native.getWindowPointer(window) ?: return
            val key = Pointer.nativeValue(ptr)
            val hwnd = WinDef.HWND(ptr)
            dwm.DwmSetWindowAttribute(hwnd, DWMWA_TRANSITIONS_FORCEDISABLED, IntByReference(1), 4)
            transitionTimers.remove(key)?.stop()
            val timer = javax.swing.Timer(TRANSITIONS_OFF_MS) {
                transitionTimers.remove(key)
                runCatching { dwm.DwmSetWindowAttribute(hwnd, DWMWA_TRANSITIONS_FORCEDISABLED, IntByReference(0), 4) }
            }.apply { isRepeats = false }
            transitionTimers[key] = timer
            timer.start()
        }
    }

    private const val DWMWA_CLOAK = 13

    private val cloakTimers = ConcurrentHashMap<Long, javax.swing.Timer>()

    /**
     * Keeps [window] off the screen for [ms] while it goes on running and drawing, then puts
     * it back. A see-through window that is resized shows its new area undrawn (light) for
     * a frame before its content catches up; cloaked, the viewer only ever sees a finished
     * frame. A repeat call while cloaked restarts the wait. No-op off Windows. Call on the EDT.
     */
    fun cloakBriefly(window: Window, ms: Int = 90) {
        val dwm = dwmapi ?: return
        runCatching {
            val ptr = Native.getWindowPointer(window) ?: return
            val key = Pointer.nativeValue(ptr)
            val hwnd = WinDef.HWND(ptr)
            dwm.DwmSetWindowAttribute(hwnd, DWMWA_CLOAK, IntByReference(1), 4)
            cloakTimers.remove(key)?.stop()
            val timer = javax.swing.Timer(ms) {
                cloakTimers.remove(key)
                if (window.isDisplayable) runCatching { dwm.DwmSetWindowAttribute(hwnd, DWMWA_CLOAK, IntByReference(0), 4) }
            }.apply { isRepeats = false }
            cloakTimers[key] = timer
            timer.start()
        }
    }

    /**
     * Keeps [window] cloaked until the next [cloakBriefly] brings it back (which then waits
     * its usual moment): for a see-through window that would otherwise be resized several
     * times while its owner changes size. No-op off Windows. Call on the EDT.
     */
    fun holdCloaked(window: Window) {
        val dwm = dwmapi ?: return
        runCatching {
            val ptr = Native.getWindowPointer(window) ?: return
            cloakTimers.remove(Pointer.nativeValue(ptr))?.stop()
            dwm.DwmSetWindowAttribute(WinDef.HWND(ptr), DWMWA_CLOAK, IntByReference(1), 4)
        }
    }

    // ── Borderless fullscreen and window placement ──────────────────────────────

    /**
     * Where a window was, as Windows itself keeps it: the restore (normal) rectangle and
     * whether it was maximized, together. Handing it back puts both back in one step, so
     * coming back to a maximized window never loses the size it un-maximizes to.
     *
     * [arranged] is set for a window snapped to half or a quarter of the screen: Windows
     * keeps its size from before the snap as the restore rectangle, so the placement alone
     * would un-snap it. It holds where the window really was, on screen.
     */
    class SavedPlacement internal constructor(
        internal val placement: WinUser.WINDOWPLACEMENT,
        internal val arranged: Rectangle? = null,
    ) {
        val maximized: Boolean get() = placement.showCmd == SW_SHOWMAXIMIZED ||
            (placement.showCmd == SW_SHOWMINIMIZED && placement.flags and WPF_RESTORETOMAXIMIZED != 0)
    }

    /**
     * Where a window that is neither maximized nor minimized really is, when that is not its
     * restore rectangle: Windows has arranged it (snapped to half or a quarter of the
     * screen). Null when the restore rectangle already says where it is. The restore
     * rectangle is in workspace coordinates, which sit [workOffsetX], [workOffsetY] from
     * screen coordinates when the taskbar is on the left or top of the monitor.
     */
    internal fun arrangedBounds(
        showCmd: Int,
        windowRect: Rectangle,
        normalInWorkspace: Rectangle,
        workOffsetX: Int,
        workOffsetY: Int,
    ): Rectangle? {
        if (showCmd != SW_SHOWNORMAL) return null
        val normal = Rectangle(normalInWorkspace).apply { translate(workOffsetX, workOffsetY) }
        return if (normal == windowRect || windowRect.width <= 0 || windowRect.height <= 0) null else Rectangle(windowRect)
    }

    /** What fullscreen took away from a window: its styles and where it was. */
    private class FullscreenState(val style: Int, val exStyle: Int, val saved: SavedPlacement)

    /** Windows that are borderless fullscreen now, keyed by HWND value. */
    private val fullscreen = ConcurrentHashMap<Long, FullscreenState>()

    private fun hwndOf(window: Window): WinDef.HWND? =
        if (!isWindows || !window.isDisplayable) null else Native.getWindowPointer(window)?.let { WinDef.HWND(it) }

    /** [window]'s placement now, or null off Windows or on failure. */
    fun placementOf(window: Window): SavedPlacement? = runCatching {
        val hwnd = hwndOf(window) ?: return null
        val u = User32.INSTANCE
        val placement = WinUser.WINDOWPLACEMENT()
        if (!u.GetWindowPlacement(hwnd, placement).booleanValue()) return null
        SavedPlacement(placement, arranged = runCatching { arrangedNow(hwnd, placement) }.getOrNull())
    }.getOrNull()

    private fun arrangedNow(hwnd: WinDef.HWND, placement: WinUser.WINDOWPLACEMENT): Rectangle? {
        val u = User32.INSTANCE
        val rect = WinDef.RECT()
        if (!u.GetWindowRect(hwnd, rect)) return null
        val monitor = u.MonitorFromWindow(hwnd, MONITOR_DEFAULTTONEAREST) ?: return null
        val info = WinUser.MONITORINFO()
        if (!u.GetMonitorInfo(monitor, info).booleanValue()) return null
        val n = placement.rcNormalPosition
        return arrangedBounds(
            showCmd = placement.showCmd,
            windowRect = Rectangle(rect.left, rect.top, rect.right - rect.left, rect.bottom - rect.top),
            normalInWorkspace = Rectangle(n.left, n.top, n.right - n.left, n.bottom - n.top),
            workOffsetX = info.rcWork.left - info.rcMonitor.left,
            workOffsetY = info.rcWork.top - info.rcMonitor.top,
        )
    }

    /**
     * Puts [window] back where [saved] says, maximized or not, in one native step. A hidden
     * window stays hidden; it is only moved to its normal place, and the caller marks it
     * maximized for when it shows. False on failure (the caller falls back).
     */
    fun restorePlacement(window: Window, saved: SavedPlacement): Boolean = runCatching {
        val hwnd = hwndOf(window) ?: return false
        val u = User32.INSTANCE
        saved.arranged?.let { r ->
            // A snapped window goes back to its snapped rectangle; its placement would put
            // it at the size from before the snap. No show flag, so a hidden one stays hidden.
            return u.SetWindowPos(
                hwnd, null, r.x, r.y, r.width, r.height,
                SWP_NOZORDER or SWP_NOACTIVATE or SWP_NOOWNERZORDER or SWP_FRAMECHANGED,
            )
        }
        val from = saved.placement
        // Copied field by field: assigning the nested structs would tie the saved copy's
        // memory to this one.
        val p = WinUser.WINDOWPLACEMENT()
        p.flags = 0
        p.ptMinPosition.x = from.ptMinPosition.x
        p.ptMinPosition.y = from.ptMinPosition.y
        p.ptMaxPosition.x = from.ptMaxPosition.x
        p.ptMaxPosition.y = from.ptMaxPosition.y
        p.rcNormalPosition.left = from.rcNormalPosition.left
        p.rcNormalPosition.top = from.rcNormalPosition.top
        p.rcNormalPosition.right = from.rcNormalPosition.right
        p.rcNormalPosition.bottom = from.rcNormalPosition.bottom
        // SW_SHOWMAXIMIZED on a hidden window would show it, so a hidden one only moves.
        p.showCmd = when {
            !u.IsWindowVisible(hwnd) -> SW_HIDE
            saved.maximized -> SW_SHOWMAXIMIZED
            else -> SW_SHOWNORMAL
        }
        u.SetWindowPlacement(hwnd, p).booleanValue()
    }.getOrDefault(false)

    /** True while [window] is in [enterFullscreen]'s borderless fullscreen. */
    fun isFullscreen(window: Window): Boolean = runCatching {
        val ptr = if (window.isDisplayable) Native.getWindowPointer(window) else null
        ptr != null && fullscreen.containsKey(Pointer.nativeValue(ptr))
    }.getOrDefault(false)

    /**
     * Makes [window] cover its whole monitor, taskbar included, in a single native step:
     * saves where it is (maximized or not) and its styles, drops the caption, the resize
     * frame and the maximize box (so snapping and Win+Up cannot pull it out of fullscreen
     * behind the app's back, and the taskbar treats it as fullscreen), and sets the monitor
     * rectangle with one SetWindowPos. A maximized window leaves its maximized state in the
     * same step, so there is no restore animation and no frame at the old floating size.
     * Returns where it was, or null when it could not (off Windows, on failure); the
     * caller then does it the AWT way. Idempotent. Call on the EDT.
     */
    fun enterFullscreen(window: Window): SavedPlacement? = runCatching {
        val hwnd = hwndOf(window) ?: return null
        val key = Pointer.nativeValue(hwnd.pointer)
        fullscreen[key]?.let { return it.saved }
        val u = User32.INSTANCE
        val saved = placementOf(window) ?: return null
        val monitor = u.MonitorFromWindow(hwnd, MONITOR_DEFAULTTONEAREST) ?: return null
        val info = WinUser.MONITORINFO()
        if (!u.GetMonitorInfo(monitor, info).booleanValue()) return null
        val style = u.GetWindowLong(hwnd, WinUser.GWL_STYLE)
        val exStyle = u.GetWindowLong(hwnd, WinUser.GWL_EXSTYLE)
        // Recorded first: the frame change below asks the subclassed proc for the client
        // area and the hit test straight away, and both must already treat it as fullscreen.
        fullscreen[key] = FullscreenState(style, exStyle, saved)
        // Clearing WS_MAXIMIZE here is what leaves the maximized state without a restore:
        // the window is simply no longer zoomed, and the saved placement brings it back.
        u.SetWindowLong(hwnd, WinUser.GWL_STYLE, style and (WS_CAPTION or WS_THICKFRAME or WS_MAXIMIZEBOX or WS_MAXIMIZE).inv())
        u.SetWindowLong(
            hwnd, WinUser.GWL_EXSTYLE,
            exStyle and (WS_EX_DLGMODALFRAME or WS_EX_WINDOWEDGE or WS_EX_CLIENTEDGE or WS_EX_STATICEDGE).inv(),
        )
        val r = info.rcMonitor
        u.SetWindowPos(
            hwnd, null, r.left, r.top, r.right - r.left, r.bottom - r.top,
            SWP_NOZORDER or SWP_NOACTIVATE or SWP_NOOWNERZORDER or SWP_FRAMECHANGED,
        )
        saved
    }.getOrNull()

    /**
     * Ends [enterFullscreen]: gives [window] its styles back and, with [restore], puts it
     * where it was (maximized or not) in one SetWindowPlacement. Without [restore] it is
     * left covering the monitor as a normal window, for the mini player to take over.
     * Returns where it was before fullscreen, or null when it was not fullscreen.
     */
    fun exitFullscreen(window: Window, restore: Boolean = true): SavedPlacement? = runCatching {
        val hwnd = hwndOf(window) ?: return null
        val state = fullscreen.remove(Pointer.nativeValue(hwnd.pointer)) ?: return null
        val u = User32.INSTANCE
        // Never WS_MAXIMIZE by hand: the placement below maximizes properly (frame, work
        // area, restore rectangle), which it would skip for a window already marked zoomed.
        u.SetWindowLong(hwnd, WinUser.GWL_STYLE, state.style and (WS_MAXIMIZE or WS_MINIMIZE).inv())
        u.SetWindowLong(hwnd, WinUser.GWL_EXSTYLE, state.exStyle)
        if (restore) restorePlacement(window, state.saved)
        // The frame comes back even when the size did not change (a normal window that
        // was exactly the monitor's size): recompute it once, without moving anything.
        u.SetWindowPos(
            hwnd, null, 0, 0, 0, 0,
            SWP_NOMOVE or SWP_NOSIZE or SWP_NOZORDER or SWP_NOACTIVATE or SWP_NOOWNERZORDER or SWP_FRAMECHANGED,
        )
        state.saved
    }.getOrNull()

    /** Whether the edge bands should resize [hwnd]: not while fullscreen or maximized. */
    private fun resizable(hwnd: WinDef.HWND): Boolean =
        !fullscreen.containsKey(Pointer.nativeValue(hwnd.pointer)) &&
            User32.INSTANCE.GetWindowLong(hwnd, WinUser.GWL_STYLE) and WS_MAXIMIZE == 0

    private const val MONITOR_DEFAULTTONEAREST = 2
    private const val SW_HIDE = 0
    private const val SW_SHOWNORMAL = 1
    private const val SW_SHOWMINIMIZED = 2
    private const val SW_SHOWMAXIMIZED = 3
    private const val WPF_RESTORETOMAXIMIZED = 0x0002

    /**
     * When the window is maximized, shrinks the proposed client RECT (rgrc[0] of
     * the NCCALCSIZE_PARAMS that [lParam] points at) by the frame metrics. Without
     * this a borderless maximized window spills [SM_CXFRAME] px past every monitor
     * edge and covers the taskbar. No-op while not maximized.
     */
    private fun trimMaximizedClientRect(hwnd: WinDef.HWND, lParam: WinDef.LPARAM) {
        val u = User32.INSTANCE
        if (u.GetWindowLong(hwnd, WinUser.GWL_STYLE) and WS_MAXIMIZE == 0) return
        val x = u.GetSystemMetrics(SM_CXFRAME) + u.GetSystemMetrics(SM_CXPADDEDBORDER)
        val y = u.GetSystemMetrics(SM_CYFRAME) + u.GetSystemMetrics(SM_CXPADDEDBORDER)
        // RECT = { LONG left, top, right, bottom } → four 4-byte ints at 0,4,8,12.
        val p = Pointer(lParam.toLong())
        p.setInt(0L, p.getInt(0L) + x)
        p.setInt(4L, p.getInt(4L) + y)
        p.setInt(8L, p.getInt(8L) - x)
        p.setInt(12L, p.getInt(12L) - y)
    }

    /**
     * Maps a screen point (packed in [lParam]) to an edge/corner resize hit-test
     * code, or null when the cursor isn't over a [RESIZE_BORDER] band (so the
     * caller forwards to the default proc → HTCLIENT and Compose handles it).
     */
    private fun resizeHitTest(hwnd: WinDef.HWND, lParam: WinDef.LPARAM): WinDef.LRESULT? {
        val packed = lParam.toLong().toInt()
        val sx = (packed and 0xFFFF).toShort().toInt()
        val sy = (packed ushr 16 and 0xFFFF).toShort().toInt()
        val r = WinDef.RECT()
        if (!User32.INSTANCE.GetWindowRect(hwnd, r)) return null
        val onLeft = sx < r.left + RESIZE_BORDER
        val onRight = sx >= r.right - RESIZE_BORDER
        val onTop = sy < r.top + RESIZE_BORDER
        val onBottom = sy >= r.bottom - RESIZE_BORDER
        val code = when {
            onTop && onLeft -> HTTOPLEFT
            onTop && onRight -> HTTOPRIGHT
            onBottom && onLeft -> HTBOTTOMLEFT
            onBottom && onRight -> HTBOTTOMRIGHT
            onLeft -> HTLEFT
            onRight -> HTRIGHT
            onTop -> HTTOP
            onBottom -> HTBOTTOM
            else -> return null
        }
        return WinDef.LRESULT(code.toLong())
    }
}
