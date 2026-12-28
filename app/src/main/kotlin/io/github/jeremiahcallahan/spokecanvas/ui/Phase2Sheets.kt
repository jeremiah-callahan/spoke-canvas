package io.github.jeremiahcallahan.spokecanvas.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesomeMotion
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.github.jeremiahcallahan.spokecanvas.SpokeCanvasUiState
import io.github.jeremiahcallahan.spokecanvas.core.WheelAlbum
import io.github.jeremiahcallahan.spokecanvas.imaging.PresetDescriptor
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceId
import io.github.jeremiahcallahan.spokecanvas.protocol.SwaglightCommands
import java.util.Locale

@Composable
fun HallSensorFaultBanner(onDismiss: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Hall-Effect Sensor Not Detected",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    text = "Check that your fork magnet passes cleanly near the wheel sensor as the wheel spins.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            TextButton(onClick = onDismiss) { Text("Dismiss") }
        }
    }
}

/**
 * On-Device Flash Storage Capacity (% full gauge, #18b) & Cached Item Browser/Replay/Delete (#18).
 */
@Composable
fun FlashStorageCard(
    state: SpokeCanvasUiState,
    onPlayStored: (ResourceId) -> Unit,
    onPlayAllStored: () -> Unit,
    onDeleteStored: (ResourceId) -> Unit,
    onClearAll: () -> Unit,
) {
    val usage = state.storageUsage
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Storage, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Light Flash Storage",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${usage.percentFull}% full",
                    style = MaterialTheme.typography.titleSmall,
                    color = if (usage.percentFull >= 85) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }

            LinearProgressIndicator(
                progress = { (usage.percentFull / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )

            Text(
                text = "${usage.usedSlots} / ${usage.maxSlots} slots used · remaining capacity: ${usage.remainingCapacity} · max ${state.maxFrameCount} frames/GIF",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (state.storedResourceIds.isEmpty()) {
                Text(
                    text = "No patterns cached on this light yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = onPlayAllStored,
                        enabled = !state.isUploading,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.PlaylistPlay, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Play All (${state.storedResourceIds.size})")
                    }
                    OutlinedButton(
                        onClick = onClearAll,
                        enabled = !state.isUploading,
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Clear")
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

                state.storedResourceIds.forEachIndexed { idx, resId ->
                    val label = state.storedLabels[resId.hex] ?: "Slot #${idx + 1} (${resId.hex.take(8)})"
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = { onPlayStored(resId) },
                            enabled = !state.isUploading,
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Play $label", tint = MaterialTheme.colorScheme.primary)
                        }
                        IconButton(
                            onClick = { onDeleteStored(resId) },
                            enabled = !state.isUploading,
                        ) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete $label", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Slideshow Interval & Random Order (#12), GIF Speed (#13), Auto-Sleep (#10), and Rename (#5).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaybackAndDeviceSettingsCard(
    state: SpokeCanvasUiState,
    onSlideshowIntervalChange: (Int) -> Unit,
    onSlideshowRandomChange: (Boolean) -> Unit,
    onGifSpeedChange: (Float) -> Unit,
    onApplyAutoSleep: (Boolean, Int) -> Unit,
    onRenameLight: (String) -> Unit,
) {
    var showRenameDialog by remember { mutableStateOf(false) }
    var pendingAutoSleepEnabled by remember(state.autoSleepEnabled) { mutableStateOf(state.autoSleepEnabled) }
    var pendingAutoSleepSec by remember(state.autoSleepSeconds) { mutableStateOf(state.autoSleepSeconds) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Timer, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Playback & Light Settings",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Text("Slideshow Interval", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (sec in listOf(2, 3, 5, 10, 20)) {
                    FilterChip(
                        selected = state.slideshowIntervalSeconds == sec,
                        onClick = { onSlideshowIntervalChange(sec) },
                        label = { Text("${sec}s") },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Random Slideshow Order", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Shuffle playlists & multi-item playback",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = state.slideshowRandomOrder, onCheckedChange = onSlideshowRandomChange)
            }

            Text("GIF Playback Speed", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (speed in listOf(0.5f, 1.0f, 1.5f, 2.0f)) {
                    FilterChip(
                        selected = state.gifSpeedMultiplier == speed,
                        onClick = { onGifSpeedChange(speed) },
                        label = { Text("${speed}x") },
                    )
                }
            }

            if (state.isConnected) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-Sleep Timer", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Put light to sleep automatically when idle (CMD 0x11)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = pendingAutoSleepEnabled,
                        onCheckedChange = {
                            pendingAutoSleepEnabled = it
                            onApplyAutoSleep(it, pendingAutoSleepSec)
                        },
                    )
                }

                if (pendingAutoSleepEnabled) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((label, sec) in listOf("30s" to 30, "1m" to 60, "3m" to 180, "5m" to 300, "10m" to 600)) {
                            FilterChip(
                                selected = pendingAutoSleepSec == sec,
                                onClick = {
                                    pendingAutoSleepSec = sec
                                    onApplyAutoSleep(true, sec)
                                },
                                label = { Text(label) },
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = { showRenameDialog = true },
                    enabled = !state.isUploading,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Rename Connected Light (CMD 0x0D)")
                }
            }
        }
    }

    if (showRenameDialog) {
        val currentName = state.pairedLights[state.activeSlot]?.displayName.orEmpty()
        var text by remember { mutableStateOf(currentName) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier.padding(horizontal = 24.dp),
            title = { Text("Rename Wheel Light") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { if (it.length <= SwaglightCommands.MAX_DEVICE_NAME_BYTES) text = it },
                    label = { Text("Bluetooth Nickname (max 25 chars)") },
                    singleLine = true,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRenameDialog = false
                        onRenameLight(text)
                    },
                    enabled = text.isNotBlank(),
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("Cancel") }
            },
        )
    }
}

