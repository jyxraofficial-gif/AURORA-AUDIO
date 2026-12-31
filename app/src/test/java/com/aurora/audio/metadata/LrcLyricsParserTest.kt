package com.aurora.audio.metadata

import org.junit.Assert.*
import org.junit.Test

class LrcLyricsParserTest {
    @Test fun parsesMultipleLineTimestampsAndFractions() {
        val lines = LrcLyricsParser.parse("[ar:Artist]\n[offset:120]\n[00:01.2][00:02:34.56]Hello")
        assertEquals(2, lines.size)
        assertEquals(1320L, lines[0].startMs)
        assertEquals(154680L, lines[1].startMs)
        assertEquals("Hello", lines[0].text)
    }

    @Test fun parsesEnhancedWordTimingAndAppliesOffset() {
        val lines = LrcLyricsParser.parse("[00:10.00]<00:10.10>Hello <00:10.60>world", 50)
        assertEquals(1, lines.size)
        assertEquals("Hello world", lines[0].text)
        assertEquals(2, lines[0].words.size)
        assertEquals(10150L, lines[0].words[0].startMs)
        assertEquals(10650L, lines[0].words[0].endMs)
        assertEquals(10650L, lines[0].words[1].startMs)
        assertNull(lines[0].words[1].endMs)
    }

    @Test fun ignoresMetadataAndMalformedLines() {
        val lines = LrcLyricsParser.parse("[ti:Title]\n[ar:Artist]\n[01:01.999]Valid\nnot a lyric")
        assertEquals(1, lines.size)
        assertEquals(61999L, lines.single().startMs)
    }

    @Test fun rejectsOutOfRangeSecondsButAllowsLongElapsedMinutes() {
        val lines = LrcLyricsParser.parse(
            "[00:99.00]Invalid seconds\n[61:02.00]Long elapsed minute"
        )
        assertEquals(1, lines.size)
        assertEquals(3_662_000L, lines.single().startMs)
        assertEquals("Long elapsed minute", lines.single().text)
    }

    @Test fun ignoresEnhancedWordTimestampsWithOutOfRangeSeconds() {
        val lines = LrcLyricsParser.parse("[00:10.00]<00:99.00>bad <00:10.50>good")
        assertEquals(1, lines.size)
        assertEquals(1, lines.single().words.size)
        assertEquals("good", lines.single().words.single().text)
        assertEquals(10_500L, lines.single().words.single().startMs)
    }

    @Test fun rejectsOversizedDocumentsWithoutParsingPartialLyrics() {
        val oversized = "[00:01.00]" + "x".repeat(2 * 1024 * 1024)
        assertTrue(LrcLyricsParser.parse(oversized).isEmpty())
    }

    @Test fun boundsLinesAndEnhancedWordsFromDenseDocuments() {
        val manyLines = buildString {
            repeat(20_001) { append("[00:01.00]line\n") }
        }
        assertEquals(20_000, LrcLyricsParser.parse(manyLines).size)

        val manyWords = buildString {
            append("[00:01.00]")
            repeat(20_001) { append("<00:01.00>word ") }
        }
        assertEquals(20_000, LrcLyricsParser.parse(manyWords).single().words.size)
    }

    @Test fun clampsNegativeOffsetsAtZeroAndSortsLines() {
        val lines = LrcLyricsParser.parse("[00:02.00]Later\n[00:01.00]Earlier", -1500)
        assertEquals(listOf(0L, 500L), lines.map { it.startMs })
    }
}
