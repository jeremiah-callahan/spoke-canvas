package io.github.jeremiahcallahan.spokecanvas.imaging

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

data class PresetDescriptor(
    val id: String,
    val title: String,
    val subtitle: String,
    val isAnimated: Boolean,
)

/**
 * Clean-room procedural wheel presets generated directly in pure Kotlin (GEMINI.md §6 + Phase 1.5 I-05).
 * Supports both polar-native [PolarFrame] evaluation (zero square-to-polar rasterization blur)
 * and 2D [RgbaImage] thumbnails from the exact same math.
 */
object StarterPresets {
    private const val CANVAS_SIZE: Int = 132 // 2 * (47 + 19)
    private const val BLACK: Int = 0xFF000000.toInt()

    private val catalog = listOf(
        PresetDescriptor("rgb_quadrant", "RGB Calibration", "4-quadrant test wheel for setup", isAnimated = false),
        PresetDescriptor("rainbow_spiral", "Rainbow Spiral", "Smooth full-spectrum vortex", isAnimated = false),
        PresetDescriptor("neon_pinwheel", "Neon Pinwheel", "8-blade cyan & magenta turbine", isAnimated = false),
        PresetDescriptor("solar_starburst", "Solar Starburst", "12-point golden radial flare", isAnimated = false),
        PresetDescriptor("pulse_rings", "Pulse Rings", "Animated expanding neon rings", isAnimated = true),
        PresetDescriptor("safety_strobe", "Night Strobe", "Animated amber & white visibility", isAnimated = true),
    )

    fun all(): List<PresetDescriptor> = catalog

    /**
     * Evaluates a preset directly into polar LED coordinates (I-05) for crisp rings & zero
     * Cartesian-to-polar resampling blur.
     */
    fun renderPolar(
        presetId: String,
        brightnessPercent: Int = 100,
        ledCount: Int = PolarEncoder.QUAD_LED_COUNT,
        hubOffset: Int = PolarEncoder.DEFAULT_HUB_OFFSET,
        gamma: Double = 2.2,
        blackFloor: Int = 4,
    ): PolarMedia {
        val (frameCount, delayMs) = frameSpec(presetId)
        val outerRadius = (ledCount + hubOffset).toDouble()
        val angleStep = (2.0 * PI) / PolarEncoder.TOTAL_SPOKES
        val brightness = (brightnessPercent.coerceIn(0, 100) / 100.0) * PolarEncoder.BRIGHTNESS_SAFETY_SCALE

        val frames = List(frameCount) { frameIdx ->
            val polar = PolarFrame(ledCount = ledCount, hubOffset = hubOffset)
            for (spoke in 0 until PolarEncoder.TOTAL_SPOKES) {
                val angle = spoke * angleStep
                for (led in 0 until ledCount) {
                    val normR = (hubOffset + 1 + led).toDouble() / outerRadius
                    val argb = evaluateColor(presetId, normR, angle, frameIdx, frameCount)
                    val r = PolarEncoder.applyCurve(((argb ushr 16) and 0xFF).toDouble(), brightness, gamma, blackFloor)
                    val g = PolarEncoder.applyCurve(((argb ushr 8) and 0xFF).toDouble(), brightness, gamma, blackFloor)
                    val b = PolarEncoder.applyCurve((argb and 0xFF).toDouble(), brightness, gamma, blackFloor)
                    polar.setRgb(spoke, led, r, g, b)
                }
            }
            TimedPolarFrame(frame = polar, delayMs = delayMs)
        }
        return PolarMedia(frames = frames, isAnimated = frames.size > 1)
    }

    /**
     * Renders a preset into square 2D [RgbaImage] frames (used for thumbnails and legacy callers).
     */
    fun render(presetId: String): DecodedMedia {
        val (frameCount, delayMs) = frameSpec(presetId)
        val frames = List(frameCount) { frameIdx ->
            val img = renderSquareFrame { normR, angle ->
                if (normR < 0.28 || normR > 1.0) BLACK else evaluateColor(presetId, normR, angle, frameIdx, frameCount)
            }
            TimedFrame(image = img, delayMs = delayMs)
        }
        return DecodedMedia(frames = frames, isAnimated = frames.size > 1)
    }

