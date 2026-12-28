package com.aurora.audio.dsp

import org.junit.Assert.assertEquals
import org.junit.Test

class PcmCrossfadeMixerTest {
    @Test fun equalPowerFadeHasCorrectEndpointsAndMidpointWithoutClipping() {
        // Keep correlated inputs below full scale so the equal-power midpoint
        // is measurable without triggering the mixer's output safety clamp.
        val out = FloatArray(3) { 0.5f }
        val incoming = FloatArray(3) { 0.5f }
        val result = FloatArray(3)
        PcmCrossfadeMixer.mix(out, incoming, result, 3, 1, 0, 2)
        assertEquals(0.5f, result[0], 0.00001f)
        assertEquals(0.5f * kotlin.math.sqrt(2.0).toFloat(), result[1], 0.0001f)
        assertEquals(0.5f, result[2], 0.00001f)
    }

    @Test fun linearFadeInterpolatesAndClampsOutsideFadeWindow() {
        val result = FloatArray(4)
        PcmCrossfadeMixer.mix(
            outgoing = floatArrayOf(1f, 1f, 1f, 1f),
            incoming = floatArrayOf(0f, 0f, 0f, 0f),
            output = result,
            frameCount = 4,
            channels = 1,
            fadePositionFrames = -1,
            fadeDurationFrames = 2,
            curve = PcmCrossfadeMixer.Curve.LINEAR
        )
        assertEquals(1f, result[0], 0f)
        assertEquals(1f, result[1], 0f)
        assertEquals(0.5f, result[2], 0.00001f)
        assertEquals(0f, result[3], 0f)
    }

    @Test fun stereoChannelsRemainIndependent() {
        val result = FloatArray(4)
        PcmCrossfadeMixer.mix(
            floatArrayOf(1f, -1f),
            floatArrayOf(-1f, 1f),
            result,
            frameCount = 1,
            channels = 2,
            fadePositionFrames = 1,
            fadeDurationFrames = 2,
            curve = PcmCrossfadeMixer.Curve.LINEAR
        )
        assertEquals(0f, result[0], 0.00001f)
        assertEquals(0f, result[1], 0.00001f)
    }


    @Test fun mixerSupportsInPlaceOutputAndSaturatesLargeFadePositions() {
        val outgoingAndOutput = floatArrayOf(0.25f, -0.25f)
        val incoming = floatArrayOf(0.75f, -0.75f)
        PcmCrossfadeMixer.mix(
            outgoing = outgoingAndOutput,
            incoming = incoming,
            output = outgoingAndOutput,
            frameCount = 2,
            channels = 1,
            fadePositionFrames = Long.MAX_VALUE - 1,
            fadeDurationFrames = 100,
            curve = PcmCrossfadeMixer.Curve.LINEAR
        )
        assertEquals(0.75f, outgoingAndOutput[0], 0f)
        assertEquals(-0.75f, outgoingAndOutput[1], 0f)
    }

    @Test fun zeroFrameBlockIsAcceptedWithoutTouchingBuffers() {
        val output = floatArrayOf(4f)
        PcmCrossfadeMixer.mix(
            FloatArray(0), FloatArray(0), output,
            frameCount = 0, channels = 2,
            fadePositionFrames = 0, fadeDurationFrames = 1
        )
        assertEquals(4f, output[0], 0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUndersizedPcmBuffers() {
        PcmCrossfadeMixer.mix(FloatArray(1), FloatArray(2), FloatArray(2), 2, 1, 0, 1)
    }
}
