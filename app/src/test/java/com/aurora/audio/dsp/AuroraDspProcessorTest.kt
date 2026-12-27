package com.aurora.audio.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AuroraDspProcessorTest {

    private fun createProcessor(
        encoding: Int = C.ENCODING_PCM_FLOAT,
        channels: Int = 1
    ): AuroraDspProcessor {
        val processor = AuroraDspProcessor()

        processor.configure(
            AudioProcessor.AudioFormat(48000, channels, encoding)
        )
        processor.flush()

        return processor
    }

    private fun processFloat(
        processor: AuroraDspProcessor,
        vararg samples: Float
    ): FloatArray {
        val input = ByteBuffer
            .allocate(samples.size * 4)
            .order(ByteOrder.nativeOrder())

        samples.forEach { input.putFloat(it) }
        input.flip()

        processor.queueInput(input)

        val output = processor.output
            .order(ByteOrder.nativeOrder())

        val result = FloatArray(output.remaining() / 4)

        for (i in result.indices) {
            result[i] = output.getFloat()
        }

        return result
    }

    @Test
    fun floatPcmPassesThroughWithoutGain() {
        val processor = createProcessor()

        val result = processFloat(
            processor, 0.25f, -0.5f, 0.75f
        )

        assertArrayEquals(
            floatArrayOf(0.25f, -0.5f, 0.75f),
            result,
            0.00001f
        )
    }

    @Test
    fun preampAmplifiesFloatSamples() {
        val processor = createProcessor()

        processor.updatePreamp(6.0206f)

        val result = processFloat(processor, 0.25f)

        assertEquals(0.5f, result[0], 0.001f)
    }

    @Test
    fun replayGainMultiplierIsAppliedBeforeLimiter() {
        val processor = createProcessor()
        processor.updateReplayGain(2f)
        val result = processFloat(processor, 0.25f)
        assertEquals(0.5f, result[0], 0.00001f)
    }

    @Test
    fun directSourceBypassesReplayGainAsWellAsDsp() {
        val processor = createProcessor()
        processor.updateReplayGain(2f)
        processor.settings.update { it.copy(enabled = false) }
        val result = processFloat(processor, 0.25f)
        assertEquals(0.25f, result[0], 0.00001f)
    }

    @Test
    fun limiterClampsPositiveFloatSamples() {
        val processor = createProcessor()

        processor.updatePreamp(12f)

        val result = processFloat(processor, 0.75f)

        assertEquals(1f, result[0], 0.00001f)
    }

    @Test
    fun limiterClampsNegativeFloatSamples() {
        val processor = createProcessor()

        processor.updatePreamp(12f)

        val result = processFloat(processor, -0.75f)

        assertEquals(-1f, result[0], 0.00001f)
    }

    @Test
    fun disabledDspBypassesPreampAndLimiter() {
        val processor = createProcessor()

        processor.settings.update {
            it.copy(
                enabled = false,
                preampDb = 12f,
                limiterEnabled = true
            )
        }

        val result = processFloat(processor, 0.75f)

        assertEquals(0.75f, result[0], 0.00001f)
    }

    @Test
    fun directSourcePreservesPcm16BytesExactly() {
        val processor = createProcessor(C.ENCODING_PCM_16BIT)
        processor.updateReplayGain(2f)
        processor.settings.update {
            it.copy(
                enabled = false,
                preampDb = 12f,
                outputGainDb = 6f,
                graphicEqEnabled = true,
                bandGainsDb = List(31) { 12f },
                limiterEnabled = true
            )
        }

        val sourceBytes = byteArrayOf(
            0x01, 0x00, 0x00, 0x80.toByte(),
            0xFF.toByte(), 0x7F, 0x34, 0x12
        )
        val input = ByteBuffer.allocateDirect(sourceBytes.size).order(ByteOrder.nativeOrder())
        input.put(sourceBytes)
        input.flip()

        processor.queueInput(input)
        val output = processor.output
        val actual = ByteArray(output.remaining())
        output.get(actual)

        assertArrayEquals("Direct Source must preserve PCM16 sample bytes", sourceBytes, actual)
    }

    @Test
    fun directSourcePreservesFloatPcmBitsExactly() {
        val processor = createProcessor(C.ENCODING_PCM_FLOAT)
        processor.updateReplayGain(3f)
        processor.settings.update {
            it.copy(enabled = false, preampDb = 12f, limiterEnabled = true)
        }

        val sourceBytes = byteArrayOf(
            0x00, 0x00, 0x80.toByte(), 0x3F,
            0x00, 0x00, 0xC0.toByte(), 0x7F
        )
        val input = ByteBuffer.allocateDirect(sourceBytes.size).order(ByteOrder.nativeOrder())
        input.put(sourceBytes)
        input.flip()

        processor.queueInput(input)
        val output = processor.output
        val actual = ByteArray(output.remaining())
        output.get(actual)

        assertArrayEquals("Direct Source must preserve float PCM bytes", sourceBytes, actual)
    }

    @Test
    fun directSourceBypassesEveryVeloraDspStage() {
        val processor = createProcessor()
        processor.settings.update { current ->
            current.copy(
                enabled = false,
                preampDb = 12f,
                outputGainDb = 6f,
                graphicEqEnabled = true,
                bandGainsDb = List(31) { 12f },
                lowShelfGainDb = 12f,
                highShelfGainDb = 12f,
                parametricEqEnabled = true,
                parametricEqBands = current.parametricEqBands.map { it.copy(enabled = true, gainDb = 12f) },
                phaseLinearizerEnabled = true,
                vinylCharacterEnabled = true,
                limiterEnabled = true
            )
        }
        val input = floatArrayOf(0.5f, -0.5f)
        val result = processFloat(processor, *input)
        assertEquals(input[0], result[0], 0f)
        assertEquals(input[1], result[1], 0f)
    }

    @Test
    fun pcm16ProcessingPreservesSilence() {
        val processor = createProcessor(C.ENCODING_PCM_16BIT)

        val input = ByteBuffer
            .allocate(4)
            .order(ByteOrder.nativeOrder())

        input.putShort(0.toShort())
        input.putShort(0.toShort())
        input.flip()

        processor.queueInput(input)

        val output = processor.output.order(ByteOrder.nativeOrder())

        assertEquals(0.toShort(), output.short)
        assertEquals(0.toShort(), output.short)
    }

    @Test
    fun pcm16PreampAmplifiesSamples() {
        val processor = createProcessor(C.ENCODING_PCM_16BIT)

        processor.updatePreamp(6.0206f)

        val input = ByteBuffer
            .allocate(2)
            .order(ByteOrder.nativeOrder())

        input.putShort(8192.toShort())
        input.flip()

        processor.queueInput(input)

        val output = processor.output.order(ByteOrder.nativeOrder())

        assertEquals(16384.toShort(), output.short)
    }

    @Test
    fun stereoFloatProcessesBothChannels() {
        val processor = createProcessor(
            C.ENCODING_PCM_FLOAT,
            channels = 2
        )

        val result = processFloat(
            processor, 0.25f, -0.5f
        )

        assertArrayEquals(
            floatArrayOf(0.25f, -0.5f),
            result,
            0.00001f
        )
    }

    @Test
    fun zeroGain31BandEqPreservesSineWave() {
        val sampleRate = 48000
        val processor = createProcessor()

        processor.settings.update {
            it.copy(
                enabled = true,
                preampDb = 0f,
                graphicEqEnabled = true,
                bandGainsDb = List(31) { 0f },
                limiterEnabled = false
            )
        }

        val sampleCount = sampleRate * 2
        val input = ByteBuffer
            .allocate(sampleCount * 4)
            .order(ByteOrder.nativeOrder())

        repeat(sampleCount) { index ->
            val sample = kotlin.math.sin(
                2.0 * Math.PI * 1000.0 * index / sampleRate
            ).toFloat()
            input.putFloat(sample)
        }

        input.flip()
        processor.queueInput(input)

        val output = processor.output.order(ByteOrder.nativeOrder())
        var inputSquares = 0.0
        var outputSquares = 0.0
        var measured = 0

        repeat(sampleCount) { index ->
            val actual = output.float
            assertTrue("Non-finite output at sample $index", actual.isFinite())

            if (index >= sampleRate) {
                val expected = kotlin.math.sin(
                    2.0 * Math.PI * 1000.0 * index / sampleRate
                )
                inputSquares += expected * expected
                outputSquares += actual.toDouble() * actual
                measured++
            }
        }

        val inputRms = kotlin.math.sqrt(inputSquares / measured)
        val outputRms = kotlin.math.sqrt(outputSquares / measured)

        assertEquals(
            "Zero-gain 31-band EQ should preserve the signal",
            inputRms,
            outputRms,
            0.001
        )
    }

    private fun measureProcessorRms(
        processor: AuroraDspProcessor,
        frequency: Double
    ): Double {
        val sampleRate = 48000
        val sampleCount = sampleRate * 2

        val input = ByteBuffer
            .allocate(sampleCount * 4)
            .order(ByteOrder.nativeOrder())

        repeat(sampleCount) { index ->
            input.putFloat(
                kotlin.math.sin(
                    2.0 * Math.PI * frequency * index / sampleRate
                ).toFloat()
            )
        }

        input.flip()
        processor.queueInput(input)

        val output = processor.output.order(ByteOrder.nativeOrder())
        var squares = 0.0
        var measured = 0

        repeat(sampleCount) { index ->
            val value = output.float
            assertTrue("Non-finite output at sample $index", value.isFinite())

            if (index >= sampleRate) {
                squares += value.toDouble() * value
                measured++
            }
        }

        return kotlin.math.sqrt(squares / measured)
    }

    @Test
    fun boostedBandIncreasesTargetFrequency() {
        val processor = createProcessor()

        processor.settings.update {
            it.copy(
                graphicEqEnabled = true,
                bandGainsDb = List(31) { index ->
                    if (index == 17) 6f else 0f
                },
                limiterEnabled = false
            )
        }

        val outputRms = measureProcessorRms(processor, 1000.0)
        val inputRms = 1.0 / kotlin.math.sqrt(2.0)

        assertTrue(
            "Boosted 1 kHz band should increase output",
            outputRms > inputRms * 1.5
        )
    }

    @Test
    fun cutBandReducesTargetFrequency() {
        val processor = createProcessor()

        processor.settings.update {
            it.copy(
                graphicEqEnabled = true,
                bandGainsDb = List(31) { index ->
                    if (index == 17) -6f else 0f
                },
                limiterEnabled = false
            )
        }

        val outputRms = measureProcessorRms(processor, 1000.0)
        val inputRms = 1.0 / kotlin.math.sqrt(2.0)

        assertTrue(
            "Cut 1 kHz band should reduce output",
            outputRms < inputRms * 0.8
        )
    }



    @Test
    fun boostedBandDoesNotStronglyAffectNeighboringFrequencies() {
        val inputRms = 1.0 / kotlin.math.sqrt(2.0)

        val processor500 = createProcessor()
        processor500.settings.update {
            it.copy(
                graphicEqEnabled = true,
                bandGainsDb = List(31) { index ->
                    if (index == 17) 6f else 0f
                },
                limiterEnabled = false
            )
        }

        val processor2000 = createProcessor()
        processor2000.settings.update {
            it.copy(
                graphicEqEnabled = true,
                bandGainsDb = List(31) { index ->
                    if (index == 17) 6f else 0f
                },
                limiterEnabled = false
            )
        }

        val ratio500 = measureProcessorRms(processor500, 500.0) / inputRms
        val ratio2000 = measureProcessorRms(processor2000, 2000.0) / inputRms

        assertTrue(
            "500 Hz should remain close to its original level: ratio=$ratio500",
            kotlin.math.abs(ratio500 - 1.0) < 0.02
        )

        assertTrue(
            "2 kHz should remain close to its original level: ratio=$ratio2000",
            kotlin.math.abs(ratio2000 - 1.0) < 0.02
        )
    }


    @Test
    fun stereoEqKeepsChannelsIndependent() {
        val sampleRate = 48000
        val sampleCount = sampleRate * 2
        val processor = createProcessor(
            C.ENCODING_PCM_FLOAT,
            channels = 2
        )

        processor.settings.update {
            it.copy(
                graphicEqEnabled = true,
                bandGainsDb = List(31) { index ->
                    if (index == 17) 6f else 0f
                },
                limiterEnabled = false
            )
        }

        val input = ByteBuffer
            .allocate(sampleCount * 2 * 4)
            .order(ByteOrder.nativeOrder())

        repeat(sampleCount) { index ->
            val left = kotlin.math.sin(
                2.0 * Math.PI * 1000.0 * index / sampleRate
            ).toFloat()

            input.putFloat(left)
            input.putFloat(0f)
        }

        input.flip()
        processor.queueInput(input)

        val output = processor.output.order(ByteOrder.nativeOrder())
        var leftSquares = 0.0
        var rightSquares = 0.0
        var measured = 0

        repeat(sampleCount) { index ->
            val left = output.float
            val right = output.float

            assertTrue("Non-finite left output", left.isFinite())
            assertTrue("Non-finite right output", right.isFinite())

            if (index >= sampleRate) {
                leftSquares += left.toDouble() * left
                rightSquares += right.toDouble() * right
                measured++
            }
        }

        val leftRms = kotlin.math.sqrt(leftSquares / measured)
        val rightRms = kotlin.math.sqrt(rightSquares / measured)

        assertTrue(
            "Left channel should receive the EQ boost: RMS=$leftRms",
            leftRms > 1.0
        )

        assertTrue(
            "Right channel should remain silent: RMS=$rightRms",
            rightRms < 0.000001
        )
    }

    @Test
    fun nonFiniteFloatSamplesBecomeSilence() {
        val processor = createProcessor()
        processor.settings.update {
            it.copy(graphicEqEnabled = false, limiterEnabled = false)
        }

        val result = processFloat(
            processor, Float.NaN, Float.POSITIVE_INFINITY,
            Float.NEGATIVE_INFINITY
        )

        assertArrayEquals(floatArrayOf(0f, 0f, 0f), result, 0f)
    }

    @Test
    fun validSamplesRecoverAfterNonFiniteInput() {
        val processor = createProcessor()
        processor.settings.update {
            it.copy(graphicEqEnabled = false, limiterEnabled = false)
        }

        val result = processFloat(
            processor, Float.NaN, 0.25f, -0.5f
        )

        assertArrayEquals(
            floatArrayOf(0f, 0.25f, -0.5f), result, 0.00001f
        )
    }

    @Test
    fun nonFiniteStereoSampleDoesNotCorruptOtherChannel() {
        val processor = createProcessor(channels = 2)
        processor.settings.update {
            it.copy(graphicEqEnabled = false, limiterEnabled = false)
        }

        val result = processFloat(
            processor, Float.NaN, 0.75f, 0.5f, Float.POSITIVE_INFINITY
        )

        assertArrayEquals(
            floatArrayOf(0f, 0.75f, 0.5f, 0f),
            result,
            0.00001f
        )
    }

    @Test
    fun limiterClampsExtremeFiniteFloatSamples() {
        val processor = createProcessor()
        processor.settings.update {
            it.copy(
                graphicEqEnabled = false,
                limiterEnabled = true,
                preampDb = 0f
            )
        }

        val result = processFloat(
            processor, Float.MAX_VALUE, -Float.MAX_VALUE
        )

        assertArrayEquals(floatArrayOf(1f, -1f), result, 0f)
    }

    @Test
    fun limiterDisabledPreservesFiniteFloatAboveOne() {
        val processor = createProcessor()
        processor.settings.update {
            it.copy(
                graphicEqEnabled = false,
                limiterEnabled = false,
                preampDb = 0f
            )
        }

        val result = processFloat(processor, 1.5f, -2f)

        assertArrayEquals(
            floatArrayOf(1.5f, -2f), result, 0.00001f
        )
    }

    @Test
    fun pcm16OutputSaturatesAtValidSampleLimits() {
        val processor = createProcessor(C.ENCODING_PCM_16BIT)
        processor.updatePreamp(12f)

        val input = ByteBuffer.allocate(4).order(ByteOrder.nativeOrder())
        input.putShort(32767.toShort())
        input.putShort((-32768).toShort())
        input.flip()

        processor.queueInput(input)

        val output = processor.output.order(ByteOrder.nativeOrder())

        assertEquals(32767.toShort(), output.short)
        assertEquals((-32768).toShort(), output.short)
    }

    @Test
    fun disablingAndReenablingDspResetsFilterHistory() {
        fun configureEq(processor: AuroraDspProcessor, enabled: Boolean) {
            processor.settings.update {
                it.copy(
                    enabled = enabled,
                    graphicEqEnabled = true,
                    bandGainsDb = List(31) { index -> if (index == 17) 6f else 0f },
                    limiterEnabled = false
                )
            }
        }

        val toggled = createProcessor()
        val fresh = createProcessor()
        configureEq(toggled, true)
        configureEq(fresh, true)

        processFloat(toggled, *FloatArray(256) { 0.8f })
        configureEq(toggled, false)
        processFloat(toggled, *FloatArray(256) { 0f })
        configureEq(toggled, true)

        val toggledOutput = processFloat(toggled, 0.25f, -0.25f, 0.5f)
        val freshOutput = processFloat(fresh, 0.25f, -0.25f, 0.5f)

        assertArrayEquals(
            "Re-enabled DSP should start with clean filter history",
            freshOutput,
            toggledOutput,
            0.000001f
        )
    }

    @Test
    fun limiterUsesSmoothKneeBeforeSafetyCeiling() {
        val processor = createProcessor()
        processor.settings.update {
            it.copy(
                enabled = true,
                graphicEqEnabled = false,
                preampDb = 0f,
                limiterEnabled = true
            )
        }

        val output = processFloat(processor, 0.9f, 1.05f, 1.2f, 1.5f, -1.05f)
        assertEquals(0.9f, output[0], 0.00001f)
        assertTrue("Soft-knee output should be above threshold", output[1] > 0.9f)
        assertTrue("Soft-knee output should remain below ceiling", output[1] < 1f)
        assertEquals(1f, output[2], 0.00001f)
        assertEquals(1f, output[3], 0.00001f)
        assertEquals(-output[1], output[4], 0.00001f)
    }


    @Test fun lowShelfBoostIncreasesLowFrequency() {
        val boosted = createProcessor(); boosted.settings.update { it.copy(graphicEqEnabled = true, lowShelfGainDb = 6f, limiterEnabled = false) }
        val flat = createProcessor(); flat.settings.update { it.copy(graphicEqEnabled = true, limiterEnabled = false) }
        assertTrue(measureProcessorRms(boosted, 60.0) > measureProcessorRms(flat, 60.0) * 1.5)
    }
    @Test fun highShelfBoostIncreasesHighFrequency() {
        val boosted = createProcessor(); boosted.settings.update { it.copy(graphicEqEnabled = true, highShelfGainDb = 6f, limiterEnabled = false) }
        val flat = createProcessor(); flat.settings.update { it.copy(graphicEqEnabled = true, limiterEnabled = false) }
        assertTrue(measureProcessorRms(boosted, 14000.0) > measureProcessorRms(flat, 14000.0) * 1.5)
    }
}
