package com.aurora.audio

import org.json.JSONArray
import org.json.JSONObject

internal data class PersistedTrack(
    val mediaId: String,
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    val artworkUri: String?
)

internal data class PlaybackQueueSnapshot(
    val tracks: List<PersistedTrack>,
    val currentIndex: Int,
    val positionMs: Long,
    val shuffleEnabled: Boolean,
    val repeatMode: Int
)

internal object PlaybackQueueSnapshotCodec {
    private const val MAX_TRACKS = 10_000

    fun encode(snapshot: PlaybackQueueSnapshot): String {
        val tracks = JSONArray()
        snapshot.tracks.take(MAX_TRACKS).forEach { track ->
            tracks.put(
                JSONObject()
                    .put("mediaId", track.mediaId)
                    .put("uri", track.uri)
                    .put("title", track.title)
                    .put("artist", track.artist)
                    .put("album", track.album)
                    .put("artworkUri", track.artworkUri)
            )
        }
        return JSONObject()
            .put("version", 1)
            .put("tracks", tracks)
            .put("currentIndex", snapshot.currentIndex.coerceIn(-1, (tracks.length() - 1).coerceAtLeast(-1)))
            .put("positionMs", snapshot.positionMs.coerceAtLeast(0L))
            .put("shuffleEnabled", snapshot.shuffleEnabled)
            .put("repeatMode", snapshot.repeatMode)
            .toString()
    }

    fun decode(json: String?): PlaybackQueueSnapshot? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val root = JSONObject(json)
            if (root.optInt("version", -1) != 1) return null
            val array = root.getJSONArray("tracks")
            if (array.length() > MAX_TRACKS) return null
            val tracks = (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                val uri = item.optString("uri").takeIf { it.isNotBlank() }
                    ?: return null
                PersistedTrack(
                    mediaId = item.optString("mediaId", uri).ifBlank { uri },
                    uri = uri,
                    title = item.optString("title", "Unknown title"),
                    artist = item.optString("artist", "Unknown artist"),
                    album = item.optString("album", "Unknown album"),
                    artworkUri = item.optString("artworkUri").takeIf { it.isNotBlank() && it != "null" }
                )
            }
            val rawIndex = root.optInt("currentIndex", -1)
            PlaybackQueueSnapshot(
                tracks = tracks,
                currentIndex = if (tracks.isEmpty()) -1 else rawIndex.coerceIn(0, tracks.lastIndex),
                positionMs = root.optLong("positionMs", 0L).coerceAtLeast(0L),
                shuffleEnabled = root.optBoolean("shuffleEnabled", false),
                repeatMode = root.optInt("repeatMode", 0)
            )
        }.getOrNull()
    }
}
