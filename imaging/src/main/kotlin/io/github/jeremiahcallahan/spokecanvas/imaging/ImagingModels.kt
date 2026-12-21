package io.github.jeremiahcallahan.spokecanvas.imaging

sealed interface ImagingResult<out T> {
    data class Success<T>(val value: T) : ImagingResult<T>
    data class Failure(val error: ImagingError) : ImagingResult<Nothing>
}

sealed interface ImagingError {
    data class InvalidDimensions(val width: Int, val height: Int) : ImagingError
    data class FileTooLarge(val actualBytes: Int, val maxBytes: Int) : ImagingError
    data class TooManyFrames(val frameCount: Int, val maxFrames: Int) : ImagingError
    data class InvalidGif(val reason: String) : ImagingError
    data class UnsupportedGeometry(val ledCount: Int) : ImagingError
}

/**
 * Pure-JVM ARGB (`0xAARRGGBB`) image container with strict dimension bounds (GEMINI.md §5 & §9).
 */
class RgbaImage private constructor(
    val width: Int,
    val height: Int,
    val pixels: IntArray,
) {
    fun pixelAt(x: Int, y: Int): Int = pixels[y * width + x]

    companion object {
        const val MAX_DIMENSION: Int = 4096

        fun create(width: Int, height: Int, pixels: IntArray): ImagingResult<RgbaImage> {
            if (width !in 1..MAX_DIMENSION || height !in 1..MAX_DIMENSION) {
                return ImagingResult.Failure(ImagingError.InvalidDimensions(width, height))
            }
            if (pixels.size != width * height) {
                return ImagingResult.Failure(ImagingError.InvalidDimensions(width, height))
            }
            return ImagingResult.Success(RgbaImage(width, height, pixels.copyOf()))
        }

        fun solid(width: Int, height: Int, argb: Int): RgbaImage {
            require(width in 1..MAX_DIMENSION && height in 1..MAX_DIMENSION)
            return RgbaImage(width, height, IntArray(width * height) { argb })
        }
    }
}

data class TimedFrame(
    val image: RgbaImage,
    val delayMs: Int = 100,
)

data class DecodedMedia(
    val frames: List<TimedFrame>,
    val isAnimated: Boolean = frames.size > 1,
)

class EncodedFrame(
    val bytes: ByteArray,
    val delayMs: Int = 100,
) {
    override fun equals(other: Any?): Boolean =
        other is EncodedFrame && delayMs == other.delayMs && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = 31 * bytes.contentHashCode() + delayMs
}
