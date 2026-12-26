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
    private val fftSize = 512
    private val fftSamples = FloatArray(fftSize)
    private val fftReal = FloatArray(fftSize)
    private val fftImaginary = FloatArray(fftSize)
    private val fftWindow = FloatArray(fftSize) { index ->
        (0.5 - 0.5 * kotlin.math.cos(
            2.0 * Math.PI * index / (fftSize - 1)
        )).toFloat()
    }
    private val spectrumBandRanges = Array(32) { band ->
        val low = kotlin.math.floor(
            Math.pow(fftSize / 2.0, band / 32.0)
        ).toInt().coerceAtLeast(1)
        val high = kotlin.math.floor(
            Math.pow(fftSize / 2.0, (band + 1) / 32.0)
        ).toInt().coerceAtLeast(low + 1).coerceAtMost(fftSize / 2)
        intArrayOf(low, high)
    }
    private var fftWriteIndex = 0
    private var samplesSinceSpectrum = 0
    private val visualizerUpdateInterval = 1024
    private var visualizerFrameSamples = FloatArray(2)
    private var activeFilterBands = IntArray(0)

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
        visualizerFrameSamples = FloatArray(channels.coerceAtLeast(1))
        fftSamples.fill(0f)
        fftReal.fill(0f)
        fftImaginary.fill(0f)
        fftWriteIndex = 0
        samplesSinceSpectrum = 0
        activeFilterBands = IntArray(0)
        visualizerLevels.fill(0f)
        previousGains = null
        previousEqEnabled = false
        previousDspEnabled = false
    }

    private fun updateFilters(config: DspConfig) {
        if (previousGains == config.bandGainsDb &&
            previousEqEnabled == config.graphicEqEnabled
        ) return

        val rate = inputAudioFormat.sampleRate

        activeFilterBands = if (config.graphicEqEnabled) {
            config.bandGainsDb.indices
                .filter { kotlin.math.abs(config.bandGainsDb[it]) > 0.0001f }
                .toIntArray()
        } else {
            IntArray(0)
        }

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
        while (inputBuffer.hasRemaining()) {
            val channel = sampleIndex % channels
            val input = when (encoding) {
                C.ENCODING_PCM_16BIT -> inputBuffer.short / 32768f
                C.ENCODING_PCM_FLOAT -> inputBuffer.float
                else -> 0f
            }

            visualizerFrameSamples[channel] = if (input.isFinite()) input else 0f
            if (channel == channels - 1) {
                var monoSample = 0f
                for (frameChannel in visualizerFrameSamples.indices) {
                    monoSample += visualizerFrameSamples[frameChannel]
                }
                fftSamples[fftWriteIndex] = (monoSample / visualizerFrameSamples.size)
                    .coerceIn(-1f, 1f)
                fftWriteIndex = (fftWriteIndex + 1) % fftSize
                samplesSinceSpectrum++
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
            } else if (
                config.enabled &&
                config.graphicEqEnabled &&
                activeFilterBands.isNotEmpty()
            ) {
                val channelFilters = filters[channel]
                for (band in activeFilterBands) {
                    processed = channelFilters[band].process(processed)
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
        // The visualizer is consumed at display rates, not audio-buffer rates.
        // Avoid repeating an FFT when the ring buffer has barely advanced.
        if (samplesSinceSpectrum >= visualizerUpdateInterval) {
            samplesSinceSpectrum %= visualizerUpdateInterval
            // Publish the completed spectrum buffer to snapshot readers.
            visualizerLevels = calculateSpectrum()
        }
    }

    /**
     * Builds 32 logarithmically spaced frequency bands from the same PCM frames
     * being sent to the output. This is a real FFT spectrum, not time-bucket peaks.
     */
    private fun calculateSpectrum(): FloatArray {
        val real = fftReal
        val imaginary = fftImaginary
        real.fill(0f)
        imaginary.fill(0f)

        for (index in 0 until fftSize) {
            val sample = fftSamples[(fftWriteIndex + index) % fftSize]
            real[index] = sample * fftWindow[index]
        }

        var j = 0
        for (i in 1 until fftSize) {
            var bit = fftSize shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val temp = real[i]; real[i] = real[j]; real[j] = temp
                val tempImaginary = imaginary[i]
                imaginary[i] = imaginary[j]
                imaginary[j] = tempImaginary
            }
        }

        var length = 2
        while (length <= fftSize) {
            val angle = -2.0 * Math.PI / length
            val stepReal = kotlin.math.cos(angle).toFloat()
            val stepImaginary = kotlin.math.sin(angle).toFloat()
            var start = 0
            while (start < fftSize) {
                var twiddleReal = 1f
                var twiddleImaginary = 0f
                for (offset in 0 until length / 2) {
                    val even = start + offset
                    val odd = even + length / 2
                    val oddReal = real[odd] * twiddleReal -
                        imaginary[odd] * twiddleImaginary
                    val oddImaginary = real[odd] * twiddleImaginary +
                        imaginary[odd] * twiddleReal
                    real[odd] = real[even] - oddReal
                    imaginary[odd] = imaginary[even] - oddImaginary
                    real[even] += oddReal
                    imaginary[even] += oddImaginary
                    val nextReal = twiddleReal * stepReal -
                        twiddleImaginary * stepImaginary
                    twiddleImaginary = twiddleReal * stepImaginary +
                        twiddleImaginary * stepReal
                    twiddleReal = nextReal
                }
                start += length
            }
            length = length shl 1
        }

        val previous = visualizerLevels
        for (band in 0 until 32) {
            val low = spectrumBandRanges[band][0]
            val high = spectrumBandRanges[band][1]
            var power = 0f
            var bins = 0
            for (bin in low until high) {
                val magnitude = kotlin.math.sqrt(
                    real[bin] * real[bin] + imaginary[bin] * imaginary[bin]
                ) / (fftSize * 0.25f)
                power += magnitude * magnitude
                bins++
            }
            val rms = if (bins == 0) 0f else kotlin.math.sqrt(power / bins)
            val target = (rms * 5.5f).coerceIn(0f, 1f)
            val old = previous[band]
            previous[band] = if (target >= old) old * 0.32f + target * 0.68f
                else old * 0.84f + target * 0.16f
        }
        return previous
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
