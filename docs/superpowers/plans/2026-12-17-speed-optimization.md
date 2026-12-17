# Fetching & Downloading Speed Optimization Plan

**Goal:** Cut link-fetching latency and total download time by eliminating redundant `yt-dlp` extractions, parallelizing split-mux & size-probe I/O, fast-pathing Instagram, and tuning `yt-dlp` flags.

**Root Causes Identified:**
1. `executeDownload` re-runs `getVideoInfo(url)` even when `explicitOption != null`, and runs `yt-dlp` 2 more times for video + audio, causing up to 4 full extractions per download.
2. Split-mux (`video` + `audio`) downloads sequentially instead of in parallel.
3. `resolveExactSizes` repeats `HEAD` + `Range GET` for shared audio URLs and can stall preview rendering up to 5s per blocked URL.
4. `fetchMediaPreview` always runs `yt-dlp` first (5–10s timeout/wall) before `InstagramFallback` even when no cookies are imported, and `InstagramFallback` checks carousel slide sizes sequentially with 10–15s timeouts.
5. `downloadSingleStream` lacks `--concurrent-fragments 4`, `--no-check-formats`, and `--socket-timeout 10`.

---

### Task 1: Model & Helper Preparation (`DownloadModels.kt`)
- Add optional `videoDirectUrl: String? = null`, `audioDirectUrl: String? = null`, `directHeaders: Map<String, String>? = null` to `DownloadOption`.

### Task 2: Fast `InstagramFallback` (`InstagramFallback.kt`)
- Reduce HTTP timeouts (`fetchText` 4.5s/6s, `resolveRedirectUrl` 4s, `fetchContentLength` 2.5s).
- Parallelize carousel slide `fetchContentLength` calls using `Executors.newFixedThreadPool(4)`.

### Task 3: `DownloadEngine` Preview & Download Optimizations (`DownloadEngine.kt`)
- Fast-path `ensureUpdatedBundledYtdlp` using SharedPreferences version check before zip read.
- Add 5-minute TTL `previewCache` in `DownloadEngine`.
- Fast-path `InstagramFallback` in `fetchMediaPreview` and `executeDownload` when `cookiesPath.isNullOrBlank()`.
- Deduplicate `fetchContentLength` per URL in `resolveExactSizes` and wrap in `withTimeoutOrNull(2200L)`.
- Populate `videoDirectUrl`, `audioDirectUrl`, `directHeaders` in `extractDownloadOptions(info)`.
- Skip `getVideoInfo` in `executeDownload` when `explicitOption != null`, download direct stream URLs in parallel (with transparent `downloadSingleStream` fallback), parallelize yt-dlp split-mux streams (`activeProcessIds`), and add `--concurrent-fragments 4`, `--no-check-formats`, `--socket-timeout 10`, `--retries 3`, `--fragment-retries 3`.

### Task 4: Tests & Device Verification
- Add unit tests in `DownloadEngineTest.kt` verifying direct stream URL capture on `DownloadOption`.
- Run `.\gradlew.bat testDebugUnitTest assembleDebug`, install on `WSEMZLGUTKAYDIKJ`, and launch `MainActivity`.
