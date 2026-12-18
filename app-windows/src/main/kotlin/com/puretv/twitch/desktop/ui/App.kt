package com.puretv.twitch.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.isTraySupported
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.crossfade
import com.puretv.twitch.core.follows.FOLLOWING_REFRESH_INTERVAL_MS
import com.puretv.twitch.core.follows.FollowStatus
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.notify.GoLiveAlerts
import com.puretv.twitch.core.perf.TimingLog
import com.puretv.twitch.core.playback.FlipOrigin
import com.puretv.twitch.core.playback.LeftFor
import com.puretv.twitch.core.stream.PlayableStreamCache
import com.puretv.twitch.desktop.data.DesktopSettingsStore
import com.puretv.twitch.desktop.data.WatchProgressStore
import com.puretv.twitch.desktop.di.IMAGE_HTTP_CLIENT
import com.puretv.twitch.desktop.platform.ShortcutKey
import com.puretv.twitch.desktop.platform.SystemAnimations
import com.puretv.twitch.desktop.platform.TimingFileSink
import com.puretv.twitch.desktop.platform.WindowChrome
import com.puretv.twitch.desktop.platform.WindowsNative
import com.puretv.twitch.desktop.platform.openInBrowser
import com.puretv.twitch.desktop.player.WindowPlayback
import com.puretv.twitch.desktop.ui.components.ContextMenuHost
import com.puretv.twitch.desktop.ui.components.ContextMenuPopup
import com.puretv.twitch.desktop.ui.components.CountBadge
import com.puretv.twitch.desktop.ui.components.ExpressiveIcons
import com.puretv.twitch.desktop.ui.components.FollowedRail
import com.puretv.twitch.desktop.ui.components.LocalContextMenuHost
import com.puretv.twitch.desktop.ui.components.LocalStreamPrewarm
import com.puretv.twitch.desktop.ui.components.UpdateBanner
import com.puretv.twitch.desktop.ui.components.expressiveClickable
import com.puretv.twitch.desktop.ui.components.pureTvMark
import com.puretv.twitch.desktop.ui.emotes.EmoteFrameCache
import com.puretv.twitch.desktop.ui.emotes.LocalEmoteAnimation
import com.puretv.twitch.desktop.ui.emotes.LocalEmoteClock
import com.puretv.twitch.desktop.ui.emotes.LocalEmoteFrameCache
import com.puretv.twitch.desktop.ui.emotes.rememberEmoteClock
import com.puretv.twitch.desktop.ui.screens.BrowseContent
import com.puretv.twitch.desktop.ui.screens.CategoryContent
import com.puretv.twitch.desktop.ui.screens.ChannelContent
import com.puretv.twitch.desktop.ui.screens.FollowingContent
import com.puretv.twitch.desktop.ui.screens.HistoryContent
import com.puretv.twitch.desktop.ui.screens.HomeContent
import com.puretv.twitch.desktop.ui.screens.LoginContent
import com.puretv.twitch.desktop.ui.screens.MultiViewContent
import com.puretv.twitch.desktop.ui.screens.SearchContent
import com.puretv.twitch.desktop.ui.screens.SettingsContent
import com.puretv.twitch.desktop.ui.screens.StreamContent
import com.puretv.twitch.desktop.ui.screens.VodPlayerContent
import com.puretv.twitch.desktop.ui.theme.LocalAmbientClock
import com.puretv.twitch.desktop.ui.theme.LocalQuietMotion
import com.puretv.twitch.desktop.ui.theme.PureTvDesktopTheme
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.RouteDepth
import com.puretv.twitch.desktop.ui.theme.RouteTransition
import com.puretv.twitch.desktop.ui.theme.ShapeIntensity
import com.puretv.twitch.desktop.ui.theme.ThemeVariant
import com.puretv.twitch.desktop.ui.theme.rememberAmbientClock
import com.puretv.twitch.desktop.ui.theme.routeDirection
import com.puretv.twitch.desktop.update.UpdateManager
import com.puretv.twitch.desktop.update.UpdateState
import io.ktor.client.HttpClient
import java.awt.AWTEvent
import java.awt.Frame
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.MouseInfo
import java.awt.Toolkit
import java.awt.Window as AwtWindow
import java.awt.event.AWTEventListener
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.koin.core.Koin
import org.koin.core.parameter.parametersOf

/**
 * The navigation destinations, in rail order. Each carries a filled and an
 * outlined glyph: Material 3 marks the selected destination by filling its icon,
 * so selection survives a greyscale reading of the rail.
 */
enum class Destination(private val labelKey: Str, val icon: ImageVector, val outlineIcon: ImageVector) {
    HOME(Str.NavHome, ExpressiveIcons.Home, ExpressiveIcons.HomeOutlined),
    FOLLOWING(Str.NavFollowing, ExpressiveIcons.Following, ExpressiveIcons.FollowingOutlined),
    BROWSE(Str.NavBrowse, ExpressiveIcons.Browse, ExpressiveIcons.BrowseOutlined),
    SEARCH(Str.NavSearch, ExpressiveIcons.Search, ExpressiveIcons.SearchOutlined),
    HISTORY(Str.NavHistory, ExpressiveIcons.History, ExpressiveIcons.HistoryOutlined),
    SETTINGS(Str.NavSettings, ExpressiveIcons.Settings, ExpressiveIcons.SettingsOutlined),
    ACCOUNT(Str.NavAccount, ExpressiveIcons.Account, ExpressiveIcons.AccountOutlined),
    ;

    val label: String get() = tr(labelKey)
}

internal sealed class Route {
    data object Top : Route()
    data class Category(val gameId: String, val gameName: String) : Route()
    data class Channel(val login: String) : Route()
    data class Stream(val login: String) : Route()
    /** Several live channels at once, opened from [login]'s stream screen. */
    data class Multi(val login: String) : Route()
    data class Vod(val launch: VodLaunch) : Route()
}

private val RAIL_EXPANDED = 236.dp
private val RAIL_COLLAPSED = 88.dp

/**
 * The window's content.
 *
 * [onClose] is the window's own close (the title bar X): it quits PureTV from the main
 * window and closes just this window from any other. Minimizing the main window sends
 * PureTV to the tray only when "Minimize to tray" is on (see main.kt). [onQuit] always exits for real; the updater
 * uses it, because an update that only hid the window would leave PureTV running while
 * the installer replaces its files.
 */
