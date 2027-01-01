package com.aurora.audio.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class BiquadType {
    PEAKING,
    LOW_SHELF,
    HIGH_SHELF
}

class BiquadFilter {

    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0

    private var x1 = 0.0
    private var x2 = 0.0
    private var y1 = 0.0
    private var y2 = 0.0

    fun configure(
        sampleRate: Int,
        frequency: Float,
        gainDb: Float,
        q: Float,
        type: BiquadType
    ) {
        if (
            sampleRate <= 0 ||
            !frequency.isFinite() ||
            !gainDb.isFinite() ||
            !q.isFinite()
        ) return

        val nyquist = sampleRate / 2.0
        val maximumUsableFrequency = nyquist * 0.95

        // A band above the usable Nyquist range cannot be represented by
        // this stream. Bypass it instead of clamping several bands to one
        // frequency and accidentally stacking their gain.
        if (frequency.toDouble() >= maximumUsableFrequency) {
            b0 = 1.0
            b1 = 0.0
            b2 = 0.0
            a1 = 0.0
            a2 = 0.0
            reset()
            return
        }

        val frequencyHz = frequency.toDouble().coerceAtLeast(10.0)

        val a = 10.0.pow(gainDb.coerceIn(-24f, 24f) / 40.0)
        val omega = 2.0 * PI * frequencyHz / sampleRate
        val cosW = cos(omega)
        val sinW = sin(omega)
        val alpha = sinW / (2.0 * q.coerceIn(0.1f, 10f))
        val beta = 2.0 * sqrt(a) * alpha

        val coefficients = when (type) {
            BiquadType.PEAKING -> {
                doubleArrayOf(
                    1.0 + alpha * a,
                    -2.0 * cosW,
                    1.0 - alpha * a,
                    1.0 + alpha / a,
                    -2.0 * cosW,
                    1.0 - alpha / a
                )
            }

            BiquadType.LOW_SHELF -> {
                doubleArrayOf(
                    a * ((a + 1) - (a - 1) * cosW + beta),
                    2 * a * ((a - 1) - (a + 1) * cosW),
                    a * ((a + 1) - (a - 1) * cosW - beta),
                    (a + 1) + (a - 1) * cosW + beta,
                    -2 * ((a - 1) + (a + 1) * cosW),
                    (a + 1) + (a - 1) * cosW - beta
                )
            }

            BiquadType.HIGH_SHELF -> {
                doubleArrayOf(
                    a * ((a + 1) + (a - 1) * cosW + beta),
                    -2 * a * ((a - 1) + (a + 1) * cosW),
                    a * ((a + 1) + (a - 1) * cosW - beta),
                    (a + 1) - (a - 1) * cosW + beta,
                    2 * ((a - 1) - (a + 1) * cosW),
                    (a + 1) - (a - 1) * cosW - beta
                )
            }
        }

        val normalizer = coefficients[3]

        if (
            !normalizer.isFinite() ||
            normalizer == 0.0 ||
            coefficients.any { !it.isFinite() }
        ) return

        val newB0 = coefficients[0] / normalizer
        val newB1 = coefficients[1] / normalizer
        val newB2 = coefficients[2] / normalizer
        val newA1 = coefficients[4] / normalizer
        val newA2 = coefficients[5] / normalizer

        if (
            !newB0.isFinite() ||
            !newB1.isFinite() ||
            !newB2.isFinite() ||
            !newA1.isFinite() ||
            !newA2.isFinite()
        ) return

        b0 = newB0
        b1 = newB1
        b2 = newB2
        a1 = newA1
        a2 = newA2
    }

    fun process(input: Float): Float {
        if (!input.isFinite()) {
            reset()
            return 0f
        }

        val output = b0 * input +
            b1 * x1 +
            b2 * x2 -
            a1 * y1 -
            a2 * y2

        val result = output.toFloat()

        if (!output.isFinite() || !result.isFinite()) {
            reset()
            return 0f
        }

        x2 = x1
        x1 = input.toDouble()
        y2 = y1
        y1 = output

        return result
    }

    fun reset() {
        x1 = 0.0
        x2 = 0.0
        y1 = 0.0
        y2 = 0.0
    }
}
