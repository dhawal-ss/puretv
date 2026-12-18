package com.puretv.twitch.desktop.platform

/**
 * Overlay and capture software that injects a DLL into every program that draws with
 * Direct3D, OpenGL or Vulkan: the NVIDIA overlay (Alt+Z, Instant Replay), Discord's and
 * Steam's overlays, the Xbox Game Bar, RivaTuner and MSI Afterburner, OBS's game capture,
 * Overwolf, ReShade. A hook sits on the presenting call of every swap chain the program
 * has, and PureTV has several: the window's own, one per libVLC or mpv video, and the
 * controls window over it. Most people never notice. When something is off (a flicker, a
 * stall, a frozen window), knowing which hooks are loaded is the first thing to look at, so
 * Settings and the diagnostics report list them.
 *
 * [classify] is pure; [loaded] asks Windows which DLLs this process holds.
 */
object OverlayHooks {
    /** A product that hooks in, with the DLL names (lower case) that give it away. */
    enum class Overlay(val label: String, internal val modules: List<String>) {
        NVIDIA("NVIDIA overlay", listOf("nvspcap64.dll", "nvspcap.dll", "nvcamera64.dll", "nvcamera.dll")),
        DISCORD("Discord overlay", listOf("discordhook64.dll", "discordhook.dll", "discord_hook.dll")),
        STEAM("Steam overlay", listOf("gameoverlayrenderer64.dll", "gameoverlayrenderer.dll")),
        XBOX("Xbox Game Bar", listOf("gamebarpresencewriter.dll", "gamebar.dll", "xboxgipsvc.dll", "gamebarftserver.dll")),
        RTSS("RivaTuner / MSI Afterburner", listOf("rtsshooks64.dll", "rtsshooks.dll", "rtss64.dll")),
        OBS("OBS game capture", listOf("graphics-hook64.dll", "graphics-hook32.dll")),
        OVERWOLF("Overwolf", listOf("owclient.dll", "owhook64.dll", "owhook.dll", "overwolf.dll")),
        RESHADE("ReShade", listOf("reshade64.dll", "reshade.dll", "reshade32.dll")),
        MEDAL("Medal / game recorder", listOf("medal-hook64.dll", "medalhook64.dll")),
        ;
    }

    /** The overlays among [moduleNames] (file names or paths, any case), in a fixed order. */
    fun classify(moduleNames: Collection<String>): List<Overlay> {
        val names = moduleNames.mapTo(HashSet()) { it.substringAfterLast('\\').substringAfterLast('/').lowercase() }
        return Overlay.entries.filter { overlay -> overlay.modules.any { it in names } }
    }

    /** "NVIDIA overlay, Steam overlay", or "none". */
    fun describe(overlays: Collection<Overlay>): String =
        if (overlays.isEmpty()) "none" else overlays.joinToString(", ") { it.label }

    @Volatile private var cached: List<Overlay>? = null

    /**
     * The overlays hooked into this process right now. The hooks are added when the first
     * swap chain is made and stay, so the answer is read once the window is up, and again
     * on request ([refresh]). Empty off Windows or when the list cannot be read.
     */
    fun loaded(refresh: Boolean = false): List<Overlay> {
        if (!refresh) cached?.let { return it }
        val found = if (HostOs.current == HostOs.WINDOWS) classify(processModuleNames()) else emptyList()
        cached = found
        return found
    }

    /** File names of every module this process has loaded; empty on any failure. */
    internal fun processModuleNames(): List<String> = runCatching {
        val psapi = com.sun.jna.platform.win32.Psapi.INSTANCE
        val kernel = com.sun.jna.platform.win32.Kernel32.INSTANCE
        val process = kernel.GetCurrentProcess()
        val handles = arrayOfNulls<com.sun.jna.platform.win32.WinDef.HMODULE>(2048)
        val needed = com.sun.jna.ptr.IntByReference()
        // EnumProcessModules fills the array of module handles; its second size is in bytes.
        if (!psapi.EnumProcessModules(process, handles, handles.size * com.sun.jna.Native.POINTER_SIZE, needed)) {
            return@runCatching emptyList()
        }
        val count = minOf(handles.size, needed.value / com.sun.jna.Native.POINTER_SIZE)
        val buffer = com.sun.jna.Memory(2048)
        (0 until count).mapNotNull { index ->
            val module = handles[index] ?: return@mapNotNull null
            val length = psapi.GetModuleFileNameEx(process, module, buffer, 1024)
            if (length > 0) buffer.getWideString(0) else null
        }
    }.getOrDefault(emptyList())
}
