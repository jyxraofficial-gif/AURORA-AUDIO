package com.aurora.audio.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class WalkmanSoundAdjustmentsTest {
    @Test
    fun effectsAreBypassedByDefault() {
        val dsp = WalkmanSoundAdjustments(48_000, 2)
        val config = DspConfig()
        val input = floatArrayOf(0.25f, -0.5f, 0.75f, -0.125f)
        input.forEachIndexed { index, sample ->
            assertEquals(sample, dsp.process(sample, index % 2, config), 0f)
        }
    }

    @Test
    fun everyPhaseTypeProducesFiniteBoundedOutput() {
        for (type in PhaseLinearizerType.values()) {
            val dsp = WalkmanSoundAdjustments(192_000, 2)
            dsp.configure(type)
            val config = DspConfig(phaseLinearizerEnabled = true, phaseLinearizerType = type)
            repeat(24_000) { frame ->
                val sample = (0.7 * sin(2.0 * Math.PI * 997.0 * frame / 192_000.0)).toFloat()
                val left = dsp.process(sample, 0, config)
                val right = dsp.process(-sample, 1, config)
                assertTrue(left.isFinite() && right.isFinite())
                assertTrue(abs(left) < 1.1f && abs(right) < 1.1f)
            }
        }
    }

    @Test
    fun vinylModesPreserveSilenceAndRemainFinite() {
        for (mode in VinylCharacterMode.values()) {
            val dsp = WalkmanSoundAdjustments(44_100, 2)
            val config = DspConfig(vinylCharacterEnabled = true, vinylCharacterMode = mode)
            repeat(2_000) {
                assertEquals(0f, dsp.process(0f, 0, config), 0f)
                assertEquals(0f, dsp.process(0f, 1, config), 0f)
            }
            repeat(20_000) { frame ->
                val sample = (0.4 * sin(2.0 * Math.PI * 440.0 * frame / 44_100.0)).toFloat()
                val output = dsp.process(sample, frame % 2, config)
                assertTrue(output.isFinite())
                assertTrue(abs(output) <= 1f)
            }
        }
    }

    @Test
    fun effectsDoNotLeakStateBetweenChannels() {
        val dsp = WalkmanSoundAdjustments(48_000, 2)
        val config = DspConfig(
            phaseLinearizerEnabled = true,
            phaseLinearizerType = PhaseLinearizerType.B_HIGH,
            vinylCharacterEnabled = true,
            vinylCharacterMode = VinylCharacterMode.ARM_RESONANCE
        )
        repeat(4_000) { frame ->
            val impulse = if (frame == 0) 0.8f else 0f
            dsp.process(impulse, 0, config)
            val silentRight = dsp.process(0f, 1, config)
            assertEquals(0f, silentRight, 0f)
        }
    }

    @Test
    fun disablingEffectsSmoothlyReturnsToDrySignal() {
        val dsp = WalkmanSoundAdjustments(48_000, 2)
        val enabled = DspConfig(phaseLinearizerEnabled = true)
        val disabled = DspConfig(phaseLinearizerEnabled = false)
        repeat(2_000) { dsp.process(0.3f, it % 2, enabled) }
        repeat(4_000) { dsp.process(0.3f, it % 2, disabled) }
        assertEquals(0.3f, dsp.process(0.3f, 0, disabled), 0.0001f)
    }
}
