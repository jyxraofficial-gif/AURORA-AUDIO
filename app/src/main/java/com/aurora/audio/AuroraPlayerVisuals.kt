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
                modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp)
            )
        }
    }
}

@Composable
fun AuroraLiveVisualizer(
    levels: List<Float>,
    modifier: Modifier = Modifier
) {
    Canvas(modifier) {
        val count = 64
        val slot = size.width / count
        val centerY = size.height * 0.72f
        val maxHalfHeight = size.height * 0.43f

        // A quiet centre rail keeps the visualizer legible between transient peaks.
        drawLine(
            color = Color.White.copy(alpha = 0.16f),
            start = Offset(0f, centerY),
            end = Offset(size.width, centerY),
            strokeWidth = 1f
        )

        for (index in 0 until count) {
            val sourceIndex = if (levels.isEmpty()) 0 else
                (index.toFloat() / (count - 1) * (levels.lastIndex)).toInt()
            val envelope = levels.getOrNull(sourceIndex)?.coerceIn(0f, 1f) ?: 0f
            // Preserve quiet passages; use a gentle curve rather than inventing motion.
            val energy = kotlin.math.sqrt(envelope)
            val halfHeight = maxHalfHeight * (0.025f + energy * 0.975f)
            val x = slot * (index + 0.5f)
            val width = (slot * 0.48f).coerceAtLeast(1.4f)
            val alpha = (0.34f + energy * 0.62f).coerceIn(0f, 1f)

            // Soft halo first, then a crisp core for a layered premium look.
            drawLine(
                color = VisualAccent.copy(alpha = alpha * 0.20f),
                start = Offset(x, centerY - halfHeight),
                end = Offset(x, centerY + halfHeight),
                strokeWidth = width * 2.8f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = VisualAccent.copy(alpha = alpha),
                start = Offset(x, centerY - halfHeight),
                end = Offset(x, centerY + halfHeight),
                strokeWidth = width,
                cap = StrokeCap.Round
            )
            drawLine(
                color = Color.White.copy(alpha = energy * 0.42f),
                start = Offset(x, centerY - halfHeight * 0.22f),
                end = Offset(x, centerY + halfHeight * 0.22f),
                strokeWidth = (width * 0.38f).coerceAtLeast(1f),
                cap = StrokeCap.Round
            )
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
