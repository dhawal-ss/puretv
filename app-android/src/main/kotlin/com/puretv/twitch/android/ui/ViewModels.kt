package com.puretv.twitch.android.ui

import android.net.Uri
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.puretv.twitch.android.data.AppSettingsStore
import com.puretv.twitch.android.data.ImageUploader
import com.puretv.twitch.android.data.SessionManager
import com.puretv.twitch.android.data.db.CachedStreamDao
import com.puretv.twitch.android.data.db.SearchHistoryDao
import com.puretv.twitch.android.data.db.SearchHistoryEntry
import com.puretv.twitch.android.data.db.VodProgressDao
import com.puretv.twitch.android.data.db.WatchHistoryDao
import com.puretv.twitch.android.data.db.WatchHistoryEntry
import com.puretv.twitch.android.data.db.toCachedStream
import com.puretv.twitch.android.data.db.toCore
import com.puretv.twitch.android.data.db.toStreamInfo
import com.puretv.twitch.android.player.BackgroundPlayback
import com.puretv.twitch.android.player.TwitchPlayer
import com.puretv.twitch.android.ui.components.EmoteStills
import com.puretv.twitch.core.runCatchingCancellable
import com.puretv.twitch.core.adblock.AdBlockEngine
import com.puretv.twitch.core.adblock.AdBlockStatus
import com.puretv.twitch.core.api.ChannelSearchResult
import com.puretv.twitch.core.api.DeviceAuth
import com.puretv.twitch.core.api.SignInOutcome
import com.puretv.twitch.core.api.SignInProblem
import com.puretv.twitch.core.api.TokenResponse
import com.puretv.twitch.core.api.retryLookup
import com.puretv.twitch.core.api.requestCodeWithScopeFallback
import com.puretv.twitch.core.api.runDeviceSignIn
import com.puretv.twitch.core.api.viewerMessage
import com.puretv.twitch.core.api.TwitchApiClient
import com.puretv.twitch.core.api.TwitchConfig
import com.puretv.twitch.core.audio.AudioLevelling
import com.puretv.twitch.core.chat.BadgeIndex
import com.puretv.twitch.core.chat.BadgeRepository
import com.puretv.twitch.core.chat.ChatChange
import com.puretv.twitch.core.chat.ChatCommandHandler
import com.puretv.twitch.core.chat.ChatCommandRoom
import com.puretv.twitch.core.chat.ChatRoomModes
import com.puretv.twitch.core.chat.ChatSendOutcome
import com.puretv.twitch.core.chat.ChatTimeline
import com.puretv.twitch.core.chat.ChatTimelineState
import com.puretv.twitch.core.chat.ChatUserCard
import com.puretv.twitch.core.chat.ChatUserCardLoader
import com.puretv.twitch.core.chat.TwitchChatClient
import com.puretv.twitch.core.chat.applying
import com.puretv.twitch.core.chat.batchedEvery
import com.puretv.twitch.core.chat.buildSelfEcho
import com.puretv.twitch.core.chat.canReplyTo
import com.puretv.twitch.core.chat.localNoticeRow
import com.puretv.twitch.core.chat.outgoingChatBody
import com.puretv.twitch.core.chat.updatedFor
import com.puretv.twitch.core.emotes.EmoteRepository
import com.puretv.twitch.core.emotes.PickableEmote
import com.puretv.twitch.core.emotes.ResolvedEmote
import com.puretv.twitch.core.emotes.SevenTvEmoteDelta
import com.puretv.twitch.core.emotes.SevenTvEventClient
import com.puretv.twitch.core.emotes.UserEmoteRepository
import com.puretv.twitch.core.emotes.applySevenTvDelta
import com.puretv.twitch.core.emotes.buildEmoteIndex
import com.puretv.twitch.core.emotes.buildPickableEmotes
import com.puretv.twitch.core.emotes.ownTwitchEmotes
import com.puretv.twitch.core.emotes.prioritizeThirdParty
import com.puretv.twitch.core.emotes.replaySevenTvDeltas
import com.puretv.twitch.core.follows.FollowRow
import com.puretv.twitch.core.follows.FollowStatus
import com.puretv.twitch.core.follows.FollowedChannelsSource
import com.puretv.twitch.core.history.WatchHistory
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.AppSettings
import com.puretv.twitch.core.model.Badge
import com.puretv.twitch.core.model.CategorySort
import com.puretv.twitch.core.model.ChannelEmote
import com.puretv.twitch.core.model.ChatEvent
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.ChatTextSize
import com.puretv.twitch.core.model.EmoteProvider
import com.puretv.twitch.core.model.GameInfo
import com.puretv.twitch.core.model.StreamInfo
import com.puretv.twitch.core.model.StreamQuality
import com.puretv.twitch.core.model.VideoInfo
import com.puretv.twitch.core.model.VideoType
import com.puretv.twitch.core.model.sortedCategories
import com.puretv.twitch.core.notify.GoLiveAlerts
import com.puretv.twitch.core.notify.LiveFollowsMonitor
import com.puretv.twitch.core.perf.StreamOpenTiming
import com.puretv.twitch.core.repository.ChannelRepository
import com.puretv.twitch.core.repository.StreamRepository
import com.puretv.twitch.core.repository.UserRepository
import com.puretv.twitch.core.repository.VodRepository
import com.puretv.twitch.core.session.SessionState
import com.puretv.twitch.core.stream.PlayableStreamCache
import com.puretv.twitch.core.stream.StreamFailures
import com.puretv.twitch.core.vod.ResumePolicy
import com.puretv.twitch.core.vod.WatchProgress
import io.ktor.client.HttpClient
import kotlin.jvm.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * SECTION 11: ViewModels backing the phone/tablet screens. Each pulls
 * shared business logic from `core` repositories/clients (Sections 3 to 5)
 * and exposes simple immutable UI state via [StateFlow].
 */

data class HomeUiState(
    val isLoggedIn: Boolean = false,
    val followedLive: List<StreamInfo> = emptyList(),
    val games: List<com.puretv.twitch.core.model.GameInfo> = emptyList(),
    val topStreams: List<StreamInfo> = emptyList(),
    val continueWatching: List<WatchHistoryEntry> = emptyList(),
    /** Past broadcasts worth resuming (ResumePolicy), most recently watched first. */
    val resumableVods: List<WatchProgress> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
)

