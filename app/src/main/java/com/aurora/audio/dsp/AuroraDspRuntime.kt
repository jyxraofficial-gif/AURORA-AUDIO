package com.aurora.audio.dsp

/**
 * Shared DSP state for the activity and the playback service.
 * The processor and Android audio session belong to the service-owned player.
 */
object AuroraDspRuntime {
    val settings = AuroraDspSettings()
    val processor = AuroraDspProcessor(settings)

    @Volatile
    var audioSessionId: Int = 0
}
