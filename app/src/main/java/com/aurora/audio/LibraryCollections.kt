package com.aurora.audio

import java.util.Locale

/** Source-file facets only; these never claim to describe the negotiated output device. */
internal enum class AudioCollection { LOSSLESS, HI_RES, DSD, COMPRESSED, UNKNOWN }

internal object LibraryCollections {
    private val lossless = setOf("flac", "wav", "aiff", "aif", "alac", "ape", "wv")
    private val compressed = setOf("mp3", "aac", "m4a", "ogg", "opus", "wma")
    private val dsd = setOf("dsf", "dff")

    fun extension(uriOrName: String): String {
        val clean = uriOrName.substringBefore('?').substringBefore('#')
        return clean.substringAfterLast('.', "").lowercase(Locale.ROOT)
    }

    fun collection(uriOrName: String, sampleRateHz: Int? = null): AudioCollection {
        val ext = extension(uriOrName)
        return when {
            ext in dsd -> AudioCollection.DSD
            ext in lossless && (sampleRateHz ?: 0) > 48_000 -> AudioCollection.HI_RES
            ext in lossless -> AudioCollection.LOSSLESS
            ext in compressed -> AudioCollection.COMPRESSED
            else -> AudioCollection.UNKNOWN
        }
    }

    fun genreKey(genre: String?): String =
        genre?.trim()?.takeIf { it.isNotEmpty() } ?: "Unknown genre"
}
