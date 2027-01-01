package com.aurora.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.SoundPool
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

enum class WalkmanSfx { UI_TAP, TRANSPORT, DECK_LATCH }

/** Short optional UI effects on Android's shared mixer; Media3 remains the music output owner. */
class WalkmanUiSoundEngine(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences("aurora_audio", Context.MODE_PRIVATE)
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val released = AtomicBoolean(false)
    private val ready = mutableMapOf<WalkmanSfx, Int>()
    private val pending = mutableMapOf<Int, WalkmanSfx>()
    private val files = mutableListOf<File>()
    private var foreground = true
    private var enabled = preferences.getBoolean("ui_sfx_enabled", false)
    private var level = preferences.getFloat("ui_sfx_volume", 0.22f).coerceIn(0.05f, 0.55f)

    private val pool = SoundPool.Builder()
        .setMaxStreams(3)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    init {
        pool.setOnLoadCompleteListener { _, sampleId, status ->
            synchronized(ready) {
                val kind = pending.remove(sampleId)
                if (status == 0 && kind != null && !released.get()) ready[kind] = sampleId
            }
        }
        WalkmanSfx.values().forEach { kind ->
            runCatching {
                val file = File(appContext.cacheDir, "velora_${kind.name.lowercase()}.wav")
                writeWave(file, CassetteSfxSynth.render(kind))
                files.add(file)
                val sampleId = pool.load(file.absolutePath, 1)
                synchronized(ready) { pending[sampleId] = kind }
            }
        }
    }

    fun isEnabled(): Boolean = enabled
    fun volume(): Float = level

    fun setEnabled(value: Boolean) {
        enabled = value
        preferences.edit().putBoolean("ui_sfx_enabled", value).apply()
        if (!value) pool.autoPause()
    }

    fun setVolume(value: Float) {
        level = value.coerceIn(0.05f, 0.55f)
        preferences.edit().putFloat("ui_sfx_volume", level).apply()
    }

    fun setForeground(value: Boolean) {
        foreground = value
        if (released.get()) return
        if (value) pool.autoResume() else pool.autoPause()
    }

    fun play(kind: WalkmanSfx) {
        if (released.get() || !enabled || !foreground || isProtectedOutputConnected()) return
        val sampleId = synchronized(ready) { ready[kind] } ?: return
        pool.play(sampleId, level, level, 1, 0, 1.0f)
    }

    /** Keep shared-mixer UI effects out of USB/HDMI DAC listening paths. */
    private fun isProtectedOutputConnected(): Boolean =
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { device ->
            device.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                device.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                device.type == AudioDeviceInfo.TYPE_HDMI ||
                device.type == AudioDeviceInfo.TYPE_HDMI_ARC ||
                device.type == AudioDeviceInfo.TYPE_HDMI_EARC
        }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        pool.release()
        files.forEach { runCatching { it.delete() } }
        files.clear()
        synchronized(ready) {
            ready.clear()
            pending.clear()
        }
    }

    private fun writeWave(file: File, stereoSamples: ShortArray) {
        val dataBytes = stereoSamples.size * 2
        DataOutputStream(BufferedOutputStream(FileOutputStream(file))).use { out ->
            fun text(value: String) = value.forEach { out.writeByte(it.code) }
            fun le16(value: Int) {
                out.writeByte(value and 0xff)
                out.writeByte((value ushr 8) and 0xff)
            }
            fun le32(value: Int) {
                out.writeByte(value and 0xff)
                out.writeByte((value ushr 8) and 0xff)
                out.writeByte((value ushr 16) and 0xff)
                out.writeByte((value ushr 24) and 0xff)
            }
            text("RIFF"); le32(36 + dataBytes); text("WAVE")
            text("fmt "); le32(16); le16(1); le16(2)
            le32(48_000); le32(48_000 * 2 * 2); le16(4); le16(16)
            text("data"); le32(dataBytes)
            stereoSamples.forEach { le16(it.toInt()) }
        }
    }
}
