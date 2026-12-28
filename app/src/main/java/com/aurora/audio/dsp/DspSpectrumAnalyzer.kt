package com.aurora.audio.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

class DspSpectrumAnalyzer(private val size: Int = 1024, private val bands: Int = 24) {
    private val real = DoubleArray(size)
    private val imag = DoubleArray(size)
    init { require(size >= 2 && size and (size - 1) == 0); require(bands > 0) }

    fun analyze(input: FloatArray, sampleRate: Int): FloatArray {
        require(input.size >= size)
        val output = FloatArray(bands)
        if (sampleRate <= 0) return output
        for (i in 0 until size) {
            real[i] = (if (input[i].isFinite()) input[i].toDouble() else 0.0) * (0.5 - 0.5 * cos(2.0 * PI * i / (size - 1)))
            imag[i] = 0.0
        }
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                var v = real[i]; real[i] = real[j]; real[j] = v
                v = imag[i]; imag[i] = imag[j]; imag[j] = v
            }
        }
        var length = 2
        while (length <= size) {
            val half = length shr 1
            val angle = -2.0 * PI / length
            val stepR = cos(angle); val stepI = sin(angle)
            var base = 0
            while (base < size) {
                var wr = 1.0; var wi = 0.0
                for (k in 0 until half) {
                    val even = base + k; val odd = even + half
                    val tr = real[odd] * wr - imag[odd] * wi
                    val ti = real[odd] * wi + imag[odd] * wr
                    real[odd] = real[even] - tr; imag[odd] = imag[even] - ti
                    real[even] += tr; imag[even] += ti
                    val next = wr * stepR - wi * stepI
                    wi = wr * stepI + wi * stepR; wr = next
                }
                base += length
            }
            length = length shl 1
        }
        val maxHz = minOf(16_000.0, sampleRate / 2.0)
        if (maxHz <= 35.0) return output
        val ratio = maxHz / 35.0
        for (b in 0 until bands) {
            val low = 35.0 * exp(ln(ratio) * b / bands)
            val high = 35.0 * exp(ln(ratio) * (b + 1.0) / bands)
            val first = max(1, (low * size / sampleRate).toInt())
            val last = minOf(size / 2, max(first, (high * size / sampleRate).toInt()))
            var peak = 0.0
            for (bin in first..last) peak = max(peak, sqrt(real[bin] * real[bin] + imag[bin] * imag[bin]))
            output[b] = (peak / (size * 0.25)).toFloat().coerceIn(0f, 1f)
        }
        return output
    }
}