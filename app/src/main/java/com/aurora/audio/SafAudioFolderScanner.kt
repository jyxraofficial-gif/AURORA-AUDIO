package com.aurora.audio

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.database.Cursor

/**
 * Bounded recursive SAF scanner for user-selected audio folders.
 *
 * Folder access is granted by ACTION_OPEN_DOCUMENT_TREE and must be persisted by the caller.
 * The scanner never walks outside the selected tree and caps depth and result count so a
 * malformed provider or unusually large tree cannot monopolize the library scan.
 */
internal object SafAudioFolderScanner {
    private const val MAX_DEPTH = 32
    private const val MAX_TRACKS = 20_000
    private val projection = arrayOf(
        Document.COLUMN_DOCUMENT_ID,
        Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE
    )

    fun scan(context: Context, treeUri: Uri): List<Song> {
        val resolver = context.contentResolver
        val rootId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }
            .getOrNull() ?: return emptyList()
        val results = LinkedHashMap<String, Song>()
        val visited = HashSet<String>()

        fun walk(parentId: String, depth: Int) {
            if (depth > MAX_DEPTH || results.size >= MAX_TRACKS || !visited.add(parentId)) return
            val childrenUri = runCatching {
                DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
            }.getOrNull() ?: return

            val rows = runCatching {
                resolver.query(childrenUri, projection, null, null, null)
            }.getOrNull() ?: return

            rows.use { cursor ->
                val idColumn = cursor.getColumnIndex(Document.COLUMN_DOCUMENT_ID)
                val nameColumn = cursor.getColumnIndex(Document.COLUMN_DISPLAY_NAME)
                val mimeColumn = cursor.getColumnIndex(Document.COLUMN_MIME_TYPE)
                if (idColumn < 0 || nameColumn < 0 || mimeColumn < 0) return@use

                while (cursor.moveToNext() && results.size < MAX_TRACKS) {
                    val documentId = cursor.getString(idColumn) ?: continue
                    val name = cursor.getString(nameColumn).orEmpty()
                    val mime = cursor.getString(mimeColumn).orEmpty()
                    if (mime == Document.MIME_TYPE_DIR) {
                        walk(documentId, depth + 1)
                    } else if (AudioFileEligibility.isPlayableAudio(mime, name)) {
                        val uri = runCatching {
                            DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
                        }.getOrNull() ?: continue
                        if (results.containsKey(uri.toString())) continue
                        val metadata = readMetadata(context, uri, name)
                        results[uri.toString()] = Song(
                            title = metadata.first,
                            artist = metadata.second,
                            album = metadata.third,
                            uri = uri.toString()
                        )
                    }
                }
            }
        }

        walk(rootId, 0)
        return results.values.toList()
    }

    private fun readMetadata(context: Context, uri: Uri, fallbackName: String): Triple<String, String, String> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            Triple(
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.takeIf { it.isNotBlank() } ?: fallbackName.substringBeforeLast('.'),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.takeIf { it.isNotBlank() } ?: "Unknown artist",
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                    ?.takeIf { it.isNotBlank() } ?: "Unknown album"
            )
        } catch (_: Exception) {
            Triple(fallbackName.substringBeforeLast('.'), "Unknown artist", "Unknown album")
        } finally {
            runCatching { retriever.release() }
        }
    }
}
