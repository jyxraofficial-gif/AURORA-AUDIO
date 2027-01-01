package com.aurora.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CassetteSfxSynthTest {
    @Test
    fun allDeckSoundsAreShortStereoAndNonSilent() {
        WalkmanSfx.values().forEach { kind ->
            val pcm = CassetteSfxSynth.render(kind)
            assertEquals(0, pcm.size % 2)
            assertTrue(pcm.isNotEmpty())
            assertTrue(pcm.any { it != 0.toShort() })
            assertTrue(pcm.maxOf { kotlin.math.abs(it.toInt()) } <= 12_000)
        }
    }

    @Test
    fun soundsStayWithinTheirIntendedDurations() {
        assertEquals(48_000 * 38 / 1_000 * 2, CassetteSfxSynth.render(WalkmanSfx.UI_TAP).size)
        assertEquals(48_000 * 64 / 1_000 * 2, CassetteSfxSynth.render(WalkmanSfx.TRANSPORT).size)
        assertEquals(48_000 * 92 / 1_000 * 2, CassetteSfxSynth.render(WalkmanSfx.DECK_LATCH).size)
    }
}
