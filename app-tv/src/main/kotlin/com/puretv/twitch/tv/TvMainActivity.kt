package com.puretv.twitch.tv

import android.content.Intent
import java.util.concurrent.atomic.AtomicReference
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import androidx.navigation.compose.rememberNavController
import com.puretv.twitch.core.link.TwitchLinkParser
import com.puretv.twitch.core.stream.PlayableStreamCache
import com.puretv.twitch.tv.data.AppSettingsStore
import com.puretv.twitch.tv.notify.TvGoLiveMonitor
import com.puretv.twitch.tv.ui.PureTvTvNavHost
import com.puretv.twitch.tv.ui.Routes
import com.puretv.twitch.tv.ui.components.LocalAnimateEmotes
import com.puretv.twitch.tv.ui.components.LocalStreamPrewarm
import com.puretv.twitch.tv.ui.components.ProvideTvMinuteClock
import com.puretv.twitch.tv.ui.components.TvGoLiveBanner
import com.puretv.twitch.tv.ui.theme.PureTvTvTheme
import com.puretv.twitch.tv.ui.theme.ThemeVariant
import com.puretv.twitch.tv.update.TvUpdateManager
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.getKoin

/**
 * SECTION 07.1 / 07.2 [CRITICAL]: single-Activity host for the TV Navigation
 * Compose graph, launched via the LEANBACK_LAUNCHER intent filter.
 *
 * Two responsibilities beyond hosting Compose (mirrors `MainActivity` on the
 * phone, minus PiP: Android TV doesn't support Picture-in-Picture):
 *
 *  1. Capture the OAuth redirect (`puretv-twitch://auth?code=...&state=...`)
 *     and forward it to whichever `TvLoginViewModel` is alive via
 *     [AuthRedirectBus]: same in-process pub/sub pattern as the phone app,
 *     bridging Activity Intent handling into the Compose tree.
 *  2. Nothing else needs platform-activity wiring: D-pad/remote input is
 *     handled declaratively by Compose's focus system inside each screen
 *     (Section 7.3): no `dispatchKeyEvent` override required at this layer.
 *
 * ## Why the theme is not read from inside composition
 *
 * The palette is a user setting, so it comes from [AppSettingsStore]. Resolving
 * that store is not free: its construction forces the encrypted token prefs
 * open, which builds a Keystore master key, and on a first run that is hundreds
 * of milliseconds of work that [PureTvTvApp] deliberately does off the main
 * thread. Resolving it inside `setContent` would drag all of it back onto the
 * main thread and into the first frame, where a slow SoC turns it into a
 * startup stall and any failure in it takes the Activity down before the app
 * has drawn anything. So the store is resolved on IO and the variant arrives as
 * plain Compose state, defaulting to the standard palette until it does.
 */
@UnstableApi
class TvMainActivity : ComponentActivity() {

    /** Drives the palette. Read in composition; only ever written from IO. */
    private val themeVariant = mutableStateOf(ThemeVariant.VIOLET_DUSK)
    private val animateEmotes = mutableStateOf(true)

    /** A route a twitch.tv or puretv:// link asked for, waiting for the nav host to open it. */
    private val pendingOpen = MutableStateFlow<String?>(null)

    // A settings read is never worth losing the Activity for, so failures land
    // in the log and the default palette stays.
    private val uiScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            CoroutineExceptionHandler { _, e -> Log.w(TAG, "Theme observer stopped", e) },
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleAuthRedirect(intent)
        if (savedInstanceState == null) takeLink(intent)
        restoreLastTheme()
        observeTheme()

