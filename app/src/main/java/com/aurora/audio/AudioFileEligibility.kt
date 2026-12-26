package com.aurora.audio

/**
 * Guards the music library against media rows that point to video containers
 * or do not identify themselves as audio. This is intentionally conservative:
 * the MediaStore audio scanner supplies the MIME type, while known video
 * extensions are rejected even if their metadata is misleading.
 */
internal object AudioFileEligibility {
    private val videoExtensions = setOf(
        "3gp", "avi", "flv", "m2ts", "m4v", "mkv", "mov",
        "mp4", "mpeg", "mpg", "mts", "ts", "webm", "wmv"
    )

    fun isPlayableAudio(mimeType: String?, displayName: String?): Boolean {
        val normalizedMime = mimeType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase()
            ?: return false
        if (!normalizedMime.startsWith("audio/")) return false

        val extension = displayName
            ?.substringAfterLast('.', missingDelimiterValue = "")
            ?.trim()
            ?.lowercase()
            .orEmpty()
        return extension !in videoExtensions
    }
}
