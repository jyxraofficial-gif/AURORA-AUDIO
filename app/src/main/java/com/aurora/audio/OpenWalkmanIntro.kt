package com.aurora.audio

import app.wm.nativeplayer.R
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Android/Compose adaptation of OpenWalkman's original launch sequence:
 * OLED-black hold, 2.25s logo ease-in, white pulse, then gold reveal pulse.
 * The playback/service tree is composed underneath and is not replaced.
 */
@Composable
internal fun OpenWalkmanIntro(onFinished: () -> Unit) {
    val logoAlpha = remember { Animatable(0f) }
    val pulseProgress = remember { Animatable(0f) }
    val overlayAlpha = remember { Animatable(1f) }
    var pulseStage by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        delay(1_200L)
        logoAlpha.animateTo(1f, tween(2_250, easing = FastOutSlowInEasing))
        pulseStage = 1
        pulseProgress.snapTo(0f)
        pulseProgress.animateTo(1f, tween(1_480, easing = LinearEasing))
        pulseStage = 2
        pulseProgress.snapTo(0f)
        pulseProgress.animateTo(1f, tween(1_280, easing = LinearEasing))
        overlayAlpha.animateTo(0f, tween(240, easing = LinearEasing))
        onFinished()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .graphicsLayer(alpha = overlayAlpha.value),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            if (pulseStage > 0) {
                val pitch = min(size.width, size.height) / 45f
                val maxRadius = hypot(size.width, size.height) * 0.54f
                val progress = pulseProgress.value.coerceIn(0f, 1f)
                val waveRadius = maxRadius * (1f - (1f - progress) * (1f - progress) * (1f - progress))
                val crestWidth = max(pitch * 3.4f, maxRadius * 0.095f)
                val fade = (1f - progress * 0.58f).coerceIn(0f, 1f)
                val color = if (pulseStage == 1) Color.White else Color(0xFFF5CE79)
                val xCount = (size.width / pitch).toInt().coerceAtLeast(1)
                val yCount = (size.height / pitch).toInt().coerceAtLeast(1)
                for (y in 0..yCount) {
                    val cy = (y + 0.5f) * pitch
                    for (x in 0..xCount) {
                        val cx = (x + 0.5f) * pitch
                        val dx = cx - size.width / 2f
                        val dy = cy - size.height / 2f
                        val distance = hypot(dx, dy)
                        val band = (1f - abs(distance - waveRadius) / crestWidth).coerceIn(0f, 1f)
                        if (band > 0.015f) {
                            drawCircle(
                                color = color,
                                radius = pitch * (0.12f + 0.35f * band),
                                center = androidx.compose.ui.geometry.Offset(cx, cy),
                                alpha = band * fade
                            )
                        }
                    }
                }
            }
        }
        Image(
            painter = painterResource(R.drawable.openwalkman_header),
            contentDescription = "OpenWalkman",
            modifier = Modifier
                .fillMaxWidth(0.78f)
                .aspectRatio(864f / 151f)
                .graphicsLayer(alpha = logoAlpha.value)
        )
    }
}
