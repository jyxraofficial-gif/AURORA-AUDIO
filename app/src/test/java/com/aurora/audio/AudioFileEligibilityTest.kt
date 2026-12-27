package com.aurora.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFileEligibilityTest {
    @Test
    fun acceptsAudioMimeAndRejectsVideoExtensions() {
        assertTrue(AudioFileEligibility.isPlayableAudio("audio/mpeg", "track.mp3"))
        assertFalse(AudioFileEligibility.isPlayableAudio("audio/mp4", "movie.mp4"))
        assertFalse(AudioFileEligibility.isPlayableAudio("video/mp4", "track.mp3"))
    }

    @Test
    fun acceptsKnownAudioExtensionsWhenSafProviderOmitsMimeType() {
        listOf("FLAC", "WAV", "AIFF", "ALAC", "DSF", "DFF", "MP3", "M4A", "OGG")
            .forEach { extension ->
                assertTrue(extension, AudioFileEligibility.isPlayableAudio(null, "track.$extension"))
            }
    }

    @Test
    fun rejectsUnknownNonAudioDocuments() {
        assertFalse(AudioFileEligibility.isPlayableAudio("application/pdf", "manual.pdf"))
        assertFalse(AudioFileEligibility.isPlayableAudio(null, "README"))
    }
}
