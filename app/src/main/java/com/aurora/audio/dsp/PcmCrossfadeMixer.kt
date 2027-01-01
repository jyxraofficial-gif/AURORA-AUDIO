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
            // Saturate rather than overflow when a caller supplies a near-Long.MAX_VALUE
            // starting position. Keep the hot loop allocation-free: no Pair per PCM frame.
            val frameOffset = frame.toLong()
            val position = if (fadePositionFrames > Long.MAX_VALUE - frameOffset) {
                Long.MAX_VALUE
            } else {
                fadePositionFrames + frameOffset
            }
            val t = when {
                position <= 0L -> 0.0
                position >= fadeDurationFrames -> 1.0
                else -> position.toDouble() / fadeDurationFrames.toDouble()
            }
            val outGain: Double
            val inGain: Double
            when (curve) {
                Curve.LINEAR -> {
                    outGain = 1.0 - t
                    inGain = t
                }
                Curve.EQUAL_POWER -> {
                    val angle = t * PI / 2.0
                    outGain = cos(angle)
                    inGain = sin(angle)
                }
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