@Composable
fun App(
    koin: Koin,
    windowState: WindowState,
    onClose: () -> Unit,
    onQuit: () -> Unit,
    awtWindow: AwtWindow,
    onWatching: (String?) -> Unit = {},
    windowVisible: Boolean = true,
    // Counts requests to bring the window forward (the tray's Open PureTV, a second launch).
    frontRequests: Int = 0,
    // Which window this is (see WindowRegistry). The defaults are the main window.
    windowId: Int = WindowRegistry.PRIMARY_ID,
    slot: Int = 0,
    start: WindowDestination = WindowDestination.Home,
    // The player of a window other than the main one; null uses the app-wide player.
    playback: WindowPlayback? = null,
) {
    val isPrimary = windowId == WindowRegistry.PRIMARY_ID
    val registry = remember { koin.get<WindowRegistry>() }
    // coil3's setSingletonImageLoaderFactory is itself @Composable and internally
    // memoizes the singleton, so calling it here in the composable body (idempotent
    // factory swap) is the intended usage; it can't be hoisted into remember{}.
    setSingletonImageLoaderFactory { context ->
        ImageLoader.Builder(context)
            // Its own client, with room for more than 5 downloads per host (see IMAGE_HTTP_CLIENT).
            .components { add(KtorNetworkFetcherFactory(httpClient = { koin.get<HttpClient>(IMAGE_HTTP_CLIENT) })) }
            // Bound the on-heap decoded-image cache explicitly. Coil's default is 25% of
            // max heap; on this app's modest heap that competes with playback + chat and
            // feeds GC pauses, so cap it lower and leave the app room.
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.20).build() }
            // Persist fetched avatars/thumbnails across navigation and restarts so they
            // are not re-downloaded + re-decoded every session (desktop had no disk cache
            // by default). One instance app-wide (see DesktopModule), shared with the
            // animated-emote decoder.
            .diskCache { koin.get<DiskCache>() }
            // Short: a thumbnail landing is not an event, and on a grid that staggers in
            // a longer one would still be fading pictures after the cards have landed.
            .crossfade(PureTvMotion.Fast)
            .build()
    }

    val settingsStore = remember { koin.get<DesktopSettingsStore>() }
    val settings by settingsStore.settings.collectAsState()
    val railVm = rememberDesktopViewModel { koin.get<FollowedRailViewModel>() }
    val retained = rememberRetainedScreens(koin)
    val followChanges = remember { koin.get<FollowStatus>().changes }
    LaunchedEffect(railVm, windowVisible) {
        if (!windowVisible) return@LaunchedEffect
        // The list stays current behind other windows and while the rail is hidden by the player.
        launch {
            while (true) {
                delay(FOLLOWING_REFRESH_INTERVAL_MS)
                railVm.refreshIfIdle()
            }
        }
        combine(settingsStore.loggedInState, followChanges) { _, _ -> Unit }.collect { railVm.refresh() }
    }
    val themeVariant = ThemeVariant.fromKey(settings.theme)
    val shapeIntensity = ShapeIntensity.fromKey(settings.shapeIntensity)
    val shell = rememberAppShellController(
        windowState,
        awtWindow,
        initialChatOpen = settingsStore.settings.value.desktopChatOpen,
        onChatOpenChanged = { open -> settingsStore.updateSettings { it.copy(desktopChatOpen = open) } },
    )
    LaunchedEffect(shell) { snapshotFlow { windowState.placement }.collect { shell.onPlacementChanged(it) } }

    val updateManager = remember { koin.get<UpdateManager>() }
    val updateState by updateManager.state.collectAsState()
    var updateDismissed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (isPrimary) updateManager.checkForUpdates() }
    // Which Skia backend (Direct3D, OpenGL, Metal or software) drew the first frame, once a
    // run, so a report of jank can be read against it. Logging only; nothing is changed.
    LaunchedEffect(Unit) {
        if (!isPrimary) return@LaunchedEffect
        withFrameNanos { }
        val api = (awtWindow as? ComposeWindow)?.renderApi ?: return@LaunchedEffect
        TimingLog.log("app.render_api", TimingFileSink.sinceProcessStartMs(), api.name)
    }

    // The Windows animation-effects switch decides whether things move. Read at start and again
    // whenever the window regains focus, which is when someone who just flipped it comes back.
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused) {
        if (windowFocused) {
            PureTvMotion.reduced = !SystemAnimations.enabled()
            registry.focused(windowId)
        }
    }

    val startScreen = remember { start.toStartScreen() }
    // Where the window is, with Back and Forward history (see NavHistory). Read route and
    // destination in composition; long-lived callbacks read history.current instead.
    val history = remember { NavHistory(NavEntry(startScreen.route, startScreen.tab)) }
    val route = history.current.route
    fun go(to: Route) = history.navigate(NavEntry(to, history.current.tab))
    fun goTab(tab: Destination) = history.navigate(NavEntry(Route.Top, tab))
    // Swaps the screen without a history entry: flipping channels, resuming from the tray.
    fun swap(to: Route) = history.replace(NavEntry(to, history.current.tab))
    // Back to wherever the viewer came from; a window that opened here goes to [fallback].
    // Multi-stream is one session for the app, so its grid needs the claim every other way
    // in takes. Back or Forward can land on a multi-stream entry while another window holds
    // it: show the channel in its place instead of a second grid driving the same session.
    fun claimLandedMulti() {
        val r = history.current.route as? Route.Multi ?: return
        if (registry.claimMultiGrid(windowId)) return
        swap(if (r.login.isBlank()) Route.Top else Route.Channel(r.login))
        registry.postNotice(tr(Str.MultiOpenElsewhere))
    }
    fun historyBack(): Boolean = history.back().also { if (it) claimLandedMulti() }
    fun historyForward(): Boolean = history.forward().also { if (it) claimLandedMulti() }
    fun goBack(fallback: Route) { if (!historyBack()) swap(fallback) }
    // The window's live stream, owned here rather than by the stream screen so it can keep
    // playing in the mini player while the viewer looks around (see LivePlayerHost).
    val windowPlayback = remember(playback) { playback ?: koin.get<WindowPlayback>() }
    val liveHost = rememberLivePlayerHost(
        playback = windowPlayback,
        newSession = { login -> koin.get<StreamViewModel> { parametersOf(login, windowPlayback) } },
        // Read when the stream screen closes, by which time the window shows where it went.
        leftFor = {
            when (history.current.route) {
                // Still on the stream: the screen closed because the window did.
                is Route.Stream -> LeftFor.STOP
                is Route.Multi, is Route.Vod -> LeftFor.ANOTHER_PLAYER
                else -> LeftFor.BROWSING
            }
        },
        enabled = { settingsStore.settings.value.miniPlayerOnLeave },
    )
    val dockedSession = liveHost.docked
    // Leaves the stream screen and stops the stream: never docks.
    fun stopStream(fallback: Route) {
        liveHost.stopOnLeave()
        goBack(fallback)
    }
    // Text for the search box when a window opens on a search (see WindowDestination.Search).
    var searchSeed by remember { mutableStateOf(startScreen.searchQuery) }
    // Bumped by Ctrl+K / Ctrl+F to put the cursor in the search box.
    var searchFocus by remember { mutableIntStateOf(0) }
    val windowNotice by registry.notice.collectAsState()
    LaunchedEffect(windowNotice) {
        val shown = windowNotice ?: return@LaunchedEffect
        delay(NOTICE_MS)
        registry.clearNotice(shown)
    }
    PureTvDesktopTheme(variant = themeVariant, shapeIntensity = shapeIntensity) {
        val emoteFrameCache = remember { koin.get<EmoteFrameCache>() }
        // Nothing on a minimized or hidden window is seen, so its clocks stop (audit D20).
        val seen = windowVisible && !windowState.isMinimized
        // One clock for every animated emote in this window (see EmoteClock).
        val emoteClock = rememberEmoteClock(running = seen)
        // One clock for the LIVE pulse and the skeleton shimmer (see AmbientClock).
        val ambientClock = rememberAmbientClock(running = seen)
        val streamPrewarm = remember {
            val cache = koin.get<PlayableStreamCache>()
            val prewarm: (String) -> Unit = { login -> cache.prewarm(login) }
            prewarm
        }
        CompositionLocalProvider(
            LocalAppShell provides shell,
            LocalAwtWindow provides awtWindow,
            LocalWindowPlayback provides playback,
            LocalEmoteAnimation provides settings.animateEmotes,
            LocalEmoteFrameCache provides emoteFrameCache,
            LocalEmoteClock provides emoteClock,
            LocalAmbientClock provides ambientClock,
            LocalStreamPrewarm provides streamPrewarm,
            // Decoration that loops (the LIVE pulse) stops while a video is playing.
            // The mini player counts: it is a video playing.
            LocalQuietMotion provides (route is Route.Stream || route is Route.Multi || route is Route.Vod || dockedSession != null),
        ) {
            var railExpanded by remember { mutableStateOf(true) }
            val c = PureTvTheme.colors
            val shapes = PureTvTheme.shapes
            // The row a stream is opened from is remembered for channel flipping; entry
            // points that are not a row (rail, search, following, notifications) clear it.
            val flipOrigin = remember { koin.get<FlipOrigin>() }

            // What the rest of the app can ask of this window: a go-live toast opening a stream, a
            // card opening a screen, coming forward, showing the multi-stream grid.
            // The OS title names the screen, so Alt+Tab tells the windows apart.
            val destination = history.current.tab
            LaunchedEffect(route, destination) { registry.setTitle(windowId, windowTitle(slot, screenName(route, destination))) }
            // Ctrl (Cmd on macOS) held while a card is clicked opens it in a new window instead of here.
            val windowInfo = LocalWindowInfo.current
            fun ctrlHeld() = ShortcutKey.isHeld(windowInfo.keyboardModifiers)
            fun openChannel(login: String) {
                if (ctrlHeld()) openInNewWindow(WindowDestination.Channel(login)) else go(Route.Channel(login))
            }
            // The channel name in a player's top bar. Leaving the player here takes fullscreen,
            // theater and the mini player with it; a Ctrl-click keeps watching and opens the
            // page in a new window instead.
            fun openChannelFromPlayer(login: String) {
                if (login.isBlank()) return
                if (!ctrlHeld()) shell.exitImmersive()
                openChannel(login)
            }
            fun openCategory(gameId: String, gameName: String) {
                if (ctrlHeld()) openInNewWindow(WindowDestination.Category(gameId, gameName)) else go(Route.Category(gameId, gameName))
            }
            // Live cards, the hero, live rail rows and live follows play the stream directly.
            // Already watching, another live follow from the rail swaps the stream in place.
            fun watchStream(login: String) {
                when {
                    ctrlHeld() -> openInNewWindow(WindowDestination.Stream(login))
                    history.current.route is Route.Stream -> swap(Route.Stream(login))
                    else -> go(Route.Stream(login))
                }
            }
            // What a click on a live channel in a list does is the viewer's call (Settings >
            // Browsing). While a stream is already playing, another live follow swaps in
            // place whatever the setting says: they are watching, and a page would stop it.
            fun openStream(login: String) {
                val pageFirst = LiveOpen.parse(settingsStore.settings.value.desktopLiveOpen) == LiveOpen.PAGE
                if (pageFirst && history.current.route !is Route.Stream) openChannel(login) else watchStream(login)
            }
            DisposableEffect(registry, windowId) {
                fun front() {
                    (awtWindow as? Frame)?.let { f ->
                        if (f.extendedState and Frame.ICONIFIED != 0) f.extendedState = f.extendedState and Frame.ICONIFIED.inv()
                    }
                    awtWindow.toFront()
                    awtWindow.requestFocus()
                }
                val host = object : WindowHost {
                    override fun navigate(destination: WindowDestination) = onUiThread {
                        val where = destination
                        val target = where.toStartScreen()
                        shell.exitImmersive()
                        flipOrigin.record(emptyList()) // opened from a notification or menu, not from a row
                        // A screen opened on top of a tab keeps the tab; a tab destination switches to it.
                        val switchesTab = where is WindowDestination.Home || where is WindowDestination.Search || where is WindowDestination.Category
                        history.navigate(NavEntry(target.route, if (switchesTab) target.tab else history.current.tab))
                        if (where is WindowDestination.Search) searchSeed = target.searchQuery
                    }
                    override fun bringToFront() = onUiThread { front() }
                    override fun openMultiGrid() = onUiThread {
                        if (!registry.claimMultiGrid(windowId)) return@onUiThread
                        shell.exitImmersive()
                        if (history.current.route !is Route.Multi) go(Route.Multi(""))
                        front()
                    }
                }
                registry.attach(windowId, host)
                onDispose { registry.detach(windowId, host) }
            }
            // Window shortcuts (see appShortcutFor) and the mouse's Back and Forward buttons.
            // Only the window that has the keyboard (or the click) answers.
            fun isPlayerRoute(r: Route) = r is Route.Stream || r is Route.Multi || r is Route.Vod
            fun onShortcut(s: AppShortcut): Boolean {
                val here = history.current.route
                when (s) {
                    AppShortcut.NewWindow -> openInNewWindow(WindowDestination.Home)
                    AppShortcut.Back, AppShortcut.Forward -> {
                        val can = if (s == AppShortcut.Back) history.canGoBack else history.canGoForward
                        if (!can) return false
                        // Leaving a player takes fullscreen, theater and the mini player with it.
                        if (isPlayerRoute(here)) shell.exitImmersive()
                        if (s == AppShortcut.Back) historyBack() else historyForward()
                    }
                    // Not over a playing video: these keys are the player's to leave alone.
                    AppShortcut.Search -> {
                        if (isPlayerRoute(here)) return false
                        searchFocus++
                        goTab(Destination.SEARCH)
                    }
                    AppShortcut.Settings -> {
                        if (isPlayerRoute(here)) return false
                        goTab(Destination.SETTINGS)
                    }
                }
                return true
            }
            DisposableEffect(awtWindow) {
                val dispatcher = KeyEventDispatcher { e ->
                    if (e.id != KeyEvent.KEY_PRESSED) return@KeyEventDispatcher false
                    val s = appShortcutFor(e.keyCode, shortcut = ShortcutKey.isDown(e), alt = e.isAltDown, shift = e.isShiftDown)
                        ?: return@KeyEventDispatcher false
                    if (!AppWindows.handlesKeys(awtWindow)) return@KeyEventDispatcher false
                    onShortcut(s)
                }
                val mouse = AWTEventListener { event ->
                    val e = event as? MouseEvent ?: return@AWTEventListener
                    if (e.id != MouseEvent.MOUSE_RELEASED) return@AWTEventListener
                    val s = appShortcutForMouseButton(e.button) ?: return@AWTEventListener
                    val w = e.component as? AwtWindow ?: SwingUtilities.getWindowAncestor(e.component) ?: return@AWTEventListener
                    // This window, or the click-through overlay it lays over its video.
                    if (w !== awtWindow && !(w.owner === awtWindow && !w.focusableWindowState)) return@AWTEventListener
                    if (onShortcut(s)) e.consume()
                }
                val kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager()
                kfm.addKeyEventDispatcher(dispatcher)
                Toolkit.getDefaultToolkit().addAWTEventListener(mouse, AWTEvent.MOUSE_EVENT_MASK)
                onDispose {
                    kfm.removeKeyEventDispatcher(dispatcher)
                    Toolkit.getDefaultToolkit().removeAWTEventListener(mouse)
                }
            }
            // Closing a window other than the main one leaves no mini player or fullscreen behind.
            DisposableEffect(shell) { onDispose { if (!isPrimary) shell.exitImmersive() } }
            // Go-live toasts skip the channel that is open on screen. Multi-stream tells the
            // notifier about its own tiles (and clears them when it closes).
            LaunchedEffect(route, windowVisible, dockedSession) {
                val r = route
                onWatching(
                    when {
                        !windowVisible -> null
                        r is Route.Stream -> r.login
                        // The mini player's channel is on screen too.
                        else -> dockedSession?.login
                    },
                )
            }
            // One sleep timer for watching: it carries from a stream into multi-stream and back,
            // and is off again once PureTV is on any other screen.
            val multiSession = remember { koin.get<MultiSession>() }
            val sleep = multiSession.sleep
            val multiRunning by multiSession.current.collectAsState()
            // Streams in their own windows are being watched too, wherever the main window is, and so
            // is a stream in any other PureTV window: the timer stays while any of them watches.
            // The mini player is still watching: it keeps the window's player in use and the
            // sleep timer running.
            val miniUp = dockedSession != null
            LaunchedEffect(route, miniUp) {
                registry.setActivity(
                    windowId,
                    playing = route is Route.Stream || route is Route.Vod || miniUp,
                    watching = route is Route.Stream || route is Route.Multi || miniUp,
                )
            }
            val allWindows by registry.windows.collectAsState()
            val watching = allWindows.any { it.watching } || multiRunning != null
            LaunchedEffect(watching) { if (!watching) sleep.set(0) }
            // The player screens tick the timer, but a stream docked in the corner has none up:
            // without this the docked stream played on past its time, and going back to it
            // stopped it at once on the stale deadline. The expiry below closes the mini player.
            val miniTicksSleep = miniUp && !isPlayerRoute(route)
            LaunchedEffect(miniTicksSleep, sleep.ui.running) {
                while (miniTicksSleep && sleep.ui.running) {
                    delay(1_000)
                    sleep.tick()
                }
            }
            // The timer ran out: whatever this window plays stops, wherever the timer was started.
            // Every window acts on each expiry once, whichever window's tick noticed it.
            val expiryGate = remember { SleepExpiryGate(sleep.expiryCount) }
            val expiries = sleep.expiryCount
            LaunchedEffect(expiries) {
                if (!expiryGate.take(expiries)) return@LaunchedEffect
                shell.exitImmersive() // fullscreen, theater and the mini player
                multiSession.end()
                // A stream in the corner stops with the rest.
                liveHost.close()
                // In place: the player gives way to its channel, and Back still leads where it did.
                when (val r = history.current.route) {
                    is Route.Stream -> {
                        liveHost.stopOnLeave()
                        swap(Route.Channel(r.login))
                    }
                    is Route.Vod -> swap(Route.Channel(r.launch.channelLogin))
                    is Route.Multi -> swap(if (r.login.isBlank()) Route.Top else Route.Channel(r.login))
                    else -> Unit
                }
            }
            // This window's place on the desktop, for the windows popped out of multi-stream to open elsewhere.
            LaunchedEffect(multiSession, awtWindow) {
                if (isPrimary) multiSession.mainBounds = { MiniRect(awtWindow.x, awtWindow.y, awtWindow.width, awtWindow.height) }
            }
            // Multi-stream is one session for the app: only one window shows its grid at a time.
            LaunchedEffect(route is Route.Multi) { if (route !is Route.Multi) registry.releaseMultiGrid(windowId) }
            // The mini player is only ever a stream's: any other screen, and any request to bring
            // PureTV forward, puts the normal window back, so it can never be left stuck small.
            LaunchedEffect(route) { if (route !is Route.Stream) shell.exitMini() }
            LaunchedEffect(frontRequests) { if (frontRequests > 0) shell.exitMini() }
            // Hidden in the tray, nothing should keep playing or keep chat sockets open:
            // leaving the stream (or VOD) route disposes its player and chat. The stream or
            // VOD is remembered and opens again when the window comes back, so hiding to the
            // tray never drops someone on Home (issue #40).
            var resumeRoute by remember { mutableStateOf<Route?>(null) }
            LaunchedEffect(windowVisible) {
                if (windowVisible) {
                    // Only while still on the Home the hide left: a go-live toast or a
                    // `--channel` launch that brought the window back has already opened
                    // its own stream, and that one wins.
                    if (history.current.route == Route.Top) resumeRoute?.let { swap(it) }
                    resumeRoute = null
                    return@LaunchedEffect
                }
                // Streams in their own windows stop too: the session ends and its windows close.
                if (isPrimary) multiSession.end()
                // So does a stream in the mini player. The page under it is where the viewer
                // was, so the window comes back there, without the stream.
                liveHost.close()
                val playing = history.current.route
                if (playing is Route.Stream || playing is Route.Multi || playing is Route.Vod) {
                    shell.exitImmersive()
                    // Multi-stream ended with its session, so the window comes back on the stream it started from.
                    resumeRoute = if (playing is Route.Multi) Route.Stream(playing.login) else playing
                    // Stopped, not docked: nothing plays in the tray.
                    if (playing is Route.Stream) liveHost.stopOnLeave()
                    swap(Route.Top)
                }
            }
            // Turning the setting off closes a mini player that is up.
            LaunchedEffect(settings.miniPlayerOnLeave) { liveHost.settingChanged(settings.miniPlayerOnLeave) }
            // Another player opened while the mini player was up (a past broadcast, a clip,
            // multi-stream): the live stream gives way. After the new screen has taken the
            // player, as a stream replaced by a flip does, so the stop cannot reach it.
            val anotherPlayer = route is Route.Multi || route is Route.Vod
            SideEffect { if (anotherPlayer) liveHost.anotherPlayerOpened() }
            // The mini player only shows in the normal window. A way out of a stream that left
            // theater or fullscreen on would hide it and leave only its sound: put the window back.
            val miniHidden = dockedSession != null && !isPlayerRoute(route) && shell.isImmersive
            LaunchedEffect(miniHidden) { if (miniHidden) shell.exitImmersive() }

            // The window ground is the DEEPEST surface in the ladder, so the rail and
            // the content pane read as two cards floating on it. That separation is
            // what the 8dp gutter and the 28dp pane corners are for; without the
            // darker ground they would just look like arbitrary rounding.
            val contextMenus = remember { ContextMenuHost() }
            Surface(modifier = Modifier.fillMaxSize(), color = c.surfaceLowest) {
                CompositionLocalProvider(LocalContextMenuHost provides contextMenus) {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (shell.playerMode != PlayerMode.FULLSCREEN && shell.playerMode != PlayerMode.MINI) {
                        CustomTitleBar(
                            shell = shell,
                            onClose = onClose,
                            awtWindow = awtWindow,
                            notice = windowNotice,
                            onNewWindow = { openInNewWindow(WindowDestination.Home) },
                            canGoBack = history.canGoBack,
                            canGoForward = history.canGoForward,
                            onBack = { onShortcut(AppShortcut.Back) },
                            onForward = { onShortcut(AppShortcut.Forward) },
                        )
                        UpdateBanner(
                            state = if (updateDismissed) UpdateState.Idle else updateState,
                            onUpdate = {
                                val s = updateState
                                if (s is UpdateState.Available) updateManager.downloadAndInstall(s.info, onQuit)
                                else updateManager.checkForUpdates(force = true)
                            },
                            onOpenReleasePage = { url -> openInBrowser(url) },
                            onDismiss = { updateDismissed = true },
                            updateLabel = tr(if (updateManager.canSelfInstall) Str.Update else Str.Download),
                        )
                    }

                    // Immersive playback drops the gutter so the video fills the window
                    // edge to edge; the pane's rounding goes with it, since a rounded
                    // corner over a black video surface would just show the ground.
                    // Not animated: only a player screen goes immersive, and easing the
                    // gutter would resize the native video surface on every frame. The
                    // rail leaves in the same frame (it has no exit), so the shell
                    // switches in one step and the video resizes once.
                    val gutter = if (shell.isImmersive) 0.dp else 8.dp
                    val paneCorner = if (shell.isImmersive) 0.dp else shapes.pane

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(start = gutter, end = gutter, bottom = gutter),
                        horizontalArrangement = Arrangement.spacedBy(gutter),
                    ) {
                        AnimatedVisibility(
                            visible = !shell.isImmersive,
                            enter = PureTvMotion.railEnter(),
                            exit = ExitTransition.None,
                        ) {
                            NavigationRail(
                                koin = koin,
                                railVm = railVm,
                                expanded = railExpanded,
                                // Beside a playing video the width change is one step, not a sweep
                                // that resizes the native surface on every frame.
                                // The mini player too: a sweep would slide its video along every frame.
                                animateWidth = route !is Route.Stream && route !is Route.Multi && route !is Route.Vod && dockedSession == null,
                                onToggleExpanded = { railExpanded = !railExpanded },
                                selected = destination,
                                onSelect = { goTab(it) },
                                onOpenChannel = { login ->
                                    flipOrigin.record(emptyList()) // the rail has no row to flip through
                                    openChannel(login)
                                },
                                onOpenStream = { login ->
                                    flipOrigin.record(emptyList()) // the rail has no row to flip through
                                    openStream(login)
                                },
                                onResumeVod = { launch -> go(Route.Vod(launch)) },
                                onSignIn = { goTab(Destination.ACCOUNT) },
                            )
                        }

                        // Which way the next screen travels: deeper (+1) comes in from the right, back
                        // (-1) from the left, a sideways move (another top-level tab) rises in place.
                        val depth = when (route) {
                            Route.Top -> RouteDepth.Top
                            is Route.Category, is Route.Channel -> RouteDepth.Detail
                            else -> RouteDepth.Player
                        }
                        val previousDepth = remember { arrayOf(depth) }
                        val routeKey: Any = if (route == Route.Top) destination else route
                        val direction = remember(routeKey) { routeDirection(previousDepth[0], depth) }
                        SideEffect { previousDepth[0] = depth }

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(paneCorner.coerceAtLeast(0.dp)))
                                .background(c.surface),
                        ) {
                            // The three player screens host the native video surface and swap
                            // instantly: nothing is faded or moved around it. Every other screen
                            // eases in (see RouteTransition).
                            when (val r = route) {
                                is Route.Stream -> StreamContent(
                                    koin = koin,
                                    channelLogin = r.login,
                                    // Back to wherever the stream was opened from; a window opened on it goes to its channel.
                                    // Leaving takes theater and fullscreen with it, as Alt+Left does, so
                                    // the page behind (and the mini player over it) is the normal window.
                                    onBack = {
                                        shell.exitImmersive()
                                        goBack(Route.Channel(r.login))
                                    },
                                    onRequestSignIn = { goTab(Destination.ACCOUNT) },
                                    // Channel flipping swaps the stream in place.
                                    onFlip = { login -> swap(Route.Stream(login)) },
                                    onOpenMultiView = {
                                        shell.exitImmersive()
                                        if (registry.claimMultiGrid(windowId)) {
                                            go(Route.Multi(r.login))
                                        } else {
                                            // Multi-stream is one session: it is open in another window.
                                            registry.postNotice(tr(Str.MultiOpenElsewhere))
                                            registry.showMultiGridHolder(except = windowId)
                                        }
                                    },
                                    sleep = sleep,
                                    onOpenChannel = { openChannelFromPlayer(r.login) },
                                    live = liveHost,
                                    onStop = { stopStream(Route.Channel(r.login)) },
                                )
                                is Route.Multi -> MultiViewContent(
                                    koin = koin,
                                    initialLogin = r.login,
                                    onBack = { goBack(if (r.login.isBlank()) Route.Top else Route.Channel(r.login)) },
                                    onWatchSingle = { login -> go(Route.Stream(login)) },
                                    sleep = sleep,
                                    onRequestSignIn = { goTab(Destination.ACCOUNT) },
                                )
                                // Keyed by what plays, so a clip's "Watch full video" (one Vod route to
                                // another) builds a fresh screen rather than one holding the clip's handlers.
                                is Route.Vod -> key(r.launch.playerKey) {
                                    VodPlayerContent(
                                        koin = koin,
                                        launch = r.launch,
                                        onBack = { goBack(Route.Channel(r.launch.channelLogin)) },
                                        onOpenChannel = { openChannelFromPlayer(r.launch.channelLogin) },
                                        onWatchVod = { launch -> go(Route.Vod(launch)) },
                                    )
                                }
                                is Route.Channel -> RouteTransition(routeKey, direction) {
                                    ChannelContent(
                                        koin = koin,
                                        channelLogin = r.login,
                                        onWatch = { go(Route.Stream(r.login)) },
                                        onPlayVod = { launch -> go(Route.Vod(launch)) },
                                        onPlayClip = { clip -> go(Route.Vod(VodLaunch.forClip(clip))) },
                                        onBack = { goBack(Route.Top) },
                                    )
                                }
                                is Route.Category -> RouteTransition(routeKey, direction) {
                                    CategoryContent(
                                        koin = koin,
                                        gameId = r.gameId,
                                        gameName = r.gameName,
                                        onOpenStream = { login -> openStream(login) },
                                        onBack = { goBack(Route.Top) },
                                    )
                                }
                                Route.Top -> RouteTransition(routeKey, direction) { when (destination) {
                                    Destination.HOME -> HomeContent(
                                        koin = koin,
                                        viewModel = retained.home(),
                                        gridState = retained.homeGrid,
                                        stagger = retained.homeStagger,
                                        onOpenChannel = { login -> openChannel(login) },
                                        onOpenStream = { login -> openStream(login) },
                                        onResumeVod = { launch -> go(Route.Vod(launch)) },
                                        onOpenCategory = { gameId, gameName -> openCategory(gameId, gameName) },
                                        onOpenBrowse = { goTab(Destination.BROWSE) },
                                        onSignIn = { goTab(Destination.ACCOUNT) },
                                    )
                                    Destination.FOLLOWING -> FollowingContent(
                                        viewModel = railVm,
                                        onOpenChannel = { login ->
                                            flipOrigin.record(emptyList()) // flips use the live follows
                                            openChannel(login)
                                        },
                                        onOpenStream = { login ->
                                            flipOrigin.record(emptyList()) // flips use the live follows
                                            openStream(login)
                                        },
                                        onSignIn = { goTab(Destination.ACCOUNT) },
                                        gridState = retained.followingGrid,
                                    )
                                    Destination.BROWSE -> BrowseContent(
                                        koin = koin,
                                        onOpenCategory = { gameId, gameName -> openCategory(gameId, gameName) },
                                        viewModel = retained.browse(),
                                        gridState = retained.browseGrid,
                                    )
                                    Destination.SEARCH -> SearchContent(
                                        onOpenStream = { login ->
                                            flipOrigin.record(emptyList())
                                            openStream(login)
                                        },
                                        koin = koin,
                                        onOpenChannel = { login ->
                                            flipOrigin.record(emptyList()) // search results are not a row to flip through
                                            openChannel(login)
                                        },
                                        initialQuery = searchSeed,
                                        focusRequests = searchFocus,
                                        onOpenCategory = { gameId, gameName, query ->
                                            searchSeed = query
                                            openCategory(gameId, gameName)
                                        },
                                    )
                                    Destination.HISTORY -> HistoryContent(
                                        viewModel = rememberDesktopViewModel { koin.get<HistoryViewModel>() },
                                        onOpen = { target ->
                                            flipOrigin.record(emptyList()) // history is not a row to flip through
                                            target.toRoute()?.let { go(it) }
                                        },
                                    )
                                    Destination.SETTINGS -> SettingsContent(koin = koin, onExit = onQuit)
                                    Destination.ACCOUNT -> LoginContent(koin = koin)
                                } }
                            }

                            // The stream the viewer left, still playing, over the page in the
                            // bottom-right corner (see LiveMiniPlayer). Only in the normal window:
                            // fullscreen, theater and the shrunken window are a stream screen's.
                            val mini = dockedSession
                            if (mini != null && !isPlayerRoute(route) && !shell.isImmersive) {
                                LiveMiniPlayer(
                                    host = liveHost,
                                    session = mini,
                                    onExpand = {
                                        liveHost.expandTarget()?.let { login ->
                                            flipOrigin.record(emptyList()) // not opened from a row
                                            go(Route.Stream(login))
                                        }
                                    },
                                    onClose = { liveHost.close() },
                                    sleepWarning = sleep.ui.warning,
                                    sleepRunning = sleep.ui.running,
                                    onActivity = { sleep.onActivity() },
                                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                                )
                            }
                        }
                    }
                }
                ContextMenuPopup(contextMenus)
                }
            }
        }
    }
}

