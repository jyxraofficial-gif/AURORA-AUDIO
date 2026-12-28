package com.aurora.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySearchTest {
    @Test fun matchesHindiMetadataWithoutStrippingIndicMarks() {
        assertTrue(LibrarySearch.matches("कहानी", "नई कहानी"))
    }
    @Test fun matchesArabicMetadata() {
        assertTrue(LibrarySearch.matches("موسيقى", "موسيقى هادئة"))
    }
    @Test fun normalizesCompatibilityFormsAndCase() {
        assertTrue(LibrarySearch.matches("ＡＢＣ", "abc"))
        assertTrue(LibrarySearch.matches("SONY", "Sony Walkman"))
    }
    @Test fun rejectsUnrelatedText() {
        assertFalse(LibrarySearch.matches("jazz", "classical"))
    }
}
