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
    @Test fun channelMetersAndPostLimiterMeasurementsAreReported() {
        val diagnostics = DspAudioDiagnostics()
        diagnostics.recordChannelBlock(2, 0.5, 0.8f, 2, 0.125, 0.4f, 4, 0.25, 0.7f)
        val result = diagnostics.snapshot()
        assertEquals(0.8f, result.leftPeakLevel, 0.0001f)
        assertEquals(0.5f, result.leftRmsLevel, 0.0001f)
        assertEquals(0.4f, result.rightPeakLevel, 0.0001f)
        assertEquals(0.25f, result.rightRmsLevel, 0.0001f)
        assertEquals(0.7f, result.postDspPeakLevel, 0.0001f)
        assertEquals(0.25f, result.postDspRmsLevel, 0.0001f)
    }
    @Test fun resetClearsLatestBlockMetrics() {
        val diagnostics = DspAudioDiagnostics()
        diagnostics.recordBlock(8, 3.0, 0.9f, 1, 2)
        diagnostics.recordChannelBlock(4, 1.0, 0.8f, 4, 1.0, 0.8f, 8, 2.0, 0.9f)
        diagnostics.reset()
        val result = diagnostics.snapshot()
        assertEquals(0f, result.lastBlockPeakLevel, 0f)
        assertEquals(0f, result.lastBlockRmsLevel, 0f)
        assertEquals(0f, result.leftPeakLevel, 0f)
        assertEquals(0f, result.rightRmsLevel, 0f)
        assertEquals(0f, result.postDspPeakLevel, 0f)
    }
    @Test fun resetClearsCounters() {
        val diagnostics = DspAudioDiagnostics()
        diagnostics.recordBlock(10, 5.0, 1f, 2, 3)
        diagnostics.reset()
        assertEquals(0L, diagnostics.snapshot().samplesProcessed)
        assertEquals(0f, diagnostics.snapshot().peakLevel, 0f)
    }
}
