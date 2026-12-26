package com.aurora.audio.dsp

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EqPresetCodecTest {
    @Test fun encodedPresetsRoundTripWithAllThirtyOneBands() {
        val original = listOf(SavedEqPreset("Warm", -3.5f, List(31) { (it - 15) / 2f }))
        assertEquals(original, parseCustomEqPresets(encodeCustomEqPresets(original)))
    }

    @Test fun malformedJsonIsRejected() {
        assertNull(parseCustomEqPresets("{not-json"))
    }

    @Test fun presetsWithWrongBandCountAreSkipped() {
        val item = JSONObject().put("name", "Broken").put("preamp", 0).put("gains", JSONArray(listOf(1, 2, 3)))
        assertEquals(emptyList<SavedEqPreset>(), parseCustomEqPresets(JSONArray().put(item).toString()))
    }

    @Test fun importedValuesAreClamped() {
        val gains = JSONArray()
        repeat(31) { index -> gains.put(when (index) { 0 -> 99; 1 -> -99; else -> 0 }) }
        val item = JSONObject().put("name", "Safe").put("preamp", 99).put("gains", gains)
        val preset = parseCustomEqPresets(JSONArray().put(item).toString())!!.single()
        assertEquals(12f, preset.preampDb, 0f)
        assertEquals(12f, preset.gainsDb[0], 0f)
        assertEquals(-12f, preset.gainsDb[1], 0f)
    }

    @Test fun duplicateNamesAreCaseInsensitiveAndOnlyThirtyPresetsAreKept() {
        val array = JSONArray()
        repeat(35) { index ->
            val name = if (index == 1) "PRESET 0" else "Preset " + index
            array.put(JSONObject().put("name", name).put("preamp", 0).put("gains", JSONArray(List(31) { 0 })))
        }
        val presets = parseCustomEqPresets(array.toString())!!
        assertEquals(30, presets.size)
        assertEquals(1, presets.count { it.name.equals("preset 0", ignoreCase = true) })
    }
}
