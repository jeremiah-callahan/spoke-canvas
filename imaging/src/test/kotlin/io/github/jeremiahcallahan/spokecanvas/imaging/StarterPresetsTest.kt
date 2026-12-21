package io.github.jeremiahcallahan.spokecanvas.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StarterPresetsTest {

    @Test
    fun `built-in procedural presets provide at least 5 distinct clean-room patterns`() {
        val presets = StarterPresets.all()
        assertTrue(presets.size >= 5)
        assertEquals(presets.size, presets.map { it.id }.toSet().size)
    }

    @Test
    fun `every procedural preset generates deterministic non-blank frames that encode to 14400 bytes`() {
        for (preset in StarterPresets.all()) {
            val media1 = StarterPresets.render(preset.id)
            val media2 = StarterPresets.render(preset.id)

            assertTrue("Preset ${preset.id} must have frames", media1.frames.isNotEmpty())
            assertEquals(media1.frames.size, media2.frames.size)

            media1.frames.forEachIndexed { idx, frame ->
                assertTrue(frame.image.pixels.contentEquals(media2.frames[idx].image.pixels))
                // Must have more than one color (non-blank)
                assertTrue(frame.image.pixels.toSet().size > 2)

                val encoded = PolarEncoder.encode(frame.image, brightnessPercent = 100)
                assertTrue(encoded is ImagingResult.Success)
                assertEquals(14_400, (encoded as ImagingResult.Success).value.size)
            }
        }
    }
}
