package com.aurora.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class SleepTimerDeadlineTest {

    @Test
    fun createsDeadlineFromRequestedMinutes() {
        assertEquals(1_900_000L, SleepTimerDeadline.afterMinutes(15, 1_000_000L))
    }

    @Test
    fun negativeDurationBehavesAsImmediateDeadline() {
        assertEquals(1_000L, SleepTimerDeadline.afterMinutes(-5, 1_000L))
    }

    @Test
    fun remainingTimeNeverBecomesNegative() {
        assertEquals(0L, SleepTimerDeadline.remainingMillis(900L, 1_000L))
    }

    @Test
    fun remainingMinutesRoundsUpForVisibleCountdown() {
        assertEquals(2, SleepTimerDeadline.remainingMinutes(61_001L, 1_000L))
        assertEquals(1, SleepTimerDeadline.remainingMinutes(61_000L, 1_000L))
        assertEquals(0, SleepTimerDeadline.remainingMinutes(1_000L, 1_000L))
    }

    @Test
    fun expiredDeadlineHasNoRemainingMinutes() {
        assertEquals(0, SleepTimerDeadline.remainingMinutes(10L, 20L))
    }
}
