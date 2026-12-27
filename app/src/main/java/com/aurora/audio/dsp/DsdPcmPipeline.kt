package com.aurora.audio.dsp

import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Reads interleaved mono/stereo DSD bits from an already validated container payload. */
class RawDsdReader(
    private val file: RandomAccessFile,
    private val header: DsdFileHeader
) {
    private val bytesPerChannelBlock = if (header.container == DsdFileHeader.Container.DSF) 4096 else 0
    private var samplePosition = 0L
    private val cachedByteIndices = LongArray(header.channels) { -1L }
    private val cachedBytes = IntArray(header.channels)

    fun seek(sample: Long) {
        require(sample in 0..header.sampleCountPerChannel)
        samplePosition = sample
        cachedByteIndices.fill(-1L)
    }

    fun position(): Long = samplePosition

    /** Allocating convenience API. Prefer readFrameInto() in streaming playback. */
    fun readFrame(): FloatArray? {
        val result = FloatArray(header.channels)
        return if (readFrameInto(result)) result else null
    }

    /**
     * Reads one DSD bit per channel into a caller-owned buffer, returning -1.0 or +1.0.
     * Reuses cached source bytes so sequential reading performs one I/O read per byte.
     */
    fun readFrameInto(target: FloatArray, targetOffset: Int = 0): Boolean {
        require(targetOffset >= 0 && targetOffset.toLong() + header.channels <= target.size)
        if (samplePosition >= header.sampleCountPerChannel) return false
        val byteIndex = samplePosition / 8L
        val bitInByte = (samplePosition % 8L).toInt()
        for (channel in 0 until header.channels) {
            if (cachedByteIndices[channel] != byteIndex) {
                cachedBytes[channel] = readChannelByte(channel, byteIndex)
                cachedByteIndices[channel] = byteIndex
            }
            val bitIndex = if (header.lsbFirst) bitInByte else 7 - bitInByte
            target[targetOffset + channel] =
                if (((cachedBytes[channel] ushr bitIndex) and 1) == 1) 1f else -1f
        }
        samplePosition++
        return true
    }

    /** Reads up to [frameCapacity] interleaved DSD frames into caller-owned storage. */
    fun readFramesInto(targetInterleaved: FloatArray, frameCapacity: Int): Int {
        require(frameCapacity >= 0)
        require(frameCapacity.toLong() * header.channels <= targetInterleaved.size)
        var framesRead = 0
        while (framesRead < frameCapacity &&
            readFrameInto(targetInterleaved, framesRead * header.channels)
        ) {
            framesRead++
        }
        return framesRead
    }

    private fun readChannelByte(channel: Int, byteInChannel: Long): Int {
        val offset = if (header.container == DsdFileHeader.Container.DSF) {
            val block = byteInChannel / bytesPerChannelBlock
            val withinBlock = byteInChannel % bytesPerChannelBlock
            val blocksPerChannel = (header.sampleCountPerChannel + 7L) / 8L
            val blockCount = (blocksPerChannel + bytesPerChannelBlock - 1L) /
                bytesPerChannelBlock
            val paddedBlockBytes = blockCount * bytesPerChannelBlock
            header.dataOffset + channel * paddedBlockBytes +
                block * bytesPerChannelBlock + withinBlock
        } else {
            header.dataOffset + byteInChannel * header.channels + channel
        }
        if (offset < header.dataOffset || offset >= header.dataOffset + header.dataBytes) {
            throw IllegalStateException("DSD payload ended unexpectedly")
        }
        file.seek(offset)
        return file.readUnsignedByte()
    }
}

/**
 * Streaming DSD-to-PCM decimator using a Blackman-windowed sinc low-pass FIR.
 * This is a software PCM conversion path, not native DSD or DoP output.
 */
