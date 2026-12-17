package com.puretv.twitch.desktop.platform

import java.awt.Desktop
import java.awt.desktop.AppReopenedListener
import javax.swing.SwingUtilities

/**
 * macOS application events. Cmd+Q and the Dock's Quit would otherwise end the JVM
 * directly; they go through [onQuit] instead, the same quit the tray uses, so players are
 * released and the stores flushed. A click on the Dock icon while PureTV has no window
 * showing (it was started at login into the menu bar) calls [onReopen]. No-op elsewhere.
 */
object MacAppEvents {
    fun install(onQuit: () -> Unit, onReopen: () -> Unit) {
        if (HostOs.current != HostOs.MACOS || !Desktop.isDesktopSupported()) return
        val desktop = Desktop.getDesktop()
        runCatching {
            if (desktop.isSupported(Desktop.Action.APP_QUIT_HANDLER)) {
                // The response is deliberately left unanswered: cancelQuit() would tell macOS
                // PureTV refused (aborting a logout or restart), and performQuit() would end the
                // JVM before the stores are flushed. onQuit ends the process itself, which is
                // what macOS waits for.
                desktop.setQuitHandler { _, _ -> SwingUtilities.invokeLater(onQuit) }
            }
        }
        runCatching {
            if (desktop.isSupported(Desktop.Action.APP_EVENT_REOPENED)) {
                desktop.addAppEventListener(AppReopenedListener { onReopen() })
            }
        }
    }

    /**
     * puretv:// links. macOS does not pass a clicked link as an argument: it starts PureTV
     * if needed and sends the link as an event instead. [onLink] gets the link as text,
     * for the same handling as a second launch's (parsed again, nothing else acted on).
     * Installed early in main: macOS holds a link that arrives before there is a handler,
     * so one that started the app is not lost. No-op elsewhere, where links arrive as
     * launch arguments (see LaunchArgs).
     */
    fun installLinkHandler(onLink: (String) -> Unit) {
        if (HostOs.current != HostOs.MACOS || !Desktop.isDesktopSupported()) return
        runCatching {
            val desktop = Desktop.getDesktop()
            if (desktop.isSupported(Desktop.Action.APP_OPEN_URI)) {
                desktop.setOpenURIHandler { event -> onLink(event.uri.toString()) }
            }
        }
    }
}
