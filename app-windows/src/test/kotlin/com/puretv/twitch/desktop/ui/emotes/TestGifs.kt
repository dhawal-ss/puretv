package com.puretv.twitch.desktop.ui.emotes

import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.metadata.IIOMetadataNode

/**
 * An animated GIF of [frames] frames, [size] px square, alternating red and blue, each
 * asking for [delayCs] hundredths of a second.
 */
internal fun testGif(frames: Int, size: Int, delayCs: Int): ByteArray {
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
