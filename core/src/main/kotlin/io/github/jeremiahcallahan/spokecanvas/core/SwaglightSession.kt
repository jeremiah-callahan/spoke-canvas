package io.github.jeremiahcallahan.spokecanvas.core

import io.github.jeremiahcallahan.spokecanvas.imaging.EncodedFrame
import io.github.jeremiahcallahan.spokecanvas.protocol.BleFrameReassembler
import io.github.jeremiahcallahan.spokecanvas.protocol.DeviceInfo
import io.github.jeremiahcallahan.spokecanvas.protocol.FirmwareStatus
import io.github.jeremiahcallahan.spokecanvas.protocol.FrameCodec
import io.github.jeremiahcallahan.spokecanvas.protocol.InitResponse
import io.github.jeremiahcallahan.spokecanvas.protocol.ProtocolError
import io.github.jeremiahcallahan.spokecanvas.protocol.ProtocolFrame
import io.github.jeremiahcallahan.spokecanvas.protocol.ProtocolResult
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceId
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceType
import io.github.jeremiahcallahan.spokecanvas.protocol.SwaglightCommands
import io.github.jeremiahcallahan.spokecanvas.protocol.SwaglightParsers
import io.github.jeremiahcallahan.spokecanvas.protocol.TransResChecksumMode
import io.github.jeremiahcallahan.spokecanvas.protocol.UnsolicitedEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data class Connecting(val address: String) : ConnectionState
    data class Connected(
        val address: String,
        val init: InitResponse,
        val deviceInfo: DeviceInfo,
    ) : ConnectionState
}

sealed interface SessionResult<out T> {
    data class Success<T>(val value: T) : SessionResult<T>
    data class Failure(val error: SessionError) : SessionResult<Nothing>
}

sealed interface SessionError {
    data class Transport(val error: BleError) : SessionError
    data class Protocol(val error: ProtocolError) : SessionError
    data class Firmware(val status: FirmwareStatus) : SessionError
    data object Disconnected : SessionError
    data object FlashFull : SessionError
    data object Timeout : SessionError
    data object Cancelled : SessionError
    data object NotConnected : SessionError
}

/**
 * Pure-JVM coroutine state machine governing Swaglight Quad BLE sessions (GEMINI.md §5 & §8).
 * Serializes every wire exchange through [commandMutex] with explicit timeouts and cancellation.
 */
