package io.github.jeremiahcallahan.spokecanvas.imaging

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Baseline Swaglight Quad polar LED encoder faithful to `Balight.encodeImagePattern`
 * (docs/protocol.md §6).
 *
 * Produces a 14,400-byte active-low RGB bit-plane buffer (`25 slices × 24 pairs × 24 bytes`)
 * for the Quad's 47-LED 4-blade hardware geometry.
 */
object PolarEncoder {
    const val QUAD_LED_COUNT: Int = 47
    const val DEFAULT_HUB_OFFSET: Int = 19
    const val QUARTER_SLICES: Int = 25
    const val TOTAL_SPOKES: Int = QUARTER_SLICES * 4 // 100
    const val BRIGHTNESS_SAFETY_SCALE: Double = 0.3
    const val QUAD_FRAME_BYTES: Int = 14_400

    fun encode(
        image: RgbaImage,
        brightnessPercent: Int = 100,
        ledCount: Int = QUAD_LED_COUNT,
        hubOffset: Int = DEFAULT_HUB_OFFSET,
        reverse: Boolean = false,
    ): ImagingResult<ByteArray> {
        if (ledCount <= 0 || ledCount > 64) {
            return ImagingResult.Failure(ImagingError.UnsupportedGeometry(ledCount))
        }
        val clampedPct = brightnessPercent.coerceIn(0, 100)
        val brightness = (clampedPct / 100.0) * BRIGHTNESS_SAFETY_SCALE

        val outerRadius = ledCount + hubOffset
        val scaled = scaleToEvenDiameter(image, targetMinSide = 2 * outerRadius)
        val w = scaled.width
        val h = scaled.height
        val cx = w / 2.0
        val cy = h / 2.0

        val rGrid = Array(TOTAL_SPOKES) { IntArray(outerRadius) }
        val gGrid = Array(TOTAL_SPOKES) { IntArray(outerRadius) }
        val bGrid = Array(TOTAL_SPOKES) { IntArray(outerRadius) }

        val angleStep = (2.0 * PI) / TOTAL_SPOKES
        for (spoke in 0 until TOTAL_SPOKES) {
            val angle = spoke * angleStep + (PI / 2.0)
            val cosA = cos(angle)
            val sinA = sin(angle)

            for (r in (hubOffset + 1)..outerRadius) {
                val row = r * cosA + cy
                val col = -r * sinA + cx
                val r0 = floor(row).toInt()
                val r1 = ceil(row).toInt()
                val c0 = floor(col).toInt()
                val c1 = ceil(col).toInt()

                if (r0 < 1 || r1 > h || c0 < 1 || c1 > w) {
                    continue
                }

                val w00 = circleWeight(hypot(row - r0, col - c0))
                val w10 = circleWeight(hypot(row - r1, col - c0))
                val w01 = circleWeight(hypot(row - r0, col - c1))
                val w11 = circleWeight(hypot(row - r1, col - c1))
                val totalW = w00 + w10 + w01 + w11
                if (totalW <= 0.0) continue

                val norm = brightness / totalW
                val p00 = scaled.pixelAt(c0 - 1, r0 - 1)
                val p10 = scaled.pixelAt(c0 - 1, r1 - 1)
                val p01 = scaled.pixelAt(c1 - 1, r0 - 1)
                val p11 = scaled.pixelAt(c1 - 1, r1 - 1)

                val red = (((p00 ushr 16) and 0xFF) * w00 +
                    ((p10 ushr 16) and 0xFF) * w10 +
                    ((p01 ushr 16) and 0xFF) * w01 +
                    ((p11 ushr 16) and 0xFF) * w11) * norm
                val green = (((p00 ushr 8) and 0xFF) * w00 +
                    ((p10 ushr 8) and 0xFF) * w10 +
                    ((p01 ushr 8) and 0xFF) * w01 +
                    ((p11 ushr 8) and 0xFF) * w11) * norm
                val blue = ((p00 and 0xFF) * w00 +
                    (p10 and 0xFF) * w10 +
                    (p01 and 0xFF) * w01 +
                    (p11 and 0xFF) * w11) * norm

                rGrid[spoke][r - 1] = red.toInt().coerceIn(0, 255)
                gGrid[spoke][r - 1] = green.toInt().coerceIn(0, 255)
                bGrid[spoke][r - 1] = blue.toInt().coerceIn(0, 255)
            }
        }

        val half = (ledCount + 1) / 2
        val outputHalf = when {
            ledCount > 32 -> 24
            ledCount > 12 -> 16
            ledCount > 8 -> 12
            else -> 8
        }
        val sliceBytes = outputHalf * 24
        val slices = Array(QUARTER_SLICES) { ByteArray(sliceBytes) }

        val channels = arrayOf(rGrid, gGrid, bGrid)
        for (s in 0 until QUARTER_SLICES) {
            val sliceOut = slices[s]
            var cursor = 0
            for (k in 0 until half) {
                val rIn = k + hubOffset
                val rOut = rIn + half
                val hasOuter = rOut < outerRadius

                for (ch in channels) {
                    for (bit in 7 downTo 0) {
                        val b0 = (ch[s][rIn] ushr bit) and 1
                        val b1 = (ch[s + 25][rIn] ushr bit) and 1
                        val b2 = (ch[s + 50][rIn] ushr bit) and 1
                        val b3 = (ch[s + 75][rIn] ushr bit) and 1

                        var packed = if (!reverse) {
                            ((b0 xor 1) shl 3) or
                                ((b1 xor 1) shl 2) or
                                ((b2 xor 1) shl 1) or
                                (b3 xor 1)
                        } else {
                            ((b0 xor 1) shl 2) or
                                ((b1 xor 1) shl 3) or
                                ((b2 xor 1) shl 0) or
                                ((b3 xor 1) shl 1)
                        }

                        if (hasOuter) {
                            val b4 = (ch[s][rOut] ushr bit) and 1
                            val b5 = (ch[s + 25][rOut] ushr bit) and 1
                            val b6 = (ch[s + 50][rOut] ushr bit) and 1
                            val b7 = (ch[s + 75][rOut] ushr bit) and 1

                            packed = packed or if (!reverse) {
                                ((b4 xor 1) shl 7) or
                                    ((b5 xor 1) shl 6) or
                                    ((b6 xor 1) shl 5) or
                                    ((b7 xor 1) shl 4)
                            } else {
                                ((b4 xor 1) shl 6) or
                                    ((b5 xor 1) shl 7) or
                                    ((b6 xor 1) shl 4) or
                                    ((b7 xor 1) shl 5)
                            }
                        }

                        sliceOut[cursor++] = packed.toByte()
                    }
                }
            }
        }

        if (reverse) {
            for (s in 0 until (QUARTER_SLICES / 2)) {
                val tmp = slices[s]
                slices[s] = slices[QUARTER_SLICES - 1 - s]
                slices[QUARTER_SLICES - 1 - s] = tmp
            }
        }

        val flat = ByteArray(QUARTER_SLICES * sliceBytes)
        for (s in 0 until QUARTER_SLICES) {
            slices[s].copyInto(flat, destinationOffset = s * sliceBytes)
        }
        return ImagingResult.Success(flat)
    }

