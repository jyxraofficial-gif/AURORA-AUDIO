package com.aurora.audio.ui.openwalkman

/**
 * UI-only boundary for a future Compose adaptation of OpenWalkman's egui screens.
 *
 * State is immutable/read-only. Implementations must source it from Velora's existing
 * playback/session layer and route commands to existing transport APIs. This file
 * deliberately has no Media3, JNI, Rust, AAudio, or DSP dependencies.
 */
data class OpenWalkmanUiState(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val canSkipPrevious: Boolean = false,
    val canSkipNext: Boolean = false,
    val isFavorite: Boolean = false,
)

interface OpenWalkmanUiActions {
    fun playPause()
    fun seekTo(positionMs: Long)
    fun skipPrevious()
    fun skipNext()
    fun toggleFavorite()
}
