package io.github.jeremiahcallahan.spokecanvas.core

import io.github.jeremiahcallahan.spokecanvas.imaging.EncodedFrame
import io.github.jeremiahcallahan.spokecanvas.protocol.DeviceInfo
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceId
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceType
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

object BleServiceUuids {
    const val PRIMARY_SERVICE: String = "0000ff00-0000-1000-8000-00805f9b34fb"
    const val PRIMARY_RX_NOTIFY: String = "0000ff01-0000-1000-8000-00805f9b34fb"
    const val PRIMARY_TX_WRITE: String = "0000ff02-0000-1000-8000-00805f9b34fb"

    const val FALLBACK_SERVICE: String = "0000ffe0-0000-1000-8000-00805f9b34fb"
    const val FALLBACK_RX_NOTIFY: String = "0000ffe1-0000-1000-8000-00805f9b34fb"
    const val FALLBACK_TX_WRITE: String = "0000ffe2-0000-1000-8000-00805f9b34fb"

    const val CCCD: String = "00002902-0000-1000-8000-00805f9b34fb"
}

data class ScannedDevice(
    val address: String,
    val name: String?,
    val rssi: Int,
    val advertisedServiceUuids: Set<String> = emptySet(),
) {
    val isLikelySwaglight: Boolean
        get() {
            val normalizedUuids = advertisedServiceUuids.map { it.lowercase() }
            if (BleServiceUuids.PRIMARY_SERVICE in normalizedUuids ||
                BleServiceUuids.FALLBACK_SERVICE in normalizedUuids
            ) {
                return true
            }
            if (name != null &&
                (name.startsWith("Swaglight", ignoreCase = true) ||
                    name.startsWith("Balight", ignoreCase = true))
            ) {
                return true
            }
            return address.uppercase().startsWith("00:15:83")
        }
}

sealed interface BleResult<out T> {
    data class Success<T>(val value: T) : BleResult<T>
    data class Failure(val error: BleError) : BleResult<Nothing>
}

sealed interface BleError {
    data object BluetoothDisabled : BleError
    data object MissingPermissions : BleError
    data class UnsupportedDevice(val reason: String) : BleError
    data class ConnectionFailed(val reason: String) : BleError
    data object Disconnected : BleError
    data class WriteFailed(val reason: String) : BleError
    data object Timeout : BleError
}

/**
 * Hardware abstraction seam isolating Android BLE GATT APIs from pure-JVM `:core` (GEMINI.md §5).
 */
interface BleTransport {
    val isConnected: StateFlow<Boolean>
    val incomingPackets: Flow<ByteArray>
    val lastDisconnectReason: StateFlow<String?>

    fun scanDevices(): Flow<ScannedDevice>

    suspend fun connect(address: String): BleResult<Unit>

    suspend fun writePacket(packet: ByteArray): BleResult<Unit>

    suspend fun disconnect()
}

/**
 * Protocol pacing delays matching the original Swaglight APK (`BluetoothServiceImp` & `SendMsgThread`)
 * so multi-frame GIF transfers do not overflow the wheel light's MCU or SPI NOR flash write buffer.
 */
data class UploadPacingConfig(
    val postRequestSendDelayMs: Long = 200L,
    val controlCommandDelayMs: Long = 50L,
    val interChunkDelayMs: Long = 15L,
    val postCloseFrameDelayMs: Long = 150L,
) {
    companion object {
        val DEFAULT: UploadPacingConfig = UploadPacingConfig()
        val NONE: UploadPacingConfig = UploadPacingConfig(0L, 0L, 0L, 0L)
    }
}

enum class WheelSlot {
    FRONT,
    REAR,
}

data class PairedLight(
    val slot: WheelSlot,
    val address: String,
    val displayName: String,
)

interface WheelSlotStore {
    fun loadAll(): Map<WheelSlot, PairedLight>
    fun save(light: PairedLight)
    fun remove(slot: WheelSlot)
}

