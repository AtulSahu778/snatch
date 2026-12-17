package com.linkgrabber.app.engine

import android.content.Context
import com.linkgrabber.app.data.DownloadOption
import com.linkgrabber.app.data.DownloadPreset
import com.linkgrabber.app.data.MediaPreview
import com.linkgrabber.app.data.PlaylistEntry
import com.linkgrabber.app.data.TaskStage
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * Wraps yt-dlp initialization, metadata inspection, 3-path zero-FFmpeg download + MediaMuxer
 * execution, and nightly self-updates.
 */
object DownloadEngine {
    const val BUNDLED_YTDLP_VERSION = "2026.12.12"
    private const val YTDLP_ASSET_NAME = "yt-dlp"
    private val VERSION_PY_REGEX = Regex("""__version__\s*=\s*['"]([^'"]+)['"]""")
    private val YTDLP_TOTAL_REGEX = Regex("""\bof\s+(?:~\s*)?([0-9]+(?:\.[0-9]+)?)\s*([KMGTP]?i?B)\b""", RegexOption.IGNORE_CASE)
    private val YTDLP_SPEED_REGEX = Regex("""\bat\s+([0-9]+(?:\.[0-9]+)?)\s*([KMGTP]?i?B)/s\b""", RegexOption.IGNORE_CASE)

    private val initMutex = Mutex()
    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val activeProcessIds = ConcurrentHashMap.newKeySet<String>()

    private data class CachedPreview(val preview: MediaPreview, val timestampMs: Long)
    private val previewCache = ConcurrentHashMap<String, CachedPreview>()
    private const val PREVIEW_CACHE_TTL_MS = 5 * 60 * 1000L

    suspend fun ensureInitialized(context: Context): Boolean {
        if (_isReady.value) return true
        return initMutex.withLock {
            if (_isReady.value) return@withLock true
            withContext(Dispatchers.IO) {
                runCatching {
                    val appContext = context.applicationContext
                    YoutubeDL.getInstance().init(appContext)
                    ensureUpdatedBundledYtdlp(appContext)
                    _isReady.value = true
                    true
                }.getOrDefault(false)
            }
        }
    }

    /**
     * Replaces the library's older bundled yt-dlp (e.g. 2025.11.12 which had the _urllib
     * "I/O operation on closed file" regression on HLS/m3u8 streams) with the newer asset.
     */
    private fun ensureUpdatedBundledYtdlp(appContext: Context) {
        val ytdlpBin = File(appContext.noBackupFilesDir, "youtubedl-android/yt-dlp/yt-dlp")
        val ytdlpPrefs = appContext.getSharedPreferences("youtubedl-android", Context.MODE_PRIVATE)
        val cachedVer = ytdlpPrefs.getString("dlpVersion", null)
        if (ytdlpBin.exists() && ytdlpBin.length() > 0L && !shouldUpgradeBundledYtdlp(cachedVer)) {
            return
        }
        val installedVersion = readYtdlpZipVersion(ytdlpBin)
        if (!shouldUpgradeBundledYtdlp(installedVersion)) {
            ytdlpPrefs.edit().putString("dlpVersion", installedVersion).apply()
            return
        }

        ytdlpBin.parentFile?.mkdirs()
        val tempFile = File(ytdlpBin.parentFile, "yt-dlp.tmp")
        appContext.assets.open(YTDLP_ASSET_NAME).use { input ->
            tempFile.outputStream().use { out ->
                input.copyTo(out, bufferSize = 64 * 1024)
            }
        }
        if (ytdlpBin.exists()) ytdlpBin.delete()
        if (!tempFile.renameTo(ytdlpBin)) {
            tempFile.copyTo(ytdlpBin, overwrite = true)
            tempFile.delete()
        }
        ytdlpBin.setExecutable(true, false)

        appContext.getSharedPreferences("youtubedl-android", Context.MODE_PRIVATE)
            .edit()
            .putString("dlpVersion", BUNDLED_YTDLP_VERSION)
            .putString("dlpVersionName", BUNDLED_YTDLP_VERSION)
            .apply()
    }

    private fun readYtdlpZipVersion(ytdlpBin: File): String? {
        if (!ytdlpBin.exists() || ytdlpBin.length() == 0L) return null
        return runCatching {
            ZipFile(ytdlpBin).use { zip ->
                val entry = zip.getEntry("yt_dlp/version.py") ?: return@use null
                val text = zip.getInputStream(entry).bufferedReader().use { it.readText() }
                VERSION_PY_REGEX.find(text)?.groupValues?.getOrNull(1)
            }
        }.getOrNull()
    }

    internal fun shouldUpgradeBundledYtdlp(installedVersion: String?): Boolean {
        if (installedVersion.isNullOrBlank()) return true
        return installedVersion.trim() < BUNDLED_YTDLP_VERSION
    }

    fun getVersionName(context: Context): String {
        val appContext = context.applicationContext
        val updaterVersion = runCatching {
            YoutubeDL.getInstance().versionName(appContext)
        }.getOrNull()?.takeIf { it.isNotBlank() }
        if (updaterVersion != null && !shouldUpgradeBundledYtdlp(updaterVersion)) {
            return updaterVersion
        }
        val binVersion = readYtdlpZipVersion(
            File(appContext.noBackupFilesDir, "youtubedl-android/yt-dlp/yt-dlp")
        )
        return binVersion ?: BUNDLED_YTDLP_VERSION
    }

    suspend fun updateNightly(context: Context): YoutubeDL.UpdateStatus? = withContext(Dispatchers.IO) {
        ensureInitialized(context)
        YoutubeDL.getInstance().updateYoutubeDL(context.applicationContext, YoutubeDL.UpdateChannel.NIGHTLY)
    }

    fun cancelActiveProcess() {
        val snapshot = activeProcessIds.toList()
        activeProcessIds.clear()
        snapshot.forEach { pid ->
            runCatching { YoutubeDL.getInstance().destroyProcessById(pid) }
        }
    }

