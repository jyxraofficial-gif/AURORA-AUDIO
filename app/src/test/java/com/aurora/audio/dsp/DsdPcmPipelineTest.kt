package com.aurora.audio.dsp

import org.junit.Assert.*
import org.junit.Test
import java.io.RandomAccessFile
import java.nio.file.Files

class DsdPcmPipelineTest {
    @Test
    fun decimatorConvertsConstantDsdDensityToPositivePcm() {
        val decimator = DsdPcmDecimator(2_822_400, 1, 352_800)
        var latest: FloatArray? = null
        repeat(8 * 400) { latest = decimator.processFrame(floatArrayOf(1f)) ?: latest }
        assertNotNull(latest)
        assertTrue("All-one DSD stream should approach positive full scale", latest!![0] > 0.9f)
        assertEquals(400L, decimator.outputFrames())
    }

    @Test
    fun decimatorPreservesStereoChannelSeparation() {
        val decimator = DsdPcmDecimator(2_822_400, 2, 352_800)
        var latest: FloatArray? = null
        repeat(8 * 400) { latest = decimator.processFrame(floatArrayOf(1f, -1f)) ?: latest }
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
    fun dopStreamPackerAlternatesAcrossCallsAndCanBeReset() {
        val packer = DopV11.StreamPacker()
        assertEquals(DopV11.MARKER_A, packer.pack(0x1234, 0xABCD).marker)
        assertEquals(DopV11.MARKER_B, packer.pack(0x1234, 0xABCD).marker)
        assertEquals(DopV11.MARKER_A, packer.pack(0x1234, 0xABCD).marker)
        packer.reset(DopV11.MARKER_B)
        assertEquals(DopV11.MARKER_B, packer.pack(0x1234, 0xABCD).marker)
    }

    @Test(expected = IllegalArgumentException::class)
    fun dopStreamPackerRejectsInvalidInitialMarker() {
        DopV11.StreamPacker(0x00)
    }

    @Test
    fun decimatorResetRestartsFramePhaseAndClearsFilterHistory() {
        val decimator = DsdPcmDecimator(2_822_400, 1, 352_800)
        val output = FloatArray(1)
        repeat(7) { assertFalse(decimator.processFrameInto(floatArrayOf(1f), output)) }
        assertEquals(0L, decimator.outputFrames())
        decimator.reset()
        assertEquals(0L, decimator.inputFrames())
        assertEquals(0L, decimator.outputFrames())
        repeat(7) { assertFalse(decimator.processFrameInto(floatArrayOf(-1f), output)) }
        assertTrue(decimator.processFrameInto(floatArrayOf(-1f), output))
        assertTrue(output[0].isFinite())
        assertEquals(8L, decimator.inputFrames())
        assertEquals(1L, decimator.outputFrames())
    }

    @Test
    fun decimatorRejectsUnsupportedRateAndInvalidDsdSamples() {
        assertThrows(IllegalArgumentException::class.java) {
            DsdPcmDecimator(3_000_000, 2, 352_800)
        }
        val decimator = DsdPcmDecimator(2_822_400, 1, 352_800)
        assertThrows(IllegalArgumentException::class.java) {
            decimator.processFrame(floatArrayOf(0f))
        }
    }

    @Test
    fun dopPackerRejectsOutOfRangePayloadWords() {
        assertThrows(IllegalArgumentException::class.java) { DopV11.pack(-1, 0, DopV11.MARKER_A) }
        assertThrows(IllegalArgumentException::class.java) { DopV11.pack(0, 0x10000, DopV11.MARKER_A) }
    }

    @Test
    fun dsfReaderUsesLsbFirstAndSupportsSeeking() {
        val path = Files.createTempFile("aurora-dsd", ".bin")
        try {
            RandomAccessFile(path.toFile(), "rw").use { file ->
                file.write(byteArrayOf(0x01, 0x02))
                val header = DsdFileHeader(DsdFileHeader.Container.DSF, 2_822_400, 1, 16, 0, 4096, true, null)
                val reader = RawDsdReader(file, header)
                assertEquals(1f, reader.readFrame()!![0], 0f)
                assertEquals(-1f, reader.readFrame()!![0], 0f)
                reader.seek(8)
                assertEquals(-1f, reader.readFrame()!![0], 0f)
                reader.seek(9)
                assertEquals(1f, reader.readFrame()!![0], 0f)
            }
        } finally { Files.deleteIfExists(path) }
    }

    @Test
    fun dsfParserAcceptsValidMinimalContainer() {
        val path = Files.createTempFile("velora-valid", ".dsf")
        try {
            RandomAccessFile(path.toFile(), "rw").use { file ->
                writeAscii(file, "DSD "); writeLongLe(file, 28L); writeLongLe(file, 92L + 4096L); writeLongLe(file, 0L)
                writeAscii(file, "fmt "); writeLongLe(file, 52L)
                writeIntLe(file, 1); writeIntLe(file, 0); writeIntLe(file, 1); writeIntLe(file, 1)
                writeIntLe(file, 2_822_400); writeIntLe(file, 1); writeLongLe(file, 8L); writeIntLe(file, 4096); writeIntLe(file, 0)
                writeAscii(file, "data"); writeLongLe(file, 12L + 4096L); file.write(ByteArray(4096))
                val header = DsdFileHeader.parse(file)
                assertNotNull(header)
                assertEquals(DsdFileHeader.Container.DSF, header!!.container)
                assertEquals(8L, header.sampleCountPerChannel)
                assertEquals(92L, header.dataOffset)
            }
        } finally { Files.deleteIfExists(path) }
    }

    @Test
    fun dsfParserRejectsSampleCountThatWouldOverflowPayloadSizing() {
        val path = Files.createTempFile("velora-overflow", ".dsf")
        try {
            RandomAccessFile(path.toFile(), "rw").use { file ->
                writeAscii(file, "DSD "); writeLongLe(file, 28L); writeLongLe(file, 92L + 4096L); writeLongLe(file, 0L)
                writeAscii(file, "fmt "); writeLongLe(file, 52L)
                writeIntLe(file, 1); writeIntLe(file, 0); writeIntLe(file, 1); writeIntLe(file, 1)
                writeIntLe(file, 2_822_400); writeIntLe(file, 1); writeLongLe(file, Long.MAX_VALUE); writeIntLe(file, 4096); writeIntLe(file, 0)
                writeAscii(file, "data"); writeLongLe(file, 12L + 4096L); file.write(ByteArray(4096))
                assertNull(DsdFileHeader.parse(file))
            }
        } finally { Files.deleteIfExists(path) }
    }

    @Test
    fun dffParserAcceptsValidMinimalUncompressedContainer() {
        val path = Files.createTempFile("velora-valid", ".dff")
        try {
            RandomAccessFile(path.toFile(), "rw").use { file ->
                writeAscii(file, "FRM8"); writeLongBe(file, 64L); writeAscii(file, "DSD ")
                writeAscii(file, "PROP"); writeLongBe(file, 34L); writeAscii(file, "SND ")
                writeAscii(file, "FS  "); writeLongBe(file, 4L); file.writeInt(2_822_400)
                writeAscii(file, "CHNL"); writeLongBe(file, 2L); file.writeShort(1)
                writeAscii(file, "DSD "); writeLongBe(file, 1L); file.write(0xA5); file.write(0)
                val header = DsdFileHeader.parse(file)
                assertNotNull(header)
                assertEquals(DsdFileHeader.Container.DFF, header!!.container)
                assertEquals(8L, header.sampleCountPerChannel)
                assertEquals(1, header.channels)
                assertEquals(74L, header.dataOffset)
            }
        } finally { Files.deleteIfExists(path) }
    }

    @Test
    fun dffParserRejectsChunksOutsideDeclaredFormBoundary() {
        val path = Files.createTempFile("velora-form-boundary", ".dff")
        try {
            RandomAccessFile(path.toFile(), "rw").use { file ->
                writeAscii(file, "FRM8"); writeLongBe(file, 4L); writeAscii(file, "DSD ")
                writeAscii(file, "DSD "); writeLongBe(file, 1L); file.write(0)
                assertNull(DsdFileHeader.parse(file))
            }
        } finally { Files.deleteIfExists(path) }
    }

    @Test
    fun dsdReaderReadsInterleavedBlocksIntoCallerOwnedBuffer() {
        val path = Files.createTempFile("velora-dsd-block", ".bin")
        try {
            RandomAccessFile(path.toFile(), "rw").use { file ->
                file.write(byteArrayOf(0x80.toByte(), 0x40, 0x01, 0x02))
                val header = DsdFileHeader(DsdFileHeader.Container.DFF, 2_822_400, 2, 16, 0, 4, false, null)
                val reader = RawDsdReader(file, header)
                val output = FloatArray(32)
                assertEquals(16, reader.readFramesInto(output, 16))
                assertArrayEquals(floatArrayOf(
                    1f, -1f, -1f, 1f, -1f, -1f, -1f, -1f,
                    -1f, -1f, -1f, -1f, -1f, -1f, -1f, -1f,
                    -1f, -1f, -1f, -1f, -1f, -1f, -1f, -1f,
                    -1f, -1f, -1f, -1f, -1f, 1f, 1f, -1f
                ), output, 0f)
            }
        } finally { Files.deleteIfExists(path) }
    }

    @Test
    fun decimatorBlockApiMatchesFrameApiAndHonoursOutputOffset() {
        val input = FloatArray(8 * 40 * 2) { index ->
            val frame = index / 2
            val channel = index % 2
            if ((frame + channel) % 3 == 0) 1f else -1f
        }
        val frameApi = DsdPcmDecimator(2_822_400, 2, 352_800)
        val expected = ArrayList<Float>()
        val inFrame = FloatArray(2)
        repeat(input.size / 2) { frame ->
            inFrame[0] = input[frame * 2]; inFrame[1] = input[frame * 2 + 1]
            frameApi.processFrame(inFrame)?.forEach(expected::add)
        }
        val blockApi = DsdPcmDecimator(2_822_400, 2, 352_800)
        val output = FloatArray(expected.size + 4) { 9f }
        val produced = blockApi.processFrames(input, input.size / 2, output, 2)
        assertEquals(expected.size / 2, produced)
        assertEquals(9f, output[0], 0f); assertEquals(9f, output[1], 0f)
        assertEquals(9f, output[2], 0f); assertEquals(9f, output[3], 0f)
        assertArrayEquals(expected.toFloatArray(), output.copyOfRange(4, 4 + expected.size), 0f)
        assertEquals(frameApi.outputFrames(), blockApi.outputFrames())
    }

    @Test
    fun decimatorIntoApiWritesOnlyWhenOutputFrameIsReady() {
        val decimator = DsdPcmDecimator(2_822_400, 1, 352_800)
        val output = floatArrayOf(7f, 8f)
        val input = floatArrayOf(1f)
        repeat(7) { assertFalse(decimator.processFrameInto(input, output, 1)) }
        assertEquals(8f, output[1], 0f)
        assertTrue(decimator.processFrameInto(input, output, 1))
        assertTrue(output[1].isFinite())
        repeat(399 * 8) { decimator.processFrameInto(input, output, 1) }
        assertTrue(output[1] > 0.9f)
        assertEquals(7f, output[0], 0f)
    }


    @Test
    fun streamingConverterProducesPcmBlocksAndResetsFilterOnSeek() {
        val path = Files.createTempFile("velora-dsd-stream", ".bin")
        try {
            RandomAccessFile(path.toFile(), "rw").use { file ->
                file.write(ByteArray(400) { 0xFF.toByte() })
                val header = DsdFileHeader(
                    DsdFileHeader.Container.DFF, 2_822_400, 1, 3_200, 0, 400, false, null
                )
                val reader = RawDsdReader(file, header)
                val decimator = DsdPcmDecimator(2_822_400, 1, 352_800)
                val converter = DsdPcmStreamConverter(reader, decimator)
                val output = FloatArray(400)
                assertEquals(400, converter.readPcmFramesInto(output, 400))
                assertTrue("Steady all-one DSD should convert to positive PCM", output.last() > 0.9f)
                assertEquals(3_200L, reader.position())

                converter.seekPcmFrame(300)
                val afterSeek = FloatArray(100)
                assertEquals(100, converter.readPcmFramesInto(afterSeek, 100))
                assertTrue(afterSeek.last() > 0.9f)
                assertEquals(3_200L, reader.position())
                assertEquals(100L, decimator.outputFrames())
            }
        } finally { Files.deleteIfExists(path) }
    }

    @Test
    fun streamingConverterValidatesOutputCapacityAndPcmSeek() {
        val path = Files.createTempFile("velora-dsd-stream-bounds", ".bin")
        try {
            RandomAccessFile(path.toFile(), "rw").use { file ->
                file.write(ByteArray(16) { 0xFF.toByte() })
                val header = DsdFileHeader(
                    DsdFileHeader.Container.DFF, 2_822_400, 1, 128, 0, 16, false, null
                )
                val converter = DsdPcmStreamConverter(
                    RawDsdReader(file, header),
                    DsdPcmDecimator(2_822_400, 1, 352_800)
                )
                assertThrows(IllegalArgumentException::class.java) {
                    converter.readPcmFramesInto(FloatArray(1), 2)
                }
                assertThrows(IllegalArgumentException::class.java) {
                    converter.seekPcmFrame(-1)
                }
                assertThrows(IllegalArgumentException::class.java) {
                    converter.seekPcmFrame(17)
                }
            }
        } finally { Files.deleteIfExists(path) }
    }

    private fun writeAscii(file: RandomAccessFile, value: String) { file.write(value.toByteArray(Charsets.US_ASCII)) }
    private fun writeLongLe(file: RandomAccessFile, value: Long) { file.writeLong(java.lang.Long.reverseBytes(value)) }
    private fun writeLongBe(file: RandomAccessFile, value: Long) { file.writeLong(value) }
    private fun writeIntLe(file: RandomAccessFile, value: Int) { file.writeInt(Integer.reverseBytes(value)) }
}
