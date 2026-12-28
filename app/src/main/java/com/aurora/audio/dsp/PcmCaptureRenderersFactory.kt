package com.aurora.audio.dsp

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink

/**
 * Renderer factory for the muted incoming crossfade decoder.
 *
 * Its only audio processor captures decoded PCM and replaces the output with
 * silence. The primary player remains responsible for audible output.
 */
@OptIn(markerClass = [UnstableApi::class])
class PcmCaptureRenderersFactory(
    context: Context,
    private val captureProcessor: PcmCaptureAudioProcessor
) : DefaultRenderersFactory(context) {

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean
    ): AudioSink {
        return DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .setAudioProcessors(arrayOf(captureProcessor))
            .build()
    }
}
