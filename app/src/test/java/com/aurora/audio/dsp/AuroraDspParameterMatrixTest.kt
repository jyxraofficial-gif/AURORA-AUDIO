package com.aurora.audio.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/**
 * Exercises the processor across the sample-rate, channel-count, PCM-format,
 * and EQ-gain combinations expected from real Android audio tracks.
 */
class AuroraDspParameterMatrixTest {

    @Test
    fun allSupportedFormatsRemainFiniteAndFrameAlignedAcrossParameterMatrix() {
        val sampleRates = listOf(16_000, 44_100, 48_000, 96_000)
        val channelCounts = listOf(1, 2, 6)
        val encodings = listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT)
        val frameCount = 4096

        for (sampleRate in sampleRates) {
            for (channels in channelCounts) {
                for (encoding in encodings) {
                    val processor = AuroraDspProcessor()
                    val inputFormat = AudioProcessor.AudioFormat(
                        sampleRate,
                        channels,
                        encoding
                    )
                    assertEquals(inputFormat, processor.configure(inputFormat))
                    processor.flush()
                    processor.settings.update {
                        it.copy(
                            enabled = true,
                            graphicEqEnabled = true,
                            bandGainsDb = List(31) { index ->
                                if (index % 2 == 0) 12f else -12f
                            },
                            preampDb = 3f,
                            limiterEnabled = true
                        )
                    }

                    val bytesPerSample = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
                    val input = ByteBuffer
                        .allocate(frameCount * channels * bytesPerSample)
                        .order(ByteOrder.nativeOrder())

                    repeat(frameCount) { frame ->
                        repeat(channels) { channel ->
                            val frequency = 110.0 + channel * 73.0
                            val sample = (
                                0.7 * sin(2.0 * PI * frequency * frame / sampleRate)
                            ).toFloat()
                            if (encoding == C.ENCODING_PCM_FLOAT) {
                                input.putFloat(sample)
                            } else {
                                input.putShort((sample * 32767f).toInt().toShort())
                            }
                        }
                    }

                    input.flip()
                    processor.queueInput(input)
                    val output = processor.output.order(ByteOrder.nativeOrder())

                    assertEquals(
                        "Output byte count mismatch: rate=$sampleRate channels=$channels encoding=$encoding",
                        frameCount * channels * bytesPerSample,
                        output.remaining()
                    )

                    repeat(frameCount * channels) { sampleIndex ->
                        val value = if (encoding == C.ENCODING_PCM_FLOAT) {
                            output.float
                        } else {
                            output.short / 32768f
                        }
                        assertTrue(
                            "Non-finite output: rate=$sampleRate channels=$channels encoding=$encoding sample=$sampleIndex",
                            value.isFinite()
                        )
                        assertTrue(
                            "Limiter exceeded bounds: rate=$sampleRate channels=$channels encoding=$encoding sample=$sampleIndex value=$value",
                            value in -1f..1f
                        )
                    }
                }
            }
        }
    }

    @Test
    fun disabledDspBypassesGraphicEqForEverySupportedPcmEncoding() {
        for (encoding in listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT)) {
            val processor = AuroraDspProcessor()
            val format = AudioProcessor.AudioFormat(48_000, 2, encoding)
            processor.configure(format)
            processor.flush()
            processor.settings.update {
                it.copy(
                    enabled = false,
                    graphicEqEnabled = true,
                    preampDb = 12f,
                    bandGainsDb = List(31) { 12f },
                    limiterEnabled = true
                )
            }

            val input = ByteBuffer.allocate(8).order(ByteOrder.nativeOrder())
            if (encoding == C.ENCODING_PCM_FLOAT) {
                input.putFloat(0.25f).putFloat(-0.5f)
            } else {
                input.putShort(8192.toShort()).putShort((-16384).toShort())
            }
            input.flip()
            processor.queueInput(input)

            val output = processor.output.order(ByteOrder.nativeOrder())
            if (encoding == C.ENCODING_PCM_FLOAT) {
                assertEquals(0.25f, output.float, 0.00001f)
                assertEquals(-0.5f, output.float, 0.00001f)
            } else {
                assertEquals(8192.toShort(), output.short)
                assertEquals((-16384).toShort(), output.short)
            }
            assertEquals(0, output.remaining())
        }
    }
    @Test
    fun rapidParameterChangesRemainFiniteAcrossBufferBoundaries() {
        val processor = AuroraDspProcessor()
        val format = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT)
        processor.configure(format)
        processor.flush()

        repeat(200) { block ->
            processor.settings.update {
                it.copy(
                    enabled = block % 5 != 0,
                    graphicEqEnabled = block % 3 != 0,
                    preampDb = if (block % 2 == 0) 12f else -24f,
                    bandGainsDb = List(31) { index ->
                        if ((index + block) % 2 == 0) 12f else -12f
                    },
                    limiterEnabled = block % 4 != 0
                )
            }

            val input = ByteBuffer.allocate(512 * 2 * 4)
                .order(ByteOrder.nativeOrder())
            repeat(512) { frame ->
                val left = (0.9 * sin(2.0 * PI * 997.0 * (block * 512 + frame) / 48_000.0)).toFloat()
                val right = (0.8 * sin(2.0 * PI * 311.0 * (block * 512 + frame) / 48_000.0)).toFloat()
                input.putFloat(left).putFloat(right)
            }
            input.flip()
            processor.queueInput(input)

            val output = processor.output.order(ByteOrder.nativeOrder())
            assertEquals(512 * 2 * 4, output.remaining())
            repeat(512 * 2) { sample ->
                val value = output.float
                assertTrue("Invalid sample at block=$block index=$sample", value.isFinite())
                if (block % 5 != 0 && block % 4 != 0) {
                    assertTrue(
                        "Limiter exceeded bounds at block=$block index=$sample value=$value",
                        value in -1f..1f
                    )
                }
            }
        }
    }

    @Test
    fun unsupportedPcmEncodingIsRejectedDuringConfiguration() {
        val processor = AuroraDspProcessor()
        val unsupportedFormat = AudioProcessor.AudioFormat(
            48_000,
            2,
            C.ENCODING_PCM_8BIT
        )

        assertEquals(
            AudioProcessor.AudioFormat.NOT_SET,
            processor.configure(unsupportedFormat)
        )
    }

    @Test
    fun disabledFloatDspPreservesSamplesOutsideNominalAudioRange() {
        val processor = AuroraDspProcessor()
        val format = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT)
        processor.configure(format)
        processor.flush()
        processor.settings.update {
            it.copy(
                enabled = false,
                graphicEqEnabled = true,
                preampDb = 12f,
                bandGainsDb = List(31) { 12f },
                limiterEnabled = true
            )
        }

        val input = ByteBuffer.allocate(8).order(ByteOrder.nativeOrder())
        input.putFloat(1.25f).putFloat(-1.5f).flip()
        processor.queueInput(input)

        val output = processor.output.order(ByteOrder.nativeOrder())
        assertEquals(1.25f, output.float, 0f)
        assertEquals(-1.5f, output.float, 0f)
        assertEquals(0, output.remaining())
    }

}
