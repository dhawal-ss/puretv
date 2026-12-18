package com.puretv.twitch.android

import android.app.Application
import android.content.res.Configuration
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.transitionFactory
import com.puretv.twitch.android.data.AppSettingsStore
import com.puretv.twitch.android.data.TokenRefresher
import com.puretv.twitch.android.di.androidModule
import com.puretv.twitch.android.notify.GoLiveMonitor
import com.puretv.twitch.android.notify.GoLiveNotifications
import com.puretv.twitch.android.notify.GoLiveScheduler
import com.puretv.twitch.android.player.BackgroundPlayback
import com.puretv.twitch.android.player.PowerSaveMode
import com.puretv.twitch.android.player.TwitchPlayer
import com.puretv.twitch.android.ui.UiLanguage
import com.puretv.twitch.android.ui.components.AwaitEmotePrefetch
import com.puretv.twitch.android.ui.theme.crossfadeFactory
import com.puretv.twitch.core.adblock.AdBlockEngine
import com.puretv.twitch.core.di.coreModule
import com.puretv.twitch.core.notify.LiveFollowsMonitor
import com.puretv.twitch.core.perf.TimingLog
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.startKoin
import org.koin.core.logger.Level

/**
 * SECTION 11: wires `coreModule` (shared) + `androidModule` (phone/tablet
 * specific: Room DB, ExoPlayer, DataStore, ViewModels) into a single Koin graph.
 */
class PureTvApp : Application(), SingletonImageLoader.Factory {

