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

class AuroraDspVisualizerTest {

    private fun createProcessor(): AuroraDspProcessor {
        val processor = AuroraDspProcessor()
        processor.configure(
            AudioProcessor.AudioFormat(48000, 1, C.ENCODING_PCM_FLOAT)
        )
        processor.flush()
        processor.settings.update {
            it.copy(graphicEqEnabled = false, limiterEnabled = false)
        }
        return processor
    }

    private fun processSine(
        processor: AuroraDspProcessor,
        startSample: Int,
        count: Int
    ) {
        val input = ByteBuffer.allocate(count * 4)
            .order(ByteOrder.nativeOrder())

        repeat(count) { offset ->
            val sample = sin(
                2.0 * PI * 1000.0 * (startSample + offset) / 48000.0
            ).toFloat()
            input.putFloat(sample)
        }

        input.flip()
        processor.queueInput(input)
    }

    @Test
    fun visualizerWaitsForEnoughNewAudioFramesBeforeRunningSpectrum() {
        val processor = createProcessor()

        processSine(processor, startSample = 0, count = 511)

        assertTrue(
            "Visualizer should not publish a new spectrum for a tiny partial update",
            processor.visualizerSnapshot().all { it == 0f }
        )

        processSine(processor, startSample = 511, count = 513)

        val spectrum = processor.visualizerSnapshot()
        assertEquals(32, spectrum.size)
        assertTrue(
            "Visualizer should publish energy after the update interval",
            spectrum.any { it > 0.001f }
        )
    }
}
