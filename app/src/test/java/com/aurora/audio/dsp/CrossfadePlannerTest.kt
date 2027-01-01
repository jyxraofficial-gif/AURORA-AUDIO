package com.aurora.audio.dsp

import org.junit.Assert.*
import org.junit.Test

class CrossfadePlannerTest {

    private val enabled = CrossfadeConfig(
        enabled = true,
        durationMs = 5000,
        curve = CrossfadeCurve.EQUAL_POWER
    )

    @Test
    fun doesNotStartBeforeFadeWindow() {
        val result = CrossfadePlanner.plan(
            enabled, 90000, 100000, 48000
        )

        assertFalse(result.shouldStart)
        assertEquals(240000L, result.fadeDurationFrames)
    }

    @Test
    fun startsAtCorrectFrame() {
        val result = CrossfadePlanner.plan(
            enabled, 9500, 10000, 48000
        )

        assertTrue(result.shouldStart)
        assertEquals(240000L, result.fadeDurationFrames)
        assertEquals(216000L, result.fadePositionFrames)
    }

    @Test
    fun calculatesMidpointInFrames() {
        val result = CrossfadePlanner.plan(
            enabled, 7500, 10000, 48000
        )

        assertTrue(result.shouldStart)
        assertEquals(120000L, result.fadePositionFrames)
    }

    @Test
    fun clampsPositionAtFadeEnd() {
        val result = CrossfadePlanner.plan(
            enabled, 12000, 10000, 48000
        )

        assertEquals(240000L, result.fadePositionFrames)
    }

    @Test
    fun disabledCrossfadeNeverStarts() {
        val result = CrossfadePlanner.plan(
            enabled.copy(enabled = false), 9900, 10000, 48000
        )

        assertFalse(result.shouldStart)
    }

    @Test
    fun ineligibleTransitionNeverStarts() {
        val result = CrossfadePlanner.plan(
            enabled, 9900, 10000, 48000, eligible = false
        )

        assertFalse(result.shouldStart)
    }

    @Test
    fun supportsLinearCurve() {
        val result = CrossfadePlanner.plan(
            enabled.copy(curve = CrossfadeCurve.LINEAR),
            9500, 10000, 48000
        )

        assertEquals(PcmCrossfadeMixer.Curve.LINEAR, result.curve)
    }

    @Test
    fun clampsDurationToTrackLength() {
        val result = CrossfadePlanner.plan(
            enabled, 500, 1000, 48000
        )

        assertEquals(48000L, result.fadeDurationFrames)
        assertEquals(24000L, result.fadePositionFrames)
        assertTrue(result.shouldStart)
    }

    @Test
    fun unknownDurationDoesNotStart() {
        val result = CrossfadePlanner.plan(
            enabled, 1000, -1, 48000
        )

        assertFalse(result.shouldStart)
    }
}
