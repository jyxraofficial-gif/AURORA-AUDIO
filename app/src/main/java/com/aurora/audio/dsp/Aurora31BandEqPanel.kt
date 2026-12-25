package com.aurora.audio.dsp

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
fun Aurora31BandEqPanel(
    settings: AuroraDspSettings,
    preferences: SharedPreferences
) {
    val frequencies = listOf(
        "20", "25", "31.5", "40", "50", "63", "80", "100",
        "125", "160", "200", "250", "315", "400", "500",
        "630", "800", "1k", "1.25k", "1.6k", "2k",
        "2.5k", "3.15k", "4k", "5k", "6.3k",
        "8k", "10k", "12.5k", "16k", "20k"
    )

    var engineEnabled by remember {
        mutableStateOf(preferences.getBoolean("dsp_enabled", true))
    }
    var eqEnabled by remember {
        mutableStateOf(preferences.getBoolean("dsp_eq_enabled", false))
    }
    var preamp by remember {
        mutableFloatStateOf(preferences.getFloat("dsp_preamp", 0f))
    }
    var gains by remember {
        mutableStateOf(
            preferences.getString("dsp_bands", null)
                ?.split(",")
                ?.mapNotNull { it.toFloatOrNull() }
                ?.takeIf { it.size == 31 }
                ?: List(31) { 0f }
        )
    }

    LaunchedEffect(Unit) {
        settings.update {
            it.copy(
                enabled = engineEnabled,
                graphicEqEnabled = eqEnabled,
                preampDb = preamp,
                bandGainsDb = gains
            )
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Text("AURORA 31-BAND EQ", color = Color(0xFF55C8FF))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("DSP ENGINE", color = Color.White)
            Switch(
                checked = engineEnabled,
                onCheckedChange = {
                    engineEnabled = it
                    settings.update { config -> config.copy(enabled = it) }
                    preferences.edit().putBoolean("dsp_enabled", it).apply()
                }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("31-BAND EQUALIZER", color = Color.White)
            Switch(
                checked = eqEnabled,
                enabled = engineEnabled,
                onCheckedChange = {
                    eqEnabled = it
                    settings.update { config ->
                        config.copy(graphicEqEnabled = it)
                    }
                    preferences.edit().putBoolean("dsp_eq_enabled", it).apply()
                }
            )
        }

        Text("PREAMP: %.1f dB".format(preamp), color = Color.White)

        Slider(
            value = preamp,
            onValueChange = {
                preamp = it
                settings.setPreamp(it)
            },
            onValueChangeFinished = {
                preferences.edit().putFloat("dsp_preamp", preamp).apply()
            },
            valueRange = -24f..12f,
            enabled = engineEnabled
        )

        Text("FREQUENCY BANDS", color = Color(0xFF55C8FF))

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .height(280.dp)
        ) {
            itemsIndexed(gains) { index, level ->
                Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("${frequencies[index]} Hz", color = Color.White)
                        Text("%.1f dB".format(level), color = Color(0xFF55C8FF))
                    }

                    Slider(
                        value = level,
                        onValueChange = { value ->
                            val updated = gains.toMutableList()
                            updated[index] = value
                            gains = updated

                            settings.setBandGain(index, value)
                        },
                        onValueChangeFinished = {
                            preferences.edit()
                                .putString("dsp_bands", gains.joinToString(","))
                                .apply()
                        },
                        valueRange = -12f..12f,
                        enabled = engineEnabled && eqEnabled
                    )
                }
            }
        }

        TextButton(
            onClick = {
                preamp = 0f
                gains = List(31) { 0f }
                settings.resetEqualizer()
                settings.update {
                    it.copy(
                        enabled = engineEnabled,
                        graphicEqEnabled = eqEnabled
                    )
                }
                preferences.edit()
                    .putFloat("dsp_preamp", 0f)
                    .putString("dsp_bands", gains.joinToString(","))
                    .apply()
            }
        ) {
            Text("RESET CUSTOM EQ", color = Color(0xFF55C8FF))
        }
    }
}
