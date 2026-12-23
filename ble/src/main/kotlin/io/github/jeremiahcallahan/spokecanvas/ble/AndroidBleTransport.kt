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
import io.github.jeremiahcallahan.spokecanvas.core.BleError
import io.github.jeremiahcallahan.spokecanvas.core.BleResult
import io.github.jeremiahcallahan.spokecanvas.core.BleServiceUuids
import io.github.jeremiahcallahan.spokecanvas.core.BleTransport
import io.github.jeremiahcallahan.spokecanvas.core.ScannedDevice
import java.util.UUID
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

    private val _incomingPackets = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
    override val incomingPackets: Flow<ByteArray> = _incomingPackets.asSharedFlow()

    private val _lastDisconnectReason = MutableStateFlow<String?>(null)
    override val lastDisconnectReason: StateFlow<String?> = _lastDisconnectReason.asStateFlow()

    private val gattMutex = Mutex()
    @Volatile
    private var gatt: BluetoothGatt? = null
    @Volatile
    private var txCharacteristic: BluetoothGattCharacteristic? = null

    @Volatile
    private var pendingConnect: CompletableDeferred<Int>? = null

    @Volatile
    private var pendingServices: CompletableDeferred<Int>? = null

    @Volatile
    private var pendingDescriptorWrite: CompletableDeferred<Int>? = null

    @Volatile
    private var pendingCharacteristicWrite: CompletableDeferred<Int>? = null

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

        val connectDeferred = CompletableDeferred<Int>()
        pendingConnect = connectDeferred

        val newGatt = connectGattCompat(device)
        if (newGatt == null) {
            pendingConnect = null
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

        val servicesDeferred = CompletableDeferred<Int>()
        pendingServices = servicesDeferred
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
            val descDeferred = CompletableDeferred<Int>()
            pendingDescriptorWrite = descDeferred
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
                    val txDescDeferred = CompletableDeferred<Int>()
                    pendingDescriptorWrite = txDescDeferred
                    if (writeDescriptorCompat(newGatt, txCccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)) {
                        val ignoredStatus = awaitDeferred(txDescDeferred)
                        if (ignoredStatus == null) {
                            pendingDescriptorWrite = null
                        }
                    } else {
                        pendingDescriptorWrite = null
                    }
                }
            }
        }

        // Request low-latency BLE connection interval for reliable multi-frame GIF streaming.
        val priorityAccepted = newGatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
        if (!priorityAccepted) {
            // Non-fatal: continue with default connection interval.
        }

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

        val writeDeferred = CompletableDeferred<Int>()
        pendingCharacteristicWrite = writeDeferred

        val started = writeCharacteristicCompat(activeGatt, tx, packet)
        if (!started) {
            pendingCharacteristicWrite = null
            return@withLock BleResult.Failure(BleError.WriteFailed("GATT writeCharacteristic rejected"))
        }
        val status = awaitDeferred(writeDeferred) ?: return@withLock BleResult.Failure(BleError.Timeout)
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
        pendingConnect?.cancel()
        pendingServices?.cancel()
        pendingDescriptorWrite?.cancel()
        pendingCharacteristicWrite?.cancel()
        pendingConnect = null
        pendingServices = null
        pendingDescriptorWrite = null
        pendingCharacteristicWrite = null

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

    private fun resolveSwaglightCharacteristics(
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

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(cbGatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                pendingConnect?.complete(BluetoothGatt.GATT_SUCCESS)
                pendingConnect = null
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                _lastDisconnectReason.value = formatGattStatus(status)
                pendingConnect?.complete(if (status == BluetoothGatt.GATT_SUCCESS) -1 else status)
                pendingConnect = null
                pendingServices?.complete(-1)
                pendingServices = null
                pendingDescriptorWrite?.complete(-1)
                pendingDescriptorWrite = null
                pendingCharacteristicWrite?.complete(-1)
                pendingCharacteristicWrite = null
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
            pendingServices?.complete(status)
            pendingServices = null
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            pendingDescriptorWrite?.complete(status)
            pendingDescriptorWrite = null
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            pendingCharacteristicWrite?.complete(status)
            pendingCharacteristicWrite = null
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            _incomingPackets.tryEmit(value.copyOf())
        }

        @Deprecated("API 31-32 callback")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                characteristic.value?.let { _incomingPackets.tryEmit(it.copyOf()) }
            }
        }
    }

    companion object {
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
