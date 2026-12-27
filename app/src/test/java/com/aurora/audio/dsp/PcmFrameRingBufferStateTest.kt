package com.aurora.audio.dsp

import org.junit.Assert.*
import org.junit.Test

class PcmFrameRingBufferStateTest {

    @Test
    fun startsEmpty() {
        val buffer = PcmFrameRingBuffer(8, 2)

        assertTrue(buffer.isEmpty)
        assertFalse(buffer.isFull)
        assertEquals(0f, buffer.fillRatio, 0.001f)
    }

    @Test
    fun reportsFullAfterCapacityIsWritten() {
        val buffer = PcmFrameRingBuffer(4, 2)

        assertEquals(4, buffer.write(FloatArray(8), frameCount = 4))

        assertTrue(buffer.isFull)
        assertFalse(buffer.isEmpty)
        assertEquals(1f, buffer.fillRatio, 0.001f)
    }

    @Test
    fun reportsPartialFill() {
        val buffer = PcmFrameRingBuffer(8, 2)

        buffer.write(FloatArray(8), frameCount = 4)

        assertEquals(0.5f, buffer.fillRatio, 0.001f)
        assertEquals(4, buffer.availableToReadFrames)
        assertEquals(4, buffer.availableToWriteFrames)
    }

    @Test
    fun becomesEmptyAfterReadingAllFrames() {
        val buffer = PcmFrameRingBuffer(4, 2)

        buffer.write(FloatArray(8), frameCount = 4)
        buffer.read(FloatArray(8), frameCount = 4)

        assertTrue(buffer.isEmpty)
        assertEquals(0f, buffer.fillRatio, 0.001f)
    }

    @Test
    fun wraparoundPreservesFrameOrder() {
        val buffer = PcmFrameRingBuffer(4, 2)

        val first = floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f)
        assertEquals(3, buffer.write(first, frameCount = 3))

        val discarded = FloatArray(4)
        assertEquals(2, buffer.read(discarded, frameCount = 2))

        val second = floatArrayOf(7f, 8f, 9f, 10f)
        assertEquals(2, buffer.write(second, frameCount = 2))

        val output = FloatArray(6)
        assertEquals(3, buffer.read(output, frameCount = 3))

        assertArrayEquals(
            floatArrayOf(5f, 6f, 7f, 8f, 9f, 10f),
            output,
            0.0001f
        )
    }

    @Test
    fun partialWriteDoesNotExceedCapacity() {
        val buffer = PcmFrameRingBuffer(2, 2)

        assertEquals(2, buffer.write(FloatArray(8), frameCount = 4))
        assertEquals(0, buffer.availableToWriteFrames)
    }
}
