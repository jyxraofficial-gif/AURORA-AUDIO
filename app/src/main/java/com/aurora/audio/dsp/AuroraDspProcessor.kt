package com.aurora.audio.dsp

import androidx.media3.common.C
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow
import kotlin.math.abs
import kotlin.math.sign

@OptIn(markerClass = [UnstableApi::class])
class AuroraDspProcessor(
    val settings: AuroraDspSettings = AuroraDspSettings()
) : BaseAudioProcessor() {
    private val frequencies = floatArrayOf(
        20f, 25f, 31.5f, 40f, 50f, 63f, 80f, 100f, 125f, 160f, 200f, 250f, 315f, 400f,
        500f, 630f, 800f, 1000f, 1250f, 1600f, 2000f, 2500f, 3150f, 4000f, 5000f, 6300f,
        8000f, 10000f, 12500f, 16000f, 20000f
    )
    private var filters: Array<Array<BiquadFilter>> = emptyArray()
    private var lowShelfFilters: Array<BiquadFilter> = emptyArray()
    private var highShelfFilters: Array<BiquadFilter> = emptyArray()
    private var parametricFilters: Array<Array<BiquadFilter>> = emptyArray()
    private var previousParametricBands: List<ParametricEqBand>? = null
    private var previousParametricEnabled = false
    val diagnostics = DspAudioDiagnostics()
    private var previousLowShelfGain = Float.NaN
    private var previousHighShelfGain = Float.NaN
    private var previousGains: List<Float>? = null
    private var previousEqEnabled = false
    private var previousDspEnabled = false
    private var sampleGain = 1f
    @Volatile private var replayGainMultiplier = 1f
    private var activeFilterBands = IntArray(0)
    private var walkmanSoundAdjustments: WalkmanSoundAdjustments? = null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val supported = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        if (supported) diagnostics.recordFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount,
            if (inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) "PCM float 32-bit" else "PCM signed 16-bit")
        return if (supported) inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET
    }

    override fun onFlush() {
        val channels = inputAudioFormat.channelCount
        walkmanSoundAdjustments = WalkmanSoundAdjustments(inputAudioFormat.sampleRate, channels)
        filters = Array(channels) { Array(frequencies.size) { BiquadFilter() } }
        lowShelfFilters = Array(channels) { BiquadFilter() }
        highShelfFilters = Array(channels) { BiquadFilter() }
        parametricFilters = Array(channels) { Array(5) { BiquadFilter() } }
        previousParametricBands = null; previousParametricEnabled = false
        previousLowShelfGain = Float.NaN; previousHighShelfGain = Float.NaN
        activeFilterBands = IntArray(0); previousGains = null; previousEqEnabled = false
        previousDspEnabled = false
        diagnostics.reset()
        diagnostics.recordFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount,
            if (inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) "PCM float 32-bit" else "PCM signed 16-bit")
    }

    private fun updateFilters(config: DspConfig) {
        if (previousGains == config.bandGainsDb && previousEqEnabled == config.graphicEqEnabled &&
            previousLowShelfGain == config.lowShelfGainDb && previousHighShelfGain == config.highShelfGainDb &&
            previousParametricBands == config.parametricEqBands && previousParametricEnabled == config.parametricEqEnabled) return
        val rate = inputAudioFormat.sampleRate
        activeFilterBands = if (config.graphicEqEnabled) config.bandGainsDb.indices
            .filter { abs(config.bandGainsDb[it]) > 0.0001f }.toIntArray() else IntArray(0)
        for (channel in filters.indices) for (band in frequencies.indices) {
            filters[channel][band].configure(rate, frequencies[band],
                if (config.graphicEqEnabled) config.bandGainsDb.getOrElse(band) { 0f } else 0f,
                4.318f, BiquadType.PEAKING)
        }
        for (channel in filters.indices) {
            lowShelfFilters[channel].configure(rate, 120f, if (config.graphicEqEnabled) config.lowShelfGainDb else 0f, 0.707f, BiquadType.LOW_SHELF)
            highShelfFilters[channel].configure(rate, 10000f, if (config.graphicEqEnabled) config.highShelfGainDb else 0f, 0.707f, BiquadType.HIGH_SHELF)
        }
        previousGains = config.bandGainsDb; previousEqEnabled = config.graphicEqEnabled
        previousLowShelfGain = config.lowShelfGainDb; previousHighShelfGain = config.highShelfGainDb
        for (channel in parametricFilters.indices) for (band in 0 until 5) {
            val peq = config.parametricEqBands[band]
            parametricFilters[channel][band].reset()
            parametricFilters[channel][band].configure(rate, peq.frequencyHz,
                if (config.parametricEqEnabled && peq.enabled) peq.gainDb else 0f, peq.q, BiquadType.PEAKING)
        }
        previousParametricBands = config.parametricEqBands; previousParametricEnabled = config.parametricEqEnabled
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val config = settings.snapshot()

        // Direct Source is the bit-preserving DSP bypass. Copy the original PCM bytes
        // unchanged instead of decoding to Float and re-encoding (which can alter PCM16
        // values, NaN payloads, signed zero, or other exact sample representations).
        // This guarantees byte preservation through this processor only; Android's
        // AudioTrack/system mixer may still resample or otherwise transform the route.
        if (!config.enabled) {
            if (previousDspEnabled) {
                filters.forEach { it.forEach(BiquadFilter::reset) }
                lowShelfFilters.forEach(BiquadFilter::reset)
                highShelfFilters.forEach(BiquadFilter::reset)
                parametricFilters.forEach { it.forEach(BiquadFilter::reset) }
            }
            previousDspEnabled = false
            val output = replaceOutputBuffer(inputBuffer.remaining())
            output.put(inputBuffer)
            output.flip()
            return
        }

        val encoding = inputAudioFormat.encoding
        val channels = inputAudioFormat.channelCount
        if (config.enabled) {
            if (!previousDspEnabled) {
                filters.forEach { it.forEach(BiquadFilter::reset) }
                lowShelfFilters.forEach(BiquadFilter::reset); highShelfFilters.forEach(BiquadFilter::reset)
                parametricFilters.forEach { it.forEach(BiquadFilter::reset) }
            }
            updateFilters(config)
        } else if (previousDspEnabled) {
            filters.forEach { it.forEach(BiquadFilter::reset) }
            lowShelfFilters.forEach(BiquadFilter::reset); highShelfFilters.forEach(BiquadFilter::reset)
            parametricFilters.forEach { it.forEach(BiquadFilter::reset) }
        }
        previousDspEnabled = config.enabled
        sampleGain = if (config.enabled) {
            (10.0.pow((config.preampDb.coerceIn(-24f, 12f) +
                config.outputGainDb.coerceIn(0f, 6f)) / 20.0).toFloat() * replayGainMultiplier)
                .coerceIn(0.0001f, 16f)
        } else 1f
        val graphicEqActive = config.enabled && config.graphicEqEnabled &&
            (activeFilterBands.isNotEmpty() || config.lowShelfGainDb != 0f || config.highShelfGainDb != 0f)
        val parametricEqActive = config.enabled && config.parametricEqEnabled && config.parametricEqBands.any { it.enabled }
        val soundAdjustmentsActive = config.enabled && (config.phaseLinearizerEnabled || config.vinylCharacterEnabled)
        walkmanSoundAdjustments?.configure(config.phaseLinearizerType)
        val output = replaceOutputBuffer(inputBuffer.remaining()).order(ByteOrder.nativeOrder())
        var sampleIndex = 0
        var sumSquares = 0.0; var peak = 0f; var nonFiniteCount = 0L; var overRangeCount = 0L
        var leftCount = 0L; var rightCount = 0L
        var leftSquares = 0.0; var rightSquares = 0.0
        var leftPeak = 0f; var rightPeak = 0f
        var postSquares = 0.0; var postPeak = 0f
        var spectrumLeft = 0f
        while (inputBuffer.hasRemaining()) {
            val channel = sampleIndex % channels
            val input = when (encoding) {
                C.ENCODING_PCM_16BIT -> inputBuffer.short / 32768f
                C.ENCODING_PCM_FLOAT -> inputBuffer.float
                else -> 0f
            }
            var processed = if (input.isFinite()) input * sampleGain else 0f
            if (!input.isFinite() || !processed.isFinite()) {
                nonFiniteCount++
                if (channel in filters.indices) {
                    filters[channel].forEach(BiquadFilter::reset)
                    lowShelfFilters.getOrNull(channel)?.reset(); highShelfFilters.getOrNull(channel)?.reset()
                    parametricFilters.getOrNull(channel)?.forEach(BiquadFilter::reset)
                }
                processed = 0f
            } else if (graphicEqActive || parametricEqActive) {
                if (graphicEqActive) {
                    val channelFilters = filters[channel]
                    for (band in activeFilterBands) processed = channelFilters[band].process(processed)
                    processed = lowShelfFilters[channel].process(processed)
                    processed = highShelfFilters[channel].process(processed)
                }
                if (parametricEqActive) for (band in 0 until 5) {
                    if (config.parametricEqBands[band].enabled) processed = parametricFilters[channel][band].process(processed)
                }
            }
            if (soundAdjustmentsActive || walkmanSoundAdjustments?.isTransitioning() == true)
                processed = walkmanSoundAdjustments?.process(processed, channel, config) ?: processed
            if (!processed.isFinite()) { processed = 0f; nonFiniteCount++ }

            // Existing monitor point: after Velora tone processing, before the limiter.
            if (abs(processed) > 1f) overRangeCount++
            peak = maxOf(peak, abs(processed)); sumSquares += processed.toDouble() * processed
            if (channel == 0) {
                leftCount++; leftPeak = maxOf(leftPeak, abs(processed)); leftSquares += processed.toDouble() * processed
                spectrumLeft = processed
                if (channels == 1) diagnostics.recordSpectrumSample(processed)
            } else if (channel == 1) {
                rightCount++; rightPeak = maxOf(rightPeak, abs(processed)); rightSquares += processed.toDouble() * processed
                diagnostics.recordSpectrumSample((spectrumLeft + processed) * 0.5f)
            }

            if (config.enabled && config.limiterEnabled) processed = applySoftLimiter(processed)
            postPeak = maxOf(postPeak, abs(processed)); postSquares += processed.toDouble() * processed
            when (encoding) {
                C.ENCODING_PCM_16BIT -> output.putShort((processed * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                C.ENCODING_PCM_FLOAT -> output.putFloat(processed)
            }
            sampleIndex++
        }
        output.flip()
        diagnostics.recordBlock(sampleIndex.toLong(), sumSquares, peak, nonFiniteCount, overRangeCount)
        diagnostics.recordChannelBlock(leftCount, leftSquares, leftPeak, rightCount, rightSquares, rightPeak,
            sampleIndex.toLong(), postSquares, postPeak)
    }

    private fun applySoftLimiter(sample: Float): Float {
        val magnitude = abs(sample)
        if (magnitude <= 0.9f) return sample
        val t = ((magnitude - 0.9f) / 0.3f).coerceIn(0f, 1f)
        val limitedMagnitude = 0.9f + 0.3f * (t - t * t + t * t * t / 3f)
        return (sign(sample) * limitedMagnitude).coerceIn(-1f, 1f)
    }

    /** Track loudness multiplier; subordinate to Direct Source bypass. */
    fun updateReplayGain(multiplier: Float) {
        replayGainMultiplier = multiplier.takeIf { it.isFinite() }?.coerceIn(0.0001f, 16f) ?: 1f
    }

    fun updatePreamp(valueDb: Float) { settings.setPreamp(valueDb) }
}
