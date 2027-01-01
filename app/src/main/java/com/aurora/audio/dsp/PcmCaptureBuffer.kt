package com.aurora.audio.dsp

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Bounded PCM transport for a decoder-to-mixer pipeline.
 *
 * Single producer and single consumer only.
 * The producer never waits for the consumer.
 */
class PcmCaptureBuffer(
    capacityFrames: Int,
    channelCount: Int
) {
    private val ring = PcmFrameRingBuffer(capacityFrames, channelCount)
    private val closed = AtomicBoolean(false)
    private val droppedFramesCounter = AtomicLong(0L)

    val channelCount: Int = channelCount

    val availableFrames: Int
        get() = ring.availableToReadFrames

    val freeFrames: Int
        get() = ring.availableToWriteFrames

    val droppedFrames: Long
        get() = droppedFramesCounter.get()

    val isClosed: Boolean
        get() = closed.get()

    init {
        require(capacityFrames > 0)
        require(channelCount > 0)
    }

    /**
     * Writes as many complete frames as the buffer can accept.
     * Returns the number of accepted frames.
     */
    fun offer(
        samples: FloatArray,
        offsetFrames: Int = 0,
        frameCount: Int
    ): Int {
        require(offsetFrames >= 0)
        require(frameCount >= 0)

        if (closed.get()) return 0

        val accepted = ring.write(samples, offsetFrames, frameCount)
        droppedFramesCounter.addAndGet((frameCount - accepted).toLong())
        return accepted
    }

    /**
     * Reads available complete frames without waiting.
     */
    fun poll(
        destination: FloatArray,
        offsetFrames: Int = 0,
        frameCount: Int
    ): Int {
        require(offsetFrames >= 0)
        require(frameCount >= 0)

        if (closed.get()) return 0

        return ring.read(destination, offsetFrames, frameCount)
    }

    /**
     * Lifecycle operation. Stop producer and consumer before closing.
     */
    fun close() {
        closed.set(true)
    }
}