/**
 * Local Albums / Playlists (#21) & Multi-Pattern Animated GIF Merger (#22).
 */
@Composable
fun AlbumsAndMergerCard(
    albums: List<WheelAlbum>,
    presets: List<PresetDescriptor>,
    isConnected: Boolean,
    isUploading: Boolean,
    onSaveAlbum: (String, List<String>) -> Unit,
    onDeleteAlbum: (String) -> Unit,
    onPlayAlbum: (String) -> Unit,
    onMergeAsGif: (String, List<String>) -> Unit,
) {
    var showCreateDialog by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.AutoAwesomeMotion, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Playlists & GIF Merger",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(onClick = { showCreateDialog = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("New")
                }
            }

            if (albums.isEmpty()) {
                Text(
                    text = "Create a playlist (up to 8 patterns) to upload & cycle together, or merge multiple patterns into one animated GIF.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                for (album in albums) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(album.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${album.presetIds.size} patterns",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = { onPlayAlbum(album.id) },
                                enabled = isConnected && !isUploading,
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = "Upload & play ${album.name}", tint = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(onClick = { onDeleteAlbum(album.id) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete ${album.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var name by remember { mutableStateOf("") }
        val selected = remember { mutableStateListOf<String>() }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier.padding(horizontal = 24.dp),
            title = { Text("Create Playlist or Merged GIF") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { if (it.length <= 24) name = it },
                        label = { Text("Name (e.g. Night Commute)") },
                        singleLine = true,
                    )
                    Text(
                        text = "Pick patterns (${selected.size}/${WheelAlbum.MAX_ITEMS}):",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    for (preset in presets) {
                        val isChecked = preset.id in selected
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = isChecked,
                                onCheckedChange = { checked ->
                                    if (checked && selected.size < WheelAlbum.MAX_ITEMS) {
                                        selected.add(preset.id)
                                    } else {
                                        selected.remove(preset.id)
                                    }
                                },
                            )
                            Text(preset.title, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            showCreateDialog = false
                            onMergeAsGif(name.ifBlank { "Merged GIF" }, selected.toList())
                        },
                        enabled = selected.size >= 2,
                    ) {
                        Text("Merge GIF")
                    }
                    Button(
                        onClick = {
                            showCreateDialog = false
                            onSaveAlbum(name.ifBlank { "My Playlist" }, selected.toList())
                        },
                        enabled = selected.isNotEmpty(),
                    ) {
                        Text("Save Playlist")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            },
        )
    }
}

/**
 * Offline Quick-Start & About Sheet (Feature #29 — replaces dead remote HelpActivity WebViews).
 */
@Composable
fun QuickStartSheetContent() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("SpokeCanvas — Quick Start & About", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            text = "Open-source (GPL-3.0) · 100% Offline (zero Internet permission, zero Location permission).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
        HorizontalDivider()
        Text("Swaglight Quad Hardware Guide", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text("• Pairing Mode: Hold the light's power button ~5 seconds until it displays 3 colored segments. Those 3 colors match the last 3 digits of its Bluetooth name (Black=0, Red=1, Green=2, Blue=3).", style = MaterialTheme.typography.bodySmall)
        Text("• Awake Required: If the light is asleep, tap Wake Light (or press its power button) before uploading.", style = MaterialTheme.typography.bodySmall)
        Text("• Riding POV Speed: Full wheel graphics appear once the wheel spins above ~6–8 mph (10–12 km/h) with the fork magnet passing the Hall-effect sensor.", style = MaterialTheme.typography.bodySmall)
        Text("• Mirrored Side: If text or graphics look flipped, toggle Reverse / Mirror Side and re-upload.", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(16.dp))
    }
}

/**
 * Dedicated battery-conscious Magnet & Speed Alignment page.
 * Activates live `CMD 0x10` telemetry listening strictly while open and stops it on exit.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HallAlignmentPage(
    state: SpokeCanvasUiState,
    onSetMonitorActive: (Boolean) -> Unit,
    onResetCounter: () -> Unit,
    onWakeLight: () -> Unit,
    onBack: () -> Unit,
) {
    DisposableEffect(Unit) {
        onSetMonitorActive(true)
        onDispose {
            onSetMonitorActive(false)
        }
    }
    BackHandler(onBack = onBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Magnet & Speed Alignment", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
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
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val statusColor = when {
                !state.isConnected -> MaterialTheme.colorScheme.surfaceVariant
                state.hallSensorFault || state.isSleeping -> MaterialTheme.colorScheme.errorContainer
                state.hallPulseCount > 0 -> MaterialTheme.colorScheme.primaryContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            }
            val statusContentColor = when {
                !state.isConnected -> MaterialTheme.colorScheme.onSurfaceVariant
                state.hallSensorFault || state.isSleeping -> MaterialTheme.colorScheme.onErrorContainer
                state.hallPulseCount > 0 -> MaterialTheme.colorScheme.onPrimaryContainer
                else -> MaterialTheme.colorScheme.onSurface
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = statusColor),
                shape = RoundedCornerShape(18.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(
                            imageVector = when {
                                state.hallSensorFault || state.isSleeping -> Icons.Rounded.Warning
                                state.hallPulseCount > 0 -> Icons.Rounded.CheckCircle
                                else -> Icons.Rounded.Sensors
                            },
                            contentDescription = null,
                            tint = statusContentColor,
                            modifier = Modifier.size(28.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            val title = when {
                                !state.isConnected -> "Light Disconnected"
                                state.isSleeping -> "Light Is Asleep"
                                state.hallSensorFault -> "Hall Sensor Fault (CMD 0x12)"
                                state.hallPulseCount > 0 -> "Magnet Signal Detected"
                                else -> "Listening for Magnet Pass…"
                            }
                            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = statusContentColor)
                            Text(
                                text = if (state.isSleeping && state.isConnected) {
                                    "Wake the wheel light before testing your magnet."
                                } else {
                                    "Live telemetry runs only on this page to save battery."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = statusContentColor.copy(alpha = 0.85f),
                            )
                        }
                    }

                    if (state.isConnected && state.isSleeping) {
                        Button(
                            onClick = onWakeLight,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Wake Light Now")
                        }
                    }

                    HorizontalDivider(color = statusContentColor.copy(alpha = 0.25f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text("Speed Packets", style = MaterialTheme.typography.labelSmall, color = statusContentColor.copy(alpha = 0.8f))
                            Text(
                                text = "${state.hallPulseCount}",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = statusContentColor,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Latest CMD 0x10 Reading", style = MaterialTheme.typography.labelSmall, color = statusContentColor.copy(alpha = 0.8f))
                            Text(
                                text = state.lastSpeedRaw ?: "—",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = statusContentColor,
                            )
                        }
                    }

                    val numeric = state.lastSpeedNumeric
                    if (numeric != null) {
                        val mph = numeric * 0.621371f
                        Text(
                            text = String.format(Locale.US, "Parsed value: %.1f (if km/h → %.1f mph)", numeric, mph),
                            style = MaterialTheme.typography.bodySmall,
                            color = statusContentColor,
                        )
                    }

                    OutlinedButton(
                        onClick = onResetCounter,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Reset Counter")
                    }
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Live Raw BLE RX Log", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            text = "${state.recentRawRxPackets.size} packet(s)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        text = "Shows every raw BLE packet sent by the light while this page is open. Note: Quad v1.2 firmware may drive LED scanlines directly without sending CMD 0x10 over Bluetooth at slow hand-sweep speeds.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (state.recentRawRxPackets.isEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text(
                                text = "No raw BLE packets received yet.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                            )
                        }
                    } else {
                        for (entry in state.recentRawRxPackets.take(12)) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = "#${entry.index} · ${entry.summary}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = entry.hex,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                    Text(
                                        text = "ASCII: ${entry.ascii}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Finding & Aligning the Fork Magnet", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text("1. Remember the layout: the Hall-effect sensor spins inside the wheel light (near the hub/inner base of one LED arm), while the stationary magnet mounts on your fork blade or rear stay.", style = MaterialTheme.typography.bodySmall)
                    Text("2. 30-second sweep test: hold your magnet 2–5 mm from the hub & inner arms and sweep slowly past each arm. Flip the magnet over if needed — many Hall sensors trigger on only one magnetic pole.", style = MaterialTheme.typography.bodySmall)
                    Text("3. Watch the LEDs AND this log: if the LED bars flicker/show scanlines on each pass, your magnet is strong enough even if v1.2 firmware only sends BLE speed packets at faster wheel RPM.", style = MaterialTheme.typography.bodySmall)
                    Text("4. Final mount: fasten the magnet to the fork/stay at that exact radial distance with a 2–5 mm air gap, and spin the wheel slowly by hand to verify clearance.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
