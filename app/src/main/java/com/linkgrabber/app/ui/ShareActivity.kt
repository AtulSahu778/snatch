package com.linkgrabber.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.linkgrabber.app.data.AppPreferences
import com.linkgrabber.app.data.DownloadHistoryStore
import com.linkgrabber.app.data.DownloadOption
import com.linkgrabber.app.data.MediaPreview
import com.linkgrabber.app.databinding.ActivityShareBinding
import com.linkgrabber.app.databinding.ItemFormatOptionBinding
import com.linkgrabber.app.engine.DownloadEngine
import com.linkgrabber.app.engine.ThumbnailLoader
import com.linkgrabber.app.engine.UrlExtractor
import com.linkgrabber.app.service.DownloadForegroundService
import kotlinx.coroutines.launch

/**
 * Transparent Share Sheet Overlay triggered via ACTION_SEND.
 * Supports Instant Auto-Download Mode or live quality & exact-size format selection.
 */
class ShareActivity : AppCompatActivity() {

    private lateinit var binding: ActivityShareBinding
    private lateinit var prefs: AppPreferences
    private lateinit var historyStore: DownloadHistoryStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EdgeToEdgeHelper.enable(this, lightBars = false)
        prefs = AppPreferences(this)
        historyStore = DownloadHistoryStore(this)

        val sharedText = intent?.getStringExtra(Intent.EXTRA_TEXT)
        val url = UrlExtractor.extractFirstUrl(sharedText)
        if (url == null) {
            Toast.makeText(this, "No valid link found in shared text", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        if (prefs.isInstantShareMode) {
            val preset = prefs.defaultPreset
            DownloadForegroundService.enqueue(
                context = this,
                url = url,
                preset = preset,
                subfolder = prefs.customSubfolder
            )
            Toast.makeText(this, "Snatch: Downloading (${preset.label})…", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        binding = ActivityShareBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.tvShareSub.text = "${UrlExtractor.detectPlatform(url)} • ${UrlExtractor.formatShortUrl(url)}"
        binding.shareBackdrop.setOnClickListener { finish() }
        binding.btnShareClose.setOnClickListener { finish() }

        loadPreview(url)
    }

    private fun loadPreview(url: String) {
        lifecycleScope.launch {
            runCatching {
                DownloadEngine.fetchMediaPreview(applicationContext, url, prefs.cookiesFilePath)
            }.onSuccess { preview ->
                renderPreview(preview)
            }.onFailure { err ->
                binding.shareProgressBar.visibility = View.GONE
                binding.tvShareTitle.text = "${UrlExtractor.detectPlatform(url)} Link"
                binding.tvShareError.visibility = View.VISIBLE
                binding.tvShareError.text = DownloadEngine.formatErrorMessage(err)
            }
        }
    }

    private fun renderPreview(preview: MediaPreview) {
        binding.shareProgressBar.visibility = View.GONE
        binding.shareOptionsScroll.visibility = View.VISIBLE

        binding.tvShareTitle.text = preview.title
        val dur = UrlExtractor.formatDuration(preview.durationSeconds)
        val alreadySaved = historyStore.findByUrl(preview.url) != null
        val playlistInfo = if (preview.playlistEntries.isNotEmpty()) "${preview.playlistEntries.size} videos" else null
        binding.tvShareSub.text = listOfNotNull(
            preview.platform,
            playlistInfo,
            dur.takeIf { it.isNotBlank() },
            if (alreadySaved) "Already downloaded" else null
        ).joinToString(" • ")

        if (!preview.thumbnailUrl.isNullOrBlank()) {
            lifecycleScope.launch {
                val bmp = ThumbnailLoader.load(this@ShareActivity, preview.thumbnailUrl)
                if (bmp != null) {
                    binding.ivShareThumb.visibility = View.VISIBLE
                    binding.ivShareThumb.setImageBitmap(bmp)
                }
            }
        }

        binding.shareOptionsContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)
        if (preview.playlistEntries.isNotEmpty()) {
            val rowBinding = ItemFormatOptionBinding.inflate(inflater, binding.shareOptionsContainer, false)
            rowBinding.tvOptionLabel.text = "Select Videos (${preview.playlistEntries.size})"
            rowBinding.tvOptionDetail.text = "Pick videos and quality from playlist"
            rowBinding.root.setOnClickListener {
                MediaBatchHelper.showPlaylistDialog(
                    context = this,
                    preview = preview,
                    subfolder = prefs.customSubfolder,
                    includeSubtitles = false,
                    onQueued = { finish() }
                )
            }
            binding.shareOptionsContainer.addView(rowBinding.root)
            return
        }

        MediaBatchHelper.renderSeparatedOptions(
            context = this,
            container = binding.shareOptionsContainer,
            options = preview.options,
            onOptionClick = { option ->
                DuplicateCheckHelper.confirmIfDuplicate(
                    context = this,
                    historyStore = historyStore,
                    url = preview.url,
                    onProceed = { enqueueOptionAndFinish(preview, option) },
                    onOpenedExisting = { finish() }
                )
            }
        )
    }

    private fun enqueueOptionAndFinish(preview: MediaPreview, option: DownloadOption) {
        MediaBatchHelper.enqueueOptionOrBatch(
            context = this,
            preview = preview,
            option = option,
            finalTitle = preview.title,
            defaultPreset = prefs.defaultPreset,
            subfolder = prefs.customSubfolder,
            includeSubtitles = false
        )
        finish()
    }
}
