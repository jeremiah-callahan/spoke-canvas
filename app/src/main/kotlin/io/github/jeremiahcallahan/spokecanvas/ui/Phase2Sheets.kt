package io.github.jeremiahcallahan.spokecanvas.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesomeMotion
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.jeremiahcallahan.spokecanvas.SpokeCanvasUiState
import io.github.jeremiahcallahan.spokecanvas.core.WheelAlbum
import io.github.jeremiahcallahan.spokecanvas.imaging.PresetDescriptor
import io.github.jeremiahcallahan.spokecanvas.protocol.ResourceId
import io.github.jeremiahcallahan.spokecanvas.protocol.SwaglightCommands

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
