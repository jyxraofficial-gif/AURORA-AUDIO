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
    val repeatMode: Int,
    val wasPlaying: Boolean = false
)

internal object PlaybackQueueSnapshotCodec {
    private const val MAX_TRACKS = 10_000
    private const val MAX_TEXT = 2_048
    private const val MAX_ENCODED_CHARS = 8_000_000
    private const val JSON_OVERHEAD_RESERVE = 512

    fun encode(snapshot: PlaybackQueueSnapshot): String {
        val tracks = JSONArray()
        var encodedTrackChars = 2 // JSON array brackets
        snapshot.tracks.take(MAX_TRACKS).forEach { track ->
            val encoded = JSONObject()
                .put("mediaId", track.mediaId.take(MAX_TEXT))
                .put("uri", track.uri.take(MAX_TEXT))
                .put("title", track.title.take(512))
                .put("artist", track.artist.take(512))
                .put("album", track.album.take(512))
                .put("artworkUri", track.artworkUri?.take(MAX_TEXT))
            val trackChars = encoded.toString().length
            val commaChars = if (tracks.length() == 0) 0 else 1
            if (encodedTrackChars + commaChars + trackChars >
                MAX_ENCODED_CHARS - JSON_OVERHEAD_RESERVE
            ) return@forEach
            tracks.put(encoded)
            encodedTrackChars += commaChars + trackChars
        }
        return JSONObject()
            .put("version", 2)
            .put("tracks", tracks)
            .put("currentIndex", snapshot.currentIndex.coerceIn(-1, (tracks.length() - 1).coerceAtLeast(-1)))
            .put("positionMs", snapshot.positionMs.coerceAtLeast(0L))
            .put("shuffleEnabled", snapshot.shuffleEnabled)
            .put("repeatMode", snapshot.repeatMode.coerceIn(0, 2))
            .put("wasPlaying", snapshot.wasPlaying)
            .toString()
    }

    fun decode(json: String?): PlaybackQueueSnapshot? {
        if (json.isNullOrBlank() || json.length > MAX_ENCODED_CHARS) return null
        return runCatching {
            val root = JSONObject(json)
            val version = root.optInt("version", -1)
            if (version !in 1..2) return null
            if (!root.has("currentIndex") || !root.has("positionMs")) return null
            val array = root.getJSONArray("tracks")
            if (array.length() > MAX_TRACKS) return null
            val tracks = (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                val uri = item.optString("uri").take(MAX_TEXT).takeIf { it.isNotBlank() }
                    ?: return null
                PersistedTrack(
                    mediaId = item.optString("mediaId", uri).take(MAX_TEXT).ifBlank { uri },
                    uri = uri,
                    title = item.optString("title", "Unknown title").take(512),
                    artist = item.optString("artist", "Unknown artist").take(512),
                    album = item.optString("album", "Unknown album").take(512),
                    artworkUri = item.optString("artworkUri").takeIf { it.isNotBlank() && it != "null" }?.take(MAX_TEXT)
                )
            }
            val rawIndex = root.optInt("currentIndex", -1)
            PlaybackQueueSnapshot(
                tracks = tracks,
                currentIndex = if (tracks.isEmpty()) -1 else rawIndex.coerceIn(0, tracks.lastIndex),
                positionMs = root.optLong("positionMs", 0L).coerceAtLeast(0L),
                shuffleEnabled = root.optBoolean("shuffleEnabled", false),
                repeatMode = root.optInt("repeatMode", 0).coerceIn(0, 2),
                wasPlaying = version >= 2 && root.optBoolean("wasPlaying", false)
            )
        }.getOrNull()
    }
}