    suspend fun fetchMediaPreview(
        context: Context,
        url: String,
        cookiesPath: String?
    ): MediaPreview = withContext(Dispatchers.IO) {
        val cacheKey = "$url|${cookiesPath.orEmpty()}"
        previewCache[cacheKey]?.let { cached ->
            if (System.currentTimeMillis() - cached.timestampMs <= PREVIEW_CACHE_TTL_MS) {
                return@withContext cached.preview
            }
        }

        if (UrlExtractor.isExplicitPlaylistUrl(url)) {
            ensureInitialized(context)
            return@withContext fetchPlaylistPreviewInternal(url, cookiesPath).also {
                previewCache[cacheKey] = CachedPreview(it, System.currentTimeMillis())
            }
        }

        val hasCookies = !cookiesPath.isNullOrBlank() && File(cookiesPath).exists()
        if (!hasCookies && YouTubeFallback.extractVideoId(url) != null) {
            YouTubeFallback.fetchPreview(url)?.let { yt ->
                previewCache[cacheKey] = CachedPreview(yt, System.currentTimeMillis())
                return@withContext yt
            }
        }

        if (!hasCookies && InstagramFallback.isInstagramPostUrl(url)) {
            InstagramFallback.fetchPreview(url)?.let { ig ->
                previewCache[cacheKey] = CachedPreview(ig, System.currentTimeMillis())
                return@withContext ig
            }
        }

        ensureInitialized(context)
        val cacheDir = File(context.applicationContext.cacheDir, "ytdlp_cache").apply { mkdirs() }
        val ytdlpResult = runCatching { getVideoInfo(url, cookiesPath, cacheDir) }
        val info = ytdlpResult.getOrNull()
        if (info != null) {
            val platform = UrlExtractor.detectPlatform(url)
            val title = info.title?.takeIf { it.isNotBlank() } ?: "$platform Media"
            val options = resolveExactSizes(info, extractDownloadOptions(info))
            return@withContext MediaPreview(
                url = url,
                platform = platform,
                title = title,
                durationSeconds = info.duration,
                thumbnailUrl = info.thumbnail,
                options = options,
                playlistUrl = UrlExtractor.extractPlaylistUrl(url)
            ).also {
                previewCache[cacheKey] = CachedPreview(it, System.currentTimeMillis())
            }
        }

        if (InstagramFallback.isInstagramPostUrl(url)) {
            InstagramFallback.fetchPreview(url)?.let { ig ->
                previewCache[cacheKey] = CachedPreview(ig, System.currentTimeMillis())
                return@withContext ig
            }
            throw IllegalStateException(
                "Instagram post may be private or rate-limited. Import cookies.txt from the menu drawer."
            )
        }

        throw ytdlpResult.exceptionOrNull() ?: IllegalStateException("Unable to inspect link")
    }

    suspend fun fetchPlaylistPreview(
        context: Context,
        playlistUrl: String,
        cookiesPath: String?
    ): MediaPreview = withContext(Dispatchers.IO) {
        ensureInitialized(context)
        fetchPlaylistPreviewInternal(playlistUrl, cookiesPath)
    }

    private fun fetchPlaylistPreviewInternal(playlistUrl: String, cookiesPath: String?): MediaPreview {
        val request = YoutubeDLRequest(playlistUrl).apply {
            addOption("--flat-playlist")
            addOption("--dump-single-json")
            addOption("--no-warnings")
            if (!cookiesPath.isNullOrBlank() && File(cookiesPath).exists()) {
                addOption("--cookies", cookiesPath)
            }
        }
        val response = YoutubeDL.getInstance().execute(request, null, null)
        val out = response.out?.trim().orEmpty()
        if (out.isBlank()) throw IllegalStateException("Playlist returned no metadata")
        return parsePlaylistJson(playlistUrl, out)
    }

    internal fun parsePlaylistJson(playlistUrl: String, jsonText: String): MediaPreview {
        val root = JSONObject(jsonText)
        val title = root.optString("title").takeIf { it.isNotBlank() } ?: "YouTube Playlist"
        val thumb = root.optJSONArray("thumbnails")
            ?.let { arr -> if (arr.length() > 0) arr.optJSONObject(arr.length() - 1)?.optString("url") else null }
            ?.takeIf { it.startsWith("http") }
        val entriesArr = root.optJSONArray("entries")
        val entries = mutableListOf<PlaylistEntry>()
        if (entriesArr != null) {
            for (i in 0 until entriesArr.length()) {
                val obj = entriesArr.optJSONObject(i) ?: continue
                val entryTitle = obj.optString("title").trim()
                if (entryTitle.isBlank() || entryTitle == "[Deleted video]" || entryTitle == "[Private video]") continue
                val rawUrl = obj.optString("webpage_url").ifBlank { obj.optString("url") }
                val id = obj.optString("id")
                val entryUrl = when {
                    rawUrl.startsWith("http") -> rawUrl
                    id.isNotBlank() -> "https://www.youtube.com/watch?v=$id"
                    else -> continue
                }
                val dur = obj.optDouble("duration", 0.0).toInt().coerceAtLeast(0)
                entries += PlaylistEntry(title = entryTitle, url = entryUrl, durationSeconds = dur)
            }
        }
        if (entries.isEmpty()) throw IllegalStateException("No downloadable videos found in playlist")
        return MediaPreview(
            url = playlistUrl,
            platform = UrlExtractor.detectPlatform(playlistUrl),
            title = title,
            durationSeconds = 0,
            thumbnailUrl = thumb,
            options = emptyList(),
            playlistEntries = entries,
            playlistUrl = playlistUrl
        )
    }

    private fun getVideoInfo(url: String, cookiesPath: String?, cacheDir: File? = null): VideoInfo {
        val request = YoutubeDLRequest(url).apply {
            addOption("--no-playlist")
            addOption("--no-warnings")
            addOption("--no-check-formats")
            addOption("--socket-timeout", "10")
            if (cacheDir != null) {
                addOption("--cache-dir", cacheDir.absolutePath)
            }
            if (!cookiesPath.isNullOrBlank() && File(cookiesPath).exists()) {
                addOption("--cookies", cookiesPath)
            }
        }
        return YoutubeDL.getInstance().getInfo(request)
    }

