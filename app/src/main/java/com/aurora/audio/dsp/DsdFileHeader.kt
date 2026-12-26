package com.aurora.audio.dsp

import java.io.RandomAccessFile

/**
 * Validated metadata for uncompressed DSD containers.
 *
 * This stage deliberately handles container inspection only. It does not claim that
 * Media3 can decode/play DSD until a PCM extractor/output path is integrated.
 *
 * Container-boundary and overflow checks follow the defensive parsing approach researched
 * in OpenWalkman (https://github.com/ExelecAKL/OpenWalkman); this implementation is Kotlin-native.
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
        private const val DSF_BLOCK_SIZE = 4096L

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
            val dsdChunkSize = readLongLe(file)
            if (dsdChunkSize != 28L) return null
            val fileSize = readLongLe(file)
            val metadataPointer = readLongLe(file)
            if (fileSize !in 92L..length) return null

            if (readAscii(file, 4) != "fmt ") return null
            val fmtSize = readLongLe(file)
            if (fmtSize != 52L) return null
            val version = readUIntLe(file)
            val formatId = readUIntLe(file)
            readUIntLe(file) // channel type
            val channelsLong = readUIntLe(file)
            val rateLong = readUIntLe(file)
            val bitsPerSample = readUIntLe(file)
            val sampleCount = readLongLe(file)
            val blockSize = readUIntLe(file)
            readUIntLe(file) // reserved
            if (version == 0L || formatId != 0L || bitsPerSample != 1L ||
                blockSize != DSF_BLOCK_SIZE
            ) return null
            if (channelsLong !in 1L..MAX_CHANNELS.toLong() ||
                rateLong > Int.MAX_VALUE || sampleCount <= 0L
            ) return null

            val channels = channelsLong.toInt()
            if (readAscii(file, 4) != "data") return null
            val dataChunkSize = readLongLe(file)
            val dataOffset = file.filePointer
            if (dataChunkSize < 12L || dataOffset > fileSize ||
                dataChunkSize - 12L > fileSize - dataOffset
            ) return null

            val bytesPerChannel = ceilDiv(sampleCount, 8L)
            val blocksPerChannel = ceilDiv(bytesPerChannel, DSF_BLOCK_SIZE)
            val requiredBytes = safeMultiply(
                safeMultiply(blocksPerChannel, DSF_BLOCK_SIZE) ?: return null,
                channels.toLong()
            ) ?: return null
            val payloadBytes = dataChunkSize - 12L
            if (requiredBytes > payloadBytes) return null

            return validated(
                Container.DSF, rateLong.toInt(), channels, sampleCount, dataOffset,
                payloadBytes, true,
                metadataPointer.takeIf { it in 1 until fileSize }
            )
        }

        private fun parseDff(file: RandomAccessFile, length: Long): DsdFileHeader? {
            file.seek(4)
            val formSize = readLongBe(file)
            if (formSize < 4L || formSize > length - 12L) return null
            val formEnd = 12L + formSize
            if (readAscii(file, 4) != "DSD ") return null

            var position = 16L
            var sampleRate = 0
            var channels = 0
            var dataOffset = -1L
            var dataBytes = 0L
            var metadataOffset: Long? = null
            var dstCompressed = false

            while (position <= formEnd - 12L) {
                file.seek(position)
                val id = readAscii(file, 4)
                val chunkSize = readLongBe(file)
                val payload = file.filePointer
                if (chunkSize < 0L || payload > formEnd ||
                    chunkSize > formEnd - payload
                ) return null
                val end = payload + chunkSize
                val paddedEnd = end + (chunkSize and 1L)
                if (paddedEnd < end || paddedEnd > formEnd) return null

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
                            val nestedEnd = nestedPayload + nestedSize
                            val nestedPaddedEnd = nestedEnd + (nestedSize and 1L)
                            if (nestedPaddedEnd < nestedEnd || nestedPaddedEnd > end) return null
                            when (nestedId) {
                                "FS  " -> if (nestedSize == 4L) {
                                    sampleRate = readUIntBe(file).toInt()
                                }
                                "CHNL" -> if (nestedSize >= 2L) {
                                    channels = readUShortBe(file)
                                }
                            }
                            nested = nestedPaddedEnd
                        }
                    }
                    "DSD " -> {
                        if (dataOffset >= 0L || chunkSize <= 0L) return null
                        dataOffset = payload
                        dataBytes = chunkSize
                    }
                    "DST " -> dstCompressed = true
                    "ID3 " -> if (chunkSize >= 10L) metadataOffset = payload
                }
                position = paddedEnd
            }

            if (dstCompressed || dataOffset < 0L || channels !in 1..MAX_CHANNELS ||
                dataBytes % channels.toLong() != 0L
            ) return null
            val bytesPerChannel = dataBytes / channels.toLong()
            val sampleCount = safeMultiply(bytesPerChannel, 8L) ?: return null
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

        private fun ceilDiv(value: Long, divisor: Long): Long =
            value / divisor + if (value % divisor == 0L) 0L else 1L

        private fun safeMultiply(left: Long, right: Long): Long? =
            try { Math.multiplyExact(left, right) } catch (_: ArithmeticException) { null }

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
