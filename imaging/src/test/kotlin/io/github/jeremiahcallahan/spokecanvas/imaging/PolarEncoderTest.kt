package io.github.jeremiahcallahan.spokecanvas.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PolarEncoderTest {

    @Test
    fun `encode solid black image produces 14400 bytes with active-low all-off pattern`() {
        val black = RgbaImage.solid(width = 132, height = 132, argb = 0xFF000000.toInt())
        val result = PolarEncoder.encode(black, brightnessPercent = 100, reverse = false)
        assertTrue(result is ImagingResult.Success)
        val encoded = (result as ImagingResult.Success).value
        assertEquals(14_400, encoded.size)

        // For every quarter-slice (25 slices), pairs k=0..22 have both inner+outer LEDs -> 0xFF;
        // pair k=23 has only inner LEDs (rOut == 66 >= outerRadius) -> 0x0F.
        for (slice in 0 until 25) {
            val sliceBase = slice * 24 * 24
            for (k in 0 until 24) {
                val expected = if (k < 23) 0xFF.toByte() else 0x0F.toByte()
                for (chBit in 0 until 24) {
                    assertEquals(
                        "slice=$slice k=$k chBit=$chBit",
                        expected,
                        encoded[sliceBase + k * 24 + chBit],
                    )
                }
            }
        }
    }

    @Test
    fun `encode solid white at 100 percent brightness matches exact 0_30 scaled active-low bit planes`() {
        val white = RgbaImage.solid(width = 132, height = 132, argb = 0xFFFFFFFF.toInt())
        val encoded = (PolarEncoder.encode(white, brightnessPercent = 100, reverse = false) as ImagingResult.Success).value
        assertEquals(14_400, encoded.size)

        // 255 * 0.30 = 76.5 -> truncated to 76 (0b0100_1100): bits 6, 3, 2 are 1 (active-low -> 0x00)
        // Bits 7, 5, 4, 1, 0 are 0 (active-low -> 0xFF for k<23, 0x0F for k==23)
        val expectedBitsOn = setOf(6, 3, 2)
        for (channel in 0 until 3) {
            for (bitIdx in 0 until 8) {
                val bitPosition = 7 - bitIdx
                val expectedPair0 = if (bitPosition in expectedBitsOn) 0x00.toByte() else 0xFF.toByte()
                val expectedPair23 = if (bitPosition in expectedBitsOn) 0x00.toByte() else 0x0F.toByte()
                assertEquals(
                    "pair0 ch=$channel bit=$bitPosition",
                    expectedPair0,
                    encoded[channel * 8 + bitIdx],
                )
                assertEquals(
                    "pair23 ch=$channel bit=$bitPosition",
                    expectedPair23,
                    encoded[23 * 24 + channel * 8 + bitIdx],
                )
            }
        }
    }

    @Test
    fun `zero brightness turns all LEDs off`() {
        val white = RgbaImage.solid(width = 132, height = 132, argb = 0xFFFFFFFF.toInt())
        val black = RgbaImage.solid(width = 132, height = 132, argb = 0xFF000000.toInt())

        val zeroBright = (PolarEncoder.encode(white, brightnessPercent = 0) as ImagingResult.Success).value
        val allBlack = (PolarEncoder.encode(black, brightnessPercent = 100) as ImagingResult.Success).value
        assertTrue(zeroBright.contentEquals(allBlack))
    }

    @Test
    fun `reverse mode mirrors slices and swaps blade bit pairs`() {
        // Asymmetric red-only top-right quadrant image
        val pixels = IntArray(132 * 132) { 0xFF000000.toInt() }
        for (y in 0 until 66) {
            for (x in 66 until 132) {
                pixels[y * 132 + x] = 0xFFFF0000.toInt()
            }
        }
        val img = (RgbaImage.create(132, 132, pixels) as ImagingResult.Success).value

        val normal = (PolarEncoder.encode(img, brightnessPercent = 100, reverse = false) as ImagingResult.Success).value
        val reversed = (PolarEncoder.encode(img, brightnessPercent = 100, reverse = true) as ImagingResult.Success).value

        assertEquals(14_400, normal.size)
        assertEquals(14_400, reversed.size)
        assertFalse(normal.contentEquals(reversed))

        // Verify slice 0 of reversed corresponds to bit-pair-swapped slice 24 of normal
        val sliceSize = 24 * 24
        for (i in 0 until sliceSize) {
            val nByte = normal[24 * sliceSize + i].toInt() and 0xFF
            val swapped =
                ((nByte and 0x08) shr 1) or ((nByte and 0x04) shl 1) or
                    ((nByte and 0x02) shr 1) or ((nByte and 0x01) shl 1) or
                    ((nByte and 0x80) shr 1) or ((nByte and 0x40) shl 1) or
                    ((nByte and 0x20) shr 1) or ((nByte and 0x10) shl 1)
            assertEquals("slice0 byte $i", swapped.toByte(), reversed[i])
        }
    }

    @Test
    fun `rejects invalid or oversized image dimensions`() {
        val zero = RgbaImage.create(0, 100, IntArray(0))
        assertEquals(ImagingResult.Failure(ImagingError.InvalidDimensions(0, 100)), zero)

        val tooBig = RgbaImage.create(5000, 5000, IntArray(0))
        assertTrue(tooBig is ImagingResult.Failure)
    }
}