        // Resolving the cache builds the whole networking stack, which has no place on
        // the main thread before the first frame. It is built on IO meanwhile, and a
        // focus that beats it there resolves it then.
        val streamCache = AtomicReference<PlayableStreamCache?>(null)
        uiScope.launch(Dispatchers.IO) { runCatching { streamCache.compareAndSet(null, getKoin().get()) } }
        val streamPrewarm: (String) -> Unit = { login ->
            val cache = streamCache.get() ?: getKoin().get<PlayableStreamCache>().also { streamCache.set(it) }
            cache.prewarm(login)
        }
        val goLive = getKoin().get<TvGoLiveMonitor>()
        setContent {
            val navController = rememberNavController()
            // No banner for the channel already playing.
            LaunchedEffect(navController) {
                navController.currentBackStackEntryFlow.collect { entry ->
                    goLive.watchingLogin =
                        if (entry.destination.route == Routes.STREAM) entry.arguments?.getString("channelLogin") else null
                }
            }
            PureTvTvTheme(variant = themeVariant.value) {
                CompositionLocalProvider(
                    LocalStreamPrewarm provides streamPrewarm,
                    LocalAnimateEmotes provides animateEmotes.value,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        // One minute tick shared by every live card's uptime badge.
                        ProvideTvMinuteClock { PureTvTvNavHost(navController = navController, pendingOpen = pendingOpen) }
                        // Drawn above every screen and never focusable (see TvGoLiveBanner),
                        // so it shows over Home, Following or a playing stream without
                        // touching where the D-pad is.
                        TvGoLiveBanner(
                            queue = goLive.banners,
                            modifier = Modifier.align(Alignment.TopEnd).padding(top = 32.dp, end = 48.dp),
                        )
                    }
                }
            }
        }
    }

    // Go-live banners poll only while PureTV is on screen; a TV app sitting in the
    // background never touches the network for them.
    override fun onStart() {
        super.onStart()
        runCatching { getKoin().get<TvGoLiveMonitor>().start() }
            .onFailure { Log.w(TAG, "Could not start go-live checks", it) }
    }

    override fun onStop() {
        runCatching { getKoin().get<TvGoLiveMonitor>().stop() }
        super.onStop()
    }

    /**
     * Picks the update back up after the viewer has been to system Settings to
     * grant "install unknown apps".
     *
     * Nothing was downloaded before they left, by design, so there is no
     * in-flight work to resume: this only re-reads consent and, if it is now
     * granted, starts the install that was deferred. Without it the viewer
     * returns to the very screen asking for the permission they just gave,
     * which reads as the app having ignored them. Best-effort, and never worth
     * taking the Activity down for.
     */
    override fun onResume() {
        super.onResume()
        runCatching { getKoin().get<TvUpdateManager>().refreshInstallConsent() }
            .onFailure { Log.w(TAG, "Could not re-check install consent", it) }
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    /** Collected at the root so changing the palette re-tones the whole tree at once. */
    /**
     * The palette the app last ran with, from a small plain preferences file. The real
     * setting lives in the encrypted store, which is built off the main thread and
     * arrives a moment after the first frame, so a viewer on another palette saw the
     * default one flash first. Reading this file costs about a millisecond.
     */
    private fun restoreLastTheme() {
        getSharedPreferences(THEME_CACHE, MODE_PRIVATE).getString(THEME_KEY, null)
            ?.let { themeVariant.value = ThemeVariant.fromKey(it) }
    }

    private fun rememberTheme(theme: String) {
        val saved = getSharedPreferences(THEME_CACHE, MODE_PRIVATE)
        if (saved.getString(THEME_KEY, null) != theme) saved.edit().putString(THEME_KEY, theme).apply()
    }

    private fun observeTheme() {
        uiScope.launch {
            val store = withContext(Dispatchers.IO) { getKoin().get<AppSettingsStore>() }
            store.flow
                .map { ThemeVariant.fromKey(it.theme) }
                .distinctUntilChanged()
                .catch { e -> Log.w(TAG, "Theme setting unreadable, keeping the default", e) }
                .collect {
                    themeVariant.value = it
                    rememberTheme(it.key)
                }
        }
        uiScope.launch {
            val store = withContext(Dispatchers.IO) { getKoin().get<AppSettingsStore>() }
            store.flow
                .map { it.animateEmotes }
                .distinctUntilChanged()
                .catch { e -> Log.w(TAG, "Emote setting unreadable, keeping the default", e) }
                .collect { animateEmotes.value = it }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAuthRedirect(intent)
        takeLink(intent)
    }

    /** Section 3.2: extracts `code`/`state` from the `puretv-twitch://auth` deep link. */
    private fun handleAuthRedirect(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme != "puretv-twitch" || data.host != "auth") return

        val code = data.getQueryParameter("code")
        val state = data.getQueryParameter("state")
        if (code != null && state != null) {
            AuthRedirectBus.emit(code, state)
        }
    }

    /**
     * A twitch.tv or puretv:// link (see the intent filters in the manifest), read
     * once: the data is cleared so a later re-read of this intent opens nothing.
     * Only links the shared parser understands get through.
     */
    private fun takeLink(intent: Intent?) {
        intent ?: return
        if (intent.action != Intent.ACTION_VIEW) return
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val link = intent.dataString?.takeIf { TwitchLinkParser.parse(it) != null } ?: return
        intent.data = null
        pendingOpen.value = Routes.link(link)
    }

    private companion object {
        const val TAG = "TvMainActivity"
        const val THEME_CACHE = "last_theme"
        const val THEME_KEY = "theme"
    }
}

/**
 * Minimal in-process pub/sub so [TvMainActivity.onNewIntent] (which fires
 * outside Compose's lifecycle) can hand the OAuth `code`/`state` pair to
 * whichever `LoginViewModel` instance is currently collecting. Identical
 * design to the phone app's `AuthRedirectBus` (kept as a separate object,
 * not shared, since it lives in this app's package and is wired into this
 * app's `TvMainActivity`/`LoginViewModel` only).
 */
object AuthRedirectBus {
    data class Redirect(val code: String, val state: String)

    private val _events = kotlinx.coroutines.flow.MutableSharedFlow<Redirect>(extraBufferCapacity = 1)
    val events: kotlinx.coroutines.flow.SharedFlow<Redirect> = _events

    fun emit(code: String, state: String) {
        _events.tryEmit(Redirect(code, state))
    }
}
