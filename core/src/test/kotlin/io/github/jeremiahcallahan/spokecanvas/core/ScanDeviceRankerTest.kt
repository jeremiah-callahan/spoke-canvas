package io.github.jeremiahcallahan.spokecanvas.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ScanDeviceRankerTest {

    @Test
    fun `bubbles likely Swaglight devices to top and sorts remaining by RSSI descending`() {
        val raw = listOf(
            ScannedDevice(address = "AA:BB:CC:00:00:01", name = "Watch", rssi = -40),
            ScannedDevice(address = "AA:BB:CC:00:00:02", name = "Swaglight123", rssi = -75),
            ScannedDevice(address = "00:15:83:11:22:33", name = "WheelRear", rssi = -80),
            ScannedDevice(address = "AA:BB:CC:00:00:04", name = "Speaker", rssi = -60),
            ScannedDevice(
                address = "AA:BB:CC:00:00:05",
                name = "CustomLight",
                rssi = -68,
                advertisedServiceUuids = setOf(BleServiceUuids.PRIMARY_SERVICE),
            ),
        )

        val ranked = ScanDeviceRanker.rank(raw, showUnnamed = false)
        assertEquals(
            listOf(
                "AA:BB:CC:00:00:05", // likely light, -68
                "AA:BB:CC:00:00:02", // likely light, -75
                "00:15:83:11:22:33", // likely light (MAC), -80
                "AA:BB:CC:00:00:01", // other, -40
                "AA:BB:CC:00:00:04", // other, -60
            ),
            ranked.map { it.address },
        )
    }

    @Test
    fun `hides unnamed non-light devices unless showUnnamed is enabled`() {
        val raw = listOf(
            ScannedDevice(address = "11:22:33:44:55:66", name = null, rssi = -50),
            ScannedDevice(address = "00:15:83:AA:BB:CC", name = null, rssi = -70),
            ScannedDevice(address = "22:33:44:55:66:77", name = "Headphones", rssi = -65),
        )

        val defaultList = ScanDeviceRanker.rank(raw, showUnnamed = false)
        assertEquals(listOf("00:15:83:AA:BB:CC", "22:33:44:55:66:77"), defaultList.map { it.address })

        val withUnnamed = ScanDeviceRanker.rank(raw, showUnnamed = true)
        assertEquals(
            listOf("00:15:83:AA:BB:CC", "11:22:33:44:55:66", "22:33:44:55:66:77"),
            withUnnamed.map { it.address },
        )
    }
}
