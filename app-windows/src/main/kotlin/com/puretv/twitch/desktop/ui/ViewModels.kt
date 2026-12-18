package com.puretv.twitch.desktop.ui

import com.puretv.twitch.core.adblock.AdBlockEngine
import com.puretv.twitch.core.adblock.AdBlockStatus
import com.puretv.twitch.core.adblock.AdBlockStrategy
import com.puretv.twitch.core.api.ChannelSearchResult
import com.puretv.twitch.core.api.DeviceAuth
import com.puretv.twitch.core.api.DeviceCodeResponse
import com.puretv.twitch.core.api.SignInOutcome
import com.puretv.twitch.core.api.SignInProblem
import com.puretv.twitch.core.api.retryLookup
import com.puretv.twitch.core.api.requestCodeWithScopeFallback
import com.puretv.twitch.core.api.runDeviceSignIn
import com.puretv.twitch.core.api.viewerMessage
import com.puretv.twitch.core.api.TokenResponse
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
import com.puretv.twitch.core.chat.roomModeRejections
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
import com.puretv.twitch.core.di.TokenHolder
import com.puretv.twitch.core.emotes.EmoteRepository
import com.puretv.twitch.core.emotes.PickableEmote
import com.puretv.twitch.core.emotes.ResolvedEmote
import com.puretv.twitch.core.emotes.SevenTvEmoteDelta
import com.puretv.twitch.core.emotes.SevenTvEventClient
import com.puretv.twitch.core.emotes.SevenTvPaint
import com.puretv.twitch.core.emotes.SevenTvPaintStore
import com.puretv.twitch.core.emotes.UserEmoteRepository
import com.puretv.twitch.core.emotes.visibleDownProviders
import com.puretv.twitch.core.emotes.applySevenTvDelta
import com.puretv.twitch.core.emotes.applyThirdPartyEmotes
import com.puretv.twitch.core.emotes.buildEmoteIndex
import com.puretv.twitch.core.emotes.buildPickableEmotes
import com.puretv.twitch.core.emotes.ownTwitchEmotes
import com.puretv.twitch.core.emotes.prioritizeThirdParty
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.AppSettings
import com.puretv.twitch.core.model.Badge
import com.puretv.twitch.core.model.CategorySort
import com.puretv.twitch.core.model.ChannelEmote
import com.puretv.twitch.core.model.ChannelInfo
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.EmoteProvider
import com.puretv.twitch.core.model.GameInfo
import com.puretv.twitch.core.model.PlaybackBackend
import com.puretv.twitch.core.model.StreamInfo
import com.puretv.twitch.core.stream.dropsEnabled
import com.puretv.twitch.core.model.StreamQuality
import com.puretv.twitch.core.model.UpscalingMode
import com.puretv.twitch.core.model.sortedCategories
import com.puretv.twitch.core.perf.StreamOpenTiming
import com.puretv.twitch.core.perf.TimingLog
import com.puretv.twitch.core.repository.ChannelRepository
import com.puretv.twitch.core.repository.StreamRepository
import com.puretv.twitch.core.stream.Failure
import com.puretv.twitch.core.stream.FailureKind
import com.puretv.twitch.core.stream.LiveLatency
import com.puretv.twitch.core.stream.PlayableStreamCache
import com.puretv.twitch.core.stream.StreamFailures
import com.puretv.twitch.desktop.auth.DesktopOAuthManager
import com.puretv.twitch.desktop.data.DesktopSettingsStore
import com.puretv.twitch.desktop.data.FollowStore
import com.puretv.twitch.desktop.data.FollowedChannel
import com.puretv.twitch.desktop.data.HistoryWriter
import com.puretv.twitch.desktop.player.ChannelClaims
import com.puretv.twitch.desktop.player.DesktopPlayer
import com.puretv.twitch.desktop.player.LocalStreamProxy
import com.puretv.twitch.desktop.player.NETWORK_TROUBLE_GRACE_MS
import com.puretv.twitch.desktop.player.NetworkReturnDetector
import com.puretv.twitch.desktop.player.PlayTicket
import com.puretv.twitch.desktop.player.PlaybackStallWatchdog
import com.puretv.twitch.desktop.player.PlayerStatus
import com.puretv.twitch.desktop.player.ProxyUnavailableException
import com.puretv.twitch.desktop.player.audioLevellingInUse
import com.puretv.twitch.desktop.player.liveStreamTroubled
import com.puretv.twitch.desktop.ui.emotes.ChatEmotePrefetcher
import com.puretv.twitch.desktop.ui.emotes.PickerEmoteWarmer
import com.puretv.twitch.desktop.ui.emotes.EmoteDownloader
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * SECTION 11 (desktop) — same shape as the phone/TV ViewModels (Section 11),
 * adapted to [DesktopViewModel] (no Android lifecycle) and to desktop-only
 * collaborators: [DesktopPlayer]/[LocalStreamProxy] for playback and
 * [DesktopSettingsStore]/[DesktopOAuthManager] for persistence and login.
 */

// ---- Home ------------------------------------------------------------------

/** A followed-channel card on Home — live (badge + viewers) or offline (dimmed). */
data class FollowCardState(
    val login: String,
    /** The broadcaster id, when known (for the hero's follow button). */
    val userId: String = "",
    val displayName: String,
    val avatarUrl: String,
    val isLive: Boolean,
    val viewerCount: Int = 0,
    val title: String = "",
    val gameName: String = "",
    val thumbnailUrl: String = "",
    val dropsEnabled: Boolean = false,
)

data class HomeUiState(
    val isLoggedIn: Boolean = false,
    val following: List<FollowCardState> = emptyList(),
    val topStreams: List<StreamInfo> = emptyList(),
    /** Popular categories, loaded only while signed out (signed in, Browse has them). */
    val topGames: List<GameInfo> = emptyList(),
    val isLoading: Boolean = false,
    /** The last live-streams load failed, so an empty Home can say so and offer a retry. */
    val loadFailed: Boolean = false,
)

