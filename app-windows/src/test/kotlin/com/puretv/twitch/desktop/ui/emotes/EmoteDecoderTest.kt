package com.puretv.twitch.desktop.ui.emotes

import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.metadata.IIOMetadataNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EmoteDecoderTest {
    // Standard 1x1 transparent PNG (single frame).
    private val onePxPng: ByteArray = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAAC0lEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=="
    )

    /** An animated GIF of [frames] frames, [size] px square, each asking for [delayCs] hundredths of a second. */
    private fun gif(frames: Int, size: Int, delayCs: Int): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName("gif").next()
        val out = ByteArrayOutputStream()
        ImageIO.createImageOutputStream(out).use { stream ->
            writer.output = stream
            writer.prepareWriteSequence(null)
            repeat(frames) { i ->
                val image = BufferedImage(size, size, BufferedImage.TYPE_INT_RGB)
                image.createGraphics().apply {
                    color = if (i % 2 == 0) Color.RED else Color.BLUE
                    fillRect(0, 0, size, size)
                    dispose()
                }
                val metadata = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(image), null)
                val format = metadata.nativeMetadataFormatName
                val root = metadata.getAsTree(format) as IIOMetadataNode
                val control = (0 until root.length).map { root.item(it) }
                    .firstOrNull { it.nodeName == "GraphicControlExtension" } as IIOMetadataNode?
                    ?: IIOMetadataNode("GraphicControlExtension").also { root.appendChild(it) }
                control.setAttribute("disposalMethod", "none")
                control.setAttribute("userInputFlag", "FALSE")
                control.setAttribute("transparentColorFlag", "FALSE")
                control.setAttribute("transparentColorIndex", "0")
                control.setAttribute("delayTime", delayCs.toString())
                metadata.setFromTree(format, root)
                writer.writeToSequence(IIOImage(image, null, metadata), null)
            }
            writer.endWriteSequence()
        }
        writer.dispose()
        return out.toByteArray()
    }

    @Test fun singleFrameImageDecodesToNull() {
        assertNull(decodeAnimatedFrames(onePxPng))
    }

    @Test fun garbageBytesDecodeToNullNotThrow() {
        assertNull(decodeAnimatedFrames(byteArrayOf(1, 2, 3, 4)))
    }

    @Test fun onlyGifAndWebpCountAsAnimatable() {
        assertFalse(isAnimatableFormat(onePxPng))
        assertTrue(isAnimatableFormat("GIF89a".toByteArray()))
        assertTrue(isAnimatableFormat("RIFF\u0000\u0000\u0000\u0000WEBPVP8X".toByteArray()))
        assertFalse(isAnimatableFormat("RIFF\u0000\u0000\u0000\u0000WAVE".toByteArray()))
    }

    @Test fun animatedGifDecodesEveryFrameAtBrowserSpeed() {
        val frames = assertNotNull(decodeAnimatedFrames(gif(frames = 4, size = 32, delayCs = 0)))
        assertEquals(4, frames.frames.size)
        // A GIF asking for no delay plays at 100 ms a frame, as in a browser.
        assertEquals(listOf(100, 100, 100, 100), frames.durationsMs)
    }

    @Test fun bigFramesAreScaledDownButKeepTheirOwnSize() {
        val frames = assertNotNull(decodeAnimatedFrames(gif(frames = 2, size = 200, delayCs = 5)))
        assertEquals(MAX_FRAME_HEIGHT, frames.frames[0].height)
        assertEquals(MAX_FRAME_HEIGHT, frames.frames[0].width)
        assertEquals(200, frames.width)
        assertEquals(200, frames.height)
        assertEquals(2L * MAX_FRAME_HEIGHT * MAX_FRAME_HEIGHT * 4, frames.byteSize)
    }

    @Test fun aLoopOverBudgetIsThinnedNotCutShort() {
        val frameBytes = 16L * 16 * 4
        val frames = assertNotNull(decodeAnimatedFrames(gif(frames = 40, size = 16, delayCs = 5), byteBudget = frameBytes * 10))
        assertEquals(10, frames.frames.size)
        // Every fourth frame, each shown for the four it stands for: still the full 2 s loop.
        assertEquals(List(10) { 200 }, frames.durationsMs)
    }

    @Test fun planKeepsEveryFrameWithinBudget() {
        val plan = planFrames(listOf(40, 40, 40), frameBytes = 10, byteBudget = 30)
        assertEquals(listOf(0, 1, 2), plan.keep)
        assertEquals(listOf(40, 40, 40), plan.durationsMs)
    }

    @Test fun planMergesTheDurationsOfDroppedFrames() {
        val plan = planFrames(listOf(10, 20, 30, 40, 50), frameBytes = 1, byteBudget = 2)
        assertEquals(listOf(0, 3), plan.keep)
        // 10 ms counts as 100 ms before merging.
        assertEquals(listOf(100 + 20 + 30, 40 + 50), plan.durationsMs)
    }
}
