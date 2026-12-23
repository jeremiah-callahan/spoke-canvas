package io.github.jeremiahcallahan.spokecanvas.protocol

/**
 * Wire command builders and response parsers for Swaglight Quad (`S` / Super Mode).
 * Every header, offset, and byte layout traces directly to `docs/protocol.md` §4–§5.
 */
object SwaglightCommands {
    const val OPCODE_INIT: Int = 0x01
    const val OPCODE_GET_DEVICE_INFO: Int = 0x02
    const val OPCODE_TRANS_RES: Int = 0x03
    const val OPCODE_OPEN_RES: Int = 0x04
    const val OPCODE_CLOSE_RES: Int = 0x05
    const val OPCODE_LOCK: Int = 0x06
    const val OPCODE_UNLOCK: Int = 0x07
    const val OPCODE_REQUEST_SEND_RES: Int = 0x08
    const val OPCODE_PLAY_RES: Int = 0x09
    const val OPCODE_DEL_RES: Int = 0x0A
    const val OPCODE_SLEEP: Int = 0x0B
    const val OPCODE_WAKE: Int = 0x0C
    const val OPCODE_CHANGE_DEV_NAME: Int = 0x0D
    const val OPCODE_ALERT: Int = 0x0F
    const val OPCODE_SPEED_INFO: Int = 0x10
    const val OPCODE_CONFIG_SLEEP: Int = 0x11
    const val OPCODE_HALL_FAULT: Int = 0x12

    const val MAX_CHUNK_BYTES: Int = 1000
    const val DEFAULT_FORMAT_TYPE: Int = 0x1F
    const val MAX_DEVICE_NAME_BYTES: Int = 25
    const val MIN_GIF_PLAY_GAP_MS: Int = 200

    private val HDR_INIT = byteArrayOf(0x01, 0x01, 0x01, 0x01)
    private val HDR_GET_INFO = byteArrayOf(0x01, 0x02, 0x02, 0x02)
    private val HDR_TRANS_RES = byteArrayOf(0x01, 0x01, 0x03, 0x03)
    private val HDR_OPEN_RES = byteArrayOf(0x01, 0x03, 0x04, 0x03)
    private val HDR_CLOSE_RES = byteArrayOf(0x01, 0x01, 0x05, 0x03)
    private val HDR_LOCK = byteArrayOf(0x01, 0x01, 0x06, 0x04)
    private val HDR_UNLOCK = byteArrayOf(0x01, 0x01, 0x07, 0x04)
    private val HDR_REQUEST_SEND_RES = byteArrayOf(0x01, 0x01, 0x08, 0x03)
    private val HDR_PLAY_RES = byteArrayOf(0x01, 0x01, 0x09, 0x05)
    private val HDR_DEL_RES = byteArrayOf(0x01, 0x01, 0x0A, 0x06)
    private val HDR_SLEEP = byteArrayOf(0x01, 0x01, 0x0B, 0x07)
    private val HDR_WAKE = byteArrayOf(0x01, 0x01, 0x0C, 0x07)
    private val HDR_CHANGE_NAME = byteArrayOf(0x01, 0x01, 0x0D, 0x08)
    private val HDR_CONFIG_SLEEP = byteArrayOf(0x01, 0x01, 0x11, 0x0C)

    fun initDevice(mainVersion: Int = 1, minVersion: Int = 1, maxPduFlag: Int = 10): ByteArray {
        val args = byteArrayOf(mainVersion.toByte(), minVersion.toByte(), maxPduFlag.toByte())
        return FrameCodec.encode(HDR_INIT + args)
    }

    fun getDeviceInfo(): ByteArray = FrameCodec.encode(HDR_GET_INFO)

    fun requestSendRes(
        type: ResourceType,
        frameCount: Int,
        playGapMs: Int,
        resourceId: ResourceId,
        encrypt: Boolean,
    ): ByteArray {
        require(frameCount in 1..255) { "frameCount must be 1..255" }
        val args = ByteArray(4 + ResourceId.BYTE_LENGTH)
        args[0] = type.wireValue.toByte()
        args[1] = frameCount.toByte()
        writeU16Le(args, 2, playGapMs)
        resourceId.toBytes().copyInto(args, destinationOffset = 4)
        return encodeWithOptionalAes(HDR_REQUEST_SEND_RES, args, encrypt)
    }

    fun openRes(
        frameIndex: Int,
        formatType: Int = DEFAULT_FORMAT_TYPE,
        frameByteSize: Int,
        encrypt: Boolean,
    ): ByteArray {
        val args = ByteArray(6)
        args[0] = frameIndex.toByte()
        args[1] = formatType.toByte()
        writeU32Le(args, 2, frameByteSize)
        return encodeWithOptionalAes(HDR_OPEN_RES, args, encrypt)
    }

