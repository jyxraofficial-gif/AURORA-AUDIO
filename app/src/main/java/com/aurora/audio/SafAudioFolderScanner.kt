package com.aurora.audio

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Bounded recursive SAF scanner for user-selected audio folders.
 *
 * Folder access is granted by ACTION_OPEN_DOCUMENT_TREE and must be persisted by the caller.
 * The scanner never walks outside the selected tree. Independent depth, directory, document,
 * and result budgets prevent huge or malformed providers from monopolizing a library scan.
 */
internal object SafAudioFolderScanner {
    private const val MAX_DEPTH = 32
    private const val MAX_DIRECTORIES = 10_000
    private const val MAX_DOCUMENTS = 100_000
    private const val MAX_TRACKS = 20_000
    private val projection = arrayOf(
        Document.COLUMN_DOCUMENT_ID,
        Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE
    )

    suspend fun scan(context: Context, treeUri: Uri): List<Song> {
        val scanContext = currentCoroutineContext()
        val resolver = context.contentResolver
        val rootId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }
            .getOrNull() ?: return emptyList()
        val results = LinkedHashMap<String, Song>()
        val visited = HashSet<String>()
        val budget = SafScanBudget(MAX_DOCUMENTS, MAX_DIRECTORIES, MAX_DEPTH)

        fun walk(parentId: String, depth: Int) {
            scanContext.ensureActive()
            if (!budget.enterDirectory(depth) || results.size >= MAX_TRACKS || !visited.add(parentId)) return
            val childrenUri = runCatching {
                DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
            }.getOrNull() ?: return

            val rows = runCatching {
                resolver.query(childrenUri, projection, null, null, null)
            }.getOrNull() ?: return

            try {
                rows.use { cursor ->
                    val idColumn = cursor.getColumnIndex(Document.COLUMN_DOCUMENT_ID)
                    val nameColumn = cursor.getColumnIndex(Document.COLUMN_DISPLAY_NAME)
                    val mimeColumn = cursor.getColumnIndex(Document.COLUMN_MIME_TYPE)
                    if (idColumn < 0 || nameColumn < 0 || mimeColumn < 0) return@use

                    while (runCatching { cursor.moveToNext() }.getOrDefault(false)) {
                        scanContext.ensureActive()
                        if (!budget.visitDocument() || results.size >= MAX_TRACKS) break
                        val documentId = runCatching { cursor.getString(idColumn) }.getOrNull() ?: continue
                        val name = runCatching { cursor.getString(nameColumn) }.getOrNull().orEmpty()
                        val mime = runCatching { cursor.getString(mimeColumn) }.getOrNull().orEmpty()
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
                        if (results.size >= MAX_TRACKS) break
                    }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                // Some document providers fail mid-cursor; keep tracks already discovered.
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

/** Pure traversal limits so the scanner's resource guardrails can be regression-tested. */
internal class SafScanBudget(
    private val maxDocuments: Int,
    private val maxDirectories: Int,
    private val maxDepth: Int
) {
    private var documentsVisited = 0
    private var directoriesVisited = 0

    init {
        require(maxDocuments > 0)
        require(maxDirectories > 0)
        require(maxDepth >= 0)
    }

    fun enterDirectory(depth: Int): Boolean {
        if (depth < 0 || depth > maxDepth || directoriesVisited >= maxDirectories) return false
        directoriesVisited++
        return true
    }

    fun visitDocument(): Boolean {
        if (documentsVisited >= maxDocuments) return false
        documentsVisited++
        return true
    }
}
