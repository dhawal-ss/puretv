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

    private val animated = "https://cdn.7tv.app/emote/01ABC/3x.webp"
    private val still = "https://cdn.7tv.app/emote/01ABC/3x_static.webp"

    @Test
    fun animatedEmotesPlayWhereWebpCan() {
        assertEquals(animated, emoteImageUrl(animated, still, animate = true, animatedWebp = true))
    }

    @Test
    fun animationOffLoadsTheStill() {
        assertEquals(still, emoteImageUrl(animated, still, animate = false, animatedWebp = true))
    }

    @Test
    fun olderAndroidGetsSevenTvsGif() {
        assertEquals("https://cdn.7tv.app/emote/01ABC/3x.gif", emoteImageUrl(animated, still, animate = true, animatedWebp = false))
    }

    @Test
    fun olderAndroidGetsAStillForOtherAnimatedWebp() {
        val webp = "https://cdn.example/emote/9/3x.webp"
        assertEquals("s.png", emoteImageUrl(webp, "s.png", animate = true, animatedWebp = false))
        val gif = "https://cdn.example/emote/9/3x.gif"
        assertEquals(gif, emoteImageUrl(gif, "s.png", animate = true, animatedWebp = false))
    }

    @Test
    fun emotesWithNoStillAreLeftAlone() {
        // 7TV's still emotes are WebP too, and have no separate still.
        val stillEmote = "https://cdn.7tv.app/emote/01DEF/3x.webp"
        assertEquals(stillEmote, emoteImageUrl(stillEmote, null, animate = false, animatedWebp = false))
        val twitch = "https://static-cdn.jtvnw.net/emoticons/v2/25/default/dark/2.0"
        assertEquals(twitch, emoteImageUrl(twitch, null, animate = true, animatedWebp = false))
    }

    @Test
    fun stillsAreRememberedByUrl() {
        EmoteStills.record("https://x/a.webp", "https://x/a_static.webp")
        EmoteStills.record("https://x/b.webp", null)
        assertEquals("https://x/a_static.webp", EmoteStills.of("https://x/a.webp"))
        assertEquals(null, EmoteStills.of("https://x/b.webp"))
    }
}
