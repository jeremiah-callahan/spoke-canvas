package io.github.jeremiahcallahan.spokecanvas

import io.github.jeremiahcallahan.spokecanvas.core.AlbumStore
import io.github.jeremiahcallahan.spokecanvas.core.BleError
import io.github.jeremiahcallahan.spokecanvas.core.BleTransport
import io.github.jeremiahcallahan.spokecanvas.core.ConnectionState
import io.github.jeremiahcallahan.spokecanvas.core.InMemoryAlbumStore
import io.github.jeremiahcallahan.spokecanvas.core.InMemoryResourceLabelStore
import io.github.jeremiahcallahan.spokecanvas.core.PairedLight
import io.github.jeremiahcallahan.spokecanvas.core.PlaylistUploadItem
import io.github.jeremiahcallahan.spokecanvas.core.ResourceLabelStore
import io.github.jeremiahcallahan.spokecanvas.core.ScanDeviceRanker
import io.github.jeremiahcallahan.spokecanvas.core.ScannedDevice
import io.github.jeremiahcallahan.spokecanvas.core.SessionError
import io.github.jeremiahcallahan.spokecanvas.core.SessionResult
import io.github.jeremiahcallahan.spokecanvas.core.StorageUsage
import io.github.jeremiahcallahan.spokecanvas.core.SwaglightSession
import io.github.jeremiahcallahan.spokecanvas.core.WheelAlbum
import io.github.jeremiahcallahan.spokecanvas.core.WheelSlot
import io.github.jeremiahcallahan.spokecanvas.core.WheelSlotStore
import io.github.jeremiahcallahan.spokecanvas.imaging.DecodedMedia
import io.github.jeremiahcallahan.spokecanvas.imaging.EncodedFrame
import io.github.jeremiahcallahan.spokecanvas.imaging.FramingConfig
import io.github.jeremiahcallahan.spokecanvas.imaging.ImagingResult
import io.github.jeremiahcallahan.spokecanvas.imaging.PolarEncodeOptions
import io.github.jeremiahcallahan.spokecanvas.imaging.PolarEncoder
import io.github.jeremiahcallahan.spokecanvas.imaging.PresetDescriptor
import io.github.jeremiahcallahan.spokecanvas.imaging.StarterPresets
import io.github.jeremiahcallahan.spokecanvas.imaging.TimedFrame
import io.github.jeremiahcallahan.spokecanvas.imaging.TimedPolarFrame
import io.github.jeremiahcallahan.spokecanvas.protocol.DeviceInfo
import io.github.jeremiahcallahan.spokecanvas.protocol.FrameCodec
import io.github.jeremiahcallahan.spokecanvas.protocol.ProtocolResult
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceId
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceType
import io.github.jeremiahcallahan.spokecanvas.protocol.SwaglightCommands
import io.github.jeremiahcallahan.spokecanvas.protocol.UnsolicitedEvent
import io.github.jeremiahcallahan.spokecanvas.protocol.toHex
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RawRxLogEntry(
    val index: Int,
    val hex: String,
    val ascii: String,
    val summary: String,
)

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
    val maxPdu: Int = 10,
    val ledCount: Int = PolarEncoder.QUAD_LED_COUNT,
    val hubOffset: Int = PolarEncoder.DEFAULT_HUB_OFFSET,
    val regCovNum: Int = PolarEncoder.QUARTER_SLICES,
    val remainingCapacity: Int = 0,
    val storageUsage: StorageUsage = StorageUsage.from(0, 0, 0),
    val batteryMv: Int = 0,
    val batteryPercent: Int = 0,
    val isSleeping: Boolean = false,
    val autoSleepEnabled: Boolean = false,
    val autoSleepSeconds: Int = 180,
    val hallSensorFault: Boolean = false,
    val isHallMonitorActive: Boolean = false,
    val hallPulseCount: Int = 0,
    val lastSpeedRaw: String? = null,
    val lastSpeedNumeric: Float? = null,
    val recentRawRxPackets: List<RawRxLogEntry> = emptyList(),
    val storedResourceIds: List<ResourceId> = emptyList(),
    val storedLabels: Map<String, String> = emptyMap(),
    val maxFrameCount: Int = 20,
    val brightnessPercent: Int = 100,
    val reverseDisplay: Boolean = false,
    val gammaEnabled: Boolean = true,
    val slideshowIntervalSeconds: Int = 3,
    val slideshowRandomOrder: Boolean = false,
    val gifSpeedMultiplier: Float = 1.0f,
    val framing: FramingConfig = FramingConfig(),
    val presets: List<PresetDescriptor> = StarterPresets.all(),
    val albums: List<WheelAlbum> = emptyList(),
    val selectedPresetId: String? = "rainbow_spiral",
    val selectedLabel: String = "Rainbow Spiral",
    val isImportedPreview: Boolean = false,
    val previewFrames: List<TimedPolarFrame> = emptyList(),
    val isUploading: Boolean = false,
    val uploadProgress: Float = 0f,
    val activeUploadLabel: String? = null,
    val activeUploadDetail: String? = null,
    val lastDisconnectReason: String? = null,
    val showFlashFullHint: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

