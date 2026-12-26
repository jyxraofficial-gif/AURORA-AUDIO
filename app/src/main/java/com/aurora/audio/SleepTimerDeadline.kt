package com.aurora.audio

/**
 * Wall-clock deadline helpers shared by the playback service and its UI.
 * Keeping the rounding rules in one place prevents timer labels drifting
 * from the deadline that actually pauses playback.
 */
internal object SleepTimerDeadline {
    private const val MILLIS_PER_MINUTE = 60_000L

    fun afterMinutes(minutes: Int, nowMs: Long): Long {
        return nowMs + minutes.coerceAtLeast(0).toLong() * MILLIS_PER_MINUTE
    }

    fun remainingMillis(deadlineMs: Long, nowMs: Long): Long {
        return (deadlineMs - nowMs).coerceAtLeast(0L)
    }

    fun remainingMinutes(deadlineMs: Long, nowMs: Long): Int {
        val remaining = remainingMillis(deadlineMs, nowMs)
        return ((remaining + MILLIS_PER_MINUTE - 1L) / MILLIS_PER_MINUTE)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
    }
}
