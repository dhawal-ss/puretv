package com.puretv.twitch.desktop.di

import com.puretv.twitch.desktop.player.VolumeMemory
import com.puretv.twitch.desktop.player.audioLevellingInUse
import com.puretv.twitch.desktop.platform.VideoOutputChoice
import com.puretv.twitch.desktop.platform.AppDirs
import com.puretv.twitch.desktop.auth.DesktopOAuthManager
import com.puretv.twitch.desktop.data.DesktopSettingsStore
import com.puretv.twitch.desktop.data.FollowStore
import com.puretv.twitch.desktop.data.LiveNotifyFileStore
import com.puretv.twitch.desktop.notify.DesktopLiveNotifier
import com.puretv.twitch.desktop.ui.NavigationRequests
import com.puretv.twitch.core.api.TwitchApiClient
import com.puretv.twitch.core.api.retryOnceIfUnauthorized
import com.puretv.twitch.core.notify.LiveFollowsMonitor
import com.puretv.twitch.core.repository.StreamRepository
import com.puretv.twitch.core.playback.FlipOrigin
import com.puretv.twitch.desktop.player.ChannelClaims
import com.puretv.twitch.desktop.player.PlayTicket
import com.puretv.twitch.desktop.player.WindowPlayback
import androidx.compose.ui.window.TrayState
import com.puretv.twitch.desktop.data.ViewerHistoryStore
import com.puretv.twitch.desktop.data.WatchProgressStore
import com.puretv.twitch.desktop.data.HistoryWriter
import com.puretv.twitch.desktop.ui.HistoryViewModel
import com.puretv.twitch.core.history.WatchHistory
import com.puretv.twitch.core.model.PlaybackBackend
import com.puretv.twitch.desktop.player.DesktopPlayer
import com.puretv.twitch.desktop.player.DesktopPlayerProvider
import com.puretv.twitch.core.emotes.EmoteCache
import com.puretv.twitch.core.emotes.PersistentEmoteCache
import com.puretv.twitch.core.storage.FileTextStore
import java.io.File
import coil3.disk.DiskCache
import okio.Path.Companion.toOkioPath
import com.puretv.twitch.desktop.player.LocalStreamProxy
import com.puretv.twitch.desktop.player.MpvPlayer
import com.puretv.twitch.desktop.player.NativeLibs
import com.puretv.twitch.desktop.player.VlcEngines
import com.puretv.twitch.desktop.player.RtxVlcSupport
import com.puretv.twitch.desktop.player.RtxVideoChoice
import com.puretv.twitch.desktop.platform.RtxGpu
import com.puretv.twitch.desktop.player.VlcPlayer
import com.puretv.twitch.desktop.update.UpdateManager
import com.puretv.twitch.core.follows.FollowStatus
import com.puretv.twitch.core.follows.FollowedChannelsService
import com.puretv.twitch.core.follows.FollowedChannelsSource
import com.puretv.twitch.core.follows.FollowedRef
import com.puretv.twitch.core.follows.LocalFollowStore
import com.puretv.twitch.core.follows.withLiveLocalFollows
import com.puretv.twitch.desktop.ui.BrowseViewModel
import com.puretv.twitch.desktop.ui.CategoryViewModel
import com.puretv.twitch.desktop.ui.ChannelStatsViewModel
import com.puretv.twitch.desktop.ui.ChannelViewModel
import com.puretv.twitch.desktop.ui.FollowedRailViewModel
import com.puretv.twitch.desktop.ui.HomeViewModel
import com.puretv.twitch.desktop.ui.LoginViewModel
import com.puretv.twitch.desktop.ui.MultiSession
import com.puretv.twitch.desktop.ui.MultiViewViewModel
import com.puretv.twitch.desktop.ui.TileSource
import com.puretv.twitch.desktop.ui.SearchViewModel
import com.puretv.twitch.desktop.ui.WindowRegistry
import com.puretv.twitch.desktop.ui.SettingsViewModel
import com.puretv.twitch.desktop.ui.emotes.CoilEmoteDownloader
import com.puretv.twitch.desktop.ui.emotes.EmoteDownloader
import com.puretv.twitch.desktop.ui.emotes.EmoteFrameCache
import com.puretv.twitch.desktop.ui.StreamViewModel
import com.puretv.twitch.desktop.ui.VodListViewModel
import com.puretv.twitch.desktop.ui.VodLaunch
import com.puretv.twitch.desktop.ui.VodChatViewModel
import com.puretv.twitch.desktop.ui.VodPlayerViewModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import org.koin.core.parameter.parametersOf
import org.koin.core.qualifier.named
import java.util.concurrent.TimeUnit
import org.koin.dsl.module

