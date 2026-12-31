package com.aurora.audio

import android.graphics.Bitmap
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Size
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
import androidx.compose.material3.Text
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
            // Original Velora cassette-deck inspired empty-artwork state, drawn with Compose Canvas.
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


// Original Velora cassette-deck artwork. It recreates the mechanical layout in Compose
// instead of bundling third-party/Sony-branded Android asset files.
@Composable
internal fun VeloraCassetteDeck(
    title: String,
    artist: String,
    album: String,
    accent: Color,
    isPlaying: Boolean,
    modifier: Modifier = Modifier
) {
    val reelRotation = if (isPlaying) {
        val reelTransition = rememberInfiniteTransition(label = "velora-cassette-reels")
        val rotation by reelTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2800, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "reel-rotation"
        )
        rotation
    } else 0f

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF17191C), Color(0xFF090A0C), Color(0xFF050607)))),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize().padding(8.dp)) {
            val unit = minOf(size.width, size.height)
            val bodyLeft = size.width * 0.045f
            val bodyTop = size.height * 0.145f
            val bodyWidth = size.width * 0.91f
            val bodyHeight = size.height * 0.72f
            val radius = unit * 0.035f

            drawRoundRect(
                color = Color.Black.copy(alpha = 0.72f),
                topLeft = Offset(bodyLeft + unit * 0.012f, bodyTop + unit * 0.022f),
                size = Size(bodyWidth, bodyHeight),
                cornerRadius = CornerRadius(radius)
            )
            drawRoundRect(
                brush = Brush.linearGradient(
                    listOf(Color(0xFF45494D), Color(0xFF25292D), Color(0xFF35393D)),
                    start = Offset(bodyLeft, bodyTop),
                    end = Offset(bodyLeft + bodyWidth, bodyTop + bodyHeight)
                ),
                topLeft = Offset(bodyLeft, bodyTop),
                size = Size(bodyWidth, bodyHeight),
                cornerRadius = CornerRadius(radius)
            )
            drawRoundRect(
                color = Color(0xFF9A9A91).copy(alpha = 0.55f),
                topLeft = Offset(bodyLeft, bodyTop),
                size = Size(bodyWidth, bodyHeight),
                cornerRadius = CornerRadius(radius),
                style = Stroke(width = unit * 0.003f)
            )

            val windowLeft = bodyLeft + bodyWidth * 0.105f
            val windowTop = bodyTop + bodyHeight * 0.17f
            val windowWidth = bodyWidth * 0.79f
            val windowHeight = bodyHeight * 0.47f
            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(Color(0xFF050607), Color(0xFF111518), Color(0xFF050607)),
                    startY = windowTop,
                    endY = windowTop + windowHeight
                ),
                topLeft = Offset(windowLeft, windowTop),
                size = Size(windowWidth, windowHeight),
                cornerRadius = CornerRadius(unit * 0.022f)
            )
            drawRoundRect(
                color = Color(0xFFB5B0A4).copy(alpha = 0.45f),
                topLeft = Offset(windowLeft, windowTop),
                size = Size(windowWidth, windowHeight),
                cornerRadius = CornerRadius(unit * 0.022f),
                style = Stroke(width = unit * 0.0025f)
            )

            val reelY = windowTop + windowHeight * 0.48f
            val reelRadius = windowHeight * 0.34f
            val leftReel = Offset(windowLeft + windowWidth * 0.275f, reelY)
            val rightReel = Offset(windowLeft + windowWidth * 0.725f, reelY)
            val rotation = if (isPlaying) reelRotation else 0f

            listOf(leftReel, rightReel).forEachIndexed { index, center ->
                drawCircle(Color(0xFF080A0C), reelRadius * 1.12f, center)
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0xFFD4D0C5), Color(0xFF77766F), Color(0xFF292D31)),
                        center = center,
                        radius = reelRadius
                    ),
                    radius = reelRadius,
                    center = center
                )
                drawCircle(Color(0xFF181C20), reelRadius * 0.76f, center)
                drawCircle(
                    Color(0xFFB8B4A8).copy(alpha = 0.9f),
                    reelRadius * 0.56f,
                    center,
                    style = Stroke(width = unit * 0.004f)
                )
                for (slot in 0 until 6) {
                    val angle = Math.toRadians((slot * 60f + rotation + index * 8f).toDouble())
                    val inner = reelRadius * 0.19f
                    val outer = reelRadius * 0.48f
                    drawLine(
                        color = Color(0xFFD5D0C2).copy(alpha = 0.88f),
                        start = Offset(
                            center.x + kotlin.math.cos(angle).toFloat() * inner,
                            center.y + kotlin.math.sin(angle).toFloat() * inner
                        ),
                        end = Offset(
                            center.x + kotlin.math.cos(angle).toFloat() * outer,
                            center.y + kotlin.math.sin(angle).toFloat() * outer
                        ),
                        strokeWidth = unit * 0.009f
                    )
                }
                drawCircle(Color(0xFF171A1D), reelRadius * 0.17f, center)
                drawCircle(accent.copy(alpha = 0.95f), reelRadius * 0.075f, center)
            }

            drawLine(
                color = Color(0xFFB8A77F).copy(alpha = 0.82f),
                start = Offset(leftReel.x + reelRadius * 0.72f, reelY),
                end = Offset(rightReel.x - reelRadius * 0.72f, reelY),
                strokeWidth = unit * 0.006f
            )
            listOf(0.19f, 0.81f).forEach { fraction ->
                drawCircle(
                    color = Color(0xFFB8B5AA),
                    radius = unit * 0.018f,
                    center = Offset(windowLeft + windowWidth * fraction, windowTop + windowHeight * 0.87f)
                )
            }

            val labelTop = bodyTop + bodyHeight * 0.72f
            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(Color(0xFF24282C), Color(0xFF111417)),
                    startY = labelTop,
                    endY = labelTop + bodyHeight * 0.16f
                ),
                topLeft = Offset(bodyLeft + bodyWidth * 0.12f, labelTop),
                size = Size(bodyWidth * 0.76f, bodyHeight * 0.16f),
                cornerRadius = CornerRadius(unit * 0.012f)
            )
            drawLine(
                color = accent.copy(alpha = 0.7f),
                start = Offset(bodyLeft + bodyWidth * 0.16f, labelTop + bodyHeight * 0.16f),
                end = Offset(bodyLeft + bodyWidth * 0.84f, labelTop + bodyHeight * 0.16f),
                strokeWidth = unit * 0.0025f
            )

            listOf(
                Offset(bodyLeft + bodyWidth * 0.055f, bodyTop + bodyHeight * 0.075f),
                Offset(bodyLeft + bodyWidth * 0.945f, bodyTop + bodyHeight * 0.075f),
                Offset(bodyLeft + bodyWidth * 0.055f, bodyTop + bodyHeight * 0.91f),
                Offset(bodyLeft + bodyWidth * 0.945f, bodyTop + bodyHeight * 0.91f)
            ).forEach { point ->
                drawCircle(Color(0xFF111417), unit * 0.014f, point)
                drawCircle(Color(0xFF777A78), unit * 0.008f, point)
            }
        }
        Column(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(0.66f).padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Text(
                title.ifBlank { "UNTITLED" }.uppercase(),
                color = Color(0xFFE6E1D5),
                fontSize = 8.sp,
                letterSpacing = 0.6.sp,
                maxLines = 1
            )
            Text(
                artist.ifBlank { album }.uppercase(),
                color = Color(0xFFAAA99F),
                fontSize = 6.sp,
                letterSpacing = 0.45.sp,
                maxLines = 1
            )
        }
        Text(
            if (isPlaying) "PLAY" else "PAUSE",
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
            color = accent,
            fontSize = 8.sp,
            letterSpacing = 1.2.sp
        )
    }
}
