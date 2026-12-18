package com.puretv.twitch.desktop.platform

import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr

/**
 * How the interface itself is drawn (Skia's graphics backend). Automatic lets Skia pick,
 * which on Windows is Direct3D 12. When overlay or capture software misbehaves with that
 * (a flicker, a frozen window, a stall every few seconds), OpenGL or software drawing
 * stays out of its way, at some cost in smoothness. Read once at start, so a change
 * applies after a restart.
 */
enum class RenderChoice(val key: String, private val labelKey: Str, internal val skiko: String?) {
    AUTO("auto", Str.CompatAuto, null),
    DIRECT3D("d3d", Str.CompatRenderDirect3D, "DIRECT3D"),
    OPENGL("gl", Str.CompatRenderOpenGl, "OPENGL"),
    SOFTWARE("software", Str.CompatRenderSoftware, "SOFTWARE"),
    ;

    val label: String get() = tr(labelKey)

    companion object {
        /** Anything unknown (or missing) is [AUTO]. */
        fun parse(raw: String?): RenderChoice = entries.firstOrNull { it.key == raw } ?: AUTO

        /**
         * Makes Skia use [choice], before any Compose window exists. A value already set
         * from outside (the `skiko.renderApi` property or `SKIKO_RENDER_API`) wins, so a
         * support run can still force one. Returns what is in force, or null for Skia's own pick.
         */
        fun applyAtStart(choice: RenderChoice, env: Map<String, String> = System.getenv()): String? {
            val outside = System.getProperty(PROPERTY)?.takeIf { it.isNotBlank() } ?: env[ENV]?.takeIf { it.isNotBlank() }
            if (outside != null) return outside
            val wanted = choice.skiko ?: return null
            System.setProperty(PROPERTY, wanted)
            return wanted
        }

        private const val PROPERTY = "skiko.renderApi"
        private const val ENV = "SKIKO_RENDER_API"
    }
}

/**
 * Which video output libVLC and mpv use for the picture. Automatic is the fast path
 * (Direct3D 11 with flip-model presentation). Compatible asks VLC for Direct3D 9 and mpv for
 * plain, non-flip presentation: slower paths that capture and overlay software
 * (the NVIDIA overlay, game recorders) hook more reliably. Applies after a restart.
 */
enum class VideoOutputChoice(val key: String, private val labelKey: Str) {
    AUTO("auto", Str.CompatAuto),
    COMPATIBLE("compatible", Str.CompatVideoCompatible),
    ;

    val label: String get() = tr(labelKey)

    /**
     * libVLC arguments for this choice. None when RTX Video is in use, which needs Direct3D 11
     * (its arguments are Direct3D 11 options), and none off Windows, where the output names differ.
     */
    fun vlcArgs(rtxInUse: Boolean, os: HostOs = HostOs.current): List<String> =
        if (this == COMPATIBLE && !rtxInUse && os == HostOs.WINDOWS) listOf("--vout=direct3d9") else emptyList()

    /** mpv options, as name/value pairs. */
    fun mpvOptions(os: HostOs = HostOs.current): List<Pair<String, String>> =
        if (this == COMPATIBLE && os == HostOs.WINDOWS) listOf("d3d11-flip" to "no") else emptyList()

    companion object {
        fun parse(raw: String?): VideoOutputChoice = entries.firstOrNull { it.key == raw } ?: AUTO
    }
}
