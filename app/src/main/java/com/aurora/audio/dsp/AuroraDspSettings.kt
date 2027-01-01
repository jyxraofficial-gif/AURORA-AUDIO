package com.aurora.audio.dsp

import java.util.concurrent.atomic.AtomicReference

data class ParametricEqBand(val enabled: Boolean, val frequencyHz: Float, val gainDb: Float, val q: Float)

data class DspConfig(
    val enabled: Boolean = true,
    val preampDb: Float = 0f,
    val graphicEqEnabled: Boolean = false,
    val bandGainsDb: List<Float> = List(31) { 0f },
    val lowShelfGainDb: Float = 0f,
    val highShelfGainDb: Float = 0f,
    val limiterEnabled: Boolean = true,
    val outputGainDb: Float = 0f,
    val parametricEqEnabled: Boolean = false,
    val phaseLinearizerEnabled: Boolean = false,
    val phaseLinearizerType: PhaseLinearizerType = PhaseLinearizerType.A_STANDARD,
    val vinylCharacterEnabled: Boolean = false,
    val vinylCharacterMode: VinylCharacterMode = VinylCharacterMode.STANDARD,
    val parametricEqBands: List<ParametricEqBand> = listOf(80f, 250f, 1000f, 4000f, 10000f).mapIndexed { i, hz -> ParametricEqBand(i == 0, hz, 0f, 1f) }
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
        val outputGain = config.outputGainDb.takeIf { it.isFinite() }?.coerceIn(0f, 6f) ?: 0f
        val peqBands = List(5) { index ->
            val band = config.parametricEqBands.getOrNull(index) ?: ParametricEqBand(false, 1000f, 0f, 1f)
            band.copy(
                frequencyHz = band.frequencyHz.takeIf { it.isFinite() }?.coerceIn(20f, 20000f) ?: 1000f,
                gainDb = band.gainDb.takeIf { it.isFinite() }?.coerceIn(-12f, 12f) ?: 0f,
                q = band.q.takeIf { it.isFinite() }?.coerceIn(0.3f, 6f) ?: 1f
            )
        }
        return config.copy(preampDb = preamp, bandGainsDb = bands, lowShelfGainDb = lowShelf, highShelfGainDb = highShelf, outputGainDb = outputGain, parametricEqBands = peqBands)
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