    private fun frameSpec(presetId: String): Pair<Int, Int> = when (presetId) {
        "pulse_rings" -> 4 to 150
        "safety_strobe" -> 2 to 200
        else -> 1 to 1000
    }

    private fun evaluateColor(
        presetId: String,
        normR: Double,
        angle: Double,
        frameIdx: Int,
        frameCount: Int,
    ): Int = when (presetId) {
        "rgb_quadrant" -> {
            val deg = normalizeDegrees(angle * 180.0 / PI)
            when {
                deg < 90.0 -> 0xFFFF0000.toInt()
                deg < 180.0 -> 0xFF00FF00.toInt()
                deg < 270.0 -> 0xFF0055FF.toInt()
                else -> 0xFFFFFFFF.toInt()
            }
        }
        "neon_pinwheel" -> {
            val wave = sin(8.0 * angle + normR * 5.0)
            when {
                wave > 0.25 -> 0xFF00F0FF.toInt()
                wave < -0.25 -> 0xFFFF00AA.toInt()
                else -> BLACK
            }
        }
        "solar_starburst" -> {
            val ray = (cos(12.0 * angle) + 1.0) * 0.5
            val threshold = 0.28 + ray * 0.72
            if (normR <= threshold) {
                hsvToArgb(15.0 + (1.0 - normR) * 40.0, saturation = 1.0, value = 1.0)
            } else {
                BLACK
            }
        }
        "pulse_rings" -> {
            val phase = frameIdx / frameCount.toDouble()
            val ring = ((normR - 0.28) / 0.72 - phase + 1.0) % 1.0
            if (ring < 0.22) {
                hsvToArgb((frameIdx * 90.0 + normR * 120.0) % 360.0, saturation = 1.0, value = 1.0)
            } else {
                BLACK
            }
        }
        "safety_strobe" -> {
            val sector = (normalizeDegrees(angle * 180.0 / PI) / 45.0).toInt()
            if ((sector + frameIdx) % 2 == 0) 0xFFFF8800.toInt() else 0xFFFFFFFF.toInt()
        }
        else -> { // rainbow_spiral
            val hue = normalizeDegrees((angle * 180.0 / PI) + normR * 360.0)
            hsvToArgb(hue, saturation = 1.0, value = 1.0)
        }
    }

    private fun renderSquareFrame(pixelFn: (normR: Double, angleRad: Double) -> Int): RgbaImage {
        val pixels = IntArray(CANVAS_SIZE * CANVAS_SIZE)
        val half = CANVAS_SIZE / 2.0
        for (y in 0 until CANVAS_SIZE) {
            val dy = (y + 0.5) - half
            for (x in 0 until CANVAS_SIZE) {
                val dx = (x + 0.5) - half
                val normR = hypot(dx, dy) / half
                val angle = atan2(dy, dx)
                pixels[y * CANVAS_SIZE + x] = pixelFn(normR, angle)
            }
        }
        return (RgbaImage.create(CANVAS_SIZE, CANVAS_SIZE, pixels) as ImagingResult.Success).value
    }

    private fun normalizeDegrees(deg: Double): Double {
        val m = deg % 360.0
        return if (m < 0.0) m + 360.0 else m
    }

    private fun hsvToArgb(hue: Double, saturation: Double, value: Double): Int {
        val h = normalizeDegrees(hue) / 60.0
        val c = value * saturation
        val x = c * (1.0 - abs(h % 2.0 - 1.0))
        val m = value - c
        val (r1, g1, b1) = when {
            h < 1.0 -> Triple(c, x, 0.0)
            h < 2.0 -> Triple(x, c, 0.0)
            h < 3.0 -> Triple(0.0, c, x)
            h < 4.0 -> Triple(0.0, x, c)
            h < 5.0 -> Triple(x, 0.0, c)
            else -> Triple(c, 0.0, x)
        }
        val r = ((r1 + m) * 255.0).toInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255.0).toInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255.0).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
