package io.github.jeremiahcallahan.spokecanvas

import io.github.jeremiahcallahan.spokecanvas.core.BleServiceUuids
import io.github.jeremiahcallahan.spokecanvas.core.FakeSwaglightPeripheral
import io.github.jeremiahcallahan.spokecanvas.core.InMemoryAlbumStore
import io.github.jeremiahcallahan.spokecanvas.core.InMemoryResourceLabelStore
import io.github.jeremiahcallahan.spokecanvas.core.InMemoryWheelSlotStore
import io.github.jeremiahcallahan.spokecanvas.core.ScannedDevice
import io.github.jeremiahcallahan.spokecanvas.core.WheelSlot
import io.github.jeremiahcallahan.spokecanvas.imaging.DecodedMedia
import io.github.jeremiahcallahan.spokecanvas.imaging.FramingConfig
import io.github.jeremiahcallahan.spokecanvas.imaging.RgbaImage
import io.github.jeremiahcallahan.spokecanvas.imaging.TimedFrame
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SpokeCanvasViewModelTest {

    @Test
    fun `scan discovers unfiltered BLE devices and ranks likely lights first`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(
            advertisedDevices = listOf(
                ScannedDevice("AA:BB:CC:00:00:01", "Speaker", rssi = -45),
                ScannedDevice("AA:BB:CC:00:00:02", null, rssi = -50),
                ScannedDevice("00:15:83:11:22:33", "Swaglight123", rssi = -70, setOf(BleServiceUuids.PRIMARY_SERVICE)),
            ),
        )
        val vm = SpokeCanvasViewModel(
            transport = peripheral,
            slotStore = InMemoryWheelSlotStore(),
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )

        vm.startScan()
        advanceUntilIdle()

        // Default hides unnamed non-lights and bubbles Swaglight123 to top
        assertEquals(listOf("00:15:83:11:22:33", "AA:BB:CC:00:00:01"), vm.uiState.value.scannedDevices.map { it.address })

        vm.setShowUnnamedDevices(true)
        assertEquals(3, vm.uiState.value.scannedDevices.size)
        vm.onClearedForTest()
    }

    @Test
    fun `pair and connect saves wheel slot, runs handshake, and supports sleep, preset upload, and clear flash`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(mainVersion = 1, minVersion = 2, batteryMv = 7700)
        val store = InMemoryWheelSlotStore()
        val vm = SpokeCanvasViewModel(
            transport = peripheral,
            slotStore = store,
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )

        val light = ScannedDevice("00:15:83:AA:BB:CC", "Swaglight123", -55, setOf(BleServiceUuids.PRIMARY_SERVICE))
        vm.pairAndConnect(light)
        advanceUntilIdle()

        val connected = vm.uiState.value
        assertTrue(connected.isConnected)
        assertEquals("Swaglight Quad", connected.modelLabel)
        assertEquals(7700, connected.batteryMv)
        assertEquals("00:15:83:AA:BB:CC", store.loadAll()[WheelSlot.FRONT]?.address)

        // Toggle sleep
        vm.toggleSleep()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isSleeping)

        // Wake back up
        vm.toggleSleep()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isSleeping)

        // Adjust brightness
        vm.setBrightness(65)
        assertEquals(65, vm.uiState.value.brightnessPercent)

        // Upload built-in procedural preset
        vm.uploadPreset("rgb_quadrant")
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isUploading)
        assertEquals(1, vm.uiState.value.storedResourceIds.size)
        assertNull(vm.uiState.value.errorMessage)

        // Clear all flash storage (CMD 0x0A)
        vm.clearAllLightStorage()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.storedResourceIds.isEmpty())

        // Forget light removes wheel slot & disconnects
        vm.forgetActiveSlot()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isConnected)
        assertNull(store.loadAll()[WheelSlot.FRONT])
        vm.onClearedForTest()
    }

    @Test
    fun `upload imported animated media succeeds and FlashFull surfaces actionable error`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(simulateFlashFull = true)
        val vm = SpokeCanvasViewModel(
            transport = peripheral,
            slotStore = InMemoryWheelSlotStore(),
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )

        vm.pairAndConnect(ScannedDevice("00:15:83:00:00:01", "Swaglight321", -60))
        advanceUntilIdle()

        val media = DecodedMedia(
            frames = listOf(
                TimedFrame(RgbaImage.solid(64, 64, 0xFFFF0000.toInt()), delayMs = 120),
                TimedFrame(RgbaImage.solid(64, 64, 0xFF00FF00.toInt()), delayMs = 120),
            ),
            isAnimated = true,
        )
        vm.uploadImportedMedia("Test Animation", media)
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.errorMessage)
        assertTrue(vm.uiState.value.showFlashFullHint)

        // Clear flash -> re-upload succeeds
        vm.clearAllLightStorage()
        advanceUntilIdle()
        vm.uploadImportedMedia("Test Animation", media)
        advanceUntilIdle()
        assertNull(vm.uiState.value.errorMessage)
        assertFalse(vm.uiState.value.showFlashFullHint)
        assertEquals(1, vm.uiState.value.storedResourceIds.size)
        vm.onClearedForTest()
    }

    @Test
    fun `selecting preset or imported media updates live POV preview frames and uploadSelected sends them`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(mainVersion = 1, minVersion = 2)
        val vm = SpokeCanvasViewModel(
            transport = peripheral,
            slotStore = InMemoryWheelSlotStore(),
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )

        // Default startup already populates a live POV preview
        assertTrue(vm.uiState.value.previewFrames.isNotEmpty())

        // Selecting an animated polar-native preset updates previewFrames to 4 frames
        vm.selectPresetForPreview("pulse_rings")
        assertEquals("Pulse Rings", vm.uiState.value.selectedLabel)
        assertEquals(4, vm.uiState.value.previewFrames.size)
        assertFalse(vm.uiState.value.isImportedPreview)

        // Toggling LED gamma & framing updates preview cleanly
        vm.setGammaEnabled(false)
        assertFalse(vm.uiState.value.gammaEnabled)

        val imported = DecodedMedia(listOf(TimedFrame(RgbaImage.solid(100, 100, 0xFF00FF00.toInt()), 1000)))
        vm.selectImportedMediaForPreview("Custom Photo", imported)
        assertTrue(vm.uiState.value.isImportedPreview)
        assertEquals("Custom Photo", vm.uiState.value.selectedLabel)

        vm.updateFraming(FramingConfig(zoom = 1.5f, offsetX = 0.2f, offsetY = -0.1f))
        assertEquals(1.5f, vm.uiState.value.framing.zoom, 0.001f)

        // Connect and send currently previewed media
        vm.pairAndConnect(ScannedDevice("00:15:83:00:00:01", "balight032", -55))
        advanceUntilIdle()
        assertEquals(47, vm.uiState.value.ledCount)
        assertEquals(19, vm.uiState.value.hubOffset)
        assertEquals(18, vm.uiState.value.remainingCapacity)

        vm.uploadSelectedPreview()
        advanceUntilIdle()
        assertNull(vm.uiState.value.errorMessage)
        assertEquals(1, vm.uiState.value.storedResourceIds.size)
        vm.onClearedForTest()
    }

    @Test
    fun `phase 2 rename, auto-sleep, storage gauge, stored replay, albums, gif speed, and hall fault`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(mainVersion = 1, minVersion = 2)
        val slotStore = InMemoryWheelSlotStore()
        val albumStore = InMemoryAlbumStore()
        val labelStore = InMemoryResourceLabelStore()
        val vm = SpokeCanvasViewModel(
            transport = peripheral,
            slotStore = slotStore,
            albumStore = albumStore,
            labelStore = labelStore,
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )

        vm.pairAndConnect(ScannedDevice("00:15:83:00:00:01", "balight032", -55))
        advanceUntilIdle()

        // Rename light (CMD 0x0D)
        vm.renameActiveLight("NightQuad")
        advanceUntilIdle()
        assertEquals("NightQuad", peripheral.deviceName)
        assertEquals("NightQuad", slotStore.loadAll()[WheelSlot.FRONT]?.displayName)

        // Auto-sleep config (CMD 0x11)
        vm.configureAutoSleep(enabled = true, seconds = 180)
        advanceUntilIdle()
        assertTrue(peripheral.autoSleepEnabled)
        assertEquals(180, peripheral.autoSleepSeconds)
        assertTrue(vm.uiState.value.autoSleepEnabled)
        assertEquals(180, vm.uiState.value.autoSleepSeconds)

        // GIF speed (CMD 0x08) on animated preset: enforces 200ms firmware floor at 2.0x and scales at 0.5x
        vm.setGifSpeedMultiplier(2.0f)
        vm.uploadPreset("pulse_rings")
        advanceUntilIdle()
        assertEquals(200, peripheral.lastGifGapMs)

        vm.setGifSpeedMultiplier(0.5f)
        vm.setBrightness(90)
        vm.uploadPreset("pulse_rings")
        advanceUntilIdle()
        assertEquals(300, peripheral.lastGifGapMs)
        val uploadedId = vm.uiState.value.storedResourceIds.last()
        assertEquals("Pulse Rings", vm.uiState.value.storedLabels[uploadedId.hex])
        assertEquals(2, vm.uiState.value.storageUsage.usedSlots)
        assertTrue(vm.uiState.value.storageUsage.percentFull > 0)

        // Replay stored item directly without uploading chunks
        val chunksBeforeReplay = peripheral.receivedChunkCount
        vm.playStoredItem(uploadedId)
        advanceUntilIdle()
        assertEquals(chunksBeforeReplay, peripheral.receivedChunkCount)
        assertEquals(listOf(uploadedId), peripheral.lastPlayedIds)

        // Local Album / Playlist + Slideshow interval & random order
        vm.saveAlbum("Commute Mix", listOf("rainbow_spiral", "neon_pinwheel"))
        val album = vm.uiState.value.albums.single()
        assertEquals("Commute Mix", album.name)

        vm.setSlideshowIntervalSeconds(5)
        vm.setSlideshowRandomOrder(true)
        vm.uploadAndPlayAlbum(album.id)
        advanceUntilIdle()
        assertEquals(5000, peripheral.lastPlayIntervalMs)
        assertEquals(2, peripheral.lastPlayedIds.size)

        // Delete single stored item
        vm.deleteStoredItem(uploadedId)
        advanceUntilIdle()
        assertFalse(uploadedId in vm.uiState.value.storedResourceIds)

        // Hall sensor fault alert (CMD 0x12)
        peripheral.emitUnsolicitedHallSensorFault()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.hallSensorFault)
        vm.dismissHallFault()
        assertFalse(vm.uiState.value.hallSensorFault)

        vm.onClearedForTest()
    }

    @Test
    fun `live Hall and speed monitor only collects CMD 0x10 telemetry while feature page is active`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(mainVersion = 1, minVersion = 2)
        val vm = SpokeCanvasViewModel(
            transport = peripheral,
            slotStore = InMemoryWheelSlotStore(),
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )

        vm.pairAndConnect(ScannedDevice("00:15:83:00:00:01", "balight032", -55))
        advanceUntilIdle()

        // Default off (battery-saving): CMD 0x10 packets are ignored
        assertFalse(vm.uiState.value.isHallMonitorActive)
        peripheral.emitUnsolicitedSpeedTelemetry("14.2")
        advanceUntilIdle()
        assertEquals(0, vm.uiState.value.hallPulseCount)
        assertNull(vm.uiState.value.lastSpeedRaw)

        // Activate dedicated Magnet & Speed Alignment page
        vm.setHallMonitorActive(true)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isHallMonitorActive)

        peripheral.emitUnsolicitedSpeedTelemetry("18.5")
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.hallPulseCount)
        assertEquals("18.5", vm.uiState.value.lastSpeedRaw)
        assertEquals(18.5f, vm.uiState.value.lastSpeedNumeric!!, 0.001f)

        // Reset clears counters while staying active
        vm.resetHallMonitor()
        assertEquals(0, vm.uiState.value.hallPulseCount)
        assertNull(vm.uiState.value.lastSpeedRaw)

        // Leaving page turns off collector immediately to preserve battery
        vm.setHallMonitorActive(false)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isHallMonitorActive)
        peripheral.emitUnsolicitedSpeedTelemetry("22.0")
        advanceUntilIdle()
        assertEquals(0, vm.uiState.value.hallPulseCount)
        assertNull(vm.uiState.value.lastSpeedRaw)

        vm.onClearedForTest()
    }

    @Test
    fun `Hall alignment monitor captures raw BLE RX packets only while active and clears on reset`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(mainVersion = 1, minVersion = 2)
        val vm = SpokeCanvasViewModel(
            transport = peripheral,
            slotStore = InMemoryWheelSlotStore(),
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )

        vm.pairAndConnect(ScannedDevice("00:15:83:00:00:01", "balight032", -55))
        advanceUntilIdle()

        // While inactive, raw BLE packets are NOT logged
        peripheral.emitRawPacket(byteArrayOf(0xAA.toByte(), 0x55))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.recentRawRxPackets.isEmpty())

        // While active, both unframed raw packets and protocol frames are captured
        vm.setHallMonitorActive(true)
        advanceUntilIdle()
        peripheral.emitRawPacket(byteArrayOf(0xAA.toByte(), 0x55, 0x31, 0x32))
        peripheral.emitUnsolicitedSpeedTelemetry("12.3")
        advanceUntilIdle()

        val log = vm.uiState.value.recentRawRxPackets
        assertEquals(2, log.size)
        assertTrue(log.any { "AA 55 31 32" in it.hex })
        assertTrue(log.any { "0x10" in it.summary })

        // Reset clears raw log too
        vm.resetHallMonitor()
        assertTrue(vm.uiState.value.recentRawRxPackets.isEmpty())

        // Inactive stops capturing raw packets immediately
        vm.setHallMonitorActive(false)
        advanceUntilIdle()
        peripheral.emitRawPacket(byteArrayOf(0xDE.toByte(), 0xAD.toByte()))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.recentRawRxPackets.isEmpty())

        vm.onClearedForTest()
    }

    @Test
    fun `mid-upload disconnect surfaces exact frame stage and HCI reason in errorMessage`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(
            mainVersion = 1,
            minVersion = 2,
            disconnectAfterChunks = 3,
            disconnectReason = "Connection timeout — wheel light stopped responding (HCI 8)",
        )
        val vm = SpokeCanvasViewModel(
            transport = peripheral,
            slotStore = InMemoryWheelSlotStore(),
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )

        vm.pairAndConnect(ScannedDevice("00:15:83:00:00:01", "balight032", -55))
        advanceUntilIdle()

        vm.uploadPreset("pulse_rings")
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isConnected)
        assertFalse(vm.uiState.value.isUploading)
        val error = vm.uiState.value.errorMessage
        assertNotNull("Expected detailed disconnect error", error)
        assertTrue("Expected HCI 8 in error: $error", "HCI 8" in error!!)
        assertTrue("Expected Frame 1/4 in error: $error", "Frame 1/4" in error)

        vm.onClearedForTest()
    }

    @Test
    fun `viewmodel covers wheel slot switching, GIF merger, album deletion, error mapping, and banner actions`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(mainVersion = 1, minVersion = 2)
        val slotStore = InMemoryWheelSlotStore()
        val vm = SpokeCanvasViewModel(
            transport = peripheral,
            slotStore = slotStore,
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )

        // Wheel slot switching & no-op same slot
        vm.selectWheelSlot(WheelSlot.FRONT)
        vm.selectWheelSlot(WheelSlot.REAR)
        assertEquals(WheelSlot.REAR, vm.uiState.value.activeSlot)

        // Reverse display & brightness edge clamps
        vm.setReverseDisplay(true)
        assertTrue(vm.uiState.value.reverseDisplay)
        vm.setBrightness(100)
        vm.setBrightness(150)
        assertEquals(100, vm.uiState.value.brightnessPercent)

        // GIF merger validation (<2 fails, >=2 produces animated preview)
        vm.mergePresetsAsGifAndPreview("Bad", listOf("rainbow_spiral"))
        assertNotNull(vm.uiState.value.errorMessage)
        vm.mergePresetsAsGifAndPreview("Dual", listOf("rainbow_spiral", "neon_pinwheel"), frameDelayMs = 400)
        assertNull(vm.uiState.value.errorMessage)
        assertTrue(vm.uiState.value.isImportedPreview)
        assertEquals(2, vm.uiState.value.previewFrames.size)

        // Album validation & deletion
        vm.saveAlbum("Empty", emptyList())
        assertNotNull(vm.uiState.value.errorMessage)
        vm.saveAlbum("Night", listOf("rainbow_spiral"))
        val albumId = vm.uiState.value.albums.single().id
        vm.uploadAndPlayAlbum(albumId) // disconnected guard
        assertNotNull(vm.uiState.value.errorMessage)
        vm.deleteAlbum(albumId)
        assertTrue(vm.uiState.value.albums.isEmpty())

        // Connect, upload merged GIF, playAllStoredItems, blank rename guard, cancelUpload, disconnect, connectActiveSlot
        vm.pairAndConnect(ScannedDevice("00:15:83:00:00:01", "balight032", -55))
        advanceUntilIdle()
        vm.uploadSelectedPreview()
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.storedResourceIds.size)

        vm.playAllStoredItems()
        advanceUntilIdle()
        assertNull(vm.uiState.value.errorMessage)

        vm.renameActiveLight("   ")
        assertNotNull(vm.uiState.value.errorMessage)
        vm.dismissBanner()
        assertNull(vm.uiState.value.errorMessage)

        vm.reportError("Custom error")
        assertEquals("Custom error", vm.uiState.value.errorMessage)
        vm.cancelUpload()
        vm.disconnect()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isConnected)

        // Reconnect via saved active slot
        vm.connectActiveSlot()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isConnected)

        vm.onClearedForTest()
    }

    @Test
    fun `viewmodel maps every BLE transport error into a human-readable message`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val errors = listOf(
            io.github.jeremiahcallahan.spokecanvas.core.BleError.BluetoothDisabled to "Bluetooth is turned off",
            io.github.jeremiahcallahan.spokecanvas.core.BleError.MissingPermissions to "permissions",
            io.github.jeremiahcallahan.spokecanvas.core.BleError.UnsupportedDevice("No 0xFF00") to "No 0xFF00",
            io.github.jeremiahcallahan.spokecanvas.core.BleError.ConnectionFailed("GATT 133") to "GATT 133",
            io.github.jeremiahcallahan.spokecanvas.core.BleError.Disconnected to "lost",
            io.github.jeremiahcallahan.spokecanvas.core.BleError.WriteFailed("busy") to "busy",
            io.github.jeremiahcallahan.spokecanvas.core.BleError.Timeout to "timed out",
        )
        for ((bleErr, expectedSubstr) in errors) {
            val transport = object : io.github.jeremiahcallahan.spokecanvas.core.BleTransport {
                override val isConnected = kotlinx.coroutines.flow.MutableStateFlow(false)
                override val incomingPackets = kotlinx.coroutines.flow.emptyFlow<ByteArray>()
                override val lastDisconnectReason = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
                override fun scanDevices() = kotlinx.coroutines.flow.emptyFlow<ScannedDevice>()
                override suspend fun connect(address: String) =
                    io.github.jeremiahcallahan.spokecanvas.core.BleResult.Failure(bleErr)
                override suspend fun writePacket(packet: ByteArray) =
                    io.github.jeremiahcallahan.spokecanvas.core.BleResult.Failure(bleErr)
                override suspend fun disconnect() = Unit
            }
            val vm = SpokeCanvasViewModel(
                transport = transport,
                slotStore = InMemoryWheelSlotStore(),
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
            )
            vm.pairAndConnect(ScannedDevice("00:15:83:00:00:01", "balight032", -55))
            advanceUntilIdle()
            val msg = vm.uiState.value.errorMessage.orEmpty()
            assertTrue("Expected '$expectedSubstr' in '$msg'", expectedSubstr in msg)
            vm.onClearedForTest()
        }
    }
}
