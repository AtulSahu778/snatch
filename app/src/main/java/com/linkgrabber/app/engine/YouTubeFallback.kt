package com.linkgrabber.app.engine

import android.net.Uri
import com.linkgrabber.app.data.DownloadOption
import com.linkgrabber.app.data.MediaPreview
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fast-path extractor for public YouTube videos/shorts using Innertube ANDROID_VR player JSON.
 * Avoids ~15-25s Python/yt-dlp webpage + base.js player solving overhead and returns
 * direct stream URLs with exact contentLength sizes in ~1 second.
 * Falls back transparently to yt-dlp when a video requires cookies or signature deciphering.
 */
object YouTubeFallback {
    private const val INNERTUBE_PLAYER_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
    internal const val ANDROID_VR_USER_AGENT =
        "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
    private val VIDEO_ID_REGEX = Regex("""^[A-Za-z0-9_-]{11}$""")
    private val CODEC_REGEX = Regex("""codecs="([^"]+)"""")

    fun extractVideoId(url: String): String? {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase().orEmpty()
        if (!host.contains("youtube.com") && !host.contains("youtu.be")) return null

        val candidate = when {
            host.contains("youtu.be") -> uri.pathSegments.firstOrNull()
            uri.encodedPath?.contains("/shorts/", ignoreCase = true) == true -> {
                val idx = uri.pathSegments.indexOfFirst { it.equals("shorts", ignoreCase = true) }
                uri.pathSegments.getOrNull(idx + 1)
            }
            uri.encodedPath?.contains("/live/", ignoreCase = true) == true -> {
                val idx = uri.pathSegments.indexOfFirst { it.equals("live", ignoreCase = true) }
                uri.pathSegments.getOrNull(idx + 1)
            }
            uri.encodedPath?.contains("/embed/", ignoreCase = true) == true -> {
                val idx = uri.pathSegments.indexOfFirst { it.equals("embed", ignoreCase = true) }
                uri.pathSegments.getOrNull(idx + 1)
            }
            else -> uri.getQueryParameter("v")
        }
        return candidate?.trim()?.takeIf { VIDEO_ID_REGEX.matches(it) }
    }

    fun fetchPreview(originalUrl: String): MediaPreview? {
        val videoId = extractVideoId(originalUrl) ?: return null
        val jsonText = requestPlayerJson(videoId) ?: return null
        return parsePlayerResponse(originalUrl, jsonText)
    }

    private fun requestPlayerJson(videoId: String): String? = runCatching {
        val payload = JSONObject().apply {
            put("videoId", videoId)
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", "ANDROID_VR")
                    put("clientVersion", "1.60.19")
                    put("deviceMake", "Oculus")
                    put("deviceModel", "Quest 3")
                    put("androidSdkVersion", 32)
                    put("hl", "en")
                    put("gl", "US")
                })
            })
        }.toString()

        val conn = (URL(INNERTUBE_PLAYER_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5000
            readTimeout = 6000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", ANDROID_VR_USER_AGENT)
        }
        try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private data class ParsedFormat(
        val itag: String,
        val url: String,
        val width: Int,
        val height: Int,
        val fps: Int,
        val bitrate: Long,
        val averageBitrate: Long,
        val contentLength: Long,
        val codecs: String,
        val isAudioOnly: Boolean,
        val isMuxed: Boolean
    )

    internal fun parsePlayerResponse(originalUrl: String, jsonText: String): MediaPreview? {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        val status = root.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
        if (!status.equals("OK", ignoreCase = true)) return null

        val details = root.optJSONObject("videoDetails") ?: return null
        val title = details.optString("title").trim().takeIf { it.isNotBlank() } ?: "YouTube Video"
        val durationSec = details.optString("lengthSeconds").toIntOrNull()
            ?: details.optInt("lengthSeconds", 0)
        val thumbArr = details.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val thumb = thumbArr
            ?.let { if (it.length() > 0) it.optJSONObject(it.length() - 1)?.optString("url") else null }
            ?.takeIf { it.startsWith("http") }

        val streaming = root.optJSONObject("streamingData") ?: return null
        val allFormats = mutableListOf<ParsedFormat>()

        fun collect(arrKey: String, isMuxed: Boolean) {
            val arr = streaming.optJSONArray(arrKey) ?: return
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val url = obj.optString("url")
                if (!url.startsWith("http")) continue
                val mime = obj.optString("mimeType")
                val isMp4Audio = mime.contains("audio/mp4", ignoreCase = true)
                val isMp4Video = mime.contains("video/mp4", ignoreCase = true)
                if (!isMp4Audio && !isMp4Video) continue

                val codecs = CODEC_REGEX.find(mime)?.groupValues?.getOrNull(1).orEmpty()
                val itag = obj.optInt("itag", 0).takeIf { it > 0 }?.toString() ?: continue
                val width = obj.optInt("width", 0)
                val height = obj.optInt("height", 0)
                val fps = obj.optInt("fps", 0)
                val bitrate = obj.optLong("bitrate", 0L)
                val avgBitrate = obj.optLong("averageBitrate", 0L)
                val contentLen = obj.optString("contentLength").toLongOrNull()
                    ?: obj.optLong("contentLength", 0L)

                allFormats += ParsedFormat(
                    itag = itag,
                    url = url,
                    width = width,
                    height = height,
                    fps = fps,
                    bitrate = bitrate,
                    averageBitrate = avgBitrate,
                    contentLength = contentLen.coerceAtLeast(0L),
                    codecs = codecs,
                    isAudioOnly = isMp4Audio && !isMuxed,
                    isMuxed = isMuxed
                )
            }
        }

        collect("formats", isMuxed = true)
        collect("adaptiveFormats", isMuxed = false)
        if (allFormats.isEmpty()) return null

        val bestAudio = allFormats
            .filter { it.isAudioOnly && it.codecs.contains("mp4a", ignoreCase = true) }
            .maxByOrNull { maxOf(it.averageBitrate, it.bitrate) }
            ?: allFormats.filter { it.isAudioOnly }.maxByOrNull { maxOf(it.averageBitrate, it.bitrate) }

        val audioSize = resolveBytes(bestAudio, durationSec)
        val audioIsExact = (bestAudio?.contentLength ?: 0L) > 0L

        val muxedMp4s = allFormats.filter { it.isMuxed && it.height > 0 }
        val h264Adaptive = allFormats.filter {
            !it.isMuxed && !it.isAudioOnly && it.codecs.startsWith("avc1", ignoreCase = true) &&
                qualityP(it.width, it.height) in 144..2160
        }

        val heights = (muxedMp4s.map { qualityP(it.width, it.height) } +
            h264Adaptive.map { qualityP(it.width, it.height) })
            .distinct()
            .sortedDescending()

        val headers = mapOf("User-Agent" to ANDROID_VR_USER_AGENT)
        val options = mutableListOf<DownloadOption>()

        for (h in heights) {
            val muxed = muxedMp4s.filter { qualityP(it.width, it.height) == h }
                .maxByOrNull { maxOf(it.averageBitrate, it.bitrate) }
            val splitH264 = h264Adaptive.filter { qualityP(it.width, it.height) == h }
                .maxByOrNull { maxOf(it.averageBitrate, it.bitrate) }
            val isRecommended = options.isEmpty()

            if (muxed != null && (splitH264 == null || h <= 720)) {
                val vidBytes = resolveBytes(muxed, durationSec)
                val exact = muxed.contentLength > 0L
                val detail = buildDetail(isRecommended, muxed.width, muxed.height, muxed.fps, "Direct MP4", vidBytes, exact)
                options += DownloadOption(
                    id = "muxed_$h",
                    label = "${h}p MP4",
                    detail = detail,
                    extension = "mp4",
                    isAudioOnly = false,
                    isSplitMux = false,
                    videoFormatId = muxed.itag,
                    audioFormatId = null,
                    fallbackSelector = "best[ext=mp4][height<=$h]/best[ext=mp4]/best",
                    estimatedBytes = vidBytes,
                    height = h,
                    isSizeExact = exact,
                    videoDirectUrl = muxed.url,
                    directHeaders = headers
                )
            } else if (splitH264 != null && bestAudio != null) {
                val vidBytes = resolveBytes(splitH264, durationSec)
                val totalBytes = if (vidBytes > 0L && audioSize > 0L) vidBytes + audioSize else maxOf(vidBytes, audioSize)
                val exact = splitH264.contentLength > 0L && audioIsExact && totalBytes > 0L
                val detail = buildDetail(isRecommended, splitH264.width, splitH264.height, splitH264.fps, "H.264 + AAC", totalBytes, exact)
                options += DownloadOption(
                    id = "split_$h",
                    label = "${h}p HD MP4",
                    detail = detail,
                    extension = "mp4",
                    isAudioOnly = false,
                    isSplitMux = true,
                    videoFormatId = splitH264.itag,
                    audioFormatId = bestAudio.itag,
                    fallbackSelector = "best[ext=mp4][vcodec^=avc1]/best[ext=mp4]/best",
                    estimatedBytes = totalBytes,
                    height = h,
                    isSizeExact = exact,
                    videoDirectUrl = splitH264.url,
                    audioDirectUrl = bestAudio.url,
                    directHeaders = headers
                )
            }
        }

        if (options.isEmpty()) return null

        val abrKbps = ((bestAudio?.averageBitrate ?: bestAudio?.bitrate ?: 0L) / 1000L).toInt()
        val audioParts = mutableListOf("AAC Audio")
        if (abrKbps > 0) audioParts += "$abrKbps kbps"
        audioParts += UrlExtractor.formatOptionSize(audioSize, isExact = audioIsExact)
        options += DownloadOption(
            id = "audio_m4a",
            label = "Audio M4A",
            detail = audioParts.joinToString(" • "),
            extension = "m4a",
            isAudioOnly = true,
            isSplitMux = false,
            videoFormatId = null,
            audioFormatId = bestAudio?.itag,
            fallbackSelector = "bestaudio[ext=m4a]/bestaudio",
            estimatedBytes = audioSize,
            height = 0,
            isSizeExact = audioIsExact,
            audioDirectUrl = bestAudio?.url,
            directHeaders = headers
        )

        return MediaPreview(
            url = originalUrl,
            platform = UrlExtractor.detectPlatform(originalUrl),
            title = title,
            durationSeconds = durationSec,
            thumbnailUrl = thumb,
            options = options,
            playlistUrl = UrlExtractor.extractPlaylistUrl(originalUrl)
        )
    }

    private fun qualityP(width: Int, height: Int): Int =
        if (width > 0 && height > 0) minOf(width, height) else height

    private fun resolveBytes(fmt: ParsedFormat?, durationSec: Int): Long {
        if (fmt == null) return 0L
        if (fmt.contentLength > 0L) return fmt.contentLength
        val bps = if (fmt.averageBitrate > 0L) fmt.averageBitrate else fmt.bitrate
        if (bps > 0L && durationSec > 0) {
            return (bps / 8L) * durationSec.toLong()
        }
        return 0L
    }

    private fun buildDetail(
        isRecommended: Boolean,
        width: Int,
        height: Int,
        fps: Int,
        codecLabel: String,
        bytes: Long,
        isExact: Boolean
    ): String {
        val parts = mutableListOf<String>()
        if (isRecommended) parts += "Recommended"
        if (width > 0 && height > 0) parts += "${width}×${height}"
        if (fps > 0) parts += "${fps}fps"
        parts += codecLabel
        parts += UrlExtractor.formatOptionSize(bytes, isExact = isExact)
        return parts.joinToString(" • ")
    }
}