class HomeViewModel(
    private val streamRepository: StreamRepository,
    private val channelRepository: ChannelRepository,
    private val sessionManager: SessionManager,
    private val watchHistoryDao: WatchHistoryDao,
    private val cachedStreamDao: CachedStreamDao,
    private val vodProgressDao: VodProgressDao,
    private val liveFollows: LiveFollowsMonitor,
    private val followStatus: FollowStatus,
) : ViewModel() {
    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    // Once the network returns a fresh top-streams list, stop letting the cached
    // snapshot overwrite it (the cache is only for the instant first paint).
    // @Volatile documents that every collector mutates this on the main
    // dispatcher; it keeps the contract correct if a collector ever moves off it.
    @Volatile private var freshTopStreamsArrived = false

    // Cancel-and-replace handle so a double-tapped refresh cannot run two
    // overlapping loads that flicker isLoading/error against each other.
    private var refreshJob: Job? = null

    init {
        // "Continue watching": most recently opened channels, newest first.
        viewModelScope.launch {
            watchHistoryDao.observeRecent().collect { history ->
                _state.update { it.copy(continueWatching = history) }
            }
        }
        viewModelScope.launch {
            vodProgressDao.observeRecent().collect { rows ->
                val resumable = rows.map { it.toCore() }.filter { ResumePolicy.resumePositionMs(it) != null }
                _state.update { it.copy(resumableVods = resumable) }
            }
        }
        // Cached-first: paint last session's streams instantly, before any network.
        // isLoading is cleared here because cached content is immediately visible.
        viewModelScope.launch {
            cachedStreamDao.observeAll().collect { cached ->
                if (!freshTopStreamsArrived && cached.isNotEmpty()) {
                    _state.update { it.copy(topStreams = cached.map { c -> c.toStreamInfo() }, isLoading = false) }
                }
            }
        }
        // Fresh top streams from the network + write-through to the cache.
        viewModelScope.launch {
            streamRepository.topStreams.collect { top ->
                if (top.isNotEmpty()) {
                    freshTopStreamsArrived = true
                    _state.update { it.copy(topStreams = top) }
                    runCatching {
                        val now = System.currentTimeMillis()
                        cachedStreamDao.upsertAll(top.map { it.toCachedStream(now) })
                        // Bound the cache: drop channels not seen in the last day so the
                        // instant-paint snapshot can't accumulate thousands of stale rows
                        // (and Home's observeAll re-read stays cheap).
                        cachedStreamDao.pruneStaleEntries(now - CACHE_TTL_MS)
                    }
                }
            }
        }
        // React to the session: load real content on login, and repopulate on the
        // logged-out to logged-in transition (the instant-populate fix). Helix
        // discovery needs a token, so logged-out relies on cached content only.
        viewModelScope.launch {
            sessionManager.state.collect { session ->
                when (session) {
                    is SessionState.LoggedOut ->
                        _state.update { it.copy(isLoggedIn = false, isLoading = it.topStreams.isEmpty(), error = null) }
                    is SessionState.LoggedIn -> loadLoggedInHome()
                }
            }
        }
        // A follow or unfollow (in PureTV, or on twitch.tv): the shared feed was
        // dropped, so this asks again and "Live now" gains or loses the channel.
        viewModelScope.launch {
            followStatus.changes.drop(1).collect { refreshFollowedLive() }
        }
    }

    /**
     * Followed "Live now", asked of Twitch directly (one /streams/followed call)
     * on every load and refresh. It used to be recomputed only when the follow
     * list changed, so live status went stale while every refresh still
     * re-downloaded the whole follow list. Asked through the shared
     * [LiveFollowsMonitor], so a refresh right after the go-live timer (or
     * Following) fetched reuses that answer, and a go-live it sees is announced.
     */
    private suspend fun refreshFollowedLive() {
        // Read from the session, not a field: a field declared below init was reset to
        // "" by its own initializer after the session collector had set it, so every
        // refresh after the first load quietly did nothing.
        val id = (sessionManager.state.value as? SessionState.LoggedIn)?.userId ?: return
        runCatching { liveFollows.followedLive(id) }
            .onSuccess { live -> _state.update { it.copy(followedLive = live.sortedByDescending { s -> s.viewerCount }) } }
    }

    // Home's three sections are independent, so they load side by side: each
    // shows as soon as its own answer lands instead of queueing behind the one
    // above it. (The follow list used to load here too, after all three; nothing
    // on phone reads it, so it was 2+ requests of pure delay on every launch.)
    private suspend fun loadLoggedInHome() {
        _state.update { it.copy(isLoggedIn = true, isLoading = it.topStreams.isEmpty(), error = null) }
        val (games, top) = coroutineScope {
            launch { refreshFollowedLive() }
            val games = async {
                runCatching { channelRepository.topGames() }
                    .onSuccess { g -> _state.update { it.copy(games = g) } }
            }
            val top = async { runCatching { streamRepository.refreshTopStreams() } }
            games.await() to top.await()
        }
        val failed = games.isFailure && top.isFailure && _state.value.topStreams.isEmpty()
        _state.update {
            it.copy(
                isLoading = false,
                error = if (failed) StreamFailures.classify(top.exceptionOrNull()).sentence(tr(Str.CouldntLoad)) else null,
            )
        }
    }

    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            val top = coroutineScope {
                launch { refreshFollowedLive() }
                launch { runCatching { channelRepository.topGames() }.onSuccess { g -> _state.update { it.copy(games = g) } } }
                runCatching { streamRepository.refreshTopStreams() }
            }
            _state.update {
                it.copy(
                    isLoading = false,
                    error = if (top.isFailure && it.topStreams.isEmpty()) {
                        StreamFailures.classify(top.exceptionOrNull()).sentence(tr(Str.CouldntRefresh))
                    } else {
                        null
                    },
                )
            }
        }
    }

    private companion object {
        // Streams older than this are dropped from the instant-paint cache.
        const val CACHE_TTL_MS = 24L * 60 * 60 * 1000
    }
}

data class BrowseUiState(
    /** Everything loaded, in [shownSort] order. */
    val games: List<GameInfo> = emptyList(),
    val isLoading: Boolean = true,
    /** Further pages are on their way (the grid shows placeholder tiles at its end). */
    val isLoadingMore: Boolean = false,
    val error: String? = null,
    /** The order picked (saved in Settings), for the sort control. */
    val sort: CategorySort = CategorySort.DEFAULT,
    /** The order [games] is in. Trails [sort] while every page loads for an order that needs them. */
    val shownSort: CategorySort = CategorySort.DEFAULT,
)

/**
 * The whole category directory, a page at a time (issue #41): the first page on
 * open, the next whenever the grid nears its end ([loadMore]), until Twitch
 * hands back no cursor. Pages arrive in Twitch's order (most viewers first),
 * which is kept as is; the grid shows [sortedCategories] of it. Fewest viewers
 * and A to Z need every page, so picking one loads the rest first.
 */
class BrowseViewModel(
    private val channelRepository: ChannelRepository,
    private val settingsStore: AppSettingsStore,
) : ViewModel() {
    private val _state = MutableStateFlow(BrowseUiState())
    val state: StateFlow<BrowseUiState> = _state.asStateFlow()

    // Everything loaded, in Twitch's order (that order is the viewer ranking).
    private var raw: List<GameInfo> = emptyList()

    // Where the next page starts; null once the directory is exhausted (or signed
    // out, where Twitch refuses anonymous cursors and one page is all there is).
    private var cursor: String? = null
    private var loadJob: Job? = null
    private var moreJob: Job? = null

    init {
        viewModelScope.launch {
            settingsStore.flow.map { it.browseSort }.distinctUntilChanged().collect { sort ->
                _state.update { it.copy(sort = sort) }
                // While the first page is still coming, load() applies the order itself.
                if (loadJob?.isActive != true) applySort()
            }
        }
        load()
    }

    fun retry() = load()

    /** Saved, so Browse opens in the same order next time; the collector above applies it. */
    fun setSort(sort: CategorySort) = viewModelScope.launch {
        // Shown at once, so a quick second press steps on from this pick rather
        // than from the one still being saved.
        _state.update { it.copy(sort = sort) }
        settingsStore.update { it.copy(browseSort = sort) }
    }

    private fun load() {
        loadJob?.cancel()
        // A page still arriving for the old cursor must not land on the fresh first page.
        moreJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(isLoading = true, isLoadingMore = false, error = null) }
            runCatching { channelRepository.topGamesPage() }
                .onSuccess { page ->
                    raw = page.games.distinctBy { g -> g.id }
                    cursor = page.cursor
                    _state.update { it.copy(isLoading = false) }
                    applySort()
                }
                .onFailure { e -> _state.update { it.copy(isLoading = false, error = StreamFailures.classify(e).sentence(tr(Str.CategoriesLoadFailed))) } }
        }
    }

    /** The grid shows [raw] in [order]. */
    private fun publish(order: CategorySort) {
        _state.update { it.copy(games = sortedCategories(raw, order), shownSort = order) }
    }

    /**
     * Shows the picked order. One that needs every page (Fewest viewers, A to Z)
     * first loads the rest, up to [MAX_FILL_PAGES], with the placeholder tiles up
     * and the current order still showing; a page that fails ends the filling and
     * the order applies to what arrived.
     */
    private fun applySort() {
        val sort = _state.value.sort
        // A fill still running for an earlier pick must not land its order after this one.
        moreJob?.cancel()
        if (!sort.needsEveryPage || cursor == null) {
            _state.update { it.copy(isLoadingMore = false) }
            publish(sort)
            return
        }
        publish(_state.value.shownSort)
        moreJob = viewModelScope.launch {
            _state.update { it.copy(isLoadingMore = true) }
            var pages = 0
            while (pages < MAX_FILL_PAGES) {
                val after = cursor ?: break
                val page = try {
                    channelRepository.topGamesPage(after = after)
                } catch (e: Exception) {
                    // Cancelled (another order, or a reload) ends here without showing anything.
                    ensureActive()
                    break
                }
                cursor = page.cursor
                raw = raw.appendingPage(page.games)
                pages++
            }
            _state.update { it.copy(isLoadingMore = false) }
            publish(sort)
        }
    }

    /** Appends the next page. A no-op while any load is running or when there is nothing more. */
    fun loadMore() {
        val after = cursor ?: return
        if (loadJob?.isActive == true || moreJob?.isActive == true) return
        moreJob = viewModelScope.launch {
            _state.update { it.copy(isLoadingMore = true) }
            runCatching { channelRepository.topGamesPage(after = after) }
                .onSuccess { page ->
                    cursor = page.cursor
                    raw = raw.appendingPage(page.games)
                    _state.update { it.copy(isLoadingMore = false) }
                    publish(_state.value.shownSort)
                }
                // The grid keeps what it has and the cursor stays, so the next scroll
                // tries again. Cancelled (a fill took over) leaves the indicator to it.
                .onFailure {
                    ensureActive()
                    _state.update { it.copy(isLoadingMore = false) }
                }
        }
    }

    private companion object {
        // About 4,000 categories: well past where anyone scrolls, and a bound on
        // how many requests one pick of Fewest viewers or A to Z can cost.
        const val MAX_FILL_PAGES = 40
    }
}

