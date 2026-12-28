package io.github.jeremiahcallahan.spokecanvas.core

import io.github.jeremiahcallahan.spokecanvas.protocol.AesPayloadCipher
import io.github.jeremiahcallahan.spokecanvas.protocol.BleFrameReassembler
import io.github.jeremiahcallahan.spokecanvas.protocol.DeviceInfo
import io.github.jeremiahcallahan.spokecanvas.protocol.EncryptionPolicy
import io.github.jeremiahcallahan.spokecanvas.protocol.FirmwareStatus
import io.github.jeremiahcallahan.spokecanvas.protocol.FrameCodec
import io.github.jeremiahcallahan.spokecanvas.protocol.ProtocolFrame
import io.github.jeremiahcallahan.spokecanvas.protocol.ProtocolResult
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceId
import io.github.jeremiahcallahan.spokecanvas.protocol.SwaglightCommands
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf

/**
 * Deterministic in-memory Swaglight Quad peripheral test double (GEMINI.md §5).
 * Simulates BLE GATT packet reassembly, Init/GetDeviceInfo, AES-128-ECB decryption,
 * 18-slot flash storage, deduplication (`0x05`), flash-full (`0x06`), chunk drops,
 * mid-transfer disconnects, and unsolicited `CMD 0x0F` anti-theft alarms.
 */
