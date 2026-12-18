package com.puretv.twitch.tv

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
import com.puretv.twitch.core.adblock.AdBlockEngine
import com.puretv.twitch.core.di.coreModule
import com.puretv.twitch.core.perf.TimingLog
import com.puretv.twitch.tv.data.AppSettingsStore
import com.puretv.twitch.tv.data.TokenRefresher
import com.puretv.twitch.tv.di.tvModule
import com.puretv.twitch.tv.player.TvPlayer
import com.puretv.twitch.tv.ui.UiLanguage
import com.puretv.twitch.tv.ui.components.AwaitTvEmotePrefetch
import com.puretv.twitch.tv.ui.theme.crossfadeFactory
import com.puretv.twitch.tv.update.TvUpdateManager
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.startKoin

/**
 * SECTION 11 / 12.2, wires the shared `coreModule` (API client, OAuth,
 * ad-block engine, chat, emotes, repositories) plus [tvModule] (Room DB,
 * encrypted token storage, DataStore settings, the TV player wrapper, and
 * this app's ViewModels) into a single Koin graph.
 *
 * Mirrors the phone app's `PureTvApp` startup at the wiring level (Section 12.2:
 * app-tv shares no UI code with app-android, just `core`): the same off-main
 * settings prime + launch token refresh + ad-block-toggle sync run here so a
 * returning viewer's session survives token expiry and the first composition
 * never blocks on Keystore/DataStore disk I/O.
 */
class PureTvTvApp : Application(), SingletonImageLoader.Factory {

    // Process-lifetime scope for one-shot startup work. SupervisorJob so one
    // failure never tears down the others, and a handler because a SupervisorJob
    // alone does not make this fail-soft: an exception with nowhere to go
    // reaches the thread's default handler, and the process dies before the
    // first frame. Every job below is best-effort priming, so none of them is
    // worth a launch failure. What the viewer sees instead is a signed-out app
    // or a stale setting, which they can act on.
    private val startupFailures = CoroutineExceptionHandler { _, e ->
        Log.e(TAG, "Startup priming failed, continuing without it", e)
    }
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + startupFailures)

    /** Artwork fades in from its placeholder; Coil skips the fade for images already in memory. */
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
                add(AwaitTvEmotePrefetch())
            }
            // Sized on purpose: the default is 2% of free space, which on a nearly
            // full TV stick is too little to hold a busy channel's emotes. Same folder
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
        // Before anything builds text, so the first frame is already in the chosen language.
        UiLanguage.install(this)
        val koinApp = startKoin {
            androidLogger()
            androidContext(this@PureTvTvApp)
            modules(coreModule, tvModule)
        }

        appScope.launch {
            // Construct AppSettingsStore OFF the main thread: its init forces the
            // EncryptedSharedPreferences open (Keystore master-key build + prefs
            // decrypt) and primes the shared core TokenHolder so the first
            // authenticated request already has a bearer token. On first launch the
            // key is generated (hundreds of ms), doing it here keeps that off the
            // first composition where it would risk a startup ANR / visible jank.
            koinApp.koin.get<AppSettingsStore>()

            // Best-effort: extend the session with the stored refresh token once per
            // process (off-main, fail-soft, a failure keeps the current session).
            koinApp.koin.get<TokenRefresher>().refreshIfPossible()

            // Silent launch update check: surfaces an "Update available" banner on
            // Home / a prompt in Settings when a newer TV APK is published. Fully
            // fail-soft (no manifest / offline → stays idle, no nagging).
            koinApp.koin.get<TvUpdateManager>().checkForUpdates()
        }

        // Keep the in-process ad-block interceptor in sync with the user's
        // "Enable ad block" switch. The singleton AdBlockEngine + interceptor are
        // process-wide, so a single long-lived collector owns this; flipping the
        // switch in Settings takes effect on the next playlist refresh.
        // The Language setting applies as soon as it changes, on every open screen.
        appScope.launch {
            koinApp.koin.get<AppSettingsStore>().flow
                .map { it.language }
                .distinctUntilChanged()
                .collect { value -> withContext(Dispatchers.Main) { UiLanguage.apply(this@PureTvTvApp, value) } }
        }

        appScope.launch {
            val engine = koinApp.koin.get<AdBlockEngine>()
            koinApp.koin.get<AppSettingsStore>().flow
                .map { it.adBlockEnabled }
                .distinctUntilChanged()
                .collect { engine.setEnabled(it) }
        }

        // "Even out loud and quiet audio" and its strength switch live: the
        // player's audio processor reads both on the audio thread. The level goes
        // first, so switching on never plays a frame at the previous strength.
        appScope.launch {
            val player = koinApp.koin.get<TvPlayer>()
            koinApp.koin.get<AppSettingsStore>().flow
                .map { Triple(it.audioNormalizer, it.audioLevelling, it.audioBoostPercent) }
                .distinctUntilChanged()
                .collect { (on, level, boost) ->
                    player.setAudioLevelling(level)
                    player.setAudioNormalizer(on)
                    player.setVolumeBoost(boost)
                }
        }
    }

    // "System default" follows a device language change without a restart.
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        UiLanguage.refresh()
    }

    private companion object {
        const val TAG = "PureTvTvApp"
        const val IMAGE_DISK_CACHE_BYTES = 128L * 1024 * 1024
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