/**
 * [page] added after these games, minus any already shown: the top-games ranking
 * shifts between requests, so pages overlap, and a repeated id would crash the
 * grid (it is keyed by id).
 */
internal fun List<GameInfo>.appendingPage(page: List<GameInfo>): List<GameInfo> {
    val seen = mapTo(HashSet()) { it.id }
    val fresh = page.filter { seen.add(it.id) }
    return if (fresh.isEmpty()) this else this + fresh
}

data class CategoryUiState(
    val gameName: String = "",
    val streams: List<StreamInfo> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
)

/** Streams currently live in a single category (game), reached by tapping a game tile. */
class CategoryViewModel(
    private val gameId: String,
    private val streamRepository: StreamRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(CategoryUiState())
    val state: StateFlow<CategoryUiState> = _state.asStateFlow()

    init { load() }

    fun retry() = load()

    private fun load() = viewModelScope.launch {
        _state.update { it.copy(isLoading = true, error = null) }
        runCatching { streamRepository.streamsForGame(gameId) }
            .onSuccess { streams ->
                _state.update {
                    it.copy(streams = streams, gameName = streams.firstOrNull()?.gameName ?: it.gameName, isLoading = false)
                }
            }
            .onFailure { e -> _state.update { it.copy(isLoading = false, error = StreamFailures.classify(e).sentence(tr(Str.CategoryLoadFailed))) } }
    }
}

data class SearchUiState(
    val query: String = "",
    val results: List<ChannelSearchResult> = emptyList(),
    /** Categories matching the query, shown above the channels (issue #41). */
    val categories: List<GameInfo> = emptyList(),
    val recentSearches: List<String> = emptyList(),
    val isSearching: Boolean = false,
    val error: String? = null,
)

class SearchViewModel(
    private val channelRepository: ChannelRepository,
    private val searchHistoryDao: SearchHistoryDao,
) : ViewModel() {
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    // One in-flight search at a time. Cancelling the previous job both debounces
    // and prevents an earlier query's slower response from overwriting a newer
    // query's results (the out-of-order/stale-result race).
    private var searchJob: Job? = null

    init {
        viewModelScope.launch {
            searchHistoryDao.observeRecent().collect { rows ->
                // Dedupe for display; the table may hold repeats of the same term.
                _state.update { it.copy(recentSearches = rows.map { r -> r.query }.distinct().take(10)) }
            }
        }
    }

    fun onQueryChange(query: String) {
        _state.update { it.copy(query = query) }
        searchJob?.cancel()
        if (query.length < 2) {
            _state.update { it.copy(results = emptyList(), categories = emptyList(), isSearching = false, error = null) }
            return
        }
        searchJob = viewModelScope.launch {
            _state.update { it.copy(isSearching = true, error = null) }
            delay(300) // debounce: wait for typing to settle before hitting the network
            searchChannelsAndCategories(
                channels = { channelRepository.search(query) },
                categories = { channelRepository.searchCategories(query) },
            )
                .onSuccess { hits ->
                    _state.update { it.copy(results = hits.channels, categories = hits.categories, isSearching = false) }
                }
                .onFailure { e -> _state.update { it.copy(isSearching = false, error = StreamFailures.classify(e).sentence(tr(Str.SearchFailed))) } }
        }
    }

    /** Persist the current query as a recent search (on submit, or when a result is opened). */
    fun commitSearch() {
        val q = _state.value.query.trim()
        if (q.length < 2) return
        viewModelScope.launch {
            searchHistoryDao.insert(SearchHistoryEntry(query = q, searchedAtEpochMs = System.currentTimeMillis()))
        }
    }

    fun clearHistory() = viewModelScope.launch { searchHistoryDao.clear() }
}

/** What one query found: channels, plus the categories shown above them. */
internal data class SearchHits(val channels: List<ChannelSearchResult>, val categories: List<GameInfo>)

/**
 * Asks for channels and categories at the same time. Categories are a bonus: if
 * that call fails they come back empty and the channels still show. Only a
 * channel failure fails the search. Cancellation (a newer keystroke) is never
 * turned into a failure, so a superseded search cannot paint an error.
 */
internal suspend fun searchChannelsAndCategories(
    channels: suspend () -> List<ChannelSearchResult>,
    categories: suspend () -> List<GameInfo>,
): Result<SearchHits> = coroutineScope {
    // Caught inside the async: a failure escaping it would cancel this scope, and
    // the channel search with it. A real cancellation still surfaces at await().
    val categoryLookup = async { runCatching { categories() }.getOrDefault(emptyList()) }
    val found = try {
        channels()
    } catch (e: Exception) {
        // Rethrows when this search was cancelled; anything else is a real failure.
        ensureActive()
        categoryLookup.cancel()
        return@coroutineScope Result.failure(e)
    }
    Result.success(SearchHits(found, categoryLookup.await()))
}

data class StreamUiState(
    val channel: com.puretv.twitch.core.model.ChannelInfo? = null,
    val streamInfo: StreamInfo? = null,
    val playableUrl: String? = null,
    val adBlockStatus: AdBlockStatus = AdBlockStatus.UNKNOWN,
    /** While a break is held with nothing clean to play: when it should end (wall clock), for the pill's countdown. */
    val adBreakEndsAtMs: Long? = null,
    // The chat rows and room modes live in StreamViewModel.chat, not here: they
    // change about ten times a second, and everything reading this state (the
    // player chrome included) would recompose with them.
    val chatFraction: Float = 0.5f,
    val chatEnabled: Boolean = true,
    /** Third-party (7TV/BTTV/FFZ) name-to-url map the chat rows word-match against.
     *  Third-party ONLY on purpose: Twitch-native emotes arrive `emotes=`-tagged, so
     *  name-matching them would render a sub emote a non-subscriber merely typed. */
    val emotes: Map<String, String> = emptyMap(),
    /** Everything the picker and autocomplete offer, first-party Twitch included,
     *  in [buildPickableEmotes] order (channel sets before globals). */
    val pickableEmotes: List<PickableEmote> = emptyList(),
    /** Emote providers (7TV, BTTV, FFZ) that failed their last load, so the picker can say so. */
    val emoteProvidersDown: Set<com.puretv.twitch.core.model.EmoteProvider> = emptySet(),
    /** Chat badge art (global and channel); the rows draw text chips until it loads. */
    val badges: BadgeIndex = BadgeIndex.EMPTY,
    /** Settings > Chat > badges. */
    val showBadges: Boolean = true,
    /** The signed-in viewer's login, so @-completion never suggests yourself. */
    val selfLogin: String? = null,
    /** The viewer's own name colour (hex) as chat last reported it; blank until it has. */
    val selfColor: String? = null,
    val isLoading: Boolean = true,
    val playbackError: String? = null,
    val isLoggedIn: Boolean = false,
    /** Settings > Chat > Text size, as a scale for the chat list. */
    val chatTextScale: Float = 1f,
    /** What the player plays at: the saved preference on open, then the viewer's pick. */
    val quality: StreamQuality = StreamQuality.AUTO,
    /** Settings > Low latency, read with the playable URL so they reach the player together. */
    val lowLatency: Boolean = false,
    /** Settings > Even out loud and quiet audio, also switchable from the player controls. */
    val audioNormalizer: Boolean = false,
    /** The message the composer is replying to (a double-tap on it), if any. */
    val replyingTo: ChatMessage? = null,
    /** The chatter whose name was tapped, while their card is open. */
    val userCard: ChatUserCard? = null,
    /** 0..1 while a picked image uploads; null otherwise. */
    val imageUploadProgress: Float? = null,
    /** The one-time "uploads are public" notice was accepted. */
    val imageUploadNoticeSeen: Boolean = false,
)

