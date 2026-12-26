package com.linkgrabber.app.engine

import android.net.Uri
import com.linkgrabber.app.data.DownloadOption
import com.linkgrabber.app.data.MediaPreview
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fast-path extractor for public YouTube videos/shorts using Innertube clients that do not
 * require a JS player or PO token (aligned with yt-dlp 2026.12.12: VISIONOS primary,
 * IOS_PRODUCER fallback for H.264/AAC & Made-for-Kids videos).
 * Falls back transparently to yt-dlp when a video requires cookies or signature deciphering.
 */
object YouTubeFallback {
    private const val INNERTUBE_PLAYER_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
    private const val YOUTUBE_ORIGIN = "https://www.youtube.com"

    internal data class InnertubeClient(
        val name: String,
        val clientNameHeader: String,
        val clientVersion: String,
        val deviceMake: String,
        val deviceModel: String,
        val osName: String,
        val osVersion: String,
        val userAgent: String
    )

    internal val VISIONOS_CLIENT = InnertubeClient(
        name = "VISIONOS",
        clientNameHeader = "101",
        clientVersion = "1.02",
        deviceMake = "Apple",
        deviceModel = "RealityDevice17,1",
        osName = "visionOS",
        osVersion = "26.5.23O471",
        userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
    )

    internal val IOS_PRODUCER_CLIENT = InnertubeClient(
        name = "IOS_PRODUCER",
        clientNameHeader = "92",
        clientVersion = "0.147.945",
        deviceMake = "Apple",
        deviceModel = "iPhone16,2",
        osName = "iPhone",
        osVersion = "18.3.2.22D82",
        userAgent = "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
    )

    internal val DEFAULT_CLIENTS: List<InnertubeClient> = listOf(
        VISIONOS_CLIENT,
        IOS_PRODUCER_CLIENT
    )

    internal val ANDROID_VR_USER_AGENT: String
        get() = VISIONOS_CLIENT.userAgent

    private val VIDEO_ID_REGEX = Regex("""^[A-Za-z0-9_-]{11}$""")
    private val CODEC_REGEX = Regex("""codecs="([^"]+)"""")

    fun extractVideoId(url: String): String? {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase().orEmpty()
        if (!host.contains("youtube.com") && !host.contains("youtu.be") && !host.contains("youtube-nocookie.com")) {
            return null
        }

        val path = uri.encodedPath.orEmpty()
        val candidate = when {
            host.contains("youtu.be") -> uri.pathSegments.firstOrNull()
            path.contains("/shorts/", ignoreCase = true) -> pathSegmentAfter(uri, "shorts")
            path.contains("/live/", ignoreCase = true) -> pathSegmentAfter(uri, "live")
            path.contains("/embed/", ignoreCase = true) -> pathSegmentAfter(uri, "embed")
            path.contains("/v/", ignoreCase = true) -> pathSegmentAfter(uri, "v")
            else -> uri.getQueryParameter("v")
        }
        return candidate?.trim()?.takeIf { VIDEO_ID_REGEX.matches(it) }
    }

    private fun pathSegmentAfter(uri: Uri, segment: String): String? {
        val idx = uri.pathSegments.indexOfFirst { it.equals(segment, ignoreCase = true) }
        return if (idx >= 0) uri.pathSegments.getOrNull(idx + 1) else null
    }

    fun fetchPreview(originalUrl: String): MediaPreview? {
        val videoId = extractVideoId(originalUrl) ?: return null
        for (client in DEFAULT_CLIENTS) {
            val jsonText = requestPlayerJson(videoId, client) ?: continue
            val preview = parsePlayerResponse(originalUrl, jsonText, client.userAgent) ?: continue
            val probeUrl = preview.options.firstOrNull { !it.isAudioOnly }?.videoDirectUrl
                ?: preview.options.firstOrNull()?.audioDirectUrl
            if (probeUrl != null && isExplicitlyBlocked(probeUrl, client.userAgent)) {
                continue
            }
            return preview
        }
        return null
    }

    internal fun buildPlayerPayload(videoId: String, client: InnertubeClient): String {
        return JSONObject().apply {
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            put("playbackContext", JSONObject().apply {
                put("contentPlaybackContext", JSONObject().apply {
                    put("html5Preference", "HTML5_PREF_WANTS")
                })
            })
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", client.name)
                    put("clientVersion", client.clientVersion)
                    put("deviceMake", client.deviceMake)
                    put("deviceModel", client.deviceModel)
                    put("osName", client.osName)
                    put("osVersion", client.osVersion)
                    put("userAgent", client.userAgent)
                    put("hl", "en")
                    put("gl", "US")
                })
            })
        }.toString()
    }

    private fun requestPlayerJson(videoId: String, client: InnertubeClient): String? = runCatching {
        val payload = buildPlayerPayload(videoId, client)
        val conn = (URL(INNERTUBE_PLAYER_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 4000
            readTimeout = 4500
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", client.userAgent)
            setRequestProperty("X-YouTube-Client-Name", client.clientNameHeader)
            setRequestProperty("X-YouTube-Client-Version", client.clientVersion)
            setRequestProperty("Origin", YOUTUBE_ORIGIN)
            setRequestProperty("Connection", "keep-alive")
        }
        try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    /**
     * Quick 1-byte Range GET check to reject clients returning 401/403/404/410 URLs
     * immediately during fetch rather than failing later when the user clicks Download.
     * Network timeouts do NOT reject (to preserve compatibility on slow connections).
     */
    private fun isExplicitlyBlocked(mediaUrl: String, userAgent: String): Boolean {
        return runCatching {
            val conn = (URL(mediaUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2000
                readTimeout = 2000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Range", "bytes=0-0")
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("Connection", "keep-alive")
            }
            try {
                val code = conn.responseCode
                if (code == 401 || code == 403 || code == 404 || code == 410) {
                    return@runCatching true
                }
                if (code == 206) {
                    runCatching { conn.inputStream.use { it.read() } }
                }
                false
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(false)
    }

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

    internal fun parsePlayerResponse(
        originalUrl: String,
        jsonText: String,
        userAgent: String = VISIONOS_CLIENT.userAgent
    ): MediaPreview? {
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

        val headers = mapOf("User-Agent" to userAgent)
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
