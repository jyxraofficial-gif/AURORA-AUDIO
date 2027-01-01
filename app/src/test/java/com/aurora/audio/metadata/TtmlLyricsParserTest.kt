package com.aurora.audio.metadata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TtmlLyricsParserTest {
    @Test fun parsesClockTimedParagraphsAndAppliesOffset() {
        val xml = """<?xml version="1.0"?>
            <tt xmlns="http://www.w3.org/ns/ttml">
              <body><div>
                <p begin="00:00:01.250" end="00:00:03.000">First line</p>
                <p begin="4s" dur="1500ms">Second line</p>
              </div></body>
            </tt>"""
        val lines = TtmlLyricsParser.parse(xml, additionalOffsetMs = 100)
        assertEquals(listOf(1350L, 4100L), lines.map { it.startMs })
        assertEquals(listOf("First line", "Second line"), lines.map { it.text })
    }

    @Test fun parsesNestedTimedWordSpans() {
        val xml = """<tt xmlns="http://www.w3.org/ns/ttml">
          <body><div><p begin="2s">
            <span begin="0.1s" dur="0.4s">Hello</span>
            <span begin="0.6s" dur="0.5s">world</span>
          </p></div></body>
        </tt>"""
        val line = TtmlLyricsParser.parse(xml).single()
        assertEquals(2000L, line.startMs)
        assertEquals("Hello world", line.text)
        assertEquals(listOf("Hello", "world"), line.words.map { it.text })
        assertEquals(listOf(2100L, 2600L), line.words.map { it.startMs })
        assertEquals(listOf(2500L, 3100L), line.words.map { it.endMs })
    }

    @Test fun supportsFrameAndTickTimingAndSortsParagraphs() {
        val xml = """<tt xmlns="http://www.w3.org/ns/ttml" frameRate="25" tickRate="100">
          <body><div>
            <p begin="50f">Later</p>
            <p begin="25t">Earlier</p>
          </div></body>
        </tt>"""
        val lines = TtmlLyricsParser.parse(xml)
        assertEquals(listOf(250L, 2000L), lines.map { it.startMs })
        assertTrue(lines.first().text == "Earlier")
    }

    @Test fun rejectsMalformedOrUnsafeXmlWithoutThrowing() {
        assertTrue(TtmlLyricsParser.parse("<tt><p>broken").isEmpty())
        val unsafe = """<!DOCTYPE foo [<!ENTITY x SYSTEM "file:///etc/passwd">]>
            <tt><body><div><p>&x;</p></div></body></tt>"""
        assertTrue(TtmlLyricsParser.parse(unsafe).isEmpty())
    }

    @Test fun supportsFrameClockAndSubFrameTiming() {
        val xml = """<tt xmlns="http://www.w3.org/ns/ttml" frameRate="25" subFrameRate="2">
          <body><div><p begin="00:00:01:12.1">Frame timed</p></div></body>
        </tt>"""
        val line = TtmlLyricsParser.parse(xml).single()
        assertEquals(1500L, line.startMs)
    }

    @Test fun rejectsInvalidSubframeAndClockComponents() {
        val xml = """<tt xmlns="http://www.w3.org/ns/ttml" frameRate="25" subFrameRate="2">
          <body><div>
            <p begin="00:00:01:12.2">Bad subframe</p>
            <p begin="00:61:01">Bad minutes</p>
            <p begin="00:00:60">Bad seconds</p>
          </div></body>
        </tt>"""
        val lines = TtmlLyricsParser.parse(xml)
        assertEquals(3, lines.size)
        assertTrue(lines.all { it.startMs == 0L })
    }

    @Test fun rejectsOversizedDocuments() {
        assertTrue(TtmlLyricsParser.parse("<tt>" + "x".repeat(2 * 1024 * 1024) + "</tt>").isEmpty())
    }

    @Test fun rejectsExcessivelyNestedTimedSpansWithoutRecursingUnboundedly() {
        val xml = buildString {
            append("<tt><body><p>")
            repeat(256) { append("<span>") }
            append("nested")
            repeat(256) { append("</span>") }
            append("</p></body></tt>")
        }
        assertTrue(TtmlLyricsParser.parse(xml).isEmpty())
    }

    @Test fun rejectsDocumentsWithTooManyParagraphsBeforeBuildingLyricRows() {
        val xml = buildString {
            append("<tt><body><div>")
            repeat(20_001) { append("<p>line</p>") }
            append("</div></body></tt>")
        }
        assertTrue(TtmlLyricsParser.parse(xml).isEmpty())
    }

    @Test fun boundsEnhancedWordsInLargeTimedSpans() {
        val xml = buildString {
            append("<tt><body><p><span begin=\"1s\">")
            repeat(20_001) { append("word ") }
            append("</span></p></body></tt>")
        }
        assertEquals(20_000, TtmlLyricsParser.parse(xml).single().words.size)
    }
}
