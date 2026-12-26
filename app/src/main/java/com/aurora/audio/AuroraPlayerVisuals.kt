package com.aurora.audio

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.animation.core.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.Canvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun AuroraPlayerArtwork(
    artwork: Bitmap?,
    title: String,
    artist: String,
    levels: State<List<Float>>,
    visualizerEnabled: Boolean,
    visualizerMode: String = "BARS",
    modifier: Modifier = Modifier,
    accentColor: Color = Color(0xFF8DAEFF),
    secondaryColor: Color = Color(0xFF65DCEB),
    tertiaryColor: Color = Color(0xFFB6A0FF)
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(28.dp))
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF172A48), Color(0xFF10182D), Color(0xFF080B14))
                )
            )
    ) {
        if (artwork != null) {
            // Keep real album art visible in every visualizer mode. The previous
            // branch replaced artwork with a generic canvas whenever the
            // visualizer was enabled, making the player look empty.
            Image(
                bitmap = artwork.asImageBitmap(),
                contentDescription = "Album artwork",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to Color(0x18080B14),
                        0.48f to Color(0x30080B14),
                        1f to Color(0xCC080B14)
                    )
                )
            )
        } else {
            Canvas(Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val radius = size.minDimension * 0.34f
                for (ring in 0..4) {
                    drawCircle(
                        color = accentColor.copy(alpha = 0.10f - ring * 0.012f),
                        radius = radius + ring * 24f,
                        center = center,
                        style = Stroke(width = 1.2f)
                    )
                }
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0xFF405D91).copy(alpha = 0.48f), Color.Transparent),
                        center = center,
                        radius = size.minDimension * 0.52f
                    ),
                    radius = size.minDimension * 0.48f,
                    center = center
                )
            }
            Column(
                Modifier.align(Alignment.Center).padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("A", color = accentColor, fontWeight = FontWeight.Light,
                    style = androidx.compose.material3.MaterialTheme.typography.displayLarge)
                Text("AURORA AUDIO", color = Color.White,
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text("NOW PLAYING", color = accentColor.copy(alpha = 0.8f),
                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
            }
        }

        if (visualizerEnabled) {
            AuroraLiveVisualizer(
                levels = levels,
                mode = visualizerMode,
                accentColor = accentColor,
                secondaryColor = secondaryColor,
                tertiaryColor = tertiaryColor,
                modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp)
            )
        }
    }
}