    /**
     * Builds the list of selectable resolutions/formats shown on the Home drop-box results card.
     * Enforces the zero-FFmpeg MediaMuxer strategy (H.264 + M4A up to 1080p, pre-muxed MP4 fallback).
     */
    fun extractDownloadOptions(info: VideoInfo): List<DownloadOption> {
        val formats = info.formats.orEmpty()
        val audioSelector = compareByDescending<VideoFormat> { it.manifestUrl.isNullOrBlank() }
            .thenByDescending { it.abr }
            .thenByDescending { it.tbr }
        val videoSelector = compareByDescending<VideoFormat> { it.manifestUrl.isNullOrBlank() }
            .thenByDescending { it.tbr }

        val bestM4a = formats
            .filter { f ->
                (f.vcodec == "none" || f.vcodec.isNullOrBlank()) &&
                    f.acodec?.startsWith("mp4a") == true
            }
            .maxWithOrNull(audioSelector)
            ?: formats.filter { f ->
                (f.vcodec == "none" || f.vcodec.isNullOrBlank()) &&
                    !f.acodec.isNullOrBlank() && f.acodec != "none" &&
                    f.ext == "m4a"
            }.maxWithOrNull(audioSelector)
            ?: formats.filter { f ->
                f.vcodec == "none" &&
                    f.acodec.isNullOrBlank() &&
                    (f.ext == "m4a" || f.ext == "mp4") &&
                    (f.abr > 0 || f.tbr > 0 || f.formatId?.contains("audio", ignoreCase = true) == true)
            }.maxWithOrNull(audioSelector)
            ?: formats.filter { f ->
                (f.vcodec == "none" || f.vcodec.isNullOrBlank()) &&
                    !f.acodec.isNullOrBlank() && f.acodec != "none"
            }.maxWithOrNull(audioSelector)

        val bestAudioSize = estimateFormatSize(bestM4a, info.duration)

        val preMuxedMp4s = formats.filter { f ->
            f.ext == "mp4" &&
                f.vcodec != "none" &&
                f.acodec != "none" &&
                f.height > 0 &&
                ((!f.vcodec.isNullOrBlank() && !f.acodec.isNullOrBlank()) || f.manifestUrl.isNullOrBlank())
        }

        val h264VideoOnly = formats.filter { f ->
            val qp = qualityP(f)
            f.ext == "mp4" &&
                (f.vcodec?.startsWith("avc1") == true || f.vcodec?.contains("h264", ignoreCase = true) == true) &&
                f.acodec == "none" &&
                qp in 144..2160
        }

        val heights = (preMuxedMp4s.map { qualityP(it) } + h264VideoOnly.map { qualityP(it) })
            .distinct()
            .sortedDescending()

        val result = mutableListOf<DownloadOption>()

        for (h in heights) {
            val muxed = preMuxedMp4s.filter { qualityP(it) == h }.maxWithOrNull(videoSelector)
            val splitH264 = h264VideoOnly.filter { qualityP(it) == h }.maxWithOrNull(videoSelector)
            val isRecommended = result.isEmpty()

            // Prefer pre-muxed if available at this height; otherwise use H.264 split + M4A via MediaMuxer
            if (muxed != null && (splitH264 == null || h <= 720)) {
                val est = estimateFormatSize(muxed, info.duration)
                result += DownloadOption(
                    id = "muxed_$h",
                    label = "${h}p MP4",
                    detail = buildVideoDetail(
                        isRecommended = isRecommended,
                        width = muxed.width,
                        height = muxed.height,
                        fps = muxed.fps,
                        codecLabel = "Direct MP4",
                        size = est
                    ),
                    extension = "mp4",
                    isAudioOnly = false,
                    isSplitMux = false,
                    videoFormatId = muxed.formatId,
                    audioFormatId = null,
                    fallbackSelector = "best[ext=mp4][height<=$h]/best[ext=mp4]/best",
                    estimatedBytes = est.bytes,
                    height = h,
                    isSizeExact = est.isExact,
                    videoDirectUrl = muxed.url?.takeIf { muxed.manifestUrl.isNullOrBlank() && it.startsWith("http") },
                    directHeaders = info.httpHeaders
                )
            } else if (splitH264 != null && bestM4a != null) {
                val videoEst = estimateFormatSize(splitH264, info.duration)
                val combinedBytes = if (videoEst.bytes > 0L && bestAudioSize.bytes > 0L) {
                    videoEst.bytes + bestAudioSize.bytes
                } else {
                    maxOf(videoEst.bytes, bestAudioSize.bytes)
                }
                val combinedExact = videoEst.isExact && bestAudioSize.isExact && combinedBytes > 0L
                val est = SizeEstimate(combinedBytes, combinedExact, videoEst.isStreaming || bestAudioSize.isStreaming)
                result += DownloadOption(
                    id = "split_$h",
                    label = "${h}p HD MP4",
                    detail = buildVideoDetail(
                        isRecommended = isRecommended,
                        width = splitH264.width,
                        height = splitH264.height,
                        fps = splitH264.fps,
                        codecLabel = "H.264 + AAC",
                        size = est
                    ),
                    extension = "mp4",
                    isAudioOnly = false,
                    isSplitMux = true,
                    videoFormatId = splitH264.formatId,
                    audioFormatId = bestM4a.formatId,
                    fallbackSelector = "best[ext=mp4][vcodec^=avc1]/best[ext=mp4]/best",
                    estimatedBytes = est.bytes,
                    height = h,
                    isSizeExact = est.isExact,
                    videoDirectUrl = splitH264.url?.takeIf { splitH264.manifestUrl.isNullOrBlank() && it.startsWith("http") },
                    audioDirectUrl = bestM4a.url?.takeIf { bestM4a.manifestUrl.isNullOrBlank() && it.startsWith("http") },
                    directHeaders = info.httpHeaders
                )
            } else if (muxed != null) {
                val est = estimateFormatSize(muxed, info.duration)
                result += DownloadOption(
                    id = "muxed_$h",
                    label = "${h}p MP4",
                    detail = buildVideoDetail(
                        isRecommended = isRecommended,
                        width = muxed.width,
                        height = muxed.height,
                        fps = muxed.fps,
                        codecLabel = "Direct MP4",
                        size = est
                    ),
                    extension = "mp4",
                    isAudioOnly = false,
                    isSplitMux = false,
                    videoFormatId = muxed.formatId,
                    audioFormatId = null,
                    fallbackSelector = "best[ext=mp4]/best",
                    estimatedBytes = est.bytes,
                    height = h,
                    isSizeExact = est.isExact,
                    videoDirectUrl = muxed.url?.takeIf { muxed.manifestUrl.isNullOrBlank() && it.startsWith("http") },
                    directHeaders = info.httpHeaders
                )
            }
        }

        // If platform didn't expose height-tagged mp4 formats (e.g., some direct clips), provide a Best MP4 option
        if (result.isEmpty()) {
            val est = estimateInfoSize(info)
            val infoQualityP = if (info.width > 0 && info.height > 0) minOf(info.width, info.height) else info.height
            result += DownloadOption(
                id = "best_mp4_auto",
                label = if (infoQualityP > 0) "${infoQualityP}p MP4" else "Best MP4",
                detail = buildVideoDetail(
                    isRecommended = true,
                    width = info.width,
                    height = info.height,
                    fps = 0,
                    codecLabel = "Direct MP4",
                    size = est
                ),
                extension = "mp4",
                isAudioOnly = false,
                isSplitMux = false,
                videoFormatId = null,
                audioFormatId = null,
                fallbackSelector = "best[ext=mp4][vcodec^=avc1]/best[ext=mp4]/best",
                estimatedBytes = est.bytes,
                height = infoQualityP,
                isSizeExact = est.isExact,
                videoDirectUrl = info.url?.takeIf { info.manifestUrl.isNullOrBlank() && it.startsWith("http") },
                directHeaders = info.httpHeaders
            )
        }

        // Always include Audio M4A option
        result += DownloadOption(
            id = "audio_m4a",
            label = "Audio M4A",
            detail = buildAudioDetail(bestM4a?.abr ?: 0, bestAudioSize),
            extension = "m4a",
            isAudioOnly = true,
            isSplitMux = false,
            videoFormatId = null,
            audioFormatId = bestM4a?.formatId,
            fallbackSelector = "bestaudio[ext=m4a]/bestaudio",
            estimatedBytes = bestAudioSize.bytes,
            height = 0,
            isSizeExact = bestAudioSize.isExact,
            audioDirectUrl = bestM4a?.url?.takeIf { bestM4a.manifestUrl.isNullOrBlank() && it.startsWith("http") },
            directHeaders = info.httpHeaders
        )

        return result
    }

    private data class SizeEstimate(val bytes: Long, val isExact: Boolean, val isStreaming: Boolean)

    private fun qualityP(f: VideoFormat): Int =
        if (f.width > 0 && f.height > 0) minOf(f.width, f.height) else f.height

