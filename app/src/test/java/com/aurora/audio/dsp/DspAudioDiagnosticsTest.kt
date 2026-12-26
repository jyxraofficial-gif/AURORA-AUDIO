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
    @Test fun latestBlockMetricsTrackMostRecentBlock() {
        val diagnostics = DspAudioDiagnostics()
        diagnostics.recordBlock(4, 1.0, 0.8f, 1, 2)
        diagnostics.recordBlock(2, 0.5, 0.6f, 0, 1)
        val result = diagnostics.snapshot()
        assertEquals(0.6f, result.lastBlockPeakLevel, 0.0001f)
        assertEquals(0.5f, result.lastBlockRmsLevel, 0.0001f)
        assertEquals(1L, result.lastBlockOverRangeSamples)
        assertEquals(0L, result.lastBlockNonFiniteSamples)
        assertEquals(0.8f, result.peakLevel, 0.0001f)
    }

    @Test fun resetClearsLatestBlockMetrics() {
        val diagnostics = DspAudioDiagnostics()
        diagnostics.recordBlock(8, 3.0, 0.9f, 1, 2)
        diagnostics.reset()
        val result = diagnostics.snapshot()
        assertEquals(0f, result.lastBlockPeakLevel, 0f)
        assertEquals(0f, result.lastBlockRmsLevel, 0f)
        assertEquals(0L, result.lastBlockOverRangeSamples)
        assertEquals(0L, result.lastBlockNonFiniteSamples)
    }

    @Test fun resetClearsCounters() {
        val diagnostics = DspAudioDiagnostics()
        diagnostics.recordBlock(10, 5.0, 1f, 2, 3)
        diagnostics.reset()
        assertEquals(0L, diagnostics.snapshot().samplesProcessed)
        assertEquals(0f, diagnostics.snapshot().peakLevel, 0f)
    }
}
