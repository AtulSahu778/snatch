package com.linkgrabber.app.ui

import android.content.Context
import android.view.View
import android.widget.PopupMenu
import com.linkgrabber.app.data.DownloadPreset

/**
 * Top-bar inline dropdown selector for switching default download presets.
 */
object PresetPopupHelper {
    fun show(anchor: View, context: Context, current: DownloadPreset, onSelected: (DownloadPreset) -> Unit) {
        val popup = PopupMenu(context, anchor)
        DownloadPreset.entries.forEachIndexed { index, preset ->
            val mark = if (preset == current) "✓ " else ""
            popup.menu.add(0, index, index, "$mark${preset.label} (${preset.subLabel})")
        }
        popup.setOnMenuItemClickListener { item ->
            val chosen = DownloadPreset.entries[item.itemId]
            onSelected(chosen)
            true
        }
        popup.show()
    }
}
