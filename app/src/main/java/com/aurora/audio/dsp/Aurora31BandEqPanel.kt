package com.aurora.audio.dsp

import android.content.SharedPreferences
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.aurora.audio.metadata.BoundedTextReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class SavedEqPreset(
    val name: String,
    val preampDb: Float,
    val gainsDb: List<Float>,
    val lowShelfGainDb: Float = 0f,
    val highShelfGainDb: Float = 0f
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

private val builtInEqPresetList = builtInEqPresets()
private val eqBandLabels = listOf(
    "20", "25", "31.5", "40", "50", "63", "80", "100",
    "125", "160", "200", "250", "315", "400", "500",
    "630", "800", "1k", "1.25k", "1.6k", "2k",
    "2.5k", "3.15k", "4k", "5k", "6.3k",
    "8k", "10k", "12.5k", "16k", "20k"
)
private val eqFrequencyValues = listOf(
    20f, 25f, 31.5f, 40f, 50f, 63f, 80f, 100f,
    125f, 160f, 200f, 250f, 315f, 400f, 500f,
    630f, 800f, 1000f, 1250f, 1600f, 2000f,
    2500f, 3150f, 4000f, 5000f, 6300f,
    8000f, 10000f, 12500f, 16000f, 20000f
)

internal fun parseCustomEqPresets(json: String?): List<SavedEqPreset>? {
    return try {
        val array = JSONArray(json ?: "[]")
        (0 until array.length()).mapNotNull { index ->
            val item = array.getJSONObject(index)
            val gains = item.getJSONArray("gains")
            if (gains.length() != 31) return@mapNotNull null
            val name = item.optString("name").trim().take(32)
            val preamp = item.optDouble("preamp", 0.0).toFloat()
            SavedEqPreset(
                name = name,
                preampDb = if (preamp.isFinite()) preamp.coerceIn(-24f, 12f) else 0f,
                gainsDb = (0 until 31).map { band ->
                    val value = gains.optDouble(band, 0.0).toFloat()
                    if (value.isFinite()) value.coerceIn(-12f, 12f) else 0f
                },
                lowShelfGainDb = item.optDouble("lowShelf", 0.0).toFloat().let { if (it.isFinite()) it.coerceIn(-12f, 12f) else 0f },
                highShelfGainDb = item.optDouble("highShelf", 0.0).toFloat().let { if (it.isFinite()) it.coerceIn(-12f, 12f) else 0f }
            ).takeIf { it.name.isNotBlank() }
        }.distinctBy { it.name.lowercase() }.take(30)
    } catch (_: Exception) {
        null
    }
}

internal fun readCustomEqPresets(preferences: SharedPreferences): List<SavedEqPreset> =
    parseCustomEqPresets(preferences.getString("dsp_custom_presets", "[]")) ?: emptyList()

internal fun encodeCustomEqPresets(presets: List<SavedEqPreset>): String {
    val array = JSONArray()
    presets.take(30).forEach { preset ->
        array.put(
            JSONObject()
                .put("name", preset.name.take(32))
                .put("preamp", preset.preampDb.coerceIn(-24f, 12f))
                .put("gains", JSONArray(preset.gainsDb.take(31)))
                .put("lowShelf", preset.lowShelfGainDb)
                .put("highShelf", preset.highShelfGainDb)
        )
    }
    return array.toString()
}

internal fun writeCustomEqPresets(
    preferences: SharedPreferences,
    presets: List<SavedEqPreset>
) {
    preferences.edit().putString("dsp_custom_presets", encodeCustomEqPresets(presets)).apply()
}

@Composable
fun Aurora31BandEqPanel(
    settings: AuroraDspSettings,
    preferences: SharedPreferences,
    eqEnabled: Boolean,
    onEqEnabledChange: (Boolean) -> Unit,
    onDirectSourceChange: (Boolean) -> Unit = {},
    accentColor: Color = Color(0xFF55C8FF)
) {
    var engineEnabled by remember {
        mutableStateOf(
            !preferences.getBoolean("direct_source_enabled", !preferences.getBoolean("dsp_enabled", true))
        )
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
    var lowShelf by remember { mutableFloatStateOf(preferences.getFloat("dsp_low_shelf", 0f).coerceIn(-12f, 12f)) }
    var highShelf by remember { mutableFloatStateOf(preferences.getFloat("dsp_high_shelf", 0f).coerceIn(-12f, 12f)) }
    var customPresets by remember(preferences) {
        mutableStateOf(readCustomEqPresets(preferences))
    }
    var showSaveDialog by remember { mutableStateOf(false) }
    var newPresetName by remember { mutableStateOf("") }
    var presetBeingRenamed by remember { mutableStateOf<String?>(null) }
    var renamePresetValue by remember { mutableStateOf("") }
    var presetMessage by remember { mutableStateOf<String?>(null) }
    var showBandControls by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val exportPresetsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) {
            presetMessage = "Preset export cancelled"
        } else {
            val exportPresets = customPresets
            coroutineScope.launch {
                val error = try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                            it.write(encodeCustomEqPresets(exportPresets))
                        } ?: error("Unable to open export destination")
                    }
                    null
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (failure: Exception) {
                    failure
                }
                presetMessage = if (error == null) {
                    "Exported ${exportPresets.size} custom presets"
                } else {
                    "Preset export failed: ${error.message ?: "unknown error"}"
                }
            }
        }
    }

    val importPresetsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) {
            presetMessage = "Preset import cancelled"
        } else {
            coroutineScope.launch {
                val imported = try {
                    withContext(Dispatchers.IO) {
                        val json = context.contentResolver.openInputStream(uri)
                            ?.bufferedReader()?.use {
                                BoundedTextReader.read(it, 1_000_000)
                            }
                            ?: error("Unable to read selected file")
                        parseCustomEqPresets(json)
                    }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    null
                }
                if (imported == null) {
                    presetMessage = "Invalid preset file"
                } else {
                    val merged = (customPresets + imported).fold(mutableListOf<SavedEqPreset>()) { acc, preset ->
                        val existing = acc.indexOfFirst { it.name.equals(preset.name, ignoreCase = true) }
                        if (existing >= 0) acc[existing] = preset else acc.add(preset)
                        acc
                    }.takeLast(30)
                    customPresets = merged
                    writeCustomEqPresets(preferences, merged)
                    presetMessage = "Imported ${imported.size} presets"
                }
            }
        }
    }

    fun applyPreset(preset: SavedEqPreset) {
        preamp = preset.preampDb
        gains = preset.gainsDb
        lowShelf = preset.lowShelfGainDb
        highShelf = preset.highShelfGainDb
        engineEnabled = true
        onDirectSourceChange(false)
        onEqEnabledChange(true)
        settings.update {
            it.copy(
                enabled = true,
                graphicEqEnabled = true,
                preampDb = preset.preampDb,
                bandGainsDb = preset.gainsDb,
                lowShelfGainDb = preset.lowShelfGainDb,
                highShelfGainDb = preset.highShelfGainDb
            )
        }
        preferences.edit()
            .putBoolean("dsp_enabled", true)
            .putBoolean("direct_source_enabled", false)
            .putBoolean("dsp_eq_enabled", true)
            .putFloat("dsp_preamp", preset.preampDb)
            .putString("dsp_bands", preset.gainsDb.joinToString(","))
            .putFloat("dsp_low_shelf", lowShelf)
            .putFloat("dsp_high_shelf", highShelf)
            .apply()
        presetMessage = "${preset.name} preset applied"
    }

    LaunchedEffect(Unit) {
        settings.update {
            it.copy(
                outputGainDb = preferences.getFloat("dsp_output_gain", 0f).coerceIn(0f, 6f),
                enabled = engineEnabled,
                graphicEqEnabled = eqEnabled,
                preampDb = preamp,
                bandGainsDb = gains,
                lowShelfGainDb = lowShelf,
                highShelfGainDb = highShelf
            )
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Text("VELORA 31-BAND EQ", color = accentColor)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("DIRECT SOURCE", color = Color.White)
            Switch(
                checked = !engineEnabled,
                onCheckedChange = { bypass ->
                    engineEnabled = !bypass
                    settings.update { config -> config.copy(enabled = !bypass) }
                    preferences.edit()
                        .putBoolean("dsp_enabled", !bypass)
                        .putBoolean("direct_source_enabled", bypass)
                        .apply()
                    onDirectSourceChange(bypass)
                }
            )
        }

        Text(
            "Bypasses Velora DSP and Velora-created device EQ, bass boost and virtualizer effects. Saved settings are retained.",
            color = Color(0xFF9BA8C7),
            style = MaterialTheme.typography.bodySmall
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("31-BAND EQUALIZER", color = Color.White)
            Switch(
                checked = eqEnabled,
                enabled = engineEnabled,
                onCheckedChange = onEqEnabledChange
            )
        }

        Text("EQUALIZER GAIN CURVE", color = accentColor)
        Text(
            "Configured gain per band · logarithmic frequency scale",
            color = Color(0xFF9BA8C7),
            style = MaterialTheme.typography.bodySmall
        )
        Canvas(
            Modifier.fillMaxWidth().height(176.dp)
                .background(Color(0xFF0D1423), RoundedCornerShape(14.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            val left = 8f
            val right = size.width - 8f
            val top = 8f
            val bottom = size.height - 22f
            val plotWidth = right - left
            val plotHeight = bottom - top
            fun yFor(db: Float) = bottom - ((db.coerceIn(-12f, 12f) + 12f) / 24f) * plotHeight
            for (db in listOf(-12f, -6f, 0f, 6f, 12f)) {
                val y = yFor(db)
                drawLine(
                    color = Color(0xFF8292B2).copy(alpha = if (db == 0f) 0.42f else 0.16f),
                    start = Offset(left, y), end = Offset(right, y),
                    strokeWidth = if (db == 0f) 1.4f else 1f
                )
            }
            val minLog = kotlin.math.ln(eqFrequencyValues.first().toDouble())
            val logRange = kotlin.math.ln(eqFrequencyValues.last().toDouble()) - minLog
            val points = gains.mapIndexed { index, gain ->
                val frequency = eqFrequencyValues[index].toDouble()
                val normalizedFrequency = ((kotlin.math.ln(frequency) - minLog) / logRange).toFloat()
                val x = left + normalizedFrequency * plotWidth
                Offset(x, yFor(gain))
            }
            if (points.size > 1) {
                val curve = Path().apply {
                    moveTo(points.first().x, points.first().y)
                    for (index in 1 until points.size) {
                        val previous = points[index - 1]
                        val current = points[index]
                        val midX = (previous.x + current.x) / 2f
                        quadraticTo(previous.x + (current.x - previous.x) * 0.72f, previous.y, midX, (previous.y + current.y) / 2f)
                    }
                    lineTo(points.last().x, points.last().y)
                }
                drawPath(
                    path = curve,
                    brush = Brush.horizontalGradient(
                        listOf(accentColor.copy(alpha = 0.65f), accentColor, Color.White.copy(alpha = 0.72f))
                    ),
                    style = Stroke(width = 3.2f)
                )
                points.forEach { point ->
                    drawCircle(Color.White.copy(alpha = 0.82f), radius = 2.2f, center = point)
                }
            }
            drawContext.canvas.nativeCanvas.apply {
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.LTGRAY
                    textSize = 9.dp.toPx()
                }
                drawText("20 Hz", left, size.height - 4f, paint)
                val oneKhzX = left + (kotlin.math.ln(1000.0) - minLog).toFloat() / logRange.toFloat() * plotWidth
                drawText("1 kHz", oneKhzX, size.height - 4f, paint)
                paint.textAlign = android.graphics.Paint.Align.RIGHT
                drawText("20 kHz", right, size.height - 4f, paint)
            }
        }

        Text("PRESETS", color = accentColor)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            builtInEqPresetList.forEach { preset ->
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
                        color = accentColor,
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
            Text("＋ SAVE CURRENT PRESET", color = accentColor)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { exportPresetsLauncher.launch("Velora-EQ-Presets.json") },
                modifier = Modifier.weight(1f)
            ) { Text("EXPORT", maxLines = 1) }
            OutlinedButton(
                onClick = { importPresetsLauncher.launch(arrayOf("application/json", "text/*")) },
                modifier = Modifier.weight(1f)
            ) { Text("IMPORT", maxLines = 1) }
        }
        presetMessage?.let { Text(it, color = Color(0xFF9BA8C7), style = MaterialTheme.typography.bodySmall) }

        var outputGain by remember { mutableFloatStateOf(preferences.getFloat("dsp_output_gain", 0f).coerceIn(0f, 6f)) }
        Text("OUTPUT GAIN · %.1f dB".format(outputGain), color = Color.White)
        Slider(
            value = outputGain,
            onValueChange = { value ->
                outputGain = value
                settings.update { it.copy(outputGainDb = value, limiterEnabled = true) }
            },
            onValueChangeFinished = { preferences.edit().putFloat("dsp_output_gain", outputGain).apply() },
            valueRange = 0f..6f,
            enabled = engineEnabled
        )
        Text("Up to +6 dB digital gain. The limiter ceiling remains active; this cannot exceed your device's hardware volume limit.", color = Color(0xFF9BA8C7), style = MaterialTheme.typography.bodySmall)

        Text("LOW SHELF · 120 Hz: %.1f dB".format(lowShelf), color = Color.White)
        Slider(value = lowShelf, onValueChange = { lowShelf = it; settings.update { c -> c.copy(lowShelfGainDb = it) } }, onValueChangeFinished = { preferences.edit().putFloat("dsp_low_shelf", lowShelf).apply() }, valueRange = -12f..12f, enabled = engineEnabled && eqEnabled)
        Text("HIGH SHELF · 10 kHz: %.1f dB".format(highShelf), color = Color.White)
        Slider(value = highShelf, onValueChange = { highShelf = it; settings.update { c -> c.copy(highShelfGainDb = it) } }, onValueChangeFinished = { preferences.edit().putFloat("dsp_high_shelf", highShelf).apply() }, valueRange = -12f..12f, enabled = engineEnabled && eqEnabled)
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

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("31 FREQUENCY BANDS", color = accentColor)
                Text("Fine-tune each band from −12 to +12 dB", color = Color(0xFF9BA8C7),
                    style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { showBandControls = !showBandControls }) {
                Text(if (showBandControls) "HIDE ▲" else "EDIT ▼", color = accentColor)
            }
        }
        if (showBandControls) {
            Column(Modifier.fillMaxWidth()) {
                gains.forEachIndexed { index, level ->
                Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("${eqBandLabels[index]} Hz", color = Color.White)
                        Text("%.1f dB".format(level), color = accentColor)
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
        }

        ParametricEqPanel(settings, preferences, accentColor)
        WalkmanSoundAdjustmentPanel(settings, preferences, accentColor)
        DspDiagnosticsPanel(AuroraDspRuntime.diagnostics, accentColor)

        TextButton(
            onClick = {
                preamp = 0f
                gains = List(31) { 0f }
                lowShelf = 0f
                highShelf = 0f
                settings.resetEqualizer()
                settings.update {
                    it.copy(enabled = engineEnabled, graphicEqEnabled = eqEnabled)
                }
                preferences.edit()
                    .putFloat("dsp_preamp", 0f)
                    .putString("dsp_bands", gains.joinToString(","))
                    .putFloat("dsp_low_shelf", 0f)
                    .putFloat("dsp_high_shelf", 0f)
                    .apply()
                presetMessage = "Equalizer reset"
            }
        ) {
            Text("RESET CUSTOM EQ", color = accentColor)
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
                            val duplicate = customPresets.any {
                                it.name.equals(name, ignoreCase = true) &&
                                    !it.name.equals(originalName, ignoreCase = true)
                            }
                            if (duplicate) {
                                presetMessage = "A preset with that name already exists"
                            } else {
                                val existing = customPresets.firstOrNull {
                                    it.name.equals(originalName, ignoreCase = true)
                                }
                                if (existing != null) {
                                    customPresets = (customPresets.filterNot {
                                        it.name.equals(originalName, ignoreCase = true)
                                    } + existing.copy(name = name)).takeLast(30)
                                    writeCustomEqPresets(preferences, customPresets)
                                    presetMessage = "Renamed preset to $name"
                                    presetBeingRenamed = null
                                }
                            }
                        }
                    },
                    enabled = renamePresetValue.isNotBlank() &&
                        !renamePresetValue.trim().equals(originalName, ignoreCase = true) &&
                        customPresets.none {
                            it.name.equals(renamePresetValue.trim(), ignoreCase = true) &&
                                !it.name.equals(originalName, ignoreCase = true)
                        }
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
                            val preset = SavedEqPreset(name, preamp, gains, lowShelf, highShelf)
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
