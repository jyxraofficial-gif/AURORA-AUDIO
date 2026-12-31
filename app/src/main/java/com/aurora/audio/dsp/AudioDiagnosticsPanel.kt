package com.aurora.audio.dsp

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun AudioDiagnosticsPanel(isPlaying: Boolean, accentColor: Color, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val diagnostics = AuroraDspRuntime.diagnostics
    val fft = remember { DspSpectrumAnalyzer() }
    val samples = remember { FloatArray(1024) }
    var snapshot by remember { mutableStateOf(diagnostics.snapshot()) }
    var bars by remember { mutableStateOf(FloatArray(24)) }
    val outputs = remember(context) { getAvailableOutputs(context) }
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(isPlaying, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshot = diagnostics.snapshot()
            while (isPlaying) {
                delay(100)
                val latest = diagnostics.snapshot()
                snapshot = latest
                if (latest.sampleRateHz > 0 && diagnostics.copySpectrumWindow(samples) > 0) {
                    bars = withContext(Dispatchers.Default) { fft.analyze(samples, latest.sampleRateHz) }
                }
            }
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("SIGNAL DIAGNOSTICS", color = accentColor, style = MaterialTheme.typography.titleMedium)
                Text(if (isPlaying) "Live · 10 updates/second" else "Paused · last readings retained",
                    color = Color.Gray, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { diagnostics.reset(); snapshot = diagnostics.snapshot(); bars = FloatArray(24) }) {
                Text("RESET", color = accentColor)
            }
        }
        DiagnosticCard("FREQUENCY SPECTRUM · FFT", accentColor) {
            Canvas(Modifier.fillMaxWidth().height(76.dp)) {
                val gap = 3.dp.toPx()
                val width = (size.width - gap * (bars.size - 1)) / bars.size
                bars.forEachIndexed { i, level ->
                    val safeLevel = diagnosticProgressLevel(level)
                    val h = size.height * safeLevel
                    drawRoundRect(accentColor.copy(alpha = 0.4f + 0.6f * safeLevel),
                        topLeft = androidx.compose.ui.geometry.Offset(i * (width + gap), size.height - h),
                        size = androidx.compose.ui.geometry.Size(width, h.coerceAtLeast(2.dp.toPx())),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
                }
            }
            Text("35 Hz–16 kHz · mono mix · 1,024-point window", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
        }
        DiagnosticCard("STEREO LEVELS · PRE-LIMITER", accentColor) {
            Meter("LEFT", snapshot.leftPeakLevel, snapshot.leftRmsLevel, accentColor)
            Meter("RIGHT", snapshot.rightPeakLevel, snapshot.rightRmsLevel, accentColor)
        }
        DiagnosticCard("SIGNAL HEALTH", accentColor) {
            Metric("Samples processed", snapshot.samplesProcessed.toString())
            Metric("Session peak / RMS", "%.3f / %.3f".format(snapshot.peakLevel, snapshot.rmsLevel))
            Metric("Over-range samples", snapshot.overRangeSamples.toString())
            Metric("Invalid samples", snapshot.nonFiniteSamples.toString())
            Metric("Latest post-limiter peak", "%.3f".format(snapshot.postDspPeakLevel))
            Metric("Session max post-limiter peak", "%.3f".format(snapshot.postDspMaxPeakLevel))
            Text("Measured inside Aurora's PCM processor, not at the DAC/headphones.", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
        }
        DiagnosticCard("DSP INPUT FORMAT", accentColor) {
            Metric("Sample rate", if (snapshot.sampleRateHz > 0) "${snapshot.sampleRateHz} Hz" else "Waiting for audio")
            Metric("PCM encoding", snapshot.pcmEncoding)
            Metric("Channels", snapshot.channelCount.toString())
        }
        DiagnosticCard("ANDROID OUTPUT DEVICES AVAILABLE", accentColor) {
            if (outputs.isEmpty()) Text("No output devices reported.", color = Color.Gray)
            outputs.forEach { Text(it, color = Color.White, style = MaterialTheme.typography.bodySmall) }
            Text("Available devices are not necessarily the active route. The physical DAC output is not measurable here.",
                color = Color.Gray, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable private fun DiagnosticCard(title: String, accent: Color, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color(0xFF17191C), RoundedCornerShape(13.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(title, color = accent, style = MaterialTheme.typography.labelMedium)
        content()
    }
}
@Composable private fun Metric(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
        Text(value, color = Color.White, style = MaterialTheme.typography.bodySmall)
    }
}
@Composable private fun Meter(label: String, peak: Float, rms: Float, accent: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = accent, modifier = Modifier.width(54.dp), style = MaterialTheme.typography.labelSmall)
        Column(Modifier.weight(1f)) {
            LinearProgressIndicator(progress = { diagnosticProgressLevel(peak) }, modifier = Modifier.fillMaxWidth().height(5.dp),
                color = accent, trackColor = Color.DarkGray)
            Spacer(Modifier.height(3.dp))
            LinearProgressIndicator(progress = { diagnosticProgressLevel(rms) }, modifier = Modifier.fillMaxWidth().height(3.dp),
                color = accent.copy(alpha = 0.55f), trackColor = Color.DarkGray)
        }
        Text("%.2f".format(peak), color = Color.White, modifier = Modifier.padding(start = 8.dp),
            style = MaterialTheme.typography.labelSmall)
    }
}

internal fun diagnosticProgressLevel(value: Float): Float =
    if (value.isFinite()) value.coerceIn(0f, 1f) else 0f

private fun getAvailableOutputs(context: Context): List<String> {
    val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return emptyList()
    return runCatching {
        manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { d ->
            val kind = when (d.type) {
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired headphones"
                AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired headset"
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP"
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth SCO"
                AudioDeviceInfo.TYPE_USB_DEVICE -> "USB audio"
                AudioDeviceInfo.TYPE_USB_HEADSET -> "USB headset"
                AudioDeviceInfo.TYPE_HDMI -> "HDMI"
                else -> "Audio output"
            }
            val name = d.productName.toString().takeIf { it.isNotBlank() }
            if (name == null) kind else "$kind · $name"
        }.distinct()
    }.getOrDefault(emptyList())
}