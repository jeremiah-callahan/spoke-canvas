package io.github.jeremiahcallahan.spokecanvas.ble

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import io.github.jeremiahcallahan.spokecanvas.core.BleError
import io.github.jeremiahcallahan.spokecanvas.core.BleResult
import io.github.jeremiahcallahan.spokecanvas.core.BleServiceUuids
import java.util.UUID
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidBleTransportRobolectricTest {

    private lateinit var app: Application
    private lateinit var adapter: BluetoothAdapter

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        val manager = app.getSystemService(BluetoothManager::class.java)
        adapter = manager.adapter
        shadowOf(adapter).setEnabled(true)
        shadowOf(app).grantPermissions(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
        )
    }

    @Test
    fun `connect and writePacket enforce BLUETOOTH_CONNECT permission and adapter enabled state`() = runBlocking {
        val transport = AndroidBleTransport(app, operationTimeoutMs = 500L)

        // Missing permission -> MissingPermissions
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        assertEquals(
            BleResult.Failure(BleError.MissingPermissions),
            transport.connect("00:15:83:00:00:01"),
        )
        assertEquals(
            BleResult.Failure(BleError.MissingPermissions),
            transport.writePacket(byteArrayOf(0x68, 0x68)),
        )

        // Permission granted, adapter disabled -> BluetoothDisabled
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(adapter).setEnabled(false)
        assertEquals(
            BleResult.Failure(BleError.BluetoothDisabled),
            transport.connect("00:15:83:00:00:01"),
        )

        // Adapter enabled, invalid MAC -> ConnectionFailed
        shadowOf(adapter).setEnabled(true)
        val invalid = transport.connect("NOT_A_VALID_MAC")
        assertTrue("Expected ConnectionFailed, got $invalid", invalid is BleResult.Failure && invalid.error is BleError.ConnectionFailed)

        // Write while disconnected -> Disconnected
        assertEquals(
            BleResult.Failure(BleError.Disconnected),
            transport.writePacket(byteArrayOf(0x68, 0x68)),
        )

        // Disconnect while idle is safe
        transport.disconnect()
        assertFalse(transport.isConnected.value)
        assertNull(transport.lastDisconnectReason.value)
    }

    @Test
    fun `scanDevices closes cleanly when BLUETOOTH_SCAN denied or adapter disabled`() = runBlocking {
        val transport = AndroidBleTransport(app)

        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_SCAN)
        assertTrue(transport.scanDevices().toList().isEmpty())

        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN)
        shadowOf(adapter).setEnabled(false)
        assertTrue(transport.scanDevices().toList().isEmpty())
    }

    @Test
    @Suppress("DEPRECATION")
    fun `resolveSwaglightCharacteristics prefers 0xFF00, falls back to 0xFFE0, and rejects unsupported`() {
        val transport = AndroidBleTransport(app)
        val device = adapter.getRemoteDevice("02:11:23:34:56:81")
        val gatt = device.connectGatt(app, false, transport.gattCallback, BluetoothDevice.TRANSPORT_LE)

        // Unsupported service only -> null
        val heartRate = BluetoothGattService(
            UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb"),
            BluetoothGattService.SERVICE_TYPE_PRIMARY,
        )
        shadowOf(gatt).addDiscoverableService(heartRate)
        gatt.discoverServices()
        assertNull(transport.resolveSwaglightCharacteristics(gatt))

        // Add fallback 0xFFE0 service -> resolves FFE1/FFE2
        val fallback = BluetoothGattService(
            UUID.fromString(BleServiceUuids.FALLBACK_SERVICE),
            BluetoothGattService.SERVICE_TYPE_PRIMARY,
        )
        fallback.addCharacteristic(
            BluetoothGattCharacteristic(
                UUID.fromString(BleServiceUuids.FALLBACK_RX_NOTIFY),
                BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ,
            ),
        )
        fallback.addCharacteristic(
            BluetoothGattCharacteristic(
                UUID.fromString(BleServiceUuids.FALLBACK_TX_WRITE),
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE,
            ),
        )
        shadowOf(gatt).addDiscoverableService(fallback)
        gatt.discoverServices()
        val resolvedFallback = transport.resolveSwaglightCharacteristics(gatt)
        assertNotNull(resolvedFallback)
        assertEquals(UUID.fromString(BleServiceUuids.FALLBACK_RX_NOTIFY), resolvedFallback!!.first.uuid)
        assertEquals(UUID.fromString(BleServiceUuids.FALLBACK_TX_WRITE), resolvedFallback.second.uuid)

        // Add primary 0xFF00 service -> prefers FF01/FF02 over FFE0
        val primary = BluetoothGattService(
            UUID.fromString(BleServiceUuids.PRIMARY_SERVICE),
            BluetoothGattService.SERVICE_TYPE_PRIMARY,
        )
        primary.addCharacteristic(
            BluetoothGattCharacteristic(
                UUID.fromString(BleServiceUuids.PRIMARY_RX_NOTIFY),
                BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ,
            ),
        )
        primary.addCharacteristic(
            BluetoothGattCharacteristic(
                UUID.fromString(BleServiceUuids.PRIMARY_TX_WRITE),
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE,
            ),
        )
        shadowOf(gatt).addDiscoverableService(primary)
        gatt.discoverServices()
        val resolvedPrimary = transport.resolveSwaglightCharacteristics(gatt)
        assertNotNull(resolvedPrimary)
        assertEquals(UUID.fromString(BleServiceUuids.PRIMARY_RX_NOTIFY), resolvedPrimary!!.first.uuid)
        assertEquals(UUID.fromString(BleServiceUuids.PRIMARY_TX_WRITE), resolvedPrimary.second.uuid)

        gatt.close()
    }

    @Test
    @Suppress("DEPRECATION")
    fun `gattCallback emits incoming RX bytes and records HCI reason on unexpected disconnect`() = runBlocking {
        val transport = AndroidBleTransport(app)
        val device = adapter.getRemoteDevice("02:11:23:34:56:81")
        val gatt = device.connectGatt(app, false, transport.gattCallback, BluetoothDevice.TRANSPORT_LE)
        val rxChar = BluetoothGattCharacteristic(
            UUID.fromString(BleServiceUuids.PRIMARY_RX_NOTIFY),
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ,
        )
        val cccd = BluetoothGattDescriptor(
            UUID.fromString(BleServiceUuids.CCCD),
            BluetoothGattDescriptor.PERMISSION_WRITE,
        )
        rxChar.addDescriptor(cccd)

        // Incoming notification emits defensive copy onto incomingPackets
        val payload = byteArrayOf(0x68, 0x68, 0x05, 0x00, 0x02, 0x01, 0x08, 0x03, 0x00, 0x0E, 0x16)
        var received: ByteArray? = null
        val job = launch(start = CoroutineStart.UNDISPATCHED) { received = transport.incomingPackets.first() }
        transport.gattCallback.onCharacteristicChanged(gatt, rxChar, payload)
        withTimeout(2_000L) { job.join() }
        assertArrayEquals(payload, received)

        // Descriptor/service/write callbacks complete cleanly when idle
        transport.gattCallback.onServicesDiscovered(gatt, BluetoothGatt.GATT_SUCCESS)
        transport.gattCallback.onDescriptorWrite(gatt, cccd, BluetoothGatt.GATT_SUCCESS)
        transport.gattCallback.onCharacteristicWrite(gatt, rxChar, BluetoothGatt.GATT_SUCCESS)

        // Unexpected disconnect records HCI 34 reason and marks disconnected
        transport.gattCallback.onConnectionStateChange(gatt, 34, BluetoothProfile.STATE_DISCONNECTED)
        assertFalse(transport.isConnected.value)
        assertEquals("BLE link timeout (HCI 34)", transport.lastDisconnectReason.value)

        gatt.close()
    }
}
