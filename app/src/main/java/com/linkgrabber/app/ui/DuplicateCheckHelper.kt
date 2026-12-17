package com.linkgrabber.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.linkgrabber.app.data.DownloadHistoryStore

/**
 * Shared media-open and duplicate-download confirmation helpers used by MainActivity and ShareActivity.
 */
object DuplicateCheckHelper {

    fun openMedia(context: Context, uriString: String?, mimeType: String) {
        if (uriString.isNullOrBlank()) return
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(uriString), mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { context.startActivity(intent) }
            .onFailure { Toast.makeText(context, "No app found to open media", Toast.LENGTH_SHORT).show() }
    }

    fun confirmIfDuplicate(
        context: Context,
        historyStore: DownloadHistoryStore,
        url: String,
        onProceed: () -> Unit,
        onOpenedExisting: () -> Unit = {}
    ) {
        val existing = historyStore.findByUrl(url)
        if (existing == null) {
            onProceed()
            return
        }
        AlertDialog.Builder(context)
            .setTitle("Already downloaded")
            .setMessage("\"${existing.title}\" (${existing.formatBadge}) is already in your downloads.")
            .setPositiveButton("Download Again") { _, _ -> onProceed() }
            .setNeutralButton("Open Existing") { _, _ ->
                openMedia(context, existing.uriString, existing.mimeType)
                onOpenedExisting()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
