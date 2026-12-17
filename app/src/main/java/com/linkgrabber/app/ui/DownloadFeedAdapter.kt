package com.linkgrabber.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.linkgrabber.app.R
import com.linkgrabber.app.data.DownloadTaskUi
import com.linkgrabber.app.data.TaskStage
import com.linkgrabber.app.databinding.ItemDownloadCardBinding
import com.linkgrabber.app.engine.ThumbnailLoader
import com.linkgrabber.app.engine.UrlExtractor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Adapter for the clean Home Downloads list (full-width cards with progress, cancel, and actions).
 */
class DownloadFeedAdapter(
    private val uiScope: CoroutineScope,
    private val onCancelTask: (DownloadTaskUi) -> Unit,
    private val onOpen: (DownloadTaskUi) -> Unit,
    private val onShare: (DownloadTaskUi) -> Unit,
    private val onDelete: (DownloadTaskUi) -> Unit,
    private val onRetry: (DownloadTaskUi) -> Unit,
    private val onDismiss: (DownloadTaskUi) -> Unit
) : ListAdapter<DownloadTaskUi, DownloadFeedAdapter.VH>(DIFF) {

    inner class VH(val binding: ItemDownloadCardBinding) : RecyclerView.ViewHolder(binding.root) {
        var thumbJob: Job? = null
        var loadedThumbUrl: String? = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemDownloadCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position)
        val b = holder.binding

        b.tvCardTitle.text = item.title.ifBlank { "${item.platform} • ${item.selectedOption?.label ?: item.preset.label}" }
        val durationText = UrlExtractor.formatDuration(item.durationSeconds)
        val sizeText = if (item.fileSizeBytes > 0) UrlExtractor.formatBytes(item.fileSizeBytes) else ""
        val formatLabel = item.selectedOption?.label ?: item.preset.label
        val metaParts = listOfNotNull(
            item.platform,
            formatLabel,
            durationText.takeIf { it.isNotBlank() },
            sizeText.takeIf { it.isNotBlank() },
            item.shortUrl.takeIf { item.title.isBlank() }
        )
        b.tvCardMeta.text = metaParts.joinToString(" • ")

        if (!item.thumbnailUrl.isNullOrBlank()) {
            b.ivCardThumb.visibility = View.VISIBLE
            if (holder.loadedThumbUrl != item.thumbnailUrl) {
                holder.loadedThumbUrl = item.thumbnailUrl
                holder.thumbJob?.cancel()
                holder.thumbJob = uiScope.launch {
                    val bmp = ThumbnailLoader.load(b.root.context, item.thumbnailUrl)
                    if (bmp != null) {
                        b.ivCardThumb.setImageBitmap(bmp)
                    } else {
                        b.ivCardThumb.visibility = View.GONE
                    }
                }
            }
        } else {
            b.ivCardThumb.visibility = View.GONE
        }

        val etaPart = if (item.etaSeconds > 0 && item.stage != TaskStage.COMPLETED) " • ${item.etaSeconds}s left" else ""
        b.tvCardStage.text = if (item.stage == TaskStage.FAILED && !item.errorMessage.isNullOrBlank()) {
            item.errorMessage
        } else {
            "${item.stageMessage}$etaPart"
        }

        val isCancellable = item.stage == TaskStage.QUEUED ||
            item.stage == TaskStage.FETCHING ||
            item.stage == TaskStage.DOWNLOADING_VIDEO ||
            item.stage == TaskStage.DOWNLOADING_AUDIO ||
            item.stage == TaskStage.MUXING ||
            item.stage == TaskStage.SAVING
        val stageColorRes = when {
            item.stage == TaskStage.FAILED -> R.color.accent_error
            item.stage == TaskStage.COMPLETED -> R.color.accent_mint_text
            isCancellable -> R.color.accent_blue_dot
            else -> R.color.text_secondary
        }
        b.tvCardStage.setTextColor(ContextCompat.getColor(b.root.context, stageColorRes))
        b.btnTaskCancel.visibility = if (isCancellable) View.VISIBLE else View.GONE
        b.btnTaskCancel.setOnClickListener { onCancelTask(item) }

        b.progressBar.visibility = if (isCancellable) View.VISIBLE else View.GONE
        if (isCancellable) {
            b.progressBar.isIndeterminate = item.progressPercent <= 0 ||
                item.stage == TaskStage.FETCHING ||
                item.stage == TaskStage.MUXING ||
                item.stage == TaskStage.QUEUED
            if (!b.progressBar.isIndeterminate) {
                b.progressBar.setProgressCompat(item.progressPercent, true)
                b.tvCardPercent.visibility = View.VISIBLE
                b.tvCardPercent.text = "${item.progressPercent}%"
            } else {
                b.tvCardPercent.visibility = View.GONE
            }
        } else {
            b.tvCardPercent.visibility = View.GONE
        }

        b.completedActionsRow.visibility = if (item.stage == TaskStage.COMPLETED) View.VISIBLE else View.GONE
        b.errorActionsRow.visibility = if (item.stage == TaskStage.FAILED || item.stage == TaskStage.CANCELLED) View.VISIBLE else View.GONE

        b.btnActionOpen.setOnClickListener { onOpen(item) }
        b.btnActionShare.setOnClickListener { onShare(item) }
        b.btnActionDelete.setOnClickListener { onDelete(item) }
        b.btnActionRetry.setOnClickListener { onRetry(item) }
        b.btnActionDismiss.setOnClickListener { onDismiss(item) }
    }

    override fun onViewRecycled(holder: VH) {
        holder.thumbJob?.cancel()
        super.onViewRecycled(holder)
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<DownloadTaskUi>() {
            override fun areItemsTheSame(oldItem: DownloadTaskUi, newItem: DownloadTaskUi) = oldItem.id == newItem.id
            override fun areContentsTheSame(oldItem: DownloadTaskUi, newItem: DownloadTaskUi) = oldItem == newItem
        }
    }
}
