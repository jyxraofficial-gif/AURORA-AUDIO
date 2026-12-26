package com.aurora.audio.dsp

import java.util.concurrent.atomic.AtomicReference

data class DspConfig(
    val enabled: Boolean = true,
    val preampDb: Float = 0f,
    val graphicEqEnabled: Boolean = false,
    val bandGainsDb: List<Float> = List(31) { 0f },
    val lowShelfGainDb: Float = 0f,
    val highShelfGainDb: Float = 0f,
    val limiterEnabled: Boolean = true
)

class AuroraDspSettings {

    private val config = AtomicReference(DspConfig())

    fun snapshot(): DspConfig = config.get()

    fun update(transform: (DspConfig) -> DspConfig) {
        config.updateAndGet { current ->
            sanitize(transform(current))
        }
    }

    private fun sanitize(config: DspConfig): DspConfig {
        val preamp = config.preampDb
            .takeIf { it.isFinite() }
            ?.coerceIn(-24f, 12f) ?: 0f

        val bands = List(31) { index ->
            config.bandGainsDb.getOrNull(index)
                ?.takeIf { it.isFinite() }
                ?.coerceIn(-12f, 12f) ?: 0f
        }

        val lowShelf = config.lowShelfGainDb.takeIf { it.isFinite() }?.coerceIn(-12f, 12f) ?: 0f
        val highShelf = config.highShelfGainDb.takeIf { it.isFinite() }?.coerceIn(-12f, 12f) ?: 0f
        return config.copy(preampDb = preamp, bandGainsDb = bands, lowShelfGainDb = lowShelf, highShelfGainDb = highShelf)
    }

    fun setPreamp(value: Float) {
        update { it.copy(preampDb = value) }
    }

    fun setBandGain(index: Int, value: Float) {
        update { current ->
            if (index !in current.bandGainsDb.indices) {
                current
            } else {
                current.copy(
                    bandGainsDb = current.bandGainsDb.toMutableList().also {
                        it[index] = value
                    }
                )
            }
        }
    }

    fun resetEqualizer() {
        update {
            it.copy(
                preampDb = 0f,
                bandGainsDb = List(31) { 0f },
                lowShelfGainDb = 0f,
                highShelfGainDb = 0f
            )
        }
    }
}
