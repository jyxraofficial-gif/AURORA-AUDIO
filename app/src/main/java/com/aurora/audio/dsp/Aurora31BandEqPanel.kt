package com.aurora.audio.dsp

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

private data class SavedEqPreset(
    val name: String,
    val preampDb: Float,
    val gainsDb: List<Float>
)

private fun builtInEqPresets(): List<SavedEqPreset> {
    fun curve(vararg points: Pair<Int, Float>): List<Float> {
        val values = MutableList(31) { 0f }
        points.forEach { (index, gain) ->
            if (index in values.indices) values[index] = gain
        }
        return values
    }

    return listOf(
        SavedEqPreset("Flat", 0f, List(31) { 0f }),
        SavedEqPreset("Bass", -2f, curve(0 to 5f, 1 to 5f, 2 to 4.5f, 3 to 4f, 4 to 3.5f, 5 to 3f, 6 to 2.5f, 7 to 2f, 22 to 1f, 23 to 1.5f)),
        SavedEqPreset("Vocal", 0f, curve(4 to -1f, 7 to -1f, 12 to 1f, 15 to 2.5f, 18 to 3f, 20 to 2.5f, 22 to 1f, 26 to -1f)),
        SavedEqPreset("Treble", -1f, curve(0 to -1f, 1 to -1f, 12 to 1f, 18 to 1.5f, 22 to 2f, 24 to 3f, 26 to 3.5f, 28 to 3f, 30 to 2f)),
        SavedEqPreset("Rock", -2f, curve(0 to 4f, 2 to 3f, 6 to 1.5f, 10 to -1f, 14 to -1.5f, 18 to 1f, 22 to 2.5f, 26 to 3f, 29 to 3f)),
        SavedEqPreset("Electronic", -3f, curve(0 to 4f, 2 to 3f, 5 to 1f, 10 to -1.5f, 14 to -1f, 19 to 1.5f, 23 to 2.5f, 27 to 3f, 30 to 2.5f))
    )
}

