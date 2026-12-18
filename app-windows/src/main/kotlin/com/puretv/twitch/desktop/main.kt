package com.puretv.twitch.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.TrayState
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberWindowState
import com.puretv.twitch.core.di.coreModule
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.link.OpenTargetResolver
import com.puretv.twitch.core.notify.LiveFollowsMonitor
import com.puretv.twitch.core.perf.TimingLog
import com.puretv.twitch.desktop.data.DesktopSettingsStore
import com.puretv.twitch.desktop.data.FollowStore
import com.puretv.twitch.desktop.data.LiveNotifyFileStore
import com.puretv.twitch.desktop.data.ViewerHistoryStore
import com.puretv.twitch.desktop.data.WatchProgressStore
import com.puretv.twitch.desktop.di.desktopModule
import com.puretv.twitch.desktop.notify.DesktopLiveNotifier
import com.puretv.twitch.desktop.platform.AppDirs
import com.puretv.twitch.desktop.platform.AppRestart
import com.puretv.twitch.desktop.platform.Diagnostics
import com.puretv.twitch.desktop.platform.HostOs
import com.puretv.twitch.desktop.platform.LaunchArgs
import com.puretv.twitch.desktop.platform.LaunchOpen
import com.puretv.twitch.desktop.platform.LoginStartup
import com.puretv.twitch.desktop.platform.MacAppEvents
import com.puretv.twitch.desktop.platform.NativePreload
import com.puretv.twitch.desktop.platform.RenderChoice
import com.puretv.twitch.desktop.platform.RtxGpu
import com.puretv.twitch.desktop.platform.SingleInstance
import com.puretv.twitch.desktop.platform.TimingFileSink
import com.puretv.twitch.desktop.platform.UiStallWatch
import com.puretv.twitch.desktop.platform.WindowChrome
import com.puretv.twitch.desktop.platform.WindowTransitions
import com.puretv.twitch.desktop.platform.WindowsNative
import com.puretv.twitch.desktop.player.DesktopPlayerProvider
import com.puretv.twitch.desktop.player.LocalStreamProxy
import com.puretv.twitch.desktop.player.RtxCrashSentinel
import com.puretv.twitch.desktop.player.VlcEngines
import com.puretv.twitch.desktop.player.VlcPlayer
import com.puretv.twitch.desktop.player.audioLevellingInUse
import com.puretv.twitch.desktop.ui.App
import com.puretv.twitch.desktop.ui.AppWindows
import com.puretv.twitch.desktop.ui.CloseAction
import com.puretv.twitch.desktop.ui.MainWindowPlacement
import com.puretv.twitch.desktop.ui.MainWindowState
import com.puretv.twitch.desktop.ui.MainWindowStore
import com.puretv.twitch.desktop.ui.MiniPlayerGeometry
import com.puretv.twitch.desktop.ui.MiniRect
import com.puretv.twitch.desktop.ui.MinimizeAction
import com.puretv.twitch.desktop.ui.MultiSession
import com.puretv.twitch.desktop.ui.NavigationRequests
import com.puretv.twitch.desktop.ui.PRIMARY_WINDOW_TITLE
import com.puretv.twitch.desktop.ui.PopoutLayout
import com.puretv.twitch.desktop.ui.PoppedStreamWindows
import com.puretv.twitch.desktop.ui.SecondaryWindows
import com.puretv.twitch.desktop.ui.UiLanguage
import com.puretv.twitch.desktop.ui.WindowBoundsGate
import com.puretv.twitch.desktop.ui.WindowDestination
import com.puretv.twitch.desktop.ui.WindowRegistry
import com.puretv.twitch.desktop.ui.openInNewWindow
import com.puretv.twitch.desktop.ui.toWindowDestination
import com.puretv.twitch.desktop.update.UpdateManager
import com.puretv.twitch.desktop.update.UpdateState
import io.ktor.client.HttpClient
import java.awt.Frame
import java.awt.SystemTray
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.io.File
import javax.swing.SwingUtilities
import kotlin.system.exitProcess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.context.GlobalContext.startKoin
import org.koin.dsl.koinApplication

