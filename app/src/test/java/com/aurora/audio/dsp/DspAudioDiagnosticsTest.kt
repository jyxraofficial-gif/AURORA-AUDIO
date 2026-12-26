package com.aurora.audio.dsp

import org.junit.Assert.assertEquals
import org.junit.Test

class DspAudioDiagnosticsTest {
    @Test fun accumulatesBlockStatistics() {
        val diagnostics = DspAudioDiagnostics()
        diagnostics.recordBlock(4, 1.0, 0.8f, 1, 2)
        val result = diagnostics.snapshot()
        assertEquals(4L, result.samplesProcessed)
        assertEquals(1L, result.nonFiniteSamples)
        assertEquals(2L, result.overRangeSamples)
        assertEquals(0.5f, result.rmsLevel, 0.0001f)
        assertEquals(0.8f, result.peakLevel, 0.0001f)
    }
    @Test fun resetClearsCounters() {
        val diagnostics = DspAudioDiagnostics()
        diagnostics.recordBlock(10, 5.0, 1f, 2, 3)
        diagnostics.reset()
        assertEquals(0L, diagnostics.snapshot().samplesProcessed)
        assertEquals(0f, diagnostics.snapshot().peakLevel, 0f)
    }
}
