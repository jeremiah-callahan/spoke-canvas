package io.github.jeremiahcallahan.spokecanvas.imaging

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

/**
 * Precomputed polar-wedge sampling lookup table cached per hardware geometry (I-02 & I-06).
 *
 * Stores normalized unit-disk offsets `(sampleX, sampleY)` in `[-1, 1]` for every
 * `(spoke, led, subSample)` cell so inner encoding loops perform zero trig calls.
 */
class PolarLut private constructor(
    val ledCount: Int,
    val hubOffset: Int,
    val supersampleGrid: Int,
    internal val sampleX: FloatArray,
    internal val sampleY: FloatArray,
) {
    val cellCount: Int = PolarEncoder.TOTAL_SPOKES * ledCount
    val samplesPerCell: Int = supersampleGrid * supersampleGrid

    companion object {
        private data class Key(val ledCount: Int, val hubOffset: Int, val grid: Int)

        private val cache = ConcurrentHashMap<Key, PolarLut>()

        fun forGeometry(
            ledCount: Int = PolarEncoder.QUAD_LED_COUNT,
            hubOffset: Int = PolarEncoder.DEFAULT_HUB_OFFSET,
            supersampleGrid: Int = 3,
        ): PolarLut {
            val grid = supersampleGrid.coerceIn(1, 5)
            return cache.computeIfAbsent(Key(ledCount, hubOffset, grid)) {
                build(ledCount, hubOffset, grid)
            }
        }

        private fun build(ledCount: Int, hubOffset: Int, grid: Int): PolarLut {
            val outerRadius = (ledCount + hubOffset).toDouble()
            val angleStep = (2.0 * PI) / PolarEncoder.TOTAL_SPOKES
            val samplesPerCell = grid * grid
            val total = PolarEncoder.TOTAL_SPOKES * ledCount * samplesPerCell
            val xs = FloatArray(total)
            val ys = FloatArray(total)

            var idx = 0
            for (spoke in 0 until PolarEncoder.TOTAL_SPOKES) {
                val baseAngle = spoke * angleStep + (PI / 2.0)
                for (led in 0 until ledCount) {
                    val baseR = (hubOffset + 1 + led).toDouble()
                    for (ga in 0 until grid) {
                        val aFrac = ((ga + 0.5) / grid) - 0.5
                        val angle = baseAngle + aFrac * angleStep
                        val cosA = cos(angle)
                        val sinA = sin(angle)
                        for (gr in 0 until grid) {
                            val rFrac = ((gr + 0.5) / grid) - 0.5
                            val normR = ((baseR + rFrac) / outerRadius).coerceIn(0.0, 1.0)
                            // Match original coordinate convention:
                            // row = +r * cos(angle) + cy, col = -r * sin(angle) + cx
                            xs[idx] = (-normR * sinA).toFloat()
                            ys[idx] = (normR * cosA).toFloat()
                            idx++
                        }
                    }
                }
            }
            return PolarLut(ledCount, hubOffset, grid, xs, ys)
        }
    }
}

/**
 * Swaglight Quad polar LED encoder & exact inverse decoder (docs/protocol.md §6 + Phase 1.5 I-01..I-06).
 */
object PolarEncoder {
    const val QUAD_LED_COUNT: Int = 47
    const val DEFAULT_HUB_OFFSET: Int = 19
    const val QUARTER_SLICES: Int = 25
    const val TOTAL_SPOKES: Int = QUARTER_SLICES * 4 // 100
    const val BRIGHTNESS_SAFETY_SCALE: Double = 0.3
    const val QUAD_FRAME_BYTES: Int = 14_400

    fun outputHalfForLedCount(ledCount: Int): Int = when {
        ledCount > 32 -> 24
        ledCount > 12 -> 16
        ledCount > 8 -> 12
        else -> 8
    }

    fun expectedByteSize(ledCount: Int): Int = QUARTER_SLICES * outputHalfForLedCount(ledCount) * 24

    fun encode(
        image: RgbaImage,
        brightnessPercent: Int = 100,
        ledCount: Int = QUAD_LED_COUNT,
        hubOffset: Int = DEFAULT_HUB_OFFSET,
        reverse: Boolean = false,
    ): ImagingResult<ByteArray> = encode(
        image = image,
        options = PolarEncodeOptions(
            brightnessPercent = brightnessPercent,
            ledCount = ledCount,
            hubOffset = hubOffset,
            reverse = reverse,
        ),
    )

