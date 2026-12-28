package com.aurora.audio.ui

import android.os.SystemClock
import com.aurora.audio.dsp.DspAudioDiagnostics

/**
 * Reads the existing channel-separated PCM diagnostics without touching the DSP processor.
 *
 * The native AAudio engine does not currently publish its PCM samples to this Android
 * diagnostics object. In that case, or whenever the PCM counter stops advancing, the
 * provider reports silence rather than holding stale values or inventing meter motion.
 */
class FoldmanDspAudioLevelSource(
    private val diagnostics: DspAudioDiagnostics,
    private val isPlaying: () -> Boolean,
    private val staleAfterMs: Long = 300L
) : FoldmanAudioLevelSource {

    private var lastSampleCount = diagnostics.snapshot().samplesProcessed
    private var lastUpdateMs = 0L

    override fun levels(): Pair<Float, Float> {
        if (!runCatching(isPlaying).getOrDefault(false)) return 0f to 0f

        val snapshot = diagnostics.snapshot()
        val now = SystemClock.elapsedRealtime()
        if (snapshot.samplesProcessed > lastSampleCount) {
            lastSampleCount = snapshot.samplesProcessed
            lastUpdateMs = now
        }

        if (lastUpdateMs == 0L || now - lastUpdateMs > staleAfterMs) return 0f to 0f

        val left = snapshot.leftRmsLevel.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val right = if (snapshot.channelCount == 1) {
            left
        } else {
            snapshot.rightRmsLevel.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        }
        return left to right
    }
}
