package com.puretv.twitch.android.di

import androidx.media3.common.util.UnstableApi
import androidx.room.Room
import com.puretv.twitch.android.data.AppSettingsStore
import com.puretv.twitch.android.data.SecureTokenStore
import com.puretv.twitch.android.data.SessionManager
import com.puretv.twitch.android.data.TokenRefresher
import com.puretv.twitch.android.data.db.MIGRATION_1_2
import com.puretv.twitch.android.data.db.MIGRATION_2_3
import com.puretv.twitch.android.data.db.PureTvDatabase
import com.puretv.twitch.android.notify.DataStoreLiveNotifyStore
import com.puretv.twitch.android.notify.GoLiveMonitor
import com.puretv.twitch.android.notify.GoLiveNotifications
import com.puretv.twitch.android.player.BackgroundPlayback
import com.puretv.twitch.android.player.TwitchPlayer
import com.puretv.twitch.android.update.AndroidUpdateManager
import com.puretv.twitch.core.follows.FollowedChannelsService
import com.puretv.twitch.core.follows.FollowedChannelsSource
import com.puretv.twitch.core.follows.FollowStatus
import com.puretv.twitch.core.follows.LocalFollowStore
import com.puretv.twitch.core.follows.withLiveLocalFollows
import com.puretv.twitch.android.data.RoomLocalFollowStore
import com.puretv.twitch.android.ui.BrowseViewModel
import com.puretv.twitch.android.ui.CategoryViewModel
import com.puretv.twitch.android.ui.ChannelViewModel
import com.puretv.twitch.android.ui.HomeViewModel
import com.puretv.twitch.android.ui.HistoryViewModel
import com.puretv.twitch.android.ui.FollowingViewModel
import com.puretv.twitch.android.ui.LoginViewModel
import com.puretv.twitch.android.ui.SearchViewModel
import com.puretv.twitch.android.ui.SettingsViewModel
import com.puretv.twitch.android.ui.StreamViewModel
import com.puretv.twitch.android.ui.VodLaunch
import com.puretv.twitch.android.ui.VodPlayerViewModel
import com.puretv.twitch.android.ui.WelcomeViewModel
import com.puretv.twitch.core.api.TwitchApiClient
import com.puretv.twitch.core.api.retryOnceIfUnauthorized
import com.puretv.twitch.core.di.TokenHolder
import com.puretv.twitch.core.notify.LiveFollowsMonitor
import com.puretv.twitch.core.emotes.EmoteCache
import com.puretv.twitch.core.emotes.PersistentEmoteCache
import com.puretv.twitch.core.storage.FileTextStore
import com.puretv.twitch.core.history.WatchHistory
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.flow.first
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.viewmodel.dsl.viewModel
import org.koin.dsl.module
import java.io.File

/**
 * SECTION 11: phone/tablet-specific Koin bindings layered on top of
 * `coreModule`: Room database, encrypted token storage, DataStore-backed
 * settings, the ExoPlayer wrapper (singleton so PiP keeps the same
 * playback session across navigation), and screen ViewModels.
 */
