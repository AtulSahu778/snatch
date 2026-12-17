package com.linkgrabber.app.engine

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.linkgrabber.app.data.AppPreferences
import java.io.File
import java.io.IOException

data class SavedMediaResult(
    val uriString: String,
    val filePath: String?,
    val displayName: String,
    val sizeBytes: Long
)

/**
 * Handles Scoped Storage writes on API 29+ via MediaStore.Downloads
 * and direct File + MediaScannerConnection on API 26-28.
 */
object StorageSaver {
    private val INVALID_FILENAME_CHARS = Regex("""[\\/:*?"<>|\r\n]+""")

    fun sanitizeFileName(rawTitle: String, ext: String): String {
        val cleanBase = rawTitle
            .replace(INVALID_FILENAME_CHARS, " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(96)
            .ifBlank { "Snatch_${System.currentTimeMillis()}" }
        val cleanExt = ext.trimStart('.').ifBlank { "mp4" }
        return "$cleanBase.$cleanExt"
    }

    fun saveToDownloads(
        context: Context,
        sourceFile: File,
        rawTitle: String,
        ext: String,
        mimeType: String,
        subfolder: String? = null,
        treeUriString: String? = AppPreferences(context).customTreeUri
    ): SavedMediaResult {
        val fileName = sanitizeFileName(rawTitle, ext)
        val cleanSubfolder = subfolder
            ?.replace(INVALID_FILENAME_CHARS, "")
            ?.trim()
            ?.takeIf { it.isNotBlank() }

        if (!treeUriString.isNullOrBlank()) {
            return saveViaSafTree(context, sourceFile, fileName, mimeType, cleanSubfolder, treeUriString)
        }

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveViaMediaStore(context, sourceFile, fileName, mimeType, cleanSubfolder)
        } else {
            saveLegacyPublicDownloads(context, sourceFile, fileName, mimeType, cleanSubfolder)
        }
    }

    private fun saveViaSafTree(
        context: Context,
        sourceFile: File,
        fileName: String,
        mimeType: String,
        cleanSubfolder: String?,
        treeUriString: String
    ): SavedMediaResult {
        val resolver = context.contentResolver
        val treeUri = Uri.parse(treeUriString)
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        var targetParentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)

        if (cleanSubfolder != null) {
            targetParentUri = findOrCreateSafSubfolder(resolver, treeUri, targetParentUri, cleanSubfolder)
                ?: throw IOException("Cannot access subfolder '$cleanSubfolder' in selected folder")
        }

        val createdUri = DocumentsContract.createDocument(resolver, targetParentUri, mimeType, fileName)
            ?: throw IOException("Cannot create file in selected folder (re-select folder in menu)")

        try {
            resolver.openOutputStream(createdUri)?.use { out ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            } ?: throw IOException("Failed to open output stream for selected folder")

            return SavedMediaResult(
                uriString = createdUri.toString(),
                filePath = null,
                displayName = fileName,
                sizeBytes = sourceFile.length()
            )
        } catch (t: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, createdUri) }
            throw t
        }
    }

    private fun findOrCreateSafSubfolder(
        resolver: android.content.ContentResolver,
        treeUri: Uri,
        parentDocUri: Uri,
        subfolderName: String
    ): Uri? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri,
            DocumentsContract.getDocumentId(parentDocUri)
        )
        runCatching {
            resolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                ),
                null,
                null,
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val docId = cursor.getString(0)
                    val name = cursor.getString(1)
                    val mime = cursor.getString(2)
                    if (name == subfolderName && mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        return DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    }
                }
            }
        }
        return DocumentsContract.createDocument(
            resolver,
            parentDocUri,
            DocumentsContract.Document.MIME_TYPE_DIR,
            subfolderName
        )
    }

    private fun saveViaMediaStore(
        context: Context,
        sourceFile: File,
        fileName: String,
        mimeType: String,
        cleanSubfolder: String?
    ): SavedMediaResult {
        val relPath = buildString {
            append(Environment.DIRECTORY_DOWNLOADS)
            append("/Snatch")
            if (cleanSubfolder != null) {
                append("/")
                append(cleanSubfolder)
            }
            append("/")
        }

        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, relPath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }

        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(collection, values)
            ?: throw IOException("Failed to create MediaStore entry for $fileName")

        try {
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            } ?: throw IOException("Failed to open output stream for $uri")

            val doneValues = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(uri, doneValues, null, null)

            return SavedMediaResult(
                uriString = uri.toString(),
                filePath = null,
                displayName = fileName,
                sizeBytes = sourceFile.length()
            )
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    @Suppress("DEPRECATION")
    private fun saveLegacyPublicDownloads(
        context: Context,
        sourceFile: File,
        fileName: String,
        mimeType: String,
        cleanSubfolder: String?
    ): SavedMediaResult {
        val baseDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val targetDir = if (cleanSubfolder != null) {
            File(baseDir, "Snatch/$cleanSubfolder")
        } else {
            File(baseDir, "Snatch")
        }
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw IOException("Cannot create download directory: ${targetDir.absolutePath}")
        }

        var destFile = File(targetDir, fileName)
        if (destFile.exists()) {
            val dot = fileName.lastIndexOf('.')
            val base = if (dot > 0) fileName.substring(0, dot) else fileName
            val ext = if (dot > 0) fileName.substring(dot) else ""
            var counter = 1
            while (destFile.exists()) {
                destFile = File(targetDir, "$base ($counter)$ext")
                counter++
            }
        }

        sourceFile.inputStream().use { input ->
            destFile.outputStream().use { out ->
                input.copyTo(out, bufferSize = 64 * 1024)
            }
        }

        MediaScannerConnection.scanFile(
            context.applicationContext,
            arrayOf(destFile.absolutePath),
            arrayOf(mimeType),
            null
        )

        val contentUri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            destFile
        )

        return SavedMediaResult(
            uriString = contentUri.toString(),
            filePath = destFile.absolutePath,
            displayName = destFile.name,
            sizeBytes = destFile.length()
        )
    }

    fun deleteSavedMedia(context: Context, uriString: String, filePath: String?): Boolean {
        if (!filePath.isNullOrBlank()) {
            val f = File(filePath)
            if (f.exists()) return f.delete()
        }
        return runCatching {
            val uri = Uri.parse(uriString)
            if (DocumentsContract.isDocumentUri(context, uri)) {
                DocumentsContract.deleteDocument(context.contentResolver, uri)
            } else {
                context.contentResolver.delete(uri, null, null) > 0
            }
        }.getOrDefault(false)
    }
}
