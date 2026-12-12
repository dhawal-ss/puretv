package com.puretv.twitch.desktop.platform

import com.puretv.twitch.core.perf.TimingLog
import java.io.File
import java.io.FileOutputStream
import java.lang.management.ManagementFactory
import java.time.LocalDateTime
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Writes [TimingLog] marks to `%APPDATA%\PureTwitch\timing.log` so cold start and
 * time to first frame can be compared before and after a change. Local only:
 * the file is never uploaded, and it is capped so it cannot grow without bound.
 *
 * Marks are logged from the UI thread too (first window, fullscreen steps), so the file
 * is written on a writer thread of its own: a caller only stamps the time and queues the
 * line, and never waits on the disk (an antivirus-scanned %APPDATA% can take a while).
 */
object TimingFileSink {
    private const val MAX_BYTES = 256 * 1024L

    private val file: File by lazy {
        AppDirs.data.resolve("timing.log")
    }

    // Daemon: a line still queued never holds the app open. One thread, so lines keep their order.
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "timing-log").apply { isDaemon = true } }

    fun install() {
        TimingLog.sink = ::append
    }

    /** Milliseconds since the JVM started, which is when the user launched PureTV. */
    fun sinceProcessStartMs(): Long =
        runCatching { System.currentTimeMillis() - ManagementFactory.getRuntimeMXBean().startTime }.getOrDefault(-1L)

    /**
     * Forces everything logged so far onto the disk, after the lines still queued, without
     * waiting. For the steps that come right before something that can take the whole
     * machine down (a fullscreen change with the GPU busy): a plain write only reaches the
     * OS cache, which a hard reset loses.
     */
    fun flush() {
        if (TimingLog.sink == null) return
        runCatching { writer.execute { write(null, force = true) } }
    }

    /** Waits up to [timeoutMs] for the queued lines to be written. Shutdown only, never the UI thread. */
    fun drain(timeoutMs: Long) {
        runCatching { writer.submit { write(null, force = true) }.get(timeoutMs, TimeUnit.MILLISECONDS) }
    }

    private fun append(line: String) {
        // The time is taken here, when it happened, not when the writer gets to it.
        val stamped = "${LocalDateTime.now()} $line\n"
        runCatching { writer.execute { write(stamped, force = false) } }
    }

    private fun write(line: String?, force: Boolean) {
        runCatching {
            file.parentFile?.mkdirs()
            if (line != null && file.length() > MAX_BYTES) file.writeText("")
            FileOutputStream(file, true).use { out ->
                if (line != null) out.write(line.toByteArray())
                if (force) runCatching { out.fd.sync() }
            }
        }
    }
}
