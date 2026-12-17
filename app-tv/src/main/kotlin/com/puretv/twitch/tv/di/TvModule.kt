package com.puretv.twitch.tv.di

import androidx.media3.common.util.UnstableApi
import androidx.room.Room
import com.puretv.twitch.core.api.TwitchApiClient
import com.puretv.twitch.core.api.retryOnceIfUnauthorized
import com.puretv.twitch.core.di.TokenHolder
import com.puretv.twitch.core.notify.LiveFollowsMonitor
import com.puretv.twitch.core.playback.FlipOrigin
import com.puretv.twitch.core.emotes.EmoteCache
import com.puretv.twitch.core.emotes.PersistentEmoteCache
import com.puretv.twitch.core.storage.FileTextStore
import com.puretv.twitch.core.history.WatchHistory
import com.puretv.twitch.core.follows.FollowedChannelsService
import com.puretv.twitch.core.follows.FollowedChannelsSource
import com.puretv.twitch.core.follows.FollowStatus
import com.puretv.twitch.core.follows.LocalFollowStore
import com.puretv.twitch.core.follows.withLiveLocalFollows
import com.puretv.twitch.tv.data.RoomLocalFollowStore
import com.puretv.twitch.tv.data.AppSettingsStore
import com.puretv.twitch.tv.data.SecureTokenStore
import com.puretv.twitch.tv.data.TokenRefresher
import com.puretv.twitch.tv.data.db.MIGRATION_1_2
import com.puretv.twitch.tv.data.db.MIGRATION_2_3
import com.puretv.twitch.tv.data.db.PureTvTvDatabase
import com.puretv.twitch.tv.notify.DataStoreLiveNotifyStore
import com.puretv.twitch.tv.notify.TvGoLiveMonitor
import com.puretv.twitch.tv.player.TvPlayer
import com.puretv.twitch.tv.update.TvUpdateManager
import com.puretv.twitch.tv.ui.BrowseViewModel
import com.puretv.twitch.tv.ui.CategoryViewModel
import com.puretv.twitch.tv.ui.ChannelViewModel
import com.puretv.twitch.tv.ui.HomeViewModel
import com.puretv.twitch.tv.ui.TvHistoryViewModel
import com.puretv.twitch.tv.ui.LoginViewModel
import com.puretv.twitch.tv.ui.SearchViewModel
import com.puretv.twitch.tv.ui.SettingsViewModel
import com.puretv.twitch.tv.ui.StreamViewModel
import com.puretv.twitch.tv.ui.TvFollowingViewModel
import com.puretv.twitch.tv.ui.TvVodViewModel
import com.puretv.twitch.tv.ui.VodLaunch
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.flow.first
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.viewmodel.dsl.viewModel
import org.koin.dsl.module
import java.io.File

/**
 * SECTION 11 / 12.2: TV-specific Koin bindings layered on top of
 * `coreModule`, mirroring `androidModule` 1:1 (Room database, encrypted
 * token storage, DataStore-backed settings, the ExoPlayer wrapper, and
 * screen ViewModels) but pointed at this app's own TV-specific classes.
 */
