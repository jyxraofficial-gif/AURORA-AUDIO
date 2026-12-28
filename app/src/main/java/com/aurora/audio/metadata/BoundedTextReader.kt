package com.aurora.audio.metadata

import java.io.Reader

/** Reads under a hard character budget without buffering an oversized document. */
internal object BoundedTextReader {
    fun read(reader: Reader, maxChars: Int): String? {
        require(maxChars >= 0) { "maxChars must not be negative" }
        val output = StringBuilder(minOf(maxChars, 8_192))
        val buffer = CharArray(minOf(maxChars + 1, 8_192).coerceAtLeast(1))
        while (true) {
            val count = reader.read(buffer)
            if (count < 0) return output.toString()
            if (output.length.toLong() + count.toLong() > maxChars.toLong()) return null
            output.append(buffer, 0, count)
        }
    }
}
