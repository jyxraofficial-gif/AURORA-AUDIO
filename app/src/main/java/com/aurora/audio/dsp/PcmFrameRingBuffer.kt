package com.aurora.audio.dsp

import java.util.concurrent.atomic.AtomicLong

/**
 * Bounded single-producer/single-consumer PCM ring buffer.
 *
 * Frames are interleaved and never split across an operation. The producer must be the only
 * caller of [write], and the consumer the only caller of [read]. This keeps the audio-thread
 * path lock-free and prevents unbounded buffering during decoder stalls.
 *
 * [clear] is a lifecycle operation: call only after producer and consumer have stopped.
 */
class PcmFrameRingBuffer(
    val capacityFrames: Int,
    val channelCount: Int
) {
    private val samples: FloatArray
    private val readFrame = AtomicLong(0L)
    private val writeFrame = AtomicLong(0L)

    init {
        require(capacityFrames > 0) { "capacityFrames must be positive" }
        require(channelCount > 0) { "channelCount must be positive" }
        require(capacityFrames.toLong() * channelCount <= Int.MAX_VALUE) {
            "PCM ring buffer is too large"
        }
        samples = FloatArray(capacityFrames * channelCount)
    }

    val availableToReadFrames: Int
        get() = (writeFrame.get() - readFrame.get()).coerceIn(0L, capacityFrames.toLong()).toInt()

    val availableToWriteFrames: Int
        get() = capacityFrames - availableToReadFrames

    val isEmpty: Boolean
        get() = availableToReadFrames == 0

    val isFull: Boolean
        get() = availableToWriteFrames == 0

    val fillRatio: Float
        get() = availableToReadFrames.toFloat() / capacityFrames

    /** Copies up to [frameCount] complete frames. Returns the number accepted. */
    fun write(source: FloatArray, sourceOffsetFrames: Int = 0, frameCount: Int): Int {
        require(sourceOffsetFrames >= 0 && frameCount >= 0)
        val sourceOffset = sourceOffsetFrames.toLong() * channelCount
        val requested = frameCount.toLong() * channelCount
        require(sourceOffset + requested <= source.size) { "Source buffer is too small" }

        val read = readFrame.get()
        val write = writeFrame.get()
        val free = (capacityFrames.toLong() - (write - read))
            .coerceIn(0L, capacityFrames.toLong())
        val accepted = minOf(frameCount.toLong(), free).toInt()
        val start = (write % capacityFrames).toInt()
        val firstFrames = minOf(accepted, capacityFrames - start)
        val firstSamples = firstFrames * channelCount
        val sourceStart = sourceOffsetFrames * channelCount
        source.copyInto(samples, start * channelCount, sourceStart, sourceStart + firstSamples)
        val remainingSamples = (accepted - firstFrames) * channelCount
        if (remainingSamples > 0) {
            source.copyInto(samples, 0, sourceStart + firstSamples, sourceStart + firstSamples + remainingSamples)
        }
        writeFrame.lazySet(write + accepted)
        return accepted
    }

    /** Copies up to [frameCount] complete frames. Returns the number copied. */
    fun read(destination: FloatArray, destinationOffsetFrames: Int = 0, frameCount: Int): Int {
        require(destinationOffsetFrames >= 0 && frameCount >= 0)
        val destinationOffset = destinationOffsetFrames.toLong() * channelCount
        val requested = frameCount.toLong() * channelCount
        require(destinationOffset + requested <= destination.size) {
            "Destination buffer is too small"
        }

        val read = readFrame.get()
        val write = writeFrame.get()
        val available = (write - read).coerceIn(0L, capacityFrames.toLong())
        val copied = minOf(frameCount.toLong(), available).toInt()
        val start = (read % capacityFrames).toInt()
        val firstFrames = minOf(copied, capacityFrames - start)
        val firstSamples = firstFrames * channelCount
        val destinationStart = destinationOffsetFrames * channelCount
        samples.copyInto(destination, destinationStart, start * channelCount, start * channelCount + firstSamples)
        val remainingSamples = (copied - firstFrames) * channelCount
        if (remainingSamples > 0) {
            samples.copyInto(destination, destinationStart + firstSamples, 0, remainingSamples)
        }
        readFrame.lazySet(read + copied)
        return copied
    }

    /** Reset only after both sides have stopped; not safe concurrently with read/write. */
    fun clear() {
        readFrame.set(0L)
        writeFrame.set(0L)
    }
}
