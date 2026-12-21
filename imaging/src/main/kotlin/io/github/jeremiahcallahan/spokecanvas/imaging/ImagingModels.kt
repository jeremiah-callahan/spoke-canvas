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
    data class InvalidFrameBuffer(val actualBytes: Int, val expectedBytes: Int) : ImagingError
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

/**
 * Flat `[spokes × ledCount]` polar RGB frame (`0x00RRGGBB` per LED) used for bit-exact
 * encode/decode round-trips, polar-native presets, and live POV wheel simulation (I-01 / I-05 / I-06).
 */
class PolarFrame(
    val ledCount: Int = PolarEncoder.QUAD_LED_COUNT,
    val hubOffset: Int = PolarEncoder.DEFAULT_HUB_OFFSET,
    val spokes: Int = PolarEncoder.TOTAL_SPOKES,
    private val pixels: IntArray = IntArray(spokes * ledCount),
) {
    init {
        require(ledCount > 0 && spokes > 0) { "Invalid PolarFrame geometry: spokes=$spokes ledCount=$ledCount" }
        require(pixels.size == spokes * ledCount) { "Expected ${spokes * ledCount} pixels, got ${pixels.size}" }
    }

    fun rgbAt(spoke: Int, led: Int): Int = pixels[spoke * ledCount + led]

    fun setRgb(spoke: Int, led: Int, r: Int, g: Int, b: Int) {
        pixels[spoke * ledCount + led] =
            ((r.coerceIn(0, 255)) shl 16) or
            ((g.coerceIn(0, 255)) shl 8) or
            b.coerceIn(0, 255)
    }

    fun setPackedRgb(spoke: Int, led: Int, rgb: Int) {
        pixels[spoke * ledCount + led] = rgb and 0x00FFFFFF
    }

    override fun equals(other: Any?): Boolean =
        other is PolarFrame &&
            ledCount == other.ledCount &&
            hubOffset == other.hubOffset &&
            spokes == other.spokes &&
            pixels.contentEquals(other.pixels)

    override fun hashCode(): Int {
        var result = ledCount
        result = 31 * result + hubOffset
        result = 31 * result + spokes
        result = 31 * result + pixels.contentHashCode()
        return result
    }
}

/**
 * Pan/zoom framing inside the circular wheel display (I-04).
 * - [zoom]: `1.0f` fits shortest side to the wheel diameter; `> 1.0f` zooms in.
 * - [offsetX], [offsetY]: normalized center shift in `[-1f, 1f]` of the half-diameter.
 */
data class FramingConfig(
    val zoom: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
)

data class PolarEncodeOptions(
    val brightnessPercent: Int = 100,
    val ledCount: Int = PolarEncoder.QUAD_LED_COUNT,
    val hubOffset: Int = PolarEncoder.DEFAULT_HUB_OFFSET,
    val reverse: Boolean = false,
    val gamma: Double = 2.2,
    val blackFloor: Int = 4,
    val supersampleGrid: Int = 3,
    val framing: FramingConfig = FramingConfig(),
)

data class TimedFrame(
    val image: RgbaImage,
    val delayMs: Int = 100,
)

data class DecodedMedia(
    val frames: List<TimedFrame>,
    val isAnimated: Boolean = frames.size > 1,
)

data class TimedPolarFrame(
    val frame: PolarFrame,
    val delayMs: Int = 100,
)

data class PolarMedia(
    val frames: List<TimedPolarFrame>,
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