class HomeViewModel(
    private val streamRepository: StreamRepository,
    private val channelRepository: ChannelRepository,
    private val followStore: FollowStore,
    private val settingsStore: DesktopSettingsStore,
    /**
     * Signed in: the viewer's live follows, Twitch and PureTV together (the shared
     * LiveFollowsMonitor). Null, or signed out: PureTV follows only, asked by login.
     */
    private val followedLiveFor: (suspend (userId: String) -> List<StreamInfo>)? = null,
    /** Bumped when a follow changes, here or on twitch.tv (FollowStatus.changes). */
    private val followChanges: Flow<Int> = emptyFlow(),
    /** Wall-clock millis, for deciding when the page is stale. */
    private val now: () -> Long = System::currentTimeMillis,
) : DesktopViewModel() {
    // Seeded from the in-memory session flag so a signed-in cold start never
    // flashes the signed-out layout before the first emission, and with any directory
    // already fetched, so a cached Home shows its cards from the first frame (and an
    // uncached one its skeleton, never an empty page).
    private val _state = streamRepository.topStreams.value.let { cached ->
        MutableStateFlow(HomeUiState(isLoggedIn = settingsStore.isLoggedIn, topStreams = cached, isLoading = cached.isEmpty()))
    }
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    // Live status of followed channels: PureTV follows, plus Twitch follows while
    // signed in. Refreshed when a follow changes and on `refresh()`. Only LIVE
    // channels come back, so a PureTV follow absent here renders as offline.
    private val followedLive = MutableStateFlow<List<StreamInfo>>(emptyList())

    // One load at a time: Retry, Refresh and a sign-in change cancel and replace
    // the load in flight instead of racing it.
    private var loadJob: Job? = null

    // When the last load finished, or null before the first one has.
    @Volatile private var loadedAt: Long? = null

    init {
        // The repository keeps the last directory it fetched. With streams already in hand
        // (Home opened again, or another window loaded them) the page shows them at once and
        // refreshes underneath, instead of putting skeletons over cards it could show.
        load(showSkeleton = streamRepository.topStreams.value.isEmpty())
        scope.launch {
            combine(
                streamRepository.topStreams,
                followStore.followed,
                followedLive,
                settingsStore.loggedInState,
            ) { top, followed, live, loggedIn -> HomeSources(top, followed, live, loggedIn) }
                .collect { (top, followed, live, loggedIn) ->
                    _state.update {
                        it.copy(
                            isLoggedIn = loggedIn,
                            following = buildFollowingCards(followed, live),
                            topStreams = top,
                        )
                    }
                }
        }
        // When the user follows/unfollows, re-query who's live.
        scope.launch {
            followStore.followed.collect { refreshFollowedLive() }
        }
        scope.launch {
            followChanges.drop(1).collect { refreshFollowedLive() }
        }
        // Signing in or out while Home is open reloads from the right source:
        // Helix once signed in, the anonymous directory (with its category
        // shelf) once signed out.
        scope.launch {
            settingsStore.loggedInState.drop(1).distinctUntilChanged().collect { refresh() }
        }
    }

    private suspend fun refreshFollowedLive() {
        val logins = followStore.followed.value.map { it.login }
        val userId = settingsStore.sessionUserId?.takeIf { settingsStore.isLoggedIn && it.isNotBlank() }
        val fetch = followedLiveFor
        val viaMonitor = if (userId != null && fetch != null) runCatching { fetch(userId) }.getOrNull() else null
        val live = viaMonitor
            ?: if (logins.isEmpty()) emptyList()
            else runCatching { streamRepository.streamsForChannels(logins) }.getOrDefault(emptyList())
        currentCoroutineContext().ensureActive()
        followedLive.value = live
    }

    private fun buildFollowingCards(
        followed: List<FollowedChannel>,
        live: List<StreamInfo>,
    ): List<FollowCardState> {
        val liveByLogin = live.associateBy { it.userLogin.lowercase() }
        val savedLogins = followed.mapTo(HashSet()) { it.login.lowercase() }
        // Live Twitch follows that are not also PureTV follows. Offline Twitch follows
        // stay in the rail and on Following; Home only lists who is on now.
        val twitchLive = live
            .filter { it.userLogin.lowercase() !in savedLogins }
            .map { s ->
                FollowCardState(
                    login = s.userLogin,
                    userId = s.userId,
                    displayName = s.userName,
                    avatarUrl = "",
                    isLive = true,
                    viewerCount = s.viewerCount,
                    title = s.title,
                    gameName = s.gameName,
                    thumbnailUrl = s.thumbnailUrl,
                    dropsEnabled = s.dropsEnabled,
                )
            }
        return (followed
            .map { ch ->
                val s = liveByLogin[ch.login.lowercase()]
                if (s != null) FollowCardState(
                    login = ch.login,
                    userId = ch.id.ifBlank { s.userId },
                    displayName = ch.displayName.ifBlank { s.userName },
                    avatarUrl = ch.profileImageUrl,
                    isLive = true,
                    viewerCount = s.viewerCount,
                    title = s.title,
                    gameName = s.gameName,
                    thumbnailUrl = s.thumbnailUrl,
                    dropsEnabled = s.dropsEnabled,
                ) else FollowCardState(
                    login = ch.login,
                    userId = ch.id,
                    displayName = ch.displayName,
                    avatarUrl = ch.profileImageUrl,
                    isLive = false,
                )
            } + twitchLive)
            // Live first (most viewers first), then offline alphabetically.
            .sortedWith(
                compareByDescending<FollowCardState> { it.isLive }
                    .thenByDescending { it.viewerCount }
                    .thenBy { it.displayName.lowercase() },
            )
    }

    fun refresh() = load(showSkeleton = false)

    /**
     * Home was shown again. The view model lives as long as the window (App holds it), so
     * coming back is instant; it refreshes quietly, with no skeleton, only once what it
     * shows is older than [STALE_MS].
     */
    fun refreshIfStale() {
        val at = loadedAt ?: return // the first load is still in flight
        if (now() - at >= STALE_MS && loadJob?.isActive != true) refresh()
    }

    private fun load(showSkeleton: Boolean) {
        loadJob?.cancel()
        loadJob = scope.launch {
            if (showSkeleton) _state.update { it.copy(isLoading = true) }
            loadDirectory()
            refreshFollowedLive()
            loadedAt = now()
            _state.update { it.copy(isLoading = false) }
        }
    }

    /**
     * Top live streams, plus popular categories when signed out. Signed out,
     * the repositories read both through anonymous GQL; the category shelf is
     * skipped when signed in so a signed-in Home makes no extra call.
     */
    private suspend fun loadDirectory() = coroutineScope {
        val games = if (settingsStore.isLoggedIn) {
            null
        } else {
            async { runCatching { channelRepository.topGames().take(HOME_CATEGORY_COUNT) }.getOrNull() }
        }
        val streamsOk = runCatching { streamRepository.refreshTopStreams() }.isSuccess
        val loadedGames = games?.await()
        // runCatching also swallows cancellation: a load replaced mid-flight
        // must not write its result over the newer one.
        ensureActive()
        _state.update { it.copy(loadFailed = !streamsOk, topGames = loadedGames ?: it.topGames) }
    }

    private data class HomeSources(
        val top: List<StreamInfo>,
        val followed: List<FollowedChannel>,
        val live: List<StreamInfo>,
        val loggedIn: Boolean,
    )

    private companion object {
        // Enough to fill the shelf on a wide window; Browse has the full list.
        const val HOME_CATEGORY_COUNT = 12

        /** Older than this, returning to Home refreshes the directory underneath it. */
        const val STALE_MS = 60_000L
    }
}

// ---- Browse ------------------------------------------------------------------

data class BrowseUiState(
    /** The categories in [sort] order, ready to show. */
    val games: List<GameInfo> = emptyList(),
    val isLoading: Boolean = true,
    /** Non-null when the load failed — lets the screen show an error + Retry instead of
     *  an empty grid that's indistinguishable from "no categories". */
    val error: String? = null,
    /** True while more pages are on their way, for the spinner under the grid. */
    val isLoadingMore: Boolean = false,
    /** True when there is a next page to ask for (signed in, until the last page). */
    val canLoadMore: Boolean = false,
    val sort: CategorySort = CategorySort.DEFAULT,
)

/**
 * Backs Browse: every live category, 100 at a time (issue #41: it used to stop at
 * the top 20). Signed in, scrolling to the end fetches the next page; signed out,
 * Twitch hands out one page only, so the 100 most watched categories are it.
 *
 * Twitch only ranks categories by viewers, so the other orders (fewest viewers,
 * A to Z) are sorted here, and because their first entries can be on the last
 * page, picking one loads the rest of the list first. The choice is remembered.
 */
class BrowseViewModel(
    private val channelRepository: ChannelRepository,
    private val settingsStore: DesktopSettingsStore? = null,
) : DesktopViewModel() {
    private val _state = MutableStateFlow(BrowseUiState(sort = settingsStore?.settings?.value?.browseSort ?: CategorySort.DEFAULT))
    val state: StateFlow<BrowseUiState> = _state.asStateFlow()

    // Categories in the order Twitch sent them (most watched first), across pages.
    private var ranked: List<GameInfo> = emptyList()
    private var cursor: String? = null
    private var loadJob: Job? = null

    init { load() }

    /** (Re)load the category grid from the first page. Public so the screen's Retry button can call it. */
    fun load() {
        loadJob?.cancel()
        loadJob = scope.launch {
            _state.update { it.copy(isLoading = true, isLoadingMore = false, error = null) }
            runCatching { channelRepository.topGamesPage() }
                .onSuccess { page ->
                    ranked = page.games
                    cursor = page.cursor
                    publish(isLoading = false)
                    if (_state.value.sort.needsEveryPage) loadRest()
                }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    _state.update { it.copy(isLoading = false, error = StreamFailures.classify(e).sentence(tr(Str.CategoriesLoadFailed))) }
                }
        }
    }

    /**
     * Appends the next page, if there is one and nothing is loading. A failed page
     * keeps what is already shown and stops asking; the screen's Retry starts over.
     */
    fun loadMore() {
        val shown = _state.value
        if (cursor == null || shown.isLoading || shown.isLoadingMore) return
        // The first page's job is still finishing for a moment after it shows that page: wait
        // for it rather than drop the request (that dropped a scroll's "more" now and then).
        val inFlight = loadJob?.takeIf { it.isActive }
        // Marked now, so a second call before this one starts is ignored.
        _state.update { it.copy(isLoadingMore = true) }
        loadJob = scope.launch {
            inFlight?.join()
            if (cursor == null) _state.update { it.copy(isLoadingMore = false, canLoadMore = false) } else nextPage()
        }
    }

    /** Shows the categories in [sort] order from now on, and remembers the choice. */
    fun setSort(sort: CategorySort) {
        if (sort == _state.value.sort) return
        settingsStore?.updateSettings { it.copy(browseSort = sort) }
        _state.update { it.copy(sort = sort, games = sortedCategories(ranked, sort)) }
        if (sort.needsEveryPage && cursor != null) {
            // A page already on its way finishes first, then the rest follow it.
            val inFlight = loadJob?.takeIf { it.isActive }
            loadJob = scope.launch {
                inFlight?.join()
                loadRest()
            }
        }
    }

    // Every remaining page, up to MAX_PAGES in all, for the orders that need the whole list.
    // The grid is sorted once at the end, so tiles do not reshuffle under the viewer page by page.
    private suspend fun loadRest() {
        var pages = (ranked.size + PAGE_SIZE - 1) / PAGE_SIZE
        _state.update { it.copy(isLoadingMore = true) }
        while (cursor != null && pages < MAX_PAGES) {
            if (!nextPage(show = false)) break
            pages++
        }
        publish(isLoading = false)
    }

    // One more page onto [ranked]; false when it failed (and paging stops). [show] puts it
    // on screen at once; loadRest shows everything together instead.
    private suspend fun nextPage(show: Boolean = true): Boolean {
        val next = cursor ?: return false
        _state.update { it.copy(isLoadingMore = true) }
        return runCatching { channelRepository.topGamesPage(after = next) }
            .onSuccess { page ->
                cursor = page.cursor
                // Pages can overlap as viewer counts move between requests.
                val seen = ranked.mapTo(HashSet()) { it.id }
                ranked = ranked + page.games.filter { seen.add(it.id) }
                if (show) publish(isLoading = false)
            }
            .onFailure { e ->
                if (e is CancellationException) throw e
                cursor = null
                _state.update { it.copy(isLoadingMore = false, canLoadMore = false) }
            }
            .isSuccess
    }

    private fun publish(isLoading: Boolean) {
        _state.update {
            it.copy(
                games = sortedCategories(ranked, it.sort),
                isLoading = isLoading,
                isLoadingMore = false,
                error = null,
                canLoadMore = cursor != null,
            )
        }
    }

    private companion object {
        const val PAGE_SIZE = 100

        /** 4,000 categories: far past the last one with anyone watching. */
        const val MAX_PAGES = 40
    }
}

