package com.aurora.audio.dsp

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

data class DspDiagnosticsSnapshot(
    val samplesProcessed: Long,
    val nonFiniteSamples: Long,
    val overRangeSamples: Long,
    val peakLevel: Float,
    val rmsLevel: Float
)

/** Lock-free, block-updated counters; no per-sample allocations on the audio thread. */
class DspAudioDiagnostics {
    private val samples = AtomicLong()
    private val nonFinite = AtomicLong()
    private val overRange = AtomicLong()
    private val sumSquaresBits = AtomicLong(java.lang.Double.doubleToRawLongBits(0.0))
    private val peakBits = AtomicInteger(java.lang.Float.floatToRawIntBits(0f))

    fun recordBlock(sampleCount: Long, sumSquares: Double, peak: Float, nonFiniteCount: Long, overRangeCount: Long) {
        if (sampleCount <= 0L) return
        samples.addAndGet(sampleCount)
        nonFinite.addAndGet(nonFiniteCount.coerceAtLeast(0L))
        overRange.addAndGet(overRangeCount.coerceAtLeast(0L))
        while (true) {
            val oldBits = sumSquaresBits.get()
            val old = java.lang.Double.longBitsToDouble(oldBits)
            val next = old + sumSquares.takeIf { it.isFinite() && it >= 0.0 } .let { it ?: 0.0 }
            if (sumSquaresBits.compareAndSet(oldBits, java.lang.Double.doubleToRawLongBits(next))) break
        }
        val safePeak = peak.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        while (true) {
            val oldBits = peakBits.get()
            if (safePeak <= java.lang.Float.intBitsToFloat(oldBits) ||
                peakBits.compareAndSet(oldBits, java.lang.Float.floatToRawIntBits(safePeak))) break
        }
    }

    fun snapshot(): DspDiagnosticsSnapshot {
        val count = samples.get()
        val sum = java.lang.Double.longBitsToDouble(sumSquaresBits.get())
        return DspDiagnosticsSnapshot(
            count, nonFinite.get(), overRange.get(),
            java.lang.Float.intBitsToFloat(peakBits.get()),
            if (count > 0L && sum.isFinite()) sqrt(sum / count).toFloat() else 0f
        )
    }

    fun reset() {
        samples.set(0L)
        nonFinite.set(0L)
        overRange.set(0L)
        sumSquaresBits.set(java.lang.Double.doubleToRawLongBits(0.0))
        peakBits.set(java.lang.Float.floatToRawIntBits(0f))
    }
}
