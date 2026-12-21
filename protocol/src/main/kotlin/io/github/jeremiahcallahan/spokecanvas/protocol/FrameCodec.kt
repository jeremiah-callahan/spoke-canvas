package io.github.jeremiahcallahan.spokecanvas.protocol

/**
 * Decoded Swaglight wire frame (`68 68 [lenLE16] [payload] [sum8] 16`, docs/protocol.md §3.1).
 */
class ProtocolFrame(val payload: ByteArray) {
    val opcode: Int
        get() = payload[2].toInt() and 0xFF

    val statusByte: Int?
        get() = if (payload.size > 4) payload[4].toInt() and 0xFF else null

    override fun equals(other: Any?): Boolean =
        other is ProtocolFrame && payload.contentEquals(other.payload)

    override fun hashCode(): Int = payload.contentHashCode()

    override fun toString(): String = "ProtocolFrame(opcode=0x${opcode.toString(16)}, len=${payload.size})"
}

object FrameCodec {
    const val HEADER_BYTE: Byte = 0x68
    const val TRAILER_BYTE: Byte = 0x16
    const val MIN_FRAME_BYTES: Int = 10 // 2B header + 2B len + 4B cmd hdr + 1B csum + 1B trailer
    const val DEFAULT_BLE_PACKET_SIZE: Int = 20
    const val DEFAULT_MAX_FRAME_BYTES: Int = 2048

    fun encode(payload: ByteArray, checksumByteCount: Int = payload.size): ByteArray {
        require(payload.size in 4..0xFFFF) { "Payload size out of range: ${payload.size}" }
        require(checksumByteCount in 0..payload.size) { "Invalid checksumByteCount: $checksumByteCount" }

        val frame = ByteArray(payload.size + 6)
        frame[0] = HEADER_BYTE
        frame[1] = HEADER_BYTE
        frame[2] = (payload.size and 0xFF).toByte()
        frame[3] = ((payload.size ushr 8) and 0xFF).toByte()
        payload.copyInto(frame, destinationOffset = 4)
        frame[4 + payload.size] = sum8(payload, checksumByteCount).toByte()
        frame[5 + payload.size] = TRAILER_BYTE
        return frame
    }

    fun decode(raw: ByteArray): ProtocolResult<ProtocolFrame> {
        if (raw.size < MIN_FRAME_BYTES) {
            return ProtocolResult.Failure(ProtocolError.TooShort(raw.size))
        }
        if (raw[0] != HEADER_BYTE || raw[1] != HEADER_BYTE) {
            return ProtocolResult.Failure(ProtocolError.InvalidHeader)
        }
        val payloadLen = (raw[2].toInt() and 0xFF) or ((raw[3].toInt() and 0xFF) shl 8)
        val expectedTotal = payloadLen + 6
        if (raw.size != expectedTotal) {
            return ProtocolResult.Failure(ProtocolError.LengthMismatch(expectedTotal, raw.size))
        }
        val trailer = raw[raw.lastIndex]
        if (trailer != TRAILER_BYTE) {
            return ProtocolResult.Failure(ProtocolError.InvalidTrailer(trailer.toInt() and 0xFF))
        }
        val payload = raw.copyOfRange(4, 4 + payloadLen)
        val expectedChecksum = sum8(payload, payload.size)
        val actualChecksum = raw[4 + payloadLen].toInt() and 0xFF
        if (expectedChecksum != actualChecksum) {
            return ProtocolResult.Failure(ProtocolError.BadChecksum(expectedChecksum, actualChecksum))
        }
        return ProtocolResult.Success(ProtocolFrame(payload))
    }

    fun chunkForBle(frame: ByteArray, maxPacketSize: Int = DEFAULT_BLE_PACKET_SIZE): List<ByteArray> {
        require(maxPacketSize > 0) { "maxPacketSize must be positive" }
        val result = ArrayList<ByteArray>((frame.size + maxPacketSize - 1) / maxPacketSize)
        var offset = 0
        while (offset < frame.size) {
            val end = minOf(offset + maxPacketSize, frame.size)
            result.add(frame.copyOfRange(offset, end))
            offset = end
        }
        return result
    }

    internal fun sum8(data: ByteArray, count: Int): Int {
        var sum = 0
        for (i in 0 until count) {
            sum += data[i].toInt() and 0xFF
        }
        return sum and 0xFF
    }
}

/**
 * Reassembles fragmented BLE notifications (`0xFF01`) into validated [ProtocolFrame] instances.
 * Enforces [maxFrameBytes] to protect against untrusted/malformed BLE peers (GEMINI.md §9).
 */
class BleFrameReassembler(
    private val maxFrameBytes: Int = FrameCodec.DEFAULT_MAX_FRAME_BYTES,
) {
    private val buffer = ArrayList<Byte>(64)

    fun reset() {
        buffer.clear()
    }

    fun feed(packet: ByteArray): List<ProtocolResult<ProtocolFrame>> {
        for (b in packet) {
            buffer.add(b)
        }
        val out = mutableListOf<ProtocolResult<ProtocolFrame>>()
        while (true) {
            val headerIdx = findHeaderIndex()
            if (headerIdx < 0) {
                // Keep a single trailing 0x68 in case header splits across packets
                val keepLast = buffer.isNotEmpty() && buffer.last() == FrameCodec.HEADER_BYTE
                buffer.clear()
                if (keepLast) buffer.add(FrameCodec.HEADER_BYTE)
                break
            }
            if (headerIdx > 0) {
                discardPrefix(headerIdx)
            }
            if (buffer.size < 4) break

            val payloadLen = (buffer[2].toInt() and 0xFF) or ((buffer[3].toInt() and 0xFF) shl 8)
            val totalLen = payloadLen + 6
            if (totalLen > maxFrameBytes || payloadLen < 4) {
                discardPrefix(2)
                out.add(ProtocolResult.Failure(ProtocolError.FrameTooLarge(totalLen, maxFrameBytes)))
                continue
            }
            if (buffer.size < totalLen) break

            val raw = ByteArray(totalLen) { buffer[it] }
            discardPrefix(totalLen)
            out.add(FrameCodec.decode(raw))
        }
        return out
    }

    private fun findHeaderIndex(): Int {
        for (i in 0 until buffer.size - 1) {
            if (buffer[i] == FrameCodec.HEADER_BYTE && buffer[i + 1] == FrameCodec.HEADER_BYTE) {
                return i
            }
        }
        return -1
    }

    private fun discardPrefix(count: Int) {
        if (count >= buffer.size) {
            buffer.clear()
        } else {
            val remaining = buffer.subList(count, buffer.size).toList()
            buffer.clear()
            buffer.addAll(remaining)
        }
    }
}
