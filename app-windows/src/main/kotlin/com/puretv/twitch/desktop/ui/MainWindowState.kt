package com.puretv.twitch.desktop.ui

import com.puretv.twitch.desktop.data.AtomicJsonWriter
import com.puretv.twitch.desktop.platform.AppDirs
import com.puretv.twitch.desktop.platform.HostOs
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.roundToInt

/**
 * Where the main window was left: its normal (un-maximized) bounds in AWT screen units,
 * and whether it was maximized. Fullscreen and the mini player are never a place; while
 * they hold the window, what was saved before them stays.
 */
@Serializable
data class MainWindowState(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val maximized: Boolean,
) {
    val normal: MiniRect get() = MiniRect(x, y, width, height)

    companion object {
        fun of(normal: MiniRect, maximized: Boolean) = MainWindowState(normal.x, normal.y, normal.width, normal.height, maximized)
    }
}

/** How the main window opens, with no AWT in it so it can be tested. */
object MainWindowPlacement {
    /** The bounds to open with, the normal bounds to remember, and whether it opens maximized. */
    data class Launch(val bounds: MiniRect, val normal: MiniRect, val maximized: Boolean)

    /** Share of the work area a never-saved window takes when it is un-maximized. */
    private const val DEFAULT_SHARE = 0.8

    /** No real desktop is bigger than this in either direction. */
    private const val MAX_SANE = 100_000

    private val json = Json { ignoreUnknownKeys = true }

    fun encode(state: MainWindowState): String = json.encodeToString(MainWindowState.serializer(), state)

    /** Reads [encode]'s text; null for anything unreadable or absurd (a damaged or hand-edited file). */
    fun parse(text: String): MainWindowState? = runCatching {
        json.decodeFromString(MainWindowState.serializer(), text)
    }.getOrNull()?.takeIf {
        it.width in 1..MAX_SANE && it.height in 1..MAX_SANE && it.x in -MAX_SANE..MAX_SANE && it.y in -MAX_SANE..MAX_SANE
    }

    /** A never-saved window's normal bounds: most of [work], centred, never under the minimum unless the screen is. */
    fun defaultNormal(work: MiniRect): MiniRect {
        val w = (work.width * DEFAULT_SHARE).roundToInt().coerceAtLeast(NewWindowLayout.MIN_WIDTH).coerceAtMost(work.width).coerceAtLeast(1)
        val h = (work.height * DEFAULT_SHARE).roundToInt().coerceAtLeast(NewWindowLayout.MIN_HEIGHT).coerceAtMost(work.height).coerceAtLeast(1)
        return MiniRect(work.x + (work.width - w) / 2, work.y + (work.height - h) / 2, w, h)
    }

    /**
     * Where the main window opens. The first time (nothing [saved]) it opens maximized on
     * [primary], the work area of the main monitor. After that it opens as it was left, on
     * the monitor it was left on; a spot whose monitor is gone is moved onto the nearest
     * one, and a window bigger than its monitor now (a lower resolution, a larger scale)
     * is shrunk to fit. [works] is every monitor's work area.
     *
     * On Linux a maximized window opens at its monitor's whole work area: the window
     * manager maximizes only after the window is mapped, and a smaller first frame would
     * visibly jump.
     */
    fun resolve(saved: MainWindowState?, works: List<MiniRect>, primary: MiniRect?, os: HostOs): Launch {
        val main = primary ?: works.firstOrNull()
        if (main == null) {
            val fallback = saved?.normal ?: MiniRect(0, 0, NewWindowLayout.DEFAULT_WIDTH, NewWindowLayout.DEFAULT_HEIGHT)
            return Launch(fallback, fallback, saved?.maximized ?: true)
        }
        val everywhere = works.ifEmpty { listOf(main) }
        val normal = if (saved == null) defaultNormal(main) else fit(NewWindowLayout.resolve(saved.normal, defaultNormal(main), everywhere), everywhere)
        val maximized = saved?.maximized ?: true
        val bounds = if (maximized && os == HostOs.LINUX) hostOf(normal, everywhere) ?: main else normal
        return Launch(bounds, normal, maximized)
    }

    /** Shrinks [rect] to the monitor it is on when it is bigger, and then keeps it on that monitor. */
    private fun fit(rect: MiniRect, works: List<MiniRect>): MiniRect {
        val host = hostOf(rect, works) ?: return rect
        if (rect.width <= host.width && rect.height <= host.height) return rect
        val sized = rect.copy(width = minOf(rect.width, host.width), height = minOf(rect.height, host.height))
        return MiniPlayerGeometry.clampToWork(sized, host)
    }

    private fun hostOf(rect: MiniRect, works: List<MiniRect>): MiniRect? =
        works.firstOrNull { it.contains(rect.centerX, rect.centerY) } ?: works.firstOrNull { rect.intersect(it) != null }
}

/**
 * Keeps [MainWindowState] in `main-window.json` next to the other desktop files. Writes go
 * through [AtomicJsonWriter], off the calling thread; [remember] only notes the state, and
 * [save] or [flush] write the last one noted.
 */
class MainWindowStore(
    private val file: File = File(AppDirs.data, "main-window.json"),
) {
    private val writer = AtomicJsonWriter(file)
    @Volatile private var latest: MainWindowState? = null
    @Volatile private var written: MainWindowState? = null

    fun load(): MainWindowState? = runCatching { MainWindowPlacement.parse(file.readText()) }.getOrNull()

    /** Notes [state] as the one to write next. Any thread. */
    fun remember(state: MainWindowState) {
        latest = state
    }

    /** Queues the last noted state for writing, off the calling thread. */
    fun save() {
        val state = latest ?: return
        if (state == written) return
        written = state
        writer.enqueue { MainWindowPlacement.encode(state) }
    }

    /** Writes the last noted state and waits for it (bounded). Shutdown and tests only, never the UI thread. */
    fun flush() {
        save()
        writer.flush()
    }
}
