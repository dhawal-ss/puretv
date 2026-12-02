package com.puretv.twitch.android.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import io.ktor.client.HttpClient
import io.ktor.client.plugins.onUpload
import io.ktor.client.plugins.timeout
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Uploads a picked image to a public image host and returns its link, the way
 * DankChat and Chatterino share pictures in chat.
 *
 * The host is i.nuuls.com, the one those apps have used for years (DankChat's
 * newer default, kappa.lol, no longer resolves). It takes a multipart `file` and
 * answers with the link as plain text. Anyone with the link can see the image.
 *
 * Phone photos carry EXIF metadata, often with the GPS position they were taken
 * at, and an upload is public. So every still image is decoded and re-encoded
 * before it leaves the device, which keeps the pixels (turned upright, and scaled
 * down past [MAX_SIDE]) and drops everything else. GIFs go up as they are, since
 * re-encoding would flatten the animation (and GIF has no EXIF to leak).
 */
class ImageUploader(private val context: Context, private val httpClient: HttpClient) {

    class UploadException(message: String) : Exception(message)

    /**
     * The public link to [uri]'s image. [onProgress] gets 0..1 as the bytes go
     * out. Failures come back as a [UploadException] with a message for people.
     */
    suspend fun upload(uri: Uri, onProgress: (Float) -> Unit = {}): Result<String> = runCatching {
        val file = withContext(Dispatchers.IO) { prepare(uri) }
        val response = httpClient.submitFormWithBinaryData(
            url = ENDPOINT,
            formData = formData {
                append(
                    "file",
                    file.bytes,
                    Headers.build {
                        append(HttpHeaders.ContentType, file.mimeType)
                        append(HttpHeaders.ContentDisposition, "filename=\"${file.name}\"")
                    },
                )
            },
        ) {
            // The shared client gives up after 15 s; a photo on mobile data takes longer.
            timeout {
                requestTimeoutMillis = UPLOAD_TIMEOUT_MS
                socketTimeoutMillis = UPLOAD_TIMEOUT_MS
            }
            onUpload { sent, total -> if (total != null && total > 0) onProgress(sent.toFloat() / total) }
        }
        val body = response.bodyAsText().trim()
        if (!response.status.isSuccess() || !body.startsWith("https://")) {
            throw UploadException("The image host didn't accept it (${response.status.value}). Try again later.")
        }
        body
    }.recoverCatching { e ->
        throw when (e) {
            is UploadException -> e
            is kotlinx.coroutines.CancellationException -> e
            else -> UploadException("Couldn't upload the image. Check your connection and try again.")
        }
    }

    private class Prepared(val bytes: ByteArray, val mimeType: String, val name: String)

    private fun prepare(uri: Uri): Prepared {
        val resolver = context.contentResolver
        val type = resolver.getType(uri).orEmpty()
        if (type == "image/gif") {
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: throw UploadException("Couldn't read that image.")
            if (bytes.size > MAX_BYTES) throw UploadException("That GIF is too big to upload.")
            return Prepared(bytes, type, "image.gif")
        }
        val bitmap = decodeUpright(uri) ?: throw UploadException("Couldn't read that image.")
        // Screenshots and anything with transparency stay lossless; photos become JPEG.
        val png = type == "image/png" || bitmap.hasAlpha()
        val out = ByteArrayOutputStream()
        bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        bitmap.recycle()
        val bytes = out.toByteArray()
        if (bytes.size > MAX_BYTES) throw UploadException("That image is too big to upload.")
        return if (png) Prepared(bytes, "image/png", "image.png") else Prepared(bytes, "image/jpeg", "image.jpg")
    }

    /** The image the right way up, at most [MAX_SIDE] on its long edge, with no metadata attached. */
    private fun decodeUpright(uri: Uri): Bitmap? {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // ImageDecoder applies the EXIF rotation itself.
            return runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val longEdge = max(info.size.width, info.size.height)
                    if (longEdge > MAX_SIDE) {
                        val scale = MAX_SIDE.toFloat() / longEdge
                        decoder.setTargetSize((info.size.width * scale).roundToInt(), (info.size.height * scale).roundToInt())
                    }
                }
            }.getOrNull()
        }
        // Android 8: BitmapFactory ignores orientation, so read it and rotate by hand.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val degrees = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            }
        }.getOrNull() ?: 0f
        if (degrees == 0f) return decoded
        val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, Matrix().apply { postRotate(degrees) }, true)
        if (rotated !== decoded) decoded.recycle()
        return rotated
    }

    companion object {
        /** Shown to the viewer before their first upload, so they know where it goes. */
        const val HOST = "i.nuuls.com"
        private const val ENDPOINT = "https://i.nuuls.com/upload"
        private const val MAX_SIDE = 4096
        private const val JPEG_QUALITY = 90
        private const val MAX_BYTES = 20 * 1024 * 1024
        private const val UPLOAD_TIMEOUT_MS = 120_000L
    }
}
