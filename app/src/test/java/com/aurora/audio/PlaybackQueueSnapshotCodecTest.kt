package com.aurora.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackQueueSnapshotCodecTest {

    private val tracks = listOf(
        PersistedTrack("song-1", "content://music/1", "First", "Artist A", "Album A", null),
        PersistedTrack("song-2", "content://music/2", "Second", "Artist B", "Album B", "content://art/2")
    )

    @Test
    fun roundTripPreservesQueueAndPlaybackState() {
        val expected = PlaybackQueueSnapshot(tracks, 1, 125_000L, true, 2)
        val decoded = PlaybackQueueSnapshotCodec.decode(PlaybackQueueSnapshotCodec.encode(expected))
        assertEquals(expected, decoded)
    }

    @Test
    fun emptyQueueHasNoCurrentIndex() {
        val decoded = PlaybackQueueSnapshotCodec.decode(
            PlaybackQueueSnapshotCodec.encode(PlaybackQueueSnapshot(emptyList(), -1, 0L, false, 0))
        )
        assertEquals(-1, decoded?.currentIndex)
        assertTrue(decoded?.tracks?.isEmpty() == true)
    }

    @Test
    fun invalidCurrentIndexIsClampedToAvailableTracks() {
        val decoded = PlaybackQueueSnapshotCodec.decode(
            PlaybackQueueSnapshotCodec.encode(PlaybackQueueSnapshot(tracks, 99, 0L, false, 0))
        )
        assertEquals(1, decoded?.currentIndex)
    }

    @Test
    fun negativePositionIsNormalizedToZero() {
        val decoded = PlaybackQueueSnapshotCodec.decode(
            PlaybackQueueSnapshotCodec.encode(PlaybackQueueSnapshot(tracks, 0, -50L, false, 0))
        )
        assertEquals(0L, decoded?.positionMs)
    }

    @Test
    fun malformedAndUnsupportedSnapshotsAreRejected() {
        assertNull(PlaybackQueueSnapshotCodec.decode("{not-json"))
        assertNull(PlaybackQueueSnapshotCodec.decode("""{"version":2,"tracks":[]}"""))
    }

    @Test
    fun trackWithoutUriIsRejected() {
        val invalid = """{"version":1,"tracks":[{"title":"Missing URI"}]}"""
        assertNull(PlaybackQueueSnapshotCodec.decode(invalid))
    }
}
