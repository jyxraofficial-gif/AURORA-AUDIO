package com.aurora.audio.engine

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.aurora.audio.dsp.DspConfig
import java.io.Closeable
import java.io.IOException

/**
 * Thin owner of the detached descriptor and native OpenWalkman player handle.
 * Call close() before releasing the source URI permission.
 */
class OpenWalkmanNative private constructor(private var handle: Long) : Closeable {
    val isOpen: Boolean get() = handle != 0L

    fun play() = checkOpen { nativePlay(handle) }
    fun pause() = checkOpen { nativePause(handle) }
    fun seekTo(positionMs: Long) = checkOpen { nativeSeek(handle, positionMs.coerceAtLeast(0L)) }
    fun positionMs(): Long { check(isOpen); return nativePositionMs(handle) }
    fun isEnded(): Boolean { check(isOpen); return nativeIsEnded(handle) }
    fun decodeError(): String? { check(isOpen); return nativeDecodeError(handle) }
    fun setGain(multiplier: Float) = checkOpen {
        nativeSetGain(handle, if (multiplier.isFinite()) multiplier.coerceIn(0f, 16f) else 1f)
    }
    fun setDspConfig(config: DspConfig) = checkOpen {
        val peq = FloatArray(20)
        config.parametricEqBands.take(5).forEachIndexed { index, band ->
            val offset = index * 4
            peq[offset] = if (band.enabled) 1f else 0f
            peq[offset + 1] = band.frequencyHz
            peq[offset + 2] = band.gainDb
            peq[offset + 3] = band.q
        }
        nativeSetDspConfig(
            handle, config.enabled, config.graphicEqEnabled, config.parametricEqEnabled,
            config.limiterEnabled, config.preampDb, config.outputGainDb,
            config.lowShelfGainDb, config.highShelfGainDb,
            config.phaseLinearizerEnabled, config.phaseLinearizerType.ordinal,
            config.vinylCharacterEnabled, config.vinylCharacterMode.ordinal,
            config.bandGainsDb.take(31).toFloatArray(), peq
        )
    }
    fun metadataJson(): String { check(isOpen); return nativeMetadataJson(handle) }

    override fun close() {
        val current = handle
        if (current != 0L) {
            handle = 0L
            nativeClose(current)
        }
    }

    private inline fun checkOpen(action: () -> Int) {
        check(isOpen) { "OpenWalkman player is closed" }
        check(action() == 0) { "OpenWalkman native operation failed" }
    }

    companion object {
        init { System.loadLibrary("velora_openwalkman_android") }

        fun open(resolver: ContentResolver, uri: Uri): OpenWalkmanNative {
            val descriptor = resolver.openFileDescriptor(uri, "r")
                ?: throw IOException("Cannot open audio URI: $uri")
            val length = descriptor.statSize
            val detachedFd = descriptor.detachFd()
            return try {
                val handle = nativeOpen(detachedFd, length)
                check(handle != 0L) { "OpenWalkman could not open this audio source" }
                OpenWalkmanNative(handle)
            } catch (error: UnsatisfiedLinkError) {
                // JNI did not enter nativeOpen, so ownership of the detached fd never transferred.
                runCatching { ParcelFileDescriptor.adoptFd(detachedFd).close() }
                throw error
            } catch (error: Throwable) {
                // Once nativeOpen has entered Rust, File::from_raw_fd owns and closes the fd.
                throw error
            }
        }

        @JvmStatic external fun nativeAbiVersion(): Int
        @JvmStatic external fun nativeBackendName(): String
        @JvmStatic private external fun nativeOpen(fd: Int, length: Long): Long
        @JvmStatic private external fun nativePlay(handle: Long): Int
        @JvmStatic private external fun nativePause(handle: Long): Int
        @JvmStatic private external fun nativeSeek(handle: Long, positionMs: Long): Int
        @JvmStatic private external fun nativeClose(handle: Long): Int
        @JvmStatic private external fun nativePositionMs(handle: Long): Long
        @JvmStatic private external fun nativeIsEnded(handle: Long): Boolean
        @JvmStatic private external fun nativeDecodeError(handle: Long): String?
        @JvmStatic private external fun nativeSetGain(handle: Long, gain: Float): Int
        @JvmStatic private external fun nativeSetDspConfig(handle: Long, enabled: Boolean, graphic: Boolean, parametric: Boolean, limiter: Boolean, preamp: Float, output: Float, lowShelf: Float, highShelf: Float, phaseEnabled: Boolean, phaseType: Int, vinylEnabled: Boolean, vinylMode: Int, bands: FloatArray, peq: FloatArray): Int
        @JvmStatic private external fun nativeMetadataJson(handle: Long): String
    }
}
