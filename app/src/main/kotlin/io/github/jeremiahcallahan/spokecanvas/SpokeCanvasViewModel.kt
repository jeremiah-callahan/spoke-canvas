package io.github.jeremiahcallahan.spokecanvas

import io.github.jeremiahcallahan.spokecanvas.core.BleError
import io.github.jeremiahcallahan.spokecanvas.core.BleTransport
import io.github.jeremiahcallahan.spokecanvas.core.ConnectionState
import io.github.jeremiahcallahan.spokecanvas.core.PairedLight
import io.github.jeremiahcallahan.spokecanvas.core.ScanDeviceRanker
import io.github.jeremiahcallahan.spokecanvas.core.ScannedDevice
import io.github.jeremiahcallahan.spokecanvas.core.SessionError
import io.github.jeremiahcallahan.spokecanvas.core.SessionResult
import io.github.jeremiahcallahan.spokecanvas.core.SwaglightSession
import io.github.jeremiahcallahan.spokecanvas.core.WheelSlot
import io.github.jeremiahcallahan.spokecanvas.core.WheelSlotStore
import io.github.jeremiahcallahan.spokecanvas.imaging.DecodedMedia
import io.github.jeremiahcallahan.spokecanvas.imaging.EncodedFrame
import io.github.jeremiahcallahan.spokecanvas.imaging.ImagingResult
import io.github.jeremiahcallahan.spokecanvas.imaging.PolarEncoder
import io.github.jeremiahcallahan.spokecanvas.imaging.PresetDescriptor
import io.github.jeremiahcallahan.spokecanvas.imaging.StarterPresets
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceId
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SpokeCanvasUiState(
    val activeSlot: WheelSlot = WheelSlot.FRONT,
    val pairedLights: Map<WheelSlot, PairedLight> = emptyMap(),
    val isScanning: Boolean = false,
    val showUnnamedDevices: Boolean = false,
    val scannedDevices: List<ScannedDevice> = emptyList(),
    val isConnecting: Boolean = false,
    val isConnected: Boolean = false,
    val connectedAddress: String? = null,
    val modelLabel: String = "",
    val firmwareLabel: String = "",
    val batteryMv: Int = 0,
    val batteryPercent: Int = 0,
    val isSleeping: Boolean = false,
    val storedResourceIds: List<ResourceId> = emptyList(),
    val maxFrameCount: Int = 20,
    val brightnessPercent: Int = 100,
    val reverseDisplay: Boolean = false,
    val presets: List<PresetDescriptor> = StarterPresets.all(),
    val isUploading: Boolean = false,
    val uploadProgress: Float = 0f,
    val activeUploadLabel: String? = null,
    val showFlashFullHint: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

/**
 * Pure-Kotlin state holder driving the unified Phase 1 Compose UI (GEMINI.md §5).
 */
class SpokeCanvasViewModel(
    private val transport: BleTransport,
    private val slotStore: WheelSlotStore,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val session = SwaglightSession(transport = transport, dispatcher = ioDispatcher)

    private val rawScanned = LinkedHashMap<String, ScannedDevice>()
    private var scanJob: Job? = null
    private var uploadJob: Job? = null

    private val _uiState = MutableStateFlow(
        SpokeCanvasUiState(pairedLights = slotStore.loadAll()),
    )
    val uiState: StateFlow<SpokeCanvasUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            session.state.collect { conn ->
                _uiState.update { cur ->
                    when (conn) {
                        is ConnectionState.Disconnected -> cur.copy(
                            isConnecting = false,
                            isConnected = false,
                            connectedAddress = null,
                            modelLabel = "",
                            firmwareLabel = "",
                            batteryMv = 0,
                            batteryPercent = 0,
                            isSleeping = false,
                            storedResourceIds = emptyList(),
                        )
                        is ConnectionState.Connecting -> cur.copy(
                            isConnecting = true,
                            isConnected = false,
                            connectedAddress = conn.address,
                            errorMessage = null,
                        )
                        is ConnectionState.Connected -> cur.copy(
                            isConnecting = false,
                            isConnected = true,
                            connectedAddress = conn.address,
                            modelLabel = conn.init.modelLabel,
                            firmwareLabel = buildString {
                                append("v${conn.init.mainVersion}.${conn.init.minVersion}")
                                append(if (conn.init.requiresEncryption) " · AES" else " · Plain")
                            },
                            batteryMv = conn.deviceInfo.batteryMv,
                            batteryPercent = conn.deviceInfo.batteryPercent,
                            isSleeping = conn.deviceInfo.isSleeping,
                            storedResourceIds = conn.deviceInfo.storedResourceIds,
                            maxFrameCount = conn.deviceInfo.maxFrameCount.coerceAtLeast(1),
                        )
                    }
                }
            }
        }
    }

    fun selectWheelSlot(slot: WheelSlot) {
        if (_uiState.value.activeSlot == slot) return
        _uiState.update { it.copy(activeSlot = slot, errorMessage = null, statusMessage = null) }
    }

    fun startScan() {
        stopScan()
        rawScanned.clear()
        _uiState.update { it.copy(isScanning = true, scannedDevices = emptyList(), errorMessage = null) }
        scanJob = scope.launch {
            try {
                transport.scanDevices().collect { device ->
                    rawScanned[device.address] = device
                    publishRankedScan()
                }
            } finally {
                _uiState.update { it.copy(isScanning = false) }
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        _uiState.update { it.copy(isScanning = false) }
    }

    fun setShowUnnamedDevices(show: Boolean) {
        _uiState.update { it.copy(showUnnamedDevices = show) }
        publishRankedScan()
    }

    fun pairAndConnect(device: ScannedDevice) {
        stopScan()
        val slot = _uiState.value.activeSlot
        val paired = PairedLight(
            slot = slot,
            address = device.address,
            displayName = device.name?.takeIf { it.isNotBlank() } ?: device.address,
        )
        slotStore.save(paired)
        _uiState.update { it.copy(pairedLights = slotStore.loadAll(), errorMessage = null, statusMessage = null) }
        connectToAddress(device.address)
    }

    fun connectActiveSlot() {
        val paired = _uiState.value.pairedLights[_uiState.value.activeSlot] ?: return
        connectToAddress(paired.address)
    }

    fun disconnect() {
        uploadJob?.cancel()
        scope.launch {
            session.disconnect()
            _uiState.update { it.copy(isUploading = false, statusMessage = "Disconnected") }
        }
    }

    fun forgetActiveSlot() {
        val slot = _uiState.value.activeSlot
        val paired = _uiState.value.pairedLights[slot]
        slotStore.remove(slot)
        _uiState.update { it.copy(pairedLights = slotStore.loadAll(), statusMessage = "Removed ${slot.name.lowercase()} wheel light") }
        if (paired != null && _uiState.value.connectedAddress == paired.address) {
            disconnect()
        }
    }

    fun toggleSleep() {
        val targetSleep = !_uiState.value.isSleeping
        scope.launch {
            when (val res = session.setSleeping(targetSleep)) {
                is SessionResult.Success -> _uiState.update {
                    it.copy(
                        statusMessage = if (targetSleep) "Light put to sleep" else "Light awakened",
                        errorMessage = null,
                    )
                }
                is SessionResult.Failure -> reportSessionError(res.error)
            }
        }
    }

    fun setBrightness(percent: Int) {
        _uiState.update { it.copy(brightnessPercent = percent.coerceIn(0, 100)) }
    }

    fun setReverseDisplay(reverse: Boolean) {
        _uiState.update { it.copy(reverseDisplay = reverse) }
    }

    fun uploadPreset(presetId: String) {
        val descriptor = StarterPresets.all().firstOrNull { it.id == presetId }
        val media = StarterPresets.render(presetId)
        uploadImportedMedia(label = descriptor?.title ?: presetId, media = media)
    }

    fun uploadImportedMedia(label: String, media: DecodedMedia) {
        if (!_uiState.value.isConnected) {
            _uiState.update { it.copy(errorMessage = "Connect a wheel light first") }
            return
        }
        uploadJob?.cancel()
        val brightness = _uiState.value.brightnessPercent
        val reverse = _uiState.value.reverseDisplay
        val maxFrames = _uiState.value.maxFrameCount.coerceAtLeast(1)
        val trimmedFrames = media.frames.take(maxFrames)

        uploadJob = scope.launch {
            _uiState.update {
                it.copy(
                    isUploading = true,
                    uploadProgress = 0f,
                    activeUploadLabel = label,
                    errorMessage = null,
                    showFlashFullHint = false,
                    statusMessage = "Encoding $label…",
                )
            }
            try {
                val encodedFrames = mutableListOf<EncodedFrame>()
                val hashInput = mutableListOf<Byte>()
                for (frame in trimmedFrames) {
                    when (val enc = PolarEncoder.encode(frame.image, brightnessPercent = brightness, reverse = reverse)) {
                        is ImagingResult.Failure -> {
                            _uiState.update {
                                it.copy(isUploading = false, errorMessage = "Encoding failed: ${enc.error}")
                            }
                            return@launch
                        }
                        is ImagingResult.Success -> {
                            encodedFrames.add(EncodedFrame(enc.value, delayMs = frame.delayMs))
                            enc.value.forEach { b -> hashInput.add(b) }
                        }
                    }
                }
                val resId = ResourceId.fromSha256(hashInput.toByteArray())
                val type = if (encodedFrames.size > 1) ResourceType.GIF else ResourceType.STILL
                _uiState.update { it.copy(statusMessage = "Uploading $label…") }

                val result = session.uploadAndPlay(
                    resourceId = resId,
                    type = type,
                    frames = encodedFrames,
                    onProgress = { progress ->
                        _uiState.update { it.copy(uploadProgress = progress) }
                    },
                )
                when (result) {
                    is SessionResult.Success -> _uiState.update {
                        it.copy(
                            isUploading = false,
                            uploadProgress = 1f,
                            statusMessage = "Playing $label on wheel",
                            errorMessage = null,
                            showFlashFullHint = false,
                        )
                    }
                    is SessionResult.Failure -> {
                        _uiState.update { it.copy(isUploading = false) }
                        reportSessionError(result.error)
                    }
                }
            } catch (_: CancellationException) {
                _uiState.update {
                    it.copy(isUploading = false, statusMessage = "Upload cancelled")
                }
            }
        }
    }

    fun cancelUpload() {
        uploadJob?.cancel()
        uploadJob = null
    }

    fun deleteStoredItem(resourceId: ResourceId) {
        scope.launch {
            when (val res = session.deleteResource(resourceId)) {
                is SessionResult.Success -> _uiState.update {
                    it.copy(statusMessage = "Deleted stored item", errorMessage = null, showFlashFullHint = false)
                }
                is SessionResult.Failure -> reportSessionError(res.error)
            }
        }
    }

    fun clearAllLightStorage() {
        scope.launch {
            when (val res = session.clearAllStorage()) {
                is SessionResult.Success -> _uiState.update {
                    it.copy(
                        statusMessage = "Cleared all items from light storage",
                        errorMessage = null,
                        showFlashFullHint = false,
                    )
                }
                is SessionResult.Failure -> reportSessionError(res.error)
            }
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(errorMessage = null, statusMessage = null) }
    }

    fun reportError(message: String) {
        _uiState.update { it.copy(errorMessage = message) }
    }

    fun onClearedForTest() {
        scope.cancel()
    }

    private fun connectToAddress(address: String) {
        scope.launch {
            when (val res = session.connect(address)) {
                is SessionResult.Success -> _uiState.update {
                    it.copy(statusMessage = "Connected to ${res.value.init.modelLabel}", errorMessage = null)
                }
                is SessionResult.Failure -> reportSessionError(res.error)
            }
        }
    }

    private fun publishRankedScan() {
        val ranked = ScanDeviceRanker.rank(rawScanned.values, _uiState.value.showUnnamedDevices)
        _uiState.update { it.copy(scannedDevices = ranked) }
    }

    private fun reportSessionError(error: SessionError) {
        val flashFull = error == SessionError.FlashFull
        val message = when (error) {
            SessionError.FlashFull -> "Light storage is full (CMD 0x06). Clear storage and try again."
            SessionError.Disconnected -> "Disconnected from wheel light."
            SessionError.Timeout -> "Light did not respond in time."
            SessionError.NotConnected -> "No wheel light connected."
            SessionError.Cancelled -> "Operation cancelled."
            is SessionError.Firmware -> "Light returned error: ${error.status.name}"
            is SessionError.Protocol -> "Unexpected protocol frame: ${error.error}"
            is SessionError.Transport -> when (val ble = error.error) {
                BleError.BluetoothDisabled -> "Bluetooth is turned off."
                BleError.MissingPermissions -> "Bluetooth permissions are required."
                is BleError.UnsupportedDevice -> ble.reason
                is BleError.ConnectionFailed -> "Connection failed: ${ble.reason}"
                BleError.Disconnected -> "Bluetooth connection lost."
                is BleError.WriteFailed -> "BLE write failed: ${ble.reason}"
                BleError.Timeout -> "Bluetooth operation timed out."
            }
        }
        _uiState.update { it.copy(errorMessage = message, showFlashFullHint = flashFull) }
    }
}