fun main(args: Array<String>) {
    // Before anything can load Skia: see NativePreload (Linux only).
    NativePreload.linuxCxxRuntime()
    AppDirs.createPrivate()
    // Which GPUs Windows lists (for the RTX Video settings), read in the background.
    RtxGpu.warmUp()
    javax.swing.SwingUtilities.invokeLater { UiStallWatch.installIfAsked() }
    TimingFileSink.install()
    Diagnostics.installCrashLog()
    // One running copy only: a second launch brings the open window forward (or out
    // of the tray) and exits.
    val guard = SingleInstance(
        lockFile = File(AppDirs.data, "instance.lock"),
        focusExistingWindow = { SingleInstance.focusWindowTitled(PRIMARY_WINDOW_TITLE) },
        request = LaunchArgs.request(args),
    )
    if (!guard.acquire()) exitProcess(0)
    instanceGuard = guard
    val koinApp = koinApplication {
        modules(coreModule, desktopModule)
    }
    startKoin(koinApp)

    val navRequests = koinApp.koin.get<NavigationRequests>()
    // Also installs the registry that openInNewWindow() uses.
    val registry = koinApp.koin.get<WindowRegistry>()
    // A second launch's request, parsed again here: only a valid login or a parsed Twitch
    // link is acted on, anything else just brings the window forward.
    fun onActivation(request: String) {
        val channel = LaunchArgs.channelFromRequest(request)
        val link = if (channel == null) LaunchArgs.linkFromRequest(request) else null
        when {
            channel != null -> navRequests.requestStream(channel)
            link != null -> navRequests.requestLink(link)
            else -> navRequests.requestShow()
        }
    }
    guard.listenForActivation(::onActivation)
    // macOS hands a clicked puretv:// link over as an event rather than an argument; it
    // takes the same way as a second launch's link.
    MacAppEvents.installLinkHandler { uri -> onActivation(LaunchArgs.request(arrayOf(uri))) }
    // `--channel <login>`: start on that stream (a launcher shortcut, a script, a smoke test).
    // A bare twitch.tv or puretv:// link: open what it points at once it is looked up.
    when (val open = LaunchArgs.open(args)) {
        is LaunchOpen.Stream -> navRequests.requestStream(open.login)
        is LaunchOpen.Link -> navRequests.requestLink(open.link)
        null -> Unit
    }

    val settingsStore = koinApp.koin.get<DesktopSettingsStore>()
    // Before any text is built: the tray, notices and first window all read it.
    UiLanguage.install(settingsStore.settings.value.language)
    // Before any Compose window exists: Skia reads its graphics backend when the first one is made.
    val renderApiInForce = RenderChoice.applyAtStart(RenderChoice.parse(settingsStore.settings.value.desktopRenderApi))
    if (renderApiInForce != null) TimingLog.log("app.render_api_forced", 0, renderApiInForce)
    val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Keep the session fresh for the life of the process: refresh a near-expired
    // access token at startup (audit F2), then check again every minute, so a window
    // left open past the ~4h token lifetime (or a laptop waking from sleep) gets a
    // new token instead of quietly failing every Helix call and chat send. Each
    // check is a no-op until the token is within its refresh leeway. Background
    // scope, so it never blocks UI startup.
    backgroundScope.launch {
        val http = koinApp.koin.get<HttpClient>()
        while (true) {
            runCatching { settingsStore.refreshIfNeeded(http) }
            delay(SESSION_REFRESH_CHECK_MS)
        }
    }

    // Go-live alerts: one batched call for the channels the viewer turned the bell on
    // for, every LIVE_POLL_INTERVAL_MS (and at once when that list changes). Runs only
    // while alerts are on, at least one channel is opted in (signed in or not) and
    // Windows has a tray to show them in; collectLatest cancels the loop the moment
    // any of those stops being true, so with no channels there are no network calls.
    // Resolved inside the coroutine, not here: the monitor pulls in the whole HTTP
    // stack (Ktor, OkHttp, serialization: thousands of classes on a cold JVM), which
    // used to be built on the main thread before the first window.
    backgroundScope.launch {
        val monitor = koinApp.koin.get<LiveFollowsMonitor>()
        settingsStore.settings
            .map { (it.liveNotifications && it.notifyChannels.isNotEmpty() && isTraySupported) to it.notifyChannels }
            .distinctUntilChanged()
            .collectLatest { (active, _) ->
                if (active) {
                    monitor.pollEvery(LIVE_POLL_INTERVAL_MS)
                } else {
                    // Whatever goes live while alerts are off or no channel is opted in is
                    // old news when they resume: the first poll then seeds silently.
                    monitor.alertsStopped()
                }
            }
    }
    // "Start at login" points at the launcher; rewrite it on each start so it follows the app
    // if it was reinstalled somewhere else. Removed through the OS (macOS, Linux): turn it off.
    if (settingsStore.settings.value.startWithWindows) {
        backgroundScope.launch {
            if (!LoginStartup.refresh()) settingsStore.updateSettings { it.copy(startWithWindows = false) }
        }
    }

    // The last session ended while VLC played through RTX Video and never got to stop it:
    // most likely the GPU driver fault this guards against (see RtxCrashSentinel). Turn off
    // what was in use before any player is built, and say so once.
    val rtxNotice = RtxCrashSentinel.shared.takeLeftover()?.let { left ->
        val now = settingsStore.settings.value
        val srOff = left.superResolution && now.rtxSuperResolution
        val hdrOff = left.hdr && now.rtxHdr
        if (!srOff && !hdrOff) return@let null
        settingsStore.updateSettings { it.copy(rtxSuperResolution = it.rtxSuperResolution && !srOff, rtxHdr = it.rtxHdr && !hdrOff) }
        TimingLog.log("player.rtx_sentinel", 0, "sr_off=$srOff hdr_off=$hdrOff")
        rtxOffNotice(srOff, hdrOff)
    }
    // Where the main window was left (see MainWindowState).
    val mainWindowStore = MainWindowStore()

    val playerProvider = koinApp.koin.get<DesktopPlayerProvider>()
    // Lazy for the same reason as the monitor: the proxy needs the HTTP stack. It is
    // first touched once the window is up (its start below); every way to a stream
    // goes through that, so a proxy that was never touched was never started.
    val localStreamProxyLazy = lazy { koinApp.koin.get<LocalStreamProxy>() }
    val localStreamProxy by localStreamProxyLazy
    val vlcEngines = koinApp.koin.get<VlcEngines>()
    // "Even out loud and quiet audio" (on, off, or its strength) switches live: VLC
    // takes it only when an instance starts, so every VLC player (the main one,
    // multi-stream tiles, extra windows) is told and moves to the instance with that
    // level, or without it. Watching the settings themselves
    // means a change from anywhere (Settings, any window's player controls, the A key)
    // reaches every VLC player, not only the one in front. Players already on the right
    // instance ignore it; the main player is also told here, in case it is mpv.
    backgroundScope.launch {
        settingsStore.settings
            .map { it.audioLevellingInUse() }
            .distinctUntilChanged()
            .collect { level ->
                vlcEngines.levellingChanged(level)
                // The main player may be mpv, which a change in another window (always VLC)
                // would not reach otherwise. A VLC main player already on it ignores this.
                playerProvider.ifCreated { runCatching { it.setAudioLevelling(level) } }
            }
    }
    // The volume boost applies at once to the main player (mpv only reads it when the
    // volume is set). Other VLC players pick it up at their next audio check, a few seconds.
    backgroundScope.launch {
        settingsStore.settings
            .map { it.audioBoostPercent }
            .distinctUntilChanged()
            .drop(1)
            .collect { playerProvider.ifCreated { runCatching { it.reapplyVolume() } } }
    }
    Runtime.getRuntime().addShutdownHook(Thread {
        // The stores now persist off the UI thread via a conflated async writer; flush
        // any pending snapshot so a change made right before quitting is still durable.
        runCatching { settingsStore.flush() }
        runCatching { koinApp.koin.get<FollowStore>().flush() }
        runCatching { koinApp.koin.get<WatchProgressStore>().flush() }
        runCatching { koinApp.koin.get<ViewerHistoryStore>().flush() }
        // A lost write here would announce the same streams again on the next start.
        runCatching { koinApp.koin.get<LiveNotifyFileStore>().flush() }
        runCatching { mainWindowStore.flush() }
        if (localStreamProxyLazy.isInitialized()) runCatching { runBlocking { localStreamProxy.stop() } }
        runCatching { playerProvider.releaseIfCreated() }
        runCatching { VlcPlayer.awaitAllReleased(3_000) }
        runCatching { vlcEngines.releaseIfBuilt() }
        // A normal quit: whatever played through RTX Video was stopped, not cut off.
        runCatching { RtxCrashSentinel.shared.clear() }
        runCatching { TimingFileSink.drain(1_000) }
    })

    // Create icon once before the Compose application loop so it isn't
    // recreated on every recomposition.
    val appIcon = createAppIcon()
    val trayIcon = createTrayIcon()
    val trayState = koinApp.koin.get<TrayState>()
    val notifier = koinApp.koin.get<DesktopLiveNotifier>()
    // Started by Windows at sign-in: stay in the tray. Without a tray there would be
    // no way to reach a hidden window, so the window shows after all.
    val startHidden = LoginStartup.BACKGROUND_ARG in args && isTraySupported

    application {
        // Opens as it was left: maximized the first time, then where and how the viewer left
        // it. Size and place are applied while the window is still hidden, so a maximized
        // start shows no smaller frame first, and un-maximizing returns to the saved size.
        val launch = remember {
            val primary = runCatching {
                PopoutLayout.workArea(java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration)
            }.getOrNull()
            MainWindowPlacement.resolve(mainWindowStore.load(), PopoutLayout.screenWorkAreas(), primary, HostOs.current)
        }
        val windowState: WindowState = rememberWindowState(
            placement = if (launch.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
            position = WindowPosition(launch.bounds.x.dp, launch.bounds.y.dp),
            size = DpSize(launch.bounds.width.dp, launch.bounds.height.dp),
        )
        val settings by settingsStore.settings.collectAsState()
        // A new choice in Settings applies to every window straight away.
        LaunchedEffect(settings.language) { UiLanguage.apply(settings.language) }
        var windowVisible by remember { mutableStateOf(!startHidden) }
        var frontRequests by remember { mutableIntStateOf(0) }

        // The window's close (title bar X, Alt+F4) always quits, hidden or not (a close
        // that arrives while hidden is Windows signing out or an installer). Minimizing
        // goes to the tray only when chosen in Settings, see the minimize watcher below.
        // The updater and the tray's Quit never come through here: they call
        // exitApplication directly, so an update always really exits.
        // Every real exit stops answering a second launch first: application{} only
        // returns after Compose has disposed, and a launch arriving in between would
        // have its show request answered (deleted) by a copy that is about to exit.
        val quit: () -> Unit = {
            // Players are stopped and released before the engine goes (see below); the
            // players of the other windows go as their windows leave composition.
            runCatching { koinApp.koin.get<MultiSession>().end() }
            guard.stopListening()
            exitApplication()
        }
        AppRestart.quit = quit
        // macOS: Cmd+Q and the Dock's Quit take the same way out, and the Dock icon brings
        // back a window that is hidden.
        LaunchedEffect(Unit) { MacAppEvents.install(onQuit = quit, onReopen = { navRequests.requestShow() }) }
        val closeWindow: () -> Unit = {
            when (registry.closeAction(WindowRegistry.PRIMARY_ID)) {
                CloseAction.QUIT -> quit()
                else -> Unit
            }
        }
        // Where the window last sat in a normal state, so a minimize that makes Windows
        // report a parked position (-32000) cannot become the place it comes back to.
        val lastNormalPosition = remember { arrayOfNulls<java.awt.Point>(1) }
        // Minimizing is the ordinary taskbar minimize and the stream keeps playing (issue #40).
        // Only with "Minimize to tray" turned on does minimizing the main window send PureTV
        // to the tray: the window is put back to normal at once (so it comes back un-iconified)
        // and then everything hides, the same way as any hide: each window stops what it plays
        // and leaves mini/fullscreen, and the main window picks its stream back up when shown.
        // Our own restore flips isMinimized back to false, which this ignores, so there is
        // no loop; the show path also clears it. Without a tray it stays a taskbar minimize.
        // Fullscreen, mini and theater leave through App, which exits them as soon as the
        // window is hidden (so the saved normal bounds are replayed while it is out of sight).
        // Hiding needs a tray icon that is really there and no update downloading: otherwise
        // it stays a taskbar minimize, so the app never hides with no way back.
        val updateManager = koinApp.koin.get<UpdateManager>()
        LaunchedEffect(Unit) {
            snapshotFlow { windowState.isMinimized }.collect { minimized ->
                if (!minimized) return@collect
                val updating = updateManager.state.value is UpdateState.Downloading
                val trayChosen = settingsStore.settings.value.minimizeToTray
                if (registry.minimizeAction(WindowRegistry.PRIMARY_ID, windowVisible, trayIconPresent(), updating, trayChosen) != MinimizeAction.HIDE_ALL) return@collect
                windowState.isMinimized = false
                rescuePosition(windowState, lastNormalPosition[0])
                windowVisible = false
                // Windows 11 may keep the icon in the tray's overflow flyout, so say once where PureTV went.
                if (!settings.trayNoticeShown) {
                    settingsStore.updateSettings { it.copy(trayNoticeShown = true) }
                    trayState.sendNotification(Notification(WINDOW_TITLE, tr(Str.TrayStillRunning)))
                }
            }
        }
        val windows by registry.windows.collectAsState()
        val mainTitle = windows.firstOrNull()?.title?.ifBlank { null } ?: PRIMARY_WINDOW_TITLE

        LaunchedEffect(Unit) {
            navRequests.showWindow.collect {
                windowVisible = true
                windowState.isMinimized = false
                frontRequests++
            }
        }
        // A click on a go-live notification opens that stream in the window used last.
        LaunchedEffect(Unit) {
            navRequests.openStream.collect { login ->
                // The window may not have started listening yet (a start in the tray).
                repeat(50) {
                    if (registry.navigate(WindowDestination.Stream(login))) return@collect
                    delay(100)
                }
                // Still nobody ready: open the stream in a window of its own rather than lose the click.
                openInNewWindow(WindowDestination.Stream(login))
            }
        }
        // A twitch.tv or puretv:// link: looked up (is the channel live, which video), then
        // opened in the window used last, like a go-live toast. A video opens at the link's
        // time with no resume offer. Nothing is opened for a link that leads nowhere.
        LaunchedEffect(Unit) {
            val resolver = OpenTargetResolver.from(koinApp.koin.get(), koinApp.koin.get(), koinApp.koin.get())
            navRequests.openLink.collect { link ->
                // The resolver catches its own lookup failures (an offline check that fails opens the channel).
                val destination = resolver.resolve(link).toWindowDestination() ?: return@collect
                repeat(50) {
                    if (registry.navigate(destination)) return@collect
                    delay(100)
                }
                openInNewWindow(destination)
            }
        }
        // A popped-out tile asked for the multi-stream grid (chat, add a channel, dock back).
        LaunchedEffect(Unit) {
            koinApp.koin.get<MultiSession>().openGrid.collect {
                registry.openMultiGrid()
                navRequests.requestShow()
            }
        }

        // The tray icon is there for as long as PureTV runs: go-live alerts arrive from it,
        // and with "Minimize to tray" on, minimizing hides the window to it.
        if (isTraySupported) {
            // The icon is added to the system tray as Tray enters composition; this runs
            // right after, so a go-live toast that had nowhere to go yet appears now.
            LaunchedEffect(Unit) {
                notifier.flushPending()
                rtxNotice?.let { trayState.sendNotification(Notification(tr(Str.RtxTurnedOffTitle), it)) }
            }
            Tray(
                icon = trayIcon,
                state = trayState,
                tooltip = WINDOW_TITLE,
                // A double-click on the icon, or a click on a go-live notification.
                onAction = {
                    val login = notifier.consumeRecentTarget()
                    if (login != null) navRequests.requestStream(login) else navRequests.requestShow()
                },
                menu = {
                    Item(tr(Str.TrayOpen), onClick = { navRequests.requestShow() })
                    Item(tr(Str.TrayNewWindow), onClick = { navRequests.requestShow(); openInNewWindow(WindowDestination.Home) })
                    CheckboxItem(
                        tr(Str.TrayGoLiveAlerts),
                        checked = settings.liveNotifications,
                        onCheckedChange = { on -> settingsStore.updateSettings { it.copy(liveNotifications = on) } },
                    )
                    Separator()
                    Item(tr(Str.TrayQuit), onClick = quit)
                },
            )
        }

        Window(
            onCloseRequest = closeWindow,
            visible = windowVisible,
            state = windowState,
            title = mainTitle,
            icon = appIcon,
            undecorated = WindowChrome.customFrame(),
        ) {
            remember(window) {
                WindowChrome.styleNativeFrame(window)
                WindowChrome.darkGround(window)
                // Before the first show: a window that opens maximized must already have the
                // frame Windows maximizes with, or it shows a frame-wide gap round it until
                // the style change below catches up. The call after the show stays as a retry.
                if (WindowChrome.customFrame() && windowVisible) {
                    runCatching { if (!window.isDisplayable) window.addNotify() }
                    WindowsNative.enableBorderlessSnap(window)
                }
            }
            // Without a tray there is nowhere for a toast: the title bar says it instead.
            LaunchedEffect(windowVisible) {
                if (windowVisible && rtxNotice != null && !isTraySupported) registry.postNotice(tr(Str.RtxTurnedOffBanner))
            }
            DisposableEffect(window) {
                var current = MainWindowState.of(launch.normal, launch.maximized)
                mainWindowStore.remember(current)
                val writeSoon = javax.swing.Timer(MAIN_WINDOW_SAVE_DELAY_MS) { mainWindowStore.save() }.apply { isRepeats = false }
                fun record() {
                    // Fullscreen and the mini player are not places: what was noted before them stays.
                    if (WindowTransitions.takenOver(window)) return
                    val state = window.extendedState
                    if (state and Frame.ICONIFIED != 0) return
                    val next = when {
                        state and Frame.MAXIMIZED_BOTH == Frame.MAXIMIZED_BOTH -> current.copy(maximized = true)
                        WindowBoundsGate.shouldSave(state, window.x, window.y) ->
                            MainWindowState(window.x, window.y, window.width, window.height, maximized = false)
                        else -> return
                    }
                    if (next == current) return
                    current = next
                    mainWindowStore.remember(next)
                    writeSoon.restart()
                }
                val track = object : ComponentAdapter() {
                    override fun componentMoved(e: ComponentEvent) = record()
                    override fun componentResized(e: ComponentEvent) = record()
                }
                val states = java.awt.event.WindowStateListener { record() }
                window.addComponentListener(track)
                window.addWindowStateListener(states)
                // The place a fullscreen or mini change settles back into is noted once it is there.
                val stopWatching = WindowTransitions.onSettled { if (it === window) record() }
                onDispose {
                    window.removeComponentListener(track)
                    window.removeWindowStateListener(states)
                    stopWatching()
                    writeSoon.stop()
                    mainWindowStore.save()
                }
            }
            DisposableEffect(window) {
                AppWindows.add(window)
                onDispose { AppWindows.remove(window) }
            }
            DisposableEffect(window) {
                // Parked (-32000) or iconified positions are ignored, so this is always a real spot.
                fun note() {
                    if (WindowBoundsGate.shouldSave(window.extendedState, window.x, window.y) && !WindowTransitions.takenOver(window)) {
                        lastNormalPosition[0] = java.awt.Point(window.x, window.y)
                    }
                }
                note()
                val track = object : ComponentAdapter() {
                    override fun componentMoved(e: ComponentEvent) = note()
                }
                window.addComponentListener(track)
                onDispose { window.removeComponentListener(track) }
            }
            // Re-enable Windows-native window management (Aero Snap, Snap Layouts,
            // Win+Arrow, edge-resize) on our undecorated frame. Runs once the
            // window is first shown (a start in the tray waits until then, since a
            // never-shown window may have no native handle yet); one EDT-deferred
            // retry covers the rare case where the HWND isn't bound yet.
            var shownOnce by remember { mutableStateOf(false) }
            LaunchedEffect(windowVisible) {
                if (!windowVisible || shownOnce) return@LaunchedEffect
                shownOnce = true
                TimingLog.log("app.first_window", TimingFileSink.sinceProcessStartMs())
                // Logged once the UI thread is free again, after the first frame's work.
                SwingUtilities.invokeLater { TimingLog.log("app.ui_ready", TimingFileSink.sinceProcessStartMs()) }
                // The window is up: now build the player in the background, so the
                // first stream open finds it ready without having delayed startup.
                launch(Dispatchers.IO) { runCatching { playerProvider.warmUp() } }
                // And the local stream proxy, which the first stream otherwise waited on
                // (Netty start, 180 to 300 ms). Idempotent: the stream screen's own start
                // is then a no-op, and still reports a port conflict if this one failed.
                launch(Dispatchers.IO) { runCatching { localStreamProxy.start() } }
                if (!WindowsNative.enableBorderlessSnap(window)) {
                    SwingUtilities.invokeLater { WindowsNative.enableBorderlessSnap(window) }
                }
            }
            // Asked to come forward (a second launch, the tray): restore and raise.
            LaunchedEffect(frontRequests) {
                if (frontRequests == 0) return@LaunchedEffect
                if (window.extendedState and Frame.ICONIFIED != 0) window.extendedState = window.extendedState and Frame.ICONIFIED.inv()
                rescuePosition(windowState, lastNormalPosition[0], window)
                window.toFront()
                window.requestFocus()
            }
            // `window` is FrameWindowScope.window (ComposeWindow extends java.awt.Frame).
            // Pass it to App so the custom title bar can move the window without
            // relying on LocalWindow (which is library-internal in CMP 1.7).
            App(
                koin = koinApp.koin,
                windowState = windowState,
                onClose = closeWindow,
                onQuit = quit,
                onWatching = { notifier.watchingLogin = it },
                awtWindow = window,
                windowVisible = windowVisible,
                frontRequests = frontRequests,
            )
        }

        // Windows opened with "New window": whole PureTV windows with their own screens and player.
        SecondaryWindows(
            koin = koinApp.koin,
            visible = windowVisible,
            frontRequests = frontRequests,
            icon = appIcon,
            onQuit = quit,
        )

        // Streams popped out of multi-stream live in windows of their own, beside the main one.
        PoppedStreamWindows(
            koin = koinApp.koin,
            visible = windowVisible,
            frontRequests = frontRequests,
            icon = appIcon,
        )
    }

    // No more answering a relaunch (a no-op if quit() already stopped it): the slow
    // teardown below is exactly when a quick relaunch would be lost.
    guard.stopListening()

    // The Compose UI loop has ended (window closed, the tray's Quit, or the updater
    // called exitApplication). Returning from main() is NOT enough to end the process:
    // the Netty stream proxy runs NON-DAEMON threads that keep the JVM alive
    // indefinitely, and the shutdown hook that stops it only runs once the JVM is
    // already exiting, a standoff that left the process (and its file locks)
    // lingering long after the window closed. That lingering process is what
    // corrupted in-place updates (files replaced while still locked). Tear the
    // proxy down explicitly (bounded so a wedged stop can't hang the quit), release
    // the player, then hard-exit. exitProcess still runs the shutdown hook above,
    // which flushes the persistence stores.
    runCatching { koinApp.koin.get<MultiSession>().end() }
    if (localStreamProxyLazy.isInitialized()) {
        runCatching { runBlocking { withTimeoutOrNull(3_000) { localStreamProxy.stop() } } }
    }
    runCatching { playerProvider.releaseIfCreated() }
    // Players stop and free their libVLC work on their own threads: let that finish
    // before libVLC itself is released (this is main(), never the UI thread).
    runCatching { VlcPlayer.awaitAllReleased(3_000) }
    // Every libVLC instance that was started, the ones players moved away from included.
    runCatching { vlcEngines.releaseIfBuilt() }
    // "Restart now" (an engine switch): start the launcher again; it waits for this copy to go.
    AppRestart.relaunchIfRequested()
    exitProcess(0)
}

private const val WINDOW_TITLE = PRIMARY_WINDOW_TITLE

/** How long after the last move or resize the main window's place is written. */
private const val MAIN_WINDOW_SAVE_DELAY_MS = 500

/** The toast after the RTX Video sentinel turned something off (see main). */
private fun rtxOffNotice(superResolution: Boolean, hdr: Boolean): String {
    // Whole sentences per case: the pronouns and verb agreement differ by language.
    return tr(
        when {
            superResolution && hdr -> Str.RtxOffBoth
            superResolution -> Str.RtxOffSuperResolution
            else -> Str.RtxOffHdr
        },
    )
}

/** Windows reports a minimized window at about -32000; anything at or below this is parked, not a place. */
private const val PARKED_BELOW = -30_000

/**
 * True when our tray icon is really in the system tray. Only PureTV adds icons to its
 * own tray, so any icon there is ours; if the tray could not be added (or Windows
 * dropped it) minimizing must not hide the app, as there would be no way back.
 */
private fun trayIconPresent(): Boolean =
    WindowChrome.minimizeToTray() && isTraySupported && runCatching { SystemTray.getSystemTray().trayIcons.isNotEmpty() }.getOrDefault(false)

/**
 * Keeps the main window where the viewer can reach it: a parked position (left behind by
 * a minimize) goes back to [lastNormal], and a window that ended up off every monitor
 * (unplugged screen) is moved onto the nearest one. Never resizes.
 */
private fun rescuePosition(state: WindowState, lastNormal: java.awt.Point?, window: Frame? = null) {
    val parked = state.position.isSpecified && state.position.x.value <= PARKED_BELOW
    if (parked && lastNormal != null) state.position = WindowPosition(lastNormal.x.dp, lastNormal.y.dp)
    if (window == null || window.extendedState and Frame.ICONIFIED != 0) return
    val x = if (window.x > PARKED_BELOW) window.x else lastNormal?.x ?: return
    val y = if (window.y > PARKED_BELOW) window.y else lastNormal?.y ?: return
    val bounds = MiniRect(x, y, window.width, window.height)
    val rescued = MiniPlayerGeometry.rescueIfOffscreen(bounds, PopoutLayout.screenWorkAreas())
    if (rescued != bounds) state.position = WindowPosition(rescued.x.dp, rescued.y.dp)
}

/**
 * Held for the life of the process. The lock lives in a file channel, and an
 * unreachable channel can be closed by the garbage collector, which would quietly
 * release the lock while PureTV is still running.
 */
@Suppress("unused")
private var instanceGuard: SingleInstance? = null

/** How often the background session check runs (see main). Cheap: one small file decrypt. */
private const val SESSION_REFRESH_CHECK_MS = 60_000L

/** Go-live alert cadence: one small Helix call, so an alert arrives within about 90 s. */
private const val LIVE_POLL_INTERVAL_MS = 90_000L
