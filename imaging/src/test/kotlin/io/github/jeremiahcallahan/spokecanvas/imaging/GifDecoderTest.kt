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

        // Too-short header, invalid 0x0 screen dimensions, and empty-frame GIF
        assertTrue(GifDecoder.decode(byteArrayOf(1, 2, 3)) is ImagingResult.Failure)
        val badDim = "GIF89a".encodeToByteArray() + byteArrayOf(0, 0, 2, 0, 0, 0, 0, 0x3B)
        assertTrue(GifDecoder.decode(badDim) is ImagingResult.Failure)
        val noFrames = "GIF89a".encodeToByteArray() + byteArrayOf(2, 0, 2, 0, 0, 0, 0, 0x3B)
        assertTrue(GifDecoder.decode(noFrames) is ImagingResult.Failure)

        // Exceeding maxFrames limit returns TooManyFrames
        val twoFrame = buildMinimalTwoFrameGif()
        assertEquals(
            ImagingResult.Failure(ImagingError.TooManyFrames(2, 1)),
            GifDecoder.decode(twoFrame, maxFrames = 1),
        )
    }

    @Test
    fun `decodes GIF with disposal methods 2 and 3, transparency, local color table, and interlacing`() {
        val out = mutableListOf<Byte>()
        fun add(vararg bytes: Int) = bytes.forEach { out.add(it.toByte()) }

        // GIF89a 2x4 screen, no global color table (packed = 0x00)
        "GIF89a".encodeToByteArray().forEach { out.add(it) }
        add(0x02, 0x00, 0x04, 0x00, 0x00, 0x00, 0x00)

        // Comment extension (skipped)
        add(0x21, 0xFE, 0x02, 0x48, 0x69, 0x00)

        // Frame 0: GCE disposal=2 (clear to bg), transparent=false, delay=0 (default 100ms)
        add(0x21, 0xF9, 0x04, 0x08, 0x00, 0x00, 0x00, 0x00)
        // Image Descriptor: 2x4, Local Color Table (0x80) + Interlaced (0x40) -> 0xC0, size=2 colors
        add(0x2C, 0x00, 0x00, 0x00, 0x00, 0x02, 0x00, 0x04, 0x00, 0xC0)
        // LCT: 0=Green, 1=White
        add(0x00, 0xFF, 0x00, 0xFF, 0xFF, 0xFF)
        val lzw0 = packBits(4 to 3, 0 to 3, 0 to 3, 0 to 3, 0 to 4, 0 to 4, 0 to 4, 0 to 4, 0 to 4, 5 to 4)
        add(0x02, lzw0.size)
        lzw0.forEach { out.add(it) }
        add(0x00)

        // Frame 1: GCE disposal=3 (restore previous), transparentIndex=0 (hasTransparency=1)
        add(0x21, 0xF9, 0x04, 0x0D, 0x0A, 0x00, 0x00, 0x00)
        add(0x2C, 0x00, 0x00, 0x00, 0x00, 0x02, 0x00, 0x04, 0x00, 0x80)
        // LCT: 0=Transparent, 1=Yellow
        add(0x00, 0x00, 0x00, 0xFF, 0xFF, 0x00)
        val lzw1 = packBits(4 to 3, 0 to 3, 1 to 3, 0 to 3, 1 to 4, 0 to 4, 1 to 4, 0 to 4, 1 to 4, 5 to 4)
        add(0x02, lzw1.size)
        lzw1.forEach { out.add(it) }
        add(0x00)

        add(0x3B)

        val media = (GifDecoder.decode(out.toByteArray()) as ImagingResult.Success).value
        assertEquals(2, media.frames.size)
        assertEquals(100, media.frames[0].delayMs)
        assertEquals(0xFF00FF00.toInt(), media.frames[0].image.pixelAt(0, 0))
        // After disposal=2 cleared frame 0, pixel (0,0) in frame 1 is transparent -> stays black; (1,0) is yellow
        assertEquals(0xFF000000.toInt(), media.frames[1].image.pixelAt(0, 0))
        assertEquals(0xFFFFFF00.toInt(), media.frames[1].image.pixelAt(1, 0))
    }

    @Test
    fun `ImagingModels validate dimensions, equality, hashCode, and polar geometry`() {
        assertTrue(RgbaImage.create(0, 10, IntArray(0)) is ImagingResult.Failure)
        assertTrue(RgbaImage.create(4, 4, IntArray(8)) is ImagingResult.Failure)

        val pf1 = PolarFrame(ledCount = 4, hubOffset = 2, spokes = 4)
        pf1.setRgb(0, 0, 300, -5, 128)
        assertEquals(0x00FF0080, pf1.rgbAt(0, 0))
        val pf2 = PolarFrame(ledCount = 4, hubOffset = 2, spokes = 4)
        pf2.setPackedRgb(0, 0, 0xFFFF0080.toInt())
        assertEquals(pf1, pf2)
        assertEquals(pf1.hashCode(), pf2.hashCode())

        val ef1 = EncodedFrame(byteArrayOf(1, 2, 3), delayMs = 200)
        val ef2 = EncodedFrame(byteArrayOf(1, 2, 3), delayMs = 200)
        assertEquals(ef1, ef2)
        assertEquals(ef1.hashCode(), ef2.hashCode())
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