// ---- Category (live streams within a game) -----------------------------------

data class CategoryUiState(
    val gameName: String = "",
    val streams: List<StreamInfo> = emptyList(),
    val isLoading: Boolean = true,
    /** Non-null when the load failed — distinguishes a network error from "this category
     *  genuinely has no live streams right now". */
    val error: String? = null,
)

/**
 * Backs the Browse → Category screen: loads the live streams in one game,
 * ordered by viewers. [gameName] is passed through from the Browse card so the
 * header renders instantly, before the stream list resolves.
 */
class CategoryViewModel(
    private val gameId: String,
    gameName: String,
    private val streamRepository: StreamRepository,
) : DesktopViewModel() {
    private val _state = MutableStateFlow(CategoryUiState(gameName = gameName, isLoading = true))
    val state: StateFlow<CategoryUiState> = _state.asStateFlow()

    init { load() }

    /** (Re)load this category's live streams. Public so the screen's Retry button can call it. */
    fun load() {
        scope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            runCatching { streamRepository.streamsForGame(gameId) }
                .onSuccess { streams -> _state.update { it.copy(streams = streams, isLoading = false, error = null) } }
                .onFailure { e -> _state.update { it.copy(isLoading = false, error = StreamFailures.classify(e).sentence(tr(Str.CategoryLoadFailed))) } }
        }
    }
}

// ---- Search ------------------------------------------------------------------

data class SearchUiState(
    val query: String = "",
    val results: List<ChannelSearchResult> = emptyList(),
    /** Categories matching the query, shown above the channels (issue #41). */
    val categories: List<GameInfo> = emptyList(),
    val isSearching: Boolean = false,
    /** Non-null when the search request failed — lets the screen say "search failed" with
     *  a Retry rather than showing the same blank as "no matches". */
    val error: String? = null,
)

class SearchViewModel(private val channelRepository: ChannelRepository) : DesktopViewModel() {
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    // One in-flight search at a time. Cancelling the previous job both debounces
    // typing and prevents an earlier query's slower response from overwriting a
    // newer query's results (the out-of-order/stale-result race) — without it,
    // typing "ab" then "abc" could leave "ab"'s results showing under "abc".
    private var searchJob: Job? = null

    fun onQueryChange(query: String) {
        _state.update { it.copy(query = query) }
        searchJob?.cancel()
        if (query.length < 2) {
            _state.update { it.copy(results = emptyList(), categories = emptyList(), isSearching = false, error = null) }
            return
        }
        searchJob = scope.launch {
            _state.update { it.copy(isSearching = true, error = null) }
            delay(300) // debounce: wait for typing to settle before hitting the network
            // Channels and categories are asked for side by side. Categories are a bonus:
            // if only they fail, the channels still show, and only a channel failure is
            // reported as a failed search.
            val categories = async { runCatching { channelRepository.searchCategories(query) }.getOrDefault(emptyList()) }
            runCatching { channelRepository.search(query) }
                .onSuccess { results ->
                    val games = categories.await()
                    _state.update { it.copy(results = results, categories = games, isSearching = false, error = null) }
                }
                .onFailure { e ->
                    categories.cancel()
                    _state.update {
                        it.copy(
                            results = emptyList(),
                            categories = emptyList(),
                            isSearching = false,
                            error = StreamFailures.classify(e).sentence(tr(Str.SearchFailed)),
                        )
                    }
                }
        }
    }

    /** Re-run the current query (for the screen's Retry affordance). */
    fun retry() = onQueryChange(_state.value.query)
}

// ---- Stream (player + chat) ---------------------------------------------------

data class StreamUiState(
    val channel: ChannelInfo? = null,
    val streamInfo: StreamInfo? = null,
    val playableUrl: String? = null,
    val currentQuality: StreamQuality = StreamQuality.AUTO,
    val adBlockStatus: AdBlockStatus = AdBlockStatus.UNKNOWN,
    /** While a break is held with nothing clean to play: when it should end (wall clock), for the pill's countdown. */
    val adBreakEndsAtMs: Long? = null,
    val isLoading: Boolean = true,
    /** A stream-level fatal error (e.g. the local proxy port is in use). Distinct from
     *  a transient player-engine error; shown in place of the video with priority. */
    val fatalError: String? = null,
)

/**
 * The stream's chat, apart from [StreamUiState]. A busy chat changes about ten times a
 * second; kept in the player's state, every batch re-ran the whole stream screen (the
 * video column, both bars, the overlay window). Only the chat panel collects this.
 */
data class StreamChatState(
    val chatMessages: List<ChatMessage> = emptyList(),
    /** Messages that @-mention the local viewer, kept in their own buffer so the
     *  Mentions tab survives the main chat buffer churning past its cap. */
    val mentionMessages: List<ChatMessage> = emptyList(),
    /** Slow, emote-only, followers-only and sub-only, shown above the composer. */
    val roomModes: ChatRoomModes = ChatRoomModes(),
    /** Messages refused because of a room mode (slow, subs-only, ...); brings the chips back. */
    val roomModeRefusals: Int = 0,
    val emotes: List<PickableEmote> = emptyList(),
    /** Emote providers (7TV, BTTV, FFZ) that failed their last load, so the picker can say so. */
    val emoteProvidersDown: Set<EmoteProvider> = emptySet(),
    /** Resolved chat badge art (global ∪ channel) for rendering real badge icons. */
    val badges: BadgeIndex = BadgeIndex.EMPTY,
    /** True only when we hold both a token and the token-owner's login (can speak). */
    val canChat: Boolean = false,
    /** The signed-in viewer's login, so @-completion never suggests yourself. */
    val selfLogin: String? = null,
    /** The message the composer is currently replying to, if any. */
    val replyingTo: ChatMessage? = null,
    /** 7TV name paints by chatter Twitch id, an immutable snapshot (see [SevenTvPaintStore]). */
    val namePaints: Map<String, SevenTvPaint> = emptyMap(),
    /** The open chat user card (a click on a name, or `/user name`), if any. */
    val userCard: ChatUserCard? = null,
)

/** How often learned 7TV name paints reach the chat: at most twice a second. */
private const val NAME_PAINT_BATCH_MS = 500L

/** How long after a stream opens the emote picker starts loading in the background. */
private const val PICKER_WARM_DELAY_MS = 3_000L

/** Stream failures no retry can fix: say why straight away. */
internal val FINAL_FAILURES = setOf(FailureKind.OFFLINE, FailureKind.RESTRICTED, FailureKind.REGION_BLOCKED)

/** Pauses before each automatic retry of a failed stream on Windows. */
internal val AUTO_RETRY_DELAYS_MS = longArrayOf(2_000, 5_000, 10_000)

/** How often a playing live stream records its place in the watch history. */
private const val HISTORY_EVERY_MS = 30_000L

/**
 * How far behind live the desktop players are taken to be for the history. Neither
 * libVLC nor mpv reports its distance from the live edge, so this is VLC's low latency
 * start point, close enough to land a resumed VOD within seconds of where it was left.
 */
