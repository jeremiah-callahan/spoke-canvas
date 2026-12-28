package io.github.jeremiahcallahan.spokecanvas.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import io.github.jeremiahcallahan.spokecanvas.core.BleError
import io.github.jeremiahcallahan.spokecanvas.core.BleResult
import io.github.jeremiahcallahan.spokecanvas.core.BleServiceUuids
import io.github.jeremiahcallahan.spokecanvas.core.BleTransport
import io.github.jeremiahcallahan.spokecanvas.core.ScannedDevice
import io.github.jeremiahcallahan.spokecanvas.protocol.toHex
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * Android 12+ (`minSdk = 31`) BLE GATT transport implementing [BleTransport].
 *
 * - Unfiltered BLE scan (no hard MAC/name filters; ranking happens in `:core`).
 * - Single serialized [gattMutex] queue — zero overlapping GATT ops, zero `Thread.sleep`.
 * - Fails fast and closes GATT cleanly if the device lacks service `0xFF00` / `0xFFE0`.
 */
class AndroidBleTransport(
    private val context: Context,
    private val operationTimeoutMs: Long = 8_000L,
) : BleTransport {

    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(BluetoothManager::class.java)

    private val adapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    private val _isConnected = MutableStateFlow(false)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _incomingPackets = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1024)
    override val incomingPackets: Flow<ByteArray> = _incomingPackets.asSharedFlow()

    private val _lastDisconnectReason = MutableStateFlow<String?>(null)
    override val lastDisconnectReason: StateFlow<String?> = _lastDisconnectReason.asStateFlow()

    private val gattMutex = Mutex()
    @Volatile
    private var gatt: BluetoothGatt? = null
    @Volatile
    private var txCharacteristic: BluetoothGattCharacteristic? = null

    private val pendingConnect = PendingGattOp()
    private val pendingServices = PendingGattOp()
    private val pendingDescriptorWrite = PendingGattOp()
    private val pendingCharacteristicWrite = PendingGattOp()

    @SuppressLint("MissingPermission")
    override fun scanDevices(): Flow<ScannedDevice> = callbackFlow {
        if (!hasPermission(Manifest.permission.BLUETOOTH_SCAN)) {
            close()
            return@callbackFlow
        }
        val btAdapter = adapter
        val scanner = btAdapter?.bluetoothLeScanner
        if (btAdapter == null || !btAdapter.isEnabled || scanner == null) {
            close()
            return@callbackFlow
        }

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                trySend(result.toScannedDevice())
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                for (r in results) {
                    trySend(r.toScannedDevice())
                }
            }

            override fun onScanFailed(errorCode: Int) {
                close()
            }
        }

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        // Unfiltered scan (Feature #1): discover all nearby BLE devices
        scanner.startScan(null, settings, callback)
        awaitClose {
            if (hasPermission(Manifest.permission.BLUETOOTH_SCAN)) {
                try {
                    scanner.stopScan(callback)
                } catch (_: IllegalStateException) {
                    // Bluetooth adapter may already be disabled while closing scan flow.
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun connect(address: String): BleResult<Unit> = gattMutex.withLock {
        if (!hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
            return@withLock BleResult.Failure(BleError.MissingPermissions)
        }
        val btAdapter = adapter ?: return@withLock BleResult.Failure(BleError.BluetoothDisabled)
        if (!btAdapter.isEnabled) {
            return@withLock BleResult.Failure(BleError.BluetoothDisabled)
        }

        closeGattLocked()
        _lastDisconnectReason.value = null

        val device = try {
            btAdapter.getRemoteDevice(address)
        } catch (e: IllegalArgumentException) {
            return@withLock BleResult.Failure(BleError.ConnectionFailed("Invalid Bluetooth address: $address"))
        }

        val connectDeferred = pendingConnect.begin()

        val newGatt = connectGattCompat(device)
        if (newGatt == null) {
            pendingConnect.clear(connectDeferred)
            return@withLock BleResult.Failure(BleError.ConnectionFailed("connectGatt returned null"))
        }
        gatt = newGatt

        val connectStatus = awaitDeferred(connectDeferred) ?: run {
            closeGattLocked()
            return@withLock BleResult.Failure(BleError.Timeout)
        }
        if (connectStatus != BluetoothGatt.GATT_SUCCESS) {
            closeGattLocked()
            return@withLock BleResult.Failure(BleError.ConnectionFailed("GATT connect status $connectStatus"))
        }

        val servicesDeferred = pendingServices.begin()
        if (!newGatt.discoverServices()) {
            closeGattLocked()
            return@withLock BleResult.Failure(BleError.ConnectionFailed("discoverServices failed to start"))
        }
        val discoverStatus = awaitDeferred(servicesDeferred) ?: run {
            closeGattLocked()
            return@withLock BleResult.Failure(BleError.Timeout)
        }
        if (discoverStatus != BluetoothGatt.GATT_SUCCESS) {
            closeGattLocked()
            return@withLock BleResult.Failure(BleError.ConnectionFailed("Service discovery failed ($discoverStatus)"))
        }

        logGattServices(newGatt)

        val resolved = resolveSwaglightCharacteristics(newGatt)
        if (resolved == null) {
            closeGattLocked()
            return@withLock BleResult.Failure(
                BleError.UnsupportedDevice("Device does not expose Swaglight service 0xFF00/0xFFE0"),
            )
        }
        val (rxChar, txChar) = resolved
        txCharacteristic = txChar

        if (!newGatt.setCharacteristicNotification(rxChar, true)) {
            closeGattLocked()
            return@withLock BleResult.Failure(BleError.ConnectionFailed("Failed to enable local RX notifications"))
        }
        val cccd = rxChar.getDescriptor(UUID.fromString(BleServiceUuids.CCCD))
        if (cccd != null) {
            val descDeferred = pendingDescriptorWrite.begin()
            val started = writeDescriptorCompat(newGatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            if (!started) {
                closeGattLocked()
                return@withLock BleResult.Failure(BleError.ConnectionFailed("Failed to write CCCD descriptor"))
            }
            val descStatus = awaitDeferred(descDeferred) ?: run {
                closeGattLocked()
                return@withLock BleResult.Failure(BleError.Timeout)
            }
            if (descStatus != BluetoothGatt.GATT_SUCCESS) {
                closeGattLocked()
                return@withLock BleResult.Failure(BleError.ConnectionFailed("CCCD write failed ($descStatus)"))
            }
        }

        // Legacy APK also enables notifications on TX (0xFF02) when notifiable; best-effort only.
        if ((txChar.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
            if (newGatt.setCharacteristicNotification(txChar, true)) {
                val txCccd = txChar.getDescriptor(UUID.fromString(BleServiceUuids.CCCD))
                if (txCccd != null) {
                    val txDescDeferred = pendingDescriptorWrite.begin()
                    if (writeDescriptorCompat(newGatt, txCccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)) {
                        val ignoredStatus = awaitDeferred(txDescDeferred)
                        if (ignoredStatus == null) {
                            pendingDescriptorWrite.clear(txDescDeferred)
                        }
                    } else {
                        pendingDescriptorWrite.clear(txDescDeferred)
                    }
                }
            }
        }

        // Request low-latency BLE connection interval for reliable multi-frame GIF streaming.
        val priorityAccepted = newGatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
        Log.d(TAG, "Connected to $address (rx=${rxChar.uuid}, tx=${txChar.uuid}, highPriority=$priorityAccepted)")

        _isConnected.value = true
        BleResult.Success(Unit)
    }

    @SuppressLint("MissingPermission")
    override suspend fun writePacket(packet: ByteArray): BleResult<Unit> = gattMutex.withLock {
        if (!hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
            return@withLock BleResult.Failure(BleError.MissingPermissions)
        }
        val activeGatt = gatt
        val tx = txCharacteristic
        if (!_isConnected.value || activeGatt == null || tx == null) {
            return@withLock BleResult.Failure(BleError.Disconnected)
        }

        val writeDeferred = pendingCharacteristicWrite.begin()

        val startMs = System.currentTimeMillis()
        if (packet.size >= 7 && packet[0] == 0x68.toByte() && packet[1] == 0x68.toByte()) {
            val len = (packet[2].toInt() and 0xFF) or ((packet[3].toInt() and 0xFF) shl 8)
            val op = packet[6].toInt() and 0xFF
            Log.d(TAG, "TX frame start op=0x${op.toString(16).uppercase().padStart(2, '0')} payloadLen=$len first=${packet.toHex()}")
        }

        val started = writeCharacteristicCompat(activeGatt, tx, packet)
        if (!started) {
            pendingCharacteristicWrite.clear(writeDeferred)
            Log.w(TAG, "TX writeCharacteristic rejected (len=${packet.size})")
            return@withLock BleResult.Failure(BleError.WriteFailed("GATT writeCharacteristic rejected"))
        }
        val status = awaitDeferred(writeDeferred) ?: run {
            pendingCharacteristicWrite.clear(writeDeferred)
            Log.w(TAG, "TX write timeout after ${System.currentTimeMillis() - startMs}ms")
            return@withLock BleResult.Failure(BleError.Timeout)
        }
        val elapsedMs = System.currentTimeMillis() - startMs
        if (elapsedMs > 100L || status != BluetoothGatt.GATT_SUCCESS) {
            Log.d(TAG, "TX write done status=$status elapsed=${elapsedMs}ms len=${packet.size}")
        }
        if (status != BluetoothGatt.GATT_SUCCESS) {
            if (!_isConnected.value) {
                return@withLock BleResult.Failure(BleError.Disconnected)
            }
            return@withLock BleResult.Failure(BleError.WriteFailed("GATT write status $status"))
        }
        BleResult.Success(Unit)
    }

    @SuppressLint("MissingPermission")
    override suspend fun disconnect() = gattMutex.withLock {
        _lastDisconnectReason.value = null
        closeGattLocked()
    }

    @SuppressLint("MissingPermission")
    private fun closeGattLocked() {
        pendingConnect.cancel()
        pendingServices.cancel()
        pendingDescriptorWrite.cancel()
        pendingCharacteristicWrite.cancel()

        val current = gatt
        gatt = null
        txCharacteristic = null
        _isConnected.value = false
        if (current != null && hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
            try {
                current.disconnect()
            } catch (_: IllegalStateException) {
                // Best-effort disconnect during teardown.
            }
            try {
                current.close()
            } catch (_: IllegalStateException) {
                // Best-effort close during teardown.
            }
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun connectGattCompat(device: android.bluetooth.BluetoothDevice): BluetoothGatt? =
        device.connectGatt(
            context,
            false,
            gattCallback,
            android.bluetooth.BluetoothDevice.TRANSPORT_LE,
        )

    internal fun resolveSwaglightCharacteristics(
        activeGatt: BluetoothGatt,
    ): Pair<BluetoothGattCharacteristic, BluetoothGattCharacteristic>? {
        val primary = activeGatt.getService(UUID.fromString(BleServiceUuids.PRIMARY_SERVICE))
        if (primary != null) {
            val rx = primary.getCharacteristic(UUID.fromString(BleServiceUuids.PRIMARY_RX_NOTIFY))
            val tx = primary.getCharacteristic(UUID.fromString(BleServiceUuids.PRIMARY_TX_WRITE))
            if (rx != null && tx != null) return rx to tx
        }
        val fallback = activeGatt.getService(UUID.fromString(BleServiceUuids.FALLBACK_SERVICE))
        if (fallback != null) {
            val rx = fallback.getCharacteristic(UUID.fromString(BleServiceUuids.FALLBACK_RX_NOTIFY))
            val tx = fallback.getCharacteristic(UUID.fromString(BleServiceUuids.FALLBACK_TX_WRITE))
            if (rx != null && tx != null) return rx to tx
        }
        return null
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun writeDescriptorCompat(
        activeGatt: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray,
    ): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        activeGatt.writeDescriptor(descriptor, value) == android.bluetooth.BluetoothStatusCodes.SUCCESS
    } else {
        descriptor.value = value
        activeGatt.writeDescriptor(descriptor)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun writeCharacteristicCompat(
        activeGatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        activeGatt.writeCharacteristic(
            characteristic,
            value,
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE,
        ) == android.bluetooth.BluetoothStatusCodes.SUCCESS
    } else {
        characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        characteristic.value = value
        activeGatt.writeCharacteristic(characteristic)
    }

    private suspend fun awaitDeferred(deferred: CompletableDeferred<Int>): Int? = try {
        withTimeout(operationTimeoutMs) { deferred.await() }
    } catch (_: TimeoutCancellationException) {
        null
    }

    private fun hasPermission(permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun ScanResult.toScannedDevice(): ScannedDevice {
        val deviceName = scanRecord?.deviceName ?: runCatching { device.name }.getOrNull()
        val uuids = scanRecord?.serviceUuids?.map { it.uuid.toString().lowercase() }?.toSet().orEmpty()
        return ScannedDevice(
            address = device.address,
            name = deviceName,
            rssi = rssi,
            advertisedServiceUuids = uuids,
        )
    }

    internal val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(cbGatt: BluetoothGatt, status: Int, newState: Int) {
            val label = if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                "CONNECTED"
            } else {
                formatGattStatus(status)
            }
            Log.d(TAG, "onConnectionStateChange status=$status ($label) newState=$newState")
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                pendingConnect.complete(BluetoothGatt.GATT_SUCCESS)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                _lastDisconnectReason.value = formatGattStatus(status)
                val connectCode = if (status == BluetoothGatt.GATT_SUCCESS) -1 else status
                pendingConnect.complete(connectCode)
                pendingServices.complete(-1)
                pendingDescriptorWrite.complete(-1)
                pendingCharacteristicWrite.complete(-1)
                _isConnected.value = false
                if (cbGatt === gatt) {
                    gatt = null
                    txCharacteristic = null
                    if (hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
                        try {
                            cbGatt.close()
                        } catch (_: IllegalStateException) {
                            // Best-effort cleanup of dropped GATT handle so Android frees client slot immediately.
                        }
                    }
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            pendingServices.complete(status)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            pendingDescriptorWrite.complete(status)
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            pendingCharacteristicWrite.complete(status)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            val copy = value.copyOf()
            Log.d(TAG, "RX [${characteristic.uuid.toString().take(8)}] (${copy.size}B): ${copy.toHex()}")
            _incomingPackets.tryEmit(copy)
        }

        @Deprecated("API 31-32 callback")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                characteristic.value?.let {
                    val copy = it.copyOf()
                    Log.d(TAG, "RX [${characteristic.uuid.toString().take(8)}] (${copy.size}B): ${copy.toHex()}")
                    _incomingPackets.tryEmit(copy)
                }
            }
        }
    }

    private fun logGattServices(activeGatt: BluetoothGatt) {
        for (service in activeGatt.services) {
            Log.d(TAG, "GATT Service: ${service.uuid}")
            for (ch in service.characteristics) {
                val descs = ch.descriptors.joinToString(",") { it.uuid.toString().take(8) }
                Log.d(
                    TAG,
                    "  Char ${ch.uuid} props=0x${ch.properties.toString(16)} descs=[$descs]",
                )
            }
        }
    }

    companion object {
        private const val TAG: String = "SpokeCanvasBle"

        internal fun formatGattStatus(status: Int): String = when (status) {
            BluetoothGatt.GATT_SUCCESS -> "Normal disconnect (HCI 0)"
            8 -> "Connection timeout — wheel light stopped responding (HCI 8)"
            19 -> "Wheel light closed connection — check battery or auto-sleep (HCI 19)"
            22 -> "Phone terminated connection (HCI 22)"
            34 -> "BLE link timeout (HCI 34)"
            62 -> "Failed to establish BLE link (HCI 62)"
            133 -> "Android GATT error (status 133)"
            257 -> "GATT failure (status 257)"
            else -> "BLE status $status (0x${status.toString(16).uppercase()})"
        }
    }
}

/**
 * Lock-free single-slot handoff between a coroutine waiting on a BLE GATT operation and Android's
 * Binder callback thread. Clears the slot atomically via [AtomicReference.getAndSet] *before*
 * completing the [CompletableDeferred] so a rapidly resumed next write cannot be wiped out.
 */
internal class PendingGattOp {
    private val slot = AtomicReference<CompletableDeferred<Int>?>(null)

    fun begin(): CompletableDeferred<Int> {
        val next = CompletableDeferred<Int>()
        slot.getAndSet(next)?.cancel()
        return next
    }

    fun complete(status: Int) {
        slot.getAndSet(null)?.complete(status)
    }

    fun clear(expected: CompletableDeferred<Int>) {
        slot.compareAndSet(expected, null)
    }

    fun cancel() {
        slot.getAndSet(null)?.cancel()
    }
}
