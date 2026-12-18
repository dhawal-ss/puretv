package com.puretv.twitch.desktop.platform

/**
 * Whether PureTV runs inside a Flatpak sandbox. Flatpak sets `FLATPAK_ID` for every app it
 * starts. Two things that only make sense for a copy installed by the .deb or the Windows
 * installer are switched off there: the in-app updater (the Flatpak is updated by the
 * software centre, and the release page's installers are not for it) and start at login
 * (an autostart file written inside the sandbox is never read; a portal request would be
 * needed, which PureTV does not make yet).
 */
object Sandbox {
    val isFlatpak: Boolean get() = isFlatpak(System.getenv())

    internal fun isFlatpak(env: Map<String, String>): Boolean = !env["FLATPAK_ID"].isNullOrBlank()
}
