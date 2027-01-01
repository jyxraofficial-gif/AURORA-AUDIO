package com.aurora.audio.dsp

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioDiagnosticsPanelTest {
    @Test fun progressValuesAreFiniteAndClamped() {
        assertEquals(0f, diagnosticProgressLevel(Float.NaN))
        assertEquals(0f, diagnosticProgressLevel(Float.NEGATIVE_INFINITY))
        assertEquals(0f, diagnosticProgressLevel(Float.POSITIVE_INFINITY))
        assertEquals(0f, diagnosticProgressLevel(-0.5f))
        assertEquals(0.5f, diagnosticProgressLevel(0.5f))
        assertEquals(1f, diagnosticProgressLevel(1.5f))
    }
}
