package com.aurora.audio.metadata

import org.junit.Assert.*
import org.junit.Test

class ReplayGainMetadataTest {
    @Test fun parsesCaseInsensitiveTrackAndAlbumTags() {
        val value = ReplayGainMetadata.parse(mapOf(
            "replaygain_track_gain" to "-7.25 dB",
            "REPLAYGAIN_TRACK_PEAK" to "0.891250",
            "ReplayGain_Album_Gain" to "-8.00 dB",
            "ReplayGain_Album_Peak" to "0.95"
        ))
        assertEquals(-7.25f, value.trackGainDb!!, 0.0001f)
        assertEquals(0.89125f, value.trackPeak!!, 0.0001f)
        assertEquals(-8f, value.albumGainDb!!, 0.0001f)
        assertEquals(0.95f, value.albumPeak!!, 0.0001f)
    }

    @Test fun albumModeFallsBackToTrackAndPeakProtectsPositiveGain() {
        val metadata = ReplayGainMetadata(trackGainDb = 12f, trackPeak = 0.5f)
        val gain = metadata.linearGain(ReplayGainMode.ALBUM)
        assertEquals(2f, gain, 0.0001f)
    }

    @Test fun offModeIsBitTransparentAndMalformedTagsAreIgnored() {
        val metadata = ReplayGainMetadata.parse(mapOf(
            "REPLAYGAIN_TRACK_GAIN" to "not a number",
            "REPLAYGAIN_TRACK_PEAK" to "NaN"
        ))
        assertNull(metadata.trackGainDb)
        assertNull(metadata.trackPeak)
        assertEquals(1f, metadata.linearGain(ReplayGainMode.OFF), 0f)
    }

    @Test fun peakProtectionCapsGainAtMeasuredPeakCeiling() {
        val metadata = ReplayGainMetadata(trackGainDb = 18f, trackPeak = 0.25f)
        assertEquals(4f, metadata.linearGain(ReplayGainMode.TRACK), 0.0001f)
    }
}
