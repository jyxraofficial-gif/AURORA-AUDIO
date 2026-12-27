package com.aurora.audio

import org.junit.Assert.*
import org.junit.Test

class PlaybackQueueSnapshotCodecTest {
    private val tracks = listOf(
        PersistedTrack("song-1", "content://music/1", "First", "Artist A", "Album A", null),
        PersistedTrack("song-2", "content://music/2", "Second", "Artist B", "Album B", "content://art/2")
    )

    @Test fun roundTripPreservesQueueAndPlaybackState() {
        val expected = PlaybackQueueSnapshot(tracks, 1, 125_000L, true, 2, wasPlaying = true)
        assertEquals(expected, PlaybackQueueSnapshotCodec.decode(PlaybackQueueSnapshotCodec.encode(expected)))
    }

    @Test fun versionOneSnapshotsRemainCompatibleAndRestorePaused() {
        val decoded = PlaybackQueueSnapshotCodec.decode(
            """{"version":1,"tracks":[{"uri":"content://music/1"}],"currentIndex":0,"positionMs":1234}"""
        )
        assertEquals(1, decoded?.tracks?.size)
        assertFalse(decoded?.wasPlaying ?: true)
    }

    @Test fun versionTwoPersistsRequestedPlaybackState() {
        val snapshot = PlaybackQueueSnapshot(tracks, 0, 12_000L, false, 0, wasPlaying = true)
        assertTrue(PlaybackQueueSnapshotCodec.decode(PlaybackQueueSnapshotCodec.encode(snapshot))?.wasPlaying == true)
    }

    @Test fun emptyQueueHasNoCurrentIndex() {
        val decoded = PlaybackQueueSnapshotCodec.decode(
            PlaybackQueueSnapshotCodec.encode(PlaybackQueueSnapshot(emptyList(), -1, 0L, false, 0))
        )
        assertEquals(-1, decoded?.currentIndex)
        assertTrue(decoded?.tracks?.isEmpty() == true)
    }

    @Test fun invalidCurrentIndexIsClampedToAvailableTracks() {
        val decoded = PlaybackQueueSnapshotCodec.decode(
            PlaybackQueueSnapshotCodec.encode(PlaybackQueueSnapshot(tracks, 99, 0L, false, 0))
        )
        assertEquals(1, decoded?.currentIndex)
    }

    @Test fun negativePositionIsNormalizedToZero() {
        val decoded = PlaybackQueueSnapshotCodec.decode(
            PlaybackQueueSnapshotCodec.encode(PlaybackQueueSnapshot(tracks, 0, -50L, false, 0))
        )
        assertEquals(0L, decoded?.positionMs)
    }

    @Test fun repeatModeIsClampedToSupportedMedia3RangeOnEncodeAndDecode() {
        val encoded = PlaybackQueueSnapshotCodec.encode(
            PlaybackQueueSnapshot(tracks, 0, 0L, false, 99)
        )
        assertEquals(2, PlaybackQueueSnapshotCodec.decode(encoded)?.repeatMode)
        val decoded = PlaybackQueueSnapshotCodec.decode(
            """{"version":1,"tracks":[{"uri":"content://music/1"}],"currentIndex":0,"positionMs":0,"repeatMode":-9}"""
        )
        assertEquals(0, decoded?.repeatMode)
    }

    @Test fun oversizedAndMalformedSnapshotsAreRejected() {
        assertNull(PlaybackQueueSnapshotCodec.decode("{not-json"))
        assertNull(PlaybackQueueSnapshotCodec.decode("""{"version":2,"tracks":[]}"""))
        assertNull(PlaybackQueueSnapshotCodec.decode(" ".repeat(8_000_001)))
    }

    @Test fun trackWithoutUriIsRejected() {
        assertNull(PlaybackQueueSnapshotCodec.decode("""{"version":1,"tracks":[{"title":"Missing URI"}]}"""))
    }

    @Test fun encodingLargeQueueStaysWithinDecodeLimitAndRemainsRestorable() {
        val largeTracks = (0 until 10_000).map { index ->
            PersistedTrack(
                "id-$index",
                "content://music/" + "u".repeat(1_900) + index,
                "T".repeat(500),
                "Artist",
                "Album",
                null
            )
        }
        val encoded = PlaybackQueueSnapshotCodec.encode(
            PlaybackQueueSnapshot(largeTracks, largeTracks.lastIndex, 9_000L, false, 0)
        )
        val decoded = PlaybackQueueSnapshotCodec.decode(encoded)
        assertTrue(encoded.length <= 8_000_000)
        assertNotNull(decoded)
        assertTrue(decoded!!.tracks.size < largeTracks.size)
        assertEquals(decoded.tracks.lastIndex, decoded.currentIndex)
    }
}
