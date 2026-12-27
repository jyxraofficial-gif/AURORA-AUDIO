package com.aurora.audio.dsp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PcmFrameRingBufferTest {
    @Test fun writesAndReadsInterleavedStereoFrames() {
        val ring = PcmFrameRingBuffer(4, 2)
        val input = floatArrayOf(1f, -1f, 2f, -2f, 3f, -3f)
        assertEquals(3, ring.write(input, frameCount = 3))
        val output = FloatArray(6)
        assertEquals(3, ring.read(output, frameCount = 3))
        assertArrayEquals(input, output, 0f)
    }

    @Test fun wrapsWithoutSplittingFrames() {
        val ring = PcmFrameRingBuffer(3, 2)
        assertEquals(2, ring.write(floatArrayOf(1f, 10f, 2f, 20f), frameCount = 2))
        val first = FloatArray(2)
        assertEquals(1, ring.read(first, frameCount = 1))
        assertArrayEquals(floatArrayOf(1f, 10f), first, 0f)
        assertEquals(2, ring.write(floatArrayOf(3f, 30f, 4f, 40f), frameCount = 2))
        val rest = FloatArray(6)
        assertEquals(3, ring.read(rest, frameCount = 3))
        assertArrayEquals(floatArrayOf(2f, 20f, 3f, 30f, 4f, 40f), rest, 0f)
    }

    @Test fun boundedOperationsReturnPartialFrameCounts() {
        val ring = PcmFrameRingBuffer(2, 1)
        assertEquals(2, ring.write(floatArrayOf(1f, 2f, 3f), frameCount = 3))
        assertEquals(0, ring.availableToWriteFrames)
        val output = FloatArray(3)
        assertEquals(2, ring.read(output, frameCount = 3))
        assertArrayEquals(floatArrayOf(1f, 2f, 0f), output, 0f)
    }

    @Test fun supportsNonZeroArrayOffsets() {
        val ring = PcmFrameRingBuffer(3, 2)
        assertEquals(2, ring.write(floatArrayOf(99f, 1f, 2f, 3f, 4f, 99f), 1, 2))
        val output = FloatArray(6) { -1f }
        assertEquals(2, ring.read(output, 1, 2))
        assertArrayEquals(floatArrayOf(-1f, -1f, 2f, 3f, 4f, -1f), output, 0f)
    }

    @Test fun clearResetsCapacityAndCounters() {
        val ring = PcmFrameRingBuffer(2, 1)
        ring.write(floatArrayOf(1f, 2f), frameCount = 2)
        ring.clear()
        assertEquals(2, ring.availableToWriteFrames)
        assertEquals(0, ring.availableToReadFrames)
    }
}
