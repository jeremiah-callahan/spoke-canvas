package io.github.jeremiahcallahan.spokecanvas.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.github.jeremiahcallahan.spokecanvas.RawRxLogEntry
import io.github.jeremiahcallahan.spokecanvas.SpokeCanvasUiState
import io.github.jeremiahcallahan.spokecanvas.core.BleServiceUuids
import io.github.jeremiahcallahan.spokecanvas.core.PairedLight
import io.github.jeremiahcallahan.spokecanvas.core.ScannedDevice
import io.github.jeremiahcallahan.spokecanvas.core.StorageUsage
import io.github.jeremiahcallahan.spokecanvas.core.WheelAlbum
import io.github.jeremiahcallahan.spokecanvas.core.WheelSlot
import io.github.jeremiahcallahan.spokecanvas.imaging.FramingConfig
import io.github.jeremiahcallahan.spokecanvas.imaging.StarterPresets
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp")
class SpokeCanvasUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun advanceUi(ms: Long = 100L) {
        Snapshot.sendApplyNotifications()
        composeRule.mainClock.advanceTimeBy(ms)
        composeRule.mainClock.advanceTimeByFrame()
    }

    @Test
    fun `SpokeCanvasScreen shows permission card, pinned error banner, scan sheet, and quick-start`() {
        composeRule.mainClock.autoAdvance = false
        var permissionRequested = false
        var scanStarted = false
        var connectedClicked = false
        var bannerDismissed = false
        var clearFlashClicked = false
        var faultDismissed = false
        var selectedSlot: WheelSlot? = null
        var pairedDevice: ScannedDevice? = null

        val scannedLight = ScannedDevice(
            address = "02:11:23:34:56:81",
            name = "Balight032",
            rssi = -52,
            advertisedServiceUuids = setOf(BleServiceUuids.PRIMARY_SERVICE),
        )
        var hasPerms by mutableStateOf(false)
        val state = SpokeCanvasUiState(
            pairedLights = mapOf(
                WheelSlot.FRONT to PairedLight(WheelSlot.FRONT, scannedLight.address, "Balight032"),
            ),
            scannedDevices = listOf(scannedLight),
            lastDisconnectReason = "BLE link timeout (HCI 34)",
            errorMessage = "Upload interrupted (Frame 2/4): HCI 34",
            hallSensorFault = true,
            previewFrames = StarterPresets.renderPolar("rainbow_spiral").frames,
        )

        composeRule.setContent {
            SpokeCanvasTheme {
                SpokeCanvasScreen(
                    state = state,
                    hasBlePermissions = hasPerms,
                    onRequestBlePermissions = { permissionRequested = true },
                    onSelectSlot = { selectedSlot = it },
                    onStartScan = { scanStarted = true },
                    onStopScan = {},
                    onToggleShowUnnamed = {},
                    onPairAndConnect = { pairedDevice = it },
                    onConnectActiveSlot = { connectedClicked = true },
                    onDisconnect = {},
                    onForgetActiveSlot = {},
                    onToggleSleep = {},
                    onBrightnessChange = {},
                    onReverseChange = {},
                    onGammaChange = {},
                    onSlideshowIntervalChange = {},
                    onSlideshowRandomChange = {},
                    onGifSpeedChange = {},
                    onApplyAutoSleep = { _, _ -> },
                    onRenameLight = {},
                    onFramingChange = {},
                    onSelectPreset = {},
                    onUploadSelected = {},
                    onPickLocalMedia = {},
                    onCancelUpload = {},
                    onPlayStored = {},
                    onPlayAllStored = {},
                    onDeleteStored = {},
                    onClearAllStorage = { clearFlashClicked = true },
                    onSaveAlbum = { _, _ -> },
                    onDeleteAlbum = {},
                    onPlayAlbum = {},
                    onMergeAsGif = { _, _ -> },
                    onSetHallMonitorActive = {},
                    onResetHallMonitor = {},
                    onDismissHallFault = { faultDismissed = true },
                    onDismissBanner = { bannerDismissed = true },
                )
            }
        }
        advanceUi()

        // Pinned error banner, Hall fault banner, and permission card visible immediately
        composeRule.onNodeWithText("Upload interrupted (Frame 2/4): HCI 34").assertIsDisplayed()
        composeRule.onNodeWithText("Hall-Effect Sensor Not Detected").assertIsDisplayed()
        composeRule.onNodeWithText("Dismiss").performClick()
        advanceUi()
        assertTrue(faultDismissed)

        composeRule.onNodeWithText("Grant Bluetooth Access").performClick()
        advanceUi()
        assertTrue(permissionRequested)

        composeRule.onNodeWithContentDescription("Dismiss").performClick()
        advanceUi()
        assertTrue(bannerDismissed)

        // Wheel slot selector
        composeRule.onNodeWithText("Rear Wheel").performClick()
        advanceUi()
        assertEquals(WheelSlot.REAR, selectedSlot)

        // Grant permissions -> Connect button enables and Scan sheet opens
        composeRule.runOnUiThread { hasPerms = true }
        advanceUi(200L)
        composeRule.onNodeWithText("Connect").performClick()
        advanceUi()
        assertTrue(connectedClicked)

        composeRule.onNodeWithContentDescription("Scan for wheel lights").performClick()
        repeat(10) { advanceUi(100L) }
        assertTrue(scanStarted)
        composeRule.onNodeWithText("Nearby Bluetooth Devices").assertExists()
        composeRule.onNodeWithText("02:11:23:34:56:81", substring = true).performClick()
        repeat(10) { advanceUi(100L) }
        assertEquals(scannedLight, pairedDevice)

        // Quick-start offline guide sheet
        composeRule.onNodeWithContentDescription("Quick-start & About").performClick()
        repeat(10) { advanceUi(100L) }
        composeRule.onNodeWithText("Swaglight Quad Hardware Guide").assertExists()
        assertEquals(false, clearFlashClicked)
    }

    @Test
    fun `SpokeCanvasScreen connected state renders hardware info, upload progress, brightness chips, and Hall page`() {
        composeRule.mainClock.autoAdvance = false
        var cancelClicked = false
        var selectedBrightness: Int? = null
        var clearFlashClicked = false
        val monitorEvents = mutableListOf<Boolean>()
        val id1 = ResourceId("AA".repeat(32))

        val state = SpokeCanvasUiState(
            isConnected = true,
            connectedAddress = "02:11:23:34:56:81",
            pairedLights = mapOf(
                WheelSlot.FRONT to PairedLight(WheelSlot.FRONT, "02:11:23:34:56:81", "Balight032"),
            ),
            modelLabel = "Swaglight Quad",
            firmwareLabel = "v1.2 · AES",
            ledCount = 47,
            hubOffset = 22,
            maxFrameCount = 6,
            remainingCapacity = 3,
            batteryMv = 7430,
            batteryPercent = 57,
            storedResourceIds = listOf(id1),
            storedLabels = mapOf(id1.hex to "Pulse Rings"),
            storageUsage = StorageUsage.from(1, 3, 13),
            isUploading = true,
            uploadProgress = 0.55f,
            activeUploadLabel = "Pulse Rings",
            activeUploadDetail = "Frame 2/4 · chunk 8/15",
            errorMessage = "Device flash storage is full",
            showFlashFullHint = true,
            previewFrames = StarterPresets.renderPolar("pulse_rings").frames,
        )

        composeRule.setContent {
            SpokeCanvasTheme {
                SpokeCanvasScreen(
                    state = state,
                    hasBlePermissions = true,
                    onRequestBlePermissions = {},
                    onSelectSlot = {},
                    onStartScan = {},
                    onStopScan = {},
                    onToggleShowUnnamed = {},
                    onPairAndConnect = {},
                    onConnectActiveSlot = {},
                    onDisconnect = {},
                    onForgetActiveSlot = {},
                    onToggleSleep = {},
                    onBrightnessChange = { selectedBrightness = it },
                    onReverseChange = {},
                    onGammaChange = {},
                    onSlideshowIntervalChange = {},
                    onSlideshowRandomChange = {},
                    onGifSpeedChange = {},
                    onApplyAutoSleep = { _, _ -> },
                    onRenameLight = {},
                    onFramingChange = {},
                    onSelectPreset = {},
                    onUploadSelected = {},
                    onPickLocalMedia = {},
                    onCancelUpload = { cancelClicked = true },
                    onPlayStored = {},
                    onPlayAllStored = {},
                    onDeleteStored = {},
                    onClearAllStorage = { clearFlashClicked = true },
                    onSaveAlbum = { _, _ -> },
                    onDeleteAlbum = {},
                    onPlayAlbum = {},
                    onMergeAsGif = { _, _ -> },
                    onSetHallMonitorActive = { monitorEvents.add(it) },
                    onResetHallMonitor = {},
                    onDismissHallFault = {},
                    onDismissBanner = {},
                )
            }
        }
        advanceUi()

        // Connected status + clear-flash CTA + upload progress detail + cancel
        composeRule.onNodeWithText("Swaglight Quad · v1.2 · AES").assertIsDisplayed()
        composeRule.onNodeWithText("Clear Light Storage Now").performClick()
        advanceUi()
        assertTrue(clearFlashClicked)

        composeRule.onNodeWithText("Uploading Pulse Rings (55%)").assertIsDisplayed()
        composeRule.onNodeWithText("Frame 2/4 · chunk 8/15").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        advanceUi()
        assertTrue(cancelClicked)

        // Brightness quick-preset chip
        composeRule.onNodeWithText("Night (35%)").performClick()
        advanceUi()
        assertEquals(35, selectedBrightness)

        // Expand Hardware Info diagnostics
        composeRule.onNodeWithText("Hardware Info").performClick()
        advanceUi()
        composeRule.onNodeWithText("LEDs/bar: 47 · Hub offset: 22 · Slices: 25").assertIsDisplayed()

        // Navigate into Magnet & Speed Alignment page -> activates monitor -> back deactivates it
        composeRule.onNodeWithText("Magnet & Speed Alignment").performClick()
        advanceUi()
        assertEquals(listOf(true), monitorEvents)

        composeRule.onNodeWithContentDescription("Back").performClick()
        advanceUi()
        assertEquals(listOf(true, false), monitorEvents)
    }

    @Test
    fun `HallAlignmentPage handles disconnected, sleep warning, live telemetry, raw BLE RX log, and reset`() {
        var monitorState: Boolean? = null
        var wakeClicked = false
        var resetClicked = false

        var pageState by mutableStateOf(
            SpokeCanvasUiState(
                isConnected = false,
                isHallMonitorActive = true,
            ),
        )

        composeRule.setContent {
            SpokeCanvasTheme {
                HallAlignmentPage(
                    state = pageState,
                    onSetMonitorActive = { monitorState = it },
                    onResetCounter = { resetClicked = true },
                    onWakeLight = { wakeClicked = true },
                    onBack = {},
                )
            }
        }

        assertEquals(true, monitorState)
        composeRule.onNodeWithText("Light Disconnected").assertIsDisplayed()
        composeRule.onNodeWithText("No raw BLE packets received yet.").assertIsDisplayed()

        // Connected & sleeping
        pageState = pageState.copy(isConnected = true, isSleeping = true)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Light Is Asleep").assertIsDisplayed()
        composeRule.onNodeWithText("Wake Light Now").performClick()
        assertTrue(wakeClicked)

        // Awake + incoming speed & raw BLE RX packets
        pageState = pageState.copy(
            isSleeping = false,
            hallPulseCount = 3,
            lastSpeedRaw = "18.5",
            lastSpeedNumeric = 18.5f,
            recentRawRxPackets = listOf(
                RawRxLogEntry(
                    index = 1,
                    hex = "68 68 08 00 01 01 10 00 31 38 2E 35",
                    ascii = "hh......18.5",
                    summary = "Frame 0x10 (12 B)",
                ),
            ),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Magnet Signal Detected").assertIsDisplayed()
        composeRule.onNodeWithText("18.5").assertIsDisplayed()
        composeRule.onNodeWithText("#1 · Frame 0x10 (12 B)").assertIsDisplayed()
        composeRule.onNodeWithText("Reset Counter").performClick()
        assertTrue(resetClicked)
    }

    @Test
    fun `Phase 2 cards cover flash storage, playback settings, rename dialog, albums, and GIF merger`() {
        composeRule.mainClock.autoAdvance = false
        val id1 = ResourceId("AB".repeat(32))
        var playedId: ResourceId? = null
        var deletedId: ResourceId? = null
        var playAllClicked = false
        var renamedTo: String? = null
        var slideshowInterval: Int? = null
        var gifSpeed: Float? = null
        var savedAlbumName: String? = null
        var mergedGifTitle: String? = null

        val state = SpokeCanvasUiState(
            isConnected = true,
            storedResourceIds = listOf(id1),
            storedLabels = mapOf(id1.hex to "Spiral"),
            storageUsage = StorageUsage.from(1, 5, 10),
            autoSleepEnabled = true,
            autoSleepSeconds = 180,
            albums = listOf(WheelAlbum.create("a1", "Night Mix", listOf("rainbow_spiral"))),
        )

        composeRule.setContent {
            SpokeCanvasTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    HallSensorFaultBanner(onDismiss = {})
                    FlashStorageCard(
                        state = state,
                        onPlayStored = { playedId = it },
                        onPlayAllStored = { playAllClicked = true },
                        onDeleteStored = { deletedId = it },
                        onClearAll = {},
                    )
                    PlaybackAndDeviceSettingsCard(
                        state = state,
                        onSlideshowIntervalChange = { slideshowInterval = it },
                        onSlideshowRandomChange = {},
                        onGifSpeedChange = { gifSpeed = it },
                        onApplyAutoSleep = { _, _ -> },
                        onRenameLight = { renamedTo = it },
                    )
                    AlbumsAndMergerCard(
                        albums = state.albums,
                        presets = StarterPresets.all(),
                        isConnected = true,
                        isUploading = false,
                        onSaveAlbum = { name, _ -> savedAlbumName = name },
                        onDeleteAlbum = {},
                        onPlayAlbum = {},
                        onMergeAsGif = { title, _ -> mergedGifTitle = title },
                    )
                    QuickStartSheetContent()
                }
            }
        }
        advanceUi()

        // Flash storage card interactions
        composeRule.onNodeWithText("Play All (1)").performClick()
        advanceUi()
        assertTrue(playAllClicked)
        composeRule.onNodeWithContentDescription("Play Spiral").performClick()
        advanceUi()
        assertEquals(id1, playedId)
        composeRule.onNodeWithContentDescription("Delete Spiral").performClick()
        advanceUi()
        assertEquals(id1, deletedId)

        // Slideshow interval, GIF speed, and auto-sleep chips
        composeRule.onNodeWithText("10s").performClick()
        advanceUi()
        assertEquals(10, slideshowInterval)
        composeRule.onNodeWithText("2.0x").performClick()
        advanceUi()
        assertEquals(2.0f, gifSpeed)

        // Rename dialog
        composeRule.onNodeWithText("Rename Connected Light (CMD 0x0D)").performClick()
        advanceUi(200L)
        composeRule.onNodeWithText("Bluetooth Nickname (max 25 chars)").performTextInput("MyQuad")
        advanceUi()
        composeRule.onNodeWithText("Save").performClick()
        advanceUi(200L)
        assertEquals("MyQuad", renamedTo)

        // New playlist dialog (uses Checkbox toggleables inside dialog)
        composeRule.onNodeWithText("New").performClick()
        advanceUi(200L)
        composeRule.onNodeWithText("Name (e.g. Night Commute)").performTextInput("Trail")
        advanceUi()
        composeRule.onAllNodes(isToggleable() and hasAnyAncestor(isDialog()))[0].performClick()
        advanceUi()
        composeRule.onNodeWithText("Save Playlist").performClick()
        advanceUi(200L)
        assertEquals("Trail", savedAlbumName)

        // Merge as Animated GIF from the same dialog (select 2 checkboxes -> Merge GIF)
        composeRule.onNodeWithText("New").performClick()
        advanceUi(200L)
        composeRule.onNodeWithText("Name (e.g. Night Commute)").performTextInput("Combo")
        advanceUi()
        val checkboxes = composeRule.onAllNodes(isToggleable() and hasAnyAncestor(isDialog()))
        checkboxes[0].performClick()
        advanceUi()
        checkboxes[1].performClick()
        advanceUi()
        composeRule.onNodeWithText("Merge GIF").performClick()
        advanceUi(200L)
        assertEquals("Combo", mergedGifTitle)
    }

    @Test
    fun `SpinningWheelPreviewCard renders animated frames, zoom reset, spin pause, and upload action`() {
        composeRule.mainClock.autoAdvance = false
        var uploadClicked = false
        var resetFraming: FramingConfig? = null

        composeRule.setContent {
            SpokeCanvasTheme {
                SpinningWheelPreviewCard(
                    label = "Imported Art",
                    frames = StarterPresets.renderPolar("pulse_rings").frames,
                    isImportedPreview = true,
                    framing = FramingConfig(zoom = 1.5f),
                    isConnected = true,
                    isUploading = false,
                    onFramingChange = { resetFraming = it },
                    onUploadClick = { uploadClicked = true },
                )
            }
        }
        advanceUi(300L)

        composeRule.onNodeWithText("Imported Art (4 frames)").assertIsDisplayed()
        composeRule.onNodeWithText("Reset").performClick()
        advanceUi()
        assertEquals(FramingConfig(), resetFraming)

        composeRule.onNodeWithContentDescription("Pause wheel spin").performClick()
        advanceUi()
        composeRule.onNodeWithContentDescription("Spin wheel").assertIsDisplayed()

        composeRule.onNodeWithText("Send to Wheel Light").performClick()
        advanceUi()
        assertTrue(uploadClicked)
    }
}
