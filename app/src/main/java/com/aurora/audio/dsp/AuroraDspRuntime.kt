package com.aurora.audio.dsp

/**
 * Shared DSP state for the activity and the playback service.
 * The processor itself is attached to the service-owned ExoPlayer.
 */
object AuroraDspRuntime {
    val settings = AuroraDspSettings()
    val processor = AuroraDspProcessor(settings)
}
