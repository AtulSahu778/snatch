# Batch 1 — Core UX & Download Consistency Design

## Intent & Why
Make sharing, inspecting, and monitoring downloads consistent and reliable across the entire app:
1. Align `ShareActivity` with the home screen's live quality + exact-size picker.
2. Prevent accidental duplicate downloads by checking history first.
3. Show live download speed (`MB/s`) and byte progress on active download cards.
4. Let users rename files before downloading and optionally auto-detect copied links on resume.

## Goals, Non-Goals, Anti-Goals
- **Goals:**
  - `ShareActivity` shows fetched `MediaPreview.options` (with exact sizes, resolution, fps, Recommended tag) in a scrollable list, keeping Instant Share Mode working as-is.
  - Duplicate link check against `DownloadHistoryStore` (`sourceUrl` persisted on `HistoryItem`) before starting a download, offering **Open Existing** or **Download Again**.
  - Active download cards display live speed + downloaded/total MB parsed from `yt-dlp` progress lines and `downloadDirectUrl` byte counters.
  - Editable title on the home preview card (tap title or edit icon to rename before enqueueing) and an optional **Clipboard Auto-Detect** toggle in the drawer (`AppPreferences`) that surfaces a one-tap *"Inspect copied link?"* chip on `onResume`.
- **Non-Goals:** Playlist/carousel multi-item picking (Batch 3), Dark Mode (Batch 2), OTA updates (Batch 4).
- **Anti-Goals:** Breaking `Instant Share Auto-Download` mode or failing when `HistoryItem.sourceUrl` is missing on older history entries.

## Approaches Considered
- **Unified Preview + Service Progress Enrichment (Chosen):** Reuse `DownloadEngine.fetchMediaPreview` + `ItemFormatOptionBinding` inside `ShareActivity`, add `sourceUrl` to `HistoryItem`, parse `yt-dlp` speed/size in `DownloadEngine`, and add `customTitle` / clipboard chip in `MainActivity`. Zero new dependencies, minimal layout churn.

## Design Decisions
1. **Unified `ShareActivity` (`activity_share.xml`, `ShareActivity.kt`):**
   - Replace the 3 static preset pills with a loading indicator + `previewOptionsContainer` (`LinearLayout` inside a `NestedScrollView` capped at ~320dp height) inflating `ItemFormatOptionBinding` rows.
   - Tapping a row enqueues via `DownloadForegroundService.enqueue(..., option = option, ...)` and closes `ShareActivity`.
2. **Duplicate Detection (`DownloadModels.kt`, `DownloadHistoryStore.kt`, `DownloadForegroundService.kt`, `MainActivity.kt`):**
   - Add `sourceUrl: String? = null` to `HistoryItem` (persisted in `download_history.json`) and `findByUrl(url: String): HistoryItem?` in `DownloadHistoryStore`.
   - Before `enqueueOptionDownload` in `MainActivity`, if `historyStore.findByUrl(preview.url)` matches, show an `AlertDialog` (*"Already downloaded"*) with **Open**, **Download Again**, and **Cancel**.
3. **Live Speed & Byte Progress (`DownloadEngine.kt`):**
   - Parse `yt-dlp` progress `line` (regex for `at <speed>` and `of <total>`) and compute speed/bytes in `downloadDirectUrl`, formatting `ExecutionProgress.message` cleanly (e.g., `"Downloading video 45% • 2.4 MB/s • 12.1 / 26.8 MB"`).
4. **Tap-to-Rename & Clipboard Auto-Detect (`activity_main.xml`, `drawer_history.xml`, `AppPreferences.kt`, `MainActivity.kt`):**
   - Make `tvPreviewTitle` clickable with a subtle edit hint (`"Tap title to rename"`) that opens a pre-filled `AlertDialog` updating the title passed to `enqueueOptionDownload`.
   - Add `isClipboardAutoDetect` (`AppPreferences`, default `true`) + drawer switch (`switchDrawerClipboardDetect`). On `MainActivity.onResume`, if enabled and clipboard has a new URL not yet dismissed/inspected in this session, show a dismissible `"Copied link detected • Inspect"` chip above `dropZoneBox`.