@Composable
fun AuroraLiveVisualizer(
    levels: State<List<Float>>,
    mode: String = "BARS",
    modifier: Modifier = Modifier,
    accentColor: Color = Color(0xFF8DAEFF),
    secondaryColor: Color = Color(0xFF65DCEB),
    tertiaryColor: Color = Color(0xFFB6A0FF)
) {
    val liquidMotion = rememberInfiniteTransition(label = "aurora_liquid_motion")
    val liquidPhase = liquidMotion.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "aurora_liquid_phase"
    )

    Canvas(modifier) {
        val currentLevels = levels.value
        val phaseValue = liquidPhase.value
        val count = 64
        val center = Offset(size.width / 2f, size.height / 2f)
        fun energyAt(index: Int): Float {
            if (currentLevels.isEmpty()) return 0.015f
            val source = index.toFloat() / (count - 1) * currentLevels.lastIndex
            val low = source.toInt().coerceIn(0, currentLevels.lastIndex)
            val high = (low + 1).coerceAtMost(currentLevels.lastIndex)
            val mix = source - low
            return kotlin.math.sqrt(
                (currentLevels[low] * (1f - mix) + currentLevels[high] * mix).coerceIn(0f, 1f)
            ).coerceIn(0f, 1f)
        }
        fun tint(index: Int, alpha: Float): Color = accentColor.copy(alpha = alpha)

        when (mode) {
            "LIQUID" -> {
                val mid = size.height * 0.57f
                val phase = phaseValue.toDouble()
                // Soft expanding rings create the water-surface illusion; the
                // audio envelope changes their strength without faking FFT data.
                for (ring in 0..2) {
                    val cycle = ((phaseValue / (Math.PI * 2.0).toFloat()) + ring * 0.31f) % 1f
                    val radius = size.minDimension * (0.16f + cycle * 0.43f)
                    drawCircle(
                        color = accentColor.copy(alpha = (1f - cycle) * 0.16f),
                        radius = radius,
                        center = center,
                        style = Stroke(width = 1.4f + (1f - cycle) * 1.4f)
                    )
                }
                for (layer in 0..2) {
                    val wave = androidx.compose.ui.graphics.Path()
                    val amplitudeBase = size.height * (0.035f + layer * 0.012f)
                    for (index in 0 until count) {
                        val x = index.toFloat() / (count - 1) * size.width
                        val energy = energyAt(index)
                        val audioLift = size.height * energy * (0.055f + layer * 0.018f)
                        val angle = (x / size.width.coerceAtLeast(1f) * Math.PI * 2.2) +
                            phase * (if (layer == 0) 1.0 else 0.72) + layer * 1.15
                        val y = mid + kotlin.math.sin(angle).toFloat() * (amplitudeBase + audioLift) -
                            energy * size.height * 0.035f
                        if (index == 0) wave.moveTo(x, y) else wave.lineTo(x, y)
                    }
                    wave.lineTo(size.width, size.height)
                    wave.lineTo(0f, size.height)
                    wave.close()
                    drawPath(
                        wave,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                accentColor.copy(alpha = 0.28f - layer * 0.035f),
                                secondaryColor.copy(alpha = 0.22f - layer * 0.025f),
                                tertiaryColor.copy(alpha = 0.18f - layer * 0.02f),
                                Color(0xFF07101F).copy(alpha = 0.025f)
                            ),
                            start = Offset(0f, mid - size.height * 0.18f),
                            end = Offset(size.width, size.height)
                        )
                    )
                }
                // Fine luminous surface line and a second soft reflection give the
                // liquid layers depth without turning the artwork into a busy graph.
                drawLine(
                    brush = Brush.horizontalGradient(
                        listOf(Color.Transparent, secondaryColor.copy(alpha = 0.48f),
                            Color.White.copy(alpha = 0.62f), tertiaryColor.copy(alpha = 0.42f),
                            Color.Transparent)
                    ),
                    start = Offset(0f, mid),
                    end = Offset(size.width, mid),
                    strokeWidth = 1.25f
                )
                drawLine(
                    color = accentColor.copy(alpha = 0.14f),
                    start = Offset(0f, mid + size.height * 0.045f),
                    end = Offset(size.width, mid + size.height * 0.045f),
                    strokeWidth = 3.2f
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(accentColor.copy(alpha = 0.14f), Color.Transparent),
                        center = center,
                        radius = size.minDimension * 0.58f
                    ),
                    radius = size.minDimension * 0.58f,
                    center = center
                )
            }
            "WAVE" -> {
                val mid = size.height * 0.5f
                drawLine(
                    Color.White.copy(alpha = 0.14f),
                    Offset(0f, mid), Offset(size.width, mid), 1f
                )
                val upper = androidx.compose.ui.graphics.Path()
                val lower = androidx.compose.ui.graphics.Path()
                for (index in 0 until count) {
                    val x = index.toFloat() / (count - 1) * size.width
                    val amplitude = size.height * (0.025f + energyAt(index) * 0.40f)
                    val topY = mid - amplitude
                    val bottomY = mid + amplitude
                    if (index == 0) {
                        upper.moveTo(x, topY)
                        lower.moveTo(x, bottomY)
                    } else {
                        upper.lineTo(x, topY)
                        lower.lineTo(x, bottomY)
                    }
                }
                drawPath(upper, accentColor.copy(alpha = 0.22f),
                    style = Stroke(width = 10f, cap = StrokeCap.Round))
                drawPath(lower, accentColor.copy(alpha = 0.22f),
                    style = Stroke(width = 10f, cap = StrokeCap.Round))
                drawPath(upper, accentColor, style = Stroke(width = 2.8f, cap = StrokeCap.Round))
                drawPath(lower, accentColor, style = Stroke(width = 2.8f, cap = StrokeCap.Round))
            }
            "RADIAL" -> {
                val baseRadius = size.minDimension * 0.20f
                drawCircle(Color.White.copy(alpha = 0.10f), baseRadius,
                    center, style = Stroke(width = 1.2f))
                drawCircle(accentColor.copy(alpha = 0.10f),
                    baseRadius * 1.48f, center, style = Stroke(width = 1f))
                for (index in 0 until count) {
                    val angle = (index.toDouble() / count * Math.PI * 2.0 - Math.PI / 2.0)
                    val energy = energyAt(index)
                    val inner = baseRadius
                    val outer = inner + size.minDimension * (0.035f + energy * 0.24f)
                    val start = Offset(
                        center.x + kotlin.math.cos(angle).toFloat() * inner,
                        center.y + kotlin.math.sin(angle).toFloat() * inner
                    )
                    val finish = Offset(
                        center.x + kotlin.math.cos(angle).toFloat() * outer,
                        center.y + kotlin.math.sin(angle).toFloat() * outer
                    )
                    drawLine(tint(index, 0.30f), start, finish,
                        strokeWidth = 7f, cap = StrokeCap.Round)
                    drawLine(tint(index, 0.96f), start, finish,
                        strokeWidth = 2.8f, cap = StrokeCap.Round)
                }
                drawCircle(Color.White.copy(alpha = 0.82f), 2.5f, center)
            }
            else -> {
                val centerY = size.height * 0.72f
                val maxHalfHeight = size.height * 0.43f
                drawLine(Color.White.copy(alpha = 0.16f),
                    Offset(0f, centerY), Offset(size.width, centerY), 1f)
                for (index in 0 until count) {
                    val energy = energyAt(index)
                    val halfHeight = maxHalfHeight * (0.025f + energy * 0.975f)
                    val x = size.width / count * (index + 0.5f)
                    val width = (size.width / count * 0.48f).coerceAtLeast(1.4f)
                    val alpha = (0.34f + energy * 0.62f).coerceIn(0f, 1f)
                    drawLine(tint(index, alpha * 0.20f),
                        Offset(x, centerY - halfHeight), Offset(x, centerY + halfHeight),
                        width * 2.8f, StrokeCap.Round)
                    drawLine(tint(index, alpha),
                        Offset(x, centerY - halfHeight), Offset(x, centerY + halfHeight),
                        width, StrokeCap.Round)
                    drawLine(Color.White.copy(alpha = energy * 0.42f),
                        Offset(x, centerY - halfHeight * 0.22f),
                        Offset(x, centerY + halfHeight * 0.22f),
                        (width * 0.38f).coerceAtLeast(1f), StrokeCap.Round)
                }
            }
        }
    }
}

