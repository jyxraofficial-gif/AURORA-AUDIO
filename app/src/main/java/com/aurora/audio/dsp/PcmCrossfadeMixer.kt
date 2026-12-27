package com.aurora.audio.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Sample-accurate PCM crossfade mixer for two already-decoded, interleaved streams.
 *
 * The caller owns both decoder/output pipelines and supplies aligned PCM blocks. This class
 * deliberately does not pretend to create overlap from a single ExoPlayer stream.
 */
object PcmCrossfadeMixer {
    enum class Curve { LINEAR, EQUAL_POWER }

    /**
     * Mixes [outgoing] and [incoming] into [output].
     *
     * [fadePositionFrames] is the position of the first frame in this block relative to the
     * beginning of the fade. Frames before zero are fully outgoing; frames at/after
     * [fadeDurationFrames] are fully incoming. Arrays are interleaved and may be reused.
     */
    fun mix(
        outgoing: FloatArray,
        incoming: FloatArray,
        output: FloatArray,
        frameCount: Int,
        channels: Int,
        fadePositionFrames: Long,
        fadeDurationFrames: Long,
        curve: Curve = Curve.EQUAL_POWER
    ) {
        require(channels > 0) { "channels must be positive" }
        require(frameCount >= 0) { "frameCount must not be negative" }
        require(fadeDurationFrames > 0L) { "fadeDurationFrames must be positive" }
        val sampleCount = frameCount.toLong() * channels
        require(sampleCount <= outgoing.size && sampleCount <= incoming.size &&
            sampleCount <= output.size) { "PCM buffers are smaller than frameCount * channels" }

        for (frame in 0 until frameCount) {
            val position = fadePositionFrames + frame.toLong()
            val t = when {
                position <= 0L -> 0.0
                position >= fadeDurationFrames -> 1.0
                else -> position.toDouble() / fadeDurationFrames.toDouble()
            }
            val (outGain, inGain) = when (curve) {
                Curve.LINEAR -> 1.0 - t to t
                Curve.EQUAL_POWER -> cos(t * PI / 2.0) to sin(t * PI / 2.0)
            }
            val offset = frame * channels
            for (channel in 0 until channels) {
                val index = offset + channel
                output[index] = (outgoing[index] * outGain + incoming[index] * inGain)
                    .toFloat().coerceIn(-1f, 1f)
            }
        }
    }
}
