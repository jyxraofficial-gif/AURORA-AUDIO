package com.aurora.audio.ui

import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player

/** Immutable, read-only projection of Media3 state for the Foldman deck. */
data class FoldmanDeckState(
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val positionMs: Long,
    val isPlaying: Boolean,
    val isReady: Boolean,
    val isEnded: Boolean,
    val hasPrevious: Boolean,
    val hasNext: Boolean,
    val artworkUri: String?,
) {
    val progress: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    val counter: String
        get() = "%02d:%02d".format(positionMs / 60_000L, (positionMs / 1_000L) % 60L)

    companion object {
        fun from(player: Player): FoldmanDeckState {
            val metadata: MediaMetadata = player.mediaMetadata
            return FoldmanDeckState(
                title = metadata.title?.toString()?.ifBlank { null } ?: "No tape loaded",
                artist = metadata.artist?.toString()?.ifBlank { null } ?: "Velora",
                album = metadata.albumTitle?.toString()?.ifBlank { null } ?: "LOCAL COLLECTION",
                durationMs = player.duration.takeIf { it > 0L } ?: 0L,
                positionMs = player.currentPosition.coerceAtLeast(0L),
                isPlaying = player.isPlaying,
                isReady = player.playbackState == Player.STATE_READY,
                isEnded = player.playbackState == Player.STATE_ENDED,
                hasPrevious = player.hasPreviousMediaItem(),
                hasNext = player.hasNextMediaItem(),
                artworkUri = metadata.artworkUri?.toString(),
            )
        }
    }
}

/** Optional stereo PCM level source. A missing source is deliberately silent, never fatal. */
fun interface FoldmanAudioLevelSource {
    fun levels(): Pair<Float, Float>

    data object Silent : FoldmanAudioLevelSource {
        override fun levels(): Pair<Float, Float> = 0f to 0f
    }
}
