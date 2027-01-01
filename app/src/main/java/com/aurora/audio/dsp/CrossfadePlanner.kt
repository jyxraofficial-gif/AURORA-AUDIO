package com.aurora.audio.dsp

data class CrossfadePlan(
    val shouldStart: Boolean,
    val fadeDurationFrames: Long,
    val fadePositionFrames: Long,
    val curve: PcmCrossfadeMixer.Curve
)

object CrossfadePlanner {

    /**
     * Plans a fade using the outgoing track's playback position.
     *
     * Returns shouldStart=false when the track duration is unknown,
     * crossfade is disabled, or the transition is not eligible.
     *
     * The caller must separately verify that the incoming decoder has
     * enough buffered PCM before starting the actual transition.
     */
    fun plan(
        config: CrossfadeConfig,
        currentPositionMs: Long,
        currentDurationMs: Long,
        sampleRate: Int,
        eligible: Boolean = true
    ): CrossfadePlan {
        val safe = config.sanitized()

        val curve = when (safe.curve) {
            CrossfadeCurve.LINEAR -> PcmCrossfadeMixer.Curve.LINEAR
            CrossfadeCurve.EQUAL_POWER -> PcmCrossfadeMixer.Curve.EQUAL_POWER
        }

        if (!safe.enabled || !eligible ||
            safe.durationMs <= 0 ||
            currentDurationMs <= 0 ||
            sampleRate <= 0
        ) {
            return CrossfadePlan(false, 0L, 0L, curve)
        }

        val durationMs = minOf(
            safe.durationMs.toLong(),
            currentDurationMs
        )

        val fadeStartMs = currentDurationMs - durationMs
        if (currentPositionMs < fadeStartMs) {
            return CrossfadePlan(
                false,
                durationMs * sampleRate / 1000L,
                0L,
                curve
            )
        }

        val positionMs = (currentPositionMs - fadeStartMs)
            .coerceIn(0L, durationMs)

        return CrossfadePlan(
            shouldStart = true,
            fadeDurationFrames = durationMs * sampleRate / 1000L,
            fadePositionFrames = positionMs * sampleRate / 1000L,
            curve = curve
        )
    }
}
