package com.puretv.twitch.tv.ui

import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.CompositionLocalProvider
import com.puretv.twitch.tv.ui.theme.LocalReducedMotion
import com.puretv.twitch.tv.ui.theme.PureTvTvMotion
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import com.puretv.twitch.core.playback.FlipOrigin
import com.puretv.twitch.tv.ui.screens.TvVodScreen
import com.puretv.twitch.tv.ui.screens.TvLinkScreen
import com.puretv.twitch.tv.ui.screens.TvHistoryScreen
import com.puretv.twitch.core.link.OpenTarget
import com.puretv.twitch.core.vod.VodFormat
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import org.koin.compose.koinInject
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.puretv.twitch.tv.ui.screens.TvBrowseScreen
import com.puretv.twitch.tv.ui.screens.TvCategoryScreen
import com.puretv.twitch.tv.ui.screens.TvChannelScreen
import com.puretv.twitch.tv.ui.screens.TvFollowingScreen
import com.puretv.twitch.tv.ui.screens.TvHomeScreen
import com.puretv.twitch.tv.ui.screens.TvLoginScreen
import com.puretv.twitch.tv.ui.screens.TvSearchScreen
import com.puretv.twitch.tv.ui.screens.TvSettingsScreen
import com.puretv.twitch.tv.ui.screens.TvStreamScreen

/**
 * SECTION 07.2 — TV route table. Mirrors the phone app's [Routes] one-for-one
 * (so `core` repositories/ViewModID parametrization patterns line up) but
 * hosts purpose-built TV composables — see Section 12.2: app-tv shares no UI
 * with app-android.
 *
 *   TvHomeScreen     → Nav rail (Live/Following/Categories/Search/Settings) + content rows
 *   TvFollowingScreen → Following's own destination: live follows in a card
 *                        grid, everyone else in a focusable row list, its own
 *                        copy of the nav rail (same LEFT-to-rail behaviour as Home)
 *   TvBrowseScreen   → Category/game grid, D-pad navigable
 *   TvSearchScreen   → On-screen-keyboard-driven search
 *   TvStreamScreen   → Immersive fullscreen player + auto-hide controls + chat overlay
 *   TvChannelScreen  → Channel profile + watch CTA
 *   TvSettingsScreen → Quality / ad-block / proxy / account, focusable rows
 *   TvLoginScreen    → OAuth entry point (same PKCE flow + redirect scheme as phone)
 */
object Routes {
    const val HOME = "home"
    const val FOLLOWING = "following"
    const val BROWSE = "browse"
    const val SEARCH = "search"
    const val SETTINGS = "settings"
    const val LOGIN = "login"
    const val STREAM = "stream/{channelLogin}"
    const val CHANNEL = "channel/{channelLogin}"
    const val CATEGORY = "category/{gameId}?name={name}"
    const val VOD = "vod/{vodId}?login={login}&title={title}&thumb={thumb}&at={at}"
    const val CLIP = "clip/{slug}?login={login}&title={title}&thumb={thumb}"
    const val LINK = "link?url={url}"
    const val HISTORY = "history"

    fun stream(channelLogin: String) = "stream/${Uri.encode(channelLogin)}"
    fun channel(channelLogin: String) = "channel/${Uri.encode(channelLogin)}"

    /**
     * A category. [name] is optional: it titles the screen when nothing in the
     * category is live (the title otherwise comes from the first live stream).
     * Names carry spaces, colons and ampersands, so it is encoded.
     */
    fun category(gameId: String, name: String = "") =
        if (name.isBlank()) "category/$gameId" else "category/$gameId?name=${Uri.encode(name)}"

    /** A past broadcast. Titles carry spaces, slashes and ampersands, so every value is encoded. */
    fun vod(launch: VodLaunch) =
        "vod/${Uri.encode(launch.vodId)}?login=${Uri.encode(launch.channelLogin)}" +
            "&title=${Uri.encode(launch.title)}&thumb=${Uri.encode(launch.thumbnailUrl)}" +
            (launch.startAtMs?.let { "&at=$it" } ?: "")

    /** A clip, played by the VOD player in clip mode. The details only fill the screen until the clip loads. */
    fun clip(launch: VodLaunch) =
        "clip/${Uri.encode(launch.clipSlug.orEmpty())}?login=${Uri.encode(launch.channelLogin)}" +
            "&title=${Uri.encode(launch.title)}&thumb=${Uri.encode(launch.thumbnailUrl)}"