@OptIn(UnstableApi::class)
val androidModule = module {
    // --- Networking engine -------------------------------------------------
    // coreModule's `single { buildKtorClient(get()) }` resolves an
    // HttpClientEngine from here (OkHttp, matching DesktopModule and core's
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
        // No .fallbackToDestructiveMigration(): that silently wipes all user
        // data (watch/search history) on any schema bump. Every schema change
        // gets a real Migration instead (1 to 2 added vod_progress).
        Room.databaseBuilder(get(), PureTvDatabase::class.java, PureTvDatabase.DB_NAME)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
            .build()
    }
    single { get<PureTvDatabase>().vodProgressDao() }
    single { get<PureTvDatabase>().cachedStreamDao() }
    single { get<PureTvDatabase>().cachedChannelDao() }
    single { get<PureTvDatabase>().cachedEmoteDao() }
    // Emote lists survive restarts so chat shows emotes on its first lines.
    single<EmoteCache> { PersistentEmoteCache(FileTextStore(File(androidContext().cacheDir, "emotes"))) }
    // Watch history is the viewer's own data, so it lives in files/, not the cache
    // folder the system may clear. Local only.
    single { WatchHistory(FileTextStore(File(androidContext().filesDir, "history")), System::currentTimeMillis) }
    single { com.puretv.twitch.core.chat.BlockedUsers(FileTextStore(File(androidContext().filesDir, "chat"))) }
    single { get<PureTvDatabase>().watchHistoryDao() }
    single { get<PureTvDatabase>().searchHistoryDao() }
    single { get<PureTvDatabase>().localFollowDao() }
    // PureTV follows: kept on this device for every future version (see LocalFollow).
    single<LocalFollowStore> { RoomLocalFollowStore(get()) }
    single { com.puretv.twitch.android.data.FollowsBackup(androidContext(), get(), get(), get()) }

    single { SecureTokenStore(get()) }
    single { AppSettingsStore(get(), get(), get<TokenHolder>()) }
    single { SessionManager(get()) }
    single { TokenRefresher(get(), get(), get()) }
    // Go-live alerts. The monitor is the app's one asker of "which follows are
    // live" (see LiveFollowsMonitor): Home, Following, the in-app timer and the
    // background worker all read through it, and whatever just went live becomes a
    // notification. A 401 renews the sign-in once and asks again, because the
    // worker can run long after Twitch dropped a token early.
    single { GoLiveNotifications(androidContext()) }
    single { DataStoreLiveNotifyStore(androidContext()) }
    single {
        val api = get<TwitchApiClient>()
        val settings = get<AppSettingsStore>()
        val refresher = get<TokenRefresher>()
        val notifications = get<GoLiveNotifications>()
        val streamRepo = get<com.puretv.twitch.core.repository.StreamRepository>()
        val localFollows = get<LocalFollowStore>()
        LiveFollowsMonitor(
            // Twitch follows that are live, plus PureTV follows that are live, for Home
            // "Live now" and Following. Alerts are separate (fetchWatched, per bell).
            fetchLive = { userId ->
                val renew: suspend () -> Unit = { refresher.refreshIfNeeded(force = true) }
                val twitch = retryOnceIfUnauthorized(renew = renew) { api.getFollowedStreams(userId) }
                withLiveLocalFollows(
                    alreadyLive = twitch,
                    local = localFollows.all(),
                    byIds = { ids -> retryOnceIfUnauthorized(renew = renew) { api.getStreams(userIds = ids, first = 100) } },
                    byLogins = { logins -> retryOnceIfUnauthorized(renew = renew) { api.getStreams(userLogins = logins, first = 100) } },
                )
            },
            // By login, so it covers channels the viewer does not follow.
            fetchWatched = { logins ->
                retryOnceIfUnauthorized(renew = { refresher.refreshIfNeeded(force = true) }) { streamRepo.streamsForChannels(logins) }
            },
            store = get<DataStoreLiveNotifyStore>(),
            settings = { settings.flow.first() },
            clock = System::currentTimeMillis,
            onGoLive = { streams -> notifications.announce(streams) },
        )
    }
    single { GoLiveMonitor(lazy { get<LiveFollowsMonitor>() }, lazy { get<AppSettingsStore>() }) }
    // Followed-list data: real Twitch follows (paginated) merged with PureTV follows,
    // live status (from the shared monitor) and avatars.
    single {
        val monitor = get<LiveFollowsMonitor>()
        FollowedChannelsService(get(), followedLive = { userId -> monitor.followedLive(userId) }, localFollows = get())
    }
    single<FollowedChannelsSource> { get<FollowedChannelsService>() }
    // Follow buttons (channel page, search rows). A PureTV follow is saved here at
    // once; a Twitch follow happens on twitch.tv, and this notices the change on
    // return. Either way the cached lists are dropped so Following and Home update.
    single {
        val api = get<TwitchApiClient>()
        val refresher = get<TokenRefresher>()
        val follows = get<FollowedChannelsService>()
        val monitor = get<LiveFollowsMonitor>()
        FollowStatus(
            checkOne = { userId, broadcasterId ->
                retryOnceIfUnauthorized(renew = { refresher.refreshIfNeeded(force = true) }) { api.isFollowing(userId, broadcasterId) }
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

    // --- Playback ---------------------------------------------------------
    // TwitchPlayer(context, adBlockEngine, backupStreamResolver, httpClient,
    // playableStreamCache). The backupStreamResolver powers the seamless ad-free
    // backup player-type swap in the interceptor.
    single { TwitchPlayer(get(), get(), get(), get(), get()) }
    // Background play (issue #27): the media session service's on/off switch and
    // the leave/return pause rules, shared by the stream screen and MainActivity.
    single { BackgroundPlayback(get(), get()) }
    single { com.puretv.twitch.android.player.PowerSaveMode(androidContext()) }
    single { AndroidUpdateManager(get()) }
    // Chat image sharing (i.nuuls.com).
    single { com.puretv.twitch.android.data.ImageUploader(androidContext(), get()) }

    // --- ViewModels --------------------------------------------------------
    // get() resolves each constructor argument by type, so argument order does
    // not matter as long as every type is bound above (the DAOs are).
    viewModel { HomeViewModel(get(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { HistoryViewModel(get(), get(), get()) }
    viewModel { FollowingViewModel(get(), get(), get(), get()) }
    viewModel { WelcomeViewModel(get(), get()) }
    viewModel { BrowseViewModel(get(), get()) }
    viewModel { SearchViewModel(get(), get()) }
    viewModel { (gameId: String) -> CategoryViewModel(gameId, get()) }
    viewModel { (channelLogin: String) -> StreamViewModel(channelLogin, get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { (channelLogin: String) -> ChannelViewModel(channelLogin, get(), get(), get()) }
    viewModel { (launch: VodLaunch) -> VodPlayerViewModel(launch, get(), get(), get(), get(), get(), get(), get(), get(), clips = get()) }
    viewModel { (userId: String, login: String) -> com.puretv.twitch.android.ui.ClipListViewModel(userId, login, get()) }
    viewModel { SettingsViewModel(get()) }
    viewModel { LoginViewModel(get(), get(), get()) }
}
