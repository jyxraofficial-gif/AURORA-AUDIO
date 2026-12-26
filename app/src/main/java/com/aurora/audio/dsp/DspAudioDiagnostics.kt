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
    val lastBlockNonFiniteSamples: Long = 0L,
    val leftPeakLevel: Float = 0f,
    val rightPeakLevel: Float = 0f,
    val leftRmsLevel: Float = 0f,
    val rightRmsLevel: Float = 0f,
    val postDspPeakLevel: Float = 0f,
    val postDspRmsLevel: Float = 0f,
    val lastBlockPostDspPeakLevel: Float = 0f,
    val lastBlockPostDspRmsLevel: Float = 0f,
    val postDspMaxPeakLevel: Float = 0f,
    val sampleRateHz: Int = 0,
    val channelCount: Int = 0,
    val pcmEncoding: String = "Unknown"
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
    private val leftPeakBits = AtomicInteger(0)
    private val rightPeakBits = AtomicInteger(0)
    private val leftRmsBits = AtomicInteger(0)
    private val rightRmsBits = AtomicInteger(0)
    private val postPeakBits = AtomicInteger(0)
    private val postRmsBits = AtomicInteger(0)
    private val lastPostPeakBits = AtomicInteger(0)
    private val lastPostRmsBits = AtomicInteger(0)
    private val postMaxPeakBits = AtomicInteger(0)
    private val formatRate = AtomicInteger(0)
    private val formatChannels = AtomicInteger(0)
    @Volatile private var formatEncoding = "Unknown"
    private val spectrumRing = FloatArray(1024)
    private val spectrumSequence = AtomicLong(0L)

    fun recordFormat(rate: Int, channels: Int, encoding: String) {
        formatRate.set(rate.coerceAtLeast(0)); formatChannels.set(channels.coerceAtLeast(0)); formatEncoding = encoding
    }

    fun recordSpectrumSample(sample: Float) {
        val sequence = spectrumSequence.get()
        spectrumRing[(sequence % spectrumRing.size).toInt()] = if (sample.isFinite()) sample else 0f
        spectrumSequence.lazySet(sequence + 1L)
    }

    fun copySpectrumWindow(destination: FloatArray): Int {
        require(destination.size >= spectrumRing.size)
        val end = spectrumSequence.get()
        val count = minOf(end, spectrumRing.size.toLong()).toInt()
        val padding = spectrumRing.size - count
        java.util.Arrays.fill(destination, 0, padding, 0f)
        for (i in 0 until count) destination[padding + i] = spectrumRing[((end - count + i) % spectrumRing.size).toInt()]
        return count
    }

    fun recordBlock(sampleCount: Long, sumSquares: Double, peak: Float, nonFiniteCount: Long, overRangeCount: Long) {
        if (sampleCount <= 0L) return
        samples.addAndGet(sampleCount)
        nonFinite.addAndGet(nonFiniteCount.coerceAtLeast(0L))
        overRange.addAndGet(overRangeCount.coerceAtLeast(0L))
        while (true) {
            val oldBits = sumSquaresBits.get()
            val old = java.lang.Double.longBitsToDouble(oldBits)
            val next = old + (sumSquares.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0)
            if (sumSquaresBits.compareAndSet(oldBits, java.lang.Double.doubleToRawLongBits(next))) break
        }
        val safePeak = peak.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val safeSumSquares = sumSquares.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        lastBlockPeakBits.set(java.lang.Float.floatToRawIntBits(safePeak))
        lastBlockRmsBits.set(java.lang.Float.floatToRawIntBits(sqrt(safeSumSquares / sampleCount).toFloat()))
        lastBlockOverRange.set(overRangeCount.coerceAtLeast(0L))
        lastBlockNonFinite.set(nonFiniteCount.coerceAtLeast(0L))
        updateMax(peakBits, safePeak)
    }

    /** Adds channel-separated pre-DSP and post-DSP measurements for one interleaved PCM block. */
    fun recordChannelBlock(
        leftCount: Long, leftSumSquares: Double, leftPeak: Float,
        rightCount: Long, rightSumSquares: Double, rightPeak: Float,
        postSampleCount: Long, postSumSquares: Double, postPeak: Float
    ) {
        if (leftCount > 0) {
            leftPeakBits.set(leftPeak.toBits())
            leftRmsBits.set(rmsBits(leftSumSquares, leftCount))
        }
        if (rightCount > 0) {
            rightPeakBits.set(rightPeak.toBits())
            rightRmsBits.set(rmsBits(rightSumSquares, rightCount))
        }
        if (postSampleCount > 0) {
            val safeSum = postSumSquares.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val safePeak = postPeak.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
            postPeakBits.set(safePeak.toBits())
            postRmsBits.set(rmsBits(safeSum, postSampleCount))
            updateMax(postMaxPeakBits, safePeak)
            lastPostPeakBits.set(safePeak.toBits())
            lastPostRmsBits.set(rmsBits(safeSum, postSampleCount))
        }
    }

    fun snapshot(): DspDiagnosticsSnapshot {
        val count = samples.get()
        val sum = java.lang.Double.longBitsToDouble(sumSquaresBits.get())
        return DspDiagnosticsSnapshot(
            count, nonFinite.get(), overRange.get(),
            peakBits.get().toFloatBits(),
            if (count > 0L && sum.isFinite()) sqrt(sum / count).toFloat() else 0f,
            lastBlockPeakBits.get().toFloatBits(), lastBlockRmsBits.get().toFloatBits(),
            lastBlockOverRange.get(), lastBlockNonFinite.get(),
            leftPeakBits.get().toFloatBits(), rightPeakBits.get().toFloatBits(),
            leftRmsBits.get().toFloatBits(), rightRmsBits.get().toFloatBits(),
            postPeakBits.get().toFloatBits(), postRmsBits.get().toFloatBits(),
            lastPostPeakBits.get().toFloatBits(), lastPostRmsBits.get().toFloatBits(),
            postMaxPeakBits.get().toFloatBits(), formatRate.get(), formatChannels.get(), formatEncoding
        )
    }

    fun reset() {
        samples.set(0); nonFinite.set(0); overRange.set(0)
        sumSquaresBits.set(0.0.toRawBits())
        peakBits.set(0f.toBits()); lastBlockPeakBits.set(0f.toBits()); lastBlockRmsBits.set(0f.toBits())
        lastBlockOverRange.set(0); lastBlockNonFinite.set(0)
        leftPeakBits.set(0); rightPeakBits.set(0); leftRmsBits.set(0); rightRmsBits.set(0)
        postPeakBits.set(0); postRmsBits.set(0); lastPostPeakBits.set(0); lastPostRmsBits.set(0); postMaxPeakBits.set(0)
        java.util.Arrays.fill(spectrumRing, 0f)
        spectrumSequence.set(0L)
    }

    private fun rmsBits(sumSquares: Double, count: Long): Int {
        val safe = sumSquares.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        return sqrt(safe / count).toFloat().toBits()
    }

    private fun updateMax(target: AtomicInteger, value: Float) {
        while (true) {
            val old = target.get()
            if (value <= old.toFloatBits() || target.compareAndSet(old, value.toBits())) return
        }
    }

    private fun Int.toFloatBits() = java.lang.Float.intBitsToFloat(this)
}
