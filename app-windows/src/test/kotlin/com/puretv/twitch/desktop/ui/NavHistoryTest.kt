package com.puretv.twitch.desktop.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NavHistoryTest {
    private val home = NavEntry(Route.Top, Destination.HOME)
    private val browse = NavEntry(Route.Top, Destination.BROWSE)
    private val category = NavEntry(Route.Category("1", "Chess"), Destination.BROWSE)
    private val channel = NavEntry(Route.Channel("a"), Destination.BROWSE)
    private val stream = NavEntry(Route.Stream("a"), Destination.BROWSE)

    @Test fun backReturnsWhereTheViewerCameFrom() {
        val h = NavHistory(home)
        h.navigate(browse); h.navigate(category); h.navigate(channel)
        assertTrue(h.back())
        // Category, Channel, Back keeps the category (it used to go Home).
        assertEquals(category, h.current)
        assertTrue(h.back()); assertEquals(browse, h.current)
        assertTrue(h.back()); assertEquals(home, h.current)
        assertFalse(h.back())
        assertEquals(home, h.current)
    }

    @Test fun aStreamOpenedFromHomeTakesOneBack() {
        val h = NavHistory(home)
        h.navigate(NavEntry(Route.Stream("a"), Destination.HOME))
        h.back()
        assertEquals(home, h.current)
    }

    @Test fun forwardUndoesBackUntilTheViewerGoesSomewhereNew() {
        val h = NavHistory(home)
        h.navigate(category); h.navigate(channel)
        h.back(); h.back()
        assertTrue(h.canGoForward)
        assertTrue(h.forward()); assertEquals(category, h.current)
        assertTrue(h.forward()); assertEquals(channel, h.current)
        assertFalse(h.forward())

        h.back()
        h.navigate(stream)
        assertFalse(h.canGoForward, "a new place drops the forward history")
        h.back(); assertEquals(category, h.current)
    }

    @Test fun replaceSwapsInPlaceWithoutAnEntry() {
        val h = NavHistory(home)
        h.navigate(stream)
        // Flipping channels, or a live follow picked from the rail while watching.
        h.replace(NavEntry(Route.Stream("b"), Destination.BROWSE))
        h.replace(NavEntry(Route.Stream("c"), Destination.BROWSE))
        assertEquals(Route.Stream("c"), h.current.route)
        h.back()
        assertEquals(home, h.current)
    }

    @Test fun goingWhereYouAreAddsNothing() {
        val h = NavHistory(home)
        h.navigate(home)
        assertFalse(h.canGoBack)
    }

    @Test fun theOldestPlacesDropOffPastTheLimit() {
        val h = NavHistory(0, limit = 3)
        for (i in 1..10) h.navigate(i)
        var steps = 0
        while (h.back()) steps++
        assertEquals(3, steps)
        assertEquals(7, h.current)
    }
}