    private fun buildVideoDetail(
        isRecommended: Boolean,
        width: Int,
        height: Int,
        fps: Int,
        codecLabel: String,
        size: SizeEstimate
    ): String {
        val parts = mutableListOf<String>()
        if (isRecommended) parts += "Recommended"
        if (width > 0 && height > 0) parts += "${width}×${height}"
        if (fps > 0) parts += "${fps}fps"
        parts += codecLabel
        parts += UrlExtractor.formatOptionSize(size.bytes, size.isExact, size.isStreaming)
        return parts.joinToString(" • ")
    }

    private fun buildAudioDetail(abr: Int, size: SizeEstimate): String {
        val parts = mutableListOf("AAC Audio")
        if (abr > 0) parts += "${abr} kbps"
        parts += UrlExtractor.formatOptionSize(size.bytes, size.isExact, size.isStreaming)
        return parts.joinToString(" • ")
    }

    private fun estimateFormatSize(format: VideoFormat?, durationSec: Int): SizeEstimate {
        if (format == null) return SizeEstimate(0L, isExact = false, isStreaming = false)
        val isStreaming = !format.manifestUrl.isNullOrBlank()
        if (format.fileSize > 0L) return SizeEstimate(format.fileSize, isExact = true, isStreaming = isStreaming)
        if (format.fileSizeApproximate > 0L) {
            return SizeEstimate(format.fileSizeApproximate, isExact = false, isStreaming = isStreaming)
        }
        val bitrateKbps = if (format.tbr > 0) format.tbr else format.abr
        if (bitrateKbps > 0 && durationSec > 0) {
            val est = (bitrateKbps.toLong() * 1000L / 8L) * durationSec.toLong()
            return SizeEstimate(est, isExact = false, isStreaming = isStreaming)
        }
        return SizeEstimate(0L, isExact = false, isStreaming = isStreaming)
    }

    private fun estimateInfoSize(info: VideoInfo): SizeEstimate {
        val isStreaming = !info.manifestUrl.isNullOrBlank()
        if (info.fileSize > 0L) return SizeEstimate(info.fileSize, isExact = true, isStreaming = isStreaming)
        if (info.fileSizeApproximate > 0L) {
            return SizeEstimate(info.fileSizeApproximate, isExact = false, isStreaming = isStreaming)
        }
        return SizeEstimate(0L, isExact = false, isStreaming = isStreaming)
    }

    private suspend fun resolveExactSizes(
        info: VideoInfo,
        options: List<DownloadOption>
    ): List<DownloadOption> = withTimeoutOrNull(2200L) {
        coroutineScope {
            val formats = info.formats.orEmpty()
            val headers = info.httpHeaders
            val urlSizeCache = ConcurrentHashMap<String, kotlinx.coroutines.Deferred<Long>>()
            fun cachedSize(targetUrl: String?): kotlinx.coroutines.Deferred<Long>? {
                val u = targetUrl?.takeIf { it.isNotBlank() } ?: return null
                return urlSizeCache.computeIfAbsent(u) {
                    async(Dispatchers.IO) { fetchContentLength(u, headers) }
                }
            }

            options.map { opt ->
                async(Dispatchers.IO) {
                    if (opt.isSizeExact) return@async opt

                    val videoFmt = opt.videoFormatId?.let { id -> formats.firstOrNull { it.formatId == id } }
                    val audioFmt = opt.audioFormatId?.let { id -> formats.firstOrNull { it.formatId == id } }

                    val videoBytes = when {
                        opt.isAudioOnly -> 0L
                        videoFmt != null && videoFmt.fileSize > 0L -> videoFmt.fileSize
                        videoFmt != null && videoFmt.manifestUrl.isNullOrBlank() ->
                            cachedSize(videoFmt.url)?.await() ?: 0L
                        videoFmt == null && info.manifestUrl.isNullOrBlank() ->
                            cachedSize(info.url)?.await() ?: 0L
                        else -> 0L
                    }

                    val audioBytes = when {
                        !opt.isAudioOnly && !opt.isSplitMux -> 0L
                        audioFmt != null && audioFmt.fileSize > 0L -> audioFmt.fileSize
                        audioFmt != null && audioFmt.manifestUrl.isNullOrBlank() ->
                            cachedSize(audioFmt.url)?.await() ?: 0L
                        else -> 0L
                    }

                    val exactTotal = when {
                        opt.isAudioOnly -> audioBytes
                        opt.isSplitMux -> if (videoBytes > 0L && audioBytes > 0L) videoBytes + audioBytes else 0L
                        else -> videoBytes
                    }

                    if (exactTotal > 0L) {
                        val exactSizeText = UrlExtractor.formatOptionSize(exactTotal, isExact = true)
                        val updatedDetail = opt.detail.substringBeforeLast(" • ", opt.detail) + " • " + exactSizeText
                        opt.copy(
                            estimatedBytes = exactTotal,
                            detail = updatedDetail,
                            isSizeExact = true
                        )
                    } else {
                        opt
                    }
                }
            }.awaitAll()
        }
    } ?: options

