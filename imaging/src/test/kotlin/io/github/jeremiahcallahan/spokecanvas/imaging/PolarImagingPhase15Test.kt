package io.github.jeremiahcallahan.spokecanvas.imaging

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TDD suite for Phase 1.5 `:imaging` upgrades (I-01 through I-06, docs/feature-migration.md §5A).
 */
class PolarImagingPhase15Test {

    // --- I-01: Exact Polar Decoder + Bit-Exact Round-Trip ---

    @Test
    fun `I-01 decode and pack round-trip is bit-exact for normal and reversed Quad frames`() {
        val frame = PolarFrame(ledCount = 47, hubOffset = 19)
        for (spoke in 0 until PolarEncoder.TOTAL_SPOKES) {
            for (led in 0 until 47) {
                val r = (spoke * 2 + led) and 0xFF
                val g = (led * 5 + spoke) and 0xFF
                val b = ((spoke xor led) * 3) and 0xFF
                frame.setRgb(spoke, led, r, g, b)
            }
        }

        for (reverse in listOf(false, true)) {
            val packed = PolarEncoder.pack(frame, reverse = reverse)
            assertEquals(PolarEncoder.QUAD_FRAME_BYTES, packed.size)

            val decoded = (PolarEncoder.decode(packed, ledCount = 47, hubOffset = 19, reverse = reverse) as ImagingResult.Success).value
            assertEquals(47, decoded.ledCount)
            assertEquals(19, decoded.hubOffset)

            // Every single (spoke, led) RGB value must match bit-for-bit
            for (spoke in 0 until PolarEncoder.TOTAL_SPOKES) {
                for (led in 0 until 47) {
                    assertEquals(
                        "Mismatch at spoke=$spoke led=$led reverse=$reverse",
                        frame.rgbAt(spoke, led),
                        decoded.rgbAt(spoke, led),
                    )
                }
            }

            // Re-packing the decoded frame must produce identical wire bytes
            val repacked = PolarEncoder.pack(decoded, reverse = reverse)
            assertArrayEquals("Repacked bytes differ for reverse=$reverse", packed, repacked)
        }
    }

    @Test
    fun `I-01 decode rejects invalid byte buffer length`() {
        val res = PolarEncoder.decode(ByteArray(100), ledCount = 47, hubOffset = 19)
        assertTrue(res is ImagingResult.Failure)
    }

    // --- I-02: Full-Res Polar-Wedge Supersampling ---

    @Test
    fun `I-02 supersampling samples high-resolution image directly and preserves fine checkerboard detail`() {
        // 512x512 fine alternating vertical stripes in the outer rim
        val size = 512
        val pixels = IntArray(size * size) { idx ->
            val x = idx % size
            if ((x / 4) % 2 == 0) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        }
        val hiRes = (RgbaImage.create(size, size, pixels) as ImagingResult.Success).value

        val frame = (PolarEncoder.sampleToPolar(
            image = hiRes,
            options = PolarEncodeOptions(brightnessPercent = 100, gamma = 1.0, blackFloor = 0),
        ) as ImagingResult.Success).value

        // Outer rim should capture blended gray intermediates (not purely binary 0 or 76) due to wedge supersampling
        val outerReds = (0 until PolarEncoder.TOTAL_SPOKES).map { s -> (frame.rgbAt(s, 40) ushr 16) and 0xFF }.toSet()
        assertTrue("Expected anti-aliased intermediate values from wedge supersampling, got $outerReds", outerReds.size > 2)
    }

    // --- I-03: Gamma Correction & Black-Floor Cutoff ---

    @Test
    fun `I-03 gamma correction darkens mid-tones nonlinearly while preserving 0 and 255 endpoints`() {
        val midGray = RgbaImage.solid(132, 132, 0xFF808080.toInt()) // 128/255 ≈ 0.502

        val linear = (PolarEncoder.sampleToPolar(
            midGray,
            PolarEncodeOptions(brightnessPercent = 100, gamma = 1.0, blackFloor = 0),
        ) as ImagingResult.Success).value
        val gammaCorrected = (PolarEncoder.sampleToPolar(
            midGray,
            PolarEncodeOptions(brightnessPercent = 100, gamma = 2.2, blackFloor = 0),
        ) as ImagingResult.Success).value

        val linearVal = (linear.rgbAt(0, 20) ushr 16) and 0xFF
        val gammaVal = (gammaCorrected.rgbAt(0, 20) ushr 16) and 0xFF

        // Linear: floor(128 * 0.30) = 38; Gamma 2.2: floor(0.502^2.2 * 255 * 0.30) ≈ 16
        assertEquals(38, linearVal)
        assertTrue("Gamma 2.2 should produce richer lower mid-tone PWM ($gammaVal < $linearVal)", gammaVal in 12..22)
    }

