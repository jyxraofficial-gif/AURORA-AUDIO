package com.aurora.audio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue

/**
 * Compact Walkman seek rail translated to Compose from OpenWalkman's transport layout.
 * The original is in ExelecAKL/OpenWalkman (MIT); see licenses/OpenWalkman-MIT.txt.
 */
@Composable
fun OpenWalkmanSeekTimeline(
    positionFraction: Float,
    elapsedLabel: String,
    queueLabel: String,
    durationLabel: String,
    accent: Color,
    muted: Color,
    onProgressChange: (Float) -> Unit,
    onDraggingChange: (Boolean) -> Unit,
    onSeek: (Float) -> Unit,
    onQueueClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(positionFraction.coerceIn(0f, 1f)) }
    val progress = if (dragging) dragFraction else positionFraction.coerceIn(0f, 1f)
    val latestOnProgressChange by rememberUpdatedState(onProgressChange)
    val latestOnDraggingChange by rememberUpdatedState(onDraggingChange)
    val latestOnSeek by rememberUpdatedState(onSeek)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(elapsedLabel, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            Text(queueLabel, color = muted, fontSize = 10.sp, letterSpacing = 0.5.sp,
                modifier = Modifier.clickable(onClick = onQueueClick))
            Spacer(Modifier.weight(1f))
            Text(durationLabel, color = Color.White.copy(alpha = 0.82f), fontSize = 11.sp)
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(30.dp)
                .pointerInput(Unit) {
                    detectTapGestures { point ->
                        val fraction = (point.x / size.width.toFloat()).coerceIn(0f, 1f)
                        dragFraction = fraction
                        latestOnProgressChange(fraction)
                        latestOnSeek(fraction)
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { point ->
                            dragging = true
                            latestOnDraggingChange(true)
                            dragFraction = (point.x / size.width.toFloat()).coerceIn(0f, 1f)
                            latestOnProgressChange(dragFraction)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            dragFraction = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                            latestOnProgressChange(dragFraction)
                        },
                        onDragEnd = {
                            dragging = false
                            latestOnDraggingChange(false)
                            latestOnSeek(dragFraction)
                        },
                        onDragCancel = {
                            dragging = false
                            latestOnDraggingChange(false)
                        }
                    )
                }
        ) {
            val centerY = size.height / 2f
            val left = 0f
            val right = size.width
            drawLine(
                color = muted.copy(alpha = 0.36f),
                start = Offset(left, centerY),
                end = Offset(right, centerY),
                strokeWidth = 2.dp.toPx()
            )
            val thumbX = left + (right - left) * progress
            if (progress > 0f) {
                drawLine(
                    color = accent,
                    start = Offset(left, centerY),
                    end = Offset(thumbX, centerY),
                    strokeWidth = 2.dp.toPx()
                )
            }
            drawCircle(
                color = accent.copy(alpha = 0.18f),
                radius = 9.dp.toPx(),
                center = Offset(thumbX, centerY)
            )
            drawCircle(
                color = accent,
                radius = 4.dp.toPx(),
                center = Offset(thumbX, centerY)
            )
        }
    }
}
