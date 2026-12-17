package com.linkgrabber.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Lightweight JSON-backed download history store inside filesDir/download_history.json.
 * Avoids Room/KSP annotation overhead while keeping chronological history persistent.
 */
class DownloadHistoryStore(context: Context) {
    private val historyFile = File(context.applicationContext.filesDir, FILE_NAME)
    private val lock = Any()
    private val _items = MutableStateFlow<List<HistoryItem>>(emptyList())
    val items: StateFlow<List<HistoryItem>> = _items.asStateFlow()

    init {
        _items.value = readFromDisk()
    }

    fun add(item: HistoryItem) {
        synchronized(lock) {
            val updated = listOf(item) + _items.value.filterNot { it.id == item.id }
            val trimmed = updated.take(MAX_ITEMS)
            writeToDisk(trimmed)
            _items.value = trimmed
        }
    }

    fun remove(id: String) {
        synchronized(lock) {
            val updated = _items.value.filterNot { it.id == id }
            writeToDisk(updated)
            _items.value = updated
        }
    }

    fun clear() {
        synchronized(lock) {
            if (historyFile.exists()) historyFile.delete()
            _items.value = emptyList()
        }
    }

    fun findByUrl(url: String): HistoryItem? {
        val target = normalizeUrl(url)
        if (target.isBlank()) return null
        return _items.value.firstOrNull { item ->
            val stored = item.sourceUrl?.let(::normalizeUrl)
            stored != null && stored == target
        }
    }

    private fun readFromDisk(): List<HistoryItem> {
        if (!historyFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(historyFile.readText())
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        HistoryItem(
                            id = obj.getString("id"),
                            title = obj.getString("title"),
                            platform = obj.optString("platform", "Web"),
                            formatBadge = obj.optString("formatBadge", "MP4"),
                            sizeBytes = obj.optLong("sizeBytes", 0L),
                            uriString = obj.getString("uriString"),
                            filePath = obj.optString("filePath", "").ifBlank { null },
                            mimeType = obj.optString("mimeType", "video/mp4"),
                            timestampMs = obj.optLong("timestampMs", 0L),
                            sourceUrl = obj.optString("sourceUrl", "").ifBlank { null }
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeToDisk(list: List<HistoryItem>) {
        runCatching {
            val arr = JSONArray()
            for (item in list) {
                arr.put(
                    JSONObject().apply {
                        put("id", item.id)
                        put("title", item.title)
                        put("platform", item.platform)
                        put("formatBadge", item.formatBadge)
                        put("sizeBytes", item.sizeBytes)
                        put("uriString", item.uriString)
                        put("filePath", item.filePath ?: "")
                        put("mimeType", item.mimeType)
                        put("timestampMs", item.timestampMs)
                        put("sourceUrl", item.sourceUrl ?: "")
                    }
                )
            }
            historyFile.writeText(arr.toString())
        }
    }

    enum class HistoryFilter { ALL, VIDEO, AUDIO }

    companion object {
        private const val FILE_NAME = "download_history.json"
        private const val MAX_ITEMS = 100

        fun normalizeUrl(raw: String): String =
            raw.trim().trimEnd('/')

        fun filterItems(
            items: List<HistoryItem>,
            query: String,
            filter: HistoryFilter
        ): List<HistoryItem> {
            val q = query.trim().lowercase()
            return items.filter { item ->
                val matchesType = when (filter) {
                    HistoryFilter.ALL -> true
                    HistoryFilter.AUDIO -> item.mimeType.startsWith("audio/", ignoreCase = true)
                    HistoryFilter.VIDEO -> !item.mimeType.startsWith("audio/", ignoreCase = true)
                }
                val matchesQuery = q.isBlank() ||
                    item.title.lowercase().contains(q) ||
                    item.platform.lowercase().contains(q) ||
                    item.formatBadge.lowercase().contains(q)
                matchesType && matchesQuery
            }
        }
    }
}