private const val HISTORY_BEHIND_LIVE_MS = LiveLatency.VLC_LIVE_DELAY_MS

class StreamViewModel(
    private val channelLogin: String,
    private val streamRepository: StreamRepository,
    private val channelRepository: ChannelRepository,
    private val chatClient: TwitchChatClient,
    private val emoteRepository: EmoteRepository,
    private val adBlockEngine: AdBlockEngine,
    private val settingsStore: DesktopSettingsStore,
    private val vlcPlayer: DesktopPlayer,
    private val localStreamProxy: LocalStreamProxy,
    private val apiClient: TwitchApiClient,
    private val sevenTvEventClient: SevenTvEventClient,
    private val badgeRepository: BadgeRepository,
    private val playableStreamCache: PlayableStreamCache,
    private val playTicket: PlayTicket,
    // A window other than the main one: it forgets its channel's ad-block state when it leaves it.
    private val isolated: Boolean = false,
    private val claims: ChannelClaims = ChannelClaims(),
    private val userEmotes: UserEmoteRepository = UserEmoteRepository(apiClient),
    private val chatCommands: ChatCommandHandler = ChatCommandHandler(apiClient),
    // Fills in the chat user card: profile and follow date.
    private val userCardLoader: ChatUserCardLoader,
    // Prefetches chat emotes into the image disk cache; null (tests) skips it.
    emoteDownloader: EmoteDownloader? = null,
    // Records where in the broadcast the viewer is, for History; null (tests) records nothing.
    private val historyWriter: HistoryWriter? = null,
) : DesktopViewModel() {
    private val _state = MutableStateFlow(StreamUiState())
    val state: StateFlow<StreamUiState> = _state.asStateFlow()

    /** The channel this session plays. */
    val login: String get() = channelLogin

    /** The player this session plays on, for the mini player's play and pause button. */
    val playerStatus: StateFlow<PlayerStatus> get() = vlcPlayer.status
    private val _chat = MutableStateFlow(StreamChatState())
    val chat: StateFlow<StreamChatState> = _chat.asStateFlow()

    // The open user card's lookups; replaced when another name is clicked.
    @Volatile private var userCardJob: Job? = null

    // Taken the moment this view model is built, which is before the previous screen's
    // view model is cleaned up: its stop must not reach the stream started here.
    private val ticket = playTicket.issue()

    // True once this screen's stream has played, so leaving (or flipping away, when the
    // next screen already holds the player) still records where the viewer got to.
    // Declared before init, whose collector sets it.
    @Volatile private var sawPlaying = false

    // Identity for the optimistic local echo of our own sent messages — Twitch
    // never echoes your own PRIVMSG back. Captured from USERSTATE/GLOBALUSERSTATE.
    private var selfLogin: String? = null
    private var selfDisplayName: String? = null
    private var selfColor: String? = null
    private var selfBadges: List<Badge> = emptyList()
    // From GLOBALUSERSTATE only, so our own echoed lines can wear our 7TV name paint.
    private var selfUserId: String = ""
    private var echoCounter = 0
    private val chatTimeline = ChatTimeline(
        channelLogin, selfLogin = { selfLogin }, clock = System::currentTimeMillis,
        isBlocked = chatCommands.blocked::contains,
    )
    private val playbackStallWatchdog = PlaybackStallWatchdog()
    private val openTiming = StreamOpenTiming(channelLogin)
    // Automatic retries after a player error; reset once the stream plays again.
    @Volatile private var autoRetries = 0
    // When the stream was last (re)started, so a retry that was waiting out its pause
    // does not start it a second time after something else already has.
    @Volatile private var lastStartMs = 0L
    // The error on screen came from retries running out, so a working network may clear it.
    private val recoverableFailure = MutableStateFlow(false)
    // Looks at the network while (and only while) the stream is in trouble.
    @Volatile private var networkWatch: Job? = null

    // Written on the emote-load coroutine, read on the chat-collect + send paths.
    // Safe as a @Volatile reference because the map is immutable after publish:
    // buildEmoteIndex returns a fresh map that is never mutated in place. Readers
    // only ever see a fully-built map — do NOT switch this to in-place mutation.
    //
    // TWO indices on purpose:
    //  - emoteIndex (THIRD-PARTY only) tokenizes INCOMING messages. Twitch-native
    //    emotes already arrive `emotes=`-tagged, so they must NOT be name-matched
    //    here — otherwise a non-subscriber who merely TYPES a channel sub-emote's
    //    name would see it wrongly rendered as the emote (Twitch shows it as text).
    //  - selfEchoIndex (third-party + first-party Twitch) tokenizes only YOUR OWN
    //    echoed message, which never carries an `emotes=` tag, so a typed Twitch
    //    emote (Kappa, your sub emotes) can only be resolved here by name.
    @Volatile private var emoteIndex: Map<String, ResolvedEmote> = emptyMap()
    @Volatile private var selfEchoIndex: Map<String, ResolvedEmote> = emptyMap()

    // The four emote source lists the indices + picker are built from. Held as fields
    // (not init-coroutine locals) so a live 7TV EventAPI delta can mutate the channel
    // set and rebuild everything without re-fetching. Mutated only on the single chat
    // scope, so a plain var is safe; the @Volatile indices above are what other
    // coroutines read.
    private var tpGlobalEmotes: List<ChannelEmote> = emptyList()
    private var tpChannelEmotes: List<ChannelEmote> = emptyList()
    private var twitchGlobalEmotes: List<ChannelEmote> = emptyList()
    private var twitchChannelEmotes: List<ChannelEmote> = emptyList()
    /** The viewer's own Twitch emotes from any channel (subs, bits, this channel's follower ones). */
    @Volatile private var userTwitchEmotes: List<ChannelEmote> = emptyList()
    /** Chat's `emote-sets` for the viewer: the fallback source for [userTwitchEmotes]. */
    @Volatile private var selfEmoteSets: List<String> = emptyList()
    /** Set once the channel is known, so a load started by chat's emote sets includes its follower emotes. */
    @Volatile private var userEmotesRequested = false
    private var noticeCounter = 0

    init {
        claims.acquire(channelLogin)
        // Reported per channel, so another window's or tile's channel never moves this pill.
        adBlockEngine.resetForNewStream(channelLogin)
        // Mint the playback token and fetch the playlist now, while the proxy starts and
        // the video surface attaches, instead of when VLC first asks the proxy for them.
        // Joins a resolution a hover already started; /stream then finds it ready.
        playableStreamCache.prewarm(channelLogin)
        scope.launch {
            // SECTION 08.3 — VLC talks to our local proxy (port 7979), never
            // straight to Twitch's CDN: that's the choke point where every
            // ad-block strategy in `core` gets applied uniformly (Section 4).
            // A port conflict (second PureTV window / leftover process) must surface as
            // a clear message, not silently kill this coroutine and hang on "Loading…".
            val proxyStart = runCatching { localStreamProxy.start() }
            if (proxyStart.isFailure) {
                _state.update {
                    it.copy(
                        isLoading = false,
                        fatalError = (proxyStart.exceptionOrNull() as? ProxyUnavailableException)?.message
                            ?: tr(Str.StreamProxyFailed),
                    )
                }
                return@launch
            }

            val preferredQuality = StreamQuality.fromSetting(settingsStore.settings.value.preferredQuality)

            // Playback first: VLC only needs the local proxy URL, and the proxy
            // resolves the stream itself, so nothing below holds up the picture.
            playAt(preferredQuality)

            val channelLookup = async { runCatching { channelRepository.getChannel(channelLogin) }.getOrNull() }
            val liveLookup = async {
                runCatching { streamRepository.streamsForChannels(listOf(channelLogin)).firstOrNull() }.getOrNull()
            }
            // Twitch's own globals need no channel id, so ask for them right away.
            val twitchGlobalLookup = async { runCatching { apiClient.getGlobalEmotes() }.getOrDefault(emptyList()) }
            val channel = channelLookup.await()
            _state.update { it.copy(channel = channel, streamInfo = liveLookup.await(), isLoading = false) }

            // Badge art only needs the channel id, not the emote lists below, so fetch it
            // on its own coroutine. That way early chat messages don't render the
            // "MOD"/"SUB" text-chip fallback for longer than necessary. Best-effort:
            // failure keeps the chips.
            channel?.let { ch ->
                scope.launch {
                    val badgeIndex = runCatching { badgeRepository.loadForChannel(ch.id) }.getOrDefault(BadgeIndex.EMPTY)
                    _chat.update { it.copy(badges = badgeIndex) }
                }
            }
            val twitchChannelLookup = async {
                channel?.let { runCatching { apiClient.getChannelTwitchEmotes(it.id) }.getOrDefault(emptyList()) }
                    ?: emptyList()
            }

            // Third-party (BTTV/FFZ/7TV) emotes: the copy cached from the last visit
            // first, so the first chat lines already render, then the fresh set. Each
            // pass rebuilds the indices and picker (honoring the provider toggles and
            // priority) and re-maps messages that arrived before emotes loaded.
            twitchGlobalEmotes = twitchGlobalLookup.await()
            scope.launch {
                emoteRepository.degradedProviders.collect { down ->
                    _chat.update { it.copy(emoteProvidersDown = visibleDownProviders(down, enabledThirdPartyProviders())) }
                }
            }
            emoteRepository.thirdPartyEmotes(channel?.id, channel?.login).collect { emotes ->
                tpGlobalEmotes = emotes.global
                tpChannelEmotes = emotes.channel
                rebuildEmoteIndicesAndPublish()
                openTiming.mark("emotes_ready")
            }
            twitchChannelEmotes = twitchChannelLookup.await()
            rebuildEmoteIndicesAndPublish()
            userEmotesRequested = true
            loadUserEmotes()
            // Subscribe to live 7TV emote add/remove for this channel (EventAPI),
            // plus name paints (receive only, no 7TV presence is ever sent). The set id
            // comes from the emote load above, so 7TV's user payload is fetched once.
            channel?.let {
                sevenTvEventClient.connect(it.id, cosmetics = true, knownSet = emoteRepository.sevenTvEmoteSet(it.id))
            }
        }
        // Live 7TV emote updates: fold each delta into the channel set and rebuild.
        scope.launch {
            sevenTvEventClient.updates.collect { applyEmoteDelta(it) }
        }
        // Watch history: where in the broadcast the viewer is, every so often while it
        // plays, so an ended broadcast can pick up in its VOD (see core WatchHistory).
        if (historyWriter != null) {
            scope.launch {
                vlcPlayer.status.map { it.isPlaying }.distinctUntilChanged().collect { playing ->
                    if (playing && playTicket.isCurrent(ticket)) sawPlaying = true
                }
            }
            scope.launch {
                while (true) {
                    delay(HISTORY_EVERY_MS)
                    liveHistoryPoint()?.let { info -> historyWriter.live(info, HISTORY_BEHIND_LIVE_MS) }
                }
            }
        }
        // Emotes of new chat lines download on this screen's scope, so a row scrolling
        // away cannot cancel them part way (#50). Rows re-mapped when emotes load count too.
        emoteDownloader?.let { downloader ->
            val prefetcher = ChatEmotePrefetcher(scope, downloader)
            scope.launch {
                chat.map { it.chatMessages }.distinctUntilChanged { a, b -> a === b }
                    .collect { prefetcher.offer(it, settingsStore.settings.value.animateEmotes) }
            }
        }
        // The emote picker's images load in the background while the stream plays, so the
        // picker opens full (stills only; see PickerEmoteWarmer). After a short wait, so
        // the stream's own start and the chat's first emotes go first.
        emoteDownloader?.let { downloader ->
            val warmer = PickerEmoteWarmer(scope, downloader)
            scope.launch {
                delay(PICKER_WARM_DELAY_MS)
                chat.map { it.emotes }.distinctUntilChanged { a, b -> a === b }
                    .collect { warmer.offer(it) }
            }
        }
        // 7TV name paints: this one collector owns the store (the scope is
        // multi-threaded), and chat gets an immutable snapshot at most twice a
        // second, only when something changed.
        scope.launch {
            val paintStore = SevenTvPaintStore()
            sevenTvEventClient.cosmetics.batchedEvery(NAME_PAINT_BATCH_MS).collect { batch ->
                var changed = false
                batch.forEach { if (paintStore.apply(it)) changed = true }
                if (changed) {
                    val snapshot = paintStore.snapshot()
                    _chat.update { it.copy(namePaints = snapshot) }
                }
            }
        }
        // Per-provider emote toggles are live: flipping show7tv/showBttv/showFfz in
        // Settings re-filters the visible emotes without leaving the stream. drop(1)
        // skips the initial value (the channel load already builds from current settings).
        scope.launch {
            settingsStore.settings
                .map { Triple(it.show7tvEmotes, it.showBttvEmotes, it.showFfzEmotes) }
                .distinctUntilChanged()
                .drop(1)
                .collect { rebuildEmoteIndicesAndPublish() }
        }
        scope.launch {
            adBlockEngine.statusFor(channelLogin).collect { status -> _state.update { it.copy(adBlockStatus = status) } }
        }
        scope.launch {
            adBlockEngine.breakEndsAtFor(channelLogin).collect { ends -> _state.update { it.copy(adBreakEndsAtMs = ends) } }
        }
        scope.launch {
            // The first picture: VLC opening its video output for this stream. Its
            // "playing" event comes about half a second earlier, before any frame is
            // drawn, so it stays a separate mark. A player that cannot tell (mpv)
            // marks the first picture at "playing", as before.
            val outputs = vlcPlayer.videoOutputs
            if (outputs == null) {
                vlcPlayer.status.first { it.isPlaying }
                openTiming.mark("first_frame")
            } else {
                val before = outputs.value
                launch {
                    vlcPlayer.status.first { it.isPlaying }
                    openTiming.mark("vlc_playing")
                }
                outputs.first { it > before }
                openTiming.mark("first_frame")
            }
        }
        scope.launch {
            // VLC reports every failure as the same generic fault. Ask the local
            // proxy what really happened: a stream that cannot play (offline,
            // restricted, blocked in this region) is explained at once; anything
            // else is retried with a fresh session after a growing pause, and only
            // then explained, instead of leaving a black pane to re-open by hand.
            vlcPlayer.status.map { it.error to it.isPlaying }.distinctUntilChanged().collect { (error, playing) ->
                if (playing) autoRetries = 0
                val url = _state.value.playableUrl
                if (error == null || url == null || _state.value.fatalError != null) return@collect
                val failure = localStreamProxy.failureFor(channelLogin)
                when {
                    failure != null && failure.kind in FINAL_FAILURES ->
                        _state.update { it.copy(fatalError = failure.message()) }
                    autoRetries < AUTO_RETRY_DELAYS_MS.size -> {
                        val pausedAt = System.currentTimeMillis()
                        delay(AUTO_RETRY_DELAYS_MS[autoRetries])
                        // Restarted meanwhile (a quality pick, the network coming back): that
                        // start is the retry, and a second one would only cut it short.
                        if (lastStartMs >= pausedAt) return@collect
                        autoRetries++
                        TimingLog.log("stream.restart", 0, "$channelLogin retry")
                        // Read again after the pause: a quality picked meanwhile is the
                        // one to retry, and a stream that recovered needs no restart.
                        val latest = _state.value.playableUrl ?: return@collect
                        if (vlcPlayer.status.value.isPlaying) return@collect
                        playableStreamCache.invalidate(channelLogin)
                        playbackStallWatchdog.reset()
                        startPlayback(latest)
                    }
                    else -> {
                        // Marked first, so the error never reads as a final one in between.
                        recoverableFailure.value = true
                        _state.update {
                            it.copy(fatalError = (failure ?: Failure(FailureKind.UNKNOWN, error)).message())
                        }
                    }
                }
            }
        }
        scope.launch {
            // A stream that failed or stalls because the network dropped comes back as
            // soon as the network does, instead of ending on an error after its retries
            // (see NetworkReturnDetector). Nothing is looked at while it plays.
            val screen = _state.map { (it.playableUrl != null) to (it.fatalError != null) }.distinctUntilChanged()
            combine(vlcPlayer.status, screen, recoverableFailure) { status, (hasUrl, failureShown), recoverable ->
                liveStreamTroubled(hasUrl, failureShown, recoverable, status)
            }.distinctUntilChanged().collect { troubled ->
                if (troubled && networkWatch?.isActive != true) networkWatch = scope.launch { watchNetworkWhileTroubled() }
            }
        }
        scope.launch {
            // libVLC can remain in PLAYING after its HLS demuxer has stopped
            // advancing, so no error callback reaches the UI. Detect that exact
            // state and perform the same fresh local-URL load that previously
            // required leaving and re-entering the stream manually.
            while (true) {
                delay(2_000)
                val url = _state.value.playableUrl
                if (url == null) {
                    playbackStallWatchdog.reset()
                    continue
                }
                val now = System.currentTimeMillis()
                if (playbackStallWatchdog.sample(vlcPlayer.status.value, now, localStreamProxy.adHoldActivityMs(channelLogin))) {
                    // The first restart keeps the session (a fresh one can open on a pre-roll); one that
                    // follows a restart that did not help gives it up (see mintsFreshSession).
                    val fresh = playbackStallWatchdog.mintsFreshSession
                    TimingLog.log("stream.restart", 0, "$channelLogin watchdog")
                    localStreamProxy.noteWatchdogRestart(channelLogin, "no playback progress, " + if (fresh) "new session" else "same session")
                    if (fresh) playableStreamCache.invalidate(channelLogin)
                    startPlayback(url)
                }
            }
        }
        scope.launch {
            // Anonymous (read-only) IRC identity unless we have BOTH a token
            // and the resolved login of the token's owner — Twitch IRC will
            // drop the connection if PASS/NICK don't match. Guard the decrypt so
            // a token-store read error degrades to anonymous chat instead of
            // silently killing the whole chat coroutine (audit U5).
            val saved = runCatching { settingsStore.loadTokens() }.getOrNull()
            selfLogin = saved?.login
            _chat.update { it.copy(canChat = saved?.accessToken != null && saved.login != null, selfLogin = saved?.login) }
            // Each redial reads the sign-in again: the token is refreshed about every 4 hours
            // while a stream can stay open far longer.
            val loadHistory = settingsStore.settings.value.chatHistory
            chatCommands.blocked.ensureLoaded()
            // Blocks made on twitch.tv count too (when the sign-in allows reading them).
            scope.launch { runCatching { chatCommands.syncBlockedFromTwitch(System.currentTimeMillis()) } }
            chatClient.connect(channelLogin, saved?.accessToken, saved?.login, loadHistory) {
                settingsStore.loadTokens()?.let { it.accessToken to it.login } ?: (null to null)
            }
            // A busy chat arrives in batches (about ten a second), each applied in one
            // state update, so 30+ messages a second no longer recompose the stream
            // screen 30+ times. Core's ChatTimeline holds the chat rules every app
            // shares; rows are built here, outside the update lambda, which may run
            // more than once.
            chatClient.events.batchedEvery().collect { batch ->
                val changes = chatTimeline.changesFor(
                    batch,
                    onSelfState = { self ->
                        self.displayName.ifBlank { null }?.let { selfDisplayName = it }
                        selfColor = self.color
                        selfBadges = self.badges
                        self.userId.ifBlank { null }?.let { selfUserId = it }
                        // Older sign-ins cannot list their emotes; chat's emote sets can.
                        if (self.emoteSets.isNotEmpty() && self.emoteSets != selfEmoteSets) {
                            selfEmoteSets = self.emoteSets
                            // Before the channel's emotes are in, that load picks the sets up.
                            if (userEmotesRequested) scope.launch { loadUserEmotes() }
                        }
                    },
                    decorate = { it.copy(parsedParts = applyThirdPartyEmotes(it.parsedParts, emoteIndex)) },
                )
                val refusals = roomModeRejections(batch)
                if (changes.isNotEmpty() || refusals > 0) _chat.update {
                    val next = it.withChat(changes)
                    if (refusals > 0) next.copy(roomModeRefusals = next.roomModeRefusals + refusals) else next
                }
            }
        }
    }

    /** [changes] applied to the chat rows, mentions and room modes (see [applying]). */
    private fun StreamChatState.withChat(changes: List<ChatChange>): StreamChatState {
        val before = ChatTimelineState(chatMessages, mentionMessages, roomModes)
        val after = before.applying(changes)
        return if (after === before) this
        else copy(chatMessages = after.messages, mentionMessages = after.mentions, roomModes = after.modes)
    }

    private fun playAt(quality: StreamQuality) {
        val url = LocalStreamProxy.streamUrl(channelLogin, quality)
        playbackStallWatchdog.reset()
        autoRetries = 0
        openTiming.mark("play_requested")
        _state.update { it.copy(playableUrl = url, currentQuality = quality) }
        startPlayback(url)
    }

    /**
     * Every (re)start of the live stream goes through here, so a retry or a stall
     * recovery keeps Settings > Low latency instead of falling back to the
     * player's default delay.
     */
    private fun startPlayback(url: String) {
        lastStartMs = System.currentTimeMillis()
        vlcPlayer.play(url, lowLatency = settingsStore.settings.value.lowLatencyMode)
    }

    private fun troubled(): Boolean =
        _state.value.let { liveStreamTroubled(it.playableUrl != null, it.fatalError != null, recoverableFailure.value, vlcPlayer.status.value) }

    /**
     * Waits out an ordinary start or rebuffer, then looks at the network until it is
     * back or the stream recovers by itself. Once back: chat redials (a connected one
     * ignores it) and the stream starts again on a fresh session, once per return:
     * if the network drops again before the picture is back, the next return counts.
     */
    private suspend fun watchNetworkWhileTroubled() {
        delay(NETWORK_TROUBLE_GRACE_MS)
        while (troubled()) {
            if (!NetworkReturnDetector.awaitReturn(stillNeeded = ::troubled)) return
            restartAfterNetworkReturn()
            // Let the restart get going before looking again.
            delay(NETWORK_TROUBLE_GRACE_MS)
        }
    }

    private fun restartAfterNetworkReturn() {
        chatClient.redialNow()
        val url = _state.value.playableUrl ?: return
        // A stream that cannot play (offline, restricted) keeps its explanation.
        if (_state.value.fatalError != null && !recoverableFailure.value) return
        autoRetries = 0
        TimingLog.log("stream.restart", 0, "$channelLogin network")
        _state.update { it.copy(fatalError = null) }
        recoverableFailure.value = false
        playableStreamCache.invalidate(channelLogin)
        playbackStallWatchdog.reset()
        startPlayback(url)
    }

    /** A quality picked in the player: played now and kept for next time (see [StreamQuality.preferenceFor]). */
    fun setQuality(quality: StreamQuality) {
        playAt(quality)
        StreamQuality.preferenceFor(quality)?.let { preference ->
            settingsStore.updateSettings { it.copy(preferredQuality = preference) }
        }
    }

    /** Live-apply the scaler to the running player AND persist it. The whole point:
     *  it changes the picture mid-stream, not just on restart. */
    fun setUpscaling(mode: UpscalingMode) {
        vlcPlayer.setUpscaling(mode)
        settingsStore.updateSettings { it.copy(upscalingMode = mode) }
    }

    /** NVIDIA RTX Video switches from the player menu: saved, then applied to this stream. */
    fun setRtxSuperResolution(on: Boolean) {
        settingsStore.updateSettings { it.copy(rtxSuperResolution = on) }
        vlcPlayer.applyRtxVideo()
    }

    fun setRtxHdr(on: Boolean) {
        settingsStore.updateSettings { it.copy(rtxHdr = on) }
        vlcPlayer.applyRtxVideo()
    }

    /**
     * "Even out loud and quiet audio" from the player controls: saved (the same setting
     * as in Settings), then applied to this stream. mpv changes its filter in place; VLC
     * starts the stream again on an instance with (or without) it, and every other VLC
     * player follows the saved setting too (main() watches it).
     */
    fun setAudioNormalizer(on: Boolean) {
        settingsStore.updateSettings { it.copy(audioNormalizer = on) }
        vlcPlayer.setAudioLevelling(settingsStore.settings.value.audioLevellingInUse())
    }

    /** The normalizer's strength from the player menu: saved, then applied (when it is on). */
    fun setAudioLevelling(level: AudioLevelling) {
        settingsStore.updateSettings { it.copy(audioLevelling = level) }
        vlcPlayer.setAudioLevelling(settingsStore.settings.value.audioLevellingInUse())
    }
    /** Apply a scaler to the running player WITHOUT persisting — drives the
     *  hold-to-compare A/B (preview Off while held, restore the saved mode on release). */
    fun previewUpscaling(mode: UpscalingMode) = vlcPlayer.setUpscaling(mode)

    /** Persist the backend choice; takes effect on next launch (restart-gated). */
    fun setPlaybackBackend(backend: PlaybackBackend) =
        settingsStore.updateSettings { it.copy(playbackBackend = backend) }

    fun togglePlayPause() = vlcPlayer.togglePlayPause()

    /**
     * True while there is a stream worth keeping in the mini player: it has been asked to
     * play and has not failed for good. An offline or failed one ends instead of docking.
     */
    val isPlayable: Boolean
        get() = _state.value.let { it.playableUrl != null && it.fatalError == null }

    /**
     * The video surface had to be made again (its native window went away under it, see
     * SharedVideoSurface): start the stream again so the player binds the new one. Only
     * while this screen's stream is the one on the player.
     */
    fun restartOnNewSurface() {
        val url = _state.value.playableUrl ?: return
        if (!playTicket.isCurrent(ticket)) return
        // Logged like the other automatic restarts, so an unexpected one can be traced.
        TimingLog.log("stream.restart", 0, "$channelLogin surface")
        playbackStallWatchdog.reset()
        startPlayback(url)
    }

    fun setVolume(volume: Int) = vlcPlayer.setVolume(volume)

    fun toggleMute() = vlcPlayer.toggleMute()

    /**
     * Starts a reply to [m]. Only a real Twitch message can be replied to: Twitch
     * rejects any other parent id (our own echoed lines, system rows, deleted ones).
     */
    fun startReply(m: ChatMessage) {
        if (m.canReplyTo()) _chat.update { it.copy(replyingTo = m) }
    }

    fun cancelReply() {
        _chat.update { it.copy(replyingTo = null) }
    }

    /**
     * What the composer sends. Slash commands (`/block`, `/ban`, `/w`, ...) are Helix
     * calls since Twitch retired IRC commands; core runs them and the result shows as
     * a line only the viewer sees. Anything else is chat, sent and echoed below.
     */
    /** The picker's refresh button: asks every emote provider again, right now. */
    fun refreshEmotes() = scope.launch {
        val channel = _state.value.channel
        tpGlobalEmotes = emoteRepository.loadGlobalEmotes()
        if (channel != null) tpChannelEmotes = emoteRepository.refreshChannelEmotes(channel.id, channel.login)
        rebuildEmoteIndicesAndPublish()
    }

    fun sendChatMessage(text: String) = scope.launch {
        val room = ChatCommandRoom(
            channelLogin = channelLogin,
            broadcasterId = _state.value.channel?.id,
            selfUserId = selfUserId.ifBlank { null } ?: runCatching { settingsStore.loadTokens()?.userId }.getOrNull(),
        )
        when (val outcome = chatCommands.handle(text, room)) {
            is ChatSendOutcome.SendMessage -> sendAndEcho(outcome.wireText, outcome.echoText)
            is ChatSendOutcome.Notice -> {
                outcome.hideLogin?.let { login -> _chat.update { it.withChat(listOf(ChatChange.RemoveUser(login))) } }
                showNotice(outcome.text)
            }
            // `/user name`: their card, dressed from their latest line here if they have one.
            is ChatSendOutcome.ShowUser -> openUserCard(ChatUserCard.forLogin(outcome.login, _chat.value.chatMessages))
            ChatSendOutcome.Done -> {}
        }
    }

    private fun showNotice(text: String) {
        val row = localNoticeRow("cmd-" + (noticeCounter++).toString(), channelLogin, text, System.currentTimeMillis())
        _chat.update { it.withChat(listOf(ChatChange.Add(row))) }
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
        _chat.update { it.copy(userCard = card) }
        // Only this card: a lookup finishing after another name was clicked is dropped.
        userCardJob = scope.launch {
            userCardLoader.fill(card, channelLogin) { change ->
                _chat.update { s -> s.copy(userCard = s.userCard.updatedFor(card.login, change)) }
            }
        }
    }

    fun dismissUserCard() {
        userCardJob?.cancel()
        userCardJob = null
        _chat.update { it.copy(userCard = null) }
    }

    /**
     * The viewer's own Twitch emotes, for the picker, autocomplete and their own
     * echoed lines. Best-effort and cached in core per channel; reruns when chat
     * sends the emote sets (the fallback for sign-ins without `user:read:emotes`).
     */
    private suspend fun loadUserEmotes() {
        val userId = selfUserId.ifBlank { null }
            ?: runCatching { settingsStore.loadTokens()?.userId }.getOrNull()?.ifBlank { null }
            ?: return
        val emotes = userEmotes.load(userId, _state.value.channel?.id, selfEmoteSets)
        if (emotes == userTwitchEmotes) return
        userTwitchEmotes = emotes
        rebuildEmoteIndicesAndPublish()
    }

    /** Sends [wireText] and echoes [echoText] (the same, except for `/me`, which echoes just its words). */
    private suspend fun sendAndEcho(wireText: String, echoText: String) {
        val replyParent = _chat.value.replyingTo
        chatClient.sendMessage(channelLogin, wireText, replyParent?.id)
        // Optimistic local echo: Twitch never sends our own message back to us,
        // so render it ourselves or the sender never sees what they typed.
        // Echo ONLY what actually went on the wire: outgoingChatBody is the same
        // CRLF-to-space + 500-char clamp buildPrivmsgLine applies, so the sender
        // never sees more than was sent (M8).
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
            userId = selfUserId,
        )
        val echoed = listOf(ChatChange.Add(echo))
        _chat.update { it.withChat(echoed).copy(replyingTo = null) }
    }

    /** Rebuild both emote indices + the picker list from the current source lists and
     *  re-tokenize the visible buffer. Called after channel emotes load and on every
     *  live 7TV delta. Cheap enough to run wholesale: deltas are infrequent and the
     *  buffer is capped at 200. Runs on the chat scope (single-threaded for these fields). */
    private fun rebuildEmoteIndicesAndPublish() {
        // Honor the per-provider toggles and apply 7TV > BTTV > FFZ collision priority,
        // so a disabled provider's emotes never render and 7TV wins name clashes.
        val enabled = enabledThirdPartyProviders()
        val tpChan = prioritizeThirdParty(tpChannelEmotes, enabled)
        val tpGlob = prioritizeThirdParty(tpGlobalEmotes, enabled)
        // Incoming: third-party only (Twitch emotes arrive tagged — never name-match
        // them, or typed sub-emote names mis-render). Self-echo: add first-party Twitch
        // (your own message carries no `emotes=` tag).
        emoteIndex = buildEmoteIndex(tpChan, tpGlob)
        selfEchoIndex = buildEmoteIndex(tpChan, tpGlob, ownTwitchEmotes(twitchChannelEmotes, userTwitchEmotes), twitchGlobalEmotes)
        val picks = buildPickableEmotes(twitchChannelEmotes, tpChan, twitchGlobalEmotes, tpGlob, twitchUser = userTwitchEmotes)
        _chat.update { st ->
            st.copy(
                emotes = picks,
                chatMessages = st.chatMessages.map {
                    it.copy(parsedParts = applyThirdPartyEmotes(it.parsedParts, emoteIndex))
                },
                mentionMessages = st.mentionMessages.map {
                    it.copy(parsedParts = applyThirdPartyEmotes(it.parsedParts, emoteIndex))
                },
            )
        }
    }

    /** Third-party providers currently enabled in settings (Twitch is always on). */
    private fun enabledThirdPartyProviders(): Set<EmoteProvider> {
        val s = settingsStore.settings.value
        return buildSet {
            if (s.show7tvEmotes) add(EmoteProvider.SEVENTV)
            if (s.showBttvEmotes) add(EmoteProvider.BTTV)
            if (s.showFfzEmotes) add(EmoteProvider.FFZ)
        }
    }

    /**
     * Fold a live 7TV EventAPI delta into the channel emote set (core's
     * [applySevenTvDelta], shared with phone and TV), then rebuild. No rebuild when
     * the delta changes nothing.
     */
    private fun applyEmoteDelta(delta: SevenTvEmoteDelta) {
        tpChannelEmotes = applySevenTvDelta(tpChannelEmotes, delta) ?: return
        rebuildEmoteIndicesAndPublish()
    }

    /**
     * The stream to record now: null unless this screen's stream is the one playing.
     * A paused stream, or one another screen has taken over, has no meaningful
     * "where in the broadcast".
     */
    private fun liveHistoryPoint(): StreamInfo? {
        val info = _state.value.streamInfo ?: return null
        if (!playTicket.isCurrent(ticket) || !vlcPlayer.status.value.isPlaying) return null
        return info
    }

    override fun onCleared() {
        // The last point, before the player is stopped below. The writer has its own scope.
        if (sawPlaying) _state.value.streamInfo?.let { historyWriter?.live(it, HISTORY_BEHIND_LIVE_MS) }
        chatClient.disconnect()
        sevenTvEventClient.disconnect()
        // Only when no newer screen has taken the player (a flip or a rail click builds
        // the next stream's view model first), or the new stream would be stopped.
        playTicket.stopIfCurrent(ticket) { vlcPlayer.stop() }
        // Another window may still watch this channel; only the last one to leave forgets it.
        if (claims.release(channelLogin) && isolated) adBlockEngine.forgetChannel(channelLogin)
    }
}

