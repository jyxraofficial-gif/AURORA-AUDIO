package com.aurora.audio.dsp

import org.junit.Assert.*
import org.junit.Test

class BiquadFilterTest {

    @Test
    fun zeroGainPeakingFilterPreservesSignal() {
        val filter = BiquadFilter()
        filter.configure(44100, 1000f, 0f, 1f, BiquadType.PEAKING)

        val samples = listOf(0.1f, 0.5f, -0.3f, 0.8f, -0.6f)

        samples.forEach { input ->
            assertEquals(input, filter.process(input), 0.00001f)
        }
    }

    @Test
    fun zeroGainLowShelfPreservesSignal() {
        val filter = BiquadFilter()
        filter.configure(44100, 200f, 0f, 1f, BiquadType.LOW_SHELF)

        val samples = listOf(0.1f, 0.5f, -0.3f, 0.8f)

        samples.forEach { input ->
            assertEquals(input, filter.process(input), 0.00001f)
        }
    }

    @Test
    fun zeroGainHighShelfPreservesSignal() {
        val filter = BiquadFilter()
        filter.configure(44100, 8000f, 0f, 1f, BiquadType.HIGH_SHELF)

        val samples = listOf(0.1f, 0.5f, -0.3f, 0.8f)

        samples.forEach { input ->
            assertEquals(input, filter.process(input), 0.00001f)
        }
    }

    @Test
    fun filterProducesFiniteOutput() {
        val filter = BiquadFilter()
        filter.configure(44100, 1000f, 12f, 1f, BiquadType.PEAKING)

        repeat(4096) {
            val output = filter.process(if (it == 0) 1f else 0f)
            assertTrue("Non-finite output at sample $it", output.isFinite())
        }
    }

    @Test
    fun negativeGainProducesFiniteOutput() {
        val filter = BiquadFilter()
        filter.configure(48000, 500f, -24f, 1f, BiquadType.PEAKING)

        repeat(4096) {
            val output = filter.process(if (it == 0) 1f else 0f)
            assertTrue(output.isFinite())
        }
    }

    @Test
    fun resetRestoresInitialFilterState() {
        val filter = BiquadFilter()
        filter.configure(44100, 1000f, 8f, 1f, BiquadType.PEAKING)

        repeat(100) {
            filter.process(0.5f)
        }

        filter.reset()

        val afterReset = filter.process(1f)

        val freshFilter = BiquadFilter()
        freshFilter.configure(44100, 1000f, 8f, 1f, BiquadType.PEAKING)

        val freshOutput = freshFilter.process(1f)

        assertEquals(freshOutput, afterReset, 0.000001f)
    }

    @Test
    fun extremeGainProducesFiniteOutput() {
        val filter = BiquadFilter()
        filter.configure(44100, 1000f, 24f, 0.1f, BiquadType.PEAKING)

        repeat(4096) {
            val output = filter.process(if (it == 0) 1f else 0f)
            assertTrue(output.isFinite())
        }
    }

    @Test
    fun allFilterTypesHandleImpulseInput() {
        BiquadType.values().forEach { type ->
            val filter = BiquadFilter()
            filter.configure(44100, 1000f, 6f, 1f, type)

            repeat(2048) {
                val output = filter.process(if (it == 0) 1f else 0f)
                assertTrue("$type produced invalid output", output.isFinite())
            }
        }
    }


    private fun measureSineRms(filter: BiquadFilter): Double {
        val sampleRate = 48000
        val frequency = 1000.0
        val totalSamples = sampleRate * 2
        var sumSquares = 0.0
        var measuredSamples = 0

        repeat(totalSamples) { index ->
            val input = kotlin.math.sin(
                2.0 * Math.PI * frequency * index / sampleRate
            ).toFloat()

            val output = filter.process(input)

            assertTrue("Non-finite output at sample $index", output.isFinite())

            if (index >= sampleRate) {
                sumSquares += output.toDouble() * output
                measuredSamples++
            }
        }

        return kotlin.math.sqrt(sumSquares / measuredSamples)
    }

