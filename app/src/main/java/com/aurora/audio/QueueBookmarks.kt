package com.aurora.audio

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal data class QueueBookmark(
    val id: String,
    val name: String,
    val tracks: List<PersistedTrack>,
    val currentIndex: Int,
    val positionMs: Long,
    val shuffleEnabled: Boolean,
    val repeatMode: Int,
    val savedAtEpochMs: Long
)

internal object QueueBookmarkCodec {
    private const val VERSION = 1
    private const val MAX_BOOKMARKS = 100
    private const val MAX_TRACKS = 10_000
    private const val MAX_TEXT = 2_048
    private const val MAX_ENCODED_CHARS = 8_000_000
    private const val JSON_OVERHEAD_RESERVE = 512

    fun encode(items: List<QueueBookmark>): String {
        val array = JSONArray()
        var encodedItemChars = 2
        for (bookmark in items.take(MAX_BOOKMARKS)) {
            val tracks = JSONArray()
            var encodedTrackChars = 2
            for (track in bookmark.tracks.take(MAX_TRACKS)) {
                val encoded = JSONObject()
                    .put("mediaId", track.mediaId.take(MAX_TEXT))
                    .put("uri", track.uri.take(MAX_TEXT))
                    .put("title", track.title.take(512))
                    .put("artist", track.artist.take(512))
                    .put("album", track.album.take(512))
                    .put("artworkUri", track.artworkUri?.take(MAX_TEXT))
                val trackChars = encoded.toString().length
                val commaChars = if (tracks.length() == 0) 0 else 1
                if (encodedItemChars + encodedTrackChars + commaChars + trackChars >
                    MAX_ENCODED_CHARS - JSON_OVERHEAD_RESERVE
                ) break
                tracks.put(encoded)
                encodedTrackChars += commaChars + trackChars
            }
            if (tracks.length() == 0) break
            val encodedBookmark = JSONObject()
                .put("id", bookmark.id.take(128))
                .put("name", bookmark.name.take(128))
                .put("tracks", tracks)
                .put("currentIndex", bookmark.currentIndex.coerceIn(0, tracks.length() - 1))
                .put("positionMs", bookmark.positionMs.coerceAtLeast(0))
                .put("shuffle", bookmark.shuffleEnabled)
                .put("repeat", bookmark.repeatMode.coerceIn(0, 2))
                .put("savedAt", bookmark.savedAtEpochMs.coerceAtLeast(0))
            val bookmarkChars = encodedBookmark.toString().length
            val commaChars = if (array.length() == 0) 0 else 1
            if (encodedItemChars + commaChars + bookmarkChars >
                MAX_ENCODED_CHARS - JSON_OVERHEAD_RESERVE
            ) break
            array.put(encodedBookmark)
            encodedItemChars += commaChars + bookmarkChars
        }
        return JSONObject().put("version", VERSION).put("items", array).toString()
    }

    fun decode(raw: String?): List<QueueBookmark> {
        if (raw.isNullOrBlank() || raw.length > MAX_ENCODED_CHARS) return emptyList()
        return runCatching {
            val root = JSONObject(raw)
            if (root.optInt("version", -1) != VERSION) return emptyList()
            val array = root.optJSONArray("items") ?: return emptyList()
            if (array.length() > MAX_BOOKMARKS) return emptyList()
            val seen = mutableSetOf<String>()
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = item.optString("id").take(128)
                    val name = item.optString("name").take(128).trim()
                    if (id.isBlank() || name.isBlank() || !seen.add(id)) continue
                    val source = item.optJSONArray("tracks") ?: continue
                    if (source.length() !in 1..MAX_TRACKS) continue
                    val tracks = buildList {
                        for (j in 0 until source.length()) {
                            val t = source.optJSONObject(j) ?: continue
                            val uri = t.optString("uri").take(MAX_TEXT)
                            if (uri.isBlank()) continue
                            add(PersistedTrack(
                                mediaId = t.optString("mediaId", uri).take(MAX_TEXT),
                                uri = uri,
                                title = t.optString("title", "Unknown title").take(512),
                                artist = t.optString("artist", "Unknown artist").take(512),
                                album = t.optString("album", "Unknown album").take(512),
                                artworkUri = t.optString("artworkUri").takeIf { it.isNotBlank() && it != "null" }?.take(MAX_TEXT)
                            ))
                        }
                    }
                    if (tracks.isEmpty()) continue
                    add(QueueBookmark(
                        id, name, tracks,
                        item.optInt("currentIndex", 0).coerceIn(0, tracks.lastIndex),
                        item.optLong("positionMs", 0).coerceAtLeast(0),
                        item.optBoolean("shuffle", false),
                        item.optInt("repeat", 0).coerceIn(0, 2),
                        item.optLong("savedAt", 0).coerceAtLeast(0)
                    ))
                }
            }
        }.getOrDefault(emptyList())
    }
}

internal class QueueBookmarkStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("velora_queue_bookmarks", Context.MODE_PRIVATE)
    private val lock = Any()

    fun all(): List<QueueBookmark> = synchronized(lock) {
        QueueBookmarkCodec.decode(prefs.getString(KEY, null))
    }

    fun save(bookmark: QueueBookmark): Boolean = synchronized(lock) {
        val updated = all().filterNot { it.id == bookmark.id }.toMutableList()
        if (updated.size >= 100) return false
        updated.add(0, bookmark)
        prefs.edit().putString(KEY, QueueBookmarkCodec.encode(updated)).commit()
    }

    fun delete(id: String): Boolean = synchronized(lock) {
        prefs.edit().putString(KEY, QueueBookmarkCodec.encode(all().filterNot { it.id == id })).commit()
    }

    private companion object { const val KEY = "bookmarks_v1" }
}
