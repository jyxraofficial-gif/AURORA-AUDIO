package com.aurora.audio

import java.net.URLDecoder
import java.nio.charset.StandardCharsets

data class M3uEntry(val durationSeconds: Int?, val displayTitle: String?, val location: String)

/** M3U8-compatible codec. Velora exports content URIs for reliable same-device round trips. */
object M3uPlaylistCodec {
    private const val MAX_ENTRIES = 20_000
    private const val MAX_LINE_LENGTH = 8_192
    private const val MAX_CONTENT_CHARS = 8 * 1024 * 1024

    fun encode(name: String, songs: List<Song>): String = buildString {
        append("#EXTM3U\n")
        songs.take(MAX_ENTRIES).forEach { song ->
            val title = (song.artist + " - " + song.title).replace('\r', ' ').replace('\n', ' ').take(512)
            append("#EXTINF:-1,").append(title).append('\n')
            append(song.uri.replace('\r', ' ').replace('\n', ' ')).append('\n')
        }
    }

    fun parse(content: String): List<M3uEntry> {
        if (content.length > MAX_CONTENT_CHARS) return emptyList()
        val entries = ArrayList<M3uEntry>()
        var duration: Int? = null
        var title: String? = null
        content.removePrefix("\uFEFF").lineSequence().take(MAX_ENTRIES * 4).forEach { raw ->
            if (raw.length > MAX_LINE_LENGTH) {
                duration = null
                title = null
                return@forEach
            }
            val line = raw.trim()
            if (line.isEmpty()) return@forEach
            when {
                line.startsWith("#EXTINF:", true) -> {
                    val value = line.substringAfter(':')
                    val comma = value.indexOf(',')
                    val durationText = if (comma >= 0) value.substring(0, comma).trim() else value.trim()
                    duration = durationText.toIntOrNull()?.takeIf { it >= 0 }
                    title = if (comma >= 0) value.substring(comma + 1).trim().take(512) else null
                }
                line.startsWith("#") -> Unit
                else -> {
                    entries.add(M3uEntry(duration, title, line))
                    duration = null
                    title = null
                    if (entries.size >= MAX_ENTRIES) return entries
                }
            }
        }
        return entries
    }

    fun resolve(entries: List<M3uEntry>, library: List<Song>): List<Song> {
        val byUri = library.associateBy { it.uri }
        val byName = library.groupBy { fileName(it.uri) }
        val byTitle = HashMap<String, MutableList<Song>>()
        library.forEach { song ->
            byTitle.getOrPut(normalizeTitle(song.title)) { mutableListOf() }.add(song)
            byTitle.getOrPut(normalizeTitle(song.artist + " - " + song.title)) { mutableListOf() }.add(song)
        }
        val resolved = LinkedHashMap<String, Song>()
        entries.forEach { entry ->
            val direct = byUri[entry.location]
            val filenameMatch = byName[fileName(entry.location)]?.singleOrNull()
            val titleMatch = entry.displayTitle
                ?.let { byTitle[normalizeTitle(it)] }
                ?.distinctBy { it.uri }
                ?.singleOrNull()
            (direct ?: filenameMatch ?: titleMatch)?.let { resolved[it.uri] = it }
        }
        return resolved.values.toList()
    }

    private fun normalizeTitle(value: String): String = value.trim().lowercase()

    private fun fileName(value: String): String {
        val path = value.substringBefore('?').substringBefore('#').substringAfterLast('/')
        // URLDecoder treats '+' as a space; in URI paths plus is a literal plus character.
        return runCatching {
            URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        }.getOrDefault(path)
    }
}