/** How a chat image upload ended, delivered once to the chat panel. */
sealed interface ImageUploadResult {
    data class Uploaded(val link: String) : ImageUploadResult
    data class Failed(val message: String) : ImageUploadResult
}

@OptIn(UnstableApi::class)
class StreamViewModel(
    private val channelLogin: String,
    private val streamRepository: StreamRepository,
    private val channelRepository: ChannelRepository,
    private val chatClient: TwitchChatClient,
    private val emoteRepository: EmoteRepository,
    private val adBlockEngine: AdBlockEngine,
    private val settingsStore: AppSettingsStore,
    private val watchHistoryDao: WatchHistoryDao,
    private val twitchPlayer: TwitchPlayer,
    private val apiClient: TwitchApiClient,
    private val backgroundPlayback: BackgroundPlayback,
    private val playableStreamCache: PlayableStreamCache,
    private val badgeRepository: BadgeRepository,
    private val sevenTvEventClient: SevenTvEventClient,
    private val userCardLoader: ChatUserCardLoader,
    private val imageUploader: ImageUploader,
    private val chatCommands: ChatCommandHandler,
    private val userEmoteRepository: UserEmoteRepository,
    private val watchHistory: WatchHistory,
) : ViewModel() {
    private val _state = MutableStateFlow(StreamUiState())
    val state: StateFlow<StreamUiState> = _state.asStateFlow()

    // Chat rows and room modes (slow, emote-only, ...). Separate from [state] so a
    // chat batch only recomposes the chat panel that collects it.
    private val _chat = MutableStateFlow(ChatTimelineState())
    val chat: StateFlow<ChatTimelineState> = _chat.asStateFlow()

    // Buffered, so a result that lands while the panel is being recreated (rotation)
    // waits for it instead of being lost.
    private val _imageUploads = Channel<ImageUploadResult>(Channel.BUFFERED)
    val imageUploads: Flow<ImageUploadResult> = _imageUploads.receiveAsFlow()

    // The open user card's lookups; replaced when another name is tapped.
    private var userCardJob: Job? = null

    // Identity for the optimistic local echo of our own sent messages: Twitch never
    // echoes your own PRIVMSG back. Login comes from the stored session, the rest
    // from USERSTATE/GLOBALUSERSTATE. Every writer and reader here (emote load,
    // chat collect, send) runs on viewModelScope's main dispatcher, so plain vars.
    private var selfLogin: String? = null
    private var selfDisplayName: String? = null
    private var selfColor: String? = null
    private var selfBadges: List<Badge> = emptyList()
    private var echoCounter = 0
    private val chatTimeline = ChatTimeline(
        channelLogin, selfLogin = { selfLogin }, clock = System::currentTimeMillis,
        isBlocked = chatCommands.blocked::contains,
    )

    // Tokenizes only YOUR OWN echoed message: third-party plus first-party Twitch,
    // because your own message carries no `emotes=` tag, so a typed Kappa or sub
    // emote can only be resolved by name. Incoming rows keep using the
    // third-party-only [StreamUiState.emotes] map.
    private var selfEchoIndex: Map<String, ResolvedEmote> = emptyMap()

    // The emote source lists everything above is built from. Fields (not locals of
    // the load coroutine) so a live 7TV change can fold into the channel set and
    // rebuild without fetching again. Main dispatcher only, like the identity above.
    private var tpChannelEmotes: List<ChannelEmote> = emptyList()
    /** Live 7TV changes this stream, replayed over each third-party list that finishes loading. */
    private val liveEmoteDeltas = ArrayList<SevenTvEmoteDelta>()
    private var tpGlobalEmotes: List<ChannelEmote> = emptyList()
    // Counts emote rebuilds, so one finishing after a newer one is dropped.
    private var emoteGeneration = 0
    private var twitchChannelEmotes: List<ChannelEmote> = emptyList()
    private var twitchGlobalEmotes: List<ChannelEmote> = emptyList()
    /** The viewer's own Twitch emotes from any channel (subs, bits, this channel's follower ones). */
    private var userTwitchEmotes: List<ChannelEmote> = emptyList()
    /** Chat's `emote-sets` for the viewer: the fallback source for [userTwitchEmotes]. */
    private var selfEmoteSets: List<String> = emptyList()
    /** Set once the channel is known, so a load started by chat's emote sets includes its follower emotes. */
    private var userEmotesRequested = false
    private var noticeCounter = 0

    private val openTiming = StreamOpenTiming(channelLogin)

    // The quality this screen last set on the player; null until it has set one.
    @Volatile private var appliedQuality: StreamQuality? = null

    /**
     * This screen's claim on the shared player, handed to PlayerSurface. Callbacks
     * are installed when playback actually starts, not here, so a stream opened on
     * top of another does not take them before it plays and gets no say in them
     * after the screen below has taken the player back.
     */
    val playTicket = TwitchPlayer.PlayTicket(
        onFirstFrame = { openTiming.mark("first_frame") },
        onGaveUp = { onPlaybackGaveUp() },
        quality = { appliedQuality },
        onNetworkBack = { newSession -> onNetworkBack(newSession) },
    )
    private var freshSessionRetries = 0

    init {
        adBlockEngine.resetForNewStream()
        // Playback first: resolving the stream does not need the channel info
        // below, so the player starts while the metadata and emotes load.
        viewModelScope.launch { resolvePlayable() }
        // Watch history: where in the broadcast the viewer is, every so often while it
        // plays, so an ended broadcast can pick up in its VOD (see core WatchHistory).
        viewModelScope.launch {
            while (true) {
                delay(HISTORY_EVERY_MS)
                liveHistoryPoint()?.let { (info, behind) -> runCatchingCancellable { watchHistory.recordLive(info, behind) } }
            }
        }
        viewModelScope.launch {
            val channelLookup = async { runCatchingCancellable { channelRepository.getChannel(channelLogin) }.getOrNull() }
            val liveLookup = async {
                runCatchingCancellable { streamRepository.streamsForChannels(listOf(channelLogin)).firstOrNull() }.getOrNull()
            }
            // Twitch's own globals need no channel id, so ask for them right away.
            val twitchGlobalLookup = async { runCatchingCancellable { apiClient.getGlobalEmotes() }.getOrDefault(emptyList()) }
            val channel = channelLookup.await()
            _state.update { it.copy(channel = channel, streamInfo = liveLookup.await(), isLoading = false) }

            // Record this open for the Home "Continue watching" rail.
            channel?.let { ch ->
                launch {
                    runCatchingCancellable {
                        watchHistoryDao.upsert(
                            WatchHistoryEntry(
                                channelLogin = ch.login,
                                channelDisplayName = ch.displayName,
                                lastWatchedEpochMs = System.currentTimeMillis(),
                                totalWatchTimeMs = 0L,
                            ),
                        )
                    }
                }
            }

            val twitchChannelLookup = async {
                channel?.let { runCatchingCancellable { apiClient.getChannelTwitchEmotes(it.id) }.getOrDefault(emptyList()) }
                    ?: emptyList()
            }

            // Badge art only needs the channel id, so it loads on its own coroutine and
            // early lines show the text chips for as short a time as possible.
            // Best-effort: a failure (or no session) keeps the chips.
            channel?.let { ch ->
                launch {
                    val badges = runCatchingCancellable { badgeRepository.loadForChannel(ch.id) }.getOrDefault(BadgeIndex.EMPTY)
                    _state.update { it.copy(badges = badges) }
                }
            }

            // Third-party emotes: the copy cached from the last visit first, so the
            // first chat lines already render, then the fresh set.
            launch {
                emoteRepository.degradedProviders.collect { down ->
                    _state.update { it.copy(emoteProvidersDown = down) }
                }
            }
            emoteRepository.thirdPartyEmotes(channel?.id, channel?.login).collect { emotes ->
                tpChannelEmotes = replaySevenTvDeltas(emotes.channel, liveEmoteDeltas)
                tpGlobalEmotes = emotes.global
                rebuildEmotes()
                openTiming.mark("emotes_ready")
            }

            // Live 7TV emote changes for as long as this stream is open. Connected once the
            // fresh lists are in, as on desktop: connecting looks up the channel's 7TV set,
            // a payload of up to a few MB, and doing that alongside the emote lists
            // fetched the same thing twice at the moment chat needed it most.
            // With the set the emote load already found, so the socket does not look it up again.
            channel?.let { sevenTvEventClient.connect(it.id, knownSet = emoteRepository.sevenTvEmoteSet(it.id)) }

            // First-party Twitch emotes (Helix; best-effort, empty without a token)
            // then join the picker, autocomplete and self-echo only, never incoming rows.
            twitchGlobalEmotes = twitchGlobalLookup.await()
            twitchChannelEmotes = twitchChannelLookup.await()
            rebuildEmotes()
            userEmotesRequested = true
            loadUserEmotes()
        }
        viewModelScope.launch {
            sevenTvEventClient.updates.collect { delta ->
                liveEmoteDeltas += delta
                tpChannelEmotes = applySevenTvDelta(tpChannelEmotes, delta) ?: return@collect
                rebuildEmotes()
            }
        }
        viewModelScope.launch {
            adBlockEngine.status.collect { status -> _state.update { it.copy(adBlockStatus = status) } }
        }
        viewModelScope.launch {
            adBlockEngine.breakEndsAt.collect { ends -> _state.update { it.copy(adBreakEndsAtMs = ends) } }
        }
        // Followed, not read once: the player control and Settings write the same
        // flag, and the app-level collector applies it to the player.
        viewModelScope.launch {
            settingsStore.flow.map { it.audioNormalizer }.distinctUntilChanged().collect { on ->
                _state.update { it.copy(audioNormalizer = on) }
            }
        }
        viewModelScope.launch {
            settingsStore.flow.map { it.imageUploadNoticeSeen }.distinctUntilChanged().collect { seen ->
                _state.update { it.copy(imageUploadNoticeSeen = seen) }
            }
        }
        viewModelScope.launch {
            // Anonymous (read-only) IRC login when the user hasn't authenticated yet,
            // `TwitchChatClient` falls back to a `justinfanNNNN` identity for `null`.
            // Sending requires a real OAuth token (see Section 5.1).
            val settings = settingsStore.flow.first()
            val preferred = StreamQuality.fromSetting(settings.preferredQuality)
            // Through the ticket: playback applies it when it claims the player. Set here
            // only on a player that already exists, so opening the first stream does not
            // build ExoPlayer on the main thread in the middle of the screen's entry.
            appliedQuality = preferred
            if (twitchPlayer.isBuilt) twitchPlayer.setQuality(preferred)
            _state.update {
                it.copy(
                    chatFraction = settings.chatFraction,
                    chatEnabled = settings.chatEnabled,
                    chatTextScale = ChatTextSize.from(settings.chatFontSize).scale,
                    showBadges = settings.showBadges,
                    quality = preferred,
                )
            }
            val token = settings.accessToken.takeIf { it.isNotBlank() }
            // Anonymous IRC can read but not send; gate the composer on a real token.
            val username = settings.username.takeIf { it.isNotBlank() }
            selfLogin = username
            _state.update { it.copy(isLoggedIn = token != null, selfLogin = username) }
            chatCommands.blocked.ensureLoaded()
            viewModelScope.launch { runCatching { chatCommands.syncBlockedFromTwitch(System.currentTimeMillis()) } }
            chatClient.connect(channelLogin, token, username, loadHistory = settings.chatHistory)
            // A busy chat arrives in batches (about ten a second), each applied in
            // one state update instead of one per message. Core's ChatTimeline holds
            // the chat rules every app shares (moderation tombstones, sub and raid
            // rows, mentions, room modes); the batch is prepared out here because
            // the update lambda may run more than once. Preparing it (emote and
            // mention matching) runs on Default; the self-state it hands over is
            // applied back here on Main, where the fields it writes are read.
            chatClient.events.batchedEvery()
                .map { batch ->
                    val selves = ArrayList<ChatEvent.SelfState>(0)
                    val changes = chatTimeline.changesFor(batch, onSelfState = { selves += it })
                    changes to selves
                }
                .flowOn(Dispatchers.Default)
                .collect { (changes, selves) ->
                    selves.forEach(::applySelfState)
                    if (changes.isNotEmpty()) _chat.update { it.applying(changes) }
                }
        }
    }

    /** Our own name, colour and badges from chat, used to dress the self-echo. */
    private fun applySelfState(self: ChatEvent.SelfState) {
        self.displayName.ifBlank { null }?.let { selfDisplayName = it }
        selfColor = self.color
        if (_state.value.selfColor != self.color) _state.update { it.copy(selfColor = self.color) }
        selfBadges = self.badges
        // Older sign-ins cannot list their emotes; chat's emote sets can.
        if (self.emoteSets.isNotEmpty() && self.emoteSets != selfEmoteSets) {
            selfEmoteSets = self.emoteSets
            // Before the channel's emotes are in, that load picks the sets up.
            if (userEmotesRequested) viewModelScope.launch { loadUserEmotes() }
        }
    }

    /**
     * Resolve the ad-free playable master URL. On failure we set [playbackError]
     * instead of leaving [playableUrl] null forever (which the player surface
     * would render as an infinite spinner with no escape). The UI shows the
     * error with a Retry that calls [retry].
     */
    private suspend fun resolvePlayable() {
        _state.update { it.copy(playbackError = null) }
        runCatchingCancellable { playableStreamCache.get(channelLogin, _state.value.quality) }
            .onSuccess { playable ->
                openTiming.mark("playable_url")
                val lowLatency = settingsStore.flow.first().lowLatencyMode
                _state.update { it.copy(playableUrl = playable.masterUrl, playbackError = null, lowLatency = lowLatency) }
            }
            .onFailure { e -> _state.update { it.copy(playbackError = StreamFailures.classify(e).message()) } }
    }

    fun retry() = viewModelScope.launch {
        // A retry follows a failure, so never reuse the cached session.
        freshSessionRetries = 0
        playableStreamCache.invalidate(channelLogin)
        resolvePlayable()
    }

    /**
     * The player spent its backed-off retries. Its signed stream URL may simply
     * have expired (a long pause, a network change), so ask Twitch for a fresh
     * session once; if that stream also fails, say so instead of staying black.
     */
    private fun onPlaybackGaveUp() {
        viewModelScope.launch {
            if (freshSessionRetries < MAX_FRESH_SESSION_RETRIES) {
                freshSessionRetries++
                playableStreamCache.invalidate(channelLogin)
                resolvePlayable()
            } else {
                _state.update { it.copy(playbackError = STOPPED_PLAYING) }
            }
        }
    }

    /**
     * The network came back. A stream that failed during the drop starts again with a
     * fresh session, and chat redials now instead of waiting out its backoff.
     */
    private fun onNetworkBack(newSession: Boolean) {
        if (newSession) retry()
        chatClient.redialNow()
    }

    /** Starts a reply to [message] (a double-tap, or Reply on the user card). */
    fun startReply(message: ChatMessage) {
        if (message.canReplyTo()) _state.update { it.copy(replyingTo = message) }
    }

    fun cancelReply() {
        _state.update { it.copy(replyingTo = null) }
    }

    /**
     * Opens the card for [message]'s author: name and colour at once, then the
     * profile (avatar, account age) and when they followed this channel.
     */
    fun openUserCard(message: ChatMessage) {
        ChatUserCard.of(message)?.let(::openUserCard)
    }

    private fun openUserCard(card: ChatUserCard) {
        userCardJob?.cancel()
        _state.update { it.copy(userCard = card) }
        // Only this card: a lookup finishing after another name was tapped is dropped.
        userCardJob = viewModelScope.launch {
            userCardLoader.fill(card, channelLogin) { change ->
                _state.update { s -> s.copy(userCard = s.userCard.updatedFor(card.login, change)) }
            }
        }
    }

    fun dismissUserCard() {
        userCardJob?.cancel()
        _state.update { it.copy(userCard = null) }
    }

    /** The viewer accepted the one-time notice that uploaded images are public. */
    fun acceptImageUploadNotice() {
        _state.update { it.copy(imageUploadNoticeSeen = true) }
        viewModelScope.launch { settingsStore.update { it.copy(imageUploadNoticeSeen = true) } }
    }

    /** Uploads a picked image; the link (or why not) arrives on [imageUploads]. One at a time. */
    fun uploadImage(uri: Uri) {
        if (_state.value.imageUploadProgress != null) return
        _state.update { it.copy(imageUploadProgress = 0f) }
        viewModelScope.launch {
            var shown = 0f
            val result = imageUploader.upload(uri) { progress ->
                // Ktor reports every chunk; a few dozen screen updates are plenty.
                if (progress - shown >= 0.02f || progress >= 1f) {
                    shown = progress
                    _state.update { s -> if (s.imageUploadProgress != null) s.copy(imageUploadProgress = progress) else s }
                }
            }
            _state.update { it.copy(imageUploadProgress = null) }
            _imageUploads.send(
                result.fold(
                    onSuccess = { ImageUploadResult.Uploaded(it) },
                    onFailure = { ImageUploadResult.Failed(it.message ?: tr(Str.ImageUploadFailed)) },
                ),
            )
        }
    }

    /**
     * What the composer sends. Slash commands (`/block`, `/ban`, `/w`, ...) are Helix
     * calls since Twitch retired IRC commands; core runs them and the result shows as
     * a line only the viewer sees. Anything else is chat, sent and echoed below.
     */
    fun sendChatMessage(text: String) = viewModelScope.launch {
        val room = ChatCommandRoom(
            channelLogin = channelLogin,
            broadcasterId = _state.value.channel?.id,
            selfUserId = settingsStore.flow.first().userId.ifBlank { null },
        )
        when (val outcome = chatCommands.handle(text, room)) {
            is ChatSendOutcome.SendMessage -> sendAndEcho(outcome.wireText, outcome.echoText)
            is ChatSendOutcome.Notice -> {
                outcome.hideLogin?.let { login -> _chat.update { it.applying(listOf(ChatChange.RemoveUser(login))) } }
                showNotice(outcome.text)
            }
            // `/user name`: their card, dressed from their latest line here if they have one.
            is ChatSendOutcome.ShowUser -> openUserCard(ChatUserCard.forLogin(outcome.login, _chat.value.messages))
            ChatSendOutcome.Done -> {}
        }
    }

    private fun showNotice(text: String) {
        val row = localNoticeRow("cmd-" + (noticeCounter++).toString(), channelLogin, text, System.currentTimeMillis())
        _chat.update { it.applying(listOf(ChatChange.Add(row))) }
    }

    /**
     * The viewer's own Twitch emotes, for the picker, autocomplete and their own
     * echoed lines. Best-effort and cached in core per channel; reruns when chat
     * sends the emote sets (the fallback for sign-ins without `user:read:emotes`).
     */
    private suspend fun loadUserEmotes() {
        val userId = settingsStore.flow.first().userId.ifBlank { null } ?: return
        val emotes = userEmoteRepository.load(userId, _state.value.channel?.id, selfEmoteSets)
        if (emotes == userTwitchEmotes) return
        userTwitchEmotes = emotes
        rebuildEmotes()
    }

    /** Sends [wireText] and echoes [echoText] (the same, except for `/me`, which echoes just its words). */
    private suspend fun sendAndEcho(wireText: String, echoText: String) {
        // Twitch threads it under the parent from the tag; our echo shows the same line above it.
        // Commands never get here, so a reply only ever goes with a chat line.
        val replyParent = _state.value.replyingTo
        chatClient.sendMessage(channelLogin, wireText, replyParent?.id)
        // Optimistic local echo: Twitch never sends our own message back, so render
        // it ourselves or the sender never sees what they typed. outgoingChatBody
        // mirrors the wire clamp, so the echo never shows more than was sent. The
        // "self-" ids never collide with Twitch's UUID message ids (LazyColumn keys).
        val echo = buildSelfEcho(
            id = "self-" + (echoCounter++).toString(),
            login = selfLogin ?: "you",
            displayName = selfDisplayName,
            color = selfColor,
            badges = selfBadges,
            channel = channelLogin,
            text = outgoingChatBody(echoText),
            timestamp = System.currentTimeMillis(),
            replyParent = replyParent,
            emoteIndex = selfEchoIndex,
        )
        _chat.update { it.applying(listOf(ChatChange.Add(echo))) }
        _state.update { it.copy(replyingTo = null) }
    }

    /**
     * Rebuilds the row emote map, the picker and the self-echo index from the
     * source lists. Runs when emotes load and on every live 7TV change. Android has
     * no per-provider toggles in its settings UI, so every provider is on;
     * prioritizeThirdParty still applies the 7TV > BTTV > FFZ collision order the
     * desktop uses, and the row map follows the same order (channel before global).
     */
    /** The picker's refresh button: asks every emote provider again, right now. */
    fun refreshEmotes() {
        viewModelScope.launch {
            val channel = _state.value.channel
            tpGlobalEmotes = emoteRepository.loadGlobalEmotes()
            if (channel != null) {
                tpChannelEmotes = replaySevenTvDeltas(emoteRepository.refreshChannelEmotes(channel.id, channel.login), liveEmoteDeltas)
            }
            rebuildEmotes()
        }
    }

    private suspend fun rebuildEmotes() {
        // A big channel's sets run to thousands of emotes, and a live 7TV change
        // rebuilds all of it, so the work runs on Default. The inputs are read here
        // on Main; a rebuild overtaken by a newer one is dropped, never published late.
        val generation = ++emoteGeneration
        val tpChannelIn = tpChannelEmotes
        val tpGlobalIn = tpGlobalEmotes
        val twitchChannel = twitchChannelEmotes
        val twitchGlobal = twitchGlobalEmotes
        val twitchUser = userTwitchEmotes
        val shown = _state.value
        val built = withContext(Dispatchers.Default) {
            val tpChannel = prioritizeThirdParty(tpChannelIn, ALL_THIRD_PARTY)
            val tpGlobal = prioritizeThirdParty(tpGlobalIn, ALL_THIRD_PARTY)
            val echoIndex = buildEmoteIndex(tpChannel, tpGlobal, ownTwitchEmotes(twitchChannel, twitchUser), twitchGlobal)
            // Unchanged maps keep their instance, so chat rows keyed on them are not rebuilt.
            val rowIndex = buildEmoteIndex(tpChannel, tpGlobal)
            // Rows match by name to a URL, so the stills for animation off are kept by URL.
            rowIndex.values.forEach { EmoteStills.record(it.url, it.staticUrl) }
            val rowEmotes = rowIndex.mapValues { it.value.url }
                .let { if (it == shown.emotes) shown.emotes else it }
            val picks = buildPickableEmotes(twitchChannel, tpChannel, twitchGlobal, tpGlobal, twitchUser = twitchUser)
                .let { if (it == shown.pickableEmotes) shown.pickableEmotes else it }
            Triple(echoIndex, rowEmotes, picks)
        }
        if (generation != emoteGeneration) return
        selfEchoIndex = built.first
        _state.update { it.copy(emotes = built.second, pickableEmotes = built.third) }
    }

    /** A quality picked in the player: applied now and kept for next time (see [StreamQuality.preferenceFor]). */
    fun setQuality(quality: StreamQuality) {
        twitchPlayer.setQuality(quality)
        appliedQuality = quality
        _state.update { it.copy(quality = quality) }
        StreamQuality.preferenceFor(quality)?.let { preference ->
            viewModelScope.launch { settingsStore.update { it.copy(preferredQuality = preference) } }
        }
    }

    fun setChatFraction(fraction: Float) = viewModelScope.launch {
        settingsStore.update { it.copy(chatFraction = fraction) }
    }

    fun setChatEnabled(enabled: Boolean) = viewModelScope.launch {
        settingsStore.update { it.copy(chatEnabled = enabled) }
    }

    /** The player's audio levelling button (discussion #36): flips the saved setting, applied live. */
    fun toggleAudioNormalizer() = viewModelScope.launch {
        settingsStore.update { it.copy(audioNormalizer = !it.audioNormalizer) }
    }

    /**
     * The stream and how far behind live it plays, read from the player now (main
     * thread). Null unless this screen'"'"'s stream is actually playing: a paused or
     * hidden stream has no meaningful "where in the broadcast".
     */
    private fun liveHistoryPoint(): Pair<StreamInfo, Long>? {
        val info = _state.value.streamInfo ?: return null
        if (!twitchPlayer.ownsStream(playTicket) || !twitchPlayer.exoPlayer.isPlaying) return null
        return info to twitchPlayer.behindLiveMs()
    }

    override fun onCleared() {
        super.onCleared()
        // The last position, read before the player is stopped below. viewModelScope is
        // already cancelled, so the write goes through a scope that outlives this one.
        liveHistoryPoint()?.let { (info, behind) ->
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { runCatching { watchHistory.recordLive(info, behind) } }
        }
        chatClient.disconnect()
        sevenTvEventClient.disconnect()
        // Teardown lives here, not in PlayerSurface.onDispose: onCleared fires only
        // on a real back-stack pop (leaving the stream), not on rotation or PiP,
        // so playback is not torn down and re-buffered on a config change.
        // Only while this screen still owns the player: when a stream opened on top of
        // another is popped, the one below has usually taken the player back by now,
        // and clearing it here would leave that one black.
        if (twitchPlayer.stopIfOwner(playTicket)) {
            // In-app Back means done watching, not "keep playing in the background":
            // the media notification goes with the stream.
            backgroundPlayback.onStreamClosed()
        }
    }

    private companion object {
        val ALL_THIRD_PARTY = setOf(EmoteProvider.SEVENTV, EmoteProvider.BTTV, EmoteProvider.FFZ)
        const val MAX_FRESH_SESSION_RETRIES = 1
        const val HISTORY_EVERY_MS = 30_000L
        val STOPPED_PLAYING: String get() = tr(Str.StreamStoppedPlaying)
    }
}

