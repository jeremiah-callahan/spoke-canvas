package io.github.jeremiahcallahan.spokecanvas.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Nightlight
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.jeremiahcallahan.spokecanvas.SpokeCanvasUiState
import io.github.jeremiahcallahan.spokecanvas.core.ScannedDevice
import io.github.jeremiahcallahan.spokecanvas.core.WheelSlot
import io.github.jeremiahcallahan.spokecanvas.imaging.FramingConfig
import io.github.jeremiahcallahan.spokecanvas.imaging.PresetDescriptor
import io.github.jeremiahcallahan.spokecanvas.imaging.StarterPresets
import io.github.jeremiahcallahan.spokecanvas.protocol.DeviceInfo
import io.github.jeremiahcallahan.spokecanvas.protocol.PairingRingColor
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceId
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpokeCanvasScreen(
    state: SpokeCanvasUiState,
    hasBlePermissions: Boolean,
    onRequestBlePermissions: () -> Unit,
    onSelectSlot: (WheelSlot) -> Unit,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onToggleShowUnnamed: (Boolean) -> Unit,
    onPairAndConnect: (ScannedDevice) -> Unit,
    onConnectActiveSlot: () -> Unit,
    onDisconnect: () -> Unit,
    onForgetActiveSlot: () -> Unit,
    onToggleSleep: () -> Unit,
    onBrightnessChange: (Int) -> Unit,
    onReverseChange: (Boolean) -> Unit,
    onGammaChange: (Boolean) -> Unit,
    onSlideshowIntervalChange: (Int) -> Unit,
    onSlideshowRandomChange: (Boolean) -> Unit,
    onGifSpeedChange: (Float) -> Unit,
    onApplyAutoSleep: (Boolean, Int) -> Unit,
    onRenameLight: (String) -> Unit,
    onFramingChange: (FramingConfig) -> Unit,
    onSelectPreset: (String) -> Unit,
    onUploadSelected: () -> Unit,
    onPickLocalMedia: () -> Unit,
    onCancelUpload: () -> Unit,
    onPlayStored: (ResourceId) -> Unit,
    onPlayAllStored: () -> Unit,
    onDeleteStored: (ResourceId) -> Unit,
    onClearAllStorage: () -> Unit,
    onSaveAlbum: (String, List<String>) -> Unit,
    onDeleteAlbum: (String) -> Unit,
    onPlayAlbum: (String) -> Unit,
    onMergeAsGif: (String, List<String>) -> Unit,
    onSetHallMonitorActive: (Boolean) -> Unit,
    onResetHallMonitor: () -> Unit,
    onDismissHallFault: () -> Unit,
    onDismissBanner: () -> Unit,
) {
    var showScanSheet by remember { mutableStateOf(false) }
    var showQuickStartSheet by remember { mutableStateOf(false) }
    var showHallAlignmentPage by remember { mutableStateOf(false) }

    val view = LocalView.current
    val keepAwake = state.isUploading || showHallAlignmentPage
    DisposableEffect(view, keepAwake) {
        view.keepScreenOn = keepAwake
        onDispose { view.keepScreenOn = false }
    }

    if (showHallAlignmentPage) {
        HallAlignmentPage(
            state = state,
            onSetMonitorActive = onSetHallMonitorActive,
            onResetCounter = onResetHallMonitor,
            onWakeLight = onToggleSleep,
            onBack = { showHallAlignmentPage = false },
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("SpokeCanvas", fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(
                                text = "Offline",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { showQuickStartSheet = true }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                            contentDescription = "Quick-start & About",
                        )
                    }
                    IconButton(
                        onClick = {
                            if (hasBlePermissions) {
                                showScanSheet = true
                                onStartScan()
                            } else {
                                onRequestBlePermissions()
                            }
                        },
                    ) {
                        Icon(
                            imageVector = if (state.isConnected) Icons.Rounded.BluetoothConnected else Icons.AutoMirrored.Rounded.BluetoothSearching,
                            contentDescription = "Scan for wheel lights",
                            tint = if (state.isConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (state.hallSensorFault) {
                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    HallSensorFaultBanner(onDismiss = onDismissHallFault)
                }
            }

            if (state.errorMessage != null || state.statusMessage != null) {
                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    StatusBanner(
                        error = state.errorMessage,
                        status = state.statusMessage,
                        showClearFlashCta = state.showFlashFullHint && state.isConnected,
                        onClearFlash = onClearAllStorage,
                        onDismiss = onDismissBanner,
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (!hasBlePermissions) {
                    item {
                        PermissionCard(onRequestBlePermissions = onRequestBlePermissions)
                    }
                }

                item {
                    WheelSlotSelector(
                        activeSlot = state.activeSlot,
                        onSelectSlot = onSelectSlot,
                    )
                }

                item {
                    DeviceStatusCard(
                        state = state,
                        hasBlePermissions = hasBlePermissions,
                        onScanClick = {
                            if (hasBlePermissions) {
                                showScanSheet = true
                                onStartScan()
                            } else {
                                onRequestBlePermissions()
                            }
                        },
                        onConnectClick = onConnectActiveSlot,
                        onDisconnectClick = onDisconnect,
                        onForgetClick = onForgetActiveSlot,
                        onToggleSleep = onToggleSleep,
                        onClearAllStorage = onClearAllStorage,
                        onOpenHallAlignment = { showHallAlignmentPage = true },
                    )
                }

                if (state.isUploading) {
                    item {
                        UploadProgressCard(
                            label = state.activeUploadLabel ?: "Media",
                            detail = state.activeUploadDetail,
                            progress = state.uploadProgress,
                            onCancel = onCancelUpload,
                        )
                    }
                }

            item {
                SpinningWheelPreviewCard(
                    label = state.selectedLabel,
                    frames = state.previewFrames,
                    isImportedPreview = state.isImportedPreview,
                    framing = state.framing,
                    isConnected = state.isConnected,
                    isUploading = state.isUploading,
                    onFramingChange = onFramingChange,
                    onUploadClick = onUploadSelected,
                )
            }

            item {
                BrightnessAndMountCard(
                    brightnessPercent = state.brightnessPercent,
                    reverseDisplay = state.reverseDisplay,
                    gammaEnabled = state.gammaEnabled,
                    onBrightnessChange = onBrightnessChange,
                    onReverseChange = onReverseChange,
                    onGammaChange = onGammaChange,
                )
            }

            if (state.isConnected) {
                item {
                    FlashStorageCard(
                        state = state,
                        onPlayStored = onPlayStored,
                        onPlayAllStored = onPlayAllStored,
                        onDeleteStored = onDeleteStored,
                        onClearAll = onClearAllStorage,
                    )
                }
            }

            item {
                PlaybackAndDeviceSettingsCard(
                    state = state,
                    onSlideshowIntervalChange = onSlideshowIntervalChange,
                    onSlideshowRandomChange = onSlideshowRandomChange,
                    onGifSpeedChange = onGifSpeedChange,
                    onApplyAutoSleep = onApplyAutoSleep,
                    onRenameLight = onRenameLight,
                )
            }

            item {
                AlbumsAndMergerCard(
                    albums = state.albums,
                    presets = state.presets,
                    isConnected = state.isConnected,
                    isUploading = state.isUploading,
                    onSaveAlbum = onSaveAlbum,
                    onDeleteAlbum = onDeleteAlbum,
                    onPlayAlbum = onPlayAlbum,
                    onMergeAsGif = onMergeAsGif,
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Wheel Patterns",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    FilledTonalButton(
                        onClick = onPickLocalMedia,
                        enabled = !state.isUploading,
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import Photo / GIF")
                    }
                }
            }

            items(state.presets.chunked(2)) { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    for (preset in pair) {
                        PresetCard(
                            preset = preset,
                            selected = state.selectedPresetId == preset.id,
                            enabled = !state.isUploading,
                            onClick = { onSelectPreset(preset.id) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (pair.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
        }
    }

    if (showScanSheet) {
        ModalBottomSheet(
            onDismissRequest = {
                showScanSheet = false
                onStopScan()
            },
        ) {
            BleScanSheetContent(
                state = state,
                onRescan = onStartScan,
                onToggleShowUnnamed = onToggleShowUnnamed,
                onDeviceClick = { device ->
                    showScanSheet = false
                    onPairAndConnect(device)
                },
            )
        }
    }

    if (showQuickStartSheet) {
        ModalBottomSheet(onDismissRequest = { showQuickStartSheet = false }) {
            QuickStartSheetContent()
        }
    }
}

@Composable
private fun PermissionCard(onRequestBlePermissions: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Bluetooth Permission Needed",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "SpokeCanvas uses only Android Bluetooth permissions (no Location, no Internet) to find and control your wheel lights.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onRequestBlePermissions) {
                Text("Grant Bluetooth Access")
            }
        }
    }
}

@Composable
private fun StatusBanner(
    error: String?,
    status: String?,
    showClearFlashCta: Boolean,
    onClearFlash: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isError = error != null
    val container = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant
    val content = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface

    Card(colors = CardDefaults.cardColors(containerColor = container)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = error ?: status.orEmpty(),
                    color = content,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = content)
                }
            }
            if (showClearFlashCta) {
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = onClearFlash,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Clear Light Storage Now")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WheelSlotSelector(
    activeSlot: WheelSlot,
    onSelectSlot: (WheelSlot) -> Unit,
) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        WheelSlot.entries.forEachIndexed { index, slot ->
            SegmentedButton(
                selected = activeSlot == slot,
                onClick = { onSelectSlot(slot) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = WheelSlot.entries.size),
                label = {
                    Text(if (slot == WheelSlot.FRONT) "Front Wheel" else "Rear Wheel")
                },
            )
        }
    }
}

@Composable
private fun DeviceStatusCard(
    state: SpokeCanvasUiState,
    hasBlePermissions: Boolean,
    onScanClick: () -> Unit,
    onConnectClick: () -> Unit,
    onDisconnectClick: () -> Unit,
    onForgetClick: () -> Unit,
    onToggleSleep: () -> Unit,
    onClearAllStorage: () -> Unit,
    onOpenHallAlignment: () -> Unit,
) {
    val paired = state.pairedLights[state.activeSlot]
    var showDiagnostics by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (state.isConnected) Icons.Rounded.BluetoothConnected else Icons.Rounded.Bluetooth,
                    contentDescription = null,
                    tint = if (state.isConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(28.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = paired?.displayName ?: "No Light Paired",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    val subtitle = when {
                        state.isConnecting -> "Connecting…"
                        state.isConnected -> "${state.modelLabel} · ${state.firmwareLabel}"
                        state.lastDisconnectReason != null -> "Last drop: ${state.lastDisconnectReason}"
                        paired != null -> paired.address
                        else -> "Tap Scan to pair any nearby Swaglight"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.isConnecting) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                }
            }

            if (state.isConnected) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BatteryChargingFull,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                    )
                    val volts = String.format(Locale.US, "%.2fV", state.batteryMv / 1000f)
                    Text(
                        text = "Battery ${state.batteryPercent}% ($volts)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "${state.storedResourceIds.size}/${DeviceInfo.MAX_STORED_SLOTS} saved",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FilledTonalButton(
                        onClick = onToggleSleep,
                        enabled = !state.isUploading,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = if (state.isSleeping) Icons.Rounded.PowerSettingsNew else Icons.Rounded.Nightlight,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (state.isSleeping) "Wake Light" else "Sleep")
                    }

                    OutlinedButton(
                        onClick = onClearAllStorage,
                        enabled = !state.isUploading,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Clear Flash")
                    }
                }

                OutlinedButton(
                    onClick = onOpenHallAlignment,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Sensors, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Magnet & Speed Alignment")
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { showDiagnostics = !showDiagnostics }) {
                        Text("Hardware Info")
                        Icon(
                            imageVector = if (showDiagnostics) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDisconnectClick) { Text("Disconnect") }
                    TextButton(onClick = onForgetClick) { Text("Forget") }
                }

                if (showDiagnostics) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "LEDs/bar: ${state.ledCount} · Hub offset: ${state.hubOffset} · Slices: ${state.regCovNum}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                text = "maxPdu: ${state.maxPdu} · maxFrameCount: ${state.maxFrameCount} · remainingCapacity: ${state.remainingCapacity}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (paired != null) {
                        Button(
                            onClick = onConnectClick,
                            enabled = hasBlePermissions && !state.isConnecting,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Connect")
                        }
                    }
                    FilledTonalButton(
                        onClick = onScanClick,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (paired == null) "Scan Nearby BLE" else "Change Light")
                    }
                    if (paired != null) {
                        TextButton(onClick = onForgetClick) { Text("Forget") }
                    }
                }
            }
        }
    }
}

