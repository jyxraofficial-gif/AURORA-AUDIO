package com.aurora.audio

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class LibraryCollectionsTest {
    @Test fun classifiesSourceFormatsWithoutGuessingOutput() {
        assertEquals(AudioCollection.DSD, LibraryCollections.collection("track.dsf"))
        assertEquals(AudioCollection.LOSSLESS, LibraryCollections.collection("track.flac"))
        assertEquals(AudioCollection.HI_RES, LibraryCollections.collection("track.flac", 96_000))
        assertEquals(AudioCollection.COMPRESSED, LibraryCollections.collection("track.mp3"))
        assertEquals(AudioCollection.UNKNOWN, LibraryCollections.collection("track.bin"))
    }

    @Test fun extensionNormalizationUsesLocaleIndependentRules() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals("flac", LibraryCollections.extension("TRACK.FLAC"))
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test fun genreNamesAreNormalizedSafely() {
        assertEquals("Jazz", LibraryCollections.genreKey("  Jazz  "))
        assertEquals("Unknown genre", LibraryCollections.genreKey(null))
    }
}
