package com.aurora.audio.dsp

import org.junit.Assert.*
import org.junit.Test

class AuroraDspSettingsTest {

    @Test
    fun walkmanSoundAdjustmentsAreDisabledByDefault() {
        val config = AuroraDspSettings().snapshot()
        assertFalse(config.phaseLinearizerEnabled)
        assertFalse(config.vinylCharacterEnabled)
        assertEquals(PhaseLinearizerType.A_STANDARD, config.phaseLinearizerType)
        assertEquals(VinylCharacterMode.STANDARD, config.vinylCharacterMode)
    }

    @Test
    fun defaultSettingsHave31ZeroGainBands() {
        val settings = AuroraDspSettings()
        val config = settings.snapshot()

        assertEquals(31, config.bandGainsDb.size)
        assertTrue(config.bandGainsDb.all { it == 0f })
        assertEquals(0f, config.preampDb, 0f)
    }

    @Test
    fun preampIsClampedToMaximum() {
        val settings = AuroraDspSettings()

        settings.setPreamp(20f)

        assertEquals(12f, settings.snapshot().preampDb, 0f)
    }

    @Test
    fun preampIsClampedToMinimum() {
        val settings = AuroraDspSettings()

        settings.setPreamp(-30f)

        assertEquals(-24f, settings.snapshot().preampDb, 0f)
    }

    @Test
    fun bandGainIsClampedToMaximum() {
        val settings = AuroraDspSettings()

        settings.setBandGain(0, 20f)

        assertEquals(12f, settings.snapshot().bandGainsDb[0], 0f)
    }

    @Test
    fun bandGainIsClampedToMinimum() {
        val settings = AuroraDspSettings()

        settings.setBandGain(0, -20f)

        assertEquals(-12f, settings.snapshot().bandGainsDb[0], 0f)
    }

    @Test
    fun invalidBandIndexesDoNotChangeSettings() {
        val settings = AuroraDspSettings()
        val before = settings.snapshot()

        settings.setBandGain(-1, 5f)
        settings.setBandGain(31, 5f)

        assertEquals(before, settings.snapshot())
    }

    @Test
    fun resetEqualizerRestoresZeroGains() {
        val settings = AuroraDspSettings()

        settings.setPreamp(8f)
        settings.setBandGain(5, 6f)

        settings.resetEqualizer()

        val config = settings.snapshot()

        assertEquals(0f, config.preampDb, 0f)
        assertTrue(config.bandGainsDb.all { it == 0f })
    }

    @Test
    fun resetPreservesOtherDspOptions() {
        val settings = AuroraDspSettings()

        settings.update {
            it.copy(
                enabled = false,
                graphicEqEnabled = true,
                limiterEnabled = false
            )
        }

        settings.setBandGain(2, 5f)
        settings.resetEqualizer()

        val config = settings.snapshot()

        assertFalse(config.enabled)
        assertTrue(config.graphicEqEnabled)
        assertFalse(config.limiterEnabled)
    }

