package com.puretv.twitch.android.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EmotePrefetchTest {
    @Test
    fun newestFirstAndEachUrlOnce() {
        val order = PrefetchOrder()
        listOf("a", "b", "a", "c").forEach(order::offer)
        assertEquals(listOf("c", "b", "a"), generateSequence { order.next() }.toList())
        order.offer("b")
        assertNull(order.next())
    }

    @Test
    fun theOldestWaitingAreDroppedAndCanComeBack() {
        val order = PrefetchOrder(maxPending = 2)
        listOf("a", "b", "c").forEach(order::offer)
        assertEquals(listOf("c", "b"), generateSequence { order.next() }.toList())
        order.offer("a")
        assertEquals("a", order.next())
    }

    @Test
    fun forgettingKeepsWhatIsStillWaiting() {
        val order = PrefetchOrder(maxRemembered = 2)
        listOf("a", "b").forEach(order::offer)
        order.next()
        order.offer("c") // forgets everything but "a", still waiting
        order.offer("a")
        assertEquals(listOf("c", "a"), generateSequence { order.next() }.toList())
    }

    @Test
    fun sevenTvAnimatedEmotesFallBackWhereWebpCannotPlay() {
        val url = "https://cdn.7tv.app/emote/01ABC/3x.webp"
        assertEquals(url, emoteImageUrl(url, animate = true, animatedWebp = true))
        assertEquals("https://cdn.7tv.app/emote/01ABC/3x.gif", emoteImageUrl(url, animate = true, animatedWebp = false))
        assertEquals("https://cdn.7tv.app/emote/01ABC/3x_static.png", emoteImageUrl(url, animate = false, animatedWebp = true))
    }

    @Test
    fun otherEmotesAreLeftAlone() {
        val stillSevenTv = "https://cdn.7tv.app/emote/01ABC/3x.png"
        val twitch = "https://static-cdn.jtvnw.net/emoticons/v2/25/default/dark/2.0"
        assertEquals(stillSevenTv, emoteImageUrl(stillSevenTv, animate = false, animatedWebp = false))
        assertEquals(twitch, emoteImageUrl(twitch, animate = true, animatedWebp = false))
    }
}