@Composable
private fun UploadProgressCard(
    label: String,
    detail: String?,
    progress: Float,
    onCancel: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Uploading $label (${(progress * 100).roundToInt()}%)",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (detail != null) {
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrightnessAndMountCard(
    brightnessPercent: Int,
    reverseDisplay: Boolean,
    gammaEnabled: Boolean,
    onBrightnessChange: (Int) -> Unit,
    onReverseChange: (Boolean) -> Unit,
    onGammaChange: (Boolean) -> Unit,
) {
    val sliderState = rememberSliderState(
        value = brightnessPercent.toFloat(),
        trackRange = 0f..100f,
    )
    LaunchedEffect(brightnessPercent) {
        if (sliderState.value.roundToInt() != brightnessPercent) {
            sliderState.value = brightnessPercent.toFloat()
        }
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.BrightnessHigh, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("LED Brightness", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Text("$brightnessPercent%", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            }
            Slider(
                state = sliderState,
                onValueChange = { onBrightnessChange(it.roundToInt()) },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = brightnessPercent == 35,
                    onClick = { onBrightnessChange(35) },
                    label = { Text("Night (35%)") },
                    leadingIcon = { Icon(Icons.Rounded.Nightlight, contentDescription = null, modifier = Modifier.size(16.dp)) },
                )
                FilterChip(
                    selected = brightnessPercent == 100,
                    onClick = { onBrightnessChange(100) },
                    label = { Text("Sun (100%)") },
                    leadingIcon = { Icon(Icons.Rounded.WbSunny, contentDescription = null, modifier = Modifier.size(16.dp)) },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Reverse / Mirror Side", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Flip pattern orientation for opposite wheel mount",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = reverseDisplay, onCheckedChange = onReverseChange)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("LED Gamma Correction (γ 2.2)", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Richer colors & crisp black-floor LED cutoff",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = gammaEnabled, onCheckedChange = onGammaChange)
            }
        }
    }
}

@Composable
private fun PresetCard(
    preset: PresetDescriptor,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val thumbnail = remember(preset.id) { renderPresetThumbnail(preset.id) }
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
    Card(
        modifier = modifier
            .border(width = if (selected) 2.dp else 0.dp, color = borderColor, shape = RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .clip(CircleShape)
                    .background(Color.Black)
                    .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = thumbnail,
                    contentDescription = preset.title,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Text(
                text = preset.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (preset.isAnimated) "Animated · ${preset.subtitle}" else preset.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun BleScanSheetContent(
    state: SpokeCanvasUiState,
    onRescan: () -> Unit,
    onToggleShowUnnamed: (Boolean) -> Unit,
    onDeviceClick: (ScannedDevice) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Nearby Bluetooth Devices",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (state.isScanning) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            TextButton(onClick = onRescan) { Text("Rescan") }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Show unnamed devices",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = state.showUnnamedDevices, onCheckedChange = onToggleShowUnnamed)
        }

        HorizontalDivider()

        if (state.scannedDevices.isEmpty()) {
            Text(
                text = if (state.isScanning) "Scanning nearby BLE devices…" else "No devices found. Turn on your wheel light and tap Rescan.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 24.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier.height(340.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.scannedDevices, key = { it.address }) { device ->
                    ScannedDeviceRow(device = device, onClick = { onDeviceClick(device) })
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ScannedDeviceRow(
    device: ScannedDevice,
    onClick: () -> Unit,
) {
    val ringColors = remember(device.name) { PairingRingColor.fromDeviceName(device.name) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = device.name?.takeIf { it.isNotBlank() } ?: "Unnamed Device",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (device.isLikelySwaglight) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text(
                                text = "Likely Light",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                Text(
                    text = "${device.address} · ${device.rssi} dBm",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (ringColors != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (ring in ringColors) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(ring.toComposeColor())
                                .border(1.dp, Color.White.copy(alpha = 0.6f), CircleShape),
                        )
                    }
                }
            }
        }
    }
}

private fun PairingRingColor.toComposeColor(): Color = when (this) {
    PairingRingColor.RED -> Color(0xFFFF3B30)
    PairingRingColor.GREEN -> Color(0xFF34C759)
    PairingRingColor.BLUE -> Color(0xFF0A84FF)
    PairingRingColor.BLACK -> Color(0xFF1C1C1E)
}

private fun renderPresetThumbnail(presetId: String): ImageBitmap {
    val frame = StarterPresets.render(presetId).frames.first().image
    val bmp = Bitmap.createBitmap(frame.pixels, frame.width, frame.height, Bitmap.Config.ARGB_8888)
    return bmp.asImageBitmap()
}