    @Test
    fun nonFinitePreampValuesFallBackToZero() {
        val settings = AuroraDspSettings()
        listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY).forEach {
            settings.setPreamp(it)
            assertEquals(0f, settings.snapshot().preampDb, 0f)
        }
    }

    @Test
    fun nonFiniteBandGainsFallBackToZero() {
        val settings = AuroraDspSettings()
        listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY).forEach {
            settings.setBandGain(0, it)
            assertEquals(0f, settings.snapshot().bandGainsDb[0], 0f)
        }
    }

    @Test
    fun directUpdatesRejectNonFiniteDspValues() {
        val settings = AuroraDspSettings()
        settings.update {
            it.copy(
                preampDb = Float.NaN,
                bandGainsDb = List(31) { Float.POSITIVE_INFINITY }
            )
        }
        val config = settings.snapshot()
        assertEquals(0f, config.preampDb, 0f)
        assertTrue(config.bandGainsDb.all { it == 0f })
    }


    @Test
    fun malformedBandListsAreNormalizedTo31SafeValues() {
        val settings = AuroraDspSettings()
        settings.update {
            it.copy(bandGainsDb = listOf(20f, -20f, Float.NaN))
        }

        val bands = settings.snapshot().bandGainsDb
        assertEquals(31, bands.size)
        assertEquals(12f, bands[0], 0f)
        assertEquals(-12f, bands[1], 0f)
        assertEquals(0f, bands[2], 0f)
        assertTrue(bands.drop(3).all { it == 0f })
    }

    @Test
    fun concurrentUpdatesDoNotLoseAtomicChanges() {
        val settings = AuroraDspSettings()
        val workers = List(4) {
            Thread {
                repeat(1000) {
                    settings.update { current ->
                        current.copy(preampDb = current.preampDb + 0.01f)
                    }
                }
            }
        }

        workers.forEach { it.start() }
        workers.forEach { it.join() }

        assertEquals(12f, settings.snapshot().preampDb, 0.0001f)
    }

    @Test
    fun dspConfigFlagsSurviveBandAndPreampUpdates() {
        val settings = AuroraDspSettings()
        settings.update {
            it.copy(enabled = false, graphicEqEnabled = true, limiterEnabled = false)
        }
        settings.setPreamp(4f)
        settings.setBandGain(12, -5f)

        val config = settings.snapshot()
        assertFalse(config.enabled)
        assertTrue(config.graphicEqEnabled)
        assertFalse(config.limiterEnabled)
        assertEquals(4f, config.preampDb, 0f)
        assertEquals(-5f, config.bandGainsDb[12], 0f)
    }
    @Test
    fun emptyBandUpdatesAreNormalizedWithoutThrowing() {
        val settings = AuroraDspSettings()
        settings.update { it.copy(bandGainsDb = emptyList()) }
        assertEquals(31, settings.snapshot().bandGainsDb.size)
        assertTrue(settings.snapshot().bandGainsDb.all { it == 0f })
    }

    @Test
    fun excessiveBandUpdatesAreTruncatedToThirtyOne() {
        val settings = AuroraDspSettings()
        settings.update { it.copy(bandGainsDb = List(40) { it.toFloat() }) }
        val bands = settings.snapshot().bandGainsDb
        assertEquals(31, bands.size)
        assertEquals(12f, bands[12], 0f)
        assertEquals(12f, bands[13], 0f)
    }

    @Test
    fun concurrentIndependentBandChangesAreRetained() {
        val settings = AuroraDspSettings()
        val workers = (0 until 31).map { index ->
            Thread { settings.setBandGain(index, (index % 12).toFloat()) }
        }
        workers.forEach { it.start() }
        workers.forEach { it.join() }
        val bands = settings.snapshot().bandGainsDb
        assertEquals(31, bands.size)
        workers.indices.forEach { index ->
            assertEquals((index % 12).toFloat(), bands[index], 0f)
        }
    }


    @Test fun shelfGainsAreSanitized() {
        val settings = AuroraDspSettings()
        settings.update { it.copy(lowShelfGainDb = 30f, highShelfGainDb = Float.NaN) }
        assertEquals(12f, settings.snapshot().lowShelfGainDb, 0f)
        assertEquals(0f, settings.snapshot().highShelfGainDb, 0f)
    }


    @Test
    fun parametricBandsAreClampedAndNonFiniteValuesAreNormalized() {
        val settings = AuroraDspSettings()
        settings.update {
            it.copy(parametricEqEnabled = true, parametricEqBands = listOf(
                ParametricEqBand(true, 30_000f, 20f, 10f),
                ParametricEqBand(true, Float.NaN, Float.POSITIVE_INFINITY, Float.NaN)
            ))
        }

        val bands = settings.snapshot().parametricEqBands
        assertEquals(5, bands.size)
        assertEquals(20_000f, bands[0].frequencyHz, 0f)
        assertEquals(12f, bands[0].gainDb, 0f)
        assertEquals(6f, bands[0].q, 0f)
        assertEquals(1_000f, bands[1].frequencyHz, 0f)
        assertEquals(0f, bands[1].gainDb, 0f)
        assertEquals(1f, bands[1].q, 0f)
    }

    @Test
    fun parametricEqEnableFlagSurvivesSubsequentSettingsChanges() {
        val settings = AuroraDspSettings()
        settings.update { it.copy(parametricEqEnabled = true) }
        settings.setPreamp(3f)
        settings.setBandGain(4, -2f)

        val config = settings.snapshot()
        assertTrue(config.parametricEqEnabled)
        assertEquals(3f, config.preampDb, 0f)
        assertEquals(-2f, config.bandGainsDb[4], 0f)
    }

}
