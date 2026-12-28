package com.aurora.audio.dsp

import org.junit.Assert.*
import org.junit.Test

class PcmCaptureBufferTest {

    @Test
    fun acceptsAvailableFrames() {
        val buffer = PcmCaptureBuffer(4, 2)

        val accepted = buffer.offer(
            floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f),
            frameCount = 3
        )

        assertEquals(3, accepted)
        assertEquals(3, buffer.availableFrames)
    }

    @Test
    fun dropsOverflowWithoutBlocking() {
        val buffer = PcmCaptureBuffer(2, 2)

        val accepted = buffer.offer(
            FloatArray(8),
            frameCount = 4
        )

        assertEquals(2, accepted)
        assertEquals(2L, buffer.droppedFrames)
    }

    @Test
    fun pollPreservesInterleavedSamples() {
        val buffer = PcmCaptureBuffer(4, 2)
        val source = floatArrayOf(1f, 2f, 3f, 4f)

        buffer.offer(source, frameCount = 2)

        val output = FloatArray(4)
        assertEquals(2, buffer.poll(output, frameCount = 2))
        assertArrayEquals(source, output, 0.0001f)
    }

    @Test
    fun supportsPartialPoll() {
        val buffer = PcmCaptureBuffer(4, 2)

        buffer.offer(floatArrayOf(1f, 2f), frameCount = 1)

        val output = FloatArray(4)
        assertEquals(1, buffer.poll(output, frameCount = 2))
        assertArrayEquals(
            floatArrayOf(1f, 2f, 0f, 0f),
            output,
            0.0001f
        )
    }

    @Test
    fun closeRejectsFurtherOperations() {
        val buffer = PcmCaptureBuffer(4, 2)
        buffer.offer(floatArrayOf(1f, 2f), frameCount = 1)

        buffer.close()

        assertTrue(buffer.isClosed)
        assertEquals(0, buffer.offer(floatArrayOf(3f, 4f), frameCount = 1))
        assertEquals(0, buffer.poll(FloatArray(2), frameCount = 1))
    }

    @Test
    fun supportsSourceAndDestinationOffsets() {
        val buffer = PcmCaptureBuffer(4, 2)
        val source = floatArrayOf(99f, 99f, 1f, 2f, 3f, 4f, 99f, 99f)

        assertEquals(2, buffer.offer(source, offsetFrames = 1, frameCount = 2))

        val output = FloatArray(8)
        assertEquals(2, buffer.poll(output, offsetFrames = 1, frameCount = 2))

        assertArrayEquals(
            floatArrayOf(0f, 0f, 1f, 2f, 3f, 4f, 0f, 0f),
            output,
            0.0001f
        )
    }
}
