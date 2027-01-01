package com.aurora.audio.metadata

import java.io.StringReader
import java.math.BigDecimal
import java.math.RoundingMode
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource

/**
 * Offline TTML/IMSC-style timed-text parser.
 *
 * Supports paragraph clock/offset timing and nested timed spans. It intentionally does not
 * resolve external resources, styling, regions, image subtitles, or network references.
 */
object TtmlLyricsParser {
    private data class Segment(val startMs: Long?, val endMs: Long?, val text: String)

    private val clockTime = Regex("""^(?:(\d+):)?(\d{1,2}):(\d{1,2})(?:[.,](\d+))?$""")
    private val frameClockTime = Regex("""^(\d+):(\d{2}):(\d{2}):(\d{2})(?:\.(\d+))?$""")
    private val offsetTime = Regex("""^([+-]?(?:\d+(?:\.\d*)?|\.\d+))(h|m|s|ms|f|t)$""", RegexOption.IGNORE_CASE)
    private val wordPattern = Regex("""\S+""")

    fun parse(content: String, additionalOffsetMs: Long = 0L): List<TimedLyricLine> {
        if (content.isBlank() || content.length > MAX_DOCUMENT_CHARS ||
            content.contains("<!DOCTYPE", ignoreCase = true) ||
            content.count { it == '<' } > MAX_XML_MARKUP_COUNT
        ) return emptyList()
        val document = try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                isXIncludeAware = false
                isExpandEntityReferences = false
                runCatching { setFeature("http://javax.xml.XMLConstants/feature/secure-processing", true) }
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
                runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
                runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
            }
            factory.newDocumentBuilder().apply {
                setEntityResolver { _, _ -> InputSource(StringReader("")) }
            }.parse(InputSource(StringReader(content)))
        } catch (_: Exception) {
            return emptyList()
        }
        val root = document.documentElement ?: return emptyList()
        val frameRate = root.getAttribute("frameRate")
            .takeIf { it.length <= MAX_TIME_ATTRIBUTE_CHARS }
            ?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: 30.0
        val multiplier = root.getAttribute("frameRateMultiplier")
            .takeIf { it.length <= MAX_TIME_ATTRIBUTE_CHARS }
            .orEmpty().trim().split(Regex("\\s+")).mapNotNull { it.toDoubleOrNull() }
            .let { if (it.size == 2 && it[1] != 0.0) it[0] / it[1] else 1.0 }
            .takeIf { it.isFinite() && it > 0.0 } ?: 1.0
        val effectiveFrameRate = frameRate * multiplier
        val tickRate = root.getAttribute("tickRate")
            .takeIf { it.length <= MAX_TIME_ATTRIBUTE_CHARS }
            ?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
            ?: effectiveFrameRate
        val subFrameRate = root.getAttribute("subFrameRate")
            .takeIf { it.length <= MAX_TIME_ATTRIBUTE_CHARS }
            ?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
        val output = mutableListOf<TimedLyricLine>()
        val paragraphs = root.getElementsByTagNameNS("*", "p")
        if (paragraphs.length > MAX_LYRIC_LINES) return emptyList()
        for (index in 0 until paragraphs.length) {
            val paragraph = paragraphs.item(index) as? Element ?: continue
            val begin = parseTime(paragraph.getAttribute("begin"), effectiveFrameRate, tickRate, subFrameRate) ?: 0L
            val end = parseTime(paragraph.getAttribute("end"), effectiveFrameRate, tickRate, subFrameRate)
                ?: paragraph.getAttribute("dur").takeIf { it.isNotBlank() }
                    ?.let { parseTime(it, effectiveFrameRate, tickRate, subFrameRate) }
                    ?.let { safeAdd(begin, it) }
            val segments = mutableListOf<Segment>()
            collectSegments(paragraph, begin, end, effectiveFrameRate, tickRate, subFrameRate, 0, segments)
            val text = segments.joinToString("") { it.text }.replace(Regex("\\s+"), " ").trim()
            if (text.isEmpty()) continue
            val start = safeAdd(begin, additionalOffsetMs).coerceAtLeast(0L)
            val words = buildList {
                for (segment in segments) {
                    val segmentStartMs = segment.startMs ?: continue
                    val segmentStart = safeAdd(segmentStartMs, additionalOffsetMs).coerceAtLeast(0L)
                    val segmentEnd = segment.endMs?.let { safeAdd(it, additionalOffsetMs).coerceAtLeast(0L) }
                    for (match in wordPattern.findAll(segment.text)) {
                        if (size >= MAX_LYRIC_WORDS) break
                        add(TimedLyricWord(segmentStart, match.value, segmentEnd))
                    }
                }
            }
            output += TimedLyricLine(start, text, words)
        }
        return output.sortedBy { it.startMs }
    }

    private fun collectSegments(
        element: Element,
        parentStart: Long,
        parentEnd: Long?,
        frameRate: Double,
        tickRate: Double,
        subFrameRate: Double,
        depth: Int,
        output: MutableList<Segment>
    ) {
        var cursor = parentStart
        val children = element.childNodes
        for (index in 0 until children.length) {
            val child = children.item(index)
            when (child.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                    val value = child.nodeValue.orEmpty()
                    if (value.isNotEmpty()) output += Segment(null, null, value)
                }
                Node.ELEMENT_NODE -> {
                    val childElement = child as? Element ?: continue
                    val localName = childElement.localName ?: childElement.tagName.substringAfter(':')
                    if (localName !in setOf("span", "br")) continue
                    if (localName == "br") {
                        output += Segment(null, null, " ")
                        continue
                    }
                    if (depth >= MAX_NESTED_SPAN_DEPTH) continue
                    val hasBegin = childElement.hasAttribute("begin")
                    val relativeBegin = parseTime(childElement.getAttribute("begin"), frameRate, tickRate, subFrameRate)
                    val childStart = relativeBegin?.let { safeAdd(parentStart, it) } ?: cursor
                    val explicitEnd = parseTime(childElement.getAttribute("end"), frameRate, tickRate, subFrameRate)
                        ?.let { safeAdd(parentStart, it) }
                    val duration = parseTime(childElement.getAttribute("dur"), frameRate, tickRate, subFrameRate)
                    val childEnd = explicitEnd ?: duration?.let { safeAdd(childStart, it) } ?: parentEnd
                    val segmentStart = if (hasBegin) childStart else null
                    val before = output.size
                    collectSegments(childElement, childStart, childEnd, frameRate, tickRate, subFrameRate, depth + 1, output)
                    if (segmentStart != null && output.size == before) {
                        output += Segment(segmentStart, childEnd, childElement.textContent.orEmpty())
                    } else if (segmentStart != null) {
                        for (i in before until output.size) {
                            val item = output[i]
                            if (item.startMs == null) output[i] = item.copy(startMs = segmentStart, endMs = childEnd)
                        }
                    }
                    cursor = childEnd ?: childStart
                }
            }
        }
    }

    private fun parseTime(raw: String, frameRate: Double, tickRate: Double, subFrameRate: Double): Long? {
        val value = raw.trim()
        if (value.isEmpty() || value.length > MAX_TIME_ATTRIBUTE_CHARS) return null
        val frameClock = frameClockTime.matchEntire(value)
        if (frameClock != null) {
            val hours = frameClock.groupValues[1].toLongOrNull() ?: 0L
            val minutes = frameClock.groupValues[2].toLongOrNull() ?: return null
            val seconds = frameClock.groupValues[3].toLongOrNull() ?: return null
            val frames = frameClock.groupValues[4].toLongOrNull() ?: return null
            val subframes = frameClock.groupValues[5].toLongOrNull() ?: 0L
            if (minutes !in 0L..59L || seconds !in 0L..59L ||
                frames.toDouble() >= frameRate || subframes.toDouble() >= subFrameRate
            ) return null
            return try {
                val wholeSeconds = BigDecimal(hours).multiply(BigDecimal(3600))
                    .add(BigDecimal(minutes * 60L + seconds))
                val frameMs = BigDecimal(frames * 1000L).divide(BigDecimal.valueOf(frameRate), 9, RoundingMode.HALF_UP)
                val subFrameMs = BigDecimal(subframes * 1000L)
                    .divide(BigDecimal.valueOf(frameRate * subFrameRate), 9, RoundingMode.HALF_UP)
                wholeSeconds.multiply(BigDecimal(1000)).add(frameMs).add(subFrameMs)
                    .setScale(0, RoundingMode.HALF_UP).longValueExact()
            } catch (_: ArithmeticException) { null }
        }
        val clock = clockTime.matchEntire(value)
        if (clock != null) {
            val hours = clock.groupValues[1].toLongOrNull() ?: 0L
            val minutes = clock.groupValues[2].toLongOrNull() ?: return null
            val seconds = clock.groupValues[3].toLongOrNull() ?: return null
            if (minutes !in 0L..59L || seconds !in 0L..59L) return null
            return try {
                val whole = BigDecimal(hours).multiply(BigDecimal(3600))
                    .add(BigDecimal(minutes * 60L + seconds)).multiply(BigDecimal(1000))
                val fraction = clock.groupValues[4]
                val fractionalMs = if (fraction.isEmpty()) BigDecimal.ZERO else
                    BigDecimal("0.$fraction").multiply(BigDecimal(1000))
                whole.add(fractionalMs).setScale(0, RoundingMode.HALF_UP).longValueExact()
            } catch (_: ArithmeticException) { null }
        }
        val offset = offsetTime.matchEntire(value) ?: return null
        val amount = offset.groupValues[1].toBigDecimalOrNull() ?: return null
        val unit = offset.groupValues[2].lowercase()
        val milliseconds = when (unit) {
            "h" -> amount.multiply(BigDecimal(3_600_000))
            "m" -> amount.multiply(BigDecimal(60_000))
            "s" -> amount.multiply(BigDecimal(1_000))
            "ms" -> amount
            "f" -> amount.multiply(BigDecimal(1000)).divide(BigDecimal.valueOf(frameRate), 6, RoundingMode.HALF_UP)
            "t" -> amount.multiply(BigDecimal(1000)).divide(BigDecimal.valueOf(tickRate), 6, RoundingMode.HALF_UP)
            else -> return null
        }
        return try { milliseconds.setScale(0, RoundingMode.HALF_UP).longValueExact() }
        catch (_: ArithmeticException) { null }
    }

    private const val MAX_DOCUMENT_CHARS = 2 * 1024 * 1024
    private const val MAX_XML_MARKUP_COUNT = 50_000
    private const val MAX_LYRIC_LINES = 20_000
    private const val MAX_LYRIC_WORDS = 20_000
    private const val MAX_TIME_ATTRIBUTE_CHARS = 64
    private const val MAX_NESTED_SPAN_DEPTH = 128

    private fun safeAdd(a: Long, b: Long): Long =
        if (b > 0 && a > Long.MAX_VALUE - b) Long.MAX_VALUE
        else if (b < 0 && a < Long.MIN_VALUE - b) Long.MIN_VALUE
        else a + b
}
