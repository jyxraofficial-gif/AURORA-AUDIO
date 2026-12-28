package com.aurora.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerQueueUiStateTest {
    @Test
    fun emptyQueueHasNoCurrentIndex() {
        assertEquals(-1, resolveCurrentMediaItemIndex(0, -1))
    }

    @Test
    fun validRestoredIndexIsPreserved() {
        assertEquals(3, resolveCurrentMediaItemIndex(5, 3))
    }

    @Test
    fun unsetIndexFallsBackToFirstQueuedTrack() {
        assertEquals(0, resolveCurrentMediaItemIndex(5, -1))
    }

    @Test
    fun outOfRangeIndexFallsBackToFirstQueuedTrack() {
        assertEquals(0, resolveCurrentMediaItemIndex(5, 7))
    }
}
