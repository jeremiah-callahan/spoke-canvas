package io.github.jeremiahcallahan.spokecanvas.core

import io.github.jeremiahcallahan.spokecanvas.imaging.EncodedFrame
import io.github.jeremiahcallahan.spokecanvas.imaging.PolarEncoder
import io.github.jeremiahcallahan.spokecanvas.imaging.RgbaImage
import io.github.jeremiahcallahan.spokecanvas.imaging.ImagingResult
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceId
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceType
import io.github.jeremiahcallahan.spokecanvas.protocol.UnsolicitedEvent
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SwaglightSessionTest {

    private fun testFrameBytes(): ByteArray {
        val img = RgbaImage.solid(132, 132, 0xFFFF0000.toInt())
        return (PolarEncoder.encode(img, brightnessPercent = 100) as ImagingResult.Success).value
    }

    @Test
    fun `connect performs Init then GetDeviceInfo and skips CMD 0x13`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(mainVersion = 1, minVersion = 2, batteryMv = 7800)
        val session = SwaglightSession(transport = peripheral, dispatcher = dispatcher)

        val result = session.connect("00:15:83:00:00:01")
        assertTrue("Expected success, got $result", result is SessionResult.Success)
        val state = session.state.value as ConnectionState.Connected
        assertEquals(1, state.init.mainVersion)
        assertEquals(2, state.init.minVersion)
        assertTrue(state.init.requiresEncryption)
        assertEquals(7800, state.deviceInfo.batteryMv)
        assertFalse("CMD 0x13 must never be sent", 0x13 in peripheral.receivedOpcodes)

        session.disconnect()
    }

    @Test
    fun `sleep and wake toggle device sleep status`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral()
        val session = SwaglightSession(transport = peripheral, dispatcher = dispatcher)
        session.connect("00:15:83:00:00:01")

        assertTrue(session.setSleeping(true) is SessionResult.Success)
        assertTrue((session.state.value as ConnectionState.Connected).deviceInfo.isSleeping)

        assertTrue(session.setSleeping(false) is SessionResult.Success)
        assertFalse((session.state.value as ConnectionState.Connected).deviceInfo.isSleeping)

        session.disconnect()
    }

    @Test
    fun `upload still image streams 15 chunks, plays, and deduplicates on second upload`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(mainVersion = 1, minVersion = 2)
        val session = SwaglightSession(transport = peripheral, dispatcher = dispatcher)
        session.connect("00:15:83:00:00:01")

        val frame = testFrameBytes()
        val resId = ResourceId.fromSha256(frame)
        val progressUpdates = mutableListOf<Float>()

        val upload1 = session.uploadAndPlay(
            resourceId = resId,
            type = ResourceType.STILL,
            frames = listOf(EncodedFrame(frame, delayMs = 1000)),
            onProgress = { progressUpdates += it },
        )
        assertTrue("First upload failed: $upload1", upload1 is SessionResult.Success)
        assertEquals(15, peripheral.receivedChunkCount)
        assertEquals(1f, progressUpdates.last(), 0.001f)
        assertTrue(resId in (session.state.value as ConnectionState.Connected).deviceInfo.storedResourceIds)

        // Second upload with same ResourceId hits CMD 0x08 -> 0x05 (PHOTO_ID_EXISTS) and sends 0 chunks
        val chunksBefore = peripheral.receivedChunkCount
        val upload2 = session.uploadAndPlay(
            resourceId = resId,
            type = ResourceType.STILL,
            frames = listOf(EncodedFrame(frame, delayMs = 1000)),
        )
        assertTrue(upload2 is SessionResult.Success)
        assertEquals(chunksBefore, peripheral.receivedChunkCount)

        session.disconnect()
    }

    @Test
    fun `upload retries transparently when a CMD 0x03 chunk ACK is dropped`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(dropNextChunkAcks = 1)
        val session = SwaglightSession(
            transport = peripheral,
            dispatcher = dispatcher,
            chunkTimeoutMs = 1_000L,
        )
        session.connect("00:15:83:00:00:01")

        val frame = testFrameBytes()
        val result = session.uploadAndPlay(
            resourceId = ResourceId.fromSha256(frame),
            type = ResourceType.STILL,
            frames = listOf(EncodedFrame(frame, delayMs = 1000)),
        )
        assertTrue("Upload should recover after retry: $result", result is SessionResult.Success)
        assertEquals(16, peripheral.receivedChunkCount) // 15 chunks + 1 retry

        session.disconnect()
    }

    @Test
    fun `upload surfaces FlashFull error and clearAllStorage frees device flash`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(simulateFlashFull = true)
        val session = SwaglightSession(transport = peripheral, dispatcher = dispatcher)
        session.connect("00:15:83:00:00:01")

        val frame = testFrameBytes()
        val failed = session.uploadAndPlay(
            resourceId = ResourceId.fromSha256(frame),
            type = ResourceType.STILL,
            frames = listOf(EncodedFrame(frame, delayMs = 1000)),
        )
        assertEquals(SessionResult.Failure(SessionError.FlashFull), failed)

        val cleared = session.clearAllStorage()
        assertTrue(cleared is SessionResult.Success)
        assertTrue((session.state.value as ConnectionState.Connected).deviceInfo.storedResourceIds.isEmpty())

        // After clearing, upload succeeds!
        val retry = session.uploadAndPlay(
            resourceId = ResourceId.fromSha256(frame),
            type = ResourceType.STILL,
            frames = listOf(EncodedFrame(frame, delayMs = 1000)),
        )
        assertTrue(retry is SessionResult.Success)

        session.disconnect()
    }

    @Test
    fun `mid-transfer disconnect aborts upload cleanly with Disconnected error`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(disconnectAfterChunks = 3)
        val session = SwaglightSession(transport = peripheral, dispatcher = dispatcher)
        session.connect("00:15:83:00:00:01")

        val frame = testFrameBytes()
        val result = session.uploadAndPlay(
            resourceId = ResourceId.fromSha256(frame),
            type = ResourceType.STILL,
            frames = listOf(EncodedFrame(frame, delayMs = 1000)),
        )
        assertEquals(SessionResult.Failure(SessionError.Disconnected), result)
    }

    @Test
    fun `unsolicited anti-theft alarm CMD 0x0F is surfaced on events flow`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral()
        val session = SwaglightSession(transport = peripheral, dispatcher = dispatcher)
        session.connect("00:15:83:00:00:01")

        val nextEvent = async(start = CoroutineStart.UNDISPATCHED) { session.events.first() }
        peripheral.emitUnsolicitedAntiTheftAlarm()
        assertEquals(UnsolicitedEvent.AntiTheftAlarm, nextEvent.await())

        session.disconnect()
    }

    @Test
    fun `multi-frame GIF upload enforces 200ms min playGapMs and applies pacing delays`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(mainVersion = 1, minVersion = 2)
        val pacing = UploadPacingConfig(
            postRequestSendDelayMs = 200L,
            controlCommandDelayMs = 50L,
            interChunkDelayMs = 15L,
            postCloseFrameDelayMs = 150L,
        )
        val session = SwaglightSession(
            transport = peripheral,
            dispatcher = dispatcher,
            pacing = pacing,
        )
        session.connect("00:15:83:00:00:01")

        val frame = testFrameBytes()
        val startTime = testScheduler.currentTime
        val result = session.uploadAndPlay(
            resourceId = ResourceId.fromSha256(frame + byteArrayOf(1)),
            type = ResourceType.GIF,
            frames = listOf(
                EncodedFrame(frame, delayMs = 50),
                EncodedFrame(frame, delayMs = 50),
            ),
            gifSpeedMultiplier = 2.0f,
        )
        assertTrue("Expected GIF upload success, got $result", result is SessionResult.Success)
        assertEquals("Original APK clamps GIF gap to >= 200ms", 200, peripheral.lastGifGapMs)
        val elapsed = testScheduler.currentTime - startTime
        // 200ms post-request + 2 frames * (15 chunks * 15ms + 150ms post-close) + control delays
        assertTrue("Expected pacing delays to elapse >= 900ms, got ${elapsed}ms", elapsed >= 900L)

        session.disconnect()
    }

    @Test
    fun `mid-transfer disconnect preserves transport disconnect reason and transfer stage detail`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(
            disconnectAfterChunks = 4,
            disconnectReason = "Connection timeout — wheel light stopped responding (HCI 8)",
        )
        val session = SwaglightSession(
            transport = peripheral,
            dispatcher = dispatcher,
            pacing = UploadPacingConfig.NONE,
        )
        session.connect("00:15:83:00:00:01")

        val frame = testFrameBytes()
        val result = session.uploadAndPlay(
            resourceId = ResourceId.fromSha256(frame),
            type = ResourceType.GIF,
            frames = listOf(EncodedFrame(frame, delayMs = 200), EncodedFrame(frame, delayMs = 200)),
        )
        assertEquals(SessionResult.Failure(SessionError.Disconnected), result)
        assertEquals(
            "Connection timeout — wheel light stopped responding (HCI 8)",
            session.lastDisconnectReason.value,
        )
        val stage = session.activeTransferDetail.value
        assertTrue("Expected stage detail mentioning Frame 1/2, got $stage", stage != null && "Frame 1/2" in stage)
    }

    @Test
    fun `chunk retry exhaustion returns Timeout with exact failing chunk detail`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        // Drop 10 ACKs so all 3 retries (4 total attempts) time out cleanly
        val peripheral = FakeSwaglightPeripheral(dropNextChunkAcks = 10)
        val session = SwaglightSession(
            transport = peripheral,
            dispatcher = dispatcher,
            chunkTimeoutMs = 500L,
            maxChunkRetries = 2,
            pacing = UploadPacingConfig.NONE,
        )
        session.connect("00:15:83:00:00:01")

        val frame = testFrameBytes()
        val result = session.uploadAndPlay(
            resourceId = ResourceId.fromSha256(frame),
            type = ResourceType.STILL,
            frames = listOf(EncodedFrame(frame, delayMs = 200)),
        )
        assertEquals(SessionResult.Failure(SessionError.Timeout), result)
        assertEquals(3, peripheral.receivedChunkCount) // 1 initial attempt + 2 retries
        assertEquals("Frame 1/1 · chunk 1/15", session.activeTransferDetail.value)
        session.disconnect()
    }

    @Test
    fun `unsolicited CMD 0x10 speed telemetry mid-upload does not disrupt chunk ACKs`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(
            mainVersion = 1,
            minVersion = 2,
            emitUnsolicitedSpeedOnChunk = 5,
        )
        val session = SwaglightSession(
            transport = peripheral,
            dispatcher = dispatcher,
            pacing = UploadPacingConfig.NONE,
        )
        session.connect("00:15:83:00:00:01")

        val speedDeferred = async(start = CoroutineStart.UNDISPATCHED) { session.events.first() }
        val frame = testFrameBytes()
        val result = session.uploadAndPlay(
            resourceId = ResourceId.fromSha256(frame),
            type = ResourceType.STILL,
            frames = listOf(EncodedFrame(frame, delayMs = 200)),
        )
        assertTrue("Upload should succeed despite mid-transfer speed packet: $result", result is SessionResult.Success)
        assertEquals(UnsolicitedEvent.SpeedTelemetry("15.4"), speedDeferred.await())
        session.disconnect()
    }

    @Test
    fun `heavily fragmented 1-byte RX BLE notifications reassemble cleanly across handshake and upload`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(
            mainVersion = 1,
            minVersion = 2,
            rxPacketSize = 1, // splits right through 0x68 0x68 header and every frame byte
        )
        val session = SwaglightSession(
            transport = peripheral,
            dispatcher = dispatcher,
            pacing = UploadPacingConfig.NONE,
        )

        val conn = session.connect("00:15:83:00:00:01")
        assertTrue("Connect failed under 1-byte RX fragmentation: $conn", conn is SessionResult.Success)

        val frame = testFrameBytes()
        val upload = session.uploadAndPlay(
            resourceId = ResourceId.fromSha256(frame),
            type = ResourceType.STILL,
            frames = listOf(EncodedFrame(frame, delayMs = 200)),
        )
        assertTrue("Upload failed under 1-byte RX fragmentation: $upload", upload is SessionResult.Success)
        session.disconnect()
    }

    @Test
    fun `reconnecting after mid-upload disconnect clears stale disconnect reason and succeeds`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(
            mainVersion = 1,
            minVersion = 2,
            disconnectAfterChunks = 2,
            disconnectReason = "BLE link timeout (HCI 34)",
        )
        val session = SwaglightSession(
            transport = peripheral,
            dispatcher = dispatcher,
            pacing = UploadPacingConfig.NONE,
        )
        session.connect("00:15:83:00:00:01")

        val frame = testFrameBytes()
        val failed = session.uploadAndPlay(
            resourceId = ResourceId.fromSha256(frame),
            type = ResourceType.STILL,
            frames = listOf(EncodedFrame(frame, delayMs = 200)),
        )
        assertEquals(SessionResult.Failure(SessionError.Disconnected), failed)
        assertEquals("BLE link timeout (HCI 34)", session.lastDisconnectReason.value)

        // Reconnect clears stale disconnect reason and restores Connected state cleanly
        val reconnected = session.connect("00:15:83:00:00:01")
        assertTrue("Reconnect should succeed cleanly: $reconnected", reconnected is SessionResult.Success)
        assertNull(session.lastDisconnectReason.value)
        assertTrue(session.refreshDeviceInfo() is SessionResult.Success)
        session.disconnect()
    }

    @Test
    fun `cancelling upload mid-transfer unlocks commandMutex cleanly for subsequent commands`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(mainVersion = 1, minVersion = 2)
        val session = SwaglightSession(
            transport = peripheral,
            dispatcher = dispatcher,
            pacing = UploadPacingConfig.DEFAULT,
        )
        session.connect("00:15:83:00:00:01")

        val frame = testFrameBytes()
        val uploadJob = launch {
            session.uploadAndPlay(
                resourceId = ResourceId.fromSha256(frame),
                type = ResourceType.GIF,
                frames = listOf(EncodedFrame(frame, delayMs = 200), EncodedFrame(frame, delayMs = 200)),
            )
        }
        // Cancel mid-upload during pacing delay
        testScheduler.advanceTimeBy(300L)
        uploadJob.cancel()
        advanceUntilIdle()

        // Subsequent command must NOT deadlock or fail
        val info = session.refreshDeviceInfo()
        assertTrue("Session should remain healthy after cancelled upload: $info", info is SessionResult.Success)
        session.disconnect()
    }

    @Test
    fun `concurrent session commands serialize cleanly without interleaving frames`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(mainVersion = 1, minVersion = 2)
        val session = SwaglightSession(transport = peripheral, dispatcher = dispatcher)
        session.connect("00:15:83:00:00:01")

        val results = listOf(
            async { session.setSleeping(true) },
            async { session.setSleeping(false) },
            async { session.refreshDeviceInfo() },
        ).awaitAll()

        assertTrue("All serialized commands should succeed: $results", results.all { it is SessionResult.Success })
        assertFalse((session.state.value as ConnectionState.Connected).deviceInfo.isSleeping)
        session.disconnect()
    }

    @Test
    fun `session commands fail with NotConnected when disconnected and connect handles transport errors`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val failingTransport = object : BleTransport {
            override val isConnected = kotlinx.coroutines.flow.MutableStateFlow(false)
            override val incomingPackets = kotlinx.coroutines.flow.emptyFlow<ByteArray>()
            override val lastDisconnectReason = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
            override fun scanDevices() = kotlinx.coroutines.flow.emptyFlow<ScannedDevice>()
            override suspend fun connect(address: String) = BleResult.Failure(BleError.BluetoothDisabled)
            override suspend fun writePacket(packet: ByteArray) = BleResult.Failure(BleError.Disconnected)
            override suspend fun disconnect() = Unit
        }
        val session = SwaglightSession(transport = failingTransport, dispatcher = dispatcher)
        val dummyId = ResourceId("AA".repeat(32))
        val dummyFrame = EncodedFrame(testFrameBytes(), delayMs = 200)

        assertEquals(SessionResult.Failure(SessionError.NotConnected), session.refreshDeviceInfo())
        assertEquals(SessionResult.Failure(SessionError.NotConnected), session.setSleeping(true))
        assertEquals(SessionResult.Failure(SessionError.NotConnected), session.renameDevice("Quad"))
        assertEquals(SessionResult.Failure(SessionError.NotConnected), session.configAutoSleep(true, 60))
        assertEquals(SessionResult.Failure(SessionError.NotConnected), session.playStoredResources(listOf(dummyId)))
        assertEquals(SessionResult.Failure(SessionError.NotConnected), session.uploadAndPlay(dummyId, ResourceType.STILL, listOf(dummyFrame)))
        assertEquals(SessionResult.Failure(SessionError.NotConnected), session.deleteResource(dummyId))
        assertEquals(SessionResult.Failure(SessionError.NotConnected), session.clearAllStorage())

        assertEquals(
            SessionResult.Failure(SessionError.Transport(BleError.BluetoothDisabled)),
            session.connect("00:15:83:00:00:01"),
        )
        assertEquals(ConnectionState.Disconnected, session.state.value)
    }

    @Test
    fun `BleTransport models StorageUsage, WheelAlbum, ScannedDevice, and in-memory stores edge cases`() {
        assertTrue(ScannedDevice("AA:BB:CC:DD:EE:FF", "Balight032", -50).isLikelySwaglight)
        assertTrue(ScannedDevice("AA:BB:CC:DD:EE:FF", null, -50, setOf(BleServiceUuids.FALLBACK_SERVICE)).isLikelySwaglight)
        assertTrue(ScannedDevice("00:15:83:11:22:33", null, -50).isLikelySwaglight)
        assertFalse(ScannedDevice("AA:BB:CC:DD:EE:FF", "Headphones", -50).isLikelySwaglight)

        val usageFromSlots = StorageUsage.from(usedSlots = 9, remainingCapacity = 9, maxObservedCapacity = 0)
        assertEquals(50, usageFromSlots.percentFull)
        val usageFromCap = StorageUsage.from(usedSlots = 2, remainingCapacity = 3, maxObservedCapacity = 15)
        assertEquals(80, usageFromCap.percentFull)

        val album = WheelAlbum.create("a1", "   ", List(12) { "p$it" })
        assertEquals("Untitled Album", album.name)
        assertEquals(WheelAlbum.MAX_ITEMS, album.presetIds.size)

        val slotStore = InMemoryWheelSlotStore()
        slotStore.save(PairedLight(WheelSlot.FRONT, "00:15:83:00:00:01", "Front"))
        assertEquals(1, slotStore.loadAll().size)
        slotStore.remove(WheelSlot.FRONT)
        assertTrue(slotStore.loadAll().isEmpty())

        val albumStore = InMemoryAlbumStore()
        albumStore.save(album)
        assertEquals(1, albumStore.loadAll().size)
        albumStore.delete("a1")
        assertTrue(albumStore.loadAll().isEmpty())

        val labelStore = InMemoryResourceLabelStore()
        val id = ResourceId("11".repeat(32))
        labelStore.saveLabel(id, "Spiral")
        assertEquals("Spiral", labelStore.loadAll()[id.hex])
    }
}
