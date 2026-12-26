package com.aurora.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/** Compact, deterministic cassette-deck transients. No recordings or music are bundled. */
internal object CassetteSfxSynth {
    private const val SAMPLE_RATE = 48_000

    fun render(kind: WalkmanSfx): ShortArray {
        val durationMs = when (kind) {
            WalkmanSfx.UI_TAP -> 38
            WalkmanSfx.TRANSPORT -> 64
            WalkmanSfx.DECK_LATCH -> 92
        }
        val frames = SAMPLE_RATE * durationMs / 1_000
        val output = ShortArray(frames * 2)
        var noiseState = 0x51A7C0DE
        var peak = 0.0
        val raw = DoubleArray(frames * 2)
        for (i in 0 until frames) {
            val t = i.toDouble() / SAMPLE_RATE
            noiseState = noiseState * 1_664_525 + 1_013_904_223
            val noise = ((noiseState ushr 8) / 8_388_608.0) - 1.0
            val sample = when (kind) {
                WalkmanSfx.UI_TAP -> {
                    val e = exp(-t / 0.010) * (1.0 - exp(-t / 0.00035))
                    e * (0.72 * sin(2.0 * PI * 1_850.0 * t) +
                        0.20 * sin(2.0 * PI * 620.0 * t) + 0.08 * noise)
                }
                WalkmanSfx.TRANSPORT -> {
                    val attack = 1.0 - exp(-t / 0.0008)
                    val body = exp(-t / 0.023) * attack
                    body * (0.60 * sin(2.0 * PI * 310.0 * t) +
                        0.30 * sin(2.0 * PI * 1_420.0 * t) + 0.10 * noise)
                }
                WalkmanSfx.DECK_LATCH -> {
                    fun hit(start: Double, hz: Double, decay: Double, gain: Double): Double {
                        val age = t - start
                        if (age < 0.0) return 0.0
                        return gain * exp(-age / decay) *
                            sin(2.0 * PI * hz * age) *
                            (1.0 - exp(-age / 0.00025))
                    }
                    hit(0.000, 1_870.0, 0.004, 0.30) +
                        hit(0.006, 628.0, 0.013, 0.22) +
                        hit(0.015, 178.0, 0.028, 0.34) +
                        0.035 * exp(-t / 0.018) * noise
                }
            }
            val pan = when (kind) {
                WalkmanSfx.UI_TAP -> 0.08
                WalkmanSfx.TRANSPORT -> -0.06
                WalkmanSfx.DECK_LATCH -> 0.12 * exp(-t / 0.035)
            }
            raw[i * 2] = sample * (1.0 - pan)
            raw[i * 2 + 1] = sample * (1.0 + pan)
            peak = max(peak, kotlin.math.abs(sample))
        }
        val scale = if (peak > 0.0) 0.30 / peak else 0.0
        for (i in raw.indices) {
            output[i] = (raw[i] * scale * Short.MAX_VALUE)
                .toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return output
    }
}
