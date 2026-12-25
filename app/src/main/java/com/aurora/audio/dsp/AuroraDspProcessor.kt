package com.aurora.audio.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AuroraDspProcessor : BaseAudioProcessor() {

    @Volatile
    var preampDb: Float = 0f

    @Volatile
    var limiterEnabled: Boolean = true

    private var gain = 1f

    override fun onConfigure(
        inputAudioFormat: AudioProcessor.AudioFormat
    ): AudioProcessor.AudioFormat {
        return when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT,
            C.ENCODING_PCM_FLOAT -> inputAudioFormat
            else -> AudioProcessor.AudioFormat.NOT_SET
        }
    }

    override fun onFlush() {
        gain = Math.pow(10.0, preampDb.coerceIn(-24f, 12f) / 20.0).toFloat()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val encoding = inputAudioFormat.encoding
        val bytes = inputBuffer.remaining()
        val outputBuffer = replaceOutputBuffer(bytes)
            .order(ByteOrder.nativeOrder())

        when (encoding) {
            C.ENCODING_PCM_16BIT -> {
                while (inputBuffer.remaining() >= 2) {
                    val sample = inputBuffer.short / 32768f
                    var processed = sample * gain

                    if (limiterEnabled) {
                        processed = processed.coerceIn(-1f, 1f)
                    }

                    val result = (processed * 32767f)
                        .toInt()
                        .coerceIn(-32768, 32767)

                    outputBuffer.putShort(result.toShort())
                }
            }

            C.ENCODING_PCM_FLOAT -> {
                while (inputBuffer.remaining() >= 4) {
                    val sample = inputBuffer.float
                    var processed = sample * gain

                    if (limiterEnabled) {
                        processed = processed.coerceIn(-1f, 1f)
                    }

                    outputBuffer.putFloat(processed)
                }
            }
        }

        inputBuffer.position(inputBuffer.limit())
        outputBuffer.flip()
    }

    fun updatePreamp(valueDb: Float) {
        preampDb = valueDb.coerceIn(-24f, 12f)
        gain = Math.pow(10.0, preampDb / 20.0).toFloat()
    }
}
