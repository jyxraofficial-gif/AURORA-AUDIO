package com.aurora.audio

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import java.util.Locale
import java.io.InputStreamReader
import com.aurora.audio.metadata.BoundedTextReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Finds adjacent offline lyric files for a selected audio document.
 *
 * SAF lookup is restricted to the audio document's own parent directory. It never traverses
 * outside the user's persisted tree grant or performs network access.
 */
internal object LyricsSidecarResolver {
    private const val MAX_LYRIC_CHARS = 2 * 1024 * 1024

    /** Stream lyric text under a hard cap; oversized documents are rejected, not truncated. */
    fun readText(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            InputStreamReader(input, Charsets.UTF_8).use { reader ->
                BoundedTextReader.read(reader, MAX_LYRIC_CHARS)
            }
        }
    }.getOrNull()

    private const val MAX_DIRECTORY_ENTRIES = 20_000
    private val extensions = listOf("lrc", "ttml", "xml", "txt")

    suspend fun find(context: Context, audioUri: Uri): Uri? {
        val operationContext = currentCoroutineContext()
        val resolver = context.contentResolver
        if (DocumentsContract.isTreeUri(audioUri)) {
            val documentId = runCatching { DocumentsContract.getDocumentId(audioUri) }.getOrNull()
                ?: return null
            val parentId = documentId.substringBeforeLast('/', missingDelimiterValue = "")
            if (parentId.isBlank()) return null
            val expected = candidates(documentId.substringAfterLast('/'))
            val childrenUri = runCatching {
                DocumentsContract.buildChildDocumentsUriUsingTree(audioUri, parentId)
            }.getOrNull() ?: return null
            val projection = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME)
            val matches = try {
                resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idColumn = cursor.getColumnIndex(Document.COLUMN_DOCUMENT_ID)
                    val nameColumn = cursor.getColumnIndex(Document.COLUMN_DISPLAY_NAME)
                    if (idColumn < 0 || nameColumn < 0) return@use emptyMap<String, String>()
                    buildMap {
                        var scanned = 0
                        while (scanned < MAX_DIRECTORY_ENTRIES && cursor.moveToNext()) {
                            operationContext.ensureActive()
                            scanned++
                            val id = cursor.getString(idColumn) ?: continue
                            val name = cursor.getString(nameColumn) ?: continue
                            val normalizedName = name.lowercase(Locale.ROOT)
                            if (normalizedName in expected) put(normalizedName, id)
                        }
                    }
                }.orEmpty()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                emptyMap()
            }
            for (name in expected) {
                val id = matches[name] ?: continue
                return runCatching { DocumentsContract.buildDocumentUriUsingTree(audioUri, id) }.getOrNull()
            }
        }
        operationContext.ensureActive()
        return findMediaStoreSidecar(context, audioUri, operationContext)
    }

    private fun findMediaStoreSidecar(
        context: Context,
        audioUri: Uri,
        operationContext: kotlin.coroutines.CoroutineContext
    ): Uri? {
        if (android.os.Build.VERSION.SDK_INT < 29) return null
        val resolver = context.contentResolver
        val source = runCatching {
            resolver.query(
                audioUri,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH),
                null, null, null
            )?.use { cursor ->
                if (!cursor.moveToFirst()) null else {
                    val nameIndex = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    val pathIndex = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                    if (nameIndex < 0 || pathIndex < 0) null
                    else cursor.getString(nameIndex) to cursor.getString(pathIndex)
                }
            }
        }.getOrNull() ?: return null
        val expected = candidates(source.first)
        val collection = MediaStore.Files.getContentUri("external")
        for (name in expected) {
            operationContext.ensureActive()
            val result = runCatching {
                resolver.query(
                    collection,
                    arrayOf(MediaStore.MediaColumns._ID),
                    "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND LOWER(${MediaStore.MediaColumns.DISPLAY_NAME}) = ?",
                    arrayOf(source.second, name),
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val id = cursor.getLong(0)
                        Uri.withAppendedPath(collection, id.toString())
                    } else null
                }
            }.getOrNull()
            if (result != null) return result
        }
        return null
    }

    private fun candidates(displayName: String): List<String> {
        val stem = displayName.substringBeforeLast('.', displayName).trim()
        if (stem.isEmpty()) return emptyList()
        return extensions.map { "${stem}.$it".lowercase(Locale.ROOT) }
    }
}
