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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp

@Composable
fun AuroraPlayerArtwork(
    artwork: Bitmap?,
    title: String,
    artist: String,
    modifier: Modifier = Modifier,
    accentColor: Color = Color(0xFFC9A86A),
    secondaryColor: Color = Color(0xFFE7D3A2),
    tertiaryColor: Color = Color(0xFF6F7886),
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
            .clip(RoundedCornerShape(3.dp))
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF17191C), Color(0xFF101214), Color(0xFF08090B))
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
                        0f to Color(0x1008090B),
                        0.58f to Color(0x2808090B),
                        1f to Color(0xA808090B)
                    )
                )
            )
        } else {
            // Cassette-deck inspired empty-artwork state, adapted as native Compose Canvas
            // from Foldman's Apache-2.0 cassette-player interaction and geometry concepts.
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val unit = minOf(w, h)
                val left = w * 0.105f
                val top = h * 0.205f
                val cassetteW = w * 0.79f
                val cassetteH = h * 0.59f
                val radius = unit * 0.025f

                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(accentColor.copy(alpha = 0.13f), Color.Transparent),
                        center = Offset(w * 0.5f, h * 0.48f),
                        radius = unit * 0.72f
                    ),
                    size = size
                )
                drawRoundRect(
                    color = Color(0xFF050607).copy(alpha = 0.68f),
                    topLeft = Offset(left + unit * 0.012f, top + unit * 0.018f),
                    size = androidx.compose.ui.geometry.Size(cassetteW, cassetteH),
                    cornerRadius = CornerRadius(radius)
                )
                drawRoundRect(
                    brush = Brush.linearGradient(
                        listOf(Color(0xFF34383D), Color(0xFF1B1E22), Color(0xFF282C31)),
                        start = Offset(left, top),
                        end = Offset(left + cassetteW, top + cassetteH)
                    ),
                    topLeft = Offset(left, top),
                    size = androidx.compose.ui.geometry.Size(cassetteW, cassetteH),
                    cornerRadius = CornerRadius(radius)
                )
                drawRoundRect(
                    color = Color(0xFF85817A).copy(alpha = 0.55f),
                    topLeft = Offset(left, top),
                    size = androidx.compose.ui.geometry.Size(cassetteW, cassetteH),
                    cornerRadius = CornerRadius(radius),
                    style = Stroke(width = unit * 0.003f)
                )

                val windowLeft = left + cassetteW * 0.105f
                val windowTop = top + cassetteH * 0.17f
                val windowW = cassetteW * 0.79f
                val windowH = cassetteH * 0.48f
                drawRoundRect(
                    color = Color(0xFF090B0D),
                    topLeft = Offset(windowLeft, windowTop),
                    size = androidx.compose.ui.geometry.Size(windowW, windowH),
                    cornerRadius = CornerRadius(unit * 0.018f)
                )
                drawRoundRect(
                    color = accentColor.copy(alpha = 0.42f),
                    topLeft = Offset(windowLeft, windowTop),
                    size = androidx.compose.ui.geometry.Size(windowW, windowH),
                    cornerRadius = CornerRadius(unit * 0.018f),
                    style = Stroke(width = unit * 0.0025f)
                )

                val reelY = windowTop + windowH * 0.47f
                val reelRadius = windowH * 0.31f
                val leftReel = Offset(windowLeft + windowW * 0.27f, reelY)
                val rightReel = Offset(windowLeft + windowW * 0.73f, reelY)
                listOf(leftReel, rightReel).forEach { center ->
                    drawCircle(Color(0xFF24282D), reelRadius, center)
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(Color(0xFFB7A17A), Color(0xFF665B49), Color(0xFF25282B)),
                            center,
                            reelRadius
                        ),
                        radius = reelRadius * 0.83f,
                        center = center
                    )
                    drawCircle(Color(0xFF171A1D), reelRadius * 0.48f, center)
                    drawCircle(accentColor.copy(alpha = 0.9f), reelRadius * 0.13f, center)
                    for (slot in 0..5) {
                        val angle = slot * (Math.PI / 3.0)
                        val start = Offset(
                            center.x + kotlin.math.cos(angle).toFloat() * reelRadius * 0.57f,
                            center.y + kotlin.math.sin(angle).toFloat() * reelRadius * 0.57f
                        )
                        val end = Offset(
                            center.x + kotlin.math.cos(angle).toFloat() * reelRadius * 0.73f,
                            center.y + kotlin.math.sin(angle).toFloat() * reelRadius * 0.73f
                        )
                        drawLine(Color(0xFFD8C49A).copy(alpha = 0.72f), start, end, unit * 0.008f)
                    }
                }
                drawLine(
                    accentColor.copy(alpha = 0.72f),
                    Offset(leftReel.x + reelRadius * 0.72f, reelY),
                    Offset(rightReel.x - reelRadius * 0.72f, reelY),
                    unit * 0.006f
                )

                val labelTop = top + cassetteH * 0.76f
                drawRoundRect(
                    color = Color(0xFF111417),
                    topLeft = Offset(left + cassetteW * 0.12f, labelTop),
                    size = androidx.compose.ui.geometry.Size(cassetteW * 0.76f, cassetteH * 0.105f),
                    cornerRadius = CornerRadius(unit * 0.008f)
                )
                drawLine(
                    accentColor.copy(alpha = 0.68f),
                    Offset(left + cassetteW * 0.18f, labelTop + cassetteH * 0.052f),
                    Offset(left + cassetteW * 0.82f, labelTop + cassetteH * 0.052f),
                    unit * 0.003f
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.12f),
                    topLeft = Offset(left + cassetteW * 0.08f, top + cassetteH * 0.91f),
                    size = androidx.compose.ui.geometry.Size(cassetteW * 0.84f, unit * 0.002f),
                    cornerRadius = CornerRadius(unit * 0.001f)
                )
            }
        }
    }
}
