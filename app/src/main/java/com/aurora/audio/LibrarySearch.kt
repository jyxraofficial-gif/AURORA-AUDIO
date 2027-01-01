package com.aurora.audio

import java.text.Normalizer
import java.util.Locale

/** Unicode-safe search which preserves Indic combining marks and other scripts. */
object LibrarySearch {
    fun normalize(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT).trim()

    fun matches(query: String, vararg fields: String?): Boolean =
        matchesNormalized(normalize(query), fields)

    internal fun matchesNormalized(needle: String, fields: Array<out String?>): Boolean {
        if (needle.isEmpty()) return true
        return fields.any { field -> field != null && normalize(field).contains(needle) }
    }
}