    /** A twitch.tv or puretv:// link from another app, looked up by [TvLinkScreen]. */
    fun link(url: String) = "link?url=${Uri.encode(url)}"
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun PureTvTvNavHost(
    navController: NavHostController = rememberNavController(),
    /** A route asked for from outside the app (a link), opened once and cleared. */
    pendingOpen: MutableStateFlow<String?>? = null,
) {
    val flipOrigin = koinInject<FlipOrigin>()
    val reduced = LocalReducedMotion.current
    // One short fade for every screen change. The library default on TV is a 700 ms
    // fade, which reads as the app stalling; the remote's focus ring carries direction.
    CompositionLocalProvider(LocalBringIntoViewSpec provides PureTvTvMotion.PageScroll) {
        NavHost(
            navController = navController,
            startDestination = Routes.HOME,
            enterTransition = { PureTvTvMotion.screenEnter(reduced) },
            exitTransition = { PureTvTvMotion.screenExit(reduced) },
            popEnterTransition = { PureTvTvMotion.screenEnter(reduced) },
            popExitTransition = { PureTvTvMotion.screenExit(reduced) },
        ) {
            composable(Routes.HOME) {
                TvHomeScreen(
                    onOpenStream = { navController.navigate(Routes.stream(it)) },
                    onOpenChannel = { navController.navigate(Routes.channel(it)) },
                    onOpenVod = { navController.navigate(Routes.vod(it)) },
                    onOpenFollowing = { navController.navigate(Routes.FOLLOWING) },
                    onOpenBrowse = { navController.navigate(Routes.BROWSE) },
                    onOpenSearch = { navController.navigate(Routes.SEARCH) },
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                    onOpenHistory = { navController.navigate(Routes.HISTORY) },
                    onOpenLogin = { navController.navigate(Routes.LOGIN) },
                )
            }
            composable(Routes.FOLLOWING) {
                TvFollowingScreen(
                    onOpenChannel = { navController.navigate(Routes.channel(it)) },
                    onOpenHome = navController::popBackStack,
                    onOpenBrowse = { navController.navigate(Routes.BROWSE) },
                    onOpenSearch = { navController.navigate(Routes.SEARCH) },
                    onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                    onOpenHistory = { navController.navigate(Routes.HISTORY) },
                    onOpenLogin = { navController.navigate(Routes.LOGIN) },
                )
            }
            composable(Routes.BROWSE) {
                TvBrowseScreen(
                    onOpenCategory = { id, name -> navController.navigate(Routes.category(id, name)) },
                    onBack = navController::popBackStack,
                )
            }
            composable(
                Routes.CATEGORY,
                arguments = listOf(
                    navArgument("gameId") { type = NavType.StringType },
                    navArgument("name") { type = NavType.StringType; defaultValue = "" },
                ),
            ) { backStackEntry ->
                val gameId = backStackEntry.arguments?.getString("gameId").orEmpty()
                TvCategoryScreen(
                    gameId = gameId,
                    gameName = backStackEntry.arguments?.getString("name").orEmpty(),
                    onOpenStream = { navController.navigate(Routes.stream(it)) },
                    onBack = navController::popBackStack,
                )
            }
            composable(Routes.SEARCH) {
                TvSearchScreen(
                    onOpenChannel = { navController.navigate(Routes.channel(it)) },
                    onOpenCategory = { id, name -> navController.navigate(Routes.category(id, name)) },
                    onBack = navController::popBackStack,
                )
            }
            composable(Routes.HISTORY) {
                TvHistoryScreen(
                    onOpen = { target -> target.route()?.let { navController.navigate(it) } },
                    onBack = navController::popBackStack,
                )
            }
            composable(Routes.SETTINGS) {
                TvSettingsScreen(onBack = navController::popBackStack)
            }
            composable(Routes.LOGIN) {
                TvLoginScreen(onLoggedIn = { navController.popBackStack() }, onBack = navController::popBackStack)
            }
            composable(Routes.STREAM) { backStackEntry ->
                val channelLogin = backStackEntry.arguments?.getString("channelLogin").orEmpty()
                TvStreamScreen(
                    channelLogin = channelLogin,
                    onBack = navController::popBackStack,
                    // The sleep timer ran out: back to Home, not to whichever screen opened the stream.
                    onSleepExpired = {
                        if (!navController.popBackStack(Routes.HOME, inclusive = false)) {
                            navController.navigate(Routes.HOME) { popUpTo(0) }
                        }
                    },
                )
            }
            composable(Routes.CHANNEL) { backStackEntry ->
                val channelLogin = backStackEntry.arguments?.getString("channelLogin").orEmpty()
                TvChannelScreen(
                    channelLogin = channelLogin,
                    onWatch = {
                        // A channel page is not a row: flips use the live follows, not an older row.
                        flipOrigin.record(emptyList())
                        navController.navigate(Routes.stream(channelLogin))
                    },
                    onOpenVod = { navController.navigate(Routes.vod(it)) },
                    onOpenClip = { navController.navigate(Routes.clip(VodLaunch.forClip(it))) },
                    onBack = navController::popBackStack,
                )
            }
            composable(
                Routes.VOD,
                arguments = listOf(
                    navArgument("vodId") { type = NavType.StringType },
                    navArgument("login") { type = NavType.StringType; defaultValue = "" },
                    navArgument("title") { type = NavType.StringType; defaultValue = "" },
                    navArgument("thumb") { type = NavType.StringType; defaultValue = "" },
                    navArgument("at") { type = NavType.LongType; defaultValue = -1L },
                ),
            ) { backStackEntry ->
                val args = backStackEntry.arguments
                val launch = VodLaunch(
                    vodId = args?.getString("vodId").orEmpty(),
                    channelLogin = args?.getString("login").orEmpty(),
                    title = args?.getString("title").orEmpty(),
                    thumbnailUrl = args?.getString("thumb").orEmpty(),
                    startAtMs = args?.getLong("at")?.takeIf { it >= 0 },
                )
                TvVodScreen(launch = launch, onBack = navController::popBackStack, onOpenVod = { navController.navigate(Routes.vod(it)) })
            }
            composable(
                Routes.CLIP,
                arguments = listOf(
                    navArgument("slug") { type = NavType.StringType },
                    navArgument("login") { type = NavType.StringType; defaultValue = "" },
                    navArgument("title") { type = NavType.StringType; defaultValue = "" },
                    navArgument("thumb") { type = NavType.StringType; defaultValue = "" },
                ),
            ) { backStackEntry ->
                val args = backStackEntry.arguments
                val launch = VodLaunch(
                    vodId = "",
                    channelLogin = args?.getString("login").orEmpty(),
                    title = args?.getString("title").orEmpty(),
                    thumbnailUrl = args?.getString("thumb").orEmpty(),
                    clipSlug = args?.getString("slug").orEmpty(),
                )
                // Watch full video opens the broadcast on top, so BACK returns to the clip.
                TvVodScreen(launch = launch, onBack = navController::popBackStack, onOpenVod = { navController.navigate(Routes.vod(it)) })
            }
            composable(
                Routes.LINK,
                arguments = listOf(navArgument("url") { type = NavType.StringType; defaultValue = "" }),
            ) { backStackEntry ->
                TvLinkScreen(
                    url = backStackEntry.arguments?.getString("url").orEmpty(),
                    onOpen = { navController.openInsteadOf(Routes.LINK, it) },
                    onBack = navController::popBackStack,
                )
            }
        }
    }
    // Consumed once the graph exists, so a link that started the app opens over Home.
    LaunchedEffect(pendingOpen) {
        pendingOpen?.filterNotNull()?.collect { route ->
            pendingOpen.value = null
            runCatching { navController.navigate(route) }
        }
    }
}

/** The route that shows [this] target. Null for [OpenTarget.Unavailable], which has no screen. */
internal fun OpenTarget.route(): String? = when (this) {
    is OpenTarget.Stream -> Routes.stream(login)
    is OpenTarget.Channel -> Routes.channel(login)
    is OpenTarget.Vod -> Routes.vod(
        VodLaunch(
            vodId = video.id,
            channelLogin = video.userLogin,
            title = video.title,
            thumbnailUrl = VodFormat.thumbnail(video.thumbnailUrl),
            startAtMs = startSeconds * 1000,
        ),
    )
    // Clips play in the VOD player, in its clip mode.
    is OpenTarget.Clip -> Routes.clip(VodLaunch.forClip(clip))
    is OpenTarget.Unavailable -> null
}

/** Opens [target] in place of the [placeholder] screen that looked it up, so BACK skips it. */
private fun NavHostController.openInsteadOf(placeholder: String, target: OpenTarget) {
    val route = target.route() ?: return
    navigate(route) { popUpTo(placeholder) { inclusive = true } }
}