// ---- Channel profile -----------------------------------------------------------

data class ChannelUiState(
    val channel: ChannelInfo? = null,
    val isLive: Boolean = false,
)

class ChannelViewModel(
    private val channelLogin: String,
    private val channelRepository: ChannelRepository,
    private val streamRepository: StreamRepository,
) : DesktopViewModel() {
    private val _state = MutableStateFlow(ChannelUiState())
    val state: StateFlow<ChannelUiState> = _state.asStateFlow()

    init {
        scope.launch {
            val channel = runCatching { channelRepository.getChannel(channelLogin) }.getOrNull()
            val live = runCatching {
                channel?.id?.let { streamRepository.streamsForChannels(listOf(channelLogin)).isNotEmpty() } ?: false
            }.getOrDefault(false)
            _state.update { it.copy(channel = channel, isLive = live) }
        }
    }
}

// ---- Settings -----------------------------------------------------------------

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val isLoggedIn: Boolean = false,
    val loginUsername: String? = null,
    val proxyPort: Int = LocalStreamProxy.PORT,
)

class SettingsViewModel(
    private val settingsStore: DesktopSettingsStore,
    // Tells a running player the audio levelling it should run with now (a strength, or
    // null for off). Both engines apply it live.
    private val onAudioLevellingChange: (AudioLevelling?) -> Unit = {},
    // Tells a running main player the RTX Video settings changed.
    private val onRtxVideoChange: () -> Unit = {},
) : DesktopViewModel() {
    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        scope.launch {
            settingsStore.settings.collect { settings ->
                _state.update {
                    it.copy(
                        settings = settings,
                        // Audit U9: cached session state, no per-emission token decrypt.
                        isLoggedIn = settingsStore.isLoggedIn,
                        loginUsername = settingsStore.sessionLogin,
                    )
                }
            }
        }
    }

    fun setPreferredQuality(quality: StreamQuality) =
        settingsStore.updateSettings { it.copy(preferredQuality = quality.name.lowercase()) }

    fun setAdBlockEnabled(enabled: Boolean) =
        settingsStore.updateSettings { it.copy(adBlockEnabled = enabled) }

    fun setAdBlockStrategy(strategy: AdBlockStrategy) =
        settingsStore.updateSettings { it.copy(adBlockStrategy = strategy.name.lowercase()) }

    fun setProxyUrl(url: String) =
        settingsStore.updateSettings { it.copy(customProxyUrl = url) }

    fun setTheme(key: String) =
        settingsStore.updateSettings { it.copy(theme = key) }

    fun setAnimateEmotes(enabled: Boolean) =
        settingsStore.updateSettings { it.copy(animateEmotes = enabled) }

    fun setChatHistory(enabled: Boolean) =
        settingsStore.updateSettings { it.copy(chatHistory = enabled) }

    fun setLowLatency(enabled: Boolean) =
        settingsStore.updateSettings { it.copy(lowLatencyMode = enabled) }

    fun setMiniPlayerOnLeave(enabled: Boolean) =
        settingsStore.updateSettings { it.copy(miniPlayerOnLeave = enabled) }

    fun setAudioNormalizer(enabled: Boolean) {
        settingsStore.updateSettings { it.copy(audioNormalizer = enabled) }
        onAudioLevellingChange(settingsStore.settings.value.audioLevellingInUse())
    }

    /** The normalizer's strength. Saved even while it is off, for when it is turned on. */
    fun setAudioLevelling(level: AudioLevelling) {
        settingsStore.updateSettings { it.copy(audioLevelling = level) }
        onAudioLevellingChange(settingsStore.settings.value.audioLevellingInUse())
    }

    fun setRtxSuperResolution(on: Boolean) {
        settingsStore.updateSettings { it.copy(rtxSuperResolution = on) }
        onRtxVideoChange()
    }

    fun setRtxHdr(on: Boolean) {
        settingsStore.updateSettings { it.copy(rtxHdr = on) }
        onRtxVideoChange()
    }

    // upscalingMode + playbackBackend are now owned by the in-player gear menu
    // (StreamViewModel/VodPlayerViewModel.setUpscaling/setPlaybackBackend) — single
    // write path, so the old SettingsViewModel setters were removed.

    fun logOut() {
        settingsStore.clearTokens()
    }
}

