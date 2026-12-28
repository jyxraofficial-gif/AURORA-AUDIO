package com.aurora.audio.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Velora's Foldman-inspired cassette player surface.
 *
 * The visual treatment is adapted for Velora's existing Media3 controller and local library.
 * It intentionally does not import Foldman's separate transport engine, service, or streaming
 * integrations. Cassette geometry and the physical-deck presentation are independently composed
 * for this app.
 */
@Composable
fun FoldmanPlayerSurface(
    title: String,
    artist: String,
    album: String,
    artwork: Bitmap?,
    isPlaying: Boolean,
    accent: Color,
    hasTrack: Boolean = true,
    onOpenLibrary: () -> Unit = {},
    onStop: () -> Unit,
    onRewind: () -> Unit,
    onPlayPause: () -> Unit,
    onFastForward: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier
) {
    val motion = rememberInfiniteTransition(label = "cassette-reels")
    val reelAngle by motion.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "reel-angle"
    )
    val angle = if (isPlaying) reelAngle else 0f

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "VELORA  /  PORTABLE DECK",
                color = accent,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.8.sp
            )
            Spacer(Modifier.weight(1f))
            Text(
                when { !hasTrack -> "READY"; isPlaying -> "PLAY"; else -> "PAUSE" },
                color = if (isPlaying) accent else Color(0xFF9B9B98),
                fontSize = 9.sp,
                letterSpacing = 1.4.sp
            )
        }
        Spacer(Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp)
                .then(modifier)
                .aspectRatio(1.56f)
                .shadow(12.dp, RoundedCornerShape(18.dp))
                .clip(RoundedCornerShape(18.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFFE2E0D8), Color(0xFFAAA9A2), Color(0xFF777A7C))
                    )
                )
                .border(1.dp, Color.White.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
                .padding(10.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xFF292B2D), Color(0xFF101214), Color(0xFF242628))
                        ),
                        RoundedCornerShape(12.dp)
                    )
                    .border(1.dp, Color.Black.copy(alpha = 0.75f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().weight(0.9f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "VELORA  ·  HIGH BIAS",
                            color = Color(0xFFD8D0B9),
                            fontSize = 8.sp,
                            letterSpacing = 1.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            title,
                            color = Color(0xFFF4F0E7),
                            fontSize = 15.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            artist,
                            color = Color(0xFFC0BDB4),
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.size(8.dp))
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(Color(0xFF343638))
                            .border(1.dp, Color.White.copy(alpha = 0.32f), RoundedCornerShape(5.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (artwork != null) {
                            Image(
                                bitmap = artwork.asImageBitmap(),
                                contentDescription = "Album artwork printed on cassette label",
                                modifier = Modifier.size(52.dp),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            Text("V", color = accent, fontSize = 28.sp, fontWeight = FontWeight.Light)
                        }
                    }
                }

                Spacer(Modifier.height(7.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1.35f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xFF07090A), Color(0xFF202326), Color(0xFF080A0B))
                            )
                        )
                        .border(1.dp, Color(0xFF6E7275), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CassetteReel(rotation = angle, accent = accent)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 3.dp)
                                .height(3.dp)
                                .background(Color(0xFFB5A77E).copy(alpha = 0.8f))
                        )
                        CassetteReel(rotation = -angle, accent = accent)
                    }
                    Text(
                        if (hasTrack) "SIDE A     ·     VELORA CHROME" else "READY     ·     OPEN LIBRARY",
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp),
                        color = Color(0xFFB9B8B1),
                        fontSize = 7.sp,
                        letterSpacing = 1.6.sp
                    )
                }

                Spacer(Modifier.height(7.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().weight(0.35f),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (hasTrack) "LOCAL PLAYBACK" else "VELORA PLAYER", color = Color(0xFFD2CEC2), fontSize = 7.sp)
                    Text(if (hasTrack) "SIDE A" else "READY", color = accent, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    Text(if (hasTrack) "TAPE DECK" else "SELECT MUSIC", color = Color(0xFFD2CEC2), fontSize = 7.sp)
                }
            }
            Row(
                modifier = Modifier.align(Alignment.TopStart).padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                repeat(2) {
                    Box(Modifier.size(3.dp).background(Color(0xFF55585A), CircleShape))
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        if (hasTrack) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                DeckKey("STOP", Modifier.weight(1f), onStop)
                DeckKey("REW", Modifier.weight(1f), onRewind)
                DeckKey(if (isPlaying) "PAUSE" else "PLAY", Modifier.weight(1.15f), onPlayPause, accent)
                DeckKey("F.FWD", Modifier.weight(1f), onFastForward)
                DeckKey("AMS", Modifier.weight(1f), onNext)
            }
            Spacer(Modifier.height(5.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = onPrevious) {
                    Text("⏮ PREVIOUS", color = Color(0xFFB8B6B0), fontSize = 9.sp, letterSpacing = 0.8.sp)
                }
                Text(
                    album,
                    modifier = Modifier.align(Alignment.CenterVertically).weight(1f),
                    color = Color(0xFF92938F),
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                TextButton(onClick = onNext) {
                    Text("NEXT ⏭", color = Color(0xFFB8B6B0), fontSize = 9.sp, letterSpacing = 0.8.sp)
                }
            }
        } else {
            TextButton(
                onClick = onOpenLibrary,
                modifier = Modifier.fillMaxWidth().height(46.dp)
                    .background(accent, RoundedCornerShape(4.dp)),
                shape = RoundedCornerShape(4.dp)
            ) {
                Text(
                    "OPEN MUSIC LIBRARY",
                    color = Color(0xFF101113),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.1.sp
                )
            }
        }
    }
}

@Composable
private fun CassetteReel(rotation: Float, accent: Color) {
    Canvas(Modifier.size(64.dp)) {
        val radius = size.minDimension * 0.47f
        drawCircle(Color(0xFFBFC1BE), radius)
        drawCircle(Color(0xFF45494A), radius * 0.84f)
        drawCircle(Color(0xFF171A1B), radius * 0.67f)
        rotate(rotation, center) {
            repeat(3) { index ->
                rotate(index * 120f, center) {
                    drawLine(
                        color = Color(0xFFD8D8D0),
                        start = Offset(center.x, center.y - radius * 0.12f),
                        end = Offset(center.x, center.y - radius * 0.60f),
                        strokeWidth = radius * 0.12f
                    )
                }
            }
        }
        drawCircle(Color(0xFFBFC1BE), radius * 0.20f)
        drawCircle(accent.copy(alpha = 0.85f), radius * 0.09f)
        drawCircle(Color.White.copy(alpha = 0.45f), radius, style = Stroke(width = 1.dp.toPx()))
    }
}

@Composable
private fun DeckKey(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    accent: Color = Color(0xFFB7B9B6)
) {
    TextButton(
        onClick = onClick,
        modifier = modifier
            .height(38.dp)
            .shadow(3.dp, RoundedCornerShape(5.dp))
            .background(
                Brush.verticalGradient(listOf(Color(0xFFE0E0DA), Color(0xFF9B9D9A))),
                RoundedCornerShape(5.dp)
            )
            .border(1.dp, Color.White.copy(alpha = 0.48f), RoundedCornerShape(5.dp)),
        shape = RoundedCornerShape(5.dp)
    ) {
        Text(
            label,
            color = Color(0xFF17191A),
            fontSize = 8.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.4.sp,
            maxLines = 1
        )
    }
}
