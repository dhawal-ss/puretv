package com.puretv.twitch.desktop.player

import com.puretv.twitch.desktop.platform.AppDirs
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Notices PureTV ending while VLC was playing through NVIDIA RTX Video, so the next start
 * can turn it off.
 *
 * VLC's RTX Video path drives the GPU driver's video processor, and a fault there can take
 * more than PureTV down: one viewer's PC reset itself with RTX Video Super Resolution
 * active and nothing logged after it. A file is written (and forced to disk) while such a
 * player plays and removed when it stops, is released, or PureTV quits normally. Finding it
 * at the next start means the last session never got that far.
 *
 * File work happens on a background thread, in the order it was asked for.
 */
class RtxCrashSentinel(private val file: File) {
    /** What RTX Video the session that did not end cleanly was using. */
    data class Leftover(val superResolution: Boolean, val hdr: Boolean)

    private val active = ConcurrentHashMap<Any, RtxVideoChoice>()
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "rtx-sentinel").apply { isDaemon = true } }

    /** [owner] plays now with [choice]; nothing to note unless that is RTX Video. */
    fun playing(owner: Any, choice: RtxVideoChoice) {
        if (!choice.any) return stopped(owner)
        if (active.put(owner, choice) != choice) writeSoon()
    }

    /** [owner] stopped playing (or was released). */
    fun stopped(owner: Any) {
        if (active.remove(owner) != null) writeSoon()
    }

    private fun writeSoon() {
        runCatching { io.execute { write() } }
    }

    private fun write() {
        val now = active.values.toList()
        runCatching {
            if (now.isEmpty()) {
                file.delete()
            } else {
                file.parentFile?.mkdirs()
                FileOutputStream(file).use { out ->
                    out.write(format(Leftover(now.any { it.superResolution }, now.any { it.hdr })).toByteArray())
                    out.flush()
                    // A plain write only reaches the OS cache, and the failure this is for
                    // is the machine resetting.
                    runCatching { out.fd.sync() }
                }
            }
        }
    }

    /** A clean quit: nothing is playing any more. Waits briefly for the file to go. Any thread. */
    fun clear() {
        active.clear()
        runCatching {
            io.execute { runCatching { file.delete() } }
            io.shutdown()
            io.awaitTermination(1, TimeUnit.SECONDS)
        }
        runCatching { file.delete() }
    }

    /** Waits for the writes asked for so far. Tests only. */
    internal fun awaitWrites() {
        runCatching { io.submit {}.get(2, TimeUnit.SECONDS) }
    }

    /**
     * At launch, before any player: what the last session was playing with when it ended
     * without stopping, or null when it ended cleanly. The note is removed either way.
     */
    fun takeLeftover(): Leftover? {
        if (!file.exists()) return null
        val text = runCatching { file.readText() }.getOrDefault("")
        runCatching { file.delete() }
        return parse(text)
    }

    companion object {
        val shared: RtxCrashSentinel by lazy { RtxCrashSentinel(File(AppDirs.data, "rtx-playing.flag")) }

        fun format(l: Leftover): String = "sr=${l.superResolution} hdr=${l.hdr}\n"

        /** Reads [format]'s text. Anything unreadable counts as both, so the setting that is on is the one turned off. */
        fun parse(text: String): Leftover {
            val fields = text.trim().split(Regex("\\s+")).mapNotNull { part ->
                val (k, v) = part.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
                k to v.toBooleanStrictOrNull()
            }.toMap()
            val sr = fields["sr"]
            val hdr = fields["hdr"]
            if (sr == null || hdr == null || (!sr && !hdr)) return Leftover(superResolution = true, hdr = true)
            return Leftover(sr, hdr)
        }
    }
}