    @Test
    fun positiveGainBoostsTargetFrequency() {
        val filter = BiquadFilter()
        filter.configure(48000, 1000f, 6f, 1f, BiquadType.PEAKING)

        val outputRms = measureSineRms(filter)
        val inputRms = 1.0 / kotlin.math.sqrt(2.0)

        assertTrue(
            "A +6 dB peaking filter should boost its target frequency",
            outputRms / inputRms > 1.8
        )
    }

    @Test
    fun negativeGainReducesTargetFrequency() {
        val filter = BiquadFilter()
        filter.configure(48000, 1000f, -6f, 1f, BiquadType.PEAKING)

        val outputRms = measureSineRms(filter)
        val inputRms = 1.0 / kotlin.math.sqrt(2.0)

        assertTrue(
            "A -6 dB peaking filter should reduce its target frequency",
            outputRms / inputRms < 0.6
        )
    }

    @Test
    fun zeroGainPeakingFilterPreservesLongSineWave() {
        val filter = BiquadFilter()
        filter.configure(48000, 1000f, 0f, 1f, BiquadType.PEAKING)

        val outputRms = measureSineRms(filter)
        val inputRms = 1.0 / kotlin.math.sqrt(2.0)

        assertEquals(inputRms, outputRms, 0.0001)
    }


    @Test
    fun liveCoefficientChangeMeasuresTransient() {
        val sampleRate = 48000
        val frequency = 1000.0
        val filter = BiquadFilter()

        filter.configure(
            sampleRate, 1000f, 0f, 1f, BiquadType.PEAKING
        )

        // Establish a steady signal before changing the EQ.
        repeat(sampleRate) { index ->
            val input = kotlin.math.sin(
                2.0 * Math.PI * frequency * index / sampleRate
            ).toFloat()
            filter.process(input)
        }

        // Change EQ while preserving the filter's existing history.
        filter.configure(
            sampleRate, 1000f, 12f, 1f, BiquadType.PEAKING
        )

        var transientPeak = 0.0
        var steadyPeak = 0.0
        var steadySquares = 0.0
        var steadyCount = 0

        repeat(sampleRate) { index ->
            val input = kotlin.math.sin(
                2.0 * Math.PI * frequency * (sampleRate + index) / sampleRate
            ).toFloat()

            val output = filter.process(input)
            assertTrue("Non-finite output at sample $index", output.isFinite())

            val magnitude = kotlin.math.abs(output.toDouble())

            if (index < 256) {
                transientPeak = maxOf(transientPeak, magnitude)
            }

            if (index >= sampleRate - 256) {
                steadyPeak = maxOf(steadyPeak, magnitude)
                steadySquares += output.toDouble() * output
                steadyCount++
            }
        }

        val steadyRms = kotlin.math.sqrt(steadySquares / steadyCount)

        println("LIVE EQ CHANGE transient peak: $transientPeak")
        println("LIVE EQ CHANGE steady peak: $steadyPeak")
        println("LIVE EQ CHANGE steady RMS: $steadyRms")

        assertTrue("Transient peak must be finite", transientPeak.isFinite())
        assertTrue("Steady RMS must be finite", steadyRms.isFinite())
        assertTrue("Steady RMS must be positive", steadyRms > 0.0)
    }


    @Test
    fun frequenciesAboveUsableNyquistAreBypassed() {
        val sampleRate = 16000
        val frequency = 7600.0
        val filter = BiquadFilter()

        // 16 kHz is not reproducible in a 16 kHz stream. It must not be
        // clamped to 7.6 kHz and boost a different, audible frequency.
        filter.configure(
            sampleRate = sampleRate,
            frequency = 16000f,
            gainDb = 12f,
            q = 4.318f,
            type = BiquadType.PEAKING
        )

        var sumSquares = 0.0
        var count = 0
        repeat(sampleRate * 2) { index ->
            val input = kotlin.math.sin(
                2.0 * Math.PI * frequency * index / sampleRate
            ).toFloat()
            val output = filter.process(input)
            assertTrue(output.isFinite())
            if (index >= sampleRate) {
                sumSquares += output.toDouble() * output
                count++
            }
        }

        val outputRms = kotlin.math.sqrt(sumSquares / count)
        val inputRms = 1.0 / kotlin.math.sqrt(2.0)
        assertEquals("Out-of-range EQ bands must be bypassed", inputRms, outputRms, 0.001)
    }

