package com.aurora.audio.metadata

import java.util.Locale
import kotlin.math.min
import kotlin.math.pow

enum class ReplayGainMode { OFF, TRACK, ALBUM }

/** Values parsed from ReplayGain tags. Peaks are linear amplitudes, not dB. */
data class ReplayGainMetadata(
    val trackGainDb: Float? = null,
    val trackPeak: Float? = null,
    val albumGainDb: Float? = null,
    val albumPeak: Float? = null
) {
    /** Returns a safe linear multiplier; missing album values fall back to track values. */
    fun linearGain(
        mode: ReplayGainMode,
        preampDb: Float = 0f,
        peakProtection: Boolean = true
    ): Float {
        if (mode == ReplayGainMode.OFF) return 1f
        val gain = when (mode) {
            ReplayGainMode.TRACK -> trackGainDb ?: 0f
            ReplayGainMode.ALBUM -> albumGainDb ?: trackGainDb ?: 0f
            ReplayGainMode.OFF -> 0f
        }
        val peak = when (mode) {
            ReplayGainMode.TRACK -> trackPeak
            ReplayGainMode.ALBUM -> albumPeak ?: trackPeak
            ReplayGainMode.OFF -> null
        }?.takeIf { it.isFinite() && it > 0f }
        val totalDb = (gain + preampDb).takeIf { it.isFinite() }?.coerceIn(-36f, 18f) ?: 0f
        val requested = 10.0.pow(totalDb / 20.0).toFloat()
        return if (peakProtection && peak != null) min(requested, 1f / peak) else requested
    }

    companion object {
        private val number = Regex("""[-+]?(?:\d+(?:\.\d*)?|\.\d+)""")

        fun parse(tags: Map<String, String>): ReplayGainMetadata {
            val normalized = tags.entries.associate { it.key.trim().uppercase(Locale.ROOT) to it.value.trim() }
            fun gain(key: String): Float? = normalized[key]?.let(::firstNumber)
            fun peak(key: String): Float? = normalized[key]?.let(::firstNumber)
                ?.takeIf { it.isFinite() && it > 0f }
            return ReplayGainMetadata(
                trackGainDb = gain("REPLAYGAIN_TRACK_GAIN"),
                trackPeak = peak("REPLAYGAIN_TRACK_PEAK"),
                albumGainDb = gain("REPLAYGAIN_ALBUM_GAIN"),
                albumPeak = peak("REPLAYGAIN_ALBUM_PEAK")
            )
        }

        private fun firstNumber(raw: String): Float? =
            number.find(raw)?.value?.toFloatOrNull()?.takeIf { it.isFinite() }
    }
}
