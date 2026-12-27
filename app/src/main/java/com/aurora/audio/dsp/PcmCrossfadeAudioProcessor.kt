package com.aurora.audio.dsp

import androidx.media3.common.C
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Mixes captured incoming PCM with the primary PCM stream.
 *
 * This processor must be placed BEFORE AuroraDspProcessor so that
 * both tracks receive the same DSP processing.
 *
 * The capture producer must provide interleaved Float PCM using the
 * same sample rate and channel count as the primary stream.
 */
@OptIn(markerClass = [UnstableApi::class])
class PcmCrossfadeAudioProcessor : BaseAudioProcessor() {

    private data class Fade(
        val capture: PcmCaptureBuffer,
        val durationFrames: Long,
        val curve: PcmCrossfadeMixer.Curve,
        var positionFrames: Long = 0L
    )

    @Volatile
    private var fade: Fade? = null

    private var outgoingScratch = FloatArray(0)
    private var incomingScratch = FloatArray(0)
    private var mixedScratch = FloatArray(0)

    fun begin(
        capture: PcmCaptureBuffer,
        durationFrames: Long,
        curve: PcmCrossfadeMixer.Curve =
            PcmCrossfadeMixer.Curve.EQUAL_POWER
    ) {
        require(durationFrames > 0L)
        require(!capture.isClosed)

        fade = Fade(
            capture = capture,
            durationFrames = durationFrames,
            curve = curve
        )
    }

    fun cancel() {
        fade = null
    }

    val isFading: Boolean
        get() = fade != null

    override fun onConfigure(
        inputAudioFormat: AudioProcessor.AudioFormat
    ): AudioProcessor.AudioFormat {
        val supported =
            inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_16BIT

        if (!supported || inputAudioFormat.channelCount <= 0) {
            fade = null
            return AudioProcessor.AudioFormat.NOT_SET
        }

        // A capture buffer with a different channel layout cannot be mixed safely.
        if (fade?.capture?.channelCount?.let {
                it != inputAudioFormat.channelCount
            } == true
        ) {
            fade = null
        }

        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val activeFade = fade

        if (activeFade == null) {
            val output = replaceOutputBuffer(inputBuffer.remaining())
            output.put(inputBuffer)
            output.flip()
            return
        }

        val encoding = inputAudioFormat.encoding
        val channels = inputAudioFormat.channelCount

        if (activeFade.capture.channelCount != channels ||
            activeFade.capture.isClosed
        ) {
            fade = null
            val output = replaceOutputBuffer(inputBuffer.remaining())
            output.put(inputBuffer)
            output.flip()
            return
        }

        val bytesPerSample = when (encoding) {
            C.ENCODING_PCM_FLOAT -> 4
            C.ENCODING_PCM_16BIT -> 2
            else -> {
                fade = null
                val output = replaceOutputBuffer(inputBuffer.remaining())
                output.put(inputBuffer)
                output.flip()
                return
            }
        }

        val bytesPerFrame = channels * bytesPerSample
        val inputBytes = inputBuffer.remaining()

        if (inputBytes % bytesPerFrame != 0) {
            fade = null
            val output = replaceOutputBuffer(inputBytes)
            output.put(inputBuffer)
            output.flip()
            return
        }

        val frameCount = inputBytes / bytesPerFrame
        val remainingFadeFrames =
            activeFade.durationFrames - activeFade.positionFrames

        if (remainingFadeFrames <= 0L) {
            fade = null
            val output = replaceOutputBuffer(inputBytes)
            output.put(inputBuffer)
            output.flip()
            return
        }

        val requestedFrames = minOf(
            frameCount.toLong(),
            remainingFadeFrames
        ).toInt()

        val requestedSamples = requestedFrames * channels
        ensureCapacity(frameCount * channels)

        inputBuffer.order(ByteOrder.nativeOrder())

        for (index in 0 until frameCount * channels) {
            outgoingScratch[index] = when (encoding) {
                C.ENCODING_PCM_FLOAT -> inputBuffer.float
                C.ENCODING_PCM_16BIT -> inputBuffer.short / 32768f
                else -> 0f
            }
        }

        // Poll only the frames needed for the remaining fade.
        val capturedFrames = activeFade.capture.poll(
            incomingScratch,
            frameCount = requestedFrames
        )

        if (capturedFrames > 0) {
            val capturedSamples = capturedFrames * channels

            PcmCrossfadeMixer.mix(
                outgoing = outgoingScratch,
                incoming = incomingScratch,
                output = mixedScratch,
                frameCount = capturedFrames,
                channels = channels,
                fadePositionFrames = activeFade.positionFrames,
                fadeDurationFrames = activeFade.durationFrames,
                curve = activeFade.curve
            )

            activeFade.positionFrames += capturedFrames.toLong()

            if (activeFade.positionFrames >= activeFade.durationFrames) {
                fade = null
            }

            // Samples after the captured section remain unchanged.
            for (index in capturedSamples until frameCount * channels) {
                mixedScratch[index] = outgoingScratch[index]
            }
        } else {
            // Do not advance the fade clock during capture underruns.
            outgoingScratch.copyInto(
                mixedScratch,
                destinationOffset = 0,
                startIndex = 0,
                endIndex = frameCount * channels
            )
        }

        val output = replaceOutputBuffer(inputBytes)
            .order(ByteOrder.nativeOrder())

        for (index in 0 until frameCount * channels) {
            val sample = mixedScratch[index].coerceIn(-1f, 1f)

            when (encoding) {
                C.ENCODING_PCM_FLOAT -> output.putFloat(sample)
                C.ENCODING_PCM_16BIT -> {
                    output.putShort(
                        (sample * 32768f)
                            .toInt()
                            .coerceIn(-32768, 32767)
                            .toShort()
                    )
                }
            }
        }

        output.flip()
    }

    private fun ensureCapacity(sampleCount: Int) {
        if (outgoingScratch.size < sampleCount) {
            outgoingScratch = FloatArray(sampleCount)
        }
        if (incomingScratch.size < sampleCount) {
            incomingScratch = FloatArray(sampleCount)
        }
        if (mixedScratch.size < sampleCount) {
            mixedScratch = FloatArray(sampleCount)
        }
    }
}