/**
 * Pure-Kotlin state holder driving the unified Jetpack Compose UI (GEMINI.md §5).
 */
class SpokeCanvasViewModel(
    private val transport: BleTransport,
    private val slotStore: WheelSlotStore,
    private val albumStore: AlbumStore = InMemoryAlbumStore(),
    private val labelStore: ResourceLabelStore = InMemoryResourceLabelStore(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    random: Random = Random.Default,
) {
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val session = SwaglightSession(
        transport = transport,
        dispatcher = ioDispatcher,
        random = random,
    )

    private val rawScanned = LinkedHashMap<String, ScannedDevice>()
    private var scanJob: Job? = null
    private var uploadJob: Job? = null
    private var hallMonitorJob: Job? = null
    private var rawRxJob: Job? = null
    private var rawRxCounter: Int = 0
    private var userInitiatedDisconnect: Boolean = false
    private var importedMediaSource: DecodedMedia? = null
    private var maxObservedCapacity: Int = 0

    private val _uiState = MutableStateFlow(
        SpokeCanvasUiState(
            pairedLights = slotStore.loadAll(),
            albums = albumStore.loadAll(),
            storedLabels = labelStore.loadAll(),
        ),
    )
    val uiState: StateFlow<SpokeCanvasUiState> = _uiState.asStateFlow()

    init {
        rebuildLivePreview()
        scope.launch {
            session.state.collect { conn ->
                _uiState.update { cur ->
                    when (conn) {
                        is ConnectionState.Disconnected -> {
                            maxObservedCapacity = 0
                            val reason = session.lastDisconnectReason.value
                            val stage = session.activeTransferDetail.value
                            val unexpectedDropMessage = if (cur.isConnected && !userInitiatedDisconnect && reason != null) {
                                if (cur.isUploading && stage != null) {
                                    "Upload interrupted ($stage): $reason"
                                } else {
                                    "Disconnected from wheel light: $reason"
                                }
                            } else {
                                null
                            }
                            cur.copy(
                                isConnecting = false,
                                isConnected = false,
                                connectedAddress = null,
                                modelLabel = "",
                                firmwareLabel = "",
                                batteryMv = 0,
                                batteryPercent = 0,
                                isSleeping = false,
                                remainingCapacity = 0,
                                storageUsage = StorageUsage.from(0, 0, 0),
                                storedResourceIds = emptyList(),
                                hallSensorFault = false,
                                hallPulseCount = 0,
                                lastSpeedRaw = null,
                                lastSpeedNumeric = null,
                                recentRawRxPackets = emptyList(),
                                isUploading = false,
                                activeUploadDetail = null,
                                lastDisconnectReason = reason,
                                statusMessage = null,
                                errorMessage = cur.errorMessage ?: unexpectedDropMessage,
                            )
                        }
                        is ConnectionState.Connecting -> {
                            userInitiatedDisconnect = false
                            cur.copy(
                                isConnecting = true,
                                isConnected = false,
                                connectedAddress = conn.address,
                                lastDisconnectReason = null,
                                errorMessage = null,
                            )
                        }
                        is ConnectionState.Connected -> {
                            val info = conn.deviceInfo
                            val baselineCap = if (info.storedResourceIds.isEmpty()) {
                                info.remainingCapacity
                            } else {
                                maxOf(maxObservedCapacity, info.remainingCapacity + info.storedResourceIds.size)
                            }
                            maxObservedCapacity = maxOf(maxObservedCapacity, baselineCap)
                            cur.copy(
                                isConnecting = false,
                                isConnected = true,
                                connectedAddress = conn.address,
                                modelLabel = conn.init.modelLabel,
                                firmwareLabel = buildString {
                                    append("v${conn.init.mainVersion}.${conn.init.minVersion}")
                                    append(if (conn.init.requiresEncryption) " · AES" else " · Plain")
                                },
                                maxPdu = conn.init.maxPdu,
                                ledCount = info.ledNumPerLightBar.takeIf { it in 1..64 }
                                    ?: PolarEncoder.QUAD_LED_COUNT,
                                hubOffset = info.firstLedOffsetCenter.coerceAtLeast(0),
                                regCovNum = info.regCovNum,
                                remainingCapacity = info.remainingCapacity,
                                storageUsage = StorageUsage.from(
                                    usedSlots = info.storedResourceIds.size,
                                    remainingCapacity = info.remainingCapacity,
                                    maxObservedCapacity = maxObservedCapacity,
                                ),
                                batteryMv = info.batteryMv,
                                batteryPercent = info.batteryPercent,
                                isSleeping = info.isSleeping,
                                storedResourceIds = info.storedResourceIds,
                                maxFrameCount = info.maxFrameCount.coerceAtLeast(1),
                            )
                        }
                    }
                }
            }
        }
        scope.launch {
            session.events.collect { event ->
                if (event is UnsolicitedEvent.HallSensorFault) {
                    _uiState.update { it.copy(hallSensorFault = true) }
                }
            }
        }
        scope.launch {
            session.activeTransferDetail.collect { detail ->
                _uiState.update { it.copy(activeUploadDetail = detail) }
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
        userInitiatedDisconnect = true
        uploadJob?.cancel()
        scope.launch {
            session.disconnect()
            _uiState.update {
                it.copy(
                    isUploading = false,
                    activeUploadDetail = null,
                    lastDisconnectReason = null,
                    statusMessage = "Disconnected",
                )
            }
        }
    }

    fun forgetActiveSlot() {
        val slot = _uiState.value.activeSlot
        val paired = _uiState.value.pairedLights[slot]
        slotStore.remove(slot)
        _uiState.update {
            it.copy(
                pairedLights = slotStore.loadAll(),
                statusMessage = "Removed ${slot.name.lowercase()} wheel light",
            )
        }
        if (paired != null && _uiState.value.connectedAddress == paired.address) {
            disconnect()
        }
    }

    fun renameActiveLight(newName: String) {
        val cleaned = newName.trim().take(SwaglightCommands.MAX_DEVICE_NAME_BYTES)
        if (cleaned.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Device name cannot be blank") }
            return
        }
        scope.launch {
            when (val res = session.renameDevice(cleaned)) {
                is SessionResult.Success -> {
                    val slot = _uiState.value.activeSlot
                    val existing = _uiState.value.pairedLights[slot]
                    if (existing != null) {
                        slotStore.save(existing.copy(displayName = cleaned))
                    }
                    _uiState.update {
                        it.copy(
                            pairedLights = slotStore.loadAll(),
                            statusMessage = "Renamed light to $cleaned",
                            errorMessage = null,
                        )
                    }
                }
                is SessionResult.Failure -> reportSessionError(res.error)
            }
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

    fun configureAutoSleep(enabled: Boolean, seconds: Int) {
        val clamped = seconds.coerceIn(30, 3600)
        scope.launch {
            when (val res = session.configAutoSleep(enable = enabled, sleepSeconds = clamped)) {
                is SessionResult.Success -> _uiState.update {
                    it.copy(
                        autoSleepEnabled = enabled,
                        autoSleepSeconds = clamped,
                        statusMessage = if (enabled) "Auto-sleep set to ${clamped}s" else "Auto-sleep disabled",
                        errorMessage = null,
                    )
                }
                is SessionResult.Failure -> reportSessionError(res.error)
            }
        }
    }

    fun setBrightness(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        if (_uiState.value.brightnessPercent == clamped) return
        _uiState.update { it.copy(brightnessPercent = clamped) }
        rebuildLivePreview()
    }

    fun setReverseDisplay(reverse: Boolean) {
        if (_uiState.value.reverseDisplay == reverse) return
        _uiState.update { it.copy(reverseDisplay = reverse) }
        rebuildLivePreview()
    }

    fun setGammaEnabled(enabled: Boolean) {
        if (_uiState.value.gammaEnabled == enabled) return
        _uiState.update { it.copy(gammaEnabled = enabled) }
        rebuildLivePreview()
    }

    fun setSlideshowIntervalSeconds(seconds: Int) {
        _uiState.update { it.copy(slideshowIntervalSeconds = seconds.coerceIn(1, 60)) }
    }

    fun setSlideshowRandomOrder(randomize: Boolean) {
        _uiState.update { it.copy(slideshowRandomOrder = randomize) }
    }

    fun setGifSpeedMultiplier(multiplier: Float) {
        _uiState.update { it.copy(gifSpeedMultiplier = multiplier.coerceIn(0.25f, 4.0f)) }
    }

    fun updateFraming(framing: FramingConfig) {
        val clamped = FramingConfig(
            zoom = framing.zoom.coerceIn(0.5f, 3.0f),
            offsetX = framing.offsetX.coerceIn(-1.0f, 1.0f),
            offsetY = framing.offsetY.coerceIn(-1.0f, 1.0f),
        )
        _uiState.update { it.copy(framing = clamped) }
        rebuildLivePreview()
    }

    fun selectPresetForPreview(presetId: String) {
        val descriptor = StarterPresets.all().firstOrNull { it.id == presetId }
        importedMediaSource = null
        _uiState.update {
            it.copy(
                selectedPresetId = presetId,
                selectedLabel = descriptor?.title ?: presetId,
                isImportedPreview = false,
                framing = FramingConfig(),
                errorMessage = null,
            )
        }
        rebuildLivePreview()
    }

    fun selectImportedMediaForPreview(label: String, media: DecodedMedia) {
        importedMediaSource = media
        _uiState.update {
            it.copy(
                selectedPresetId = null,
                selectedLabel = label,
                isImportedPreview = true,
                framing = FramingConfig(),
                errorMessage = null,
                statusMessage = "Loaded $label — adjust framing or tap Send to Wheel Light",
            )
        }
        rebuildLivePreview()
    }

    /**
     * Merges 2..8 built-in patterns into a single animated multi-frame GIF preview (Feature #22).
     */
    fun mergePresetsAsGifAndPreview(name: String, presetIds: List<String>, frameDelayMs: Int = 500) {
        val picked = presetIds.distinct().take(WheelAlbum.MAX_ITEMS)
        if (picked.size < 2) {
            _uiState.update { it.copy(errorMessage = "Select at least 2 patterns to merge into a GIF") }
            return
        }
        val mergedFrames = picked.map { id ->
            val firstImg = StarterPresets.render(id).frames.first().image
            TimedFrame(image = firstImg, delayMs = frameDelayMs)
        }
        selectImportedMediaForPreview(
            label = name.trim().ifBlank { "Merged GIF" },
            media = DecodedMedia(frames = mergedFrames, isAnimated = true),
        )
    }

    fun uploadSelectedPreview() {
        val state = _uiState.value
        val presetId = state.selectedPresetId
        val imported = importedMediaSource
        when {
            presetId != null -> uploadPreset(presetId)
            imported != null -> uploadImportedMedia(state.selectedLabel, imported)
            else -> _uiState.update { it.copy(errorMessage = "Select a pattern or import an image first") }
        }
    }

    fun uploadPreset(presetId: String) {
        selectPresetForPreview(presetId)
        val state = _uiState.value
        if (!state.isConnected) {
            _uiState.update { it.copy(errorMessage = "Connect a wheel light first") }
            return
        }
        val descriptor = StarterPresets.all().firstOrNull { it.id == presetId }
        val label = descriptor?.title ?: presetId
        val item = buildPresetUploadItem(presetId, state)
        launchPlaylistUpload(label = label, items = listOf(item to label))
    }

    fun uploadImportedMedia(label: String, media: DecodedMedia) {
        selectImportedMediaForPreview(label, media)
        val state = _uiState.value
        if (!state.isConnected) {
            _uiState.update { it.copy(errorMessage = "Connect a wheel light first") }
            return
        }
        val options = currentEncodeOptions(state)
        val trimmedFrames = media.frames.take(state.maxFrameCount)
        val encodedFrames = mutableListOf<EncodedFrame>()
        for (frame in trimmedFrames) {
            when (val enc = PolarEncoder.encode(frame.image, options)) {
                is ImagingResult.Failure -> {
                    _uiState.update { it.copy(errorMessage = "Encoding failed: ${enc.error}") }
                    return
                }
                is ImagingResult.Success -> encodedFrames.add(EncodedFrame(enc.value, delayMs = frame.delayMs))
            }
        }
        val resId = hashFrames(encodedFrames)
        val type = if (encodedFrames.size > 1) ResourceType.GIF else ResourceType.STILL
        val item = PlaylistUploadItem(
            resourceId = resId,
            type = type,
            frames = encodedFrames,
            gifSpeedMultiplier = state.gifSpeedMultiplier,
        )
        launchPlaylistUpload(label = label, items = listOf(item to label))
    }

    fun saveAlbum(name: String, presetIds: List<String>) {
        val cleanIds = presetIds.distinct().take(WheelAlbum.MAX_ITEMS)
        if (cleanIds.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Pick at least 1 pattern for the playlist") }
            return
        }
        val id = "album_${name.lowercase().replace(Regex("[^a-z0-9]+"), "_")}_${cleanIds.size}"
        val album = WheelAlbum.create(id = id, name = name, presetIds = cleanIds)
        albumStore.save(album)
        _uiState.update {
            it.copy(
                albums = albumStore.loadAll(),
                statusMessage = "Saved playlist \"${album.name}\"",
                errorMessage = null,
            )
        }
    }

    fun deleteAlbum(albumId: String) {
        albumStore.delete(albumId)
        _uiState.update { it.copy(albums = albumStore.loadAll(), statusMessage = "Deleted playlist") }
    }

    fun uploadAndPlayAlbum(albumId: String) {
        val state = _uiState.value
        if (!state.isConnected) {
            _uiState.update { it.copy(errorMessage = "Connect a wheel light first") }
            return
        }
        val album = state.albums.firstOrNull { it.id == albumId } ?: return
        val itemsWithLabels = album.presetIds.map { presetId ->
            val title = StarterPresets.all().firstOrNull { it.id == presetId }?.title ?: presetId
            buildPresetUploadItem(presetId, state) to title
        }
        launchPlaylistUpload(label = album.name, items = itemsWithLabels)
    }

    fun playStoredItem(resourceId: ResourceId) {
        val state = _uiState.value
        scope.launch {
            when (
                val res = session.playStoredResources(
                    resourceIds = listOf(resourceId),
                    intervalMs = state.slideshowIntervalSeconds * 1000,
                    randomize = false,
                )
            ) {
                is SessionResult.Success -> {
                    val title = state.storedLabels[resourceId.hex] ?: resourceId.hex.take(8)
                    _uiState.update { it.copy(statusMessage = "Playing cached \"$title\"", errorMessage = null) }
                }
                is SessionResult.Failure -> reportSessionError(res.error)
            }
        }
    }

    fun playAllStoredItems() {
        val state = _uiState.value
        if (state.storedResourceIds.isEmpty()) return
        scope.launch {
            when (
                val res = session.playStoredResources(
                    resourceIds = state.storedResourceIds,
                    intervalMs = state.slideshowIntervalSeconds * 1000,
                    randomize = state.slideshowRandomOrder,
                )
            ) {
                is SessionResult.Success -> _uiState.update {
                    it.copy(
                        statusMessage = "Playing ${state.storedResourceIds.size} cached items (${state.slideshowIntervalSeconds}s)",
                        errorMessage = null,
                    )
                }
                is SessionResult.Failure -> reportSessionError(res.error)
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

    fun dismissHallFault() {
        _uiState.update { it.copy(hallSensorFault = false) }
    }

    /**
     * Enables or disables live `CMD 0x10` Hall-sensor & speed telemetry collection.
     * Kept OFF on the main screen to preserve battery life and activated strictly while
     * the dedicated Magnet & Speed Alignment page is open.
     */
    fun setHallMonitorActive(active: Boolean) {
        if (!active) {
            hallMonitorJob?.cancel()
            hallMonitorJob = null
            rawRxJob?.cancel()
            rawRxJob = null
            _uiState.update { it.copy(isHallMonitorActive = false) }
            return
        }
        if (hallMonitorJob?.isActive == true) return
        _uiState.update { it.copy(isHallMonitorActive = true) }
        hallMonitorJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            session.events.collect { event ->
                if (event is UnsolicitedEvent.SpeedTelemetry) {
                    val numeric = Regex("""[-+]?\d+(?:\.\d+)?""")
                        .find(event.rawSpeedText)
                        ?.value
                        ?.toFloatOrNull()
                    _uiState.update { cur ->
                        cur.copy(
                            hallPulseCount = cur.hallPulseCount + 1,
                            lastSpeedRaw = event.rawSpeedText,
                            lastSpeedNumeric = numeric,
                            hallSensorFault = false,
                        )
                    }
                }
            }
        }
        rawRxJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            transport.incomingPackets.collect { packet ->
                rawRxCounter++
                val entry = formatRawRxPacket(rawRxCounter, packet)
                _uiState.update { cur ->
                    val updated = (listOf(entry) + cur.recentRawRxPackets).take(MAX_RAW_RX_LOG)
                    cur.copy(recentRawRxPackets = updated)
                }
            }
        }
    }

    fun resetHallMonitor() {
        rawRxCounter = 0
        _uiState.update {
            it.copy(
                hallPulseCount = 0,
                lastSpeedRaw = null,
                lastSpeedNumeric = null,
                hallSensorFault = false,
                recentRawRxPackets = emptyList(),
            )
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

    private fun buildPresetUploadItem(presetId: String, state: SpokeCanvasUiState): PlaylistUploadItem {
        val polarMedia = StarterPresets.renderPolar(
            presetId = presetId,
            brightnessPercent = state.brightnessPercent,
            ledCount = state.ledCount,
            hubOffset = state.hubOffset,
            gamma = if (state.gammaEnabled) 2.2 else 1.0,
        )
        val encodedFrames = polarMedia.frames.take(state.maxFrameCount).map { timed ->
            EncodedFrame(
                bytes = PolarEncoder.pack(timed.frame, reverse = state.reverseDisplay),
                delayMs = timed.delayMs,
            )
        }
        return PlaylistUploadItem(
            resourceId = hashFrames(encodedFrames),
            type = if (encodedFrames.size > 1) ResourceType.GIF else ResourceType.STILL,
            frames = encodedFrames,
            gifSpeedMultiplier = state.gifSpeedMultiplier,
        )
    }

    private fun hashFrames(frames: List<EncodedFrame>): ResourceId {
        val totalBytes = frames.sumOf { it.bytes.size }
        val hashInput = ByteArray(totalBytes)
        var pos = 0
        for (f in frames) {
            f.bytes.copyInto(hashInput, destinationOffset = pos)
            pos += f.bytes.size
        }
        return ResourceId.fromSha256(hashInput)
    }

    private fun launchPlaylistUpload(label: String, items: List<Pair<PlaylistUploadItem, String>>) {
        uploadJob?.cancel()
        val state = _uiState.value
        val intervalMs = state.slideshowIntervalSeconds * 1000
        val randomize = state.slideshowRandomOrder

        uploadJob = scope.launch {
            _uiState.update {
                it.copy(
                    isUploading = true,
                    uploadProgress = 0f,
                    activeUploadLabel = label,
                    errorMessage = null,
                    showFlashFullHint = false,
                    statusMessage = "Uploading $label…",
                )
            }
            try {
                val result = session.uploadPlaylistAndPlay(
                    items = items.map { it.first },
                    intervalMs = intervalMs,
                    randomize = randomize,
                    onProgress = { progress ->
                        _uiState.update { it.copy(uploadProgress = progress) }
                    },
                )
                when (result) {
                    is SessionResult.Success -> {
                        for ((item, itemLabel) in items) {
                            labelStore.saveLabel(item.resourceId, itemLabel)
                        }
                        _uiState.update {
                            it.copy(
                                isUploading = false,
                                uploadProgress = 1f,
                                storedLabels = labelStore.loadAll(),
                                statusMessage = "Playing $label on wheel",
                                errorMessage = null,
                                showFlashFullHint = false,
                            )
                        }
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

    private fun rebuildLivePreview() {
        val state = _uiState.value
        val gamma = if (state.gammaEnabled) 2.2 else 1.0
        val presetId = state.selectedPresetId
        val imported = importedMediaSource

        val rawPolarFrames: List<TimedPolarFrame> = when {
            presetId != null -> StarterPresets.renderPolar(
                presetId = presetId,
                brightnessPercent = state.brightnessPercent,
                ledCount = state.ledCount,
                hubOffset = state.hubOffset,
                gamma = gamma,
            ).frames
            imported != null -> {
                val options = currentEncodeOptions(state)
                imported.frames.take(state.maxFrameCount).mapNotNull { timed ->
                    val sampled = PolarEncoder.sampleToPolar(timed.image, options)
                    if (sampled is ImagingResult.Success) {
                        TimedPolarFrame(sampled.value, timed.delayMs)
                    } else {
                        null
                    }
                }
            }
            else -> emptyList()
        }

        val wireDecoded = rawPolarFrames.mapNotNull { timed ->
            val packed = PolarEncoder.pack(timed.frame, reverse = state.reverseDisplay)
            val decoded = PolarEncoder.decode(
                bytes = packed,
                ledCount = state.ledCount,
                hubOffset = state.hubOffset,
                reverse = false,
            )
            if (decoded is ImagingResult.Success) {
                TimedPolarFrame(decoded.value, timed.delayMs)
            } else {
                null
            }
        }

        _uiState.update { it.copy(previewFrames = wireDecoded) }
    }

    private fun currentEncodeOptions(state: SpokeCanvasUiState): PolarEncodeOptions = PolarEncodeOptions(
        brightnessPercent = state.brightnessPercent,
        ledCount = state.ledCount,
        hubOffset = state.hubOffset,
        reverse = state.reverseDisplay,
        gamma = if (state.gammaEnabled) 2.2 else 1.0,
        framing = state.framing,
    )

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
        val stage = session.activeTransferDetail.value
        val reason = session.lastDisconnectReason.value
        val message = when (error) {
            SessionError.FlashFull -> "Light storage is full (CMD 0x06). Clear storage and try again."
            SessionError.Disconnected -> buildString {
                if (stage != null) {
                    append("Upload interrupted ($stage)")
                } else {
                    append("Disconnected from wheel light")
                }
                if (reason != null) {
                    append(": ")
                    append(reason)
                } else {
                    append(".")
                }
            }
            SessionError.Timeout -> if (stage != null) {
                "Light did not respond in time ($stage)."
            } else {
                "Light did not respond in time."
            }
            SessionError.NotConnected -> "No wheel light connected."
            SessionError.Cancelled -> "Operation cancelled."
            is SessionError.Firmware -> "Light returned error: ${error.status.name}"
            is SessionError.Protocol -> "Unexpected protocol frame: ${error.error}"
            is SessionError.Transport -> when (val ble = error.error) {
                BleError.BluetoothDisabled -> "Bluetooth is turned off."
                BleError.MissingPermissions -> "Bluetooth permissions are required."
                is BleError.UnsupportedDevice -> ble.reason
                is BleError.ConnectionFailed -> "Connection failed: ${ble.reason}"
                BleError.Disconnected -> reason?.let { "Bluetooth connection lost: $it" }
                    ?: "Bluetooth connection lost."
                is BleError.WriteFailed -> "BLE write failed: ${ble.reason}"
                BleError.Timeout -> "Bluetooth operation timed out."
            }
        }
        _uiState.update {
            it.copy(
                errorMessage = message,
                lastDisconnectReason = reason ?: it.lastDisconnectReason,
                showFlashFullHint = flashFull,
            )
        }
    }

    private fun formatRawRxPacket(index: Int, packet: ByteArray): RawRxLogEntry {
        val hex = packet.toHex().chunked(2).joinToString(" ")
        val ascii = buildString(packet.size) {
            for (b in packet) {
                val c = b.toInt() and 0xFF
                append(if (c in 0x20..0x7E) c.toChar() else '.')
            }
        }
        val summary = when (val decoded = FrameCodec.decode(packet)) {
            is ProtocolResult.Success -> {
                val op = decoded.value.opcode.toString(16).uppercase().padStart(2, '0')
                "Frame 0x$op (${packet.size} B)"
            }
            is ProtocolResult.Failure -> "Raw ${packet.size} B"
        }
        return RawRxLogEntry(index = index, hex = hex, ascii = ascii, summary = summary)
    }

    private companion object {
        const val MAX_RAW_RX_LOG: Int = 25
    }
}