// ---- Login (desktop OAuth via local browser) ----------------------------------

data class LoginUiState(
    val isAuthenticating: Boolean = false,
    /** Shown while waiting for browser approval. */
    val userCode: String? = null,
    val verificationUri: String? = null,
    /** False when no browser could be launched, so the screen must not claim it opened one. */
    val browserOpened: Boolean = true,
    /** Why the last sign-in failed, for "Copy sign-in details"; null when it has not. */
    val failure: com.puretv.twitch.core.api.SignInOutcome.Failed? = null,
    val error: String? = null,
    val isLoggedIn: Boolean = false,
)

/**
 * SECTION 03.2/10 — drives the desktop Twitch login via the Device Code Grant
 * flow ([DeviceAuth]): requests a device/user code, opens the activate page in
 * the system browser, polls for the token, then persists it through
 * [DesktopSettingsStore]'s encrypted store. No client_secret, no loopback.
 */
class LoginViewModel(
    private val settingsStore: DesktopSettingsStore,
    private val oauthManager: DesktopOAuthManager,
    private val httpClient: HttpClient,
    private val tokenHolder: TokenHolder,
    private val apiClient: TwitchApiClient,
) : DesktopViewModel() {
    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    fun beginLogin() {
        if (_state.value.isAuthenticating) return
        _state.update { it.copy(isAuthenticating = true, error = null, failure = null, userCode = null, verificationUri = null) }

        scope.launch {
            var signInScopes = TwitchConfig.SCOPES
            val outcome = runDeviceSignIn(
                onCode = { device ->
                    // The bare activate page, as on phone and TV (see TwitchConfig.ACTIVATE_URL).
                    // This used to append `?public_code=` to verification_uri, which already
                    // carries a query string, so the pre-fill was malformed and the page often
                    // failed to take the code. The screen copies the code for pasting instead.
                    val opened = oauthManager.openInBrowser(TwitchConfig.ACTIVATE_URL)
                    _state.update { it.copy(userCode = device.userCode, verificationUri = device.verificationUri, browserOpened = opened) }
                },
                // The full scope list, or only the base ones when Twitch refuses one of them; the polls name the same list.
                requestCode = { requestCodeWithScopeFallback(request = { s -> DeviceAuth.requestDeviceCode(httpClient, scopes = s) }, onScopes = { signInScopes = it }) },
                poll = { code -> DeviceAuth.pollOnce(httpClient, code, scopes = signInScopes) },
            )
            when (outcome) {
                is SignInOutcome.Failed -> fail(outcome, outcome.viewerMessage())
                is SignInOutcome.Signed -> onAuthenticated(outcome.token)
            }
        }
    }

    private fun fail(outcome: SignInOutcome.Failed, message: String) {
        _state.update { it.copy(isAuthenticating = false, userCode = null, verificationUri = null, error = message, failure = outcome) }
    }

    private suspend fun onAuthenticated(token: TokenResponse) {
        // ORDERING IS LOAD-BEARING: push the token before the first authed call.
        tokenHolder.update(token.accessToken)
        val expiresAt = System.currentTimeMillis() / 1000 + token.expiresInSeconds
        // Resolve identity BEST-EFFORT first, then persist the session EXACTLY ONCE
        // with whatever identity we got. Two reasons this ordering matters:
        //  1. getUsers() is wrapped in runCatching, so a transient /users failure no
        //     longer throws past saveTokens and silently discards a freshly-minted
        //     access+refresh token (the durability bug this method originally had).
        //  2. saveTokens flips DesktopSettingsStore.loggedInState, which the shell
        //     uses to trigger the followed rail's load. That load needs the user id
        //     (GET /channels/followed). Saving once, AFTER identity is known, means
        //     the single logged-in emission already carries the userId — saving first
        //     with userId=null fired the rail load against a null id (empty rail) and
        //     the later id-bearing save did NOT re-emit (StateFlow dedupes true==true),
        //     so the rail never populated on sign-in.
        // Without a username the session would chat as an anonymous viewer, so a blip is
        // retried, and a lookup that still fails ends the sign-in with the reason rather
        // than saving a half-configured session.
        val me = retryLookup { runCatching { apiClient.getUsers().firstOrNull() }.getOrNull() }
        if (me == null) {
            tokenHolder.update(null)
            fail(SignInOutcome.Failed(SignInProblem.SERVER, twitchMessage = "account lookup failed"), tr(Str.SignInNoAccount))
            return
        }
        settingsStore.saveTokens(
            accessToken = token.accessToken,
            refreshToken = token.refreshToken,
            expiresAtEpochSeconds = expiresAt,
            userId = me.id,
            login = me.login,
        )
        _state.update { it.copy(isAuthenticating = false, userCode = null, isLoggedIn = true) }
    }
}