/** Runs [block] on the UI thread: windows are asked to move from threads of all kinds. */
private fun onUiThread(block: () -> Unit) {
    if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeLater(block)
}

// ── Custom title bar ───────────────────────────────────────────────────────────

@Composable
private fun CustomTitleBar(
    shell: AppShellController,
    onClose: () -> Unit,
    awtWindow: AwtWindow,
    notice: String?,
    onNewWindow: () -> Unit,
    canGoBack: Boolean,
    canGoForward: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
) {
    val c = PureTvTheme.colors

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(c.surfaceLowest),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Drag zone, filling available width to the left of the window buttons.
        // A press alone does NOTHING heavy: the native OS move loop
        // (WindowsNative.startWindowDrag) BLOCKS the EDT until mouse-release, so
        // entering it on every button-down, even a plain click, froze the UI for
        // the whole press. Instead we wait for real drag INTENT (the pointer moving
        // past a small threshold while held); only then do we hand the gesture to
        // Windows, which gives us Aero Snap / Snap Layouts for free. A double-click
        // toggles maximize, matching native title-bar behavior. If the native call
        // is unavailable we fall back to manual repositioning so the bar is never
        // "stuck".
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(start = 16.dp + WindowChrome.leadingInset())
                .pointerInput(awtWindow) {
                    // Linux: the window manager's title bar moves and maximizes the window.
                    if (!WindowChrome.headerMovesWindow()) return@pointerInput
                    var lastDownTime = 0L
                    var manualDrag = false
                    // armed: pressed on the caption and eligible to start a drag (not a
                    // double-click, not maximized) but no drag intent yet.
                    // handedOff: this press already started a drag (native or manual),
                    // so further Moves don't re-trigger the handoff.
                    var armed = false
                    var handedOff = false
                    var winX0 = 0; var winY0 = 0
                    var ptrX0 = 0; var ptrY0 = 0
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val change = ev.changes.firstOrNull()
                            when (ev.type) {
                                PointerEventType.Press -> {
                                    val t = change?.uptimeMillis ?: 0L
                                    armed = false; manualDrag = false; handedOff = false
                                    if (t - lastDownTime in 1..400) {
                                        // Double-click on the caption → maximize/restore.
                                        shell.toggleMaximize()
                                        lastDownTime = 0L
                                    } else if (shell.isMaximized) {
                                        // Maximized = locked. Ignore drags so the filled window
                                        // can't be nudged or accidentally un-maximized mid-drag.
                                        // Restore it first via the maximize button (or a
                                        // double-click), and then it's draggable again: a
                                        // calmer, more predictable feel than Windows' default.
                                        lastDownTime = t
                                    } else {
                                        lastDownTime = t
                                        // Record the press anchor (screen coords) and arm, but do
                                        // NOT enter the blocking OS move loop yet. We only commit to
                                        // a drag once the pointer actually moves (see Move below), so
                                        // a plain click never stalls the EDT.
                                        val press = MouseInfo.getPointerInfo().location
                                        ptrX0 = press.x; ptrY0 = press.y
                                        armed = true
                                    }
                                }
                                PointerEventType.Move -> if (change?.pressed == true && (armed || manualDrag)) {
                                    // Only hit MouseInfo (a native round-trip) while a press is
                                    // actually in progress, never on a plain hover-move.
                                    val p = MouseInfo.getPointerInfo().location
                                    if (armed && !handedOff &&
                                        kotlin.math.abs(p.x - ptrX0) + kotlin.math.abs(p.y - ptrY0) > DRAG_THRESHOLD
                                    ) {
                                        // Drag intent confirmed, so hand the gesture to the OS now.
                                        // startWindowDrag BLOCKS in the OS move loop until release
                                        // *if* it takes over; if it returns almost immediately it
                                        // didn't engage, so we drive a manual drag instead (the bar
                                        // is never left unresponsive).
                                        handedOff = true
                                        val startNs = System.nanoTime()
                                        val native = WindowsNative.startWindowDrag(awtWindow)
                                        val blockedMs = (System.nanoTime() - startNs) / 1_000_000
                                        if (!native || blockedMs < 60) {
                                            winX0 = awtWindow.location.x; winY0 = awtWindow.location.y
                                            manualDrag = true
                                        } else {
                                            // Native move loop just ended (mouse released). The OS
                                            // snap engine doesn't engage for a synthesized HTCAPTION
                                            // drag, so snap it ourselves if it was dragged to an edge.
                                            armed = false
                                            snapOnDrop(shell, ptrX0, ptrY0)
                                        }
                                    } else if (manualDrag && change?.pressed == true) {
                                        awtWindow.setLocation(winX0 + p.x - ptrX0, winY0 + p.y - ptrY0)
                                    }
                                }
                                PointerEventType.Release -> {
                                    if (manualDrag) snapOnDrop(shell, ptrX0, ptrY0)
                                    armed = false; manualDrag = false; handedOff = false
                                }
                            }
                        }
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppMark(size = 26.dp, corner = 9.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                "PureTV for Twitch",
                color = c.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
            )
            if (notice != null) {
                Spacer(Modifier.width(16.dp))
                Text(
                    notice,
                    color = c.primary,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Window control buttons, outside the drag zone so clicks are not swallowed.
        // Back and Forward (Alt+Left / Alt+Right, the mouse's side buttons) lead the group,
        // dimmed while there is nowhere to go.
        WinButton(onClick = onBack, enabled = canGoBack) { NavArrow(ExpressiveIcons.Back, tr(Str.Back)) }
        WinButton(onClick = onForward, enabled = canGoForward) { NavArrow(ExpressiveIcons.Forward, tr(Str.Forward)) }
        WinButton(onClick = onNewWindow) { NewWindowIcon() }
        // macOS and Linux keep the system's own window buttons (see WindowChrome).
        if (WindowChrome.customFrame()) {
            WinButton(onClick = { shell.minimize() }) { MinimizeIcon() }
            WinButton(onClick = { shell.toggleMaximize() }) { MaximizeIcon(shell.isMaximized) }
            WinButton(onClick = onClose, isClose = true) {
                Icon(ExpressiveIcons.Close, tr(Str.Close), tint = PureTvTheme.colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(Modifier.width(8.dp))
    }
}

/**
 * The app mark: a rounded-square primary chip holding the PureTV "P". It morphs to a full
 * circle on hover, which is the smallest and most-seen instance of the shape
 * language the rest of the app is built on.
 */
@Composable
private fun AppMark(
    size: androidx.compose.ui.unit.Dp,
    corner: androidx.compose.ui.unit.Dp,
) {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val radius by animateDpAsState(if (hovered) size / 2 else corner, PureTvMotion.morph(), label = "appMark")

    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(radius.coerceAtLeast(0.dp)))
            .background(c.primary)
            .hoverable(interaction),
        contentAlignment = Alignment.Center,
    ) {
        Icon(pureTvMark(withTv = size >= 40.dp), contentDescription = null, tint = c.onPrimary, modifier = Modifier.fillMaxSize(0.62f))
    }
}

/**
 * Manhattan distance in screen px the pointer must travel while pressed before a
 * title-bar press is treated as a drag (and the blocking OS move loop is entered).
 * Small enough to feel immediate, large enough that a plain click never qualifies.
 */
private const val DRAG_THRESHOLD = 4

/** How long a message in the title bar (why a window did not open) stays. */
private const val NOTICE_MS = 5_000L

/**
 * Snaps the window when a title-bar drag is released at a screen edge. Requires
 * real movement from the [pressX]/[pressY] button-down point (screen coords) so a
 * plain click, even on a window already sitting at the top of the screen, never
 * triggers a snap.
 */
private fun snapOnDrop(shell: AppShellController, pressX: Int, pressY: Int) {
    val rel = MouseInfo.getPointerInfo().location
    if (kotlin.math.abs(rel.x - pressX) + kotlin.math.abs(rel.y - pressY) > 24) {
        shell.snapForDrop(rel)
    }
}

/**
 * Window control. Round at rest like every other icon affordance; close morphs
 * into the error container so the destructive one is unmistakable without
 * needing a different icon.
 */
@Composable
private fun WinButton(onClick: () -> Unit, isClose: Boolean = false, enabled: Boolean = true, content: @Composable () -> Unit) {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(36.dp)
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = 18.dp,
                hoverRadius = if (isClose) 12.dp else PureTvTheme.shapes.pillMorph,
                color = Color.Transparent,
                hoverColor = if (isClose) c.errorContainer else c.surfaceHigh,
                enabled = enabled,
            ),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** A Back or Forward arrow, sized to sit with the window buttons' line glyphs. */
@Composable
private fun NavArrow(icon: ImageVector, description: String) {
    Icon(icon, description, tint = PureTvTheme.colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
}

/** A plus: open another PureTV window (Ctrl+N). */
@Composable
private fun NewWindowIcon() {
    val color = PureTvTheme.colors.onSurfaceVariant
    Box(
        Modifier.size(14.dp).drawBehind {
            val w = 1.5.dp.toPx()
            drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = w)
            drawLine(color, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), strokeWidth = w)
        },
    )
}

@Composable
private fun MinimizeIcon() {
    Box(
        Modifier
            .size(width = 12.dp, height = 1.5.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(PureTvTheme.colors.onSurfaceVariant),
    )
}

@Composable
private fun MaximizeIcon(isMaximized: Boolean) {
    val color = PureTvTheme.colors.onSurfaceVariant
    Box(
        Modifier.size(11.dp).drawBehind {
            val s = Stroke(width = 1.5.dp.toPx())
            val r = CornerRadius(3.dp.toPx())
            if (isMaximized) {
                val pad = 2.dp.toPx()
                drawRoundRect(color, topLeft = Offset(pad, 0f), size = Size(size.width - pad, size.height - pad), cornerRadius = r, style = s)
                drawRoundRect(color, topLeft = Offset(0f, pad), size = Size(size.width - pad, size.height - pad), cornerRadius = r, style = s)
            } else {
                drawRoundRect(color, cornerRadius = r, style = s)
            }
        },
    )
}

// ── Navigation rail ────────────────────────────────────────────────────────────

/**
 * The Material 3 Expressive navigation rail: a tonal card that expands from an
 * icon strip to a full-width panel carrying labels and the live-follow list.
 *
 * Collapsing is a deliberate affordance rather than a breakpoint. On a stream
 * page the rail is dead weight, and 148dp of width matters at 1280px; the user
 * decides, and the width eases on the shared move curve so the whole shell moves
 * as one thing. Beside a playing video ([animateWidth] false) it changes in one step.
 */
@Composable
private fun NavigationRail(
    koin: Koin,
    railVm: FollowedRailViewModel,
    expanded: Boolean,
    animateWidth: Boolean,
    onToggleExpanded: () -> Unit,
    selected: Destination,
    onSelect: (Destination) -> Unit,
    onOpenChannel: (String) -> Unit,
    onOpenStream: (String) -> Unit,
    onResumeVod: (VodLaunch) -> Unit,
    onSignIn: () -> Unit,
) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    val railState by railVm.state.collectAsState()
    val railSettingsStore = remember { koin.get<DesktopSettingsStore>() }
    val railSettings by railSettingsStore.settings.collectAsState()
    val width by animateDpAsState(
        targetValue = if (expanded) RAIL_EXPANDED else RAIL_COLLAPSED,
        // Structural: it feeds layout, so no overshoot (see PureTvMotion.MorphSpring).
        animationSpec = if (animateWidth) PureTvMotion.move() else snap(),
        label = "railWidth",
    )

    // Resume is only offered when there is genuinely something to resume, so the
    // most prominent control in the rail is never a dead button.
    val watchStore = remember { koin.get<WatchProgressStore>() }
    val progress by watchStore.progress.collectAsState()
    val resumable = remember(progress) { watchStore.continueWatching().firstOrNull() }

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(width)
            .clip(shapes.paneShape)
            .background(c.surfaceContainer)
            .clipToBounds()
            .padding(vertical = 12.dp),
    ) {
        RailRow(
            onClick = onToggleExpanded,
            expanded = expanded,
            height = 52.dp,
            restRadius = 20.dp,
            hoverRadius = shapes.pillMorph,
            color = Color.Transparent,
            hoverColor = c.surfaceHigh,
            icon = ExpressiveIcons.Menu,
            iconTint = c.onSurface,
            contentDescription = tr(if (expanded) Str.RailCollapse else Str.RailExpand),
        ) {
            Text(
                "PureTV",
                style = MaterialTheme.typography.titleLarge,
                color = c.onSurface,
                maxLines = 1,
                softWrap = false,
            )
        }

        Spacer(Modifier.height(8.dp))

        if (resumable != null) {
            RailRow(
                onClick = { onResumeVod(VodLaunch(resumable.vodId, resumable.channelLogin, resumable.title, resumable.thumbnailUrl)) },
                expanded = expanded,
                height = 60.dp,
                restRadius = 20.dp,
                hoverRadius = 30.dp,
                color = c.primaryContainer,
                hoverColor = c.primary,
                icon = ExpressiveIcons.Resume,
                iconTint = c.onPrimaryContainer,
                contentDescription = tr(Str.ResumeWatching),
            ) {
                Text(
                    tr(Str.Resume),
                    style = MaterialTheme.typography.labelLarge,
                    color = c.onPrimaryContainer,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Spacer(Modifier.height(16.dp))
        }

        val navRows: @Composable () -> Unit = { Destination.entries.forEach { dest ->
                val isSelected = dest == selected
                val liveCount = railState.live.size
                RailRow(
                    onClick = { onSelect(dest) },
                    expanded = expanded,
                    height = 56.dp,
                    restRadius = 28.dp,
                    hoverRadius = 16.dp,
                    color = if (isSelected) c.secondaryContainer else Color.Transparent,
                    hoverColor = if (isSelected) c.secondaryContainer else c.surfaceHigh,
                    icon = if (isSelected) dest.icon else dest.outlineIcon,
                    iconTint = if (isSelected) c.onSecondaryContainer else c.onSurfaceVariant,
                    contentDescription = dest.label,
                    trailing = {
                        // The live count belongs to Following and only means something when
                        // signed in with someone actually streaming.
                        if (dest == Destination.FOLLOWING && liveCount > 0) CountBadge(liveCount.toString())
                    },
                ) {
                    Text(
                        dest.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) c.onSecondaryContainer else c.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        // Ellipsis, not a hard clip: "Einstellungen" or "Paramètres" may not fit the rail.
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                Spacer(Modifier.height(4.dp))
            }
        }

        // The live-follow list is the rail's reason to be wide. Collapsed, it would
        // be a column of anonymous avatars, so it simply is not there.
        val followed: @Composable ColumnScope.() -> Unit = {
            if (expanded) {
                FollowedRail(
                    state = railState,
                    onToggleOffline = { railVm.toggleOffline() },
                    onOpenChannel = onOpenChannel,
                    onOpenStream = onOpenStream,
                    onSignIn = onSignIn,
                    alertLogins = railSettings.notifyChannels,
                    onToggleAlerts = { login ->
                        railSettingsStore.updateSettings { GoLiveAlerts.bellTapped(it, login) }
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 20.dp),
                )
            }
        }

        // Live now above the navigation takes the room and the navigation sits under it; the
        // other way round the navigation is on top and Live now fills what is left.
        if (railSettings.desktopRailLiveFirst) {
            followed()
            Spacer(Modifier.height(8.dp))
            navRows()
        } else {
            navRows()
            followed()
        }
    }
}

/**
 * One rail row. Collapsed it is a centred icon; expanded the label fades in
 * beside it. Both states share the same height, fill and morph so the rail's
 * width change is the only thing the eye tracks.
 */
@Composable
private fun RailRow(
    onClick: () -> Unit,
    expanded: Boolean,
    height: androidx.compose.ui.unit.Dp,
    restRadius: androidx.compose.ui.unit.Dp,
    hoverRadius: androidx.compose.ui.unit.Dp,
    color: Color,
    hoverColor: Color,
    icon: ImageVector,
    iconTint: Color,
    contentDescription: String,
    trailing: @Composable () -> Unit = {},
    label: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .height(height)
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = restRadius,
                hoverRadius = hoverRadius,
                color = color,
                hoverColor = hoverColor,
            )
            .padding(horizontal = if (expanded) 18.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (expanded) Arrangement.spacedBy(14.dp) else Arrangement.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = iconTint, modifier = Modifier.size(24.dp))
        if (expanded) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                label()
                trailing()
            }
        }
    }
}