    private fun fetchContentLength(rawUrl: String?, headers: Map<String, String>?): Long {
        if (rawUrl.isNullOrBlank()) return 0L
        var skipRangeFallback = false
        val headLen = runCatching {
            val conn = (URL(rawUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 1500
                readTimeout = 1500
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", headers?.get("User-Agent") ?: "Mozilla/5.0")
                headers?.forEach { (k, v) ->
                    if (!k.equals("User-Agent", ignoreCase = true)) setRequestProperty(k, v)
                }
            }
            try {
                val code = conn.responseCode
                if (code == 401 || code == 403 || code == 404) skipRangeFallback = true
                conn.contentLengthLong.takeIf { it > 0L } ?: 0L
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(0L)
        if (headLen > 0L || skipRangeFallback) return headLen

        return runCatching {
            val conn = (URL(rawUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 1500
                readTimeout = 1500
                instanceFollowRedirects = true
                setRequestProperty("Range", "bytes=0-0")
                setRequestProperty("User-Agent", headers?.get("User-Agent") ?: "Mozilla/5.0")
                headers?.forEach { (k, v) ->
                    if (!k.equals("User-Agent", ignoreCase = true)) setRequestProperty(k, v)
                }
            }
            try {
                conn.connect()
                val contentRange = conn.getHeaderField("Content-Range")
                val total = contentRange?.substringAfterLast('/')?.toLongOrNull()
                total?.takeIf { it > 0L } ?: conn.contentLengthLong.takeIf { it > 1L } ?: 0L
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(0L)
    }

    data class ExecutionProgress(
        val stage: TaskStage,
        val message: String,
        val percent: Int,
        val etaSeconds: Long
    )

    data class ExecutionResult(
        val title: String,
        val durationSeconds: Int,
        val thumbnailUrl: String?,
        val formatBadge: String,
        val mimeType: String,
        val saved: SavedMediaResult
    )

    suspend fun executeDownload(
        context: Context,
        jobId: String,
        url: String,
        preset: DownloadPreset,
        explicitOption: DownloadOption?,
        cookiesPath: String?,
        subfolder: String?,
        preferredTitle: String? = null,
        preferredDuration: Int = 0,
        preferredThumb: String? = null,
        includeSubtitles: Boolean = false,
        isCancelled: () -> Boolean,
        onMetadataLoaded: (title: String, duration: Int, thumb: String?) -> Unit,
        onProgress: (ExecutionProgress) -> Unit
    ): ExecutionResult = withContext(Dispatchers.IO) {
        val jobDir = File(context.cacheDir, "mux_temp/$jobId").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }

        try {
            if (isCancelled()) throw YoutubeDL.CanceledException()

            if (explicitOption?.directMediaUrl != null) {
                val directUrl = explicitOption.directMediaUrl
                val rawTitle = preferredTitle?.takeIf { it.isNotBlank() } ?: "Snatch_${System.currentTimeMillis()}"
                val resultFile: File
                val mimeType: String
                val badge: String
                if (explicitOption.isImage) {
                    val imgExt = explicitOption.extension.ifBlank { "jpg" }
                    resultFile = downloadDirectUrl(
                        mediaUrl = directUrl,
                        destFile = File(jobDir, "direct_image.$imgExt"),
                        stage = TaskStage.DOWNLOADING_VIDEO,
                        stageLabel = "Downloading image",
                        isCancelled = isCancelled,
                        onProgress = onProgress
                    )
                    mimeType = mimeTypeForExtension(imgExt, isAudioOnly = false)
                    badge = imgExt.uppercase()
                } else if (explicitOption.isAudioOnly) {
                    val tempVideo = downloadDirectUrl(
                        mediaUrl = directUrl,
                        destFile = File(jobDir, "direct_src.mp4"),
                        stage = TaskStage.DOWNLOADING_AUDIO,
                        stageLabel = "Downloading stream",
                        isCancelled = isCancelled,
                        onProgress = onProgress
                    )
                    onProgress(ExecutionProgress(TaskStage.MUXING, "Extracting AAC audio…", 95, -1L))
                    val audioOut = File(jobDir, "audio_only.m4a")
                    NativeMediaMuxer.extractAudioOnly(tempVideo, audioOut, isCancelled)
                    resultFile = audioOut
                    mimeType = "audio/mp4"
                    badge = "M4A"
                } else {
                    resultFile = downloadDirectUrl(
                        mediaUrl = directUrl,
                        destFile = File(jobDir, "direct_video.mp4"),
                        stage = TaskStage.DOWNLOADING_VIDEO,
                        stageLabel = "Downloading video",
                        isCancelled = isCancelled,
                        onProgress = onProgress
                    )
                    mimeType = "video/mp4"
                    badge = if (explicitOption.height > 0) "${explicitOption.height}p MP4" else "MP4"
                }

                onProgress(ExecutionProgress(TaskStage.SAVING, "Saving to Downloads/Snatch…", 98, -1L))
                val saved = StorageSaver.saveToDownloads(
                    context = context,
                    sourceFile = resultFile,
                    rawTitle = rawTitle,
                    ext = resultFile.extension.ifBlank { explicitOption.extension },
                    mimeType = mimeType,
                    subfolder = subfolder
                )
                return@withContext ExecutionResult(
                    title = rawTitle,
                    durationSeconds = preferredDuration,
                    thumbnailUrl = preferredThumb,
                    formatBadge = badge,
                    mimeType = mimeType,
                    saved = saved
                )
            }

            val hasCookies = !cookiesPath.isNullOrBlank() && File(cookiesPath).exists()
            val cacheDir = File(context.applicationContext.cacheDir, "ytdlp_cache").apply { mkdirs() }

            val title: String
            val duration: Int
            val thumb: String?
            val chosen: DownloadOption

            if (explicitOption != null) {
                title = preferredTitle?.takeIf { it.isNotBlank() } ?: "Snatch_${System.currentTimeMillis()}"
                duration = preferredDuration
                thumb = preferredThumb
                chosen = explicitOption
                onMetadataLoaded(title, duration, thumb)
            } else {
                onProgress(ExecutionProgress(TaskStage.FETCHING, "Fetching media info…", 0, -1L))
                val fastYt = if (!hasCookies && YouTubeFallback.extractVideoId(url) != null) {
                    YouTubeFallback.fetchPreview(url)
                } else null

                if (fastYt != null) {
                    title = fastYt.title
                    duration = fastYt.durationSeconds
                    thumb = fastYt.thumbnailUrl
                    onMetadataLoaded(title, duration, thumb)
                    chosen = resolvePresetFromOptions(fastYt.options, preset)
                } else {
                    val fastIg = if (!hasCookies && InstagramFallback.isInstagramPostUrl(url)) {
                        InstagramFallback.fetchPreview(url)
                    } else null
                    if (fastIg != null) {
                        return@withContext executeInstagramPreview(
                            context = context,
                            igPreview = fastIg,
                            preset = preset,
                            jobDir = jobDir,
                            subfolder = subfolder,
                            isCancelled = isCancelled,
                            onMetadataLoaded = onMetadataLoaded,
                            onProgress = onProgress
                        )
                    }

                    ensureInitialized(context)
                    val infoResult = runCatching { getVideoInfo(url, cookiesPath, cacheDir) }
                    val info = infoResult.getOrNull()

                    if (info == null && InstagramFallback.isInstagramPostUrl(url)) {
                        val igPreview = InstagramFallback.fetchPreview(url)
                            ?: throw IllegalStateException(
                                "Instagram post may be private or rate-limited. Import cookies.txt from the menu drawer."
                            )
                        return@withContext executeInstagramPreview(
                            context = context,
                            igPreview = igPreview,
                            preset = preset,
                            jobDir = jobDir,
                            subfolder = subfolder,
                            isCancelled = isCancelled,
                            onMetadataLoaded = onMetadataLoaded,
                            onProgress = onProgress
                        )
                    }

                    if (info == null) {
                        throw infoResult.exceptionOrNull() ?: IllegalStateException("Failed to fetch media info")
                    }

                    title = info.title?.takeIf { it.isNotBlank() } ?: "Snatch_${System.currentTimeMillis()}"
                    duration = info.duration
                    thumb = info.thumbnail
                    onMetadataLoaded(title, duration, thumb)
                    chosen = resolvePresetOption(info, preset)
                }
            }

            if (isCancelled()) throw YoutubeDL.CanceledException()

            val finalFile: File
            val mimeType: String
            val badge: String

            if (chosen.isAudioOnly) {
                badge = "M4A"
                val audioDir = File(jobDir, "audio").apply { mkdirs() }
                val directAudioFile = chosen.audioDirectUrl?.let { directAudioUrl ->
                    runCatching {
                        downloadDirectUrl(
                            mediaUrl = directAudioUrl,
                            destFile = File(audioDir, "audio.${chosen.extension.ifBlank { "m4a" }}"),
                            stage = TaskStage.DOWNLOADING_AUDIO,
                            stageLabel = "Downloading audio",
                            headers = chosen.directHeaders,
                            isCancelled = isCancelled,
                            onProgress = onProgress
                        )
                    }.getOrNull()
                }
                if (isCancelled()) throw YoutubeDL.CanceledException()
                finalFile = directAudioFile ?: downloadSingleStream(
                    context = context,
                    url = url,
                    formatSelector = buildSingleStreamSelector(chosen.audioFormatId, chosen.fallbackSelector),
                    outputTemplate = File(audioDir, "audio.%(ext)s").absolutePath,
                    processId = "${jobId}_audio",
                    cookiesPath = cookiesPath,
                    stage = TaskStage.DOWNLOADING_AUDIO,
                    stageLabel = "Downloading audio",
                    isCancelled = isCancelled,
                    onProgress = onProgress
                )
                mimeType = mimeTypeForExtension(finalFile.extension.ifBlank { chosen.extension }, isAudioOnly = true)
            } else if (chosen.isSplitMux && chosen.videoFormatId != null && chosen.audioFormatId != null) {
                badge = "${chosen.height}p MP4"
                val vidDir = File(jobDir, "vid").apply { mkdirs() }
                val audDir = File(jobDir, "aud").apply { mkdirs() }

                val directPair = if (chosen.videoDirectUrl != null && chosen.audioDirectUrl != null) {
                    runCatching {
                        coroutineScope {
                            val audTask = async(Dispatchers.IO) {
                                downloadDirectUrl(
                                    mediaUrl = chosen.audioDirectUrl,
                                    destFile = File(audDir, "audio_stream.m4a"),
                                    stage = TaskStage.DOWNLOADING_AUDIO,
                                    stageLabel = "Downloading audio",
                                    headers = chosen.directHeaders,
                                    isCancelled = isCancelled,
                                    onProgress = { /* report primary video progress */ }
                                )
                            }
                            val vidTask = async(Dispatchers.IO) {
                                downloadDirectUrl(
                                    mediaUrl = chosen.videoDirectUrl,
                                    destFile = File(vidDir, "video_stream.mp4"),
                                    stage = TaskStage.DOWNLOADING_VIDEO,
                                    stageLabel = "Downloading video",
                                    headers = chosen.directHeaders,
                                    isCancelled = isCancelled,
                                    onProgress = onProgress
                                )
                            }
                            vidTask.await() to audTask.await()
                        }
                    }.getOrNull()
                } else null

                if (isCancelled()) throw YoutubeDL.CanceledException()

                val (videoFile, audioFile) = directPair ?: coroutineScope {
                    val audTask = async(Dispatchers.IO) {
                        downloadSingleStream(
                            context = context,
                            url = url,
                            formatSelector = chosen.audioFormatId,
                            outputTemplate = File(audDir, "audio_stream.%(ext)s").absolutePath,
                            processId = "${jobId}_aud",
                            cookiesPath = cookiesPath,
                            stage = TaskStage.DOWNLOADING_AUDIO,
                            stageLabel = "Downloading audio",
                            isCancelled = isCancelled,
                            onProgress = { /* avoid jitter against video progress */ }
                        )
                    }
                    val vidTask = async(Dispatchers.IO) {
                        downloadSingleStream(
                            context = context,
                            url = url,
                            formatSelector = chosen.videoFormatId,
                            outputTemplate = File(vidDir, "video_stream.%(ext)s").absolutePath,
                            processId = "${jobId}_vid",
                            cookiesPath = cookiesPath,
                            stage = TaskStage.DOWNLOADING_VIDEO,
                            stageLabel = "Downloading video",
                            isCancelled = isCancelled,
                            onProgress = onProgress
                        )
                    }
                    vidTask.await() to audTask.await()
                }
                if (isCancelled()) throw YoutubeDL.CanceledException()

                onProgress(ExecutionProgress(TaskStage.MUXING, "Merging via MediaMuxer…", 95, -1L))
                val muxedOut = File(jobDir, "merged_output.mp4")
                val muxOk = runCatching {
                    NativeMediaMuxer.mux(videoFile, audioFile, muxedOut, isCancelled)
                    muxedOut.exists() && muxedOut.length() > 0L
                }.getOrDefault(false)

                finalFile = if (muxOk) {
                    muxedOut
                } else {
                    if (isCancelled()) throw YoutubeDL.CanceledException()
                    val fbDir = File(jobDir, "fb").apply { mkdirs() }
                    downloadSingleStream(
                        context = context,
                        url = url,
                        formatSelector = chosen.fallbackSelector,
                        outputTemplate = File(fbDir, "fallback.%(ext)s").absolutePath,
                        processId = "${jobId}_fb",
                        cookiesPath = cookiesPath,
                        stage = TaskStage.DOWNLOADING_VIDEO,
                        stageLabel = "Downloading compatible MP4",
                        isCancelled = isCancelled,
                        onProgress = onProgress
                    )
                }
                mimeType = mimeTypeForExtension(finalFile.extension.ifBlank { chosen.extension }, isAudioOnly = false)
            } else {
                badge = if (chosen.height > 0) "${chosen.height}p MP4" else "MP4"
                val singleDir = File(jobDir, "single").apply { mkdirs() }
                val directSingleFile = chosen.videoDirectUrl?.let { directVideoUrl ->
                    runCatching {
                        downloadDirectUrl(
                            mediaUrl = directVideoUrl,
                            destFile = File(singleDir, "video.${chosen.extension.ifBlank { "mp4" }}"),
                            stage = TaskStage.DOWNLOADING_VIDEO,
                            stageLabel = "Downloading video",
                            headers = chosen.directHeaders,
                            isCancelled = isCancelled,
                            onProgress = onProgress
                        )
                    }.getOrNull()
                }
                if (isCancelled()) throw YoutubeDL.CanceledException()
                finalFile = directSingleFile ?: downloadSingleStream(
                    context = context,
                    url = url,
                    formatSelector = buildSingleStreamSelector(chosen.videoFormatId, chosen.fallbackSelector),
                    outputTemplate = File(singleDir, "video.%(ext)s").absolutePath,
                    processId = "${jobId}_single",
                    cookiesPath = cookiesPath,
                    stage = TaskStage.DOWNLOADING_VIDEO,
                    stageLabel = "Downloading video",
                    isCancelled = isCancelled,
                    onProgress = onProgress
                )
                mimeType = mimeTypeForExtension(finalFile.extension.ifBlank { chosen.extension }, isAudioOnly = false)
            }

            if (isCancelled()) throw YoutubeDL.CanceledException()

            onProgress(ExecutionProgress(TaskStage.SAVING, "Saving to Downloads/Snatch…", 98, -1L))
            val ext = finalFile.extension.ifBlank { chosen.extension }
            val saved = StorageSaver.saveToDownloads(
                context = context,
                sourceFile = finalFile,
                rawTitle = title,
                ext = ext,
                mimeType = mimeType,
                subfolder = subfolder
            )

            if (includeSubtitles && !chosen.isAudioOnly && !chosen.isImage) {
                downloadAndSaveSubtitles(
                    context = context,
                    url = url,
                    rawTitle = title,
                    jobId = jobId,
                    cookiesPath = cookiesPath,
                    subfolder = subfolder,
                    jobDir = jobDir,
                    isCancelled = isCancelled
                )
            }

            ExecutionResult(
                title = title,
                durationSeconds = duration,
                thumbnailUrl = thumb,
                formatBadge = badge,
                mimeType = mimeType,
                saved = saved
            )
        } finally {
            activeProcessIds.clear()
            runCatching { jobDir.deleteRecursively() }
        }
    }

    private fun executeInstagramPreview(
        context: Context,
        igPreview: MediaPreview,
        preset: DownloadPreset,
        jobDir: File,
        subfolder: String?,
        isCancelled: () -> Boolean,
        onMetadataLoaded: (title: String, duration: Int, thumb: String?) -> Unit,
        onProgress: (ExecutionProgress) -> Unit
    ): ExecutionResult {
        onMetadataLoaded(igPreview.title, igPreview.durationSeconds, igPreview.thumbnailUrl)
        if (isCancelled()) throw YoutubeDL.CanceledException()

        val chosenIg = if (preset == DownloadPreset.AUDIO_M4A) {
            igPreview.options.firstOrNull { it.isAudioOnly } ?: igPreview.options.first()
        } else {
            igPreview.options.firstOrNull { !it.isAudioOnly } ?: igPreview.options.first()
        }
        val effectiveOption = chosenIg.batchItems.firstOrNull() ?: chosenIg
        val directUrl = effectiveOption.directMediaUrl
            ?: throw IllegalStateException("No direct media URL available")
        val resultFile: File
        val mimeType: String
        val badge: String
        if (effectiveOption.isImage) {
            val imgExt = effectiveOption.extension.ifBlank { "jpg" }
            resultFile = downloadDirectUrl(
                mediaUrl = directUrl,
                destFile = File(jobDir, "ig_image.$imgExt"),
                stage = TaskStage.DOWNLOADING_VIDEO,
                stageLabel = "Downloading image",
                isCancelled = isCancelled,
                onProgress = onProgress
            )
            mimeType = mimeTypeForExtension(imgExt, isAudioOnly = false)
            badge = imgExt.uppercase()
        } else if (effectiveOption.isAudioOnly) {
            val tempVideo = downloadDirectUrl(
                mediaUrl = directUrl,
                destFile = File(jobDir, "ig_src.mp4"),
                stage = TaskStage.DOWNLOADING_AUDIO,
                stageLabel = "Downloading stream",
                isCancelled = isCancelled,
                onProgress = onProgress
            )
            onProgress(ExecutionProgress(TaskStage.MUXING, "Extracting AAC audio…", 95, -1L))
            val audioOut = File(jobDir, "ig_audio.m4a")
            NativeMediaMuxer.extractAudioOnly(tempVideo, audioOut, isCancelled)
            resultFile = audioOut
            mimeType = "audio/mp4"
            badge = "M4A"
        } else {
            resultFile = downloadDirectUrl(
                mediaUrl = directUrl,
                destFile = File(jobDir, "ig_video.mp4"),
                stage = TaskStage.DOWNLOADING_VIDEO,
                stageLabel = "Downloading video",
                isCancelled = isCancelled,
                onProgress = onProgress
            )
            mimeType = "video/mp4"
            badge = if (effectiveOption.height > 0) "${effectiveOption.height}p MP4" else "MP4"
        }

        onProgress(ExecutionProgress(TaskStage.SAVING, "Saving to Downloads/Snatch…", 98, -1L))
        val saved = StorageSaver.saveToDownloads(
            context = context,
            sourceFile = resultFile,
            rawTitle = igPreview.title,
            ext = effectiveOption.extension,
            mimeType = mimeType,
            subfolder = subfolder
        )
        return ExecutionResult(
            title = igPreview.title,
            durationSeconds = igPreview.durationSeconds,
            thumbnailUrl = igPreview.thumbnailUrl,
            formatBadge = badge,
            mimeType = mimeType,
            saved = saved
        )
    }

    internal fun formatErrorMessage(err: Throwable?): String {
        val raw = err?.message?.trim().orEmpty()
        if (raw.isBlank()) return "Failed to inspect link"
        val errorLine = raw.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("ERROR:", ignoreCase = true) }
        val chosen = errorLine ?: raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("WARNING:", ignoreCase = true) }
            .firstOrNull()
            ?: raw
        return chosen.take(160)
    }

    internal fun buildSingleStreamSelector(formatId: String?, fallbackSelector: String): String {
        val cleanId = formatId?.trim()?.takeIf { it.isNotBlank() }
        return if (cleanId != null) "$cleanId/$fallbackSelector" else fallbackSelector
    }

    internal fun mimeTypeForExtension(ext: String, isAudioOnly: Boolean): String {
        return when (ext.lowercase().trimStart('.')) {
            "mp4", "m4v" -> if (isAudioOnly) "audio/mp4" else "video/mp4"
            "m4a", "aac" -> "audio/mp4"
            "webm" -> if (isAudioOnly) "audio/webm" else "video/webm"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "opus", "ogg", "oga" -> "audio/ogg"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "srt" -> "application/x-subrip"
            "vtt" -> "text/vtt"
            else -> if (isAudioOnly) "audio/mp4" else "video/mp4"
        }
    }

    private suspend fun downloadAndSaveSubtitles(
        context: Context,
        url: String,
        rawTitle: String,
        jobId: String,
        cookiesPath: String?,
        subfolder: String?,
        jobDir: File,
        isCancelled: () -> Boolean
    ) {
        if (isCancelled()) return
        ensureInitialized(context)
        runCatching {
            val subDir = File(jobDir, "subs").apply { mkdirs() }
            val cacheDir = File(context.applicationContext.cacheDir, "ytdlp_cache").apply { mkdirs() }
            val request = YoutubeDLRequest(url).apply {
                addOption("--skip-download")
                addOption("--write-subs")
                addOption("--write-auto-subs")
                addOption("--sub-langs", "en.*,en")
                addOption("--sub-format", "srt/vtt/best")
                addOption("--no-playlist")
                addOption("--no-warnings")
                addOption("--cache-dir", cacheDir.absolutePath)
                addOption("-o", File(subDir, "sub.%(ext)s").absolutePath)
                if (!cookiesPath.isNullOrBlank() && File(cookiesPath).exists()) {
                    addOption("--cookies", cookiesPath)
                }
            }
            YoutubeDL.getInstance().execute(request, "${jobId}_subs", null)
            subDir.listFiles()
                ?.filter { it.isFile && it.length() > 0L && (it.extension.equals("srt", true) || it.extension.equals("vtt", true)) }
                ?.forEach { subFile ->
                    StorageSaver.saveToDownloads(
                        context = context,
                        sourceFile = subFile,
                        rawTitle = rawTitle,
                        ext = subFile.extension.lowercase(),
                        mimeType = mimeTypeForExtension(subFile.extension, isAudioOnly = false),
                        subfolder = subfolder
                    )
                }
        }
    }

    private fun resolvePresetOption(info: VideoInfo, preset: DownloadPreset): DownloadOption =
        resolvePresetFromOptions(extractDownloadOptions(info), preset)

    private fun resolvePresetFromOptions(options: List<DownloadOption>, preset: DownloadPreset): DownloadOption {
        return when (preset) {
            DownloadPreset.AUDIO_M4A -> options.first { it.isAudioOnly }
            DownloadPreset.FAST_720 -> options.firstOrNull { !it.isAudioOnly && it.height in 1..720 }
                ?: options.first { !it.isAudioOnly }
            DownloadPreset.BEST_MP4 -> options.firstOrNull { !it.isAudioOnly }
                ?: options.first()
        }
    }

    private suspend fun downloadSingleStream(
        context: Context,
        url: String,
        formatSelector: String,
        outputTemplate: String,
        processId: String,
        cookiesPath: String?,
        stage: TaskStage,
        stageLabel: String,
        isCancelled: () -> Boolean,
        onProgress: (ExecutionProgress) -> Unit
    ): File {
        if (isCancelled()) throw YoutubeDL.CanceledException()
        ensureInitialized(context)
        activeProcessIds.add(processId)
        val cacheDir = File(context.applicationContext.cacheDir, "ytdlp_cache").apply { mkdirs() }

        val request = YoutubeDLRequest(url).apply {
            addOption("--no-playlist")
            addOption("--no-warnings")
            addOption("--no-mtime")
            addOption("--no-check-formats")
            addOption("--concurrent-fragments", "4")
            addOption("--socket-timeout", "10")
            addOption("--retries", "3")
            addOption("--fragment-retries", "3")
            addOption("--cache-dir", cacheDir.absolutePath)
            addOption("-f", formatSelector)
            addOption("-o", outputTemplate)
            if (!cookiesPath.isNullOrBlank() && File(cookiesPath).exists()) {
                addOption("--cookies", cookiesPath)
            }
        }

        try {
            YoutubeDL.getInstance().execute(request, processId, true) { progress, eta, line ->
                val pct = if (progress >= 0f) progress.toInt().coerceIn(0, 99) else 0
                val msg = formatYtdlpProgressMessage(stageLabel, progress, line.orEmpty())
                onProgress(ExecutionProgress(stage, msg, pct, eta))
            }
        } finally {
            activeProcessIds.remove(processId)
        }

        val parent = File(outputTemplate).parentFile!!
        return parent.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
            ?.maxByOrNull { it.lastModified() }
            ?: throw IllegalStateException("Downloaded file missing in ${parent.name}")
    }

    private fun downloadDirectUrl(
        mediaUrl: String,
        destFile: File,
        stage: TaskStage,
        stageLabel: String,
        headers: Map<String, String>? = null,
        isCancelled: () -> Boolean,
        onProgress: (ExecutionProgress) -> Unit
    ): File {
        val conn = (URL(mediaUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", headers?.get("User-Agent") ?: "Mozilla/5.0")
            headers?.forEach { (k, v) ->
                if (!k.equals("User-Agent", ignoreCase = true)) setRequestProperty(k, v)
            }
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode} downloading media")
            }
            val total = conn.contentLengthLong
            var copied = 0L
            var lastReportedPct = -1
            var lastReportMs = 0L
            val startMs = System.currentTimeMillis()
            val buf = ByteArray(128 * 1024)
            conn.inputStream.use { input ->
                destFile.outputStream().use { out ->
                    while (true) {
                        if (isCancelled() || Thread.currentThread().isInterrupted) {
                            throw YoutubeDL.CanceledException()
                        }
                        val read = input.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        copied += read
                        val nowMs = System.currentTimeMillis()
                        if (total > 0L) {
                            val pct = ((copied * 94L) / total).toInt().coerceIn(0, 94)
                            if (pct != lastReportedPct && (nowMs - lastReportMs >= 250L || pct == 94)) {
                                lastReportedPct = pct
                                lastReportMs = nowMs
                                val elapsedMs = (nowMs - startMs).coerceAtLeast(1L)
                                val bytesPerSec = (copied * 1000L) / elapsedMs
                                val etaSec = if (bytesPerSec > 0L && total > copied) (total - copied) / bytesPerSec else -1L
                                val speedPart = if (bytesPerSec > 0L) "${UrlExtractor.formatBytes(bytesPerSec)}/s" else null
                                val sizePart = "${UrlExtractor.formatBytes(copied)} / ${UrlExtractor.formatBytes(total)}"
                                val msg = listOfNotNull("$stageLabel $pct%", speedPart, sizePart).joinToString(" • ")
                                onProgress(ExecutionProgress(stage, msg, pct, etaSec))
                            }
                        } else if (nowMs - lastReportMs >= 350L) {
                            lastReportMs = nowMs
                            val elapsedMs = (nowMs - startMs).coerceAtLeast(1L)
                            val bytesPerSec = (copied * 1000L) / elapsedMs
                            val speedPart = if (bytesPerSec > 0L) "${UrlExtractor.formatBytes(bytesPerSec)}/s" else null
                            val msg = listOfNotNull("$stageLabel…", speedPart, UrlExtractor.formatBytes(copied)).joinToString(" • ")
                            onProgress(ExecutionProgress(stage, msg, 0, -1L))
                        }
                    }
                }
            }
            return destFile
        } finally {
            conn.disconnect()
        }
    }

    fun formatYtdlpProgressMessage(stageLabel: String, progress: Float, line: String): String {
        val pct = if (progress >= 0f) progress.toInt().coerceIn(0, 99) else 0
        val base = if (pct > 0) "$stageLabel $pct%" else "$stageLabel…"
        if (line.isBlank()) return base

        val speedBytes = YTDLP_SPEED_REGEX.find(line)?.let { m ->
            parseUnitToBytes(m.groupValues[1].toDoubleOrNull() ?: 0.0, m.groupValues[2])
        } ?: 0L

        val totalBytes = YTDLP_TOTAL_REGEX.find(line)?.let { m ->
            parseUnitToBytes(m.groupValues[1].toDoubleOrNull() ?: 0.0, m.groupValues[2])
        } ?: 0L

        val parts = mutableListOf(base)
        if (speedBytes > 0L) {
            parts += "${UrlExtractor.formatBytes(speedBytes)}/s"
        }
        if (totalBytes > 0L && progress > 0f) {
            val doneBytes = (totalBytes * (progress.coerceIn(0f, 100f) / 100.0)).toLong()
            parts += "${UrlExtractor.formatBytes(doneBytes)} / ${UrlExtractor.formatBytes(totalBytes)}"
        } else if (totalBytes > 0L) {
            parts += UrlExtractor.formatBytes(totalBytes)
        }
        return parts.joinToString(" • ")
    }

    private fun parseUnitToBytes(value: Double, unit: String): Long {
        if (value <= 0.0) return 0L
        val mult = when (unit.uppercase()) {
            "B" -> 1.0
            "KB", "KIB" -> 1024.0
            "MB", "MIB" -> 1024.0 * 1024.0
            "GB", "GIB" -> 1024.0 * 1024.0 * 1024.0
            "TB", "TIB" -> 1024.0 * 1024.0 * 1024.0 * 1024.0
            else -> 1.0
        }
        return (value * mult).toLong()
    }
}
