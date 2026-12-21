package io.github.jeremiahcallahan.spokecanvas.imaging

import kotlin.math.PI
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
 * Clean-room procedural wheel presets generated directly in pure Kotlin (GEMINI.md §6).
 * Zero vendor `.png` or `.gif` assets are copied or bundled.
 */
object StarterPresets {
    private const val CANVAS_SIZE: Int = 132 // 2 * (47 + 19)

    private val catalog = listOf(
        PresetDescriptor("rgb_quadrant", "RGB Calibration", "4-quadrant test wheel for setup", isAnimated = false),
        PresetDescriptor("rainbow_spiral", "Rainbow Spiral", "Smooth full-spectrum vortex", isAnimated = false),
        PresetDescriptor("neon_pinwheel", "Neon Pinwheel", "8-blade cyan & magenta turbine", isAnimated = false),
        PresetDescriptor("solar_starburst", "Solar Starburst", "12-point golden radial flare", isAnimated = false),
        PresetDescriptor("pulse_rings", "Pulse Rings", "Animated expanding neon rings", isAnimated = true),
        PresetDescriptor("safety_strobe", "Night Strobe", "Animated amber & white visibility", isAnimated = true),
    )

    fun all(): List<PresetDescriptor> = catalog

    fun render(presetId: String): DecodedMedia = when (presetId) {
        "rgb_quadrant" -> DecodedMedia(listOf(TimedFrame(renderRgbQuadrant(), delayMs = 1000)), isAnimated = false)
        "rainbow_spiral" -> DecodedMedia(listOf(TimedFrame(renderRainbowSpiral(), delayMs = 1000)), isAnimated = false)
        "neon_pinwheel" -> DecodedMedia(listOf(TimedFrame(renderNeonPinwheel(), delayMs = 1000)), isAnimated = false)
        "solar_starburst" -> DecodedMedia(listOf(TimedFrame(renderSolarStarburst(), delayMs = 1000)), isAnimated = false)
        "pulse_rings" -> renderPulseRings()
        "safety_strobe" -> renderSafetyStrobe()
        else -> DecodedMedia(listOf(TimedFrame(renderRainbowSpiral(), delayMs = 1000)), isAnimated = false)
    }

    private fun renderRgbQuadrant(): RgbaImage = generatePolarImage { normR, angle ->
        if (normR < 0.28 || normR > 1.0) {
            BLACK
        } else {
            val deg = normalizeDegrees(angle * 180.0 / PI)
            when {
                deg < 90.0 -> 0xFFFF0000.toInt() // Red
                deg < 180.0 -> 0xFF00FF00.toInt() // Green
                deg < 270.0 -> 0xFF0055FF.toInt() // Blue
                else -> 0xFFFFFFFF.toInt() // White
            }
        }
    }

    private fun renderRainbowSpiral(): RgbaImage = generatePolarImage { normR, angle ->
        if (normR < 0.28 || normR > 1.0) {
            BLACK
        } else {
            val hue = normalizeDegrees((angle * 180.0 / PI) + normR * 360.0)
            hsvToArgb(hue, saturation = 1.0, value = 1.0)
        }
    }

    private fun renderNeonPinwheel(): RgbaImage = generatePolarImage { normR, angle ->
        if (normR < 0.28 || normR > 1.0) {
            BLACK
        } else {
            val wave = sin(8.0 * angle + normR * 5.0)
            when {
                wave > 0.25 -> 0xFF00F0FF.toInt() // Electric cyan
                wave < -0.25 -> 0xFFFF00AA.toInt() // Neon magenta
                else -> BLACK
            }
        }
    }

    private fun renderSolarStarburst(): RgbaImage = generatePolarImage { normR, angle ->
        if (normR < 0.28 || normR > 1.0) {
            BLACK
        } else {
            val ray = (cos(12.0 * angle) + 1.0) * 0.5
            val threshold = 0.28 + ray * 0.72
            if (normR <= threshold) {
                val hue = 15.0 + (1.0 - normR) * 40.0 // amber -> gold
                hsvToArgb(hue, saturation = 1.0, value = 1.0)
            } else {
                BLACK
            }
        }
    }

    private fun renderPulseRings(): DecodedMedia {
        val frameCount = 4
        val frames = List(frameCount) { idx ->
            val phase = idx / frameCount.toDouble()
            val img = generatePolarImage { normR, _ ->
                if (normR < 0.28 || normR > 1.0) {
                    BLACK
                } else {
                    val ring = ((normR - 0.28) / 0.72 - phase + 1.0) % 1.0
                    if (ring < 0.22) {
                        hsvToArgb(hue = (idx * 90.0 + normR * 120.0) % 360.0, saturation = 1.0, value = 1.0)
                    } else {
                        BLACK
                    }
                }
            }
            TimedFrame(img, delayMs = 150)
        }
        return DecodedMedia(frames = frames, isAnimated = true)
    }

    private fun renderSafetyStrobe(): DecodedMedia {
        val frames = List(2) { idx ->
            val img = generatePolarImage { normR, angle ->
                if (normR < 0.30 || normR > 1.0) {
                    BLACK
                } else {
                    val sector = (normalizeDegrees(angle * 180.0 / PI) / 45.0).toInt()
                    val isEven = (sector + idx) % 2 == 0
                    if (isEven) 0xFFFF8800.toInt() else 0xFFFFFFFF.toInt()
                }
            }
            TimedFrame(img, delayMs = 200)
        }
        return DecodedMedia(frames = frames, isAnimated = true)
    }

    private fun generatePolarImage(pixelFn: (normR: Double, angleRad: Double) -> Int): RgbaImage {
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
        val x = c * (1.0 - kotlin.math.abs(h % 2.0 - 1.0))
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

    private const val BLACK: Int = 0xFF000000.toInt()
}