@Composable
fun AuroraSignalTimeline(
    progress: Float,
    levels: State<List<Float>>,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    accentColor: Color = Color(0xFF8DAEFF),
    secondaryColor: Color = Color(0xFF65DCEB),
    tertiaryColor: Color = Color(0xFFB6A0FF)
) {
    Canvas(modifier) {
        val currentLevels = levels.value
        val count = 96
        val slot = size.width / count
        val centerY = size.height / 2f
        val safeProgress = progress.coerceIn(0f, 1f)
        val headX = size.width * safeProgress

        // A subtle centre rail keeps the waveform readable even for quiet recordings.
        drawLine(
            color = Color(0xFF9BA8C7).copy(alpha = 0.16f),
            start = Offset(0f, centerY),
            end = Offset(size.width, centerY),
            strokeWidth = 1f
        )
        for (index in 0 until count) {
            val normalizedIndex = index.toFloat() / (count - 1)
            val samplePosition = normalizedIndex * (currentLevels.lastIndex.coerceAtLeast(0))
            val lower = samplePosition.toInt().coerceIn(0, currentLevels.lastIndex.coerceAtLeast(0))
            val upper = (lower + 1).coerceAtMost(currentLevels.lastIndex.coerceAtLeast(0))
            val fraction = samplePosition - lower
            val envelope = if (currentLevels.isEmpty()) 0f else
                (currentLevels[lower] * (1f - fraction) + currentLevels[upper] * fraction).coerceIn(0f, 1f)
            val energy = kotlin.math.sqrt(envelope)
            val height = size.height * (0.10f + energy * 0.78f)
            val x = slot * (index + 0.5f)
            val played = normalizedIndex <= safeProgress
            val distanceFromHead = kotlin.math.abs(x - headX) / size.width.coerceAtLeast(1f)
            val headGlow = (1f - distanceFromHead * 18f).coerceIn(0f, 1f)
            val alpha = if (played) 0.64f + energy * 0.34f else 0.18f + energy * 0.30f
            val colourMix = (normalizedIndex * 2f).coerceIn(0f, 1f)
            val barColour = if (normalizedIndex < 0.5f) {
                androidx.compose.ui.graphics.lerp(accentColor, secondaryColor, colourMix)
            } else {
                androidx.compose.ui.graphics.lerp(secondaryColor, tertiaryColor, (normalizedIndex - 0.5f) * 2f)
            }
            drawLine(
                color = if (played) barColour.copy(alpha = alpha)
                    else Color(0xFF9BA8C7).copy(alpha = alpha * 0.78f),
                start = Offset(x, centerY - height / 2f),
                end = Offset(x, centerY + height / 2f),
                strokeWidth = (slot * 0.62f).coerceAtLeast(1.5f),
                cap = StrokeCap.Round
            )
            if (headGlow > 0f) {
                drawLine(
                    color = Color.White.copy(alpha = headGlow * if (isPlaying) 0.42f else 0.20f),
                    start = Offset(x, centerY - height * 0.62f),
                    end = Offset(x, centerY + height * 0.62f),
                    strokeWidth = (slot * 0.78f).coerceAtLeast(2f),
                    cap = StrokeCap.Round
                )
            }
        }
        // The bright playhead makes the current position immediately legible.
        drawLine(
            brush = Brush.verticalGradient(
                listOf(tertiaryColor, Color.White, secondaryColor, accentColor)
            ),
            start = Offset(headX, 1f),
            end = Offset(headX, size.height - 1f),
            strokeWidth = 2.8f,
            cap = StrokeCap.Round
        )
        val headEnergy = if (currentLevels.isEmpty()) 0f else
            currentLevels[(safeProgress * currentLevels.lastIndex).toInt().coerceIn(0, currentLevels.lastIndex)].coerceIn(0f, 1f)
        drawCircle(
            color = accentColor.copy(alpha = 0.12f + headEnergy * 0.22f),
            radius = 7.5f + headEnergy * 5f,
            center = Offset(headX, centerY)
        )
        drawCircle(
            color = Color.White.copy(alpha = if (isPlaying) 0.96f else 0.72f),
            radius = 2.8f + headEnergy * 1.2f,
            center = Offset(headX, centerY)
        )
    }
}