class SwaglightSession(
    private val transport: BleTransport,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val commandTimeoutMs: Long = 3_000L,
    private val chunkTimeoutMs: Long = 1_000L,
    private val maxChunkRetries: Int = 3,
    private val transResChecksumMode: TransResChecksumMode = TransResChecksumMode.STANDARD,
) {
    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<UnsolicitedEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<UnsolicitedEvent> = _events.asSharedFlow()

    private val commandMutex = Mutex()
    private val reassembler = BleFrameReassembler()
    private val incomingResponses = Channel<ProtocolResult<ProtocolFrame>>(capacity = Channel.UNLIMITED)

    private var sessionScope: CoroutineScope? = null
    private var rxJob: Job? = null
    private var disconnectWatchJob: Job? = null

    suspend fun connect(address: String): SessionResult<ConnectionState.Connected> = withContext(dispatcher) {
        commandMutex.withLock {
            stopCollectors()
            reassembler.reset()
            drainResponses()
            _state.value = ConnectionState.Connecting(address)

            when (val connectRes = transport.connect(address)) {
                is BleResult.Failure -> {
                    _state.value = ConnectionState.Disconnected
                    return@withLock SessionResult.Failure(SessionError.Transport(connectRes.error))
                }
                is BleResult.Success -> Unit
            }

            startCollectors()

            // Step 1: CMD 0x01 InitDevice (never call CMD 0x13 DRM check)
            val initFrame = when (val r = sendAndAwait(SwaglightCommands.initDevice(), SwaglightCommands.OPCODE_INIT, commandTimeoutMs)) {
                is SessionResult.Failure -> {
                    cleanupAfterFailure()
                    return@withLock r
                }
                is SessionResult.Success -> r.value
            }
            val init = when (val parsed = SwaglightParsers.parseInitResponse(initFrame)) {
                is ProtocolResult.Failure -> {
                    cleanupAfterFailure()
                    return@withLock SessionResult.Failure(SessionError.Protocol(parsed.error))
                }
                is ProtocolResult.Success -> parsed.value
            }

            // Step 2: CMD 0x02 GetDeviceInfo
            val infoFrame = when (val r = sendAndAwait(SwaglightCommands.getDeviceInfo(), SwaglightCommands.OPCODE_GET_DEVICE_INFO, commandTimeoutMs)) {
                is SessionResult.Failure -> {
                    cleanupAfterFailure()
                    return@withLock r
                }
                is SessionResult.Success -> r.value
            }
            val deviceInfo = when (val parsed = SwaglightParsers.parseDeviceInfo(infoFrame)) {
                is ProtocolResult.Failure -> {
                    cleanupAfterFailure()
                    return@withLock SessionResult.Failure(SessionError.Protocol(parsed.error))
                }
                is ProtocolResult.Success -> parsed.value
            }

            val connected = ConnectionState.Connected(address = address, init = init, deviceInfo = deviceInfo)
            _state.value = connected
            SessionResult.Success(connected)
        }
    }

    suspend fun disconnect() = withContext(dispatcher) {
        commandMutex.withLock {
            stopCollectors()
            transport.disconnect()
            _state.value = ConnectionState.Disconnected
        }
    }

    suspend fun refreshDeviceInfo(): SessionResult<DeviceInfo> = withContext(dispatcher) {
        commandMutex.withLock {
            val current = _state.value as? ConnectionState.Connected
                ?: return@withLock SessionResult.Failure(SessionError.NotConnected)
            refreshDeviceInfoLocked(current)
        }
    }

    suspend fun setSleeping(sleep: Boolean): SessionResult<Unit> = withContext(dispatcher) {
        commandMutex.withLock {
            val current = _state.value as? ConnectionState.Connected
                ?: return@withLock SessionResult.Failure(SessionError.NotConnected)
            val frameBytes = if (sleep) SwaglightCommands.sleep() else SwaglightCommands.wake()
            val expectedOpcode = if (sleep) SwaglightCommands.OPCODE_SLEEP else SwaglightCommands.OPCODE_WAKE
            val resp = when (val r = sendAndAwait(frameBytes, expectedOpcode, commandTimeoutMs)) {
                is SessionResult.Failure -> return@withLock r
                is SessionResult.Success -> r.value
            }
            when (val status = parseStatusOrError(resp)) {
                is SessionResult.Failure -> return@withLock status
                is SessionResult.Success -> Unit
            }
            _state.value = current.copy(deviceInfo = current.deviceInfo.copy(isSleeping = sleep))
            SessionResult.Success(Unit)
        }
    }

    suspend fun uploadAndPlay(
        resourceId: ResourceId,
        type: ResourceType,
        frames: List<EncodedFrame>,
        playIntervalMs: Int = 3000,
        onProgress: (Float) -> Unit = {},
    ): SessionResult<Unit> = withContext(dispatcher) {
        require(frames.isNotEmpty()) { "frames must not be empty" }
        commandMutex.withLock {
            val current = _state.value as? ConnectionState.Connected
                ?: return@withLock SessionResult.Failure(SessionError.NotConnected)
            val encrypt = current.init.requiresEncryption

            onProgress(0f)

            // 1. CMD 0x08 RequestSendRes (deduplicates if already cached on device flash)
            val gifGap = frames.first().delayMs.coerceIn(20, 0xFFFF)
            val reqBytes = SwaglightCommands.requestSendRes(
                type = type,
                frameCount = frames.size,
                playGapMs = gifGap,
                resourceId = resourceId,
                encrypt = encrypt,
            )
            val reqResp = when (val r = sendAndAwait(reqBytes, SwaglightCommands.OPCODE_REQUEST_SEND_RES, commandTimeoutMs)) {
                is SessionResult.Failure -> return@withLock r
                is SessionResult.Success -> r.value
            }
            val reqStatus = when (val p = SwaglightParsers.parseStatus(reqResp)) {
                is ProtocolResult.Failure -> return@withLock SessionResult.Failure(SessionError.Protocol(p.error))
                is ProtocolResult.Success -> p.value
            }

            when (reqStatus) {
                FirmwareStatus.FLASH_FULL -> return@withLock SessionResult.Failure(SessionError.FlashFull)
                FirmwareStatus.PHOTO_ID_EXISTS -> {
                    // Already stored in flash -> jump directly to PlayRes (CMD 0x09)!
                    onProgress(0.95f)
                }
                FirmwareStatus.OK -> {
                    val totalBytes = frames.sumOf { it.bytes.size }.coerceAtLeast(1)
                    var sentBytes = 0

                    for ((frameIdx, frame) in frames.withIndex()) {
                        // 2a. CMD 0x04 OpenRes
                        val openBytes = SwaglightCommands.openRes(
                            frameIndex = frameIdx,
                            frameByteSize = frame.bytes.size,
                            encrypt = encrypt,
                        )
                        val openResp = when (val r = sendAndAwait(openBytes, SwaglightCommands.OPCODE_OPEN_RES, commandTimeoutMs)) {
                            is SessionResult.Failure -> return@withLock r
                            is SessionResult.Success -> r.value
                        }
                        when (val s = parseStatusOrError(openResp)) {
                            is SessionResult.Failure -> return@withLock s
                            is SessionResult.Success -> Unit
                        }

                        // 2b. CMD 0x03 TransRes chunks (up to 1000 B each) with deterministic retries
                        var offset = 0
                        while (offset < frame.bytes.size) {
                            val chunkLen = minOf(SwaglightCommands.MAX_CHUNK_BYTES, frame.bytes.size - offset)
                            val chunk = frame.bytes.copyOfRange(offset, offset + chunkLen)
                            val transBytes = SwaglightCommands.transRes(
                                offset = offset,
                                chunk = chunk,
                                checksumMode = transResChecksumMode,
                            )
                            when (val chunkRes = sendChunkWithRetry(transBytes)) {
                                is SessionResult.Failure -> return@withLock chunkRes
                                is SessionResult.Success -> Unit
                            }
                            offset += chunkLen
                            sentBytes += chunkLen
                            onProgress((sentBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 0.95f))
                        }

                        // 2c. CMD 0x05 CloseRes
                        val closeBytes = SwaglightCommands.closeRes(frameIndex = frameIdx, encrypt = encrypt)
                        val closeResp = when (val r = sendAndAwait(closeBytes, SwaglightCommands.OPCODE_CLOSE_RES, commandTimeoutMs)) {
                            is SessionResult.Failure -> return@withLock r
                            is SessionResult.Success -> r.value
                        }
                        when (val s = parseStatusOrError(closeResp)) {
                            is SessionResult.Failure -> return@withLock s
                            is SessionResult.Success -> Unit
                        }
                    }
                }
                else -> return@withLock SessionResult.Failure(SessionError.Firmware(reqStatus))
            }

            // 3. CMD 0x09 PlayRes
            val playBytes = SwaglightCommands.playRes(
                resourceIds = listOf(resourceId),
                intervalMs = playIntervalMs,
                encrypt = encrypt,
            )
            val playResp = when (val r = sendAndAwait(playBytes, SwaglightCommands.OPCODE_PLAY_RES, commandTimeoutMs)) {
                is SessionResult.Failure -> return@withLock r
                is SessionResult.Success -> r.value
            }
            when (val s = parseStatusOrError(playResp)) {
                is SessionResult.Failure -> return@withLock s
                is SessionResult.Success -> Unit
            }

            // 4. Refresh DeviceInfo (CMD 0x02) so stored IDs & capacity stay accurate
            refreshDeviceInfoLocked(current)
            onProgress(1f)
            SessionResult.Success(Unit)
        }
    }

    suspend fun deleteResource(resourceId: ResourceId): SessionResult<Unit> = withContext(dispatcher) {
        commandMutex.withLock {
            val current = _state.value as? ConnectionState.Connected
                ?: return@withLock SessionResult.Failure(SessionError.NotConnected)
            val bytes = SwaglightCommands.deleteRes(listOf(resourceId), encrypt = current.init.requiresEncryption)
            deleteAndRefreshLocked(current, bytes)
        }
    }

    suspend fun clearAllStorage(): SessionResult<Unit> = withContext(dispatcher) {
        commandMutex.withLock {
            val current = _state.value as? ConnectionState.Connected
                ?: return@withLock SessionResult.Failure(SessionError.NotConnected)
            val bytes = SwaglightCommands.deleteAllRes(encrypt = current.init.requiresEncryption)
            deleteAndRefreshLocked(current, bytes)
        }
    }

    private suspend fun deleteAndRefreshLocked(
        current: ConnectionState.Connected,
        delCommandBytes: ByteArray,
    ): SessionResult<Unit> {
        val resp = when (val r = sendAndAwait(delCommandBytes, SwaglightCommands.OPCODE_DEL_RES, commandTimeoutMs)) {
            is SessionResult.Failure -> return r
            is SessionResult.Success -> r.value
        }
        when (val s = parseStatusOrError(resp)) {
            is SessionResult.Failure -> return s
            is SessionResult.Success -> Unit
        }
        refreshDeviceInfoLocked(current)
        return SessionResult.Success(Unit)
    }

    private suspend fun refreshDeviceInfoLocked(current: ConnectionState.Connected): SessionResult<DeviceInfo> {
        val resp = when (val r = sendAndAwait(SwaglightCommands.getDeviceInfo(), SwaglightCommands.OPCODE_GET_DEVICE_INFO, commandTimeoutMs)) {
            is SessionResult.Failure -> return r
            is SessionResult.Success -> r.value
        }
        val info = when (val parsed = SwaglightParsers.parseDeviceInfo(resp)) {
            is ProtocolResult.Failure -> return SessionResult.Failure(SessionError.Protocol(parsed.error))
            is ProtocolResult.Success -> parsed.value
        }
        _state.value = current.copy(deviceInfo = info)
        return SessionResult.Success(info)
    }

    private suspend fun sendChunkWithRetry(transBytes: ByteArray): SessionResult<Unit> {
        var attempt = 0
        while (attempt <= maxChunkRetries) {
            when (val res = sendAndAwait(transBytes, SwaglightCommands.OPCODE_TRANS_RES, chunkTimeoutMs)) {
                is SessionResult.Success -> return parseStatusOrError(res.value)
                is SessionResult.Failure -> {
                    if (res.error == SessionError.Timeout && attempt < maxChunkRetries) {
                        attempt++
                        continue
                    }
                    return res
                }
            }
        }
        return SessionResult.Failure(SessionError.Timeout)
    }

    private suspend fun sendAndAwait(
        frameBytes: ByteArray,
        expectedOpcode: Int,
        timeoutMs: Long,
    ): SessionResult<ProtocolFrame> {
        if (!transport.isConnected.value) {
            return SessionResult.Failure(SessionError.Disconnected)
        }
        drainResponses()
        for (packet in FrameCodec.chunkForBle(frameBytes)) {
            when (val w = transport.writePacket(packet)) {
                is BleResult.Failure -> {
                    val mapped = if (w.error == BleError.Disconnected) {
                        SessionError.Disconnected
                    } else {
                        SessionError.Transport(w.error)
                    }
                    return SessionResult.Failure(mapped)
                }
                is BleResult.Success -> Unit
            }
        }

        return try {
            withTimeout(timeoutMs) {
                while (true) {
                    val received = awaitFrameOrDisconnect()
                        ?: return@withTimeout SessionResult.Failure(SessionError.Disconnected)
                    when (received) {
                        is ProtocolResult.Failure -> return@withTimeout SessionResult.Failure(SessionError.Protocol(received.error))
                        is ProtocolResult.Success -> {
                            if (received.value.opcode == expectedOpcode) {
                                return@withTimeout SessionResult.Success(received.value)
                            }
                        }
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                SessionResult.Failure(SessionError.Timeout)
            }
        } catch (_: TimeoutCancellationException) {
            SessionResult.Failure(SessionError.Timeout)
        } catch (ce: CancellationException) {
            throw ce
        }
    }

    private suspend fun awaitFrameOrDisconnect(): ProtocolResult<ProtocolFrame>? {
        if (!transport.isConnected.value) return null
        val scope = sessionScope ?: return null
        val disconnectSignal = Channel<Unit>(Channel.CONFLATED)
        val watcher = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            transport.isConnected.first { !it }
            disconnectSignal.trySend(Unit)
        }
        return try {
            select {
                incomingResponses.onReceive { it }
                disconnectSignal.onReceive { null }
            }
        } finally {
            watcher.cancel()
        }
    }

    private fun parseStatusOrError(frame: ProtocolFrame): SessionResult<Unit> {
        val status = when (val parsed = SwaglightParsers.parseStatus(frame)) {
            is ProtocolResult.Failure -> return SessionResult.Failure(SessionError.Protocol(parsed.error))
            is ProtocolResult.Success -> parsed.value
        }
        return when (status) {
            FirmwareStatus.OK -> SessionResult.Success(Unit)
            FirmwareStatus.FLASH_FULL -> SessionResult.Failure(SessionError.FlashFull)
            else -> SessionResult.Failure(SessionError.Firmware(status))
        }
    }

    private fun startCollectors() {
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        sessionScope = scope
        rxJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            transport.incomingPackets.collect { packet ->
                for (result in reassembler.feed(packet)) {
                    if (result is ProtocolResult.Success) {
                        val unsolicited = SwaglightParsers.parseUnsolicitedEvent(result.value)
                        if (unsolicited != null) {
                            _events.tryEmit(unsolicited)
                            continue
                        }
                    }
                    incomingResponses.trySend(result)
                }
            }
        }
        disconnectWatchJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            transport.isConnected.first { !it }
            _state.value = ConnectionState.Disconnected
        }
    }

    private fun stopCollectors() {
        rxJob?.cancel()
        rxJob = null
        disconnectWatchJob?.cancel()
        disconnectWatchJob = null
        sessionScope = null
    }

    private suspend fun cleanupAfterFailure() {
        stopCollectors()
        transport.disconnect()
        _state.value = ConnectionState.Disconnected
    }

    private fun drainResponses() {
        while (incomingResponses.tryReceive().isSuccess) {
            // discard stale frames
        }
    }
}
