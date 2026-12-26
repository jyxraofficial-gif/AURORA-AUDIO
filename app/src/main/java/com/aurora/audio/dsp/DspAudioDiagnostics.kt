package com.aurora.audio.dsp

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

data class DspDiagnosticsSnapshot(
    val samplesProcessed: Long,
    val nonFiniteSamples: Long,
    val overRangeSamples: Long,
    val peakLevel: Float,
    val rmsLevel: Float,
    val lastBlockPeakLevel: Float = 0f,
    val lastBlockRmsLevel: Float = 0f,
    val lastBlockOverRangeSamples: Long = 0L,
    val lastBlockNonFiniteSamples: Long = 0L
)

/** Lock-free, block-updated counters; no per-sample allocations on the audio thread. */
class DspAudioDiagnostics {
    private val samples = AtomicLong()
    private val nonFinite = AtomicLong()
    private val overRange = AtomicLong()
    private val sumSquaresBits = AtomicLong(java.lang.Double.doubleToRawLongBits(0.0))
    private val peakBits = AtomicInteger(java.lang.Float.floatToRawIntBits(0f))
    private val lastBlockPeakBits = AtomicInteger(java.lang.Float.floatToRawIntBits(0f))
    private val lastBlockRmsBits = AtomicInteger(java.lang.Float.floatToRawIntBits(0f))
    private val lastBlockOverRange = AtomicLong()
    private val lastBlockNonFinite = AtomicLong()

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
        val safeSumSquares = sumSquares.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        lastBlockPeakBits.set(java.lang.Float.floatToRawIntBits(safePeak))
        lastBlockRmsBits.set(java.lang.Float.floatToRawIntBits(sqrt(safeSumSquares / sampleCount).toFloat()))
        lastBlockOverRange.set(overRangeCount.coerceAtLeast(0L))
        lastBlockNonFinite.set(nonFiniteCount.coerceAtLeast(0L))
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
            if (count > 0L && sum.isFinite()) sqrt(sum / count).toFloat() else 0f,
            java.lang.Float.intBitsToFloat(lastBlockPeakBits.get()),
            java.lang.Float.intBitsToFloat(lastBlockRmsBits.get()),
            lastBlockOverRange.get(),
            lastBlockNonFinite.get()
        )
    }

    fun reset() {
        samples.set(0L)
        nonFinite.set(0L)
        overRange.set(0L)
        sumSquaresBits.set(java.lang.Double.doubleToRawLongBits(0.0))
        peakBits.set(java.lang.Float.floatToRawIntBits(0f))
        lastBlockPeakBits.set(java.lang.Float.floatToRawIntBits(0f))
        lastBlockRmsBits.set(java.lang.Float.floatToRawIntBits(0f))
        lastBlockOverRange.set(0L)
        lastBlockNonFinite.set(0L)
    }
}
