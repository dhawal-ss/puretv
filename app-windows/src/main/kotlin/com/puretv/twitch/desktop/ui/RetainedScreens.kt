package com.puretv.twitch.desktop.ui

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import com.puretv.twitch.desktop.ui.theme.StaggerLedger
import org.koin.core.Koin

/**
 * Screen state a window keeps while the viewer moves around it: the top-level pages'
 * view models, scroll positions and entrance ledger.
 *
 * Each page used to own these, so they died with the route. Back from a stream rebuilt
 * Home from scratch: skeletons, a full network reload, the card cascade again and the
 * scroll back at the top. Held here, returning shows the page as it was left; Home
 * refreshes quietly once it is stale (see [HomeViewModel.refreshIfStale]).
 *
 * The view models are made on first visit, so a window that never opens Browse never
 * loads it, and they are released with the window.
 */
@Stable
internal class RetainedScreens(private val koin: Koin) {
    private var home: HomeViewModel? = null
    private var browse: BrowseViewModel? = null

    val homeGrid = LazyGridState()
    val homeStagger = StaggerLedger()
    val browseGrid = LazyGridState()
    val followingGrid = LazyGridState()

    fun home(): HomeViewModel = home ?: koin.get<HomeViewModel>().also { home = it }

    fun browse(): BrowseViewModel = browse ?: koin.get<BrowseViewModel>().also { browse = it }

    fun dispose() {
        home?.dispose()
        browse?.dispose()
        home = null
        browse = null
    }
}

@Composable
internal fun rememberRetainedScreens(koin: Koin): RetainedScreens {
    val screens = remember { RetainedScreens(koin) }
    DisposableEffect(screens) { onDispose { screens.dispose() } }
    return screens
}
