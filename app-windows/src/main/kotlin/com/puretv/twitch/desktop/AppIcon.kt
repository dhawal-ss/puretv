package com.puretv.twitch.desktop

import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

/**
 * The window icon: the PureTV circle, the same artwork as the installers' icons
 * (packaging/icon.icns and icon.png, resources/icon.ico).
 */
fun createAppIcon(): BitmapPainter = loadIcon("app-icon.png")

/**
 * The tray icon: the "P" with its play button, without the "tv", which can't be
 * read at tray size (16 to 24 pixels on Windows).
 */
fun createTrayIcon(): BitmapPainter = loadIcon("tray-icon.png")

private fun loadIcon(name: String): BitmapPainter {
    val image = runCatching {
        Thread.currentThread().contextClassLoader.getResourceAsStream(name)!!.use { ImageIO.read(it) }
    }.getOrNull() ?: BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB)
    return BitmapPainter(image.toComposeImageBitmap())
}