    fun transRes(
        offset: Int,
        chunk: ByteArray,
        checksumMode: TransResChecksumMode = TransResChecksumMode.STANDARD,
    ): ByteArray {
        require(chunk.size in 1..MAX_CHUNK_BYTES) { "Chunk size must be 1..$MAX_CHUNK_BYTES" }
        val payload = ByteArray(4 + 6 + chunk.size)
        HDR_TRANS_RES.copyInto(payload, destinationOffset = 0)
        writeU32Le(payload, 4, offset)
        writeU16Le(payload, 8, chunk.size)
        chunk.copyInto(payload, destinationOffset = 10)
        val csumLen = when (checksumMode) {
            TransResChecksumMode.STANDARD -> payload.size
            TransResChecksumMode.LEGACY_OMIT_LAST_4 -> (payload.size - 4).coerceAtLeast(0)
        }
        return FrameCodec.encode(payload, checksumByteCount = csumLen)
    }

    fun closeRes(frameIndex: Int, encrypt: Boolean): ByteArray =
        encodeWithOptionalAes(HDR_CLOSE_RES, byteArrayOf(frameIndex.toByte()), encrypt)

    fun playRes(
        resourceIds: List<ResourceId>,
        intervalMs: Int = 3000,
        encrypt: Boolean,
    ): ByteArray {
        require(resourceIds.size in 1..DeviceInfo.MAX_STORED_SLOTS) {
            "playRes requires 1..${DeviceInfo.MAX_STORED_SLOTS} resource IDs"
        }
        val playType = if (resourceIds.size == 1) 0 else 1
        val args = ByteArray(4 + DeviceInfo.MAX_STORED_SLOTS * ResourceId.BYTE_LENGTH) { 0xFF.toByte() }
        args[0] = playType.toByte()
        args[1] = resourceIds.size.toByte()
        writeU16Le(args, 2, intervalMs)
        resourceIds.forEachIndexed { idx, id ->
            id.toBytes().copyInto(args, destinationOffset = 4 + idx * ResourceId.BYTE_LENGTH)
        }
        return encodeWithOptionalAes(HDR_PLAY_RES, args, encrypt)
    }

    fun deleteRes(resourceIds: List<ResourceId>, encrypt: Boolean): ByteArray {
        require(resourceIds.size in 1..DeviceInfo.MAX_STORED_SLOTS) {
            "deleteRes requires 1..${DeviceInfo.MAX_STORED_SLOTS} resource IDs"
        }
        val args = ByteArray(2 + DeviceInfo.MAX_STORED_SLOTS * ResourceId.BYTE_LENGTH) { 0xFF.toByte() }
        args[0] = 0 // delType = selected
        args[1] = resourceIds.size.toByte()
        resourceIds.forEachIndexed { idx, id ->
            id.toBytes().copyInto(args, destinationOffset = 2 + idx * ResourceId.BYTE_LENGTH)
        }
        return encodeWithOptionalAes(HDR_DEL_RES, args, encrypt)
    }

    fun deleteAllRes(encrypt: Boolean): ByteArray {
        val args = ByteArray(2 + DeviceInfo.MAX_STORED_SLOTS * ResourceId.BYTE_LENGTH) { 0xFF.toByte() }
        args[0] = 1 // delType = all
        args[1] = 0
        return encodeWithOptionalAes(HDR_DEL_RES, args, encrypt)
    }

    fun lock(): ByteArray = FrameCodec.encode(HDR_LOCK)

    fun unlock(): ByteArray = FrameCodec.encode(HDR_UNLOCK)

    fun sleep(): ByteArray = FrameCodec.encode(HDR_SLEEP)

    fun wake(): ByteArray = FrameCodec.encode(HDR_WAKE)

    fun configSleepMode(enable: Boolean, sleepSeconds: Int, encrypt: Boolean): ByteArray {
        val clamped = sleepSeconds.coerceIn(30, 0xFFFF)
        val args = ByteArray(3)
        args[0] = if (enable) 1 else 0
        writeU16Le(args, 1, clamped)
        return encodeWithOptionalAes(HDR_CONFIG_SLEEP, args, encrypt)
    }

    fun changeDeviceName(name: String, encrypt: Boolean): ByteArray {
        val raw = name.encodeToByteArray()
        val padded = ByteArray(MAX_DEVICE_NAME_BYTES)
        raw.copyInto(padded, endIndex = minOf(raw.size, MAX_DEVICE_NAME_BYTES))
        return encodeWithOptionalAes(HDR_CHANGE_NAME, padded, encrypt)
    }

    private fun encodeWithOptionalAes(header: ByteArray, args: ByteArray, encrypt: Boolean): ByteArray {
        val finalArgs = if (encrypt) AesPayloadCipher.encrypt(args) else args
        return FrameCodec.encode(header + finalArgs)
    }

