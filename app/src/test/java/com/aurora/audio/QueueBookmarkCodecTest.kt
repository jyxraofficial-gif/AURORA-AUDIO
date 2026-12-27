package com.aurora.audio

import org.junit.Assert.*
import org.junit.Test

class QueueBookmarkCodecTest {
    private val tracks = listOf(
        PersistedTrack("one", "content://music/1", "First", "Artist", "Album", null),
        PersistedTrack("two", "content://music/2", "Second", "Artist", "Album", "content://art/2")
    )

    private fun bookmark(
        id: String = "bookmark-1",
        name: String = "Road trip",
        index: Int = 1,
        position: Long = 45_000L
    ) = QueueBookmark(id, name, tracks, index, position, true, 2, 1_700_000_000_000L)

    @Test fun roundTripPreservesQueueAndPlaybackCursor() {
        val expected = listOf(bookmark())
        assertEquals(expected, QueueBookmarkCodec.decode(QueueBookmarkCodec.encode(expected)))
    }

    @Test fun duplicateIdsAreIgnoredDuringDecode() {
        val encoded = QueueBookmarkCodec.encode(listOf(bookmark(), bookmark(name = "Duplicate")))
        assertEquals(1, QueueBookmarkCodec.decode(encoded).size)
        assertEquals("Road trip", QueueBookmarkCodec.decode(encoded).single().name)
    }

    @Test fun invalidAndUnsupportedDocumentsAreRejectedSafely() {
        assertTrue(QueueBookmarkCodec.decode(null).isEmpty())
        assertTrue(QueueBookmarkCodec.decode("{broken").isEmpty())
        assertTrue(QueueBookmarkCodec.decode("""{"version":99,"items":[]}""").isEmpty())
        assertTrue(QueueBookmarkCodec.decode(" ".repeat(8_000_001)).isEmpty())
    }

    @Test fun bookmarkWithoutUsableTracksIsSkipped() {
        val raw = """{"version":1,"items":[{"id":"empty","name":"Empty","tracks":[]}]}"""
        assertTrue(QueueBookmarkCodec.decode(raw).isEmpty())
    }

    @Test fun missingTrackUriIsSkippedAndRemainingTracksSurvive() {
        val raw = """{"version":1,"items":[{"id":"one","name":"Valid","tracks":[{"title":"bad"},{"uri":"content://music/ok"}]}]}"""
        val decoded = QueueBookmarkCodec.decode(raw).single()
        assertEquals(1, decoded.tracks.size)
        assertEquals("content://music/ok", decoded.tracks.single().uri)
    }

    @Test fun cursorAndPositionAreClampedOnDecode() {
        val raw = """{"version":1,"items":[{"id":"one","name":"Valid","tracks":[{"uri":"content://music/1"}],"currentIndex":99,"positionMs":-5,"repeat":99,"savedAt":-1}]}"""
        val decoded = QueueBookmarkCodec.decode(raw).single()
        assertEquals(0, decoded.currentIndex)
        assertEquals(0L, decoded.positionMs)
        assertEquals(2, decoded.repeatMode)
        assertEquals(0L, decoded.savedAtEpochMs)
    }

    @Test fun encodedBookmarkCountIsBounded() {
        val many = (0 until 105).map { bookmark(id = "id-$it", name = "Queue $it") }
        assertEquals(100, QueueBookmarkCodec.decode(QueueBookmarkCodec.encode(many)).size)
    }

    @Test fun encodingLargeBookmarkStaysWithinDecodeLimitAndKeepsNewestEntries() {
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
        val encoded = QueueBookmarkCodec.encode(
            listOf(QueueBookmark("large", "Large queue", largeTracks, 9_999, 0, false, 0, 1))
        )
        val decoded = QueueBookmarkCodec.decode(encoded).single()
        assertTrue(encoded.length <= 8_000_000)
        assertTrue(decoded.tracks.size < largeTracks.size)
        assertEquals(decoded.tracks.lastIndex, decoded.currentIndex)
    }
}
