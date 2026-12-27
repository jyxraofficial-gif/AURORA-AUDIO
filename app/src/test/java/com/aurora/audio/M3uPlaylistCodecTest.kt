package com.aurora.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class M3uPlaylistCodecTest {
    private val songs = listOf(
        Song("First Track", "Artist One", "Album", "content://media/audio/1"),
        Song("दूसरा गीत", "कलाकार", "Album Two", "content://media/audio/2")
    )

    @Test fun roundTripsVeloraContentUris() {
        val resolved = M3uPlaylistCodec.resolve(M3uPlaylistCodec.parse(M3uPlaylistCodec.encode("Test", songs)), songs)
        assertEquals(songs, resolved)
    }
    @Test fun parsesUtf8BomAndExtinfMetadata() {
        val entries = M3uPlaylistCodec.parse("\uFEFF#EXTM3U\r\n#EXTINF:210,Artist One - First Track\r\ncontent://media/audio/1\r\n")
        assertEquals(1, entries.size)
        assertEquals(210, entries.first().durationSeconds)
        assertEquals("Artist One - First Track", entries.first().displayTitle)
    }
    @Test fun ignoresCommentsAndEmptyLines() {
        assertEquals(1, M3uPlaylistCodec.parse("#EXTM3U\n#EXTVLCOPT:network-caching=1000\n\ncontent://media/audio/1\n").size)
    }
    @Test fun ambiguousFileNamesAreNotGuessed() {
        val duplicate = songs + songs.first().copy(uri = "content://other/audio/1")
        val entries = M3uPlaylistCodec.parse("#EXTM3U\n/unknown/First%20Track.mp3\n")
        assertTrue(M3uPlaylistCodec.resolve(entries, duplicate).isEmpty())
    }
    @Test fun preservesLiteralPlusInUriPathDuringFilenameMatching() {
        val song = songs.first().copy(uri = "content://provider/music/A+B.mp3")
        val entry = M3uEntry(null, null, "/old/location/A+B.mp3")
        assertEquals(listOf(song), M3uPlaylistCodec.resolve(listOf(entry), listOf(song)))
    }
    @Test fun skipsOverlongLinesInsteadOfTruncatingAPath() {
        val content = "#EXTM3U\n" + "x".repeat(9_000) + "\ncontent://media/audio/1"
        val entries = M3uPlaylistCodec.parse(content)
        assertEquals(listOf("content://media/audio/1"), entries.map { it.location })
    }
    @Test fun rejectsOversizedPlaylistDocuments() {
        assertTrue(M3uPlaylistCodec.parse("#EXTM3U\n" + "x".repeat(8 * 1024 * 1024)).isEmpty())
    }
}
