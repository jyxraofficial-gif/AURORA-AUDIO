package com.aurora.audio.dsp

import android.content.SharedPreferences
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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

enum class PhaseLinearizerType(val label: String, val cornerHz: Double, val stages: Int) {
    A_LOW("A · Low", 32.0, 1),
    A_STANDARD("A · Standard", 64.0, 1),
    A_HIGH("A · High", 108.0, 1),
    B_LOW("B · Low", 32.0, 2),
    B_STANDARD("B · Standard", 64.0, 2),
    B_HIGH("B · High", 108.0, 2)
}

enum class VinylCharacterMode(val label: String) {
    STANDARD("Standard"),
    ARM_RESONANCE("Arm resonance"),
    TURNTABLE("Turntable"),
    SURFACE_NOISE("Surface noise")
}

/** Compose-native adaptation of selected OpenWalkman sound-adjustment DSP ideas. */
internal class WalkmanSoundAdjustments(sampleRate: Int, channelCount: Int) {
    private val rate = sampleRate.coerceAtLeast(8_000).toDouble()
    private val channels = channelCount.coerceAtLeast(1)
    private val phaseState = Array(2) { DoubleArray(channels) }
    private val bass = DoubleArray(channels)
    private val slow = DoubleArray(channels)
    private val vinylGate = DoubleArray(channels)
    private val pink = Array(channels) { DoubleArray(3) }
    private val noise = IntArray(channels) { 0x51A7C0DE xor (it * 0x1F123BB5) }
    private val lowPassCoefficient = coefficient(130.0)
    private val subCoefficient = coefficient(38.0)
    private val mixSlew = (1.0 / (0.012 * rate * channels)).toFloat().coerceAtMost(1f)
    private var phaseType = PhaseLinearizerType.A_STANDARD
    private var phaseA = phaseCoefficient(phaseType)
    private var wetMix = 0f

    private fun coefficient(hz: Double) = 1.0 - kotlin.math.exp(-2.0 * Math.PI * hz / rate)
    private fun phaseCoefficient(type: PhaseLinearizerType): Double {
        val k = kotlin.math.tan(Math.PI * type.cornerHz / rate)
        return (1.0 - k) / (1.0 + k)
    }

    fun configure(type: PhaseLinearizerType) {
        if (type != phaseType) {
            phaseType = type
            phaseA = phaseCoefficient(type)
            phaseState.forEach { it.fill(0.0) }
        }
    }

    fun isTransitioning(): Boolean = wetMix > 0.0001f

    fun process(input: Float, channel: Int, config: DspConfig): Float {
        if (channel !in 0 until channels) return input
        val wantsWet = config.enabled && (config.phaseLinearizerEnabled || config.vinylCharacterEnabled)
        if (!wantsWet && wetMix <= 0.0001f) {
            wetMix = 0f
            return input
        }

        var value = input.toDouble()
        if (config.enabled && config.phaseLinearizerEnabled) {
            repeat(phaseType.stages) { stage ->
                val output = phaseA * value + phaseState[stage][channel]
                phaseState[stage][channel] = phaseA * output - value
                value = output
            }
        }

        if (config.enabled && config.vinylCharacterEnabled) {
            val x = value
            bass[channel] += lowPassCoefficient * (x - bass[channel])
            slow[channel] += subCoefficient * (x - slow[channel])
            val targetGate = if (kotlin.math.abs(x) > 0.0008) 1.0 else 0.0
            vinylGate[channel] += subCoefficient * (targetGate - vinylGate[channel])
            value = when (config.vinylCharacterMode) {
                VinylCharacterMode.STANDARD -> 0.975 * x + 0.055 * bass[channel]
                VinylCharacterMode.ARM_RESONANCE -> x + 0.18 * slow[channel]
                VinylCharacterMode.TURNTABLE -> x + 0.12 * (bass[channel] - slow[channel])
                VinylCharacterMode.SURFACE_NOISE -> {
                    noise[channel] = noise[channel] * 1_664_525 + 1_013_904_223
                    val white = noise[channel].toDouble() / Int.MAX_VALUE.toDouble()
                    pink[channel][0] = 0.997 * pink[channel][0] + white * 0.029
                    pink[channel][1] = 0.985 * pink[channel][1] + white * 0.032
                    pink[channel][2] = 0.950 * pink[channel][2] + white * 0.048
                    val pinkNoise = pink[channel][0] + pink[channel][1] + pink[channel][2]
                    0.98 * x + 0.04 * bass[channel] +
                        0.0014 * pinkNoise * vinylGate[channel]
                }
            }
            value /= 1.0 + 0.042 * value * value
        }

        val target = if (wantsWet) 1f else 0f
        wetMix += (target - wetMix).coerceIn(-mixSlew, mixSlew)
        return (input * (1f - wetMix) + value.toFloat() * wetMix)
            .takeIf { it.isFinite() } ?: 0f
    }
}

@Composable
fun WalkmanSoundAdjustmentPanel(
    settings: AuroraDspSettings,
    preferences: SharedPreferences,
    accentColor: Color
) {
    var phaseEnabled by remember(preferences) {
        mutableStateOf(preferences.getBoolean("phase_linearizer_enabled", false))
    }
    var phaseType by remember(preferences) {
        mutableStateOf(
            PhaseLinearizerType.values().firstOrNull {
                it.name == preferences.getString("phase_linearizer_type", PhaseLinearizerType.A_STANDARD.name)
            } ?: PhaseLinearizerType.A_STANDARD
        )
    }
    var vinylEnabled by remember(preferences) {
        mutableStateOf(preferences.getBoolean("vinyl_character_enabled", false))
    }
    var vinylMode by remember(preferences) {
        mutableStateOf(
            VinylCharacterMode.values().firstOrNull {
                it.name == preferences.getString("vinyl_character_mode", VinylCharacterMode.STANDARD.name)
            } ?: VinylCharacterMode.STANDARD
        )
    }

    fun publish() {
        settings.update {
            it.copy(
                phaseLinearizerEnabled = phaseEnabled,
                phaseLinearizerType = phaseType,
                vinylCharacterEnabled = vinylEnabled,
                vinylCharacterMode = vinylMode
            )
        }
    }
    LaunchedEffect(Unit) { publish() }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("WALKMAN SOUND ADJUSTMENTS", color = accentColor, style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text("Phase linearizer", color = Color.White)
                Text("Optional all-pass phase shaping; disabled by default.", color = Color(0xFF9BA8C7), style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = phaseEnabled, onCheckedChange = {
                phaseEnabled = it
                publish()
                preferences.edit().putBoolean("phase_linearizer_enabled", it).apply()
            })
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PhaseLinearizerType.values().forEach { type ->
                FilterChip(
                    selected = phaseType == type,
                    onClick = {
                        phaseType = type
                        publish()
                        preferences.edit().putString("phase_linearizer_type", type.name).apply()
                    },
                    label = { Text(type.label) }
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text("Vinyl character", color = Color.White)
                Text("Optional turntable-style tonal character and subtle surface texture.", color = Color(0xFF9BA8C7), style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = vinylEnabled, onCheckedChange = {
                vinylEnabled = it
                publish()
                preferences.edit().putBoolean("vinyl_character_enabled", it).apply()
            })
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            VinylCharacterMode.values().forEach { mode ->
                FilterChip(
                    selected = vinylMode == mode,
                    onClick = {
                        vinylMode = mode
                        publish()
                        preferences.edit().putString("vinyl_character_mode", mode.name).apply()
                    },
                    label = { Text(mode.label) }
                )
            }
        }
    }
}