data class ChannelUiState(
    val channel: com.puretv.twitch.core.model.ChannelInfo? = null,
    val liveStream: StreamInfo? = null,
    val isLive: Boolean = false,
    val isLoading: Boolean = true,
    val error: String? = null,
    /** Past videos, newest first, of the [videoFilter] kind (null means all). */
    val videos: List<VideoInfo> = emptyList(),
    val videoFilter: VideoType? = null,
    /** Helix cursor for the next page; null when there is nothing more. */
    val videoCursor: String? = null,
    val videosLoading: Boolean = false,
    val videosError: String? = null,
)

class ChannelViewModel(
    private val channelLogin: String,
    private val channelRepository: ChannelRepository,
    private val streamRepository: StreamRepository,
    private val vodRepository: VodRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ChannelUiState())
    val state: StateFlow<ChannelUiState> = _state.asStateFlow()

    // Cancel-and-replace: a filter change must not have an older page land after it.
    private var videosJob: Job? = null

    init { load() }

    fun retry() = load()

    /** Shows only one kind of video (null for all of them), from the first page. */
    fun setVideoFilter(type: VideoType?) {
        if (_state.value.videoFilter == type) return
        _state.update { it.copy(videoFilter = type) }
        loadVideos(reset = true)
    }

    fun loadMoreVideos() {
        val s = _state.value
        if (s.videosLoading || s.videoCursor == null) return
        loadVideos(reset = false)
    }

    fun retryVideos() = loadVideos(reset = _state.value.videos.isEmpty())

    /** Same paging rules as the Windows VodListViewModel. */
    private fun loadVideos(reset: Boolean) {
        val userId = _state.value.channel?.id ?: return
        // The cursor is captured now (load more wants the page that was showing);
        // the filter is read inside, so a filter change that lands first wins.
        val cursor = if (reset) null else _state.value.videoCursor
        if (reset) videosJob?.cancel()
        _state.update { it.copy(videosLoading = true, videosError = null) }
        videosJob = viewModelScope.launch {
            runCatching { vodRepository.videosFor(userId = userId, type = _state.value.videoFilter, after = cursor) }
                .onSuccess { page ->
                    _state.update {
                        it.copy(
                            videos = if (reset) page.videos else it.videos + page.videos,
                            videoCursor = page.cursor,
                            videosLoading = false,
                            videosError = null,
                        )
                    }
                }
                .onFailure { e ->
                    // A filter change cancels the page in flight; that is not a failure,
                    // and the new request owns the loading state.
                    if (e is CancellationException) return@onFailure
                    _state.update {
                        it.copy(videosLoading = false, videosError = StreamFailures.classify(e).sentence(tr(Str.VideosLoadFailedShort)))
                    }
                }
        }
    }

    private fun load() = viewModelScope.launch {
        _state.update { it.copy(isLoading = true, error = null) }
        runCatching {
            // Keep the real StreamInfo (not just a boolean) so the page can show
            // the live viewer count, title, and game instead of a bogus "0 viewers".
            val channel = channelRepository.getChannel(channelLogin)
            val live = streamRepository.streamsForChannels(listOf(channelLogin)).firstOrNull()
            channel to live
        }.onSuccess { (channel, live) ->
            _state.update {
                it.copy(
                    channel = channel,
                    liveStream = live,
                    isLive = live != null,
                    isLoading = false,
                    error = if (channel == null) tr(Str.ChannelNotFound) else null,
                )
            }
            if (channel != null) loadVideos(reset = true)
        }.onFailure { e ->
            _state.update { it.copy(isLoading = false, error = StreamFailures.classify(e).sentence(tr(Str.ChannelLoadFailed))) }
        }
    }
}

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val isLoggedIn: Boolean = false,
    val loginUsername: String? = null,
)