/**
 * SECTION 11/12.4: Windows-specific Koin bindings layered on top of
 * `coreModule` (shared API client, repositories, ad-block engine, chat
 * client - Sections 3 to 5). Mirrors `androidModule`/`tvModule` in shape;
 * differs in *what* backs persistence (file-based, not Room/DataStore) and
 * playback (VLCJ + local proxy, not ExoPlayer).
 *
 * NOTE - ViewModels are bound with `factory { }`, not Koin's `viewModel { }`
 * DSL (that's an AndroidX-lifecycle integration this plain-JVM module doesn't
 * pull in). Screens obtain them via `rememberDesktopViewModel { koin.get() }`
 * / `rememberDesktopViewModel(login) { koin.get { parametersOf(login) } }`.
 */
/** Koin name of the image loader's own [HttpClient] (see desktopModule). */
val IMAGE_HTTP_CLIENT = named("images")

val desktopModule = module {
    // --- Networking engine (coreModule provides `single { buildKtorClient(get()) }`,
    // which resolves an `HttpClientEngine` - OkHttp here, matching Android/TV). ---
    // OkHttp queues anything past 5 requests to one host, even over HTTP/2, and
    // opening a stream alone fires about six to api.twitch.tv (plus the Following
    // fan-out). Ktor applies this after installing its own dispatcher.
    single<HttpClientEngine> {
        OkHttp.create {
            config { dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 16; maxRequests = 64 }) }
        }
    }

    // --- Persistence -------------------------------------------------------
    // Takes TokenHolder (from coreModule) so saved tokens flow back into the
    // shared HttpClient auth path on both fresh login and cold-start restore.
    single { DesktopSettingsStore(get()) }
    // PureTV follows (the in-app library, following.json) - see FollowStore. The same
    // object is the LocalFollowStore that core merges with the viewer's Twitch follows.
    single { FollowStore() }
    single<LocalFollowStore> { get<FollowStore>() }
    // Go-live alerts. The monitor is the app's one asker of live status (see
    // LiveFollowsMonitor): the rail reads the followed feed through it, the alert timer
    // in main.kt polls the channels the viewer turned the bell on for, and whatever
    // just went live becomes a tray notification.
    single { TrayState() }
    single { NavigationRequests() }
    single { DesktopLiveNotifier() }
    single { LiveNotifyFileStore() }
    single {
        val store = get<DesktopSettingsStore>()
        val api = get<TwitchApiClient>()
        val notifier = get<DesktopLiveNotifier>()
        val streams = get<StreamRepository>()
        val http = get<HttpClient>()
        val localFollows = get<LocalFollowStore>()
        LiveFollowsMonitor(
            // Twitch follows that are live, plus PureTV follows that are live, for the
            // rail and Home. Alerts are separate (fetchWatched, per bell).
            fetchLive = { userId ->
                val renew: suspend () -> Unit = { store.refreshIfNeeded(http, force = true) }
                val twitch = retryOnceIfUnauthorized(renew = renew) { api.getFollowedStreams(userId) }
                withLiveLocalFollows(
                    alreadyLive = twitch,
                    local = localFollows.all(),
                    byIds = { ids -> retryOnceIfUnauthorized(renew = renew) { api.getStreams(userIds = ids, first = 100) } },
                    byLogins = { logins -> retryOnceIfUnauthorized(renew = renew) { api.getStreams(userLogins = logins, first = 100) } },
                )
            },
            // By login, so it covers channels the viewer does not follow and works signed
            // out. A 401 renews the sign-in once and asks again, because the tray can sit
            // for days and Twitch may drop a token early.
            fetchWatched = { logins ->
                retryOnceIfUnauthorized(renew = { store.refreshIfNeeded(http, force = true) }) { streams.streamsForChannels(logins) }
            },
            store = get<LiveNotifyFileStore>(),
            settings = { store.settings.value },
            clock = System::currentTimeMillis,
            onGoLive = { streams -> notifier.show(streams) },
        )
    }
    // Followed-rail data: real Twitch follows (paginated) plus PureTV follows (the
    // rail passes them in as pins), with live status from the shared monitor.
    single {
        val monitor = get<LiveFollowsMonitor>()
        FollowedChannelsService(get(), followedLive = { userId -> monitor.followedLive(userId) })
    }
    single<FollowedChannelsSource> { get<FollowedChannelsService>() }
    // Follow buttons. A PureTV follow is saved at once (signed in or not); a Twitch
    // follow happens on twitch.tv, and the button re-checks when the window gets focus
    // back. Either way the cached lists are dropped so the rail and Home update.
    single {
        val api = get<TwitchApiClient>()
        val store = get<DesktopSettingsStore>()
        val http = get<HttpClient>()
        val follows = get<FollowedChannelsService>()
        val monitor = get<LiveFollowsMonitor>()
        FollowStatus(
            checkOne = { userId, broadcasterId ->
                retryOnceIfUnauthorized(renew = { store.refreshIfNeeded(http, force = true) }) { api.isFollowing(userId, broadcasterId) }
            },
            followedIds = { userId -> follows.followedIds(userId) },
            onFollowsChanged = {
                follows.forgetFollows()
                monitor.forgetFeed()
            },
            local = get(),
            onLocalFollowsChanged = { monitor.forgetFeed() },
        )
    }
    // Per-VOD playback positions ("continue watching") - see WatchProgressStore.
    single { WatchProgressStore() }
    // What was watched, live and past broadcasts, for History. The viewer's own data, so
    // it lives with the settings, not in the cache folder. Local only; read on first use.
    single { WatchHistory(FileTextStore(File(AppDirs.data, "history")), System::currentTimeMillis) }
    single { com.puretv.twitch.core.chat.BlockedUsers(FileTextStore(File(AppDirs.data, "chat"))) }
    single { HistoryWriter(get()) }
    factory { HistoryViewModel(get(), get(), get()) }
    // Locally-persisted viewer-count history for the channel stats panel - see ViewerHistoryStore.
    single { ViewerHistoryStore() }
    // In-app auto-updater (GitHub Releases) - see UpdateManager.
    single { UpdateManager() }
    // One Coil disk cache for the whole app: the image loader fills it with
    // avatars, thumbnails and emotes, and the animated-emote decoder reads from
    // it, so an emote already on disk is never downloaded again. Bounded so it
    // can never grow without limit.
    single<DiskCache> {
        DiskCache.Builder()
            .directory(AppDirs.imageCache.toOkioPath())
            .maxSizeBytes(256L * 1024 * 1024)
            .build()
    }
    // The image loader's own client (#50). Coil's default one queues anything past 5
    // requests to one host, and every 7TV emote comes from cdn.7tv.app, so a chat
    // full of new emotes waited in line behind animated ones of up to 2 MB. A pool of
    // its own also keeps images from queueing behind API calls, or those behind them.
    // Connect and between-bytes timeouts only: no fixed total fits a 2 MB emote on a
    // slow connection.
    single(IMAGE_HTTP_CLIENT) {
        HttpClient(
            OkHttp.create {
                config {
                    dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 16; maxRequests = 64 })
                    connectTimeout(10, TimeUnit.SECONDS)
                    readTimeout(20, TimeUnit.SECONDS)
                    callTimeout(0, TimeUnit.SECONDS)
                }
            },
        )
    }
    single<EmoteDownloader> { CoilEmoteDownloader }
    single { EmoteFrameCache(get(), get()) }
    // Emote lists survive restarts so chat shows emotes on its first lines.
    single<EmoteCache> {
        PersistentEmoteCache(FileTextStore(File(AppDirs.cache, "emotes")))
    }

    // --- Playback ------------------------------------------------------------
    // Built on first use (the background warm-up just after the first window, or
    // the first stream open), never on the way to the first window: creating it
    // loads libVLC and its plugins, or the 120 MB libmpv.
    // The app's libVLC instances, one per set of instance arguments (see VlcEngines): the
    // single-stream player, every multi-stream tile and every extra window make their
    // media players from the one their settings ask for. VLC takes the audio normalizer
    // (and its strength) only as instance arguments, so it is part of which instance a
    // player is on, and a change moves the players over (main() passes changes on).
    single {
        val store = get<DesktopSettingsStore>()
        VlcEngines(
            levelling = { store.settings.value.audioLevellingInUse() },
            boostPercent = { store.settings.value.audioBoostPercent },
            videoOutputArgs = { key ->
                VideoOutputChoice.parse(store.settings.value.desktopVideoOutput).vlcArgs(rtxInUse = key.rtx.any)
            },
        )
    }
    // NVIDIA RTX Video runs on instances of its own, for the main player only (see
    // RtxVlcSupport). Without an RTX card the choice is always "nothing".
    single {
        val store = get<DesktopSettingsStore>()
        RtxVlcSupport(choice = { RtxVideoChoice.from(store.settings.value, RtxGpu.present) })
    }
    single {
        val store = get<DesktopSettingsStore>()
        val engines = get<VlcEngines>()
        val rtx = get<RtxVlcSupport>()
        DesktopPlayerProvider {
            val mpv = store.settings.value.playbackBackend == PlaybackBackend.MPV && NativeLibs.mpvSupported()
            val player = if (mpv) MpvPlayer(store) else VlcPlayer(engines, rtx = rtx)
            // The sound the viewer left it at last time, and kept from now on.
            val saved = store.settings.value
            VolumeMemory.restore(player, saved.playerVolume, saved.playerMuted)
            VolumeMemory.follow(player, store)
            player
        }
    }
    single<DesktopPlayer> { get<DesktopPlayerProvider>().player }
    // LocalStreamProxy takes HttpClient (variant fetches) + BackupStreamResolver
    // (the player-type swap that actually removes ads) on top of the shared
    // PlayableStreamCache and AdBlockEngine. See the /variant route.
    single {
        val settingsStore = get<DesktopSettingsStore>()
        LocalStreamProxy(get(), get(), get(), get(), lowLatency = { settingsStore.settings.value.lowLatencyMode })
            .also { it.setAdBreakCapture(settingsStore.settings.value.adBreakCapture) }
    }

    // --- Auth ------------------------------------------------------------------
    single { DesktopOAuthManager() }

    // --- ViewModels (plain factories - see note above) -------------------------
    factory {
        val monitor = get<LiveFollowsMonitor>()
        HomeViewModel(
            get(), get(), get(), get(),
            followedLiveFor = { userId -> monitor.followedLive(userId) },
            followChanges = get<FollowStatus>().changes,
        )
    }
    factory {
        val store = get<DesktopSettingsStore>()
        val follows = get<FollowStore>()
        FollowedRailViewModel(
            source = get(),
            loggedInUserId = { if (store.isLoggedIn) store.sessionUserId else null },
            localPins = { follows.followed.value.map { FollowedRef(it.id, it.login, it.displayName) } },
        )
    }
    factory { BrowseViewModel(get(), get()) }
    // Category drill-down takes (gameId, gameName) from the tapped Browse card.
    factory { (gameId: String, gameName: String) -> CategoryViewModel(gameId, gameName, get()) }
    factory { SearchViewModel(get()) }
    // Tells a stale stop from a current one when one stream replaces another (flip, rail click).
    single { PlayTicket() }
    // The row a stream was opened from (Home, a category), so the keyboard can flip through it.
    single { FlipOrigin() }
    // Which windows watch which channel (see ChannelClaims), and the main window's player
    // and ticket: the app-wide ones. Other windows pass their own WindowPlayback as a second
    // parameter of the player view models below.
    single { ChannelClaims() }
    single {
        val players = get<DesktopPlayerProvider>()
        WindowPlayback(
            get(), { players.player }, isolated = false, claims = get(),
            // Screens wait for the build off the UI thread (PlayerGate), never on it.
            built = { players.isBuilt }, build = { players.awaitBuilt() },
        )
    }
    factory { params ->
        val playback = params.getOrNull<WindowPlayback>() ?: get<WindowPlayback>()
        StreamViewModel(
            params.get<String>(), get(), get(), get(), get(), get(), get(), playback.player, get(), get(), get(), get(), get(),
            playback.playTicket, playback.isolated, playback.claims,
            userEmotes = get(), chatCommands = get(), userCardLoader = get(), emoteDownloader = get(),
            historyWriter = get(),
        )
    }
    factory { (initial: TileSource) ->
        MultiViewViewModel(
            initial, get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(),
            claims = get(), admit = get<WindowRegistry>()::admitPlayer, userCardLoader = get(), emoteDownloader = get(),
            historyWriter = get(),
        )
    }
    // The multi-stream session outlives the screen: tiles popped out into their own windows keep playing.
    single {
        val koin = getKoin()
        MultiSession(
            create = { login -> koin.get<MultiViewViewModel> { parametersOf(TileSource.Live(login)) } },
            createVod = { vod -> koin.get<MultiViewViewModel> { parametersOf(vod) } },
            admit = { koin.get<WindowRegistry>().admitPlayer() },
        )
    }
    // Every PureTV window and the limits between them. Tiles count toward the player cap.
    single {
        val koin = getKoin()
        WindowRegistry(tiles = { koin.get<MultiSession>().current.value?.state?.value?.layout?.tiles?.size ?: 0 })
            .also { WindowRegistry.instance = it }
    }
    factory { (channelLogin: String) -> ChannelViewModel(channelLogin, get(), get()) }
    factory { (channelLogin: String) -> ChannelStatsViewModel(channelLogin, get(), get()) }
    factory {
        val players = get<DesktopPlayerProvider>()
        // Live on both engines (VLC moves to the instance with or without it, and main()
        // passes the change on to every other VLC player); never builds a player just to
        // tell it about the setting.
        SettingsViewModel(
            get(),
            onAudioLevellingChange = { level -> players.ifCreated { it.setAudioLevelling(level) } },
            onRtxVideoChange = { players.ifCreated { it.applyRtxVideo() } },
        )
    }
    // LoginViewModel collaborators: settingsStore, oauthManager, httpClient,
    // tokenHolder (for "set token BEFORE first authed call"), apiClient (for
    // resolving the broadcaster's own userId/login via GET /users).
    factory { LoginViewModel(get(), get(), get(), get(), get()) }
    factory { (userId: String) -> VodListViewModel(userId, get()) }
    factory { (userId: String, login: String) -> com.puretv.twitch.desktop.ui.ClipListViewModel(userId, login, get()) }
    factory { params ->
        val playback = params.getOrNull<WindowPlayback>() ?: get<WindowPlayback>()
        VodPlayerViewModel(params.get<VodLaunch>(), playback.player, get(), get(), get(), playback.playTicket, historyWriter = get(), clips = get())
    }
    factory { params ->
        val playback = params.getOrNull<WindowPlayback>() ?: get<WindowPlayback>()
        VodChatViewModel(params.get<String>(0), params.get<String>(1), playback.player, get(), get(), get())
    }
}

/** Convenience for screens: `koin.get<StreamViewModel> { parametersOf(channelLogin) }`. */
internal inline fun <reified T : Any> org.koin.core.Koin.getWithParam(param: Any): T =
    get(parameters = { parametersOf(param) })
