package com.aurora.audio

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun AuroraPlayerArtwork(
    artwork: Bitmap?,
    title: String,
    artist: String,
    modifier: Modifier = Modifier,
    accentColor: Color = Color(0xFF8DAEFF),
    secondaryColor: Color = Color(0xFF65DCEB),
    tertiaryColor: Color = Color(0xFFB6A0FF),
    onSwipe: (String) -> Unit = {}
) {
    Box(
        modifier = modifier
            .pointerInput(onSwipe) {
                var dragX = 0f
                var dragY = 0f
                detectDragGestures(
                    onDragEnd = {
                        if (kotlin.math.abs(dragX) > kotlin.math.abs(dragY) && kotlin.math.abs(dragX) > 52f) {
                            onSwipe(if (dragX < 0f) "left" else "right")
                        } else if (kotlin.math.abs(dragY) > 52f) {
                            onSwipe(if (dragY < 0f) "up" else "down")
                        }
                        dragX = 0f
                        dragY = 0f
                    },
                    onDragCancel = { dragX = 0f; dragY = 0f },
                    onDrag = { change, amount ->
                        change.consume()
                        dragX += amount.x
                        dragY += amount.y
                    }
                )
            }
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
            Canvas(Modifier.fillMaxSize()) {
                val center = Offset(size.width * 0.5f, size.height * 0.5f)
                val radius = size.minDimension * 0.31f
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(accentColor.copy(alpha = 0.26f), Color.Transparent),
                        center = center,
                        radius = size.minDimension * 0.48f
                    ),
                    radius = size.minDimension * 0.48f,
                    center = center
                )
                drawCircle(
                    color = Color(0xFF080D18).copy(alpha = 0.72f),
                    radius = radius,
                    center = center
                )
                for (groove in 1..9) {
                    drawCircle(
                        color = Color.White.copy(alpha = 0.055f - groove * 0.003f),
                        radius = radius * (0.30f + groove * 0.075f),
                        center = center,
                        style = Stroke(width = 1.dp.toPx())
                    )
                }
                drawCircle(
                    brush = Brush.linearGradient(listOf(accentColor, secondaryColor, tertiaryColor)),
                    radius = radius * 0.28f,
                    center = center
                )
                drawCircle(
                    color = Color(0xFF0A1020),
                    radius = radius * 0.045f,
                    center = center
                )
            }
        }

artwork visualizer overlay    }
}

