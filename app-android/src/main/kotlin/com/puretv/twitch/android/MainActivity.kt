package com.puretv.twitch.android

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.media3.common.util.UnstableApi
import androidx.navigation.compose.rememberNavController
import com.puretv.twitch.core.link.TwitchLinkParser
import com.puretv.twitch.android.notify.GoLiveMonitor
import com.puretv.twitch.android.notify.GoLiveNotifications
import com.puretv.twitch.android.player.BackgroundPlayback
import com.puretv.twitch.android.player.TwitchPlayer
import com.puretv.twitch.android.player.PowerSaveMode
import com.puretv.twitch.android.update.AndroidUpdateManager
import com.puretv.twitch.android.ui.RootScreen
import com.puretv.twitch.android.ui.Routes
import com.puretv.twitch.android.ui.components.LocalAnimateEmotes
import com.puretv.twitch.android.ui.components.ProvideMinuteClock
import com.puretv.twitch.android.data.AppSettingsStore
import com.puretv.twitch.android.data.TokenRefresher
import com.puretv.twitch.android.ui.theme.ShapeIntensity
import com.puretv.twitch.android.ui.theme.ThemeVariant
import com.puretv.twitch.android.ui.theme.PureTvTheme
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.getKoin
import org.koin.android.ext.android.inject

/**
 * True while the activity is in Picture-in-Picture. StreamScreen reads this to
 * collapse to video only (no chrome, no chat) in the tiny PiP window.
 */
internal val LocalIsInPip = staticCompositionLocalOf { false }

/**
 * Call just before opening a system screen for the viewer (the photo picker), so
 * leaving for it doesn't float the stream into PiP and close the chat behind it.
 */
internal val LocalSkipPipForNextLeave = staticCompositionLocalOf<() -> Unit> { {} }

/**
 * SECTION 06.1 / 06.5 [CRITICAL]: single-Activity host for the Navigation
 * Compose graph. Its one responsibility beyond hosting Compose is to trigger
 * Picture-in-Picture from [onUserLeaveHint] whenever the user backgrounds the
 * app while a stream is open (Section 6.5).
 *
 * Note: the phone signs in via Twitch device-code flow, so there is no OAuth
 * redirect to capture here (the old `puretv-twitch://auth` deep-link plumbing
 * was dead and has been removed).
 */
@UnstableApi
class MainActivity : ComponentActivity() {

    private var currentRouteIsStream: Boolean = false

    /** The channel open on the stream screen, or null; only counts while the Activity is started. */
    private var openStreamLogin: String? = null
    private var isStarted = false
    private val isInPipState = mutableStateOf(false)

    /** Set by [LocalSkipPipForNextLeave]; Android reports our own startActivity as the user leaving. */
    private var openingOwnScreen = false

    /** Drives the theme. Read in composition; only ever written from IO. */
    private val themeVariant = mutableStateOf(ThemeVariant.VIOLET_DUSK)
    private val shapeIntensity = mutableStateOf(ShapeIntensity.EXPRESSIVE)
    private val animateEmotes = mutableStateOf(true)
    // Battery saver keeps emotes still, whatever the setting says.
    private val powerSave = mutableStateOf(false)

