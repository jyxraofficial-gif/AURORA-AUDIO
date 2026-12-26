package com.aurora.audio.dsp

import java.io.RandomAccessFile

/**
 * Validated metadata for uncompressed DSD containers.
 *
 * This stage deliberately handles container inspection only. It does not claim that
 * Media3 can decode/play DSD until a PCM extractor/output path is integrated.
 */
data class DsdFileHeader(
    val container: Container,
    val sampleRate: Int,
    val channels: Int,
    val sampleCountPerChannel: Long,
    val dataOffset: Long,
    val dataBytes: Long,
    val lsbFirst: Boolean,
    val metadataOffset: Long?
) {
    enum class Container { DSF, DFF }

    val durationSeconds: Double
        get() = sampleCountPerChannel.toDouble() / sampleRate.toDouble()

    val dsdMultiple: Int
        get() = sampleRate / 44_100

    val isHighResolution: Boolean
        get() = true

    companion object {
        private val SUPPORTED_RATES = setOf(
            2_822_400, 5_644_800, 11_289_600, 22_579_200
        )
        private const val MAX_CHANNELS = 2

        /** Returns null for unsupported, truncated, DST-compressed, or malformed files. */
        fun parse(file: RandomAccessFile): DsdFileHeader? {
            return try {
                val length = file.length()
                if (length < 16L) return null
                file.seek(0)
                when (readAscii(file, 4)) {
                    "DSD " -> parseDsf(file, length)
                    "FRM8" -> parseDff(file, length)
                    else -> null
                }
            } catch (_: Exception) {
                null
            }
        }

        private fun parseDsf(file: RandomAccessFile, length: Long): DsdFileHeader? {
            if (length < 92L) return null
            file.seek(0)
            if (readAscii(file, 4) != "DSD ") return null
            val fileSize = readLongLe(file)
            val metadataPointer = readLongLe(file)
            if (fileSize > length || fileSize < 92L) return null

            if (readAscii(file, 4) != "fmt ") return null
            val fmtSize = readLongLe(file)
            if (fmtSize < 52L || 28L + fmtSize > length) return null
            val version = readUIntLe(file)
            val formatId = readUIntLe(file)
            readUIntLe(file) // channel type
            val channels = readUIntLe(file).toInt()
            val rate = readUIntLe(file).toInt()
            val bitsPerSample = readUIntLe(file).toInt()
            val sampleCount = readLongLe(file)
            val blockSize = readUIntLe(file)
            readUIntLe(file) // reserved
            if (version == 0L || formatId != 0L || bitsPerSample != 1 || blockSize != 4096L) {
                return null
            }
            if (readAscii(file, 4) != "data") return null
            val dataChunkSize = readLongLe(file)
            val dataOffset = file.filePointer
            if (dataChunkSize < 12L || dataOffset > length ||
                dataChunkSize - 12L > length - dataOffset
            ) return null

            val bytesPerChannel = (sampleCount + 7L) / 8L
            val blocksPerChannel = (bytesPerChannel + blockSize - 1L) / blockSize
            val requiredBytes = blocksPerChannel * blockSize * channels.toLong()
            if (requiredBytes > dataChunkSize - 12L) return null

            return validated(
                Container.DSF, rate, channels, sampleCount, dataOffset,
                dataChunkSize - 12L, true,
                metadataPointer.takeIf { it in 1 until length }
            )
        }

        private fun parseDff(file: RandomAccessFile, length: Long): DsdFileHeader? {
            file.seek(4)
            val formSize = readLongBe(file)
            if (readAscii(file, 4) != "DSD " || formSize > length - 12L) return null

            var position = 16L
            var sampleRate = 0
            var channels = 0
            var dataOffset = -1L
            var dataBytes = 0L
            var metadataOffset: Long? = null
            var dstCompressed = false

            while (position <= length - 12L) {
                file.seek(position)
                val id = readAscii(file, 4)
                val chunkSize = readLongBe(file)
                val payload = file.filePointer
                if (chunkSize < 0L || payload > length || chunkSize > length - payload) return null
                val end = payload + chunkSize

                when (id) {
                    "PROP" -> {
                        if (chunkSize < 4L) return null
                        val propertyType = readAscii(file, 4)
                        if (propertyType != "SND ") return null
                        var nested = file.filePointer
                        while (nested <= end - 12L) {
                            file.seek(nested)
                            val nestedId = readAscii(file, 4)
                            val nestedSize = readLongBe(file)
                            val nestedPayload = file.filePointer
                            if (nestedSize < 0L || nestedPayload > end ||
                                nestedSize > end - nestedPayload
                            ) return null
                            when (nestedId) {
                                "FS  " -> if (nestedSize == 4L) {
                                    sampleRate = readUIntBe(file).toInt()
                                }
                                "CHNL" -> if (nestedSize >= 2L) {
                                    channels = readUShortBe(file)
                                }
                            }
                            nested = nestedPayload + nestedSize + (nestedSize and 1L)
                        }
                    }
                    "DSD " -> {
                        dataOffset = payload
                        dataBytes = chunkSize
                    }
                    "DST " -> dstCompressed = true
                    "ID3 " -> if (chunkSize >= 10L) metadataOffset = payload
                }
                position = end + (chunkSize and 1L)
            }

            if (dstCompressed || dataOffset < 0L || channels <= 0) return null
            val sampleCount = (dataBytes / channels.toLong()) * 8L
            return validated(
                Container.DFF, sampleRate, channels, sampleCount,
                dataOffset, dataBytes, false, metadataOffset
            )
        }

        private fun validated(
            container: Container,
            rate: Int,
            channels: Int,
            samples: Long,
            dataOffset: Long,
            dataBytes: Long,
            lsbFirst: Boolean,
            metadataOffset: Long?
        ): DsdFileHeader? {
            if (rate !in SUPPORTED_RATES || channels !in 1..MAX_CHANNELS ||
                samples <= 0L || dataOffset < 0L || dataBytes <= 0L
            ) return null
            return DsdFileHeader(
                container, rate, channels, samples, dataOffset, dataBytes,
                lsbFirst, metadataOffset
            )
        }

        private fun readAscii(file: RandomAccessFile, count: Int): String {
            val bytes = ByteArray(count)
            file.readFully(bytes)
            return bytes.toString(Charsets.US_ASCII)
        }

        private fun readUIntLe(file: RandomAccessFile): Long =
            java.lang.Integer.toUnsignedLong(
                java.lang.Integer.reverseBytes(file.readInt())
            )

        private fun readUIntBe(file: RandomAccessFile): Long =
            java.lang.Integer.toUnsignedLong(file.readInt())

        private fun readLongLe(file: RandomAccessFile): Long =
            java.lang.Long.reverseBytes(file.readLong())

        private fun readLongBe(file: RandomAccessFile): Long = file.readLong()

        private fun readUShortBe(file: RandomAccessFile): Int =
            file.readUnsignedShort()
    }
}
