package com.linkgrabber.app.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.linkgrabber.app.data.HistoryItem
import com.linkgrabber.app.databinding.ItemHistoryBinding
import com.linkgrabber.app.engine.UrlExtractor

class HistoryAdapter(
    private val onOpen: (HistoryItem) -> Unit,
    private val onDelete: (HistoryItem) -> Unit
) : ListAdapter<HistoryItem, HistoryAdapter.VH>(DIFF) {

    inner class VH(val binding: ItemHistoryBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemHistoryBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position)
        with(holder.binding) {
            tvHistoryTitle.text = item.title
            val sizeStr = if (item.sizeBytes > 0) " • ${UrlExtractor.formatBytes(item.sizeBytes)}" else ""
            tvHistoryMeta.text = "${item.platform} • ${item.formatBadge}$sizeStr"
            root.setOnClickListener { onOpen(item) }
            btnDeleteHistory.setOnClickListener { onDelete(item) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<HistoryItem>() {
            override fun areItemsTheSame(oldItem: HistoryItem, newItem: HistoryItem) = oldItem.id == newItem.id
            override fun areContentsTheSame(oldItem: HistoryItem, newItem: HistoryItem) = oldItem == newItem
        }
    }
}