    fun encode(
        image: RgbaImage,
        options: PolarEncodeOptions,
    ): ImagingResult<ByteArray> = when (val sampled = sampleToPolar(image, options)) {
        is ImagingResult.Failure -> sampled
        is ImagingResult.Success -> ImagingResult.Success(pack(sampled.value, reverse = options.reverse))
    }

    /**
     * Samples a full-resolution [RgbaImage] directly into a [PolarFrame] using precomputed
     * polar-wedge supersampling (I-02), gamma + black-floor cutoff (I-03), alpha premultiplication,
     * and pan/zoom framing (I-04) via cached [PolarLut] (I-06).
     */
    fun sampleToPolar(
        image: RgbaImage,
        options: PolarEncodeOptions = PolarEncodeOptions(),
    ): ImagingResult<PolarFrame> {
        if (options.ledCount <= 0 || options.ledCount > 64) {
            return ImagingResult.Failure(ImagingError.UnsupportedGeometry(options.ledCount))
        }

        val clampedPct = options.brightnessPercent.coerceIn(0, 100)
        val brightness = (clampedPct / 100.0) * BRIGHTNESS_SAFETY_SCALE
        val gamma = options.gamma.coerceIn(0.5, 4.0)
        val blackFloor = options.blackFloor.coerceIn(0, 32)
        val zoom = options.framing.zoom.coerceIn(0.25f, 8.0f).toDouble()

        val lut = PolarLut.forGeometry(
            ledCount = options.ledCount,
            hubOffset = options.hubOffset,
            supersampleGrid = options.supersampleGrid,
        )
        val samplesPerCell = lut.samplesPerCell
        val invSamples = 1.0 / samplesPerCell

        // Fit shortest image side to wheel diameter, adjusted by zoom and pan offsets
        val halfMinSide = (minOf(image.width, image.height) * 0.5) / zoom
        val centerX = (image.width * 0.5) + (options.framing.offsetX.toDouble() * halfMinSide)
        val centerY = (image.height * 0.5) + (options.framing.offsetY.toDouble() * halfMinSide)
        val maxX = (image.width - 1).toDouble()
        val maxY = (image.height - 1).toDouble()

        val frame = PolarFrame(ledCount = options.ledCount, hubOffset = options.hubOffset)
        var lutIdx = 0

        for (spoke in 0 until TOTAL_SPOKES) {
            for (led in 0 until options.ledCount) {
                var rAcc = 0.0
                var gAcc = 0.0
                var bAcc = 0.0

                for (s in 0 until samplesPerCell) {
                    val sx = centerX + lut.sampleX[lutIdx] * halfMinSide
                    val sy = centerY + lut.sampleY[lutIdx] * halfMinSide
                    lutIdx++

                    if (sx < 0.0 || sx > maxX || sy < 0.0 || sy > maxY) {
                        continue // Outside image bounds -> black (LED off)
                    }

                    val x0 = floor(sx).toInt()
                    val y0 = floor(sy).toInt()
                    val x1 = minOf(x0 + 1, image.width - 1)
                    val y1 = minOf(y0 + 1, image.height - 1)
                    val fx = sx - x0
                    val fy = sy - y0

                    val w00 = (1.0 - fx) * (1.0 - fy)
                    val w10 = fx * (1.0 - fy)
                    val w01 = (1.0 - fx) * fy
                    val w11 = fx * fy

                    val p00 = image.pixelAt(x0, y0)
                    val p10 = image.pixelAt(x1, y0)
                    val p01 = image.pixelAt(x0, y1)
                    val p11 = image.pixelAt(x1, y1)

                    // Alpha premultiplication: transparent pixels contribute 0 (LED off, I-04)
                    val a00 = ((p00 ushr 24) and 0xFF) / 255.0 * w00
                    val a10 = ((p10 ushr 24) and 0xFF) / 255.0 * w10
                    val a01 = ((p01 ushr 24) and 0xFF) / 255.0 * w01
                    val a11 = ((p11 ushr 24) and 0xFF) / 255.0 * w11

                    rAcc += ((p00 ushr 16) and 0xFF) * a00 +
                        ((p10 ushr 16) and 0xFF) * a10 +
                        ((p01 ushr 16) and 0xFF) * a01 +
                        ((p11 ushr 16) and 0xFF) * a11
                    gAcc += ((p00 ushr 8) and 0xFF) * a00 +
                        ((p10 ushr 8) and 0xFF) * a10 +
                        ((p01 ushr 8) and 0xFF) * a01 +
                        ((p11 ushr 8) and 0xFF) * a11
                    bAcc += (p00 and 0xFF) * a00 +
                        (p10 and 0xFF) * a10 +
                        (p01 and 0xFF) * a01 +
                        (p11 and 0xFF) * a11
                }

                val rOut = applyCurve(rAcc * invSamples, brightness, gamma, blackFloor)
                val gOut = applyCurve(gAcc * invSamples, brightness, gamma, blackFloor)
                val bOut = applyCurve(bAcc * invSamples, brightness, gamma, blackFloor)
                frame.setRgb(spoke, led, rOut, gOut, bOut)
            }
        }

        return ImagingResult.Success(frame)
    }