class InMemoryWheelSlotStore(
    initial: Map<WheelSlot, PairedLight> = emptyMap(),
) : WheelSlotStore {
    private val map = initial.toMutableMap()

    override fun loadAll(): Map<WheelSlot, PairedLight> = map.toMap()

    override fun save(light: PairedLight) {
        map[light.slot] = light
    }

    override fun remove(slot: WheelSlot) {
        map.remove(slot)
    }
}

data class PlaylistUploadItem(
    val resourceId: ResourceId,
    val type: ResourceType,
    val frames: List<EncodedFrame>,
    val gifSpeedMultiplier: Float = 1.0f,
)

/**
 * Calibrated on-device flash storage readout combining slot count (`used / 18`) and
 * hardware `devContainerCapacity` (Feature #18b / C-07).
 */
data class StorageUsage(
    val usedSlots: Int,
    val maxSlots: Int,
    val remainingCapacity: Int,
    val maxObservedCapacity: Int,
    val percentFull: Int,
) {
    companion object {
        fun from(
            usedSlots: Int,
            remainingCapacity: Int,
            maxObservedCapacity: Int,
            maxSlots: Int = DeviceInfo.MAX_STORED_SLOTS,
        ): StorageUsage {
            val safeMaxSlots = maxSlots.coerceAtLeast(1)
            val slotPct = ((usedSlots.toFloat() / safeMaxSlots) * 100f).roundToInt().coerceIn(0, 100)
            val safeMaxCap = maxOf(maxObservedCapacity, remainingCapacity, 1)
            val capPct = if (maxObservedCapacity > 0) {
                (((safeMaxCap - remainingCapacity).toFloat() / safeMaxCap) * 100f).roundToInt().coerceIn(0, 100)
            } else {
                slotPct
            }
            return StorageUsage(
                usedSlots = usedSlots.coerceAtLeast(0),
                maxSlots = safeMaxSlots,
                remainingCapacity = remainingCapacity.coerceAtLeast(0),
                maxObservedCapacity = safeMaxCap,
                percentFull = maxOf(slotPct, capPct),
            )
        }
    }
}

/**
 * Local named playlist / album (Feature #21 / M-03, capped at 8 items like original app).
 */
data class WheelAlbum(
    val id: String,
    val name: String,
    val presetIds: List<String>,
) {
    companion object {
        const val MAX_ITEMS: Int = 8

        fun create(id: String, name: String, presetIds: List<String>): WheelAlbum =
            WheelAlbum(
                id = id,
                name = name.trim().ifBlank { "Untitled Album" }.take(24),
                presetIds = presetIds.distinct().take(MAX_ITEMS),
            )
    }
}

interface AlbumStore {
    fun loadAll(): List<WheelAlbum>
    fun save(album: WheelAlbum)
    fun delete(albumId: String)
}

class InMemoryAlbumStore(initial: List<WheelAlbum> = emptyList()) : AlbumStore {
    private val map = LinkedHashMap<String, WheelAlbum>().apply {
        initial.forEach { put(it.id, it) }
    }

    override fun loadAll(): List<WheelAlbum> = map.values.toList()

    override fun save(album: WheelAlbum) {
        map[album.id] = album
    }

    override fun delete(albumId: String) {
        map.remove(albumId)
    }
}

/**
 * Local friendly label registry mapping uploaded 32-byte [ResourceId]s to human-readable titles
 * for the on-device flash browser (Feature #18).
 */
interface ResourceLabelStore {
    fun loadAll(): Map<String, String>
    fun saveLabel(resourceId: ResourceId, label: String)
}

class InMemoryResourceLabelStore : ResourceLabelStore {
    private val map = LinkedHashMap<String, String>()

    override fun loadAll(): Map<String, String> = map.toMap()

    override fun saveLabel(resourceId: ResourceId, label: String) {
        map[resourceId.hex] = label
    }
}