class DsdPcmDecimator(
    private val dsdRate: Int,
    private val channels: Int,
    private val targetRate: Int
) {
    private val factor: Int
    val decimationFactor: Int get() = factor
    val channelCount: Int get() = channels
    private val coefficients: DoubleArray
    private val history: Array<DoubleArray>
    private val writePositions = IntArray(channels)
    private var inputCount = 0L
    private var outputCount = 0L

    init {
        require(dsdRate in setOf(2_822_400, 5_644_800, 11_289_600, 22_579_200))
        require(channels in 1..2)
        require(targetRate in setOf(88_200, 176_400, 352_800))
        require(dsdRate % targetRate == 0)
        factor = dsdRate / targetRate
        require(factor >= 8 && factor <= 256)
        val taps = (factor * 2 + 1).coerceIn(129, 513)
        coefficients = designLowPass(taps, 0.45 / factor)
        history = Array(channels) { DoubleArray(taps) }
    }

    fun inputFrames(): Long = inputCount
    fun outputFrames(): Long = outputCount

    fun reset() {
        history.forEach { it.fill(0.0) }
        writePositions.fill(0)
        inputCount = 0L
        outputCount = 0L
    }

    /** Allocating convenience API. Prefer processFrameInto/processFrames in streaming code. */
    fun processFrame(dsd: FloatArray): FloatArray? {
        require(dsd.size == channels)
        val output = FloatArray(channels)
        return if (processFrameInto(dsd, output)) output else null
    }

    /** Feed one DSD frame without allocating; returns true when a PCM frame was produced. */
    fun processFrameInto(
        dsd: FloatArray,
        output: FloatArray,
        outputOffset: Int = 0
    ): Boolean {
        require(dsd.size >= channels)
        require(outputOffset >= 0 && outputOffset.toLong() + channels <= output.size)
        return processInputFrame(dsd, 0, output, outputOffset)
    }

    /**
     * Decimates interleaved DSD input in blocks. Output is interleaved PCM and is written
     * into caller-owned storage. The return value is the number of PCM frames produced.
     */
    fun processFrames(
        inputInterleaved: FloatArray,
        inputFrameCount: Int,
        outputInterleaved: FloatArray,
        outputOffsetFrames: Int = 0
    ): Int {
        require(inputFrameCount >= 0)
        require(outputOffsetFrames >= 0)
        require(inputFrameCount.toLong() * channels <= inputInterleaved.size)
        val pending = inputCount % factor
        val maxOutputFrames = (pending + inputFrameCount.toLong()) / factor
        val required = outputOffsetFrames.toLong() * channels + maxOutputFrames * channels
        require(required <= outputInterleaved.size) { "Output buffer is too small for this DSD block" }

        var produced = 0
        for (frame in 0 until inputFrameCount) {
            if (processInputFrame(
                    inputInterleaved,
                    frame * channels,
                    outputInterleaved,
                    (outputOffsetFrames + produced) * channels
                )
            ) {
                produced++
            }
        }
        return produced
    }

    private fun processInputFrame(
        input: FloatArray,
        inputOffset: Int,
        output: FloatArray,
        outputOffset: Int
    ): Boolean {
        for (channel in 0 until channels) {
            val value = input[inputOffset + channel].toDouble()
            require(value == -1.0 || value == 1.0)
            val ring = history[channel]
            val position = writePositions[channel]
            ring[position] = value
            writePositions[channel] = (position + 1) % ring.size
        }
        inputCount++
        if (inputCount % factor != 0L) return false

        for (channel in 0 until channels) {
            val ring = history[channel]
            var index = writePositions[channel] - 1
            if (index < 0) index += ring.size
            var sum = 0.0
            for (tap in coefficients.indices) {
                sum += coefficients[tap] * ring[index]
                index--
                if (index < 0) index = ring.size - 1
            }
            // DSD +/-1 has unity full-scale density at DC; FIR is normalized to unity.
            output[outputOffset + channel] = sum.toFloat().coerceIn(-1f, 1f)
        }
        outputCount++
        return true
    }

    private fun designLowPass(taps: Int, cutoff: Double): DoubleArray {
        val result = DoubleArray(taps)
        val middle = (taps - 1) / 2.0
        var sum = 0.0
        for (index in result.indices) {
            val x = index - middle
            val sinc = if (x == 0.0) 2.0 * cutoff
                else sin(2.0 * PI * cutoff * x) / (PI * x)
            val window = 0.42 - 0.5 * cos(2.0 * PI * index / (taps - 1)) +
                0.08 * cos(4.0 * PI * index / (taps - 1))
            result[index] = sinc * window
            sum += result[index]
        }
        for (index in result.indices) result[index] /= sum
        return result
    }
}

