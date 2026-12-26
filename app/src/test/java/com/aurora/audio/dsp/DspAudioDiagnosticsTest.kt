package com.aurora.audio.dsp

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class DspAudioDiagnosticsTest {
    @Test fun accumulatesBlockStatistics() {
        val d = DspAudioDiagnostics(); d.recordBlock(4, 1.0, .8f, 1, 2)
        val s = d.snapshot()
        assertEquals(4L, s.samplesProcessed); assertEquals(1L, s.nonFiniteSamples)
        assertEquals(2L, s.overRangeSamples); assertEquals(.5f, s.rmsLevel, .0001f)
        assertEquals(.8f, s.peakLevel, .0001f)
    }
    @Test fun tracksLatestBlockAndSessionMaximum() {
        val d = DspAudioDiagnostics()
        d.recordBlock(4, 1.0, .8f, 1, 2); d.recordBlock(2, .5, .6f, 0, 1)
        val s = d.snapshot()
        assertEquals(.6f, s.lastBlockPeakLevel, .0001f); assertEquals(.5f, s.lastBlockRmsLevel, .0001f)
        assertEquals(.8f, s.peakLevel, .0001f)
    }
    @Test fun stereoAndPostLimiterMetricsAreUpdated() {
        val d = DspAudioDiagnostics()
        d.recordChannelBlock(2, .5, .8f, 2, .125, .4f, 4, .25, .7f)
        d.recordChannelBlock(2, .2, .3f, 2, .1, .2f, 4, .1, .3f)
        val s = d.snapshot()
        assertEquals(.3f, s.leftPeakLevel, .0001f); assertEquals(.2f, s.rightPeakLevel, .0001f)
        assertEquals(.3f, s.postDspPeakLevel, .0001f); assertEquals(.7f, s.postDspMaxPeakLevel, .0001f)
    }
    @Test fun formatSurvivesCounterReset() {
        val d = DspAudioDiagnostics(); d.recordFormat(48000, 2, "PCM float 32-bit")
        d.recordBlock(2, 1.0, 1f, 0, 0); d.reset()
        val s = d.snapshot()
        assertEquals(48000, s.sampleRateHz); assertEquals(2, s.channelCount)
        assertEquals("PCM float 32-bit", s.pcmEncoding); assertEquals(0L, s.samplesProcessed)
    }
    @Test fun spectrumRingCopiesLatestWindowChronologically() {
        val d = DspAudioDiagnostics()
        repeat(1027) { d.recordSpectrumSample(it.toFloat()) }
        val window = FloatArray(1024)
        assertEquals(1024, d.copySpectrumWindow(window))
        assertEquals(3f, window.first(), 0f); assertEquals(1026f, window.last(), 0f)
    }
    @Test fun fftFindsToneAndReturnsFiniteBands() {
        val fft = DspSpectrumAnalyzer()
        assertTrue(fft.analyze(FloatArray(1024), 48000).all { it == 0f })
        val tone = FloatArray(1024) { sin(2 * PI * 1000 * it / 48000).toFloat() }
        val result = fft.analyze(tone, 48000)
        assertEquals(24, result.size); assertTrue(result.all { it.isFinite() && it in 0f..1f })
        assertTrue(result.maxOrNull()!! > .1f)
    }
    @Test fun resetClearsCountersAndSpectrum() {
        val d = DspAudioDiagnostics(); d.recordBlock(3, 1.0, 1f, 1, 1); d.recordSpectrumSample(.8f); d.reset()
        assertEquals(0L, d.snapshot().samplesProcessed)
        assertEquals(0, d.copySpectrumWindow(FloatArray(1024)))
    }
}