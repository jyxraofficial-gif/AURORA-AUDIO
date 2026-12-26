package com.aurora.audio

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.Canvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val VisualAccent = Color(0xFF8DAEFF)

@Composable
fun AuroraPlayerArtwork(
    artwork: Bitmap?,
    title: String,
    artist: String,
    levels: List<Float>,
    visualizerEnabled: Boolean,
    visualizerMode: String = "BARS",
    modifier: Modifier = Modifier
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
        if (visualizerEnabled) {
            Canvas(Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0xFF294A78).copy(alpha = 0.52f), Color(0xFF10182D), Color(0xFF080B14)),
                        center = center,
                        radius = size.minDimension * 0.78f
                    ),
                    radius = size.minDimension * 0.78f,
                    center = center
                )
                for (ring in 0..3) {
                    drawCircle(
                        color = VisualAccent.copy(alpha = 0.10f - ring * 0.018f),
                        radius = size.minDimension * (0.20f + ring * 0.13f),
                        center = center,
                        style = Stroke(width = 1.2f)
                    )
                }
            }
        } else if (artwork != null) {
            Image(
                bitmap = artwork.asImageBitmap(),
                contentDescription = "Album artwork",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.52f to Color.Transparent,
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
                        color = VisualAccent.copy(alpha = 0.10f - ring * 0.012f),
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
                Text("A", color = VisualAccent, fontWeight = FontWeight.Light,
                    style = androidx.compose.material3.MaterialTheme.typography.displayLarge)
                Text("AURORA AUDIO", color = Color.White,
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text("NOW PLAYING", color = VisualAccent.copy(alpha = 0.8f),
                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
            }
        }

        if (visualizerEnabled) {
            AuroraLiveVisualizer(
                levels = levels,
                mode = visualizerMode,
                modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp)
            )
        }
    }
}

@Composable
fun AuroraLiveVisualizer(
    levels: List<Float>,
    mode: String = "BARS",
    modifier: Modifier = Modifier
) {
    Canvas(modifier) {
        val count = 64
        val center = Offset(size.width / 2f, size.height / 2f)
        fun energyAt(index: Int): Float {
            if (levels.isEmpty()) return 0.015f
            val source = index.toFloat() / (count - 1) * levels.lastIndex
            val low = source.toInt().coerceIn(0, levels.lastIndex)
            val high = (low + 1).coerceAtMost(levels.lastIndex)
            val mix = source - low
            return kotlin.math.sqrt(
                (levels[low] * (1f - mix) + levels[high] * mix).coerceIn(0f, 1f)
            ).coerceIn(0f, 1f)
        }
        val palette = listOf(
            Color(0xFFFFA45B), Color(0xFFFFC56B),
            Color(0xFF65D6D0), Color(0xFF70B9FF), Color(0xFFB99AFF)
        )
        fun tint(index: Int, alpha: Float): Color {
            val position = index.toFloat() / (count - 1) * (palette.size - 1)
            val low = position.toInt().coerceIn(0, palette.lastIndex)
            val high = (low + 1).coerceAtMost(palette.lastIndex)
            return androidx.compose.ui.graphics.lerp(palette[low], palette[high], position - low)
                .copy(alpha = alpha)
        }

        when (mode) {
            "WAVE" -> {
                val mid = size.height * 0.5f
                drawLine(
                    Color.White.copy(alpha = 0.14f),
                    Offset(0f, mid), Offset(size.width, mid), 1f
                )
                val path = androidx.compose.ui.graphics.Path()
                for (index in 0 until count) {
                    val x = index.toFloat() / (count - 1) * size.width
                    val amplitude = energyAt(index)
                    val envelope = size.height * (0.035f + amplitude * 0.40f)
                    val phase = index * 0.24f
                    val y = mid + kotlin.math.sin(phase.toDouble()).toFloat() * envelope
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, Color(0xFF8DAEFF).copy(alpha = 0.22f),
                    style = Stroke(width = 12f, cap = StrokeCap.Round))
                drawPath(path, brush = Brush.horizontalGradient(palette),
                    style = Stroke(width = 3.2f, cap = StrokeCap.Round))
            }
            "RADIAL" -> {
                val baseRadius = size.minDimension * 0.20f
                drawCircle(Color.White.copy(alpha = 0.10f), baseRadius,
                    center, style = Stroke(width = 1.2f))
                drawCircle(Color(0xFF8DAEFF).copy(alpha = 0.10f),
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
    levels: List<Float>,
    isPlaying: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier) {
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
            val samplePosition = normalizedIndex * (levels.lastIndex.coerceAtLeast(0))
            val lower = samplePosition.toInt().coerceIn(0, levels.lastIndex.coerceAtLeast(0))
            val upper = (lower + 1).coerceAtMost(levels.lastIndex.coerceAtLeast(0))
            val fraction = samplePosition - lower
            val envelope = if (levels.isEmpty()) 0f else
                (levels[lower] * (1f - fraction) + levels[upper] * fraction).coerceIn(0f, 1f)
            val energy = kotlin.math.sqrt(envelope)
            val height = size.height * (0.10f + energy * 0.78f)
            val x = slot * (index + 0.5f)
            val played = normalizedIndex <= safeProgress
            val distanceFromHead = kotlin.math.abs(x - headX) / size.width.coerceAtLeast(1f)
            val headGlow = (1f - distanceFromHead * 18f).coerceIn(0f, 1f)
            val alpha = if (played) 0.64f + energy * 0.34f else 0.18f + energy * 0.30f
            drawLine(
                color = if (played) VisualAccent.copy(alpha = alpha)
                    else Color(0xFF9BA8C7).copy(alpha = alpha),
                start = Offset(x, centerY - height / 2f),
                end = Offset(x, centerY + height / 2f),
                strokeWidth = (slot * 0.58f).coerceAtLeast(1.35f),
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
            color = VisualAccent.copy(alpha = if (isPlaying) 0.98f else 0.70f),
            start = Offset(headX, 1f),
            end = Offset(headX, size.height - 1f),
            strokeWidth = 2.4f,
            cap = StrokeCap.Round
        )
        val headEnergy = if (levels.isEmpty()) 0f else
            levels[(safeProgress * levels.lastIndex).toInt().coerceIn(0, levels.lastIndex)].coerceIn(0f, 1f)
        drawCircle(
            color = VisualAccent.copy(alpha = 0.12f + headEnergy * 0.22f),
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