/** Packs two 16-bit DSD payload words into DoP v1.1 24-bit carrier samples. */
object DopV11 {
    const val MARKER_A = 0x05
    const val MARKER_B = 0xFA

    data class Frame(val left: Int, val right: Int, val marker: Int)

    /**
     * Stateful block packer. Marker alternation is maintained across calls and reset only
     * when a new DoP stream is explicitly started. This does not itself select a USB route.
     */
    class StreamPacker(initialMarker: Int = MARKER_A) {
        private var marker = initialMarker.also {
            require(it == MARKER_A || it == MARKER_B)
        }

        fun pack(leftDsdWord: Int, rightDsdWord: Int): Frame {
            val result = DopV11.pack(leftDsdWord, rightDsdWord, marker)
            marker = nextMarker(marker)
            return result
        }

        fun reset(initialMarker: Int = MARKER_A) {
            require(initialMarker == MARKER_A || initialMarker == MARKER_B)
            marker = initialMarker
        }
    }

    fun pack(
        leftDsdWord: Int,
        rightDsdWord: Int,
        marker: Int
    ): Frame {
        require(leftDsdWord in 0..0xFFFF && rightDsdWord in 0..0xFFFF)
        require(marker == MARKER_A || marker == MARKER_B)
        return Frame(
            left = ((leftDsdWord and 0xFFFF) shl 8) or marker,
            right = ((rightDsdWord and 0xFFFF) shl 8) or marker,
            marker = marker
        )
    }

    fun nextMarker(current: Int): Int = when (current) {
        MARKER_A -> MARKER_B
        MARKER_B -> MARKER_A
        else -> throw IllegalArgumentException("Invalid DoP marker")
    }
}


/**
 * Allocation-reusing bridge from a validated raw DSD reader to the PCM decimator.
 *
 * This provides bounded block conversion for a future Media3 extractor/decoder integration;
 * it does not register a Media3 renderer or claim native DSD/DoP playback.
 */
class DsdPcmStreamConverter(
    private val reader: RawDsdReader,
    private val decimator: DsdPcmDecimator
) {
    private var inputBuffer = FloatArray(0)

    /**
     * Converts up to [outputFrameCapacity] PCM frames into [outputInterleaved].
     * The output buffer is interleaved and caller-owned. Returns the number of PCM
     * frames actually produced, which can be smaller at end-of-stream.
     */
    fun readPcmFramesInto(
        outputInterleaved: FloatArray,
        outputFrameCapacity: Int
    ): Int {
        require(outputFrameCapacity >= 0) { "outputFrameCapacity must not be negative" }
        val channels = decimator.channelCount
        val outputSamples = outputFrameCapacity.toLong() * channels
        require(outputSamples <= outputInterleaved.size) {
            "PCM output buffer is smaller than outputFrameCapacity * channels"
        }
        val inputFramesLong = outputFrameCapacity.toLong() * decimator.decimationFactor
        require(inputFramesLong <= Int.MAX_VALUE) { "Requested PCM block is too large" }
        val inputFrames = inputFramesLong.toInt()
        val inputSamples = inputFramesLong * channels
        require(inputSamples <= Int.MAX_VALUE) { "Requested DSD block is too large" }
        if (inputSamples > inputBuffer.size) inputBuffer = FloatArray(inputSamples.toInt())

        val framesRead = reader.readFramesInto(inputBuffer, inputFrames)
        return decimator.processFrames(
            inputInterleaved = inputBuffer,
            inputFrameCount = framesRead,
            outputInterleaved = outputInterleaved,
            outputOffsetFrames = 0
        )
    }

    /** Seeks on a PCM-frame boundary and clears FIR history to avoid stale pre-seek audio. */
    fun seekPcmFrame(frame: Long) {
        require(frame >= 0L) { "PCM frame must not be negative" }
        val dsdPosition = Math.multiplyExact(frame, decimator.decimationFactor.toLong())
        reader.seek(dsdPosition)
        decimator.reset()
    }
}