class FakeSwaglightPeripheral(
    val mainVersion: Int = 1,
    val minVersion: Int = 1,
    val maxPdu: Int = 10,
    var batteryMv: Int = 7800,
    var maxFrameCount: Int = 20,
    private var dropNextChunkAcks: Int = 0,
    private var simulateFlashFull: Boolean = false,
    private val disconnectAfterChunks: Int? = null,
    private val disconnectReason: String? = null,
    private val rxPacketSize: Int = FrameCodec.DEFAULT_BLE_PACKET_SIZE,
    private val emitUnsolicitedSpeedOnChunk: Int? = null,
    private val advertisedDevices: List<ScannedDevice> = listOf(
        ScannedDevice(
            address = "00:15:83:AA:BB:CC",
            name = "Swaglight123",
            rssi = -52,
            advertisedServiceUuids = setOf(BleServiceUuids.PRIMARY_SERVICE),
        ),
    ),
) : BleTransport {

    private val _isConnected = MutableStateFlow(false)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _incomingPackets = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1024)
    override val incomingPackets: Flow<ByteArray> = _incomingPackets.asSharedFlow()

    private val _lastDisconnectReason = MutableStateFlow<String?>(null)
    override val lastDisconnectReason: StateFlow<String?> = _lastDisconnectReason.asStateFlow()

    private val reassembler = BleFrameReassembler()
    private val storedIds = LinkedHashSet<ResourceId>()
    private var pendingUploadId: ResourceId? = null
    private var isSleeping: Boolean = false
    private var isLocked: Boolean = false

    val receivedOpcodes: MutableList<Int> = mutableListOf()
    var receivedChunkCount: Int = 0
        private set
    var deviceName: String = "Swaglight123"
        private set
    var autoSleepEnabled: Boolean = false
        private set
    var autoSleepSeconds: Int = 0
        private set
    var lastGifGapMs: Int = 0
        private set
    var lastPlayIntervalMs: Int = 0
        private set
    var lastPlayedIds: List<ResourceId> = emptyList()
        private set

    override fun scanDevices(): Flow<ScannedDevice> = flowOf(*advertisedDevices.toTypedArray())

    override suspend fun connect(address: String): BleResult<Unit> {
        reassembler.reset()
        _lastDisconnectReason.value = null
        _isConnected.value = true
        return BleResult.Success(Unit)
    }

    override suspend fun disconnect() {
        _isConnected.value = false
    }

    override suspend fun writePacket(packet: ByteArray): BleResult<Unit> {
        if (!_isConnected.value) return BleResult.Failure(BleError.Disconnected)
        for (decoded in reassembler.feed(packet)) {
            if (decoded is ProtocolResult.Success) {
                handleFrame(decoded.value)
            }
        }
        return BleResult.Success(Unit)
    }

    fun emitUnsolicitedAntiTheftAlarm() {
        emitFrame(FrameCodec.encode(byteArrayOf(0x01, 0x01, SwaglightCommands.OPCODE_ALERT.toByte(), 0x00, 0x01)))
    }

    fun emitUnsolicitedHallSensorFault() {
        emitFrame(FrameCodec.encode(byteArrayOf(0x01, 0x01, SwaglightCommands.OPCODE_HALL_FAULT.toByte(), 0x00, 0x01)))
    }

    fun emitUnsolicitedSpeedTelemetry(rawSpeedText: String) {
        val header = byteArrayOf(0x01, 0x01, SwaglightCommands.OPCODE_SPEED_INFO.toByte(), 0x00)
        emitFrame(FrameCodec.encode(header + rawSpeedText.encodeToByteArray()))
    }

    fun emitRawPacket(bytes: ByteArray) {
        _incomingPackets.tryEmit(bytes.copyOf())
    }

    private fun handleFrame(frame: ProtocolFrame) {
        val opcode = frame.opcode
        receivedOpcodes.add(opcode)
        val encrypted = EncryptionPolicy.requiresEncryption(mainVersion, minVersion)
        val rawArgs = frame.payload.copyOfRange(4, frame.payload.size)

        when (opcode) {
            SwaglightCommands.OPCODE_INIT -> {
                val payload = byteArrayOf(
                    0x01, 0x01, 0x01, 0x01,
                    FirmwareStatus.OK.code.toByte(),
                    mainVersion.toByte(),
                    minVersion.toByte(),
                    maxPdu.toByte(),
                )
                emitFrame(FrameCodec.encode(payload))
            }

            SwaglightCommands.OPCODE_GET_DEVICE_INFO -> {
                val args = ByteArray(10 + DeviceInfo.MAX_STORED_SLOTS * ResourceId.BYTE_LENGTH) { 0xFF.toByte() }
                args[0] = FirmwareStatus.OK.code.toByte()
                args[1] = 19 // firstLedOffsetCenter
                args[2] = 47 // ledNumPerLightBar
                args[3] = 25 // regCovNum
                args[4] = maxFrameCount.toByte()
                args[5] = (batteryMv and 0xFF).toByte()
                args[6] = ((batteryMv ushr 8) and 0xFF).toByte()
                args[7] = if (isSleeping) 1 else 0
                args[8] = if (isLocked) 1 else 0
                args[9] = (DeviceInfo.MAX_STORED_SLOTS - storedIds.size).coerceAtLeast(0).toByte()
                storedIds.forEachIndexed { idx, id ->
                    if (idx < DeviceInfo.MAX_STORED_SLOTS) {
                        id.toBytes().copyInto(args, destinationOffset = 10 + idx * ResourceId.BYTE_LENGTH)
                    }
                }
                emitFrame(FrameCodec.encode(byteArrayOf(0x01, 0x02, 0x02, 0x02) + args))
            }

            SwaglightCommands.OPCODE_REQUEST_SEND_RES -> {
                val args = if (encrypted) AesPayloadCipher.decrypt(rawArgs) else rawArgs
                lastGifGapMs = (args[2].toInt() and 0xFF) or ((args[3].toInt() and 0xFF) shl 8)
                val resId = ResourceId.fromBytes(args.copyOfRange(4, 4 + ResourceId.BYTE_LENGTH))
                val status = when {
                    simulateFlashFull || storedIds.size >= DeviceInfo.MAX_STORED_SLOTS -> FirmwareStatus.FLASH_FULL
                    resId in storedIds -> FirmwareStatus.PHOTO_ID_EXISTS
                    else -> {
                        pendingUploadId = resId
                        FirmwareStatus.OK
                    }
                }
                emitStatus(0x01, 0x01, 0x08, 0x03, status)
            }

            SwaglightCommands.OPCODE_OPEN_RES -> emitStatus(0x01, 0x03, 0x04, 0x03, FirmwareStatus.OK)

            SwaglightCommands.OPCODE_TRANS_RES -> {
                receivedChunkCount++
                if (emitUnsolicitedSpeedOnChunk != null && receivedChunkCount == emitUnsolicitedSpeedOnChunk) {
                    emitUnsolicitedSpeedTelemetry("15.4")
                }
                if (disconnectAfterChunks != null && receivedChunkCount >= disconnectAfterChunks) {
                    _lastDisconnectReason.value = disconnectReason
                    _isConnected.value = false
                    return
                }
                if (dropNextChunkAcks > 0) {
                    dropNextChunkAcks--
                    return // simulate lost BLE ACK -> triggers retry
                }
                emitFrame(
                    FrameCodec.encode(
                        byteArrayOf(0x01, 0x01, 0x03, 0x03, FirmwareStatus.OK.code.toByte(), 0x00),
                    ),
                )
            }

            SwaglightCommands.OPCODE_CLOSE_RES -> {
                pendingUploadId?.let { storedIds.add(it) }
                emitStatus(0x01, 0x01, 0x05, 0x03, FirmwareStatus.OK)
            }

            SwaglightCommands.OPCODE_PLAY_RES -> {
                val args = if (encrypted) AesPayloadCipher.decrypt(rawArgs) else rawArgs
                val count = (args[1].toInt() and 0xFF).coerceIn(0, DeviceInfo.MAX_STORED_SLOTS)
                lastPlayIntervalMs = (args[2].toInt() and 0xFF) or ((args[3].toInt() and 0xFF) shl 8)
                val ids = mutableListOf<ResourceId>()
                for (i in 0 until count) {
                    val off = 4 + i * ResourceId.BYTE_LENGTH
                    if (off + ResourceId.BYTE_LENGTH <= args.size) {
                        ids.add(ResourceId.fromBytes(args.copyOfRange(off, off + ResourceId.BYTE_LENGTH)))
                    }
                }
                lastPlayedIds = ids
                emitStatus(0x01, 0x01, 0x09, 0x05, FirmwareStatus.OK)
            }

            SwaglightCommands.OPCODE_DEL_RES -> {
                val args = if (encrypted) AesPayloadCipher.decrypt(rawArgs) else rawArgs
                val delType = args[0].toInt() and 0xFF
                if (delType == 1) {
                    storedIds.clear()
                    simulateFlashFull = false
                } else {
                    val count = args[1].toInt() and 0xFF
                    for (i in 0 until count) {
                        val off = 2 + i * ResourceId.BYTE_LENGTH
                        val id = ResourceId.fromBytes(args.copyOfRange(off, off + ResourceId.BYTE_LENGTH))
                        storedIds.remove(id)
                    }
                    if (storedIds.size < DeviceInfo.MAX_STORED_SLOTS) simulateFlashFull = false
                }
                emitStatus(0x01, 0x01, 0x0A, 0x06, FirmwareStatus.OK)
            }

            SwaglightCommands.OPCODE_SLEEP -> {
                isSleeping = true
                emitStatus(0x01, 0x01, 0x0B, 0x07, FirmwareStatus.OK)
            }

            SwaglightCommands.OPCODE_WAKE -> {
                isSleeping = false
                emitStatus(0x01, 0x01, 0x0C, 0x07, FirmwareStatus.OK)
            }

            SwaglightCommands.OPCODE_LOCK -> {
                isLocked = true
                emitStatus(0x01, 0x01, 0x06, 0x04, FirmwareStatus.OK)
            }

            SwaglightCommands.OPCODE_UNLOCK -> {
                isLocked = false
                emitStatus(0x01, 0x01, 0x07, 0x04, FirmwareStatus.OK)
            }

            SwaglightCommands.OPCODE_CHANGE_DEV_NAME -> {
                val args = if (encrypted) AesPayloadCipher.decrypt(rawArgs) else rawArgs
                deviceName = args.copyOfRange(0, minOf(SwaglightCommands.MAX_DEVICE_NAME_BYTES, args.size))
                    .decodeToString()
                    .trimEnd('\u0000')
                emitStatus(0x01, 0x01, 0x0D, 0x08, FirmwareStatus.OK)
            }

            SwaglightCommands.OPCODE_CONFIG_SLEEP -> {
                val args = if (encrypted) AesPayloadCipher.decrypt(rawArgs) else rawArgs
                autoSleepEnabled = (args[0].toInt() and 0xFF) != 0
                autoSleepSeconds = (args[1].toInt() and 0xFF) or ((args[2].toInt() and 0xFF) shl 8)
                emitStatus(0x01, 0x01, 0x11, 0x0C, FirmwareStatus.OK)
            }
        }
    }

    private fun emitStatus(b0: Int, b1: Int, b2: Int, b3: Int, status: FirmwareStatus) {
        emitFrame(FrameCodec.encode(byteArrayOf(b0.toByte(), b1.toByte(), b2.toByte(), b3.toByte(), status.code.toByte())))
    }

    private fun emitFrame(frame: ByteArray) {
        for (chunk in FrameCodec.chunkForBle(frame, maxPacketSize = rxPacketSize)) {
            _incomingPackets.tryEmit(chunk)
        }
    }
}
