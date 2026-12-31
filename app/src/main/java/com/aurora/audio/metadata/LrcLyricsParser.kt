package com.aurora.audio.metadata

/** A word with an absolute playback timestamp parsed from Enhanced LRC. */
data class TimedLyricWord(
    val startMs: Long,
    val text: String,
    val endMs: Long? = null
)

/** A lyric line; words are populated when Enhanced LRC word timestamps are present. */
data class TimedLyricLine(
    val startMs: Long,
    val text: String,
    val words: List<TimedLyricWord> = emptyList()
)

/**
 * Parses LRC and Enhanced LRC without network access. Supports repeated line timestamps,
 * [offset:] metadata, fractional timestamps with 1–3 digits, and word-level timestamps.
 */
object LrcLyricsParser {
    private val lineTimestamp = Regex("""\[(?:(\d{1,2}):)?(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val wordTimestamp = Regex("""<(?:(\d{1,2}):)?(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?>""")
    private val offsetTag = Regex("""\[offset:([+-]?\d+)]""", RegexOption.IGNORE_CASE)
    private val metadataTag = Regex("""\[[A-Za-z][A-Za-z0-9_-]*:[^]]*]""")

    fun parse(content: String, additionalOffsetMs: Long = 0L): List<TimedLyricLine> {
        if (content.length > MAX_DOCUMENT_CHARS) return emptyList()
        val embeddedOffset = offsetTag.findAll(content)
            .firstOrNull()?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        val totalOffset = safeAdd(embeddedOffset, additionalOffsetMs)
        return content.lineSequence().take(MAX_INPUT_LINES).flatMap { rawLine ->
            val timestamps = lineTimestamp.findAll(rawLine).take(MAX_LYRIC_LINES).toList()
            if (timestamps.isEmpty()) {
                emptySequence()
            } else {
                val text = metadataTag.replace(lineTimestamp.replace(rawLine, ""), "").trim()
                if (text.isEmpty()) {
                    emptySequence()
                } else {
                    val words = parseWords(text, totalOffset)
                    timestamps.asSequence().mapNotNull { match ->
                        val parsedTimestamp = timestamp(match.groupValues) ?: return@mapNotNull null
                        val start = safeAdd(parsedTimestamp, totalOffset).coerceAtLeast(0L)
                        TimedLyricLine(start, textWithoutWordTimestamps(text), words)
                    }
                }
            }
        }.take(MAX_LYRIC_LINES).sortedBy { it.startMs }.toList()
    }

    private fun parseWords(text: String, offset: Long): List<TimedLyricWord> {
        val matches = wordTimestamp.findAll(text).take(MAX_LYRIC_WORDS).toList()
        if (matches.isEmpty()) return emptyList()
        return matches.mapIndexedNotNull { index, match ->
            val parsedTimestamp = timestamp(match.groupValues) ?: return@mapIndexedNotNull null
            val start = safeAdd(parsedTimestamp, offset).coerceAtLeast(0L)
            val from = match.range.last + 1
            val until = matches.getOrNull(index + 1)?.range?.first ?: text.length
            val word = text.substring(from, until).trim()
            if (word.isEmpty()) null else TimedLyricWord(
                startMs = start,
                text = word,
                endMs = matches.getOrNull(index + 1)?.let { next ->
                    timestamp(next.groupValues)?.let { safeAdd(it, offset).coerceAtLeast(0L) }
                }
            )
        }
    }

    private fun textWithoutWordTimestamps(text: String): String =
        wordTimestamp.replace(text, "").trim()

    private fun timestamp(groups: List<String>): Long? {
        val hours = groups.getOrNull(1)?.toLongOrNull() ?: 0L
        val minutes = groups.getOrNull(2)?.toLongOrNull() ?: return null
        val seconds = groups.getOrNull(3)?.toLongOrNull() ?: return null
        // LRC permits elapsed minutes above 59, but seconds must remain a
        // conventional 00–59 field. Reject malformed stamps instead of
        // interpreting values such as [00:99] as an extra minute.
        if (seconds !in 0L..59L) return null
        val fraction = groups.getOrNull(4).orEmpty()
        val millis = when (fraction.length) {
            1 -> fraction.toLongOrNull()?.times(100L) ?: 0L
            2 -> fraction.toLongOrNull()?.times(10L) ?: 0L
            3 -> fraction.toLongOrNull() ?: 0L
            else -> 0L
        }
        return ((hours * 60L + minutes) * 60L + seconds) * 1000L + millis
    }

    private const val MAX_DOCUMENT_CHARS = 2 * 1024 * 1024
    private const val MAX_LYRIC_LINES = 20_000
    private const val MAX_LYRIC_WORDS = 20_000
    private const val MAX_INPUT_LINES = MAX_LYRIC_LINES * 4

    private fun safeAdd(first: Long, second: Long): Long =
        if (second > 0 && first > Long.MAX_VALUE - second) Long.MAX_VALUE
        else if (second < 0 && first < Long.MIN_VALUE - second) Long.MIN_VALUE
        else first + second
}
