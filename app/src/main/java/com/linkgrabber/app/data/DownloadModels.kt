package com.linkgrabber.app.data

/**
 * Top-bar / quick-action preset modes.
 */
enum class DownloadPreset(val key: String, val label: String, val subLabel: String) {
    BEST_MP4("best_mp4", "Best MP4", "1080p"),
    FAST_720("fast_720", "720p Fast", "MP4"),
    AUDIO_M4A("audio_m4a", "Audio M4A", "AAC");

    companion object {
        fun fromKey(key: String?): DownloadPreset =
            entries.firstOrNull { it.key == key } ?: BEST_MP4
    }
}

/**
 * A concrete downloadable format option extracted from yt-dlp VideoInfo.
 */
data class DownloadOption(
    val id: String,
    val label: String,
    val detail: String,
    val extension: String,
    val isAudioOnly: Boolean,
    val isSplitMux: Boolean,
    val videoFormatId: String?,
    val audioFormatId: String?,
    val fallbackSelector: String,
    val estimatedBytes: Long,
    val height: Int,
    val directMediaUrl: String? = null,
    val isSizeExact: Boolean = false,
    val isImage: Boolean = false,
    val batchItems: List<DownloadOption> = emptyList(),
    val itemTitle: String? = null,
    val videoDirectUrl: String? = null,
    val audioDirectUrl: String? = null,
    val directHeaders: Map<String, String>? = null
)

data class PlaylistEntry(
    val title: String,
    val url: String,
    val durationSeconds: Int
)

/**
 * Result of VideoInfo inspection shown in the Home screen drop-box preview or Share sheet.
 */
data class MediaPreview(
    val url: String,
    val platform: String,
    val title: String,
    val durationSeconds: Int,
    val thumbnailUrl: String?,
    val options: List<DownloadOption>,
    val playlistEntries: List<PlaylistEntry> = emptyList(),
    val playlistUrl: String? = null
)

enum class TaskStage {
    QUEUED,
    FETCHING,
    DOWNLOADING_VIDEO,
    DOWNLOADING_AUDIO,
    MUXING,
    SAVING,
    COMPLETED,
    FAILED,
    CANCELLED
}

/**
 * Live UI state for a single item in the conversational download timeline.
 */
data class DownloadTaskUi(
    val id: String,
    val url: String,
    val shortUrl: String,
    val platform: String,
    val preset: DownloadPreset,
    val selectedOption: DownloadOption? = null,
    val title: String = "",
    val durationSeconds: Int = 0,
    val thumbnailUrl: String? = null,
    val stage: TaskStage = TaskStage.QUEUED,
    val stageMessage: String = "Queued",
    val progressPercent: Int = 0,
    val etaSeconds: Long = -1L,
    val outputUri: String? = null,
    val outputFilePath: String? = null,
    val outputMimeType: String = "video/mp4",
    val fileSizeBytes: Long = 0L,
    val errorMessage: String? = null,
    val subfolder: String? = null,
    val includeSubtitles: Boolean = false
)

/**
 * Persisted record for the Download History drawer.
 */
data class HistoryItem(
    val id: String,
    val title: String,
    val platform: String,
    val formatBadge: String,
    val sizeBytes: Long,
    val uriString: String,
    val filePath: String?,
    val mimeType: String,
    val timestampMs: Long,
    val sourceUrl: String? = null
)