@OptIn(UnstableApi::class)
val tvModule = module {
    // --- Networking engine -------------------------------------------------
    // coreModule's `single { buildKtorClient(get()) }` resolves an
    // HttpClientEngine from here (OkHttp, matching androidModule / core's
    // android target). Without it the whole networking graph (HttpClient ->
    // TwitchApiClient -> repositories -> ViewModels) cannot construct, and the
    // app crashes on the first screen.
    // OkHttp queues anything past 5 requests to one host, even over HTTP/2, and
    // opening a stream alone fires about six to api.twitch.tv (plus the Following
    // fan-out). Ktor applies this after installing its own dispatcher.
    single<HttpClientEngine> {
        OkHttp.create {
            config { dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 16; maxRequests = 64 }) }
        }
    }

    // --- Persistence -----------------------------------------------------
    single {
        Room.databaseBuilder(get(), PureTvTvDatabase::class.java, PureTvTvDatabase.DB_NAME)
            // Every schema change gets a real Migration (1 to 2 added vod_progress,
            // 2 to 3 local_follows). No destructive fallback: it would silently wipe
            // the viewer's PureTV follows and history on any schema bump that missed one.
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
            .build()
    }
    single { get<PureTvTvDatabase>().vodProgressDao() }
    single { get<PureTvTvDatabase>().cachedStreamDao() }
    single { get<PureTvTvDatabase>().cachedChannelDao() }
    single { get<PureTvTvDatabase>().cachedEmoteDao() }
    // Emote lists survive restarts so chat shows emotes on its first lines.
    single<EmoteCache> { PersistentEmoteCache(FileTextStore(File(androidContext().cacheDir, "emotes"))) }
    // Watch history is the viewer's own data, so it lives in files/, not the cache
    // folder the system may clear. Local only.
    single { WatchHistory(FileTextStore(File(androidContext().filesDir, "history")), System::currentTimeMillis) }
    single { get<PureTvTvDatabase>().watchHistoryDao() }
    single { get<PureTvTvDatabase>().searchHistoryDao() }
    single { get<PureTvTvDatabase>().localFollowDao() }
    // PureTV follows: kept on this TV for every future version (see LocalFollow).
    single<LocalFollowStore> { RoomLocalFollowStore(get()) }

    single { SecureTokenStore(get()) }
    single { AppSettingsStore(get(), get(), get<TokenHolder>()) }
    // Launch-time access-token refresh + identity backfill (fail-soft).
    single { TokenRefresher(get(), get(), get()) }
    // Go-live banners. The monitor is the app's one asker of "which follows are
    // live" (see LiveFollowsMonitor): Home "Live now", Following and the banner
    // timer all read through it, and whatever just went live becomes a banner. A
    // 401 renews the sign-in once (the refresher's own one-minute guard applies)
    // and asks again.
    single { DataStoreLiveNotifyStore(androidContext()) }
    single { TvGoLiveMonitor(lazy { get<LiveFollowsMonitor>() }, lazy { get<AppSettingsStore>() }) }
    single {
        val api = get<TwitchApiClient>()
        val settings = get<AppSettingsStore>()
        val refresher = get<TokenRefresher>()
        val banners = get<TvGoLiveMonitor>()
        val streamRepo = get<com.puretv.twitch.core.repository.StreamRepository>()
        val localFollows = get<LocalFollowStore>()
        LiveFollowsMonitor(
            // Twitch follows that are live, plus PureTV follows that are live, for Home
            // "Live now" and Following. Banners are separate (fetchWatched, per bell).
            fetchLive = { userId ->
                val renew: suspend () -> Unit = { refresher.refreshIfPossible() }
                val twitch = retryOnceIfUnauthorized(renew = renew) { api.getFollowedStreams(userId) }
                withLiveLocalFollows(
                    alreadyLive = twitch,
                    local = localFollows.all(),
                    byIds = { ids -> retryOnceIfUnauthorized(renew = renew) { api.getStreams(userIds = ids, first = 100) } },
                    byLogins = { logins -> retryOnceIfUnauthorized(renew = renew) { api.getStreams(userLogins = logins, first = 100) } },
                )
            },
            // By login, so it covers channels the viewer does not follow and works signed out.
            fetchWatched = { logins ->
                retryOnceIfUnauthorized(renew = { refresher.refreshIfPossible() }) { streamRepo.streamsForChannels(logins) }
            },
            store = get<DataStoreLiveNotifyStore>(),
            settings = { settings.flow.first() },
            clock = System::currentTimeMillis,
            onGoLive = { streams -> banners.announce(streams) },
        )
    }
    // Followed-list data for the Following destination: real Twitch follows
    // (paginated) merged with PureTV follows, live status from the shared monitor.
    // Mirrors androidModule's binding.
    single {
        val monitor = get<LiveFollowsMonitor>()
        FollowedChannelsService(get(), followedLive = { userId -> monitor.followedLive(userId) }, localFollows = get())
    }
    single<FollowedChannelsSource> { get<FollowedChannelsService>() }
    // The channel page's follow button. A PureTV follow is saved here at once and
    // drops the shared live feed, so Following and Home update without a restart.
    // Twitch follows are only read (GET /channels/followed); nothing here writes to Twitch.
    single {
        val api = get<TwitchApiClient>()
        val refresher = get<TokenRefresher>()
        val follows = get<FollowedChannelsService>()
        val monitor = get<LiveFollowsMonitor>()
        FollowStatus(
            checkOne = { userId, broadcasterId ->
                retryOnceIfUnauthorized(renew = { refresher.refreshIfPossible() }) { api.isFollowing(userId, broadcasterId) }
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

    // In-app updater (GitHub Releases → PackageInstaller). Singleton so the
    // Settings section and the Home update banner observe one state.
    single { TvUpdateManager(get()) }

    // --- Playback ---------------------------------------------------------
    // Singleton: Section 7.4's immersive fullscreen stream screen is the only
    // consumer, but keeping it a Koin singleton (rather than per-screen) keeps
    // the wiring identical to the phone app and avoids re-creating ExoPlayer
    // on configuration changes. TvPlayer(context, adBlockEngine, backupStreamResolver,
    // httpClient, playableStreamCache): the backup resolver powers the seamless
    // ad-free player-type swap; the cache serves the master it already fetched.
    single { TvPlayer(get(), get(), get(), get(), get()) }

    // --- ViewModels --------------------------------------------------------
    // HomeViewModel(streamRepo, userRepo, settings, cachedStreamDao, tokenRefresher,
    // liveFollows): cached-first paint/write-through, the on-failure token refresh
    // so "Live Now" survives token expiry, and the shared live follows monitor.
    // + watchHistoryDao and vodProgressDao for the "Continue watching" row, and
    // followStatus so a follow change updates "Live now" at once.
    viewModel { HomeViewModel(get(), get(), get(), get(), get(), get(), get(), get(), get()) }
    // TvFollowingViewModel(followedChannelsSource, settings, followStatus): the Following
    // destination's own nav-rail screen, see TvFollowingScreen.
    viewModel { TvFollowingViewModel(get(), get(), get()) }
    viewModel { TvHistoryViewModel(get(), get(), get()) }
    // BrowseViewModel(channelRepo, tokenRefresher, settings): tokenRefresher recovers
    // the expired-token 401 that used to blank the category grid; settings hold
    // the chosen order.
    viewModel { BrowseViewModel(get(), get(), get()) }
    viewModel { (gameId: String) -> CategoryViewModel(gameId, get()) }
    viewModel { SearchViewModel(get()) }
    // The row a stream was opened from (Home, a category, Continue watching), so the
    // remote can flip through it. Screens record it when a card is opened.
    single { FlipOrigin() }
    // StreamViewModel(login, streams, channels, chat, emotes, adBlock, settings, cache,
    // badges, 7TV, liveFollows, flipOrigin, watchHistoryDao, player, watchHistory): a channel flip switches inside
    // this view model, and what is watched lands in the watch history.
    viewModel { (channelLogin: String) -> StreamViewModel(channelLogin, get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { (channelLogin: String) -> ChannelViewModel(channelLogin, get(), get(), get(), get()) }
    viewModel { (launch: VodLaunch) -> TvVodViewModel(launch, get(), get(), get(), get(), get(), get(), get(), clips = get()) }
    viewModel { (userId: String, login: String) -> com.puretv.twitch.tv.ui.TvClipListViewModel(userId, login, get()) }
    viewModel { SettingsViewModel(get()) }
    // Device Code Grant flow: (httpClient, settingsStore, userRepository).
    viewModel { LoginViewModel(get(), get(), get()) }
}
