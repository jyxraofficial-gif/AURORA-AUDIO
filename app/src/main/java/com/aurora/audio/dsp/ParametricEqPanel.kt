package com.aurora.audio.dsp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlin.math.exp
import kotlin.math.ln

private val peqDefaults = listOf(80f, 250f, 1000f, 4000f, 10000f)

@Composable
fun ParametricEqPanel(
    settings: AuroraDspSettings,
    preferences: android.content.SharedPreferences,
    accentColor: Color
) {
    var enabled by remember(preferences) { mutableStateOf(preferences.getBoolean("parametric_eq_enabled", false)) }
    var bands by remember(preferences) {
        mutableStateOf(List(5) { index ->
            ParametricEqBand(
                preferences.getBoolean("peq_${index}_enabled", index == 0),
                preferences.getFloat("peq_${index}_frequency", peqDefaults[index]).coerceIn(20f, 20000f),
                preferences.getFloat("peq_${index}_gain", 0f).coerceIn(-12f, 12f),
                preferences.getFloat("peq_${index}_q", 1f).coerceIn(0.3f, 6f)
            )
        })
    }

    fun publish(nextEnabled: Boolean = enabled, nextBands: List<ParametricEqBand> = bands) {
        settings.update { it.copy(parametricEqEnabled = nextEnabled, parametricEqBands = nextBands) }
    }

    LaunchedEffect(Unit) { publish() }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text("5-BAND PARAMETRIC EQ", color = accentColor, style = MaterialTheme.typography.titleMedium)
                Text("Adjust centre frequency, gain and Q independently.", color = Color(0xFF9BA8C7), style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = enabled, onCheckedChange = {
                enabled = it
                publish(nextEnabled = it)
                preferences.edit().putBoolean("parametric_eq_enabled", it).apply()
            })
        }
        bands.forEachIndexed { index, band ->
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("BAND ${index + 1} · ${band.frequencyHz.toInt()} Hz", color = Color.White)
                    Switch(checked = band.enabled, enabled = enabled, onCheckedChange = { value ->
                        val updated = bands.toMutableList().also { it[index] = band.copy(enabled = value) }
                        bands = updated
                        publish(nextBands = updated)
                        preferences.edit().putBoolean("peq_${index}_enabled", value).apply()
                    })
                }
                Text("GAIN · %.1f dB".format(band.gainDb), color = accentColor, style = MaterialTheme.typography.labelSmall)
                Slider(value = band.gainDb, onValueChange = { value ->
                    val updated = bands.toMutableList().also { it[index] = band.copy(gainDb = value) }
                    bands = updated
                    publish(nextBands = updated)
                }, onValueChangeFinished = { preferences.edit().putFloat("peq_${index}_gain", bands[index].gainDb).apply() }, valueRange = -12f..12f, enabled = enabled && band.enabled)
                Text("FREQUENCY · ${band.frequencyHz.toInt()} Hz", color = Color(0xFFB4BBC7), style = MaterialTheme.typography.labelSmall)
                Slider(value = (ln(band.frequencyHz / 20f) / ln(1000f)).coerceIn(0f, 1f), onValueChange = { value ->
                    val hz = (20f * exp(value * ln(1000f))).coerceIn(20f, 20000f)
                    val updated = bands.toMutableList().also { it[index] = band.copy(frequencyHz = hz) }
                    bands = updated
                    publish(nextBands = updated)
                }, onValueChangeFinished = { preferences.edit().putFloat("peq_${index}_frequency", bands[index].frequencyHz).apply() }, enabled = enabled && band.enabled)
                Text("Q · %.2f".format(band.q), color = Color(0xFFB4BBC7), style = MaterialTheme.typography.labelSmall)
                Slider(value = band.q, onValueChange = { value ->
                    val updated = bands.toMutableList().also { it[index] = band.copy(q = value) }
                    bands = updated
                    publish(nextBands = updated)
                }, onValueChangeFinished = { preferences.edit().putFloat("peq_${index}_q", bands[index].q).apply() }, valueRange = 0.3f..6f, enabled = enabled && band.enabled)
            }
        }
    }
}

@Composable
fun DspDiagnosticsPanel(diagnostics: DspAudioDiagnostics, accentColor: Color) {
    var snapshot by remember { mutableStateOf(diagnostics.snapshot()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(diagnostics, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                snapshot = diagnostics.snapshot()
                delay(750)
            }
        }
    }
    fun dbfs(value: Float): String =
        if (value > 0f && value.isFinite()) "%.1f dBFS".format(20.0 * kotlin.math.log10(value.toDouble()))
        else "−∞ dBFS"

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("DSP SIGNAL DIAGNOSTICS", color = accentColor, style = MaterialTheme.typography.titleMedium)
        Text("LIVE BLOCK · PEAK ${dbfs(snapshot.lastBlockPeakLevel)} · RMS ${dbfs(snapshot.lastBlockRmsLevel)}", color = Color.White, style = MaterialTheme.typography.bodySmall)
        Text("SESSION · MAX PEAK ${dbfs(snapshot.peakLevel)} · AVG RMS ${dbfs(snapshot.rmsLevel)}", color = Color(0xFFB4BBC7), style = MaterialTheme.typography.bodySmall)
        Text(
            "${snapshot.samplesProcessed} samples analysed · ${snapshot.lastBlockOverRangeSamples} over-range in latest block · ${snapshot.lastBlockNonFiniteSamples} invalid",
            color = Color(0xFF9BA8C7),
            style = MaterialTheme.typography.bodySmall
        )
        Text(
            "Pre-limiter DSP signal monitor. Over-range counts are measured before limiting; this is not a DAC-output meter.",
            color = Color(0xFF78849A),
            style = MaterialTheme.typography.labelSmall
        )
    }
}
