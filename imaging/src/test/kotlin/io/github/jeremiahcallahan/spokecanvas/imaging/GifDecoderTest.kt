package io.github.jeremiahcallahan.spokecanvas.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GifDecoderTest {

    @Test
    fun `decodes valid 2-frame animated GIF89a with frame delays and palette colors`() {
        val gifBytes = buildMinimalTwoFrameGif()
        val result = GifDecoder.decode(gifBytes)
        assertTrue("Expected Success, got $result", result is ImagingResult.Success)
        val media = (result as ImagingResult.Success).value

        assertEquals(2, media.frames.size)
        assertEquals(2, media.frames[0].image.width)
        assertEquals(2, media.frames[0].image.height)
        assertEquals(150, media.frames[0].delayMs)
        assertEquals(250, media.frames[1].delayMs)

        // Frame 0 is solid red (#FF0000), Frame 1 is solid blue (#0000FF)
        assertEquals(0xFFFF0000.toInt(), media.frames[0].image.pixels[0])
        assertEquals(0xFF0000FF.toInt(), media.frames[1].image.pixels[0])
    }

    @Test
    fun `rejects invalid GIF header and oversized payloads`() {
        assertEquals(
            ImagingResult.Failure(ImagingError.InvalidGif("Missing GIF87a/GIF89a header")),
            GifDecoder.decode("NOT_A_GIF".encodeToByteArray()),
        )

        val tooLarge = ByteArray(GifDecoder.MAX_GIF_BYTES + 1)
        assertEquals(
            ImagingResult.Failure(ImagingError.FileTooLarge(tooLarge.size, GifDecoder.MAX_GIF_BYTES)),
            GifDecoder.decode(tooLarge),
        )
    }

    /**
     * Constructs a standards-compliant 2x2 2-frame GIF89a in pure code (zero external fixtures):
     * Palette: index 0 = Red (FF 00 00), index 1 = Blue (00 00 FF)
     * Frame 0: delay 15 (150 ms), 4 pixels of index 0
     * Frame 1: delay 25 (250 ms), 4 pixels of index 1
     */
    private fun buildMinimalTwoFrameGif(): ByteArray {
        val out = mutableListOf<Byte>()
        fun add(vararg bytes: Int) = bytes.forEach { out.add(it.toByte()) }

        // Header: "GIF89a"
        "GIF89a".encodeToByteArray().forEach { out.add(it) }
        // Logical Screen Descriptor: 2x2, GCT flag=1, colorRes=0, sort=0, size=0 (2 colors)
        add(0x02, 0x00, 0x02, 0x00, 0x80, 0x00, 0x00)
        // Global Color Table: 0=Red, 1=Blue
        add(0xFF, 0x00, 0x00, 0x00, 0x00, 0xFF)

        // Frame 0: GCE (delay=15 -> 150ms)
        add(0x21, 0xF9, 0x04, 0x00, 0x0F, 0x00, 0x00, 0x00)
        // Image Descriptor (0,0, 2x2)
        add(0x2C, 0x00, 0x00, 0x00, 0x00, 0x02, 0x00, 0x02, 0x00, 0x00)
        // LZW min code size = 2; codes: clear(4)[3b], 0[3b], 0[3b], 0[3b] (codeSize->4), 0[4b], eoi(5)[4b]
        val lzw0 = packBits(4 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 4, 5 to 4)
        add(0x02, lzw0.size)
        lzw0.forEach { out.add(it) }
        add(0x00)

        // Frame 1: GCE (delay=25 -> 250ms)
        add(0x21, 0xF9, 0x04, 0x00, 0x19, 0x00, 0x00, 0x00)
        // Image Descriptor (0,0, 2x2)
        add(0x2C, 0x00, 0x00, 0x00, 0x00, 0x02, 0x00, 0x02, 0x00, 0x00)
        // LZW min code size = 2; codes: clear(4)[3b], 1[3b], 1[3b], 1[3b] (codeSize->4), 1[4b], eoi(5)[4b]
        val lzw1 = packBits(4 to 3, 1 to 3, 1 to 3, 1 to 3, 1 to 4, 5 to 4)
        add(0x02, lzw1.size)
        lzw1.forEach { out.add(it) }
        add(0x00)

        // Trailer
        add(0x3B)
        return out.toByteArray()
    }

    private fun packBits(vararg items: Pair<Int, Int>): ByteArray {
        val bytes = mutableListOf<Byte>()
        var buf = 0
        var bits = 0
        for ((value, width) in items) {
            buf = buf or (value shl bits)
            bits += width
            while (bits >= 8) {
                bytes.add((buf and 0xFF).toByte())
                buf = buf ushr 8
                bits -= 8
            }
        }
        if (bits > 0) bytes.add((buf and 0xFF).toByte())
        return bytes.toByteArray()
    }
}
