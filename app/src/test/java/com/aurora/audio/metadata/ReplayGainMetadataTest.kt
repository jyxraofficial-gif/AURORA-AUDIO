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


    @Test fun albumModeUsesAlbumGainAndAlbumPeakWhenBothExist() {
        val metadata = ReplayGainMetadata(
            trackGainDb = -4f,
            trackPeak = 0.8f,
            albumGainDb = 6f,
            albumPeak = 0.5f
        )
        // +6 dB requests about 1.995x, but the album peak ceiling is 2x.
        assertEquals(Math.pow(10.0, 6.0 / 20.0).toFloat(),
            metadata.linearGain(ReplayGainMode.ALBUM), 0.0001f)
    }

    @Test fun albumModeFallsBackToTrackPeakWhenAlbumPeakIsMissing() {
        val metadata = ReplayGainMetadata(trackGainDb = 12f, trackPeak = 0.4f)
        assertEquals(2.5f, metadata.linearGain(ReplayGainMode.ALBUM), 0.0001f)
    }

    @Test fun peakProtectionCanBeDisabledAndNegativeGainIsPreserved() {
        val metadata = ReplayGainMetadata(trackGainDb = 12f, trackPeak = 0.25f)
        assertEquals(Math.pow(10.0, 12.0 / 20.0).toFloat(),
            metadata.linearGain(ReplayGainMode.TRACK, peakProtection = false), 0.0001f)

        val attenuated = ReplayGainMetadata(trackGainDb = -12f)
        assertEquals(Math.pow(10.0, -12.0 / 20.0).toFloat(),
            attenuated.linearGain(ReplayGainMode.TRACK), 0.0001f)
    }

    @Test fun invalidPeakValuesAreIgnoredAndGainRemainsFinite() {
        val metadata = ReplayGainMetadata(
            trackGainDb = Float.POSITIVE_INFINITY,
            trackPeak = Float.NaN
        )
        assertEquals(1f, metadata.linearGain(ReplayGainMode.TRACK), 0f)
        val parsed = ReplayGainMetadata.parse(mapOf(
            "REPLAYGAIN_TRACK_PEAK" to "-0.2",
            "REPLAYGAIN_ALBUM_PEAK" to "Infinity"
        ))
        assertNull(parsed.trackPeak)
        assertNull(parsed.albumPeak)
    }

}