class SettingsViewModel(private val settingsStore: AppSettingsStore) : ViewModel() {
    val state: StateFlow<SettingsUiState> = settingsStore.flow.let { flow ->
        val initial = SettingsUiState()
        val mutable = MutableStateFlow(initial)
        viewModelScope.launch {
            flow.collect { prefs ->
                mutable.update {
                    it.copy(
                        settings = prefs,
                        isLoggedIn = prefs.accessToken.isNotBlank(),
                        loginUsername = prefs.username.takeIf { name -> name.isNotBlank() },
                    )
                }
            }
        }
        mutable.asStateFlow()
    }

    fun setChatTextSize(size: ChatTextSize) = viewModelScope.launch {
        settingsStore.update { it.copy(chatFontSize = size.sp) }
    }

    fun setShowBadges(enabled: Boolean) = viewModelScope.launch {
        settingsStore.update { it.copy(showBadges = enabled) }
    }

    fun setChatHistory(enabled: Boolean) = viewModelScope.launch {
        settingsStore.update { it.copy(chatHistory = enabled) }
    }

    fun setPreferredQuality(quality: com.puretv.twitch.core.model.StreamQuality) = viewModelScope.launch {
        settingsStore.update { it.copy(preferredQuality = quality.name.lowercase()) }
    }

