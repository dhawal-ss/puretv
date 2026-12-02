package com.puretv.twitch.desktop.ui.emotes

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.Image
import org.jetbrains.skia.SamplingMode
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Frames are kept no taller than this many pixels. Chat draws emotes 28 dp tall, so 72 px
 * covers up to about 250% display scaling; the CDNs serve 112 to 128 px, which only cost
 * memory (two to three times the pixels) and needed mipmapping to draw smoothly.
 */
internal const val MAX_FRAME_HEIGHT = 72

/**
 * Pixel memory one emote's frames may hold. A long loop over the budget keeps every
 * second (third, ...) frame, each shown for the frames it stands in for, so the loop
 * still plays at its real speed and length instead of being cut off part way.
 */
internal const val FRAME_BYTE_BUDGET = 6L * 1024 * 1024

/** Frames decoded at all. Real emotes stay well under; this bounds a pathological file. */
private const val MAX_DECODED_FRAMES = 1000

/** Whether [bytes] are a GIF or a WebP, the formats animated emotes come in. */
internal fun isAnimatableFormat(bytes: ByteArray): Boolean {
    fun at(offset: Int, magic: String) =
        bytes.size >= offset + magic.length && magic.indices.all { bytes[offset + it] == magic[it].code.toByte() }
    return at(0, "GIF8") || (at(0, "RIFF") && at(8, "WEBP"))
}

/** The source frames kept, and how long each one shows. */
internal data class FramePlan(val keep: List<Int>, val durationsMs: List<Int>)

/**
 * Which of the frames with [durationsMs] to keep so that [frameBytes] each stays within
 * [byteBudget]: every frame when they fit, otherwise every n-th frame, each lasting as
 * long as the n frames it replaces.
 */
internal fun planFrames(durationsMs: List<Int>, frameBytes: Long, byteBudget: Long): FramePlan {
    val count = durationsMs.size
    val stride = if (frameBytes <= 0) 1 else maxOf(1, ceil(count * frameBytes.toDouble() / byteBudget).toInt())
    val keep = ArrayList<Int>()
    val durations = ArrayList<Int>()
    for (start in 0 until count step stride) {
        keep += start
        var sum = 0
        for (i in start until minOf(start + stride, count)) sum += normalizeFrameDuration(durationsMs[i])
        durations += sum
    }
    return FramePlan(keep, durations)
}

/**
 * Decodes animated GIF/WebP [bytes] into per-frame ImageBitmaps + durations using Skiko.
 * Returns null for single-frame/static images (caller renders them via Coil) and for any
 * decode failure — never throws to the UI. Frames taller than [maxHeight] are scaled down,
 * and a loop too long for [byteBudget] is thinned (see [planFrames]).
 */
fun decodeAnimatedFrames(
    bytes: ByteArray,
    maxHeight: Int = MAX_FRAME_HEIGHT,
    byteBudget: Long = FRAME_BYTE_BUDGET,
): AnimatedEmoteFrames? {
    // A PNG (most Twitch emotes, which chat probes) is ruled out without touching Skia.
    if (!isAnimatableFormat(bytes)) return null
    return runCatching { decode(bytes, maxHeight, byteBudget) }.getOrNull()
}

private fun decode(bytes: ByteArray, maxHeight: Int, byteBudget: Long): AnimatedEmoteFrames? {
    // Codec, Data and the Bitmap are native-backed Skia objects (org.jetbrains.skia.impl.Managed).
    // Without explicit close() their off-heap memory lingers until the JVM GC runs their Cleaner —
    // and GC is HEAP- not native-pressure driven, so under many emote decodes native memory bloats
    // (audit P0-5). The per-frame `Image` (held by the returned ImageBitmap) keeps its own
    // refcounted pixelref, so closing the source Bitmap/Codec/Data here is safe.
    val data = Data.makeFromBytes(bytes)
    val codec = Codec.makeFromData(data)
    try {
        val total = codec.frameCount
        if (total <= 1) return null // static -> use Coil path
        val count = minOf(total, MAX_DECODED_FRAMES)
        val info = codec.imageInfo
        val framesInfo = codec.framesInfo
        val outHeight = minOf(info.height, maxHeight).coerceAtLeast(1)
        val outWidth = if (outHeight == info.height) info.width
        else (info.width.toLong() * outHeight / info.height).toInt().coerceAtLeast(1)
        val plan = planFrames(
            List(count) { framesInfo.getOrNull(it)?.duration ?: 100 },
            frameBytes = outWidth.toLong() * outHeight * 4,
            byteBudget = byteBudget,
        )
        val frames = ArrayList<ImageBitmap>(plan.keep.size)
        // Keep the native skia Images alongside the ImageBitmaps that wrap them so the cache can
        // free their off-heap pixels deterministically on eviction (see AnimatedEmoteFrames.close).
        val images = ArrayList<Image>(plan.keep.size)
        // INCREMENTAL O(n) DECODE. The 2-arg readPixels (priorFrame = NoFrame) recursively
        // re-decodes each frame's required-frame chain, which is O(n^2) and froze the UI on large
        // emotes. Instead reuse ONE canvas bitmap: when a frame's requiredFrame is the
        // immediately-preceding frame (the common sequential, keep-disposal case), pass priorFrame
        // so SkCodec composites the new frame straight onto the canvas (which already holds that
        // prior frame) — O(1) per frame. Any frame whose requiredFrame is NOT the prior frame falls
        // back to a standalone full decode (priorFrame = -1), identical to the old path, so this is
        // never less correct than before. Every frame is composited at full size, even ones the
        // plan skips, since later frames draw over them; only the kept ones are snapshotted
        // (scaled down first when needed). Image.makeFromBitmap copies a mutable bitmap's pixels,
        // so each snapshot is independent of the bitmaps we go on to overwrite.
        val canvas = Bitmap()
        val scaled = if (outHeight != info.height) Bitmap() else null
        try {
            canvas.allocPixels(info)
            scaled?.allocPixels(info.withWidthHeight(outWidth, outHeight))
            val canvasPixels = canvas.peekPixels()
            val scaledPixels = scaled?.peekPixels()
            try {
                var prevIndex = -1
                var next = 0
                for (i in 0 until count) {
                    if (next >= plan.keep.size) break
                    val required = framesInfo.getOrNull(i)?.requiredFrame ?: -1
                    val priorFrame = if (prevIndex >= 0 && required == prevIndex) prevIndex else -1
                    codec.readPixels(canvas, i, priorFrame)
                    prevIndex = i
                    if (i != plan.keep[next]) continue
                    next++
                    val img = if (scaled != null && canvasPixels != null && scaledPixels != null) {
                        canvasPixels.scalePixels(scaledPixels, SamplingMode.MITCHELL)
                        Image.makeFromBitmap(scaled)
                    } else {
                        Image.makeFromBitmap(canvas)
                    }
                    images += img
                    frames += img.toComposeImageBitmap()
                }
            } finally {
                canvasPixels?.close()
                scaledPixels?.close()
            }
        } finally {
            canvas.close()
            scaled?.close()
        }
        return AnimatedEmoteFrames(
            frames,
            plan.durationsMs.take(frames.size),
            images,
            width = info.width,
            height = info.height,
        )
    } finally {
        codec.close()
        data.close()
    }
}