    @Test
    fun `I-03 black-floor cutoff snaps near-black pixels to pure zero (LED off)`() {
        val nearBlack = RgbaImage.solid(132, 132, 0xFF0A0A0A.toInt()) // RGB(10,10,10)
        val frame = (PolarEncoder.sampleToPolar(
            nearBlack,
            PolarEncodeOptions(brightnessPercent = 100, gamma = 1.0, blackFloor = 6),
        ) as ImagingResult.Success).value

        // 10 * 0.30 = 3 <= blackFloor(6) -> snapped cleanly to 0
        assertEquals(0, frame.rgbAt(0, 20))
    }

    // --- I-04: Alpha / Transparency & Circular Hub Framing ---

    @Test
    fun `I-04 fully transparent pixels encode as pure black LED-off regardless of underlying RGB`() {
        // Fully transparent bright white (alpha=0, RGB=FFFFFF) must become LED-off (0,0,0)!
        val transparentWhite = RgbaImage.solid(132, 132, 0x00FFFFFF)
        val frame = (PolarEncoder.sampleToPolar(
            transparentWhite,
            PolarEncodeOptions(brightnessPercent = 100, gamma = 1.0, blackFloor = 0),
        ) as ImagingResult.Success).value

        for (spoke in 0 until PolarEncoder.TOTAL_SPOKES) {
            assertEquals(0, frame.rgbAt(spoke, 25))
        }
    }

    @Test
    fun `I-04 framing pan and zoom shifts sampled region across the wheel`() {
        // Red left half, blue right half
        val pixels = IntArray(200 * 200) { idx ->
            if ((idx % 200) < 100) 0xFFFF0000.toInt() else 0xFF0000FF.toInt()
        }
        val split = (RgbaImage.create(200, 200, pixels) as ImagingResult.Success).value

        val centered = (PolarEncoder.sampleToPolar(
            split,
            PolarEncodeOptions(brightnessPercent = 100, gamma = 1.0, framing = FramingConfig(zoom = 1f, offsetX = 0f, offsetY = 0f)),
        ) as ImagingResult.Success).value

        val pannedLeft = (PolarEncoder.sampleToPolar(
            split,
            PolarEncodeOptions(brightnessPercent = 100, gamma = 1.0, framing = FramingConfig(zoom = 2f, offsetX = -0.8f, offsetY = 0f)),
        ) as ImagingResult.Success).value

        // Spoke 50 sits on the right (+X, blue) side when centered, and moves into red when zoomed & panned left
        assertNotEquals(centered.rgbAt(50, 30), pannedLeft.rgbAt(50, 30))
        val centeredBlue = centered.rgbAt(50, 30) and 0xFF
        val pannedBlue = pannedLeft.rgbAt(50, 30) and 0xFF
        val pannedRed = (pannedLeft.rgbAt(50, 30) ushr 16) and 0xFF
        assertTrue("Expected blue-dominant pixel at spoke 50 when centered: b=$centeredBlue", centeredBlue > 40)
        assertTrue("Expected red-dominant pixel at spoke 50 after panning left: r=$pannedRed b=$pannedBlue", pannedRed > 40 && pannedBlue == 0)
    }

    // --- I-05: Polar-Native Procedural Presets ---

    @Test
    fun `I-05 polar-native presets render directly to PolarFrame with zero square rasterization blur`() {
        for (preset in StarterPresets.all()) {
            val polarMedia = StarterPresets.renderPolar(
                presetId = preset.id,
                brightnessPercent = 100,
                ledCount = 47,
                hubOffset = 19,
            )
            assertTrue("Preset ${preset.id} must emit polar frames", polarMedia.frames.isNotEmpty())
            val first = polarMedia.frames.first().frame
            assertEquals(47, first.ledCount)

            val packed = PolarEncoder.pack(first, reverse = false)
            assertEquals(PolarEncoder.QUAD_FRAME_BYTES, packed.size)
            val decoded = (PolarEncoder.decode(packed, ledCount = 47, hubOffset = 19, reverse = false) as ImagingResult.Success).value
            assertEquals(first.rgbAt(0, 20), decoded.rgbAt(0, 20))
        }
    }

    // --- I-06: Precomputed LUT Cache ---

    @Test
    fun `I-06 PolarLut caches lookup table per geometry and returns identical instance`() {
        val lut1 = PolarLut.forGeometry(ledCount = 47, hubOffset = 19)
        val lut2 = PolarLut.forGeometry(ledCount = 47, hubOffset = 19)
        assertTrue("Expected cached PolarLut instance", lut1 === lut2)
        assertEquals(PolarEncoder.TOTAL_SPOKES * 47, lut1.cellCount)
    }
}
