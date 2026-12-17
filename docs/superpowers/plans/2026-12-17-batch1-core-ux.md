# Batch 1 — Core UX & Download Consistency Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Unify `ShareActivity` with live quality/size options, add duplicate link detection, display live speed & byte progress on active downloads, and support tap-to-rename + clipboard auto-detect.

**Architecture:** Persist `sourceUrl` on `HistoryItem` for duplicate lookups in `DownloadHistoryStore`; enrich `DownloadEngine` progress strings with parsed `yt-dlp` speed/total and direct HTTP stream metrics; replace static pills in `ShareActivity` with `ItemFormatOptionBinding` rows; add `tvPreviewTitle` rename dialog, duplicate alert, and `onResume` clipboard banner in `MainActivity`.

**Tech Stack:** Android Views, ViewBinding, Material Components 3, Kotlin Coroutines, `org.json.JSONArray/JSONObject`, JUnit4.

**Spec:** `docs/superpowers/specs/2026-12-17-batch1-core-ux-design.md`

---

### Task 1: History `sourceUrl` + Duplicate Lookup + Clipboard Auto-Detect Preference
**Files:**
- Modify: `app/src/main/java/com/linkgrabber/app/data/DownloadModels.kt`
- Modify: `app/src/main/java/com/linkgrabber/app/data/DownloadHistoryStore.kt`
- Modify: `app/src/main/java/com/linkgrabber/app/data/AppPreferences.kt`
- Modify: `app/src/main/java/com/linkgrabber/app/service/DownloadForegroundService.kt`
- Test: `app/src/test/java/com/linkgrabber/app/data/DownloadHistoryStoreTest.kt` (or `UrlExtractorTest` / `DownloadEngineTest`)

- [ ] Add `val sourceUrl: String? = null` to `HistoryItem`, persist `"sourceUrl"` in `DownloadHistoryStore`, and add `findByUrl(url: String): HistoryItem?` (normalizing trailing slashes/whitespace).
- [ ] Populate `sourceUrl = initialTask.url` when saving `HistoryItem` in `DownloadForegroundService`.
- [ ] Add `isClipboardAutoDetect` (`Boolean`, default `true`) in `AppPreferences`.

### Task 2: Live Download Speed & Byte Progress in `DownloadEngine`
**Files:**
- Modify: `app/src/main/java/com/linkgrabber/app/engine/DownloadEngine.kt`
- Test: `app/src/test/java/com/linkgrabber/app/engine/DownloadEngineTest.kt`

- [ ] Add `formatYtdlpProgressMessage(stageLabel: String, progress: Float, line: String): String` parsing `at <speed>` and `of <total>` from yt-dlp lines and formatting clean `MB/s` and `downloaded / total` labels.
- [ ] Compute rolling speed & `copied / total` in `downloadDirectUrl(...)` throttled cleanly (~300ms or 1%).
- [ ] Unit test `formatYtdlpProgressMessage` for standard yt-dlp lines and fallback lines.

### Task 3: Unified `ShareActivity` Quality & Exact-Size Picker
**Files:**
- Modify: `app/src/main/res/layout/activity_share.xml`
- Modify: `app/src/main/java/com/linkgrabber/app/ui/ShareActivity.kt`

- [ ] Replace the 3 static preset pills in `activity_share.xml` with `shareProgressBar`, `tvShareError`, and a scrollable `shareOptionsContainer`.
- [ ] Update `ShareActivity.kt` to check `DownloadHistoryStore.findByUrl(url)` (optional duplicate prompt or direct load), inflate `ItemFormatOptionBinding` rows for each `DownloadOption` in `MediaPreview.options`, and enqueue via `DownloadForegroundService.enqueue(..., option = option, ...)` while preserving `isInstantShareMode`.

### Task 4: Tap-to-Rename, Duplicate Warning & Clipboard Auto-Detect in `MainActivity`
**Files:**
- Modify: `app/src/main/res/values/strings.xml`
- Modify: `app/src/main/res/layout/activity_main.xml`
- Modify: `app/src/main/res/layout/drawer_history.xml`
- Modify: `app/src/main/java/com/linkgrabber/app/ui/MainActivity.kt`

- [ ] Make `tvPreviewTitle` tappable (`showRenameTitleDialog`) and pass edited `previewTitle` to `enqueueOptionDownload`.
- [ ] Check `historyStore.findByUrl(preview.url)` in `enqueueOptionDownload` and prompt *"Already downloaded"* (*Open*, *Download Again*, *Cancel*).
- [ ] Add dismissible `clipboardChipCard` above `dropZoneBox` in `activity_main.xml` + `switchDrawerClipboardDetect` in `drawer_history.xml`, checking clipboard on `MainActivity.onResume` when `prefs.isClipboardAutoDetect` is enabled.

### Task 5: Verify Tests, Build, and Update Connected Device
- [ ] Run `.\gradlew.bat testDebugUnitTest assembleDebug` and confirm all unit tests pass.
- [ ] Install on `WSEMZLGUTKAYDIKJ` and launch `com.linkgrabber.app/.ui.MainActivity`.
