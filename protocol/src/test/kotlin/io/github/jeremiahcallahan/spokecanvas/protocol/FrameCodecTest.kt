package io.github.jeremiahcallahan.spokecanvas.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameCodecTest {

    @Test
    fun `encode wraps payload with 6868 header, little-endian length, sum8 checksum, and 16 trailer`() {
        val payload = hexToBytes("01020202")
        val frame = FrameCodec.encode(payload)
        assertEquals("68680400010202020716", frame.toHex())
    }

    @Test
    fun `decode validates and extracts payload from valid frame`() {
        val raw = hexToBytes("686807000101010101010A1016")
        val result = FrameCodec.decode(raw)
        assertTrue(result is ProtocolResult.Success)
        val decoded = (result as ProtocolResult.Success).value
        assertEquals(0x01, decoded.opcode)
        assertEquals("0101010101010A", decoded.payload.toHex())
    }

    @Test
    fun `decode rejects frames that are too short, have bad header, trailer, length, or checksum`() {
        assertEquals(
            ProtocolResult.Failure(ProtocolError.TooShort(3)),
            FrameCodec.decode(byteArrayOf(0x68, 0x68, 0x00)),
        )
        assertEquals(
            ProtocolResult.Failure(ProtocolError.InvalidHeader),
            FrameCodec.decode(hexToBytes("67680400010202020716")),
        )
        assertEquals(
            ProtocolResult.Failure(ProtocolError.InvalidTrailer(0x15)),
            FrameCodec.decode(hexToBytes("68680400010202020715")),
        )
        assertEquals(
            ProtocolResult.Failure(ProtocolError.LengthMismatch(expected = 11, actual = 10)),
            FrameCodec.decode(hexToBytes("68680500010202020716")),
        )
        assertEquals(
            ProtocolResult.Failure(ProtocolError.BadChecksum(expected = 0x07, actual = 0x08)),
            FrameCodec.decode(hexToBytes("68680400010202020816")),
        )
    }

    @Test
    fun `chunkForBle splits frames into 20-byte slices`() {
        val frame = ByteArray(45) { it.toByte() }
        val chunks = FrameCodec.chunkForBle(frame, maxPacketSize = 20)
        assertEquals(3, chunks.size)
        assertEquals(20, chunks[0].size)
        assertEquals(20, chunks[1].size)
        assertEquals(5, chunks[2].size)
        assertArrayEquals(frame, chunks.reduce { acc, bytes -> acc + bytes })
    }

    @Test
    fun `reassembler stitches fragmented BLE notifications and skips leading noise`() {
        val frame1 = FrameCodec.encode(hexToBytes("010101010001010A"))
        val frame2 = FrameCodec.encode(hexToBytes("01010B0700"))
        val combined = byteArrayOf(0x00, 0x7F) + frame1 + frame2

        val reassembler = BleFrameReassembler()
        val emitted = mutableListOf<ProtocolResult<ProtocolFrame>>()

        // Feed in 5-byte fragments
        for (i in combined.indices step 5) {
            val end = minOf(i + 5, combined.size)
            emitted += reassembler.feed(combined.copyOfRange(i, end))
        }

        assertEquals(2, emitted.size)
        assertEquals(0x01, (emitted[0] as ProtocolResult.Success).value.opcode)
        assertEquals(0x0B, (emitted[1] as ProtocolResult.Success).value.opcode)
    }

    @Test
    fun `reassembler rejects frames claiming length beyond max allowed size`() {
        val reassembler = BleFrameReassembler(maxFrameBytes = 64)
        // Claims payload length 0x0500 (1280 bytes) -> total 1286 > 64
        val badHeader = hexToBytes("6868000501010101")
        val emitted = reassembler.feed(badHeader)
        assertEquals(1, emitted.size)
        assertTrue(emitted[0] is ProtocolResult.Failure)
        assertTrue((emitted[0] as ProtocolResult.Failure).error is ProtocolError.FrameTooLarge)
    }
}
