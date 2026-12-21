package io.github.jeremiahcallahan.spokecanvas

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import io.github.jeremiahcallahan.spokecanvas.imaging.DecodedMedia
import io.github.jeremiahcallahan.spokecanvas.imaging.GifDecoder
import io.github.jeremiahcallahan.spokecanvas.imaging.ImagingError
import io.github.jeremiahcallahan.spokecanvas.imaging.ImagingResult
import io.github.jeremiahcallahan.spokecanvas.imaging.RgbaImage
import io.github.jeremiahcallahan.spokecanvas.imaging.TimedFrame
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/**
 * Loads user-picked local photos and animated GIFs via Android Photo Picker URIs
 * with bounded memory decoding (GEMINI.md §9).
 */
object AndroidMediaLoader {
    private const val MAX_STILL_SIDE: Int = 512

    fun load(contentResolver: ContentResolver, uri: Uri): ImagingResult<DecodedMedia> {
        val mime = contentResolver.getType(uri).orEmpty()
        if (mime.equals("image/gif", ignoreCase = true)) {
            return decodeGifUri(contentResolver, uri)
        }

        // Sniff header for GIF in case MIME type was generic
        val sniff = readHeaderBytes(contentResolver, uri)
        if (sniff != null && (sniff.startsWith("GIF87a") || sniff.startsWith("GIF89a"))) {
            return decodeGifUri(contentResolver, uri)
        }

        return decodeStillUri(contentResolver, uri)
    }

    private fun decodeGifUri(contentResolver: ContentResolver, uri: Uri): ImagingResult<DecodedMedia> {
        val maxRead = GifDecoder.MAX_GIF_BYTES + 1
        val stream = contentResolver.openInputStream(uri)
            ?: return ImagingResult.Failure(ImagingError.InvalidGif("Unable to open selected file"))
        val bytes = stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (total < maxRead) {
                val read = input.read(buf, 0, minOf(buf.size, maxRead - total))
                if (read <= 0) break
                out.write(buf, 0, read)
                total += read
            }
            out.toByteArray()
        }
        return GifDecoder.decode(bytes)
    }

    private fun decodeStillUri(contentResolver: ContentResolver, uri: Uri): ImagingResult<DecodedMedia> {
        return try {
            val source = ImageDecoder.createSource(contentResolver, uri)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val maxDim = maxOf(w, h)
                if (maxDim > MAX_STILL_SIDE) {
                    val scale = MAX_STILL_SIDE.toFloat() / maxDim.toFloat()
                    decoder.setTargetSize(
                        (w * scale).roundToInt().coerceAtLeast(2),
                        (h * scale).roundToInt().coerceAtLeast(2),
                    )
                }
            }
            val argbBitmap = if (bitmap.config == Bitmap.Config.ARGB_8888) {
                bitmap
            } else {
                bitmap.copy(Bitmap.Config.ARGB_8888, false)
            }
            val pixels = IntArray(argbBitmap.width * argbBitmap.height)
            argbBitmap.getPixels(pixels, 0, argbBitmap.width, 0, 0, argbBitmap.width, argbBitmap.height)
            val width = argbBitmap.width
            val height = argbBitmap.height
            if (argbBitmap !== bitmap) argbBitmap.recycle()
            bitmap.recycle()

            when (val img = RgbaImage.create(width, height, pixels)) {
                is ImagingResult.Failure -> img
                is ImagingResult.Success -> ImagingResult.Success(
                    DecodedMedia(frames = listOf(TimedFrame(img.value, delayMs = 1000)), isAnimated = false),
                )
            }
        } catch (_: Exception) {
            ImagingResult.Failure(ImagingError.InvalidDimensions(0, 0))
        }
    }

    private fun readHeaderBytes(contentResolver: ContentResolver, uri: Uri): String? =
        runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(6)
                val read = input.read(buf)
                if (read == 6) buf.decodeToString() else null
            }
        }.getOrNull()
}