private fun readCustomEqPresets(preferences: SharedPreferences): List<SavedEqPreset> {
    return try {
        val array = JSONArray(preferences.getString("dsp_custom_presets", "[]"))
        (0 until array.length()).mapNotNull { index ->
            val item = array.getJSONObject(index)
            val gains = item.getJSONArray("gains")
            if (gains.length() != 31) return@mapNotNull null
            SavedEqPreset(
                name = item.optString("name").trim(),
                preampDb = item.optDouble("preamp", 0.0).toFloat().coerceIn(-24f, 12f),
                gainsDb = (0 until gains.length()).map {
                    gains.optDouble(it, 0.0).toFloat().let { value ->
                        if (value.isFinite()) value.coerceIn(-12f, 12f) else 0f
                    }
                }
            ).takeIf { it.name.isNotBlank() }
        }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun writeCustomEqPresets(
    preferences: SharedPreferences,
    presets: List<SavedEqPreset>
) {
    val array = JSONArray()
    presets.forEach { preset ->
        array.put(
            JSONObject()
                .put("name", preset.name)
                .put("preamp", preset.preampDb)
                .put("gains", JSONArray(preset.gainsDb))
        )
    }
    preferences.edit().putString("dsp_custom_presets", array.toString()).apply()
}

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
        mutableFloatStateOf(preferences.getFloat("dsp_preamp", 0f).coerceIn(-24f, 12f))
    }
    var gains by remember {
        mutableStateOf(
            preferences.getString("dsp_bands", null)
                ?.split(",")
                ?.mapNotNull { it.toFloatOrNull()?.takeIf(Float::isFinite)?.coerceIn(-12f, 12f) }
                ?.takeIf { it.size == 31 }
                ?: List(31) { 0f }
        )
    }
    var customPresets by remember(preferences) {
        mutableStateOf(readCustomEqPresets(preferences))
    }
    var showSaveDialog by remember { mutableStateOf(false) }
    var newPresetName by remember { mutableStateOf("") }
    var presetBeingRenamed by remember { mutableStateOf<String?>(null) }
    var renamePresetValue by remember { mutableStateOf("") }
    var presetMessage by remember { mutableStateOf<String?>(null) }

    fun applyPreset(preset: SavedEqPreset) {
        preamp = preset.preampDb
        gains = preset.gainsDb
        engineEnabled = true
        eqEnabled = true
        settings.update {
            it.copy(
                enabled = true,
                graphicEqEnabled = true,
                preampDb = preset.preampDb,
                bandGainsDb = preset.gainsDb
            )
        }
        preferences.edit()
            .putBoolean("dsp_enabled", true)
            .putBoolean("dsp_eq_enabled", true)
            .putFloat("dsp_preamp", preset.preampDb)
            .putString("dsp_bands", preset.gainsDb.joinToString(","))
            .apply()
        presetMessage = "${preset.name} preset applied"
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
                    settings.update { config -> config.copy(graphicEqEnabled = it) }
                    preferences.edit().putBoolean("dsp_eq_enabled", it).apply()
                }
            )
        }

        Text("PRESETS", color = Color(0xFF55C8FF))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            builtInEqPresets().forEach { preset ->
                OutlinedButton(
                    onClick = { applyPreset(preset) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.heightIn(min = 40.dp)
                ) {
                    Text(preset.name, color = Color.White, maxLines = 1)
                }
            }
        }
        customPresets.forEach { preset ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = { applyPreset(preset) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                ) {
                    Text(
                        preset.name,
                        color = Color(0xFF55C8FF),
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
                TextButton(
                    onClick = {
                        presetBeingRenamed = preset.name
                        renamePresetValue = preset.name
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                ) {
                    Text("RENAME", color = Color(0xFF9BA8C7), maxLines = 1)
                }
                TextButton(
                    onClick = {
                        customPresets = customPresets.filterNot { it.name == preset.name }
                        writeCustomEqPresets(preferences, customPresets)
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                ) {
                    Text("DELETE", color = Color(0xFFFF8A8A), maxLines = 1)
                }
            }
        }
        TextButton(
            onClick = { newPresetName = ""; showSaveDialog = true },
            enabled = customPresets.size < 30
        ) {
            Text("＋ SAVE CURRENT PRESET", color = Color(0xFF55C8FF))
        }
        presetMessage?.let { Text(it, color = Color(0xFF9BA8C7), style = MaterialTheme.typography.bodySmall) }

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
            modifier = Modifier.fillMaxWidth().height(280.dp)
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
                    it.copy(enabled = engineEnabled, graphicEqEnabled = eqEnabled)
                }
                preferences.edit()
                    .putFloat("dsp_preamp", 0f)
                    .putString("dsp_bands", gains.joinToString(","))
                    .apply()
                presetMessage = "Equalizer reset"
            }
        ) {
            Text("RESET CUSTOM EQ", color = Color(0xFF55C8FF))
        }
    }

    presetBeingRenamed?.let { originalName ->
        AlertDialog(
            onDismissRequest = { presetBeingRenamed = null },
            title = { Text("Rename EQ preset") },
            text = {
                OutlinedTextField(
                    value = renamePresetValue,
                    onValueChange = { renamePresetValue = it.take(32) },
                    label = { Text("New preset name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val name = renamePresetValue.trim()
                        if (name.isNotBlank()) {
                            val existing = customPresets.firstOrNull {
                                it.name.equals(originalName, ignoreCase = true)
                            }
                            if (existing != null) {
                                customPresets = (customPresets.filterNot {
                                    it.name.equals(originalName, ignoreCase = true) ||
                                        it.name.equals(name, ignoreCase = true)
                                } + existing.copy(name = name)).takeLast(30)
                                writeCustomEqPresets(preferences, customPresets)
                                presetMessage = "Renamed preset to $name"
                                presetBeingRenamed = null
                            }
                        }
                    },
                    enabled = renamePresetValue.isNotBlank() &&
                        !renamePresetValue.trim().equals(originalName, ignoreCase = true)
                ) { Text("RENAME") }
            },
            dismissButton = {
                TextButton(onClick = { presetBeingRenamed = null }) { Text("CANCEL") }
            }
        )
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("Save EQ preset") },
            text = {
                OutlinedTextField(
                    value = newPresetName,
                    onValueChange = { newPresetName = it.take(32) },
                    label = { Text("Preset name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val name = newPresetName.trim()
                        if (name.isNotBlank()) {
                            val preset = SavedEqPreset(name, preamp, gains)
                            customPresets = (customPresets.filterNot {
                                it.name.equals(name, ignoreCase = true)
                            } + preset).takeLast(30)
                            writeCustomEqPresets(preferences, customPresets)
                            presetMessage = "Saved $name"
                            showSaveDialog = false
                        }
                    },
                    enabled = newPresetName.isNotBlank()
                ) { Text("SAVE") }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) { Text("CANCEL") }
            }
        )
    }
}
