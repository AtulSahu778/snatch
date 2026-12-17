# Batch 3 — Multi-Item & Subtitles Design

## Intent & Why
Expand Snatch beyond single-video downloads so users can grab Instagram/social photo & carousel posts, batch-download YouTube playlists, and optionally save `.srt`/`.vtt` subtitles alongside videos.

## Goals, Non-Goals, Anti-Goals
- **Goals:**
  - **Carousel & Photo Support:** Upgrade `InstagramFallback` to extract photo posts and all slides in `edge_sidecar_to_children` / `carousel_media`, exposing `"Download All (N items)"` + per-slide options; add image MIME/download handling in `DownloadEngine`.
  - **YouTube Playlist Batching:** Detect playlist URLs via `UrlExtractor.isPlaylistUrl`, fetch entries via `yt-dlp --flat-playlist --dump-single-json`, and provide a multi-select playlist picker + quality choice (`Best MP4`, `720p Fast`, `Audio M4A`) that queues all selected videos.
  - **Subtitles Toggle:** Add an `"Also save subtitles (.srt/.vtt)"` checkbox on the preview card and best-effort English subtitle extraction (`--skip-download --write-subs --write-auto-subs --sub-langs en.*,en --sub-format srt/vtt/best`) saved via `StorageSaver`.
- **Non-Goals:** Built-in video player/trimmer or GitHub OTA updates (Batch 4).
- **Anti-Goals:** Slowing down single `watch?v=` links with unnecessary playlist dumps, or failing a video download when a video has no captions.

## Design Decisions
1. **Models (`DownloadModels.kt`):**
   - `DownloadOption`: add `isImage: Boolean = false` and `batchItems: List<DownloadOption> = emptyList()`.
   - `PlaylistEntry(val title: String, val url: String, val durationSeconds: Int)`.
   - `MediaPreview`: add `playlistEntries: List<PlaylistEntry> = emptyList()` and `playlistUrl: String? = null`.
   - `DownloadTaskUi`: add `includeSubtitles: Boolean = false`.
2. **Carousel & Photos (`InstagramFallback.kt`, `DownloadEngine.kt`):**
   - `InstagramFallback.parseEmbedSlides(...)` returns all slides (`isVideo`, `mediaUrl`, `thumbUrl`, `width`, `height`). When >1 slide, builds a `"Download All (N items)"` `batchItems` option plus per-slide options. When 1 photo slide, builds `"Photo JPG"`.
   - `DownloadEngine.executeDownload` handles `explicitOption.isImage` via `downloadDirectUrl` -> `StorageSaver.saveToDownloads(..., mimeType = mimeTypeForExtension(ext, ...))`.
3. **Playlists (`UrlExtractor.kt`, `DownloadEngine.kt`, `MainActivity.kt`, `ShareActivity.kt`):**
   - Pure playlist URLs (`/playlist?list=`) fetch `playlistEntries` directly; `watch?v=...&list=...` loads the video immediately and shows a `"Load full playlist"` action.
   - Multi-select `AlertDialog` lets user toggle videos + pick quality and enqueues each into `DownloadForegroundService`.
4. **Subtitles (`activity_main.xml`, `MainActivity.kt`, `DownloadForegroundService.kt`, `DownloadEngine.kt`):**
   - Best-effort `downloadAndSaveSubtitles(...)` runs after muxing/downloading video when `includeSubtitles == true`.
