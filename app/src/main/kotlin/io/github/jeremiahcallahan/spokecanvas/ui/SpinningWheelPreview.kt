package io.github.jeremiahcallahan.spokecanvas.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.jeremiahcallahan.spokecanvas.imaging.FramingConfig
import io.github.jeremiahcallahan.spokecanvas.imaging.PolarEncoder
import io.github.jeremiahcallahan.spokecanvas.imaging.TimedPolarFrame
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

/**
 * Live Spinning-Wheel POV Simulator rendered directly from wire-decoded [TimedPolarFrame]s (I-01 & I-04).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpinningWheelPreviewCard(
    label: String,
    frames: List<TimedPolarFrame>,
    isImportedPreview: Boolean,
    framing: FramingConfig,
    isConnected: Boolean,
    isUploading: Boolean,
    onFramingChange: (FramingConfig) -> Unit,
    onUploadClick: () -> Unit,
) {
    var isSpinning by remember { mutableStateOf(true) }
    var activeFrameIndex by remember(frames) { mutableIntStateOf(0) }

    // Advance animated multi-frame GIF / preset playback according to each frame's delayMs
    LaunchedEffect(frames) {
        if (frames.size <= 1) {
            activeFrameIndex = 0
            return@LaunchedEffect
        }
        var idx = 0
        while (true) {
            activeFrameIndex = idx
            val waitMs = frames[idx].delayMs.coerceIn(50, 2000).toLong()
            delay(waitMs)
            idx = (idx + 1) % frames.size
        }
    }

    val spinTransition = rememberInfiniteTransition(label = "wheelSpin")
    val spinDegrees by spinTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "spinAngle",
    )

    val currentFrame = frames.getOrNull(activeFrameIndex)?.frame

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Live POV Wheel Preview",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = if (frames.size > 1) "$label (${frames.size} frames)" else label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                IconButton(onClick = { isSpinning = !isSpinning }) {
                    Icon(
                        imageVector = if (isSpinning) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isSpinning) "Pause wheel spin" else "Spin wheel",
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(236.dp)
                    .pointerInput(isImportedPreview, framing) {
                        if (!isImportedPreview) return@pointerInput
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            val scale = 1f / (size.width * 0.5f)
                            onFramingChange(
                                framing.copy(
                                    offsetX = (framing.offsetX - dragAmount.x * scale).coerceIn(-1f, 1f),
                                    offsetY = (framing.offsetY - dragAmount.y * scale).coerceIn(-1f, 1f),
                                ),
                            )
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val radius = size.minDimension * 0.47f
                    val center = Offset(size.width / 2f, size.height / 2f)

                    // Bicycle tire & rim backdrop
                    drawCircle(color = Color(0xFF07090D), radius = radius + 6f, center = center)
                    drawCircle(
                        color = Color(0xFF283244),
                        radius = radius + 3f,
                        center = center,
                        style = Stroke(width = 4f),
                    )

                    if (currentFrame != null) {
                        val ledCount = currentFrame.ledCount
                        val hubOffset = currentFrame.hubOffset
                        val outerRadius = (ledCount + hubOffset).toFloat()
                        val hubFraction = hubOffset / outerRadius
                        val dotRadius = ((radius * (1f - hubFraction)) / ledCount * 0.62f).coerceAtLeast(1.3f)
                        val displayGain = 1.0f / PolarEncoder.BRIGHTNESS_SAFETY_SCALE.toFloat()

                        rotate(degrees = if (isSpinning) spinDegrees else 0f, pivot = center) {
                            val angleStep = (2.0 * PI) / currentFrame.spokes
                            for (spoke in 0 until currentFrame.spokes) {
                                val angle = spoke * angleStep + (PI / 2.0)
                                val dx = (-sin(angle)).toFloat()
                                val dy = cos(angle).toFloat()
                                for (led in 0 until ledCount) {
                                    val rgb = currentFrame.rgbAt(spoke, led)
                                    if (rgb == 0) continue
                                    val r = (((rgb ushr 16) and 0xFF) * displayGain).toInt().coerceIn(0, 255)
                                    val g = (((rgb ushr 8) and 0xFF) * displayGain).toInt().coerceIn(0, 255)
                                    val b = ((rgb and 0xFF) * displayGain).toInt().coerceIn(0, 255)
                                    val rNorm = (hubOffset + 1 + led) / outerRadius
                                    val px = center.x + dx * (rNorm * radius)
                                    val py = center.y + dy * (rNorm * radius)
                                    drawCircle(
                                        color = Color(r, g, b),
                                        radius = dotRadius,
                                        center = Offset(px, py),
                                    )
                                }
                            }
                        }

                        // Inner hub dead-zone mask (19 LED-pitch offset)
                        val hubRadius = radius * hubFraction
                        drawCircle(color = Color(0xFF101520), radius = hubRadius, center = center)
                        drawCircle(
                            color = Color(0xFF39465E),
                            radius = hubRadius,
                            center = center,
                            style = Stroke(width = 2f),
                        )
                    }
                }
            }

            if (isImportedPreview) {
                val zoomSliderState = rememberSliderState(
                    value = framing.zoom,
                    trackRange = 0.5f..3.0f,
                )
                LaunchedEffect(framing.zoom) {
                    if (kotlin.math.abs(zoomSliderState.value - framing.zoom) > 0.01f) {
                        zoomSliderState.value = framing.zoom
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = String.format(Locale.US, "Zoom %.1fx (drag wheel to pan)", framing.zoom),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { onFramingChange(FramingConfig()) }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Reset")
                    }
                }
                Slider(
                    state = zoomSliderState,
                    onValueChange = { onFramingChange(framing.copy(zoom = it)) },
                )
            }

            Button(
                onClick = onUploadClick,
                enabled = isConnected && !isUploading && frames.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (isConnected) "Send to Wheel Light" else "Connect Wheel Light to Send")
            }
        }
    }
}
