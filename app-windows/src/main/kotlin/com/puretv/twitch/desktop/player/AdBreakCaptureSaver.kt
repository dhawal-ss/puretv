package com.puretv.twitch.desktop.player

import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Writes the ad-break capture text to `ad-break-captures/` in the app's data folder, so
 * a long hold or a player restart leaves something to look at (and to attach to a bug
 * report) without the viewer having to be quick. Only the newest [keep] files are kept,
 * and automatic saves are spaced [minGapMs] apart, since one bad break triggers several
 * times in a row. Local files only; nothing here sends anything.
 */
internal class AdBreakCaptureSaver(
    private val dir: File,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val keep: Int = 5,
    private val minGapMs: Long = 60_000L,
) {
    @Volatile
    var lastSaved: File? = null
        private set

    private var lastAutoAtMs: Long? = null

    /** Saves [text]; an automatic save ([force] false) is skipped when one just happened. Null when skipped or unwritable. */
    @Synchronized
    fun save(text: String, reason: String, force: Boolean = false): File? {
        val now = nowMs()
        if (!force) {
            val last = lastAutoAtMs
            if (last != null && now - last < minGapMs) return null
        }
        return runCatching {
            dir.mkdirs()
            val stamp = STAMP.format(Instant.ofEpochMilli(now))
            val slug = reason.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(24).ifEmpty { "capture" }
            val file = uniqueFile("ad-break-$stamp-$slug.txt")
            file.writeText(text)
            if (!force) lastAutoAtMs = now
            lastSaved = file
            prune()
            file
        }.getOrNull()
    }

    private fun uniqueFile(name: String): File {
        var file = File(dir, name)
        var n = 2
        while (file.exists()) file = File(dir, name.removeSuffix(".txt") + "-$n.txt").also { n++ }
        return file
    }

    private fun prune() {
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith("ad-break-") && f.name.endsWith(".txt") }
            ?.sortedBy { it.name } ?: return
        files.dropLast(keep).forEach { it.delete() }
    }

    /** The folder the files go to, for "Show in folder". */
    val folder: File get() = dir

    private companion object {
        val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault())
    }
}
