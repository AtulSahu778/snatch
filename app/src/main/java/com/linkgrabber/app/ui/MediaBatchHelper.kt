package com.linkgrabber.app.ui

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.LayoutInflater
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.linkgrabber.app.R
import com.linkgrabber.app.data.DownloadOption
import com.linkgrabber.app.data.DownloadPreset
import com.linkgrabber.app.data.MediaPreview
import com.linkgrabber.app.data.PlaylistEntry
import com.linkgrabber.app.databinding.ItemFormatOptionBinding
import com.linkgrabber.app.engine.UrlExtractor
import com.linkgrabber.app.service.DownloadForegroundService

/**
 * Shared helpers for carousel batch queueing and YouTube playlist multi-selection.
 */
object MediaBatchHelper {

    fun renderSeparatedOptions(
        context: Context,
        container: LinearLayout,
        options: List<DownloadOption>,
        onOptionClick: (DownloadOption) -> Unit
    ) {
        container.removeAllViews()
        val inflater = LayoutInflater.from(context)
        val mediaOptions = options.filter { !it.isAudioOnly }
        val audioOptions = options.filter { it.isAudioOnly }

        if (mediaOptions.isNotEmpty()) {
            val headerTitle = when {
                mediaOptions.all { it.isImage } -> "Photo"
                mediaOptions.any { it.isImage } -> "Video & Photo"
                else -> "Video"
            }
            container.addView(buildSectionHeader(context, headerTitle, topMarginDp = 4))
            for (option in mediaOptions) {
                addOptionRow(inflater, container, option, onOptionClick)
            }
        }

        if (audioOptions.isNotEmpty()) {
            val topMargin = if (mediaOptions.isNotEmpty()) 14 else 4
            container.addView(buildSectionHeader(context, "Audio", topMarginDp = topMargin))
            for (option in audioOptions) {
                addOptionRow(inflater, container, option, onOptionClick)
            }
        }
    }

    private fun buildSectionHeader(context: Context, title: String, topMarginDp: Int): TextView {
        val density = context.resources.displayMetrics.density
        return TextView(context).apply {
            text = title.uppercase()
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            letterSpacing = 0.05f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (topMarginDp * density).toInt()
                bottomMargin = (4 * density).toInt()
                marginStart = (4 * density).toInt()
            }
        }
    }

    private fun addOptionRow(
        inflater: LayoutInflater,
        container: LinearLayout,
        option: DownloadOption,
        onOptionClick: (DownloadOption) -> Unit
    ) {
        val rowBinding = ItemFormatOptionBinding.inflate(inflater, container, false)
        rowBinding.tvOptionLabel.text = option.label
        rowBinding.tvOptionDetail.text = option.detail
        rowBinding.root.setOnClickListener { onOptionClick(option) }
        container.addView(rowBinding.root)
    }

    fun enqueueOptionOrBatch(
        context: Context,
        preview: MediaPreview,
        option: DownloadOption,
        finalTitle: String,
        defaultPreset: DownloadPreset,
        subfolder: String?,
        includeSubtitles: Boolean
    ) {
        if (option.batchItems.isNotEmpty()) {
            option.batchItems.forEachIndexed { idx, slideOpt ->
                DownloadForegroundService.enqueue(
                    context = context,
                    url = preview.url,
                    preset = defaultPreset,
                    option = slideOpt,
                    previewTitle = slideOpt.itemTitle ?: "$finalTitle (${idx + 1})",
                    previewDuration = preview.durationSeconds,
                    previewThumb = preview.thumbnailUrl,
                    subfolder = subfolder,
                    includeSubtitles = false
                )
            }
            Toast.makeText(context, "Queued ${option.batchItems.size} items", Toast.LENGTH_SHORT).show()
        } else {
            DownloadForegroundService.enqueue(
                context = context,
                url = preview.url,
                preset = defaultPreset,
                option = option,
                previewTitle = finalTitle,
                previewDuration = preview.durationSeconds,
                previewThumb = preview.thumbnailUrl,
                subfolder = subfolder,
                includeSubtitles = includeSubtitles
            )
        }
    }

    fun showPlaylistDialog(
        context: Context,
        preview: MediaPreview,
        subfolder: String?,
        includeSubtitles: Boolean,
        onQueued: () -> Unit = {}
    ) {
        val entries = preview.playlistEntries
        if (entries.isEmpty()) return
        val labels = entries.map { entry ->
            val dur = UrlExtractor.formatDuration(entry.durationSeconds)
            if (dur.isNotBlank()) "${entry.title} ($dur)" else entry.title
        }.toTypedArray()
        val checked = BooleanArray(entries.size) { true }

        AlertDialog.Builder(context)
            .setTitle("${preview.title} (${entries.size})")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton("Download Selected") { _, _ ->
                val selected = entries.filterIndexed { idx, _ -> checked[idx] }
                if (selected.isEmpty()) {
                    Toast.makeText(context, "No videos selected", Toast.LENGTH_SHORT).show()
                } else {
                    showPlaylistQualityDialog(context, selected, subfolder, includeSubtitles, onQueued)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showPlaylistQualityDialog(
        context: Context,
        entries: List<PlaylistEntry>,
        subfolder: String?,
        includeSubtitles: Boolean,
        onQueued: () -> Unit
    ) {
        val presets = arrayOf(DownloadPreset.BEST_MP4, DownloadPreset.FAST_720, DownloadPreset.AUDIO_M4A)
        val labels = arrayOf("Best MP4 (Up to 1080p)", "720p Fast MP4", "Audio M4A")
        AlertDialog.Builder(context)
            .setTitle("Quality for ${entries.size} videos")
            .setItems(labels) { _, which ->
                val preset = presets[which]
                entries.forEach { entry ->
                    DownloadForegroundService.enqueue(
                        context = context,
                        url = entry.url,
                        preset = preset,
                        previewTitle = entry.title,
                        previewDuration = entry.durationSeconds,
                        subfolder = subfolder,
                        includeSubtitles = includeSubtitles && preset != DownloadPreset.AUDIO_M4A
                    )
                }
                Toast.makeText(context, "Queued ${entries.size} playlist items", Toast.LENGTH_SHORT).show()
                onQueued()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
