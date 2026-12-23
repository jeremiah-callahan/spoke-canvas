package io.github.jeremiahcallahan.spokecanvas.core

import io.github.jeremiahcallahan.spokecanvas.imaging.EncodedFrame
import io.github.jeremiahcallahan.spokecanvas.imaging.ImagingResult
import io.github.jeremiahcallahan.spokecanvas.imaging.PolarEncoder
import io.github.jeremiahcallahan.spokecanvas.imaging.RgbaImage
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceId
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceType
import io.github.jeremiahcallahan.spokecanvas.protocol.UnsolicitedEvent
import kotlin.random.Random
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Phase2SessionTest {

    private fun solidEncoded(argb: Int): Pair<ResourceId, EncodedFrame> {
        val bytes = (PolarEncoder.encode(RgbaImage.solid(132, 132, argb), brightnessPercent = 100) as ImagingResult.Success).value
        return ResourceId.fromSha256(bytes) to EncodedFrame(bytes, delayMs = 200)
    }

    @Test
    fun `renameDevice sends CMD 0x0D with encryption on v1_2 and updates peripheral name`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(mainVersion = 1, minVersion = 2)
        val session = SwaglightSession(transport = peripheral, dispatcher = dispatcher)
        session.connect("00:15:83:00:00:01")

        val res = session.renameDevice("FrontQuad")
        assertTrue("Expected Success, got $res", res is SessionResult.Success)
        assertEquals("FrontQuad", peripheral.deviceName)
        session.disconnect()
    }

    @Test
    fun `configAutoSleep sends CMD 0x11 and clamps minimum timeout to 30 seconds`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(mainVersion = 1, minVersion = 2)
        val session = SwaglightSession(transport = peripheral, dispatcher = dispatcher)
        session.connect("00:15:83:00:00:01")

        assertTrue(session.configAutoSleep(enable = true, sleepSeconds = 10) is SessionResult.Success)
        assertEquals(true, peripheral.autoSleepEnabled)
        assertEquals(30, peripheral.autoSleepSeconds)

        assertTrue(session.configAutoSleep(enable = false, sleepSeconds = 180) is SessionResult.Success)
        assertEquals(false, peripheral.autoSleepEnabled)
        assertEquals(180, peripheral.autoSleepSeconds)
        session.disconnect()
    }

    @Test
    fun `playStoredResources replays cached IDs without uploading and supports deterministic random order`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(mainVersion = 1, minVersion = 2)
        val session = SwaglightSession(
            transport = peripheral,
            dispatcher = dispatcher,
            random = Random(42),
        )
        session.connect("00:15:83:00:00:01")

        val (id1, frame1) = solidEncoded(0xFFFF0000.toInt())
        val (id2, frame2) = solidEncoded(0xFF00FF00.toInt())
        val (id3, frame3) = solidEncoded(0xFF0000FF.toInt())

        val playlist = listOf(
            PlaylistUploadItem(id1, ResourceType.STILL, listOf(frame1)),
            PlaylistUploadItem(id2, ResourceType.STILL, listOf(frame2)),
            PlaylistUploadItem(id3, ResourceType.STILL, listOf(frame3)),
        )
        val uploadRes = session.uploadPlaylistAndPlay(
            items = playlist,
            intervalMs = 5000,
            randomize = false,
        )
        assertTrue("Playlist upload failed: $uploadRes", uploadRes is SessionResult.Success)
        assertEquals(listOf(id1, id2, id3), peripheral.lastPlayedIds)
        assertEquals(5000, peripheral.lastPlayIntervalMs)

        // Replay stored items with zero new chunks in deterministic random order
        val chunksBefore = peripheral.receivedChunkCount
        val replayRes = session.playStoredResources(
            resourceIds = listOf(id1, id2, id3),
            intervalMs = 2500,
            randomize = true,
        )
        assertTrue(replayRes is SessionResult.Success)
        assertEquals(chunksBefore, peripheral.receivedChunkCount)
        assertEquals(2500, peripheral.lastPlayIntervalMs)
        assertEquals(setOf(id1, id2, id3), peripheral.lastPlayedIds.toSet())
        // Deterministic seed 42 produces a predictable permutation of 3 items
        assertEquals(listOf(id1, id2, id3).shuffled(Random(42)), peripheral.lastPlayedIds)
        session.disconnect()
    }

    @Test
    fun `uploadAndPlay applies GIF playback speed multiplier to playGapMs`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral(mainVersion = 1, minVersion = 2)
        val session = SwaglightSession(transport = peripheral, dispatcher = dispatcher)
        session.connect("00:15:83:00:00:01")

        val (id1, frame1) = solidEncoded(0xFFFF0000.toInt())
        val (_, frame2) = solidEncoded(0xFF00FF00.toInt())
        // Base delay 600ms at 2.0x speed -> 300ms
        val slowFrames = listOf(
            EncodedFrame(frame1.bytes, delayMs = 600),
            EncodedFrame(frame2.bytes, delayMs = 600),
        )
        val res = session.uploadAndPlay(
            resourceId = id1,
            type = ResourceType.GIF,
            frames = slowFrames,
            gifSpeedMultiplier = 2.0f,
        )
        assertTrue(res is SessionResult.Success)
        assertEquals(300, peripheral.lastGifGapMs)

        // Base delay 200ms at 2.0x speed -> clamped to 200ms firmware floor
        val (id2, _) = solidEncoded(0xFF0000FF.toInt())
        val resFast = session.uploadAndPlay(
            resourceId = id2,
            type = ResourceType.GIF,
            frames = listOf(frame1, frame2),
            gifSpeedMultiplier = 2.0f,
        )
        assertTrue(resFast is SessionResult.Success)
        assertEquals(200, peripheral.lastGifGapMs)
        session.disconnect()
    }

    @Test
    fun `unsolicited Hall sensor fault CMD 0x12 is emitted on events flow`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val peripheral = FakeSwaglightPeripheral()
        val session = SwaglightSession(transport = peripheral, dispatcher = dispatcher)
        session.connect("00:15:83:00:00:01")

        val event = async(start = CoroutineStart.UNDISPATCHED) { session.events.first() }
        peripheral.emitUnsolicitedHallSensorFault()
        assertEquals(UnsolicitedEvent.HallSensorFault, event.await())
        session.disconnect()
    }

    @Test
    fun `StorageUsage calculates used slots, remaining capacity, and percentage full accurately`() {
        val empty = StorageUsage.from(usedSlots = 0, remainingCapacity = 18, maxObservedCapacity = 18)
        assertEquals(0, empty.percentFull)
        assertEquals(18, empty.maxSlots)

        val half = StorageUsage.from(usedSlots = 9, remainingCapacity = 9, maxObservedCapacity = 18)
        assertEquals(50, half.percentFull)

        // When multi-frame GIF consumes more capacity than slot count, percent reflects higher usage!
        val heavyGif = StorageUsage.from(usedSlots = 2, remainingCapacity = 4, maxObservedCapacity = 20)
        assertEquals(80, heavyGif.percentFull)
        assertNotEquals(11, heavyGif.percentFull)
    }

    @Test
    fun `WheelAlbum enforces max 8 items and InMemoryAlbumStore persists CRUD cleanly`() {
        val store = InMemoryAlbumStore()
        val album = WheelAlbum.create(
            id = "night_ride",
            name = "Night Commute",
            presetIds = List(12) { "preset_$it" },
        )
        assertEquals(WheelAlbum.MAX_ITEMS, album.presetIds.size)

        store.save(album)
        assertEquals(listOf(album), store.loadAll())
        store.delete("night_ride")
        assertTrue(store.loadAll().isEmpty())
    }
}
