package com.linkgrabber.app.ui

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.DragEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.linkgrabber.app.BuildConfig
import com.linkgrabber.app.R
import com.linkgrabber.app.data.AppPreferences
import com.linkgrabber.app.data.DownloadHistoryStore
import com.linkgrabber.app.data.DownloadOption
import com.linkgrabber.app.data.DownloadTaskUi
import com.linkgrabber.app.data.HistoryItem
import com.linkgrabber.app.data.MediaPreview
import com.linkgrabber.app.data.TaskStage
import com.linkgrabber.app.databinding.ActivityMainBinding
import com.linkgrabber.app.engine.DownloadEngine
import com.linkgrabber.app.engine.StorageSaver
import com.linkgrabber.app.engine.ThumbnailLoader
import com.linkgrabber.app.engine.UrlExtractor
import com.linkgrabber.app.service.DownloadForegroundService
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Unified Home & Downloads screen:
 * - Frosted drop/paste box + immediate getInfo() format picker
 * - Clean full-width Downloads cards (zero chat bubbles)
 * - Slide-out History & Engine drawer
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: AppPreferences
    private lateinit var historyStore: DownloadHistoryStore
    private lateinit var feedAdapter: DownloadFeedAdapter
    private lateinit var historyAdapter: HistoryAdapter

    private var previewJob: Job? = null
    private var customPreviewTitle: String? = null
    private var dismissedClipboardUrl: String? = null
    private var pendingClipboardUrl: String? = null
    private var isMintGlowActive = false
    private var hasActiveRunningTask = false
    private var hasAnyTasks = false
    private var allHistoryItems: List<HistoryItem> = emptyList()
    private var historyQuery: String = ""
    private var historyFilter: DownloadHistoryStore.HistoryFilter = DownloadHistoryStore.HistoryFilter.ALL

    private val cookiesPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) importCookiesUri(uri)
    }

    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) saveCustomFolderUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = AppPreferences(this)
        if (!prefs.isOnboardingDone) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }

        EdgeToEdgeHelper.enable(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        historyStore = DownloadHistoryStore(this)

        EdgeToEdgeHelper.applyTopAndBottomImeInsets(
            root = binding.mainRoot,
            topView = binding.topBar,
            bottomWrapper = binding.homeScroll
        )

        setupTopBar()
        setupDropZoneAndPreview()
        setupFeedRecycler()
        setupDrawer()
        observeState()
    }

    override fun onResume() {
        super.onResume()
        refreshClipboardBanner()
    }

    private fun setupTopBar() {
        binding.btnMenu.setOnClickListener {
            binding.drawerLayout.openDrawer(GravityCompat.START)
        }

        binding.btnClearFinished.setOnClickListener {
            DownloadForegroundService.clearInactiveTasks()
        }

        binding.tvWatermarkWebsite.setOnClickListener { openExternalUrl("https://www.atulsahu.in") }
        binding.tvWatermarkGithub.setOnClickListener { openExternalUrl("https://github.com/AtulSahu778") }
    }

    private fun setupDropZoneAndPreview() {
        animatePeekIconsEntrance()

        binding.dropZoneBox.setOnClickListener {
            val clipUrl = readClipboardUrl()
            if (clipUrl != null) {
                inspectAndShowPreview(clipUrl)
            } else {
                showTypeUrlDialog()
            }
        }

        binding.btnTypeUrl.setOnClickListener {
            showTypeUrlDialog()
        }

        val inspectClipboardBanner = {
            val url = pendingClipboardUrl
            binding.clipboardChipCard.visibility = View.GONE
            if (url != null) {
                dismissedClipboardUrl = url
                inspectAndShowPreview(url)
            }
        }
        binding.clipboardChipCard.setOnClickListener { inspectClipboardBanner() }
        binding.btnClipboardInspect.setOnClickListener { inspectClipboardBanner() }
        binding.btnClipboardDismiss.setOnClickListener {
            dismissedClipboardUrl = pendingClipboardUrl
            binding.clipboardChipCard.visibility = View.GONE
        }

        binding.dropZoneBox.setOnDragListener { v, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> {
                    event.clipDescription?.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) == true ||
                        event.clipDescription?.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML) == true
                }
                DragEvent.ACTION_DRAG_ENTERED -> {
                    v.animate().scaleX(1.02f).scaleY(1.02f).setDuration(120).start()
                    setPeekDragState(active = true)
                    true
                }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    setPeekDragState(active = false)
                    true
                }
                DragEvent.ACTION_DROP -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    setPeekDragState(active = false)
                    val clip = event.clipData
                    val droppedText = if (clip != null && clip.itemCount > 0) {
                        clip.getItemAt(0).coerceToText(this)?.toString()
                    } else null
                    val url = UrlExtractor.extractFirstUrl(droppedText)
                    if (url != null) {
                        inspectAndShowPreview(url)
                        true
                    } else {
                        Toast.makeText(this, "No valid link found in dropped text", Toast.LENGTH_SHORT).show()
                        false
                    }
                }
                else -> true
            }
        }

        binding.btnPreviewCancelFetch.setOnClickListener { dismissPreview() }
        binding.btnPreviewErrorClose.setOnClickListener { dismissPreview() }
        binding.btnPreviewClose.setOnClickListener { dismissPreview() }
    }

    private fun dismissPreview() {
        previewJob?.cancel()
        binding.previewResultsCard.visibility = View.GONE
        highlightPeekPlatform(null)
        updateHomeSectionVisibility()
    }

    private fun showTypeUrlDialog() {
        val input = EditText(this).apply {
            hint = "https://..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            setPadding(48, 32, 48, 32)
        }
        AlertDialog.Builder(this)
            .setTitle("Enter or paste link")
            .setView(input)
            .setPositiveButton("Fetch") { _, _ ->
                val url = UrlExtractor.extractFirstUrl(input.text?.toString())
                if (url != null) {
                    inspectAndShowPreview(url)
                } else {
                    Toast.makeText(this, "Paste a valid http/https link", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun inspectAndShowPreview(url: String) {
        previewJob?.cancel()
        dismissedClipboardUrl = url
        binding.clipboardChipCard.visibility = View.GONE
        customPreviewTitle = null
        highlightPeekPlatform(url)
        binding.previewResultsCard.visibility = View.VISIBLE
        binding.previewLoadingRow.visibility = View.VISIBLE
        binding.tvPreviewFetchingUrl.text = UrlExtractor.formatShortUrl(url, 56)
        binding.previewErrorRow.visibility = View.GONE
        binding.previewContentGroup.visibility = View.GONE
        updateHomeSectionVisibility()
        binding.homeScroll.post {
            binding.homeScroll.smoothScrollTo(0, 0)
        }

        previewJob = lifecycleScope.launch {
            val result = runCatching {
                DownloadEngine.fetchMediaPreview(applicationContext, url, prefs.cookiesFilePath)
            }
            result.onSuccess { preview ->
                renderPreview(preview)
            }.onFailure { err ->
                binding.previewLoadingRow.visibility = View.GONE
                binding.previewErrorRow.visibility = View.VISIBLE
                binding.tvPreviewError.text = DownloadEngine.formatErrorMessage(err)
            }
        }
    }

    private fun renderPreview(preview: MediaPreview) {
        binding.previewLoadingRow.visibility = View.GONE
        binding.previewErrorRow.visibility = View.GONE
        binding.previewContentGroup.visibility = View.VISIBLE

        customPreviewTitle = preview.title
        binding.tvPreviewTitle.text = preview.title
        binding.tvPreviewTitle.setOnClickListener { showRenameTitleDialog() }
        binding.tvPreviewRenameHint.setOnClickListener { showRenameTitleDialog() }
        val dur = UrlExtractor.formatDuration(preview.durationSeconds)
        val alreadySaved = historyStore.findByUrl(preview.url) != null
        val playlistInfo = if (preview.playlistEntries.isNotEmpty()) "${preview.playlistEntries.size} videos" else null
        binding.tvPreviewMeta.text = listOfNotNull(
            preview.platform,
            playlistInfo,
            dur.takeIf { it.isNotBlank() },
            if (alreadySaved) "Already downloaded" else null
        ).joinToString(" • ")

        if (!preview.thumbnailUrl.isNullOrBlank()) {
            binding.ivPreviewThumb.visibility = View.VISIBLE
            lifecycleScope.launch {
                val bmp = ThumbnailLoader.load(this@MainActivity, preview.thumbnailUrl)
                if (bmp != null) binding.ivPreviewThumb.setImageBitmap(bmp)
                else binding.ivPreviewThumb.visibility = View.GONE
            }
        } else {
            binding.ivPreviewThumb.visibility = View.GONE
        }

        val isPlaylistOnly = preview.playlistEntries.isNotEmpty()
        binding.tvPreviewFormatsLabel.visibility = if (isPlaylistOnly) View.GONE else View.VISIBLE
        binding.btnSelectPlaylistVideos.visibility = if (isPlaylistOnly) View.VISIBLE else View.GONE
        binding.btnSelectPlaylistVideos.text = "Select Videos (${preview.playlistEntries.size})"
        binding.btnSelectPlaylistVideos.setOnClickListener {
            MediaBatchHelper.showPlaylistDialog(
                context = this,
                preview = preview,
                subfolder = prefs.customSubfolder,
                includeSubtitles = binding.cbIncludeSubtitles.isChecked,
                onQueued = { binding.previewResultsCard.visibility = View.GONE }
            )
        }

        val canLoadPlaylist = !isPlaylistOnly && !preview.playlistUrl.isNullOrBlank()
        binding.btnLoadPlaylist.visibility = if (canLoadPlaylist) View.VISIBLE else View.GONE
        binding.btnLoadPlaylist.setOnClickListener {
            preview.playlistUrl?.let { loadFullPlaylistPreview(it) }
        }

        val supportsSubs = isPlaylistOnly || preview.options.any { !it.isAudioOnly && !it.isImage && it.directMediaUrl == null }
        binding.cbIncludeSubtitles.visibility = if (supportsSubs) View.VISIBLE else View.GONE
        if (!supportsSubs) binding.cbIncludeSubtitles.isChecked = false

        MediaBatchHelper.renderSeparatedOptions(
            context = this,
            container = binding.previewOptionsContainer,
            options = preview.options,
            onOptionClick = { option -> enqueueOptionDownload(preview, option) }
        )
    }

    private fun loadFullPlaylistPreview(playlistUrl: String) {
        previewJob?.cancel()
        binding.previewLoadingRow.visibility = View.VISIBLE
        binding.tvPreviewFetchingUrl.text = UrlExtractor.formatShortUrl(playlistUrl, 56)
        binding.previewErrorRow.visibility = View.GONE
        binding.previewContentGroup.visibility = View.GONE
        previewJob = lifecycleScope.launch {
            runCatching {
                DownloadEngine.fetchPlaylistPreview(applicationContext, playlistUrl, prefs.cookiesFilePath)
            }.onSuccess { playlistPreview ->
                renderPreview(playlistPreview)
            }.onFailure { err ->
                binding.previewLoadingRow.visibility = View.GONE
                binding.previewErrorRow.visibility = View.VISIBLE
                binding.tvPreviewError.text = DownloadEngine.formatErrorMessage(err)
            }
        }
    }

    private fun showRenameTitleDialog() {
        val current = customPreviewTitle ?: binding.tvPreviewTitle.text?.toString().orEmpty()
        val input = EditText(this).apply {
            setText(current)
            setSelection(current.length)
            setPadding(48, 32, 48, 32)
        }
        AlertDialog.Builder(this)
            .setTitle("Rename file")
            .setView(input)
            .setPositiveButton("Apply") { _, _ ->
                val updated = input.text?.toString()?.trim().orEmpty()
                if (updated.isNotBlank()) {
                    customPreviewTitle = updated
                    binding.tvPreviewTitle.text = updated
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refreshClipboardBanner() {
        if (!prefs.isClipboardAutoDetect || binding.previewResultsCard.visibility == View.VISIBLE) {
            binding.clipboardChipCard.visibility = View.GONE
            return
        }
        val clipUrl = readClipboardUrl()
        if (clipUrl != null && clipUrl != dismissedClipboardUrl) {
            pendingClipboardUrl = clipUrl
            binding.tvClipboardBannerUrl.text = UrlExtractor.formatShortUrl(clipUrl, 48)
            binding.clipboardChipCard.visibility = View.VISIBLE
        } else {
            binding.clipboardChipCard.visibility = View.GONE
        }
    }

    private fun enqueueOptionDownload(preview: MediaPreview, option: DownloadOption) {
        val finalTitle = customPreviewTitle?.takeIf { it.isNotBlank() } ?: preview.title
        val includeSubs = binding.cbIncludeSubtitles.isChecked && !option.isAudioOnly && !option.isImage
        DuplicateCheckHelper.confirmIfDuplicate(
            context = this,
            historyStore = historyStore,
            url = preview.url,
            onProceed = {
                binding.previewResultsCard.visibility = View.GONE
                highlightPeekPlatform(null)
                MediaBatchHelper.enqueueOptionOrBatch(
                    context = this,
                    preview = preview,
                    option = option,
                    finalTitle = finalTitle,
                    defaultPreset = prefs.defaultPreset,
                    subfolder = prefs.customSubfolder,
                    includeSubtitles = includeSubs
                )
            }
        )
    }

    private data class PeekIconSpec(
        val key: String,
        val view: View,
        val baseTxDp: Float,
        val baseTyDp: Float,
        val baseRot: Float,
        val baseAlpha: Float,
        val outwardDxDp: Float,
        val outwardDyDp: Float
    )

    private fun peekIconSpecs(): List<PeekIconSpec> = listOf(
        PeekIconSpec("youtube", binding.ivPeekYoutube, -86f, -24f, -14f, 0.94f, -3f, -5f),
        PeekIconSpec("instagram", binding.ivPeekInstagram, -30f, -29f, -5f, 0.94f, -1f, -5f),
        PeekIconSpec("x", binding.ivPeekX, 30f, -27f, 6f, 0.92f, 1f, -5f),
        PeekIconSpec("threads", binding.ivPeekThreads, 86f, -28f, 14f, 0.92f, 3f, -5f)
    )

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    private fun animatePeekIconsEntrance() {
        val interp = OvershootInterpolator(1.35f)
        peekIconSpecs().forEachIndexed { idx, spec ->
            spec.view.alpha = 0f
            spec.view.scaleX = 0.78f
            spec.view.scaleY = 0.78f
            spec.view.translationX = dp(spec.baseTxDp - spec.outwardDxDp * 1.4f)
            spec.view.translationY = dp(spec.baseTyDp - spec.outwardDyDp * 1.4f)
            spec.view.animate()
                .alpha(spec.baseAlpha)
                .scaleX(1f)
                .scaleY(1f)
                .translationX(dp(spec.baseTxDp))
                .translationY(dp(spec.baseTyDp))
                .rotation(spec.baseRot)
                .setStartDelay(55L * idx)
                .setDuration(360L)
                .setInterpolator(interp)
                .start()
        }
    }

    private fun setPeekDragState(active: Boolean) {
        val factor = if (active) 1f else 0f
        val scale = if (active) 1.09f else 1f
        for (spec in peekIconSpecs()) {
            spec.view.animate()
                .translationX(dp(spec.baseTxDp + spec.outwardDxDp * factor))
                .translationY(dp(spec.baseTyDp + spec.outwardDyDp * factor))
                .scaleX(scale)
                .scaleY(scale)
                .setDuration(150L)
                .start()
        }
    }

    private fun highlightPeekPlatform(url: String?) {
        val host = url?.let { runCatching { Uri.parse(it).host?.lowercase() }.getOrNull() }.orEmpty()
        val matchedKey = when {
            host.contains("youtube.com") || host.contains("youtu.be") -> "youtube"
            host.contains("instagram.com") -> "instagram"
            host.contains("threads.net") || host.contains("threads.com") -> "threads"
            host.contains("x.com") || host.contains("twitter.com") || host.contains("t.co") -> "x"
            else -> null
        }

        for (spec in peekIconSpecs()) {
            val isMatch = matchedKey != null && spec.key == matchedKey
            val factor = when {
                matchedKey == null -> 0f
                isMatch -> 1.15f
                else -> -0.45f
            }
            val targetScale = when {
                matchedKey == null -> 1f
                isMatch -> 1.14f
                else -> 0.92f
            }
            val targetAlpha = when {
                matchedKey == null -> spec.baseAlpha
                isMatch -> 1f
                else -> 0.48f
            }
            spec.view.animate()
                .translationX(dp(spec.baseTxDp + spec.outwardDxDp * factor))
                .translationY(dp(spec.baseTyDp + spec.outwardDyDp * factor))
                .scaleX(targetScale)
                .scaleY(targetScale)
                .alpha(targetAlpha)
                .setDuration(220L)
                .start()
        }
    }

    private fun setupFeedRecycler() {
        feedAdapter = DownloadFeedAdapter(
            uiScope = lifecycleScope,
            onCancelTask = { task -> DownloadForegroundService.cancelTask(this, task.id) },
            onOpen = { task -> openMedia(task.outputUri, task.outputMimeType) },
            onShare = { task -> shareMedia(task.outputUri, task.outputMimeType, task.title) },
            onDelete = { task -> deleteTaskMedia(task) },
            onRetry = { task -> DownloadForegroundService.retryTask(this, task.id) },
            onDismiss = { task -> DownloadForegroundService.dismissTask(task.id) }
        )
        binding.rvDownloadFeed.layoutManager = LinearLayoutManager(this)
        binding.rvDownloadFeed.adapter = feedAdapter
    }

    private fun setupDrawer() {
        val d = binding.drawerContent
        val baseTop = d.root.paddingTop
        val baseBottom = d.root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(d.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(v.paddingLeft, baseTop + bars.top, v.paddingRight, baseBottom + bars.bottom)
            insets
        }

        d.tvDrawerEngineVersion.text = "yt-dlp engine: ${DownloadEngine.getVersionName(this)}"
        d.tvDrawerAppVersion.text = "Snatch v${BuildConfig.VERSION_NAME}"
        AppUpdateUiHelper.checkSilently(lifecycleScope, d.tvDrawerUpdateBadge, d.btnDrawerCheckAppUpdate)

        d.btnDrawerCheckAppUpdate.setOnClickListener {
            AppUpdateUiHelper.openUpdatesDialog(this, lifecycleScope, expandPrevious = false)
        }
        d.btnDrawerAllVersions.setOnClickListener {
            AppUpdateUiHelper.openUpdatesDialog(this, lifecycleScope, expandPrevious = true)
        }
        d.switchDrawerInstantShare.isChecked = prefs.isInstantShareMode
        d.switchDrawerClipboardDetect.isChecked = prefs.isClipboardAutoDetect
        d.switchDrawerWifiOnly.isChecked = prefs.isWifiOnly
        d.btnDrawerClearCookies.visibility = if (prefs.cookiesFilePath != null) View.VISIBLE else View.GONE

        d.btnDrawerUpdateEngine.setOnClickListener { runNightlyUpdate() }

        d.switchDrawerInstantShare.setOnCheckedChangeListener { _, isChecked ->
            prefs.isInstantShareMode = isChecked
        }

        d.switchDrawerClipboardDetect.setOnCheckedChangeListener { _, isChecked ->
            prefs.isClipboardAutoDetect = isChecked
            refreshClipboardBanner()
        }

        d.switchDrawerWifiOnly.setOnCheckedChangeListener { _, isChecked ->
            prefs.isWifiOnly = isChecked
        }

        d.btnDrawerImportCookies.setOnClickListener {
            cookiesPickerLauncher.launch(arrayOf("text/plain", "*/*"))
        }

        d.btnDrawerClearCookies.setOnClickListener {
            prefs.cookiesFilePath?.let { runCatching { File(it).delete() } }
            prefs.cookiesFilePath = null
            d.btnDrawerClearCookies.visibility = View.GONE
            Toast.makeText(this, "Cookies cleared", Toast.LENGTH_SHORT).show()
        }

        updateSubfolderButtonLabel()
        d.btnDrawerSubfolder.setOnClickListener { showSubfolderDialog() }

        updateFolderButtons()
        d.btnDrawerSaveFolder.setOnClickListener {
            folderPickerLauncher.launch(null)
        }
        d.btnDrawerResetFolder.setOnClickListener {
            prefs.customTreeUri = null
            prefs.customTreeLabel = null
            updateFolderButtons()
            Toast.makeText(this, "Reset to Downloads/Snatch", Toast.LENGTH_SHORT).show()
        }

        d.btnDrawerClearHistory.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Clear download history?")
                .setMessage("This removes history entries from the drawer (saved files stay on your device).")
                .setPositiveButton("Clear") { _, _ -> historyStore.clear() }
                .setNegativeButton("Cancel", null)
                .show()
        }

        d.etHistorySearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                historyQuery = s?.toString().orEmpty()
                renderFilteredHistory()
            }
        })

        d.chipHistoryAll.setOnClickListener {
            historyFilter = DownloadHistoryStore.HistoryFilter.ALL
            updateHistoryFilterChips()
            renderFilteredHistory()
        }
        d.chipHistoryVideo.setOnClickListener {
            historyFilter = DownloadHistoryStore.HistoryFilter.VIDEO
            updateHistoryFilterChips()
            renderFilteredHistory()
        }
        d.chipHistoryAudio.setOnClickListener {
            historyFilter = DownloadHistoryStore.HistoryFilter.AUDIO
            updateHistoryFilterChips()
            renderFilteredHistory()
        }
        updateHistoryFilterChips()

        historyAdapter = HistoryAdapter(
            onOpen = { item -> openMedia(item.uriString, item.mimeType) },
            onDelete = { item -> deleteHistoryItem(item) }
        )
        d.rvHistory.layoutManager = LinearLayoutManager(this)
        d.rvHistory.adapter = historyAdapter

        d.tvDrawerWebsite.setOnClickListener { openExternalUrl("https://www.atulsahu.in") }
        d.tvDrawerGithub.setOnClickListener { openExternalUrl("https://github.com/AtulSahu778") }
    }

    private fun openExternalUrl(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    DownloadEngine.isReady.collect { ready ->
                        binding.engineReadyDot.animate()
                            .alpha(if (ready) 1f else 0.3f)
                            .setDuration(250)
                            .start()
                        if (ready) {
                            binding.drawerContent.tvDrawerEngineVersion.text =
                                "yt-dlp engine: ${DownloadEngine.getVersionName(this@MainActivity)}"
                        }
                    }
                }

                launch {
                    DownloadForegroundService.tasks.collect { list ->
                        feedAdapter.submitList(list.asReversed())
                        hasAnyTasks = list.isNotEmpty()
                        hasActiveRunningTask = list.any {
                            it.stage == TaskStage.FETCHING ||
                                it.stage == TaskStage.DOWNLOADING_VIDEO ||
                                it.stage == TaskStage.DOWNLOADING_AUDIO ||
                                it.stage == TaskStage.MUXING ||
                                it.stage == TaskStage.SAVING
                        }
                        updateHomeSectionVisibility()
                        updateMintGlow(hasActiveRunningTask)
                    }
                }

                launch {
                    historyStore.items.collect { items ->
                        allHistoryItems = items
                        binding.drawerContent.btnDrawerClearHistory.visibility =
                            if (items.isEmpty()) View.GONE else View.VISIBLE
                        renderFilteredHistory()
                    }
                }
            }
        }
    }

    private fun updateHomeSectionVisibility() {
        binding.downloadsSection.visibility = if (hasAnyTasks) View.VISIBLE else View.GONE
    }

    private fun updateMintGlow(active: Boolean) {
        if (isMintGlowActive == active) return
        isMintGlowActive = active
        binding.bgActiveGlow.animate()
            .alpha(if (active) 1f else 0f)
            .setDuration(350)
            .start()
    }

    private fun readClipboardUrl(): String? {
        val cm = getSystemService(ClipboardManager::class.java) ?: return null
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        val text = clip.getItemAt(0).coerceToText(this)
        return UrlExtractor.extractFirstUrl(text)
    }

    private fun runNightlyUpdate() {
        val btn = binding.drawerContent.btnDrawerUpdateEngine
        btn.isEnabled = false
        btn.text = "Updating…"
        lifecycleScope.launch {
            val result = runCatching { DownloadEngine.updateNightly(applicationContext) }
            btn.isEnabled = true
            btn.text = getString(R.string.update_engine_nightly)
            result.onSuccess { status ->
                val ver = DownloadEngine.getVersionName(this@MainActivity)
                binding.drawerContent.tvDrawerEngineVersion.text = "yt-dlp engine: $ver"
                val msg = when (status) {
                    YoutubeDL.UpdateStatus.DONE -> "Engine updated to $ver"
                    YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "Engine already up to date ($ver)"
                    null -> "Update check finished ($ver)"
                }
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(this@MainActivity, "Update failed: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun importCookiesUri(uri: Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            val dest = File(filesDir, "cookies.txt")
            val ok = runCatching {
                contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { out -> input.copyTo(out) }
                } ?: throw IllegalStateException("Cannot read selected file")
                true
            }.getOrDefault(false)

            withContext(Dispatchers.Main) {
                if (ok) {
                    prefs.cookiesFilePath = dest.absolutePath
                    binding.drawerContent.btnDrawerClearCookies.visibility = View.VISIBLE
                    Toast.makeText(this@MainActivity, "cookies.txt imported", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@MainActivity, "Failed to import cookies.txt", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun updateSubfolderButtonLabel() {
        binding.drawerContent.btnDrawerSubfolder.text =
            prefs.customSubfolder?.let { "Subfolder: $it" } ?: "Set save subfolder"
    }

    private fun updateFolderButtons() {
        val label = prefs.customTreeLabel
        binding.drawerContent.btnDrawerSaveFolder.text = if (label != null) {
            "Folder: $label"
        } else {
            "Folder: Default (Downloads/Snatch)"
        }
        binding.drawerContent.btnDrawerResetFolder.visibility =
            if (prefs.customTreeUri != null) View.VISIBLE else View.GONE
    }

    private fun saveCustomFolderUri(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { contentResolver.takePersistableUriPermission(uri, flags) }
        val seg = uri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')?.ifBlank { null }
        prefs.customTreeUri = uri.toString()
        prefs.customTreeLabel = seg ?: "Custom folder"
        updateFolderButtons()
        Toast.makeText(this, "Save folder updated", Toast.LENGTH_SHORT).show()
    }

    private fun updateHistoryFilterChips() {
        val d = binding.drawerContent
        val chips = listOf(
            d.chipHistoryAll to DownloadHistoryStore.HistoryFilter.ALL,
            d.chipHistoryVideo to DownloadHistoryStore.HistoryFilter.VIDEO,
            d.chipHistoryAudio to DownloadHistoryStore.HistoryFilter.AUDIO
        )
        val blue = ContextCompat.getColor(this, R.color.accent_blue_dot)
        val secondary = ContextCompat.getColor(this, R.color.text_secondary)
        for ((chip, kind) in chips) {
            val active = historyFilter == kind
            chip.setBackgroundResource(if (active) R.drawable.bg_chip_blue else R.drawable.bg_chip_gray)
            chip.setTextColor(if (active) blue else secondary)
            chip.setTypeface(null, if (active) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
    }

    private fun renderFilteredHistory() {
        val filtered = DownloadHistoryStore.filterItems(allHistoryItems, historyQuery, historyFilter)
        historyAdapter.submitList(filtered)
        val tvEmpty = binding.drawerContent.tvNoHistory
        if (filtered.isEmpty()) {
            tvEmpty.visibility = View.VISIBLE
            tvEmpty.text = if (allHistoryItems.isEmpty()) {
                getString(R.string.no_history)
            } else {
                getString(R.string.no_matching_history)
            }
        } else {
            tvEmpty.visibility = View.GONE
        }
    }

    private fun showSubfolderDialog() {
        val input = EditText(this).apply {
            hint = "e.g. Reels or Music (leave empty for default)"
            setText(prefs.customSubfolder.orEmpty())
            setPadding(48, 32, 48, 32)
        }
        AlertDialog.Builder(this)
            .setTitle("Download Subfolder")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                prefs.customSubfolder = input.text?.toString()?.trim()
                updateSubfolderButtonLabel()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openMedia(uriString: String?, mimeType: String) {
        DuplicateCheckHelper.openMedia(this, uriString, mimeType)
    }

    private fun shareMedia(uriString: String?, mimeType: String, title: String) {
        if (uriString.isNullOrBlank()) return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, Uri.parse(uriString))
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share media"))
    }

    private fun deleteTaskMedia(task: DownloadTaskUi) {
        val uri = task.outputUri ?: return
        StorageSaver.deleteSavedMedia(this, uri, task.outputFilePath)
        historyStore.remove(task.id)
        DownloadForegroundService.dismissTask(task.id)
        Toast.makeText(this, "Deleted", Toast.LENGTH_SHORT).show()
    }

    private fun deleteHistoryItem(item: HistoryItem) {
        StorageSaver.deleteSavedMedia(this, item.uriString, item.filePath)
        historyStore.remove(item.id)
    }
}
