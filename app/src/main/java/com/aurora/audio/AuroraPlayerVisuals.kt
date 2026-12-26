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
        if (artwork != null) {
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
                modifier = Modifier.align(Alignment.BottomCenter)
                    .fillMaxWidth().height(94.dp)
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
        val count = 48
        val slot = size.width / count
        val centerY = size.height * 0.70f
        for (index in 0 until count) {
            val source = levels.getOrNull(index * levels.size / count) ?: 0f
            val envelope = source.coerceIn(0f, 1f)
            val shape = 0.08f + envelope * 0.92f
            val height = size.height * shape * 0.78f
            val x = slot * (index + 0.5f)
            drawLine(
                color = VisualAccent.copy(alpha = 0.48f + envelope * 0.48f),
                start = Offset(x, centerY - height * 0.5f),
                end = Offset(x, centerY + height * 0.5f),
                strokeWidth = (slot * 0.46f).coerceAtLeast(1.5f),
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
        val count = 84
        val slot = size.width / count
        val centerY = size.height / 2f
        val safeProgress = progress.coerceIn(0f, 1f)
        for (index in 0 until count) {
            val source = levels.getOrNull(index * levels.size / count) ?: 0f
            val envelope = source.coerceIn(0f, 1f)
            val base = 0.12f + envelope * 0.88f
            val height = size.height * (0.10f + base * 0.40f)
            val x = slot * (index + 0.5f)
            val played = index.toFloat() / count <= safeProgress
            drawLine(
                color = if (played) VisualAccent.copy(alpha = 0.72f + envelope * 0.28f)
                    else Color(0xFF9BA8C7).copy(alpha = 0.28f + envelope * 0.18f),
                start = Offset(x, centerY - height / 2f),
                end = Offset(x, centerY + height / 2f),
                strokeWidth = (slot * 0.56f).coerceAtLeast(1.5f),
                cap = StrokeCap.Round
            )
        }
        val headX = size.width * safeProgress
        drawLine(
            color = VisualAccent.copy(alpha = if (isPlaying) 0.95f else 0.62f),
            start = Offset(headX, 0f),
            end = Offset(headX, size.height),
            strokeWidth = 2.2f,
            cap = StrokeCap.Round
        )
    }
}
