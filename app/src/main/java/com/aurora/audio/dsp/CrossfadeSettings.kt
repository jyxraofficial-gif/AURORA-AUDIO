package com.aurora.audio.dsp

import android.content.Context

enum class CrossfadeCurve {
    LINEAR,
    EQUAL_POWER
}

data class CrossfadeConfig(
    val enabled: Boolean = false,
    val durationMs: Int = 5000,
    val curve: CrossfadeCurve = CrossfadeCurve.EQUAL_POWER
) {
    fun sanitized(): CrossfadeConfig = copy(
        durationMs = durationMs.coerceIn(0, 12000)
    )
}

class CrossfadeSettings(context: Context) {

    private val preferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    fun read(): CrossfadeConfig {
        val curve = runCatching {
            CrossfadeCurve.valueOf(
                preferences.getString(KEY_CURVE, CrossfadeCurve.EQUAL_POWER.name)
                    ?: CrossfadeCurve.EQUAL_POWER.name
            )
        }.getOrDefault(CrossfadeCurve.EQUAL_POWER)

        return CrossfadeConfig(
            enabled = preferences.getBoolean(KEY_ENABLED, false),
            durationMs = preferences.getInt(KEY_DURATION, 5000),
            curve = curve
        ).sanitized()
    }

    fun save(config: CrossfadeConfig) {
        val safe = config.sanitized()
        preferences.edit()
            .putBoolean(KEY_ENABLED, safe.enabled)
            .putInt(KEY_DURATION, safe.durationMs)
            .putString(KEY_CURVE, safe.curve.name)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "aurora_audio"
        private const val KEY_ENABLED = "crossfade_enabled"
        private const val KEY_DURATION = "crossfade_duration_ms"
        private const val KEY_CURVE = "crossfade_curve"
    }
}
