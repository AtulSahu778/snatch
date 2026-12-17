# Batch 3 — Multi-Item & Subtitles Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add Instagram/social carousel & photo downloads, YouTube playlist batch selection, and optional `.srt`/`.vtt` subtitle saving.

**Architecture:** Extend `DownloadModels` with `isImage`, `batchItems`, `PlaylistEntry`, and `includeSubtitles`; upgrade `InstagramFallback` to parse sidecar/carousel photos and videos; add `fetchPlaylistEntries` and `downloadAndSaveSubtitles` in `DownloadEngine`; wire batch queueing, playlist picker dialog, and subtitle checkbox in `MainActivity` and `ShareActivity`.

**Tech Stack:** Kotlin Coroutines, `org.json`, `youtubedl-android`, `StorageSaver`, Material 3, JUnit4.

**Spec:** `docs/superpowers/specs/2026-12-17-batch3-media-extensions-design.md`

---

### Task 1: Models & URL Helpers
- Modify `DownloadModels.kt`, `UrlExtractor.kt`, `DownloadForegroundService.kt`.

### Task 2: Carousel & Photo Extraction (`InstagramFallback` + `DownloadEngine`)
- Modify `InstagramFallback.kt`, `DownloadEngine.kt`.
- Add unit tests in `InstagramFallbackTest.kt` for multi-slide carousel & single photo parsing.

### Task 3: Playlist Extraction & Subtitles in `DownloadEngine`
- Add `fetchPlaylistEntries`, `parsePlaylistEntriesJson`, and `downloadAndSaveSubtitles` in `DownloadEngine.kt`.
- Add unit tests in `DownloadEngineTest.kt` for playlist JSON parsing and image MIME types.

### Task 4: UI Wiring (`activity_main.xml`, `MainActivity.kt`, `ShareActivity.kt`)
- Add `cbIncludeSubtitles` and `btnLoadPlaylist` in `activity_main.xml`.
- Handle `option.batchItems`, `preview.playlistEntries`, and `includeSubtitles` in `MainActivity.kt` & `ShareActivity.kt`.

### Task 5: Verify Tests, Build, and Update Connected Device
- Run `.\gradlew.bat testDebugUnitTest assembleDebug`, install on `WSEMZLGUTKAYDIKJ`, and launch `MainActivity`.
