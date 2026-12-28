package com.aurora.audio

/**
 * Conservative audio-file filter shared by MediaStore and SAF scans.
 * Explicit video MIME types/extensions always win; recognised audio extensions
 * are accepted when document providers omit or mislabel the MIME type.
 */
internal object AudioFileEligibility {
    private val videoExtensions = setOf(
        "3gp", "avi", "flv", "m2ts", "m4v", "mkv", "mov",
        "mp4", "mpeg", "mpg", "mts", "ts", "webm", "wmv"
    )
    private val audioExtensions = setOf(
        "aac", "aif", "aiff", "alac", "ape", "dff", "dsf", "flac",
        "m4a", "mp3", "mpc", "oga", "ogg", "opus", "wav", "wma", "wv"
    )

    fun isPlayableAudio(mimeType: String?, displayName: String?): Boolean {
        val extension = displayName
            ?.substringAfterLast('.', missingDelimiterValue = "")
            ?.trim()
            ?.lowercase()
            .orEmpty()
        if (extension in videoExtensions) return false

        val normalizedMime = mimeType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase()
            .orEmpty()
        if (normalizedMime.startsWith("video/")) return false
        if (normalizedMime.startsWith("audio/")) return true
        return extension in audioExtensions
    }
}
