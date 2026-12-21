package io.github.jeremiahcallahan.spokecanvas.core

/**
 * Unfiltered BLE scan ranker (Feature #1 / C-01):
 * - Discovers any nearby BLE device without hard MAC/name filters.
 * - Bubbles likely Swaglight/Balight devices (0xFF00/0xFFE0 UUID, name prefix, or 00:15:83 MAC) to the top.
 * - Sorts within each tier by RSSI descending (strongest signal first).
 * - Hides unnamed non-light devices unless [showUnnamed] is enabled.
 */
object ScanDeviceRanker {
    fun rank(devices: Collection<ScannedDevice>, showUnnamed: Boolean): List<ScannedDevice> =
        devices
            .filter { device ->
                device.isLikelySwaglight || showUnnamed || !device.name.isNullOrBlank()
            }
            .sortedWith(
                compareByDescending<ScannedDevice> { it.isLikelySwaglight }
                    .thenByDescending { it.rssi }
                    .thenBy { it.address },
            )
}