    // Process-lifetime scope for one-shot startup work. SupervisorJob so one
    // failure never tears down the others.
    // A handler, because a SupervisorJob alone does not make this fail-soft: an
    // exception with nowhere to go reaches the thread's default handler and the
    // process dies before the first frame. Every job below is best-effort
    // priming, so none of them is worth a launch failure. The viewer sees a
    // signed-out app or a stale setting instead, which they can act on.
    private val startupFailures = CoroutineExceptionHandler { _, e ->
        Log.e(TAG, "Startup priming failed, continuing without it", e)
    }
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + startupFailures)

    /**
     * Artwork fades in from the grey placeholder instead of popping. Coil skips the
     * fade for images already in memory, so scrolling back over cards never
     * re-animates them. The duration follows the system animator scale.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .transitionFactory(crossfadeFactory(applicationContext))
            // Animated emotes (Twitch GIFs, BTTV/FFZ/7TV GIF and WebP) used to show
            // only their first frame. ImageDecoder handles GIF and animated WebP on
            // API 28+; older devices fall back to Coil's GIF decoder.
            .components {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(AnimatedImageDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
                // Coil's own client allows 5 requests per host. Thumbnails, avatars and
                // Twitch emotes all come from one CDN host, and 7TV's animated emotes
                // (up to a couple of MB each) from another, so they queued in waves
                // and busy chats showed blank emotes. No overall timeout: a large
                // emote on a slow link still finishes rather than failing.
                add(KtorNetworkFetcherFactory(httpClient = { imageHttpClient() }))
                // A chat row asking for an emote the prefetcher is already downloading
                // waits for that download instead of starting a second one.
                add(AwaitEmotePrefetch())
            }
            // Sized on purpose: the default is 2% of free space, which on a nearly
            // full phone is too little to hold a busy channel's emotes. Same folder
            // as Coil's default, so the existing cache carries over.
            .diskCache {
                DiskCache.Builder()
                    .directory(applicationContext.cacheDir.resolve("image_cache").toOkioPath())
                    .maxSizeBytes(IMAGE_DISK_CACHE_BYTES)
                    .build()
            }
            .build()

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        // Local-only timing marks (time to first frame and so on) go to logcat;
        // read them with `adb logcat -s PureTvTiming`. Nothing is sent anywhere.
        TimingLog.sink = { line -> Log.i("PureTvTiming", line) }
        // Before anything builds text: notifications from a background start use it too.
        UiLanguage.install(this)
        val koinApp = startKoin {
            // Koin's own logging costs startup time and has nothing to say to a release build.
            androidLogger(if (BuildConfig.DEBUG) Level.INFO else Level.NONE)
            androidContext(this@PureTvApp)
            modules(coreModule, androidModule)
        }

        appScope.launch {
            // Construct AppSettingsStore OFF the main thread. Its init forces the
            // EncryptedSharedPreferences open (Android Keystore master-key build +
            // prefs decrypt), and on the very first launch the key is GENERATED,
            // which can take hundreds of ms. Doing it here keeps that disk + crypto
            // work off the first composition, where it would risk a startup ANR /
            // visible jank. This also primes the shared core TokenHolder so the
            // first authenticated request has a bearer token.
            koinApp.koin.get<AppSettingsStore>()
            // The update check lives in MainActivity: this runs for every process
            // start, including the go-live worker's, which must never contact GitHub.
        }

        // Keep the sign-in alive for as long as the process runs (background play
        // outlives the ~4h token). TokenRefresher only goes to the network when the
        // token is within minutes of expiring, so the tick itself costs a prefs read.
        // MainActivity.onResume adds a check on every return to the app.
        appScope.launch {
            koinApp.koin.get<AppSettingsStore>()
            val refresher = koinApp.koin.get<TokenRefresher>()
            while (isActive) {
                runCatching { refresher.refreshIfNeeded() }
                    .onFailure { Log.w(TAG, "Sign-in check failed, will retry", it) }
                delay(SESSION_CHECK_INTERVAL_MS)
            }
        }

        // Keep the in-process ad-block interceptor in sync with the user's
        // "Enable ad block" switch. The singleton AdBlockEngine + interceptor are
        // process-wide, so a single long-lived collector owns this; flipping the
        // switch in Settings takes effect on the next playlist refresh.
        appScope.launch {
            val engine = koinApp.koin.get<AdBlockEngine>()
            koinApp.koin.get<AppSettingsStore>().flow
                .map { it.adBlockEnabled }
                .distinctUntilChanged()
                .collect { engine.setEnabled(it) }
        }

        // Same pattern for "Background play": the stream screen and MainActivity
        // read it synchronously as the app leaves the foreground, so a process-
        // wide holder is kept current rather than suspending on DataStore there.
        appScope.launch {
            val playback = koinApp.koin.get<BackgroundPlayback>()
            koinApp.koin.get<AppSettingsStore>().flow
                .map { it.backgroundPlay }
                .distinctUntilChanged()
                .collect { playback.setEnabled(it) }
        }
        appScope.launch {
            val playback = koinApp.koin.get<BackgroundPlayback>()
            koinApp.koin.get<AppSettingsStore>().flow
                .map { it.pipOnLeave }
                .distinctUntilChanged()
                .collect { playback.setPipOnLeave(it) }
        }
        appScope.launch {
            val playback = koinApp.koin.get<BackgroundPlayback>()
            koinApp.koin.get<AppSettingsStore>().flow
                .map { it.audioOnlyInBackground }
                .distinctUntilChanged()
                .collect { playback.setAudioOnlyInBackground(it) }
        }

        // Go-live alerts. The notification channel exists from the first run so the
        // viewer can find it in Android settings; the background worker is scheduled
        // only while alerts are on, someone is signed in and at least one channel has
        // its bell on, and cancelled otherwise (no channels, no background wake-ups);
        // the in-app timer runs while the app is on screen. All three are local:
        // nothing is pushed to the phone, PureTV asks Twitch itself.
        appScope.launch {
            koinApp.koin.get<GoLiveNotifications>().ensureChannel()
        }
        appScope.launch {
            koinApp.koin.get<AppSettingsStore>().flow
                .map { it.liveNotifications && it.accessToken.isNotBlank() && it.notifyChannels.isNotEmpty() }
                .distinctUntilChanged()
                .collect { wanted ->
                    GoLiveScheduler.sync(this@PureTvApp, wanted)
                    // Alerts stopped (switched off, signed out, no channels): the first poll after
                    // they resume seeds silently instead of announcing a backlog.
                    if (!wanted) runCatching { koinApp.koin.get<LiveFollowsMonitor>().alertsStopped() }
                }
        }
        koinApp.koin.get<GoLiveMonitor>().start(appScope)

        // "Even out loud and quiet audio" and its strength switch live: the
        // player's audio processor reads both on the audio thread. The level goes
        // first, so switching on never plays a frame at the previous strength.
        appScope.launch {
            val player = koinApp.koin.get<TwitchPlayer>()
            koinApp.koin.get<AppSettingsStore>().flow
                .map { Triple(it.audioNormalizer, it.audioLevelling, it.audioBoostPercent) }
                .distinctUntilChanged()
                .collect { (on, level, boost) ->
                    player.setAudioLevelling(level)
                    player.setAudioNormalizer(on)
                    player.setVolumeBoost(boost)
                }
        }

        // The Language setting applies as soon as it changes, on every open screen.
        appScope.launch {
            koinApp.koin.get<AppSettingsStore>().flow
                .map { it.language }
                .distinctUntilChanged()
                .collect { value -> withContext(Dispatchers.Main) { UiLanguage.apply(this@PureTvApp, value) } }
        }

        // Battery saver caps Auto quality at 720p, live. The player is main-thread only.
        appScope.launch {
            val player = koinApp.koin.get<TwitchPlayer>()
            val mode = koinApp.koin.get<PowerSaveMode>()
            withContext(Dispatchers.Main) { mode.on.collect { player.setPowerSave(it) } }
        }
    }

    // "System default" follows a device language change without a restart.
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        UiLanguage.refresh()
    }

    private companion object {
        const val TAG = "PureTvApp"
        const val IMAGE_DISK_CACHE_BYTES = 256L * 1024 * 1024
        const val SESSION_CHECK_INTERVAL_MS = 5 * 60 * 1_000L
    }
}

/** Coil's HTTP client: its own (no API-client plugins), with OkHttp's per-host cap raised. */
private fun imageHttpClient(): HttpClient = HttpClient(OkHttp) {
    engine {
        config {
            dispatcher(okhttp3.Dispatcher().apply {
                maxRequestsPerHost = 16
                maxRequests = 64
            })
        }
    }
}
