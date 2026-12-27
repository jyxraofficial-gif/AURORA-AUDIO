package com.aurora.audio.metadata

import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BoundedTextReaderTest {
    @Test fun acceptsTextAtTheExactLimit() {
        assertEquals("abc", BoundedTextReader.read(StringReader("abc"), 3))
    }

    @Test fun rejectsTextOverTheLimitInsteadOfReturningTruncatedContent() {
        assertNull(BoundedTextReader.read(StringReader("abcd"), 3))
    }

    @Test fun readsAcrossMultipleChunks() {
        val source = "x".repeat(20_000)
        assertEquals(source, BoundedTextReader.read(StringReader(source), 20_000))
    }

    @Test fun acceptsEmptyTextWithZeroLimit() {
        assertEquals("", BoundedTextReader.read(StringReader(""), 0))
        assertNull(BoundedTextReader.read(StringReader("x"), 0))
    }
}
