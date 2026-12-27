package com.aurora.audio

/**
 * Tracks consecutive source/decoder failures across rapid track transitions.
 * A successful start alone is not enough to clear the streak; callers reset it
 * only after a sustained period of uninterrupted playback.
 */
internal class PlaybackErrorRecoveryState {
    var consecutiveFailures: Int = 0
        private set

    /** Records one failed item and returns true once the whole queue has failed. */
    fun recordFailure(queueSize: Int): Boolean {
        require(queueSize >= 0) { "queueSize must not be negative" }
        if (queueSize == 0) return true
        consecutiveFailures = (consecutiveFailures + 1).coerceAtMost(queueSize)
        return consecutiveFailures >= queueSize
    }

    fun markStable() {
        consecutiveFailures = 0
    }
}
