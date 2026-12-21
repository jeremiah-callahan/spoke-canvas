package io.github.jeremiahcallahan.spokecanvas.core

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

    fun scanDevices(): Flow<ScannedDevice>

    suspend fun connect(address: String): BleResult<Unit>

    suspend fun writePacket(packet: ByteArray): BleResult<Unit>

    suspend fun disconnect()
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