    /**
     * Flat 4-blade active-low bit-plane packer (`PolarFrame -> ByteArray(14400)` for Quad, I-06).
     */
    fun pack(frame: PolarFrame, reverse: Boolean = false): ByteArray {
        val ledCount = frame.ledCount
        val half = (ledCount + 1) / 2
        val outputHalf = outputHalfForLedCount(ledCount)
        val sliceBytes = outputHalf * 24
        val flat = ByteArray(QUARTER_SLICES * sliceBytes)

        for (s in 0 until QUARTER_SLICES) {
            val destSlice = if (reverse) QUARTER_SLICES - 1 - s else s
            var cursor = destSlice * sliceBytes

            for (k in 0 until half) {
                val innerLed = k
                val outerLed = k + half
                val hasOuter = outerLed < ledCount

                val in0 = frame.rgbAt(s, innerLed)
                val in1 = frame.rgbAt(s + 25, innerLed)
                val in2 = frame.rgbAt(s + 50, innerLed)
                val in3 = frame.rgbAt(s + 75, innerLed)

                val out0 = if (hasOuter) frame.rgbAt(s, outerLed) else 0
                val out1 = if (hasOuter) frame.rgbAt(s + 25, outerLed) else 0
                val out2 = if (hasOuter) frame.rgbAt(s + 50, outerLed) else 0
                val out3 = if (hasOuter) frame.rgbAt(s + 75, outerLed) else 0

                // Channel order: Red (shift 16), Green (shift 8), Blue (shift 0)
                for (chIdx in 0 until 3) {
                    val shift = (2 - chIdx) * 8
                    val c0 = (in0 ushr shift) and 0xFF
                    val c1 = (in1 ushr shift) and 0xFF
                    val c2 = (in2 ushr shift) and 0xFF
                    val c3 = (in3 ushr shift) and 0xFF

                    val o0 = (out0 ushr shift) and 0xFF
                    val o1 = (out1 ushr shift) and 0xFF
                    val o2 = (out2 ushr shift) and 0xFF
                    val o3 = (out3 ushr shift) and 0xFF

                    for (bit in 7 downTo 0) {
                        val b0 = ((c0 ushr bit) and 1) xor 1
                        val b1 = ((c1 ushr bit) and 1) xor 1
                        val b2 = ((c2 ushr bit) and 1) xor 1
                        val b3 = ((c3 ushr bit) and 1) xor 1

                        var packed = if (!reverse) {
                            (b0 shl 3) or (b1 shl 2) or (b2 shl 1) or b3
                        } else {
                            (b0 shl 2) or (b1 shl 3) or b2 or (b3 shl 1)
                        }

                        if (hasOuter) {
                            val b4 = ((o0 ushr bit) and 1) xor 1
                            val b5 = ((o1 ushr bit) and 1) xor 1
                            val b6 = ((o2 ushr bit) and 1) xor 1
                            val b7 = ((o3 ushr bit) and 1) xor 1

                            packed = packed or if (!reverse) {
                                (b4 shl 7) or (b5 shl 6) or (b6 shl 5) or (b7 shl 4)
                            } else {
                                (b4 shl 6) or (b5 shl 7) or (b6 shl 4) or (b7 shl 5)
                            }
                        }

                        flat[cursor++] = packed.toByte()
                    }
                }
            }
        }
        return flat
    }