    private fun circleWeight(d: Double): Double =
        if (d < 1.0) 0.5 * acos(d) - 0.5 * d * sqrt(1.0 - d * d) else 0.0

    private fun scaleToEvenDiameter(src: RgbaImage, targetMinSide: Int): RgbaImage {
        val minSide = minOf(src.width, src.height)
        val scale = targetMinSide.toDouble() / minSide.toDouble()
        val dstW = (floor(src.width * scale).toInt() and 1.inv()).coerceAtLeast(2)
        val dstH = (floor(src.height * scale).toInt() and 1.inv()).coerceAtLeast(2)
        if (dstW == src.width && dstH == src.height) return src

        val out = IntArray(dstW * dstH)
        val xRatio = src.width.toDouble() / dstW.toDouble()
        val yRatio = src.height.toDouble() / dstH.toDouble()

        for (y in 0 until dstH) {
            val sy = ((y + 0.5) * yRatio - 0.5).coerceIn(0.0, (src.height - 1).toDouble())
            val y0 = floor(sy).toInt()
            val y1 = minOf(y0 + 1, src.height - 1)
            val fy = sy - y0
            for (x in 0 until dstW) {
                val sx = ((x + 0.5) * xRatio - 0.5).coerceIn(0.0, (src.width - 1).toDouble())
                val x0 = floor(sx).toInt()
                val x1 = minOf(x0 + 1, src.width - 1)
                val fx = sx - x0

                val c00 = src.pixelAt(x0, y0)
                val c10 = src.pixelAt(x1, y0)
                val c01 = src.pixelAt(x0, y1)
                val c11 = src.pixelAt(x1, y1)

                val r = bilerp((c00 ushr 16) and 0xFF, (c10 ushr 16) and 0xFF, (c01 ushr 16) and 0xFF, (c11 ushr 16) and 0xFF, fx, fy)
                val g = bilerp((c00 ushr 8) and 0xFF, (c10 ushr 8) and 0xFF, (c01 ushr 8) and 0xFF, (c11 ushr 8) and 0xFF, fx, fy)
                val b = bilerp(c00 and 0xFF, c10 and 0xFF, c01 and 0xFF, c11 and 0xFF, fx, fy)
                out[y * dstW + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return (RgbaImage.create(dstW, dstH, out) as ImagingResult.Success).value
    }

    private fun bilerp(c00: Int, c10: Int, c01: Int, c11: Int, fx: Double, fy: Double): Int {
        val top = c00 + (c10 - c00) * fx
        val bot = c01 + (c11 - c01) * fx
        return (top + (bot - top) * fy).toInt().coerceIn(0, 255)
    }
}
