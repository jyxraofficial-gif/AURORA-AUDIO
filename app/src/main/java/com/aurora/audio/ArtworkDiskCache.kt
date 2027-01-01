package com.aurora.audio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Bounded, disposable artwork cache. All methods perform file I/O and must be called off
 * the main thread. Cache files are derived data and can be deleted by Android at any time.
 */
internal object ArtworkDiskCache {
    private const val DIRECTORY = "velora-artwork-v1"
    private const val MAX_TOTAL_BYTES = 32L * 1024L * 1024L
    private const val MAX_ENTRY_BYTES = 4L * 1024L * 1024L
    private const val MAX_DECODE_DIMENSION = 720
    private val lock = Any()

    fun read(context: Context, key: String): Bitmap? = synchronized(lock) {
        val file = fileFor(context, key)
        if (!file.isFile || file.length() !in 1..MAX_ENTRY_BYTES) {
            if (file.exists()) file.delete()
            return@synchronized null
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            file.delete()
            return@synchronized null
        }
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > MAX_DECODE_DIMENSION ||
            bounds.outHeight / sampleSize > MAX_DECODE_DIMENSION
        ) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        BitmapFactory.decodeFile(file.absolutePath, options)?.also {
            file.setLastModified(System.currentTimeMillis())
        }
    }

    fun write(context: Context, key: String, bitmap: Bitmap) = synchronized(lock) {
        val directory = File(context.applicationContext.cacheDir, DIRECTORY)
        if (!directory.exists() && !directory.mkdirs()) return@synchronized
        val target = fileFor(context, key)
        if (target.isFile && target.length() in 1..MAX_ENTRY_BYTES) {
            target.setLastModified(System.currentTimeMillis())
            return@synchronized
        }
        val temp = File(directory, target.name + ".tmp")
        val written = runCatching {
            FileOutputStream(temp).use { stream ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 90, stream)) return@runCatching false
                stream.flush()
            }
            temp.length() in 1..MAX_ENTRY_BYTES
        }.getOrDefault(false)
        if (!written) {
            temp.delete()
            return@synchronized
        }
        if (target.exists()) target.delete()
        if (!temp.renameTo(target)) temp.delete()
        trim(directory)
    }

    private fun fileFor(context: Context, key: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(File(context.applicationContext.cacheDir, DIRECTORY), "$digest.jpg")
    }

    private fun trim(directory: File) {
        val files = directory.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") }
            ?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (file in files) {
            if (total <= MAX_TOTAL_BYTES) break
            val size = file.length()
            if (file.delete()) total -= size
        }
    }
}
