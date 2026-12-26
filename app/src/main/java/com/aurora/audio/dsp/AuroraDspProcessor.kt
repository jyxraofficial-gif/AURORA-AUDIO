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
        20f, 25f, 31.5f, 40f, 50f, 63f, 80f, 100f,
        125f, 160f, 200f, 250f, 315f, 400f, 500f,
        630f, 800f, 1000f, 1250f, 1600f, 2000f,
        2500f, 3150f, 4000f, 5000f, 6300f,
        8000f, 10000f, 12500f, 16000f, 20000f
    )

    private var filters: Array<Array<BiquadFilter>> = emptyArray()
    private var previousGains: List<Float>? = null
    private var previousEqEnabled = false
    private var previousDspEnabled = false
    private var sampleGain = 1f
    @Volatile private var visualizerLevels = FloatArray(32)

    fun visualizerSnapshot(): FloatArray = visualizerLevels.copyOf()

    override fun onConfigure(
        inputAudioFormat: AudioProcessor.AudioFormat
    ): AudioProcessor.AudioFormat {
        return when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT,
            C.ENCODING_PCM_FLOAT -> inputAudioFormat
            else -> AudioProcessor.AudioFormat.NOT_SET
        }
    }

    override fun onFlush() {
        val channels = inputAudioFormat.channelCount
        filters = Array(channels) {
            Array(frequencies.size) { BiquadFilter() }
        }
        previousGains = null
        previousEqEnabled = false
        previousDspEnabled = false
    }

    private fun updateFilters(config: DspConfig) {
        if (previousGains == config.bandGainsDb &&
            previousEqEnabled == config.graphicEqEnabled
        ) return

        val rate = inputAudioFormat.sampleRate

        for (channel in filters.indices) {
            for (band in frequencies.indices) {
                filters[channel][band].configure(
                    sampleRate = rate,
                    frequency = frequencies[band],
                    gainDb = if (config.graphicEqEnabled) {
                        config.bandGainsDb.getOrElse(band) { 0f }
                    } else {
                        0f
                    },
                    q = 4.318f,
                    type = BiquadType.PEAKING
                )
            }
        }

        previousGains = config.bandGainsDb
        previousEqEnabled = config.graphicEqEnabled
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val config = settings.snapshot()
        val encoding = inputAudioFormat.encoding
        val channels = inputAudioFormat.channelCount

        if (config.enabled) {
            if (!previousDspEnabled) {
                filters.forEach { channelFilters ->
                    channelFilters.forEach { it.reset() }
                }
            }
            updateFilters(config)
        } else if (previousDspEnabled) {
            filters.forEach { channelFilters ->
                channelFilters.forEach { it.reset() }
            }
        }
        previousDspEnabled = config.enabled

        sampleGain = if (config.enabled) {
            10.0.pow(config.preampDb.coerceIn(-24f, 12f) / 20.0).toFloat()
        } else {
            1f
        }

        val output = replaceOutputBuffer(inputBuffer.remaining())
            .order(ByteOrder.nativeOrder())

        var sampleIndex = 0
        val bytesPerSample = if (encoding == C.ENCODING_PCM_16BIT) 2 else 4
        val frameCount = (inputBuffer.remaining() / bytesPerSample / channels).coerceAtLeast(1)
        val blockPeaks = FloatArray(visualizerLevels.size)

        while (inputBuffer.hasRemaining()) {
            val channel = sampleIndex % channels
            val input = when (encoding) {
                C.ENCODING_PCM_16BIT -> inputBuffer.short / 32768f
                C.ENCODING_PCM_FLOAT -> inputBuffer.float
                else -> 0f
            }

            if (input.isFinite()) {
                val frame = sampleIndex / channels
                val bucket = (frame * blockPeaks.size / frameCount).coerceIn(0, blockPeaks.lastIndex)
                blockPeaks[bucket] = maxOf(blockPeaks[bucket], abs(input).coerceIn(0f, 1f))
            }

            var processed = if (input.isFinite()) {
                input * sampleGain
            } else {
                0f
            }

            if (!input.isFinite() || !processed.isFinite()) {
                if (channel in filters.indices) {
                    filters[channel].forEach { it.reset() }
                }
                processed = 0f
            } else if (config.enabled && config.graphicEqEnabled) {
                for (filter in filters[channel]) {
                    processed = filter.process(processed)
                }
            }

            if (!processed.isFinite()) {
                processed = 0f
            }

            if (config.enabled && config.limiterEnabled) {
                processed = applySoftLimiter(processed)
            }

            when (encoding) {
                C.ENCODING_PCM_16BIT -> {
                    val result = (processed * 32768f)
                        .toInt().coerceIn(-32768, 32767)
                    output.putShort(result.toShort())
                }
                C.ENCODING_PCM_FLOAT -> output.putFloat(processed)
                else -> Unit // Unsupported encodings are rejected by onConfigure().
            }

            sampleIndex++
        }

        output.flip()
        val previousLevels = visualizerLevels
        visualizerLevels = FloatArray(blockPeaks.size) { index ->
            (previousLevels[index] * 0.42f + blockPeaks[index] * 0.58f).coerceIn(0f, 1f)
        }
    }

    private fun applySoftLimiter(sample: Float): Float {
        val magnitude = abs(sample)
        if (magnitude <= 0.9f) return sample
        val t = ((magnitude - 0.9f) / 0.3f).coerceIn(0f, 1f)
        val limitedMagnitude = 0.9f + 0.3f * (t - t * t + t * t * t / 3f)
        return sign(sample) * limitedMagnitude
    }

    fun updatePreamp(valueDb: Float) {
        settings.setPreamp(valueDb)
    }
}
