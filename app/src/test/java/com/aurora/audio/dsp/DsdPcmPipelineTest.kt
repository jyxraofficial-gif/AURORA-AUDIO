package com.aurora.audio.dsp

import org.junit.Assert.*
import org.junit.Test
import java.io.RandomAccessFile
import java.nio.file.Files

class DsdPcmPipelineTest {
    @Test
    fun decimatorConvertsConstantDsdDensityToPositivePcm() {
        val decimator = DsdPcmDecimator(
            dsdRate = 2_822_400,
            channels = 1,
            targetRate = 352_800
        )
        var latest: FloatArray? = null
        repeat(8 * 400) {
            latest = decimator.processFrame(floatArrayOf(1f)) ?: latest
        }
        assertNotNull(latest)
        assertTrue("All-one DSD stream should approach positive full scale", latest!![0] > 0.9f)
        assertEquals(400L, decimator.outputFrames())
    }

    @Test
    fun decimatorPreservesStereoChannelSeparation() {
        val decimator = DsdPcmDecimator(
            dsdRate = 2_822_400,
            channels = 2,
            targetRate = 352_800
        )
        var latest: FloatArray? = null
        repeat(8 * 400) {
            latest = decimator.processFrame(floatArrayOf(1f, -1f)) ?: latest
        }
        assertNotNull(latest)
        assertTrue(latest!![0] > 0.9f)
        assertTrue(latest!![1] < -0.9f)
    }

    @Test
    fun dopMarkerAlternatesAndPayloadIsPackedInHighBytes() {
        val first = DopV11.pack(0x1234, 0xABCD, DopV11.MARKER_A)
        assertEquals(0x123405, first.left)
        assertEquals(0xABCD05, first.right)
        assertEquals(DopV11.MARKER_B, DopV11.nextMarker(first.marker))
        assertEquals(DopV11.MARKER_A, DopV11.nextMarker(DopV11.MARKER_B))
    }

    @Test
    fun dsfReaderUsesLsbFirstAndSupportsSeeking() {
        val path = Files.createTempFile("aurora-dsd", ".bin")
        try {
            RandomAccessFile(path.toFile(), "rw").use { file ->
                file.write(byteArrayOf(0x01, 0x02))
                val header = DsdFileHeader(
                    DsdFileHeader.Container.DSF,
                    2_822_400,
                    1,
                    16,
                    0,
                    4096,
                    true,
                    null
                )
                val reader = RawDsdReader(file, header)
                val first = reader.readFrame()!!
                assertEquals(1f, first[0], 0f)
                assertEquals(-1f, reader.readFrame()!![0], 0f)
                reader.seek(8)
                assertEquals(-1f, reader.readFrame()!![0], 0f)
                reader.seek(9)
                assertEquals(1f, reader.readFrame()!![0], 0f)
            }
        } finally {
            Files.deleteIfExists(path)
        }
    }
}