    fun setAdBlockEnabled(enabled: Boolean) = viewModelScope.launch {
        settingsStore.update { it.copy(adBlockEnabled = enabled) }
    }

    fun setAnimateEmotes(enabled: Boolean) = viewModelScope.launch {
        settingsStore.update { it.copy(animateEmotes = enabled) }
    }

    fun setBackgroundPlay(enabled: Boolean) = viewModelScope.launch {
        settingsStore.update { it.copy(backgroundPlay = enabled) }
    }

    fun setPipOnLeave(enabled: Boolean) = viewModelScope.launch {
        settingsStore.update { it.copy(pipOnLeave = enabled) }
    }

    fun setMiniPlayerOnLeave(enabled: Boolean) = viewModelScope.launch {
        settingsStore.update { it.copy(miniPlayerOnLeave = enabled) }
    }

    fun setLowLatency(enabled: Boolean) = viewModelScope.launch {
        settingsStore.update { it.copy(lowLatencyMode = enabled) }
    }

    fun setAudioOnlyInBackground(enabled: Boolean) = viewModelScope.launch {
        settingsStore.update { it.copy(audioOnlyInBackground = enabled) }
    }

    // PureTvApp hands the saved value to the player, which applies it live.
    fun setAudioNormalizer(enabled: Boolean) = viewModelScope.launch {
        settingsStore.update { it.copy(audioNormalizer = enabled) }
    }

    // Applied live the same way as the switch above.
    fun setAudioBoost(percent: Int) = viewModelScope.launch {
        settingsStore.update { it.copy(audioBoostPercent = com.puretv.twitch.core.audio.AudioBoost.clamp(percent)) }
    }

    fun setAudioLevelling(level: AudioLevelling) = viewModelScope.launch {
        settingsStore.update { it.copy(audioLevelling = level) }
    }

    fun setAdBlockStrategy(strategy: com.puretv.twitch.core.adblock.AdBlockStrategy) = viewModelScope.launch {
        settingsStore.update { it.copy(adBlockStrategy = strategy.name.lowercase()) }
    }

    fun setProxyUrl(url: String) = viewModelScope.launch {
        settingsStore.update { it.copy(customProxyUrl = url) }
    }

    fun setLiveNotifications(enabled: Boolean) = viewModelScope.launch {
        settingsStore.update { it.copy(liveNotifications = enabled) }
    }

    fun setNotifyOnlyDrops(on: Boolean) = viewModelScope.launch {
        settingsStore.update { it.copy(notifyOnlyDrops = on) }
    }

