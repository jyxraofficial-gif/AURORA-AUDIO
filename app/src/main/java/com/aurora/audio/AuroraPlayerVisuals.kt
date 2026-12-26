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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.consume
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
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
    levels: State<FloatArray>,
    visualizerEnabled: Boolean,
    visualizerMode: String = "BARS",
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

        if (visualizerEnabled) {
            AuroraLiveVisualizer(
                levels = levels,
                mode = visualizerMode,
                accentColor = accentColor,
                secondaryColor = secondaryColor,
                tertiaryColor = tertiaryColor,
                modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
fun AuroraLiveVisualizer(
    levels: State<FloatArray>,
    mode: String = "BARS",
    modifier: Modifier = Modifier,
    accentColor: Color = Color(0xFF8DAEFF),
    secondaryColor: Color = Color(0xFF65DCEB),
    tertiaryColor: Color = Color(0xFFB6A0FF)
) {
    val phaseValue = if (mode == "LIQUID" || mode == "RIPPLE") {
        val liquidMotion = rememberInfiniteTransition(label = "aurora_liquid_motion")
        liquidMotion.animateFloat(
            initialValue = 0f,
            targetValue = (Math.PI * 2.0).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 7200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "aurora_liquid_phase"
        ).value
    } else 0f

    Canvas(modifier) {
        val currentLevels = levels.value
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
        fun tint(index: Int, alpha: Float): Color {
            val progress = index.toFloat() / (count - 1)
            return when {
                progress < 0.5f -> androidx.compose.ui.graphics.lerp(
                    accentColor, secondaryColor, progress * 2f
                ).copy(alpha = alpha)
                else -> androidx.compose.ui.graphics.lerp(
                    secondaryColor, tertiaryColor, (progress - 0.5f) * 2f
                ).copy(alpha = alpha)
            }
        }

        when (mode) {
            "LIQUID" -> {
                val mid = size.height * 0.58f
                val phase = phaseValue.toDouble()
                // Slow, overlapping ripples add motion without a harsh pulsing effect.
                for (ring in 0..3) {
                    val cycle = ((phaseValue / (Math.PI * 2.0).toFloat()) + ring * 0.25f) % 1f
                    val radius = size.minDimension * (0.13f + cycle * 0.48f)
                    drawCircle(
                        brush = Brush.sweepGradient(
                            listOf(
                                Color.Transparent,
                                secondaryColor.copy(alpha = (1f - cycle) * 0.24f),
                                Color.White.copy(alpha = (1f - cycle) * 0.34f),
                                tertiaryColor.copy(alpha = (1f - cycle) * 0.22f),
                                Color.Transparent
                            ),
                            center = center
                        ),
                        radius = radius,
                        center = center,
                        style = Stroke(width = 1.1f + (1f - cycle) * 1.5f)
                    )
                }
                for (layer in 0..2) {
                    val points = ArrayList<Offset>(count)
                    val amplitudeBase = size.height * (0.025f + layer * 0.012f)
                    for (index in 0 until count) {
                        val x = index.toFloat() / (count - 1) * size.width
                        val energy = energyAt(index)
                        val audioLift = size.height * energy * (0.075f + layer * 0.022f)
                        val angle = (x / size.width.coerceAtLeast(1f) * Math.PI * 2.15) +
                            phase * (if (layer == 0) 0.78 else 0.58) + layer * 1.32
                        val secondaryWave = kotlin.math.sin(angle * 0.48 + layer).toFloat() *
                            size.height * 0.018f
                        val y = mid + kotlin.math.sin(angle).toFloat() *
                            (amplitudeBase + audioLift) + secondaryWave -
                            energy * size.height * 0.045f
                        points.add(Offset(x, y))
                    }
                    val wave = androidx.compose.ui.graphics.Path().apply {
                        moveTo(points.first().x, points.first().y)
                        for (index in 1 until points.size) {
                            val previous = points[index - 1]
                            val current = points[index]
                            val middleX = (previous.x + current.x) / 2f
                            val middleY = (previous.y + current.y) / 2f
                            quadraticTo(previous.x, previous.y, middleX, middleY)
                        }
                        lineTo(points.last().x, points.last().y)
                        lineTo(size.width, size.height)
                        lineTo(0f, size.height)
                        close()
                    }
                    val colour = when (layer) {
                        0 -> accentColor
                        1 -> secondaryColor
                        else -> tertiaryColor
                    }
                    drawPath(
                        wave,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                colour.copy(alpha = 0.28f - layer * 0.035f),
                                secondaryColor.copy(alpha = 0.15f - layer * 0.018f),
                                tertiaryColor.copy(alpha = 0.09f - layer * 0.012f),
                                Color(0xFF07101F).copy(alpha = 0.015f)
                            ),
                            startY = mid - size.height * 0.25f,
                            endY = size.height
                        )
                    )
                    val highlight = androidx.compose.ui.graphics.Path().apply {
                        moveTo(points.first().x, points.first().y)
                        for (index in 1 until points.size) {
                            val previous = points[index - 1]
                            val current = points[index]
                            quadraticTo(
                                previous.x, previous.y,
                                (previous.x + current.x) / 2f,
                                (previous.y + current.y) / 2f
                            )
                        }
                    }
                    drawPath(
                        highlight,
                        brush = Brush.horizontalGradient(
                            listOf(
                                Color.Transparent,
                                colour.copy(alpha = 0.32f),
                                Color.White.copy(alpha = if (layer == 0) 0.48f else 0.20f),
                                secondaryColor.copy(alpha = 0.30f),
                                Color.Transparent
                            )
                        ),
                        style = Stroke(width = if (layer == 0) 1.7f else 1.0f,
                            cap = StrokeCap.Round)
                    )
                }
                // A restrained glass sheen sits above the liquid layers.
                drawLine(
                    brush = Brush.horizontalGradient(
                        listOf(Color.Transparent, secondaryColor.copy(alpha = 0.32f),
                            Color.White.copy(alpha = 0.54f), tertiaryColor.copy(alpha = 0.30f),
                            Color.Transparent)
                    ),
                    start = Offset(0f, mid),
                    end = Offset(size.width, mid),
                    strokeWidth = 1.1f
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color.White.copy(alpha = 0.055f), Color.Transparent),
                        center = Offset(size.width * 0.52f, size.height * 0.54f),
                        radius = size.minDimension * 0.62f
                    ),
                    radius = size.minDimension * 0.62f,
                    center = Offset(size.width * 0.52f, size.height * 0.54f)
                )
            }
            "RIPPLE" -> {
                // Walkman-inspired dotted sound waves. The rings expand and fade,
                // while their brightness and reach respond to the live FFT signal.
                var totalEnergy = 0f
                if (currentLevels.isNotEmpty()) {
                    for (value in currentLevels) totalEnergy += value.coerceIn(0f, 1f)
                    totalEnergy /= currentLevels.size
                }
                val audioEnergy = kotlin.math.sqrt(totalEnergy).coerceIn(0f, 1f)
                val phase = (phaseValue / (Math.PI * 2.0).toFloat()).coerceIn(0f, 1f)
                val rippleCenter = Offset(size.width * 0.5f, size.height * 0.52f)
                val maxRadius = size.minDimension * (0.43f + audioEnergy * 0.08f)

                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(
                            accentColor.copy(alpha = 0.12f + audioEnergy * 0.12f),
                            secondaryColor.copy(alpha = 0.055f),
                            Color.Transparent
                        ),
                        center = rippleCenter,
                        radius = maxRadius
                    ),
                    radius = maxRadius,
                    center = rippleCenter
                )

                for (ring in 0..2) {
                    val progress = (phase + ring / 3f) % 1f
                    val radius = size.minDimension * (0.07f + progress * 0.53f) *
                        (0.92f + audioEnergy * 0.12f)
                    val fade = (1f - progress) * (0.24f + audioEnergy * 0.76f)
                    val dotCount = 48
                    val dotRadius = (size.minDimension * 0.0032f +
                        audioEnergy * size.minDimension * 0.0014f).coerceAtLeast(1.1f)

                    for (dot in 0 until dotCount) {
                        val angle = (dot.toDouble() / dotCount * Math.PI * 2.0) -
                            Math.PI / 2.0
                        val modulation = 0.82f + 0.18f *
                            kotlin.math.sin(angle * 3.0 + ring * 0.8 + phase * 6.0).toFloat()
                        val x = rippleCenter.x + kotlin.math.cos(angle).toFloat() * radius
                        val y = rippleCenter.y + kotlin.math.sin(angle).toFloat() * radius
                        val dotColor = when (ring) {
                            0 -> accentColor
                            1 -> secondaryColor
                            else -> tertiaryColor
                        }
                        val alpha = (fade * modulation).coerceIn(0f, 0.82f)
                        drawCircle(
                            color = dotColor.copy(alpha = alpha * 0.22f),
                            radius = dotRadius * 2.6f,
                            center = Offset(x, y)
                        )
                        drawCircle(
                            color = dotColor.copy(alpha = alpha),
                            radius = dotRadius * modulation,
                            center = Offset(x, y)
                        )
                    }
                }

                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color.White.copy(alpha = 0.22f + audioEnergy * 0.22f),
                            accentColor.copy(alpha = 0.12f), Color.Transparent),
                        center = rippleCenter,
                        radius = size.minDimension * 0.12f
                    ),
                    radius = size.minDimension * 0.12f,
                    center = rippleCenter
                )
            }
            "WAVE" -> {
                val mid = size.height * 0.5f
                drawLine(
                    Color.White.copy(alpha = 0.14f),
                    Offset(0f, mid), Offset(size.width, mid), 1f
                )
                val upperPoints = ArrayList<Offset>(count)
                val lowerPoints = ArrayList<Offset>(count)
                for (index in 0 until count) {
                    val x = index.toFloat() / (count - 1) * size.width
                    val amplitude = size.height * (0.025f + energyAt(index) * 0.40f)
                    upperPoints.add(Offset(x, mid - amplitude))
                    lowerPoints.add(Offset(x, mid + amplitude))
                }
                fun smoothPath(points: List<Offset>) =
                    androidx.compose.ui.graphics.Path().apply {
                        moveTo(points.first().x, points.first().y)
                        for (index in 1 until points.size) {
                            val previous = points[index - 1]
                            val current = points[index]
                            quadraticTo(
                                previous.x, previous.y,
                                (previous.x + current.x) / 2f,
                                (previous.y + current.y) / 2f
                            )
                        }
                        lineTo(points.last().x, points.last().y)
                    }
                val upper = smoothPath(upperPoints)
                val lower = smoothPath(lowerPoints)
                drawPath(upper, secondaryColor.copy(alpha = 0.18f),
                    style = Stroke(width = 12f, cap = StrokeCap.Round))
                drawPath(lower, tertiaryColor.copy(alpha = 0.15f),
                    style = Stroke(width = 12f, cap = StrokeCap.Round))
                drawPath(upper, Brush.horizontalGradient(
                    listOf(accentColor, secondaryColor, tertiaryColor)),
                    style = Stroke(width = 2.6f, cap = StrokeCap.Round))
                drawPath(lower, Brush.horizontalGradient(
                    listOf(tertiaryColor, secondaryColor, accentColor)),
                    style = Stroke(width = 2.6f, cap = StrokeCap.Round))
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
                    drawLine(tint(index, 0.24f), start, finish,
                        strokeWidth = 8f, cap = StrokeCap.Round)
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
                    // Default Bars sensitivity is 1.45; this only affects the
                    // spectrum display, never volume or EQ gain.
                    val energy = (energyAt(index) * 1.45f).coerceIn(0f, 1f)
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
    levels: State<FloatArray>,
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