    // A settings read is never worth losing the Activity for, so failures land
    // in the log and the default theme stays.
    private val uiScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            CoroutineExceptionHandler { _, e -> Log.w(TAG, "Theme observer stopped", e) },
    )

    // App-wide singleton; released in onDestroy when the task is genuinely
    // finishing so codec/audio resources are not held for the process lifetime.
    private val twitchPlayer: TwitchPlayer by inject()
    private val backgroundPlayback: BackgroundPlayback by inject()
    private val goLiveNotifications: GoLiveNotifications by inject()

    /**
     * A route a tapped go-live notification asked for, waiting for the signed-in
     * shell to open it (see MainScaffold). Null when there is nothing to open.
     */
    private val pendingOpen = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Edge to edge, explicitly. Without this the decor view fits system windows
        // itself, which means it, and not Compose, owns the inset arithmetic: every
        // windowInsetsPadding() in the app reads whatever the decor left over, and
        // the value only recomputes when the decor decides to. Since `configChanges`
        // keeps this Activity alive across rotation and StreamScreen hides and shows
        // the system bars on every fullscreen toggle, a stale decor inset had nothing
        // to force it back, which is how a gap could survive on one edge after
        // leaving fullscreen. Compose insets are live and recompute on every change,
        // so each screen below now states its own inset intent and gets a fresh
        // answer every time.
        WindowCompat.setDecorFitsSystemWindows(window, false)

        // Allow the app to use the display cutout (camera punch-hole) once, up
        // front. Set at Activity creation and NEVER toggled at runtime: changing
        // layoutInDisplayCutoutMode on a live window mis-computes the safe-area
        // inset on some OEM skins (OxygenOS), which left a persistent gap on one
        // side after exiting fullscreen. In non-fullscreen the status bar covers
        // the cutout anyway; in fullscreen the hidden bars let the video fill it.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
            }
        }

        restoreLastTheme()
        observeTheme()

        // A restored Activity (process death, Recents) still holds the intent it was
        // first started with; re-reading it would reopen an old notification's stream.
        if (savedInstanceState == null) takeOpenRequest(intent)

        // Silent launch update check: surfaces an "Update available" banner on
        // Home / a prompt in Settings when a newer Android APK is published.
        // Fully fail-soft (no manifest / offline -> stays idle, no nagging). Here
        // rather than in PureTvApp so only opening the app checks, never a
        // background process start (the go-live worker). Once per Activity creation.
        if (savedInstanceState == null) {
            uiScope.launch(Dispatchers.IO) {
                runCatching { getKoin().get<AndroidUpdateManager>().checkForUpdates() }
                    .onFailure { Log.w(TAG, "Update check failed", it) }
            }
        }

        setContent {
            val navController = rememberNavController()

            LaunchedEffect(navController) {
                navController.currentBackStackEntryFlow.collect { entry ->
                    // A past broadcast floats and plays on in the background like a live stream.
                    currentRouteIsStream = entry.destination.route == Routes.STREAM || entry.destination.route == Routes.VOD
                    openStreamLogin =
                        if (currentRouteIsStream) entry.arguments?.getString("channelLogin") else null
                    updateWatchingLogin()
                }
            }

            CompositionLocalProvider(
                LocalIsInPip provides isInPipState.value,
                LocalSkipPipForNextLeave provides { openingOwnScreen = true },
                LocalAnimateEmotes provides (animateEmotes.value && !powerSave.value),
            ) {
                PureTvTheme(
                    variant = themeVariant.value,
                    shapeIntensity = shapeIntensity.value,
                ) {
                    // One minute tick shared by every live card's uptime badge.
                    ProvideMinuteClock {
                        RootScreen(navController = navController, pendingOpen = pendingOpen)
                    }
                }
            }
        }
    }

    /**
     * The palette and shape intensity are user settings, so the theme is driven
     * from [AppSettingsStore] rather than from defaults, and collected at the
     * root so a change re-tones the whole tree at once.
     *
     * Resolved on IO rather than with `koinInject()` inside `setContent`.
     * Constructing that store forces the encrypted token prefs open, which
     * builds a Keystore master key, and on a first run that is hundreds of
     * milliseconds of work [PureTvApp] deliberately keeps off the main thread.
     * Resolving it in composition drags all of it into the first frame, and any
     * failure in it takes the Activity down before the app has drawn. The
     * variant arrives as plain Compose state instead, with the standard palette
     * showing until it does.
     */
    /**
     * The theme the app last ran with, from a small plain preferences file. The real
     * setting lives in the encrypted store, which is built off the main thread and
     * arrives a moment after the first frame, so a viewer on another palette saw the
     * default one flash first. Reading this file costs about a millisecond.
     */
    private fun restoreLastTheme() {
        val saved = getSharedPreferences(THEME_CACHE, MODE_PRIVATE)
        saved.getString(THEME_KEY, null)?.let { themeVariant.value = ThemeVariant.fromKey(it) }
        saved.getString(SHAPE_KEY, null)?.let { shapeIntensity.value = ShapeIntensity.fromKey(it) }
    }

    private fun rememberTheme(theme: String, shape: String) {
        val saved = getSharedPreferences(THEME_CACHE, MODE_PRIVATE)
        if (saved.getString(THEME_KEY, null) == theme && saved.getString(SHAPE_KEY, null) == shape) return
        saved.edit().putString(THEME_KEY, theme).putString(SHAPE_KEY, shape).apply()
    }

    private fun observeTheme() {
        uiScope.launch {
            val mode = withContext(Dispatchers.IO) { getKoin().get<PowerSaveMode>() }
            mode.on.collect { powerSave.value = it }
        }
        uiScope.launch {
            val store = withContext(Dispatchers.IO) { getKoin().get<AppSettingsStore>() }
            store.flow
                .catch { e -> Log.w(TAG, "Theme setting unreadable, keeping the default", e) }
                .collect { settings ->
                    themeVariant.value = ThemeVariant.fromKey(settings.theme)
                    shapeIntensity.value = ShapeIntensity.fromKey(settings.shapeIntensity)
                    rememberTheme(settings.theme, settings.shapeIntensity)
                    animateEmotes.value = settings.animateEmotes
                }
        }
    }

    /** A go-live notification or a link tapped while PureTV was already running (singleTop). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeOpenRequest(intent)
    }

    /**
     * Reads where a go-live notification or a link wants to go, once: the extras (and link) are removed
     * so nothing that re-reads this intent later opens it again.
     */
    private fun takeOpenRequest(intent: Intent?) {
        intent ?: return
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        // The extra comes from our own go-live notification, but any app, and since the
        // twitch.tv link filters any web page (through an intent:// URL), can set it on
        // an intent to this Activity. So it is honoured only off a link intent, and only
        // as a real Twitch login: it becomes a route and an IRC JOIN.
        val channel = intent.getStringExtra(GoLiveNotifications.EXTRA_OPEN_CHANNEL)
            ?.takeIf { intent.action != Intent.ACTION_VIEW }
            ?.trim()?.lowercase()
            ?.takeIf { TwitchLinkParser.isValidLogin(it) }
        val following = intent.getBooleanExtra(GoLiveNotifications.EXTRA_OPEN_FOLLOWING, false)
        intent.removeExtra(GoLiveNotifications.EXTRA_OPEN_CHANNEL)
        intent.removeExtra(GoLiveNotifications.EXTRA_OPEN_FOLLOWING)
        // A twitch.tv or puretv:// link (see the intent filters in the manifest). Only
        // links the shared parser understands get through; the link screen looks them up.
        val link = intent.takeIf { it.action == Intent.ACTION_VIEW }?.dataString
            ?.takeIf { TwitchLinkParser.parse(it) != null }
        if (link != null) intent.data = null
        when {
            channel != null -> pendingOpen.value = Routes.stream(channel)
            following -> pendingOpen.value = Routes.FOLLOWING
            link != null -> pendingOpen.value = Routes.link(link)
        }
    }

    /**
     * No go-live alert for the channel on screen. It counts only while the Activity
     * is started: stopped (another app in front, screen off) the viewer is not
     * watching, and a broadcast of that channel starting later is news. Leaving the
     * stream screen clears it through the back stack collector above.
     */
    private fun updateWatchingLogin() {
        goLiveNotifications.watchingLogin = if (isStarted) openStreamLogin else null
    }

    // The in-app go-live timer runs only while PureTV is on screen (PiP counts:
    // the Activity stays started). Off screen the 15 minute worker takes over.
    override fun onStart() {
        super.onStart()
        isStarted = true
        updateWatchingLogin()
        runCatching { getKoin().get<GoLiveMonitor>().setAppVisible(true) }
    }

    override fun onStop() {
        isStarted = false
        updateWatchingLogin()
        runCatching { getKoin().get<GoLiveMonitor>().setAppVisible(false) }
        super.onStop()
    }

    /**
     * Picks the update back up after the viewer has been to system Settings to
     * grant "install unknown apps". Nothing was downloaded before they left, by
     * design, so this only re-reads consent and starts the deferred install.
     * Best-effort, and never worth taking the Activity down for.
     */
    override fun onResume() {
        super.onResume()
        openingOwnScreen = false
        runCatching { getKoin().get<AndroidUpdateManager>().refreshInstallConsent() }
            .onFailure { Log.w(TAG, "Could not re-check install consent", it) }
        // Coming back after hours away: renew the sign-in now if it is about to
        // lapse, before the screen's first Helix call needs it. A no-op otherwise.
        uiScope.launch(Dispatchers.IO) {
            runCatching { getKoin().get<TokenRefresher>().refreshIfNeeded() }
                .onFailure { Log.w(TAG, "Sign-in check on resume failed", it) }
        }
    }

    /**
     * Section 6.5: entering PiP when the user navigates away (home button,
     * recents) while watching a stream keeps playback visible in a floating
     * window. The 16:9 aspect ratio matches Twitch's source video shape.
     */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // The app opened a picker of its own: the viewer is still here, just choosing a photo.
        if (openingOwnScreen) {
            openingOwnScreen = false
            return
        }
        // Only float a PiP window when a stream is actually playing. Entering PiP
        // from a spinner or an error overlay just pops a black, chrome-less window
        // the user cannot retry from.
        // The viewer can turn PiP off to keep listening with nothing on screen.
        if (!backgroundPlayback.pipOnLeave || !currentRouteIsStream) return
        // Asked of the player only if one exists: reading `exoPlayer` builds one,
        // which used to happen on every Home press from any screen.
        val isPlaying = twitchPlayer.isPlayingIfBuilt
        if (isPlaying && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            runCatching { enterPictureInPictureMode(params) }
        }
    }

    override fun onDestroy() {
        isStarted = false
        openStreamLogin = null
        goLiveNotifications.watchingLogin = null
        uiScope.cancel()
        // Free the shared player only on a real finish (not a config-change teardown;
        // the manifest's configChanges already blocks rotation recreation). If the
        // process survives and the user reopens, TwitchPlayer rebuilds a fresh player.
        // A finishing Activity is the app being closed (recents swipe, or the PiP
        // window closed where that removes the task), so background play ends too:
        // drop the media session first so it never outlives the player it drives.
        if (isFinishing) {
            backgroundPlayback.onAppClosed()
            twitchPlayer.release()
        }
        super.onDestroy()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        // Surface PiP state into Compose so StreamScreen collapses to video only
        // (no back button, pills, ad badge, live badge, or chat) in the small window.
        isInPipState.value = isInPictureInPictureMode
        // Leaving PiP while already stopped means the window was closed, not
        // expanded (expanding brings the Activity back to started first).
        // BackgroundPlayback decides whether that pauses or plays on as audio.
        if (!isInPictureInPictureMode && lifecycle.currentState == Lifecycle.State.CREATED) {
            backgroundPlayback.onPipDismissed()
        }
    }

    private companion object {
        const val TAG = "MainActivity"
        const val THEME_CACHE = "last_theme"
        const val THEME_KEY = "theme"
        const val SHAPE_KEY = "shape"
    }
}
