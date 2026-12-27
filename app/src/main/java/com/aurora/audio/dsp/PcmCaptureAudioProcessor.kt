package com.aurora.audio.dsp

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Captures decoded PCM from the incoming crossfade player.
 *
 * The processor always outputs silence. This prevents the secondary player's
 * AudioTrack from producing an audible duplicate. Captured PCM is consumed by
 * the primary player's PcmCrossfadeAudioProcessor.
 *
 * The capture buffer must have exactly one producer and one consumer.
 */
@OptIn(markerClass = [UnstableApi::class])
class PcmCaptureAudioProcessor(
    private val capture: PcmCaptureBuffer
) : BaseAudioProcessor() {

    @Volatile
    var sampleRateHz: Int = 0
        private set

    @Volatile
    var channelCount: Int = 0
        private set

    @Volatile
    var formatSupported: Boolean = false
        private set

    private var scratch = FloatArray(0)

    override fun onConfigure(
        inputAudioFormat: AudioProcessor.AudioFormat
    ): AudioProcessor.AudioFormat {
        sampleRateHz = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount

        formatSupported =
            inputAudioFormat.sampleRate > 0 &&
            inputAudioFormat.channelCount == capture.channelCount &&
            (inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT ||
             inputAudioFormat.encoding == C.ENCODING_PCM_16BIT)

        // Deliberately keep the processor active for unsupported PCM formats:
        // the secondary player must remain silent rather than leak audio.
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val encoding = inputAudioFormat.encoding
        val channels = inputAudioFormat.channelCount
        val bytesPerSample = when (encoding) {
            C.ENCODING_PCM_FLOAT -> 4
            C.ENCODING_PCM_16BIT -> 2
            else -> 0
        }

        val inputBytes = inputBuffer.remaining()

        if (formatSupported && bytesPerSample > 0 && channels > 0) {
            val bytesPerFrame = channels * bytesPerSample

            if (inputBytes % bytesPerFrame == 0) {
                val frames = inputBytes / bytesPerFrame
                val sampleCount = frames * channels

                if (scratch.size < sampleCount) {
                    scratch = FloatArray(sampleCount)
                }

                inputBuffer.order(ByteOrder.nativeOrder())

                for (i in 0 until sampleCount) {
                    scratch[i] = when (encoding) {
                        C.ENCODING_PCM_FLOAT -> inputBuffer.float
                        C.ENCODING_PCM_16BIT -> inputBuffer.short / 32768f
                        else -> 0f
                    }
                }

                if (frames > 0) {
                    // Non-blocking bounded write. Overflow is counted by the buffer.
                    capture.offer(scratch, frameCount = frames)
                }
            } else {
                inputBuffer.position(inputBuffer.limit())
            }
        } else {
            // Unsupported input is discarded, never passed through audibly.
            inputBuffer.position(inputBuffer.limit())
        }

        val output = replaceOutputBuffer(inputBytes)
        while (output.remaining() > 0) {
            output.put(0)
        }
        output.flip()
    }

    override fun onReset() {
        super.onReset()
        sampleRateHz = 0
        channelCount = 0
        formatSupported = false
        scratch = FloatArray(0)
    }
}