    private fun writeU16Le(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = (value and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun writeU32Le(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = (value and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        dst[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        dst[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }
}

object SwaglightParsers {

    fun parseInitResponse(frame: ProtocolFrame): ProtocolResult<InitResponse> {
        if (frame.opcode != SwaglightCommands.OPCODE_INIT) {
            return ProtocolResult.Failure(ProtocolError.UnexpectedOpcode(SwaglightCommands.OPCODE_INIT, frame.opcode))
        }
        if (frame.payload.size < 8) {
            return ProtocolResult.Failure(ProtocolError.MalformedPayload("Init payload too short: ${frame.payload.size}"))
        }
        val status = FirmwareStatus.fromCode(frame.payload[4].toInt() and 0xFF)
        return ProtocolResult.Success(
            InitResponse(
                status = status,
                mainVersion = frame.payload[5].toInt() and 0xFF,
                minVersion = frame.payload[6].toInt() and 0xFF,
                maxPdu = frame.payload[7].toInt() and 0xFF,
            ),
        )
    }

    fun parseDeviceInfo(frame: ProtocolFrame): ProtocolResult<DeviceInfo> {
        if (frame.opcode != SwaglightCommands.OPCODE_GET_DEVICE_INFO) {
            return ProtocolResult.Failure(
                ProtocolError.UnexpectedOpcode(SwaglightCommands.OPCODE_GET_DEVICE_INFO, frame.opcode),
            )
        }
        val p = frame.payload
        // 4B header + 10B info fields = 14B minimum; full table adds 18 * 32B = 576B -> 590B
        if (p.size < 14) {
            return ProtocolResult.Failure(ProtocolError.MalformedPayload("DeviceInfo payload too short: ${p.size}"))
        }
        val errCode = p[4].toInt() and 0xFF
        if (errCode != FirmwareStatus.OK.code) {
            return ProtocolResult.Failure(ProtocolError.MalformedPayload("GetDeviceInfo firmware error: 0x${errCode.toString(16)}"))
        }
        val firstLedOffset = p[5].toInt() and 0xFF
        val ledNum = p[6].toInt() and 0xFF
        val regCovNum = p[7].toInt() and 0xFF
        val maxFrameCount = p[8].toInt() and 0xFF
        val batteryMv = (p[9].toInt() and 0xFF) or ((p[10].toInt() and 0xFF) shl 8)
        val isSleeping = (p[11].toInt() and 0xFF) != 0
        val isLocked = (p[12].toInt() and 0xFF) != 0
        val remainingCapacity = p[13].toInt() and 0xFF

        val storedIds = mutableListOf<ResourceId>()
        val slotStart = 14
        val slotCount = minOf(DeviceInfo.MAX_STORED_SLOTS, (p.size - slotStart) / ResourceId.BYTE_LENGTH)
        for (slot in 0 until slotCount) {
            val offset = slotStart + slot * ResourceId.BYTE_LENGTH
            val slice = p.copyOfRange(offset, offset + ResourceId.BYTE_LENGTH)
            val isEmpty = slice.all { it == 0xFF.toByte() } || slice.all { it == 0x00.toByte() }
            if (!isEmpty) {
                storedIds.add(ResourceId.fromBytes(slice))
            }
        }

        return ProtocolResult.Success(
            DeviceInfo(
                firstLedOffsetCenter = firstLedOffset,
                ledNumPerLightBar = ledNum,
                regCovNum = regCovNum,
                maxFrameCount = maxFrameCount,
                batteryMv = batteryMv,
                isSleeping = isSleeping,
                isLocked = isLocked,
                remainingCapacity = remainingCapacity,
                storedResourceIds = storedIds,
            ),
        )
    }

    fun parseStatus(frame: ProtocolFrame): ProtocolResult<FirmwareStatus> {
        val statusByte = frame.statusByte
            ?: return ProtocolResult.Failure(ProtocolError.MalformedPayload("Missing status byte"))
        return ProtocolResult.Success(FirmwareStatus.fromCode(statusByte))
    }

    fun parseUnsolicitedEvent(frame: ProtocolFrame): UnsolicitedEvent? = when (frame.opcode) {
        SwaglightCommands.OPCODE_ALERT -> UnsolicitedEvent.AntiTheftAlarm
        SwaglightCommands.OPCODE_SPEED_INFO -> {
            val raw = if (frame.payload.size > 4) {
                frame.payload.copyOfRange(4, frame.payload.size)
            } else {
                ByteArray(0)
            }
            val trimmed = raw
                .dropWhile { it == 0x00.toByte() || it == 0x20.toByte() }
                .dropLastWhile { it == 0x00.toByte() || it == 0x20.toByte() }
                .toByteArray()
            val isPrintableAscii = trimmed.isNotEmpty() && trimmed.all { b ->
                val c = b.toInt() and 0xFF
                c in 0x20..0x7E
            }
            val text = when {
                trimmed.isEmpty() -> ""
                isPrintableAscii -> trimmed.decodeToString()
                else -> "0x${raw.toHex()}"
            }
            UnsolicitedEvent.SpeedTelemetry(text)
        }
        SwaglightCommands.OPCODE_HALL_FAULT -> UnsolicitedEvent.HallSensorFault
        else -> null
    }
}
