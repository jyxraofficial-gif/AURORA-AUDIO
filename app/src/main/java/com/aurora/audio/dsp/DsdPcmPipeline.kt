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

    fun seek(sample: Long) {
        require(sample in 0..header.sampleCountPerChannel)
        samplePosition = sample
    }

    fun position(): Long = samplePosition

    /**
     * Reads one DSD bit per channel, returning -1.0 or +1.0.
     * DSF stores channel blocks; DFF stores channel-interleaved bytes.
     */
    fun readFrame(): FloatArray? {
        if (samplePosition >= header.sampleCountPerChannel) return null
        val result = FloatArray(header.channels)
        for (channel in 0 until header.channels) {
            val byte = readChannelByte(channel, samplePosition / 8L)
            val bitInByte = (samplePosition % 8L).toInt()
            val bitIndex = if (header.lsbFirst) bitInByte else 7 - bitInByte
            result[channel] = if (((byte ushr bitIndex) and 1) == 1) 1f else -1f
        }
        samplePosition++
        return result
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
        val taps = (factor * 16 + 1).coerceIn(129, 4097)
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

    /** Feed one DSD bit-frame. A PCM frame is returned at the decimation interval. */
    fun processFrame(dsd: FloatArray): FloatArray? {
        require(dsd.size == channels)
        for (channel in 0 until channels) {
            val value = dsd[channel].toDouble()
            require(value == -1.0 || value == 1.0)
            val ring = history[channel]
            val position = writePositions[channel]
            ring[position] = value
            writePositions[channel] = (position + 1) % ring.size
        }
        inputCount++
        if (inputCount % factor != 0L) return null

        val output = FloatArray(channels)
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
            output[channel] = sum.toFloat().coerceIn(-1f, 1f)
        }
        outputCount++
        return output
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