    /**
     * Exact inverse polar decoder (`ByteArray(14400) -> PolarFrame`, I-01).
     * Guarantees bit-exact round-trip: `pack(decode(bytes, reverse), reverse) == bytes`.
     */
    fun decode(
        bytes: ByteArray,
        ledCount: Int = QUAD_LED_COUNT,
        hubOffset: Int = DEFAULT_HUB_OFFSET,
        reverse: Boolean = false,
    ): ImagingResult<PolarFrame> {
        if (ledCount <= 0 || ledCount > 64) {
            return ImagingResult.Failure(ImagingError.UnsupportedGeometry(ledCount))
        }
        val expected = expectedByteSize(ledCount)
        if (bytes.size != expected) {
            return ImagingResult.Failure(ImagingError.InvalidFrameBuffer(bytes.size, expected))
        }

        val half = (ledCount + 1) / 2
        val outputHalf = outputHalfForLedCount(ledCount)
        val sliceBytes = outputHalf * 24
        val frame = PolarFrame(ledCount = ledCount, hubOffset = hubOffset)

        for (s in 0 until QUARTER_SLICES) {
            val srcSlice = if (reverse) QUARTER_SLICES - 1 - s else s
            var cursor = srcSlice * sliceBytes

            for (k in 0 until half) {
                val innerLed = k
                val outerLed = k + half
                val hasOuter = outerLed < ledCount

                val inRgb = IntArray(4)
                val outRgb = IntArray(4)

                for (chIdx in 0 until 3) {
                    val shift = (2 - chIdx) * 8
                    var c0 = 0
                    var c1 = 0
                    var c2 = 0
                    var c3 = 0
                    var o0 = 0
                    var o1 = 0
                    var o2 = 0
                    var o3 = 0

                    for (bit in 7 downTo 0) {
                        val packed = bytes[cursor++].toInt() and 0xFF
                        val b0: Int
                        val b1: Int
                        val b2: Int
                        val b3: Int
                        if (!reverse) {
                            b0 = ((packed ushr 3) and 1) xor 1
                            b1 = ((packed ushr 2) and 1) xor 1
                            b2 = ((packed ushr 1) and 1) xor 1
                            b3 = (packed and 1) xor 1
                        } else {
                            b0 = ((packed ushr 2) and 1) xor 1
                            b1 = ((packed ushr 3) and 1) xor 1
                            b2 = (packed and 1) xor 1
                            b3 = ((packed ushr 1) and 1) xor 1
                        }
                        c0 = c0 or (b0 shl bit)
                        c1 = c1 or (b1 shl bit)
                        c2 = c2 or (b2 shl bit)
                        c3 = c3 or (b3 shl bit)

                        if (hasOuter) {
                            val b4: Int
                            val b5: Int
                            val b6: Int
                            val b7: Int
                            if (!reverse) {
                                b4 = ((packed ushr 7) and 1) xor 1
                                b5 = ((packed ushr 6) and 1) xor 1
                                b6 = ((packed ushr 5) and 1) xor 1
                                b7 = ((packed ushr 4) and 1) xor 1
                            } else {
                                b4 = ((packed ushr 6) and 1) xor 1
                                b5 = ((packed ushr 7) and 1) xor 1
                                b6 = ((packed ushr 4) and 1) xor 1
                                b7 = ((packed ushr 5) and 1) xor 1
                            }
                            o0 = o0 or (b4 shl bit)
                            o1 = o1 or (b5 shl bit)
                            o2 = o2 or (b6 shl bit)
                            o3 = o3 or (b7 shl bit)
                        }
                    }

                    inRgb[0] = inRgb[0] or (c0 shl shift)
                    inRgb[1] = inRgb[1] or (c1 shl shift)
                    inRgb[2] = inRgb[2] or (c2 shl shift)
                    inRgb[3] = inRgb[3] or (c3 shl shift)

                    if (hasOuter) {
                        outRgb[0] = outRgb[0] or (o0 shl shift)
                        outRgb[1] = outRgb[1] or (o1 shl shift)
                        outRgb[2] = outRgb[2] or (o2 shl shift)
                        outRgb[3] = outRgb[3] or (o3 shl shift)
                    }
                }

                frame.setPackedRgb(s, innerLed, inRgb[0])
                frame.setPackedRgb(s + 25, innerLed, inRgb[1])
                frame.setPackedRgb(s + 50, innerLed, inRgb[2])
                frame.setPackedRgb(s + 75, innerLed, inRgb[3])

                if (hasOuter) {
                    frame.setPackedRgb(s, outerLed, outRgb[0])
                    frame.setPackedRgb(s + 25, outerLed, outRgb[1])
                    frame.setPackedRgb(s + 50, outerLed, outRgb[2])
                    frame.setPackedRgb(s + 75, outerLed, outRgb[3])
                }
            }
        }

        return ImagingResult.Success(frame)
    }

    internal fun applyCurve(channel255: Double, brightness: Double, gamma: Double, blackFloor: Int): Int {
        if (channel255 <= 0.0 || brightness <= 0.0) return 0
        val normalized = (channel255 / 255.0).coerceIn(0.0, 1.0)
        val curved = if (gamma == 1.0) normalized else normalized.pow(gamma)
        val scaled = floor(curved * 255.0 * brightness).toInt().coerceIn(0, 255)
        return if (scaled <= blackFloor) 0 else scaled
    }
}
