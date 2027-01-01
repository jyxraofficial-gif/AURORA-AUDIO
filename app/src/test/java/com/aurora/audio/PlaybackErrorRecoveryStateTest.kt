package com.aurora.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackErrorRecoveryStateTest {
    @Test
    fun allowsSkippingFailedItemsUntilEveryQueueItemHasFailed() {
        val state = PlaybackErrorRecoveryState()
        assertFalse(state.recordFailure(3))
        assertEquals(1, state.consecutiveFailures)
        assertFalse(state.recordFailure(3))
        assertEquals(2, state.consecutiveFailures)
        assertTrue(state.recordFailure(3))
        assertEquals(3, state.consecutiveFailures)
    }

    @Test
    fun startingAnotherTrackDoesNotImplicitlyClearFailureStreak() {
        val state = PlaybackErrorRecoveryState()
        assertFalse(state.recordFailure(4))
        assertFalse(state.recordFailure(4))
        assertEquals(2, state.consecutiveFailures)
        assertFalse(state.recordFailure(4))
        assertEquals(3, state.consecutiveFailures)
    }

    @Test
    fun sustainedPlaybackCanResetFailureStreak() {
        val state = PlaybackErrorRecoveryState()
        assertFalse(state.recordFailure(4))
        assertFalse(state.recordFailure(4))
        state.markStable()
        assertEquals(0, state.consecutiveFailures)
        assertFalse(state.recordFailure(4))
        assertEquals(1, state.consecutiveFailures)
    }

    @Test
    fun emptyQueueIsTerminalAndInvalidSizeIsRejected() {
        val state = PlaybackErrorRecoveryState()
        assertTrue(state.recordFailure(0))
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            state.recordFailure(-1)
        }
    }
}