    @Test
    fun extremeConfigurationsRemainStableOverLongSignal() {
        val sampleRate = 48000
        val types = BiquadType.values()
        val gains = listOf(-24f, 24f)
        val qs = listOf(0.1f, 10f)
        val frequencies = listOf(1f, 1000f, 30000f)

        for (type in types) {
            for (gain in gains) {
                for (q in qs) {
                    for (frequency in frequencies) {
                        val filter = BiquadFilter()
                        filter.configure(
                            sampleRate,
                            frequency,
                            gain,
                            q,
                            type
                        )

                        repeat(sampleRate * 5) { index ->
                            val input = kotlin.math.sin(
                                2.0 * Math.PI * 1000.0 *
                                    index / sampleRate
                            ).toFloat()

                            val output = filter.process(input)

                            assertTrue(
                                "Non-finite output: type=$type gain=$gain q=$q frequency=$frequency sample=$index",
                                output.isFinite()
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun invalidSampleRateDoesNotCorruptExistingFilter() {
        val filter = BiquadFilter()
        val reference = BiquadFilter()

        filter.configure(48000, 1000f, 12f, 1f, BiquadType.PEAKING)
        reference.configure(48000, 1000f, 12f, 1f, BiquadType.PEAKING)

        repeat(100) { index ->
            val input = (index % 10) / 10f
            assertEquals(reference.process(input), filter.process(input), 0.000001f)
        }

        filter.configure(0, 2000f, -12f, 2f, BiquadType.PEAKING)
        filter.configure(-1, 2000f, -12f, 2f, BiquadType.PEAKING)

        repeat(100) { index ->
            val input = (index % 10) / 10f
            assertEquals(reference.process(input), filter.process(input), 0.000001f)
        }
    }

    @Test
    fun nonFiniteConfigurationDoesNotCorruptExistingFilter() {
        val invalid = listOf(
            Float.NaN,
            Float.POSITIVE_INFINITY,
            Float.NEGATIVE_INFINITY
        )

        for (value in invalid) {
            for (parameter in 0..2) {
                val filter = BiquadFilter()
                val reference = BiquadFilter()

                filter.configure(48000, 1000f, 12f, 1f, BiquadType.PEAKING)
                reference.configure(48000, 1000f, 12f, 1f, BiquadType.PEAKING)

                repeat(100) { filter.process(0.25f).also { reference.process(0.25f) } }

                when (parameter) {
                    0 -> filter.configure(48000, value, 12f, 1f, BiquadType.PEAKING)
                    1 -> filter.configure(48000, 1000f, value, 1f, BiquadType.PEAKING)
                    2 -> filter.configure(48000, 1000f, 12f, value, BiquadType.PEAKING)
                }

                repeat(100) {
                    assertEquals(reference.process(0.25f), filter.process(0.25f), 0.000001f)
                }
            }
        }
    }

    @Test
    fun nonFiniteInputReturnsSilenceAndResetsFilterHistory() {
        val invalid = listOf(
            Float.NaN,
            Float.POSITIVE_INFINITY,
            Float.NEGATIVE_INFINITY
        )

        for (value in invalid) {
            val filter = BiquadFilter()
            val fresh = BiquadFilter()

            filter.configure(48000, 1000f, 12f, 1f, BiquadType.PEAKING)
            fresh.configure(48000, 1000f, 12f, 1f, BiquadType.PEAKING)

            repeat(20) { filter.process(0.5f) }

            assertEquals(0f, filter.process(value), 0f)
            assertEquals(fresh.process(0.5f), filter.process(0.5f), 0.000001f)
        }
    }

    @Test
    fun invalidConfigurationDoesNotProduceNonFiniteOutput() {
        val filter = BiquadFilter()
        filter.configure(48000, 1000f, 6f, 1f, BiquadType.PEAKING)

        filter.configure(48000, Float.NaN, Float.NaN, Float.NaN, BiquadType.PEAKING)
        repeat(4096) {
            assertTrue(filter.process(0.25f).isFinite())
        }
    }

}