    fun dismissPerChannelNote() = viewModelScope.launch {
        settingsStore.update { it.copy(perChannelNoteDismissed = true) }
    }

    fun removeAlertChannel(login: String) = viewModelScope.launch {
        settingsStore.update { it.copy(notifyChannels = GoLiveAlerts.toggled(it.notifyChannels, login)) }
    }

    fun turnOffAllAlertChannels() = viewModelScope.launch {
        settingsStore.update { it.copy(notifyChannels = emptySet()) }
    }

    fun logOut() = settingsStore.clearSession()
}

data class LoginUiState(
    val isAuthenticating: Boolean = false,
    val userCode: String? = null,
    val verificationUri: String? = null,
    /** Why the last sign-in failed, for "Copy sign-in details"; null when it has not. */
    val failure: com.puretv.twitch.core.api.SignInOutcome.Failed? = null,
    val error: String? = null,
    val isLoggedIn: Boolean = false,
)

/**
 * SECTION 03.2 drives the Twitch Device Code Grant flow, the same flow the
 * desktop app uses. Twitch does not accept custom-scheme redirect URIs, so the
 * authorization-code + `puretv-twitch://auth` approach cannot work on mobile;
 * device flow needs no redirect at all. The screen shows [userCode] and points
 * the user at [verificationUri] (twitch.tv/activate); this VM polls until Twitch
 * reports the code authorized, then persists the session.
 */
class LoginViewModel(
    private val httpClient: HttpClient,
    private val settingsStore: AppSettingsStore,
    private val userRepository: UserRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    private var loginJob: Job? = null

    fun beginLogin() {
        if (loginJob?.isActive == true) return
        loginJob = viewModelScope.launch {
            _state.value = LoginUiState(isAuthenticating = true)
            var signInScopes = TwitchConfig.SCOPES
            val outcome = runDeviceSignIn(
                onCode = { device -> _state.update { it.copy(userCode = device.userCode, verificationUri = device.verificationUri) } },
                // The full scope list, or only the base ones when Twitch refuses one of them; the polls name the same list.
                requestCode = { requestCodeWithScopeFallback(request = { s -> DeviceAuth.requestDeviceCode(httpClient, scopes = s) }, onScopes = { signInScopes = it }) },
                poll = { code -> DeviceAuth.pollOnce(httpClient, code, scopes = signInScopes) },
            )
            when (outcome) {
                is SignInOutcome.Failed -> fail(outcome, outcome.viewerMessage())
                is SignInOutcome.Signed -> finishSignIn(outcome.token)
            }
        }
    }

    private fun fail(outcome: SignInOutcome.Failed, message: String) {
        // Clear the now-dead code so the screen returns to the start state and the
        // "Continue with Twitch" retry button reappears.
        _state.update {
            it.copy(isAuthenticating = false, userCode = null, verificationUri = null, error = message, failure = outcome)
        }
    }

    private suspend fun finishSignIn(token: TokenResponse) {
        // Persist the token first so the API client is authenticated, then look up the
        // account identity (Helix /users with no params returns the current user) so
        // chat sends under the right name and Settings shows the username. Without a
        // name the session would chat anonymously, so a blip is retried, and a lookup
        // that still fails leaves the viewer signed out with the reason, not half signed in.
        settingsStore.setSession(
            accessToken = token.accessToken,
            refreshToken = token.refreshToken,
            expiresAtEpochSeconds = System.currentTimeMillis() / 1_000 + token.expiresInSeconds,
        )
        val me = retryLookup { runCatching { userRepository.getCurrentUser() }.getOrNull() }
        if (me == null) {
            settingsStore.clearSession()
            fail(SignInOutcome.Failed(SignInProblem.SERVER, twitchMessage = "account lookup failed"), tr(Str.SignInNoAccount))
            return
        }
        settingsStore.setSession(
            accessToken = token.accessToken,
            refreshToken = token.refreshToken,
            username = me.login,
            userId = me.id,
        )
        _state.update { it.copy(isAuthenticating = false, isLoggedIn = true) }
    }

    override fun onCleared() {
        loginJob?.cancel()
        super.onCleared()
    }
}

data class FollowingUiState(
    val isLoggedIn: Boolean = false,
    val isLoading: Boolean = false,
    val live: List<FollowRow> = emptyList(),
    val offline: List<FollowRow> = emptyList(),
    val errored: Boolean = false,
    /** Why the last load failed, in words (see StreamFailures); null when it worked. */
    val errorReason: String? = null,
)

/**
 * Backs the Following tab. Drives [FollowedChannelsSource] directly, the same
 * live-plus-offline merge desktop's [com.puretv.twitch.desktop.ui.FollowedRailViewModel]
 * uses, rather than the old followedLogins + streamsForChannels path that could
 * only ever show who is live. Android has no local-pin store like desktop's
 * FollowStore, so [FollowedChannelsSource.load] always gets an empty pin list;
 * only real Twitch follows show up here.
 */
class FollowingViewModel(
    private val source: FollowedChannelsSource,
    private val sessionManager: SessionManager,
    private val settingsStore: AppSettingsStore,
    private val followStatus: FollowStatus,
) : ViewModel() {
    private val _state = MutableStateFlow(FollowingUiState(isLoggedIn = sessionManager.state.value is SessionState.LoggedIn))
    val state: StateFlow<FollowingUiState> = _state.asStateFlow()

    /** Lowercased logins with their go-live bell on (long-press a row to change). */
    val alertLogins: StateFlow<Set<String>> = settingsStore.flow
        .map { it.notifyChannels }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** Turns [login]'s go-live alerts on, or off if they were on. */
    fun toggleAlerts(login: String) = viewModelScope.launch {
        settingsStore.update { GoLiveAlerts.bellTapped(it, login) }
    }

    // A single in-flight load. Cancel-and-replace on refresh() so a double-tapped
    // pull-to-refresh and a sign-in landing mid-load can't both write the final
    // state, the slower one winning with stale data. Mirrors desktop's loadJob.
    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            sessionManager.state.collect { session ->
                when (session) {
                    is SessionState.LoggedOut -> {
                        // Drop cached profiles so a different account signing in
                        // later in this process never reuses them.
                        loadJob?.cancel()
                        source.clear()
                        _state.update { FollowingUiState(isLoggedIn = false) }
                    }
                    is SessionState.LoggedIn -> {
                        _state.update { it.copy(isLoggedIn = true) }
                        load(session.userId)
                    }
                }
            }
        }
        // A follow or unfollow made on twitch.tv (noticed by a follow button on
        // return): the cached list was dropped, so reload it.
        viewModelScope.launch {
            followStatus.changes.drop(1).collect { refresh() }
        }
    }

    fun refreshIfIdle() {
        if (loadJob?.isActive != true) refresh()
    }

    /** Fire-and-forget reload (pull-to-refresh). No-op while signed out. */
    fun refresh() {
        val userId = (sessionManager.state.value as? SessionState.LoggedIn)?.userId ?: return
        load(userId)
    }

    private fun load(userId: String) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(isLoading = it.live.isEmpty() && it.offline.isEmpty(), errored = false) }
            runCatching {
                // Fast partial: live channels are in (avatars may still be
                // loading). Drop the loading state now so the list appears
                // without waiting on avatars.
                source.load(userId, emptyList()) { partial ->
                    _state.update { it.copy(isLoading = false, errored = false, live = partial.live, offline = partial.offline) }
                }
            }
                .onSuccess { full -> _state.update { it.copy(isLoading = false, errored = false, live = full.live, offline = full.offline) } }
                .onFailure { e -> _state.update { it.copy(isLoading = false, errored = true, errorReason = StreamFailures.classify(e).reason()) } }
        }
    }
}

/**
 * Backs the Welcome screen's decorative blurred backdrop: the thumbnails of last
 * session's cached streams (empty on a true first launch, where Welcome falls
 * back to a branded gradient). Connect itself is handled by LoginViewModel.
 */
class WelcomeViewModel(cachedStreamDao: CachedStreamDao, settingsStore: AppSettingsStore) : ViewModel() {
    val thumbnails: StateFlow<List<String>> = cachedStreamDao.observeAll()
        .map { rows -> rows.mapNotNull { it.thumbnailUrl.ifBlank { null } }.take(9) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** True when Twitch, not the viewer, ended the session (see TokenRefresher). */
    val signedOutByTwitch: StateFlow<Boolean> = settingsStore.signedOutByTwitch
}
