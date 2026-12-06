package com.chiller3.bcr.data

import android.content.ContentResolver
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.net.toUri
import androidx.preference.PreferenceManager
import com.chiller3.bcr.Preferences
import com.chiller3.bcr.player.Recording
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class RecordingRepository(private val context: Context) {

    private val contentResolver: ContentResolver = context.contentResolver



    suspend fun getRecordings(offset: Int, limit: Int, searchQuery: String? = null): List<Recording> = withContext(Dispatchers.IO) {
        val outputDirUri = Preferences(context).outputDirOrDefault

        val allRecordings = mutableListOf<Recording>()

        val query = searchQuery?.lowercase()
        fun matches(nameLower: String) =
            isAudio(nameLower) && (query == null || nameLower.contains(query))

        if (outputDirUri.scheme == "file") {
            // Recursive: the filename template may put recordings in subdirectories.
            File(outputDirUri.path!!).walkTopDown()
                .maxDepth(MAX_DEPTH)
                .filter { it.isFile && matches(it.name.lowercase()) }
                .forEach { file ->
                    val fileUri = file.toUri()
                    allRecordings.add(Recording(
                        file.name,
                        fileUri,
                        file.lastModified(),
                        file.length(),
                        getAudioFileDuration(fileUri, file.length(), file.lastModified()),
                        parseDirection(file.name)
                    ))
                }
        } else { // content:// tree URI from the storage access framework
            listTree(outputDirUri, DocumentsContract.getTreeDocumentId(outputDirUri), 0) {
                    documentId, displayName, sizeBytes, lastModified ->
                if (matches(displayName.lowercase())) {
                    val fileUri = DocumentsContract.buildDocumentUriUsingTree(outputDirUri, documentId)
                    allRecordings.add(Recording(displayName, fileUri, lastModified, sizeBytes,
                        getAudioFileDuration(fileUri, sizeBytes, lastModified),
                        parseDirection(displayName)))
                }
            }
        }

        // Apply sorting, offset, and limit to the combined list of recordings
        return@withContext allRecordings
            .sortedByDescending { it.dateMillis }
            .drop(offset)
            .take(limit)
    }

    /**
     * Calls [onFile] for every file under a directory of a document tree, subdirectories
     * included: the filename template may put recordings in subdirectories.
     */
    private fun listTree(
        treeUri: Uri,
        parentDocumentId: String,
        depth: Int,
        onFile: (documentId: String, displayName: String, sizeBytes: Long, lastModified: Long) -> Unit,
    ) {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocumentId)
        val subdirectories = mutableListOf<String>()
        contentResolver.query(childrenUri, arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        ), null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val documentId = cursor.getString(0) ?: continue
                if (cursor.getString(4) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    subdirectories.add(documentId)
                } else {
                    onFile(documentId, cursor.getString(1) ?: continue, cursor.getLong(2), cursor.getLong(3))
                }
            }
        } ?: Log.e(TAG, "Can't list a directory of the output directory")

        if (depth < MAX_DEPTH) {
            subdirectories.forEach { listTree(treeUri, it, depth + 1, onFile) }
        }
    }

    /**
     * Durations by URI, size and modification time: reading the duration of every file on
     * every refresh is slow with many recordings.
     */
    private fun getAudioFileDuration(uri: Uri, sizeBytes: Long, lastModified: Long): Long {
        val key = "$uri|$sizeBytes|$lastModified"
        DURATIONS[key]?.let { return it }
        return readAudioFileDuration(uri).also { DURATIONS[key] = it }
    }

    private fun readAudioFileDuration(uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val durationString = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            durationString?.toLong() ?: 0L
        } catch (e: Exception) {
            Log.w(TAG, "Can't read duration", e)
            0L
        } finally {
            retriever.release()
        }
    }

    private fun parseDirection(filename: String): String? {
        val nameWithoutExt = filename.substringBeforeLast('.')
        val parts = nameWithoutExt.split('_')
        for (part in parts) {
            val p = part.lowercase()
            if (p == "in" || p == "out" || p == "conference") {
                return p
            }
        }
        return null
    }

    /** The metadata file BCR may write next to a recording: "<name>.json". */
    private fun findMetadataFile(uri: Uri): Pair<Uri, String>? {
        if (uri.scheme == "file") {
            val file = File(uri.path!!)
            val json = File(file.parentFile, file.nameWithoutExtension + ".json")
            return if (json.exists()) json.toUri() to json.name else null
        }
        val outputDirUri = Preferences(context).outputDirOrDefault
        val name = contentResolver.query(uri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: return null
        val jsonName = name.substringBeforeLast('.') + ".json"
        // The recording's own directory, which may be a subdirectory of the output directory.
        val path = DocumentsContract.findDocumentPath(contentResolver, uri)?.path
        val parentId = if (path != null && path.size >= 2) path[path.size - 2]
        else DocumentsContract.getTreeDocumentId(outputDirUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(outputDirUri, parentId)
        contentResolver.query(childrenUri, arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            while (it.moveToNext()) {
                if (it.getString(1) == jsonName) {
                    return DocumentsContract.buildDocumentUriUsingTree(outputDirUri, it.getString(0)) to jsonName
                }
            }
        }
        return null
    }

    private fun deleteUri(uri: Uri): Boolean = if (uri.scheme == "file") {
        File(uri.path!!).delete()
    } else {
        DocumentsContract.deleteDocument(contentResolver, uri)
    }

    suspend fun deleteRecording(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            // The metadata file too, or it is left behind.
            val metadata = try { findMetadataFile(uri) } catch (e: Exception) { null }
            deleteUri(uri).also { deleted ->
                if (deleted && metadata != null) {
                    try { deleteUri(metadata.first) } catch (e: Exception) {
                        Log.w(TAG, "Can't delete metadata file", e)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "File operation failed", e)
            false
        }
    }

    suspend fun renameRecording(uri: Uri, newFilename: String): Boolean = withContext(Dispatchers.IO) {
        try {
            // The metadata file keeps the recording's name.
            val metadata = try { findMetadataFile(uri) } catch (e: Exception) { null }
            val newJsonName = newFilename.substringBeforeLast('.') + ".json"
            val renamed = if (uri.scheme == "file") {
                val file = File(uri.path!!)
                val newFile = File(file.parentFile, newFilename)
                file.renameTo(newFile)
            } else {
                DocumentsContract.renameDocument(contentResolver, uri, newFilename) != null
            }
            if (renamed && metadata != null) {
                try {
                    if (metadata.first.scheme == "file") {
                        val json = File(metadata.first.path!!)
                        json.renameTo(File(json.parentFile, newJsonName))
                    } else {
                        DocumentsContract.renameDocument(contentResolver, metadata.first, newJsonName)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Can't rename metadata file", e)
                }
            }
            renamed
        } catch (e: Exception) {
            Log.w(TAG, "File operation failed", e)
            false
        }
    }

    private fun isAudio(nameLower: String) = AUDIO_EXTENSIONS.any { nameLower.endsWith(it) }

    companion object {
        private const val TAG = "RecordingRepository"

        /** Every format BCR records (OGG/Opus, M4A/AAC, FLAC, WAV, AMR) and common others. */
        private val AUDIO_EXTENSIONS = listOf(
            ".oga", ".ogg", ".opus", ".m4a", ".aac", ".flac", ".wav", ".amr", ".mp3")

        /** How deep to look into subdirectories of the output directory. */
        private const val MAX_DEPTH = 8

        private val DURATIONS = java.util.concurrent.ConcurrentHashMap<String, Long>()
    }
}
