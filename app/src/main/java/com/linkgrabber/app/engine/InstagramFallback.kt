package com.linkgrabber.app.engine

import com.linkgrabber.app.data.DownloadOption
import com.linkgrabber.app.data.MediaPreview
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Lightweight fallback extractor for public Instagram Reels/Posts when unauthenticated yt-dlp
 * hits Instagram's GraphQL login/rate-limit wall. Parses both /embed/captioned/ (`gql_data`)
 * and main-page SSR JSON (`video_versions` / `video_dash_manifest`) when embeds are copyright-blocked.
 */
object InstagramFallback {
    private val IG_SHORTCODE_REGEX = Regex(
        """https?://(?:www\.|m\.)?instagram\.com/(?:(?!share/)[^/?#]+/)?(?:reel|reels|p|tv)/([A-Za-z0-9_-]+)""",
        RegexOption.IGNORE_CASE
    )
    private val IG_SHARE_REGEX = Regex(
        """https?://(?:www\.|m\.)?instagram\.com/share/(?:[^/?#]+/)?([A-Za-z0-9_-]+)""",
        RegexOption.IGNORE_CASE
    )
    private val ISO_DURATION_REGEX = Regex("""mediaPresentationDuration="PT(?:(\d+)H)?(?:(\d+)M)?([\d.]+)S"""")
    private const val EMBED_USER_AGENT = "Mozilla/5.0"
    private const val CRAWLER_USER_AGENT = "facebookexternalhit/1.1"
    private const val CURL_USER_AGENT = "curl/8.4.0"

    fun isInstagramPostUrl(url: String): Boolean =
        IG_SHORTCODE_REGEX.containsMatchIn(url) || IG_SHARE_REGEX.containsMatchIn(url)

    fun extractShortcode(url: String): String? =
        IG_SHORTCODE_REGEX.find(url)?.groupValues?.getOrNull(1)

    fun fetchPreview(originalUrl: String): MediaPreview? {
        val resolvedUrl = if (extractShortcode(originalUrl) == null && IG_SHARE_REGEX.containsMatchIn(originalUrl)) {
            resolveRedirectUrl(originalUrl) ?: originalUrl
        } else {
            originalUrl
        }
        val shortcode = extractShortcode(resolvedUrl) ?: return null
        val isPostPath = resolvedUrl.contains("/p/", ignoreCase = true)

        val candidates = if (isPostPath) {
            listOf(
                "https://www.instagram.com/p/$shortcode/embed/captioned/" to EMBED_USER_AGENT,
                "https://www.instagram.com/p/$shortcode/" to CRAWLER_USER_AGENT,
                "https://www.instagram.com/reel/$shortcode/embed/captioned/" to EMBED_USER_AGENT,
                "https://www.instagram.com/reel/$shortcode/" to CRAWLER_USER_AGENT,
                "https://www.instagram.com/p/$shortcode/" to CURL_USER_AGENT,
                "https://www.instagram.com/reel/$shortcode/embed/" to CRAWLER_USER_AGENT
            )
        } else {
            listOf(
                "https://www.instagram.com/reel/$shortcode/embed/captioned/" to EMBED_USER_AGENT,
                "https://www.instagram.com/reel/$shortcode/" to CRAWLER_USER_AGENT,
                "https://www.instagram.com/reel/$shortcode/" to CURL_USER_AGENT,
                "https://www.instagram.com/p/$shortcode/embed/captioned/" to EMBED_USER_AGENT,
                "https://www.instagram.com/p/$shortcode/" to CRAWLER_USER_AGENT,
                "https://www.instagram.com/reel/$shortcode/embed/" to CRAWLER_USER_AGENT
            )
        }

        var parsed: ParsedCollection? = null
        for ((candidateUrl, ua) in candidates) {
            val html = fetchText(candidateUrl, ua) ?: continue
            parsed = parseMediaCollection(resolvedUrl, html)
            if (parsed != null && parsed.slides.isNotEmpty()) break
        }
        val found = parsed ?: return null

        val options = if (found.slides.size == 1) {
            val slide = found.slides.first()
            val mediaSize = fetchContentLength(slide.mediaUrl)
            val labelHeight = if (slide.width > 0 && slide.height > 0) {
                minOf(slide.width, slide.height)
            } else {
                slide.height.takeIf { it > 0 } ?: 720
            }
            val resText = if (slide.width > 0 && slide.height > 0) "${slide.width}×${slide.height} • " else ""
            if (slide.isVideo) {
                listOf(
                    DownloadOption(
                        id = "ig_mp4_$labelHeight",
                        label = "${labelHeight}p MP4",
                        detail = "Recommended • ${resText}Direct MP4 • ${UrlExtractor.formatOptionSize(mediaSize, isExact = mediaSize > 0L)}",
                        extension = "mp4",
                        isAudioOnly = false,
                        isSplitMux = false,
                        videoFormatId = null,
                        audioFormatId = null,
                        fallbackSelector = "best[ext=mp4]/best",
                        estimatedBytes = mediaSize,
                        height = labelHeight,
                        directMediaUrl = slide.mediaUrl,
                        isSizeExact = mediaSize > 0L
                    ),
                    DownloadOption(
                        id = "ig_audio_m4a",
                        label = "Audio M4A",
                        detail = "Extracted AAC audio",
                        extension = "m4a",
                        isAudioOnly = true,
                        isSplitMux = false,
                        videoFormatId = null,
                        audioFormatId = null,
                        fallbackSelector = "bestaudio[ext=m4a]/bestaudio",
                        estimatedBytes = 0L,
                        height = 0,
                        directMediaUrl = slide.mediaUrl
                    )
                )
            } else {
                listOf(
                    DownloadOption(
                        id = "ig_photo_1",
                        label = "Photo JPG",
                        detail = "Recommended • ${resText}Original Image • ${UrlExtractor.formatOptionSize(mediaSize, isExact = mediaSize > 0L)}",
                        extension = "jpg",
                        isAudioOnly = false,
                        isSplitMux = false,
                        videoFormatId = null,
                        audioFormatId = null,
                        fallbackSelector = "best",
                        estimatedBytes = mediaSize,
                        height = labelHeight,
                        directMediaUrl = slide.mediaUrl,
                        isSizeExact = mediaSize > 0L,
                        isImage = true
                    )
                )
            }
        } else {
            val slideSizes = fetchSlideSizesParallel(found.slides)
            val slideOptions = found.slides.mapIndexed { index, slide ->
                val size = slideSizes[index]
                val q = if (slide.width > 0 && slide.height > 0) minOf(slide.width, slide.height) else slide.height
                val dims = if (slide.width > 0 && slide.height > 0) "${slide.width}×${slide.height} • " else ""
                val slideTitle = "${found.title} (${index + 1})"
                if (slide.isVideo) {
                    val qLabel = if (q > 0) "${q}p MP4" else "MP4"
                    DownloadOption(
                        id = "ig_slide_${index + 1}",
                        label = "Slide ${index + 1} • Video ($qLabel)",
                        detail = "${dims}Direct MP4 • ${UrlExtractor.formatOptionSize(size, isExact = size > 0L)}",
                        extension = "mp4",
                        isAudioOnly = false,
                        isSplitMux = false,
                        videoFormatId = null,
                        audioFormatId = null,
                        fallbackSelector = "best[ext=mp4]/best",
                        estimatedBytes = size,
                        height = q,
                        directMediaUrl = slide.mediaUrl,
                        isSizeExact = size > 0L,
                        itemTitle = slideTitle
                    )
                } else {
                    DownloadOption(
                        id = "ig_slide_${index + 1}",
                        label = "Slide ${index + 1} • Photo",
                        detail = "${dims}JPG Image • ${UrlExtractor.formatOptionSize(size, isExact = size > 0L)}",
                        extension = "jpg",
                        isAudioOnly = false,
                        isSplitMux = false,
                        videoFormatId = null,
                        audioFormatId = null,
                        fallbackSelector = "best",
                        estimatedBytes = size,
                        height = q,
                        directMediaUrl = slide.mediaUrl,
                        isSizeExact = size > 0L,
                        isImage = true,
                        itemTitle = slideTitle
                    )
                }
            }
            val totalBytes = slideOptions.sumOf { it.estimatedBytes }
            val allKnown = slideOptions.all { it.isSizeExact && it.estimatedBytes > 0L }
            val sizeSummary = if (totalBytes > 0L) {
                " • ${UrlExtractor.formatOptionSize(totalBytes, isExact = allKnown)}"
            } else ""
            val batchAll = DownloadOption(
                id = "ig_carousel_all",
                label = "Download All (${slideOptions.size} items)",
                detail = "Recommended • Carousel (${slideOptions.count { !it.isImage }} videos, ${slideOptions.count { it.isImage }} photos)$sizeSummary",
                extension = "mp4",
                isAudioOnly = false,
                isSplitMux = false,
                videoFormatId = null,
                audioFormatId = null,
                fallbackSelector = "best",
                estimatedBytes = totalBytes,
                height = slideOptions.maxOfOrNull { it.height } ?: 0,
                isSizeExact = allKnown,
                batchItems = slideOptions
            )
            listOf(batchAll) + slideOptions
        }

        return MediaPreview(
            url = originalUrl,
            platform = "Instagram",
            title = found.title,
            durationSeconds = found.durationSeconds,
            thumbnailUrl = found.thumbnailUrl,
            options = options
        )
    }

    internal data class EmbedSlide(
        val mediaUrl: String,
        val thumbnailUrl: String?,
        val isVideo: Boolean,
        val width: Int,
        val height: Int,
        val durationSeconds: Int
    )

    internal data class ParsedCollection(
        val title: String,
        val thumbnailUrl: String?,
        val durationSeconds: Int,
        val slides: List<EmbedSlide>
    )

    internal data class ParsedEmbed(
        val videoUrl: String,
        val thumbnailUrl: String?,
        val title: String,
        val durationSeconds: Int,
        val width: Int,
        val height: Int
    )

    internal fun parseMediaCollection(originalUrl: String, html: String): ParsedCollection? {
        return parseGqlCollection(originalUrl, html)
            ?: parsePolarisCollection(originalUrl, html)
            ?: parseMetaCollection(originalUrl, html)
    }

    internal fun parseEmbedHtml(originalUrl: String, html: String): ParsedEmbed? {
        return parseGqlDataPayload(originalUrl, html)
            ?: parsePolarisJsonPayload(originalUrl, html)
            ?: parseMetaTagFallback(originalUrl, html)
    }

    private fun parseGqlCollection(originalUrl: String, html: String): ParsedCollection? {
        val gqlJson = extractGqlDataJson(html) ?: return null
        val root = runCatching { JSONObject(gqlJson) }.getOrNull() ?: return null
        val media = root.optJSONObject("shortcode_media") ?: return null

        val slides = mutableListOf<EmbedSlide>()
        val edges = media.optJSONObject("edge_sidecar_to_children")?.optJSONArray("edges")
        if (edges != null && edges.length() > 0) {
            for (i in 0 until edges.length()) {
                val node = edges.optJSONObject(i)?.optJSONObject("node") ?: continue
                gqlNodeToSlide(node)?.let { slides += it }
            }
        } else {
            gqlNodeToSlide(media)?.let { slides += it }
        }
        if (slides.isEmpty()) return null

        val owner = media.optJSONObject("owner")?.optString("username").orEmpty()
        val caption = media.optJSONObject("edge_media_to_caption")
            ?.optJSONArray("edges")
            ?.optJSONObject(0)
            ?.optJSONObject("node")
            ?.optString("text")
            .orEmpty()
            .replace(Regex("""\s+"""), " ")
            .trim()
        val thumb = media.optString("display_url").takeIf { it.startsWith("http") }
            ?: slides.firstNotNullOfOrNull { it.thumbnailUrl }

        return ParsedCollection(
            title = buildTitle(originalUrl, owner, caption),
            thumbnailUrl = thumb,
            durationSeconds = slides.firstOrNull { it.isVideo }?.durationSeconds ?: 0,
            slides = slides
        )
    }

    private fun gqlNodeToSlide(node: JSONObject): EmbedSlide? {
        val isVideo = node.optBoolean("is_video", false)
        val thumb = node.optString("display_url").takeIf { it.startsWith("http") }
        val dims = node.optJSONObject("dimensions")
        val width = dims?.optInt("width", 0) ?: 0
        val height = dims?.optInt("height", 0) ?: 0
        return if (isVideo) {
            val videoUrl = node.optString("video_url").takeIf { it.startsWith("http") } ?: return null
            val duration = node.optDouble("video_duration", 0.0).takeIf { it > 0.0 }?.roundToInt() ?: 0
            EmbedSlide(videoUrl, thumb, isVideo = true, width = width, height = height, durationSeconds = duration)
        } else {
            val imgUrl = thumb ?: return null
            EmbedSlide(imgUrl, thumb, isVideo = false, width = width, height = height, durationSeconds = 0)
        }
    }

    private fun parsePolarisCollection(originalUrl: String, html: String): ParsedCollection? {
        val targetShortcode = extractShortcode(originalUrl)
        var pos = 0
        while (true) {
            val scriptStart = html.indexOf("<script", pos, ignoreCase = true)
            if (scriptStart < 0) break
            val tagEnd = html.indexOf('>', scriptStart)
            if (tagEnd < 0) break
            val closeStart = html.indexOf("</script>", tagEnd + 1, ignoreCase = true)
            if (closeStart < 0) break
            pos = closeStart + 9

            val attrs = html.substring(scriptStart, tagEnd)
            if (!attrs.contains("application/json", ignoreCase = true)) continue

            val jsonText = html.substring(tagEnd + 1, closeStart)
            if (!jsonText.contains("video_versions") &&
                !jsonText.contains("video_url") &&
                !jsonText.contains("carousel_media") &&
                !jsonText.contains("image_versions2")
            ) continue

            val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: continue
            val media = findPolarisMediaRoot(root, targetShortcode, requireCodeMatch = true)
                ?: findPolarisMediaRoot(root, targetShortcode, requireCodeMatch = false)
                ?: continue

            val slides = mutableListOf<EmbedSlide>()
            val carousel = media.optJSONArray("carousel_media")
            if (carousel != null && carousel.length() > 0) {
                for (i in 0 until carousel.length()) {
                    val item = carousel.optJSONObject(i) ?: continue
                    polarisItemToSlide(html, media, item)?.let { slides += it }
                }
            } else {
                polarisItemToSlide(html, media, media)?.let { slides += it }
            }
            if (slides.isEmpty()) continue

            val owner = media.optJSONObject("user")?.optString("username").orEmpty()
            val caption = media.optJSONObject("caption")?.optString("text").orEmpty()
                .replace(Regex("""\s+"""), " ")
                .trim()
            val thumb = slides.firstNotNullOfOrNull { it.thumbnailUrl } ?: extractMetaContent(html, "og:image")
            val duration = slides.firstOrNull { it.isVideo }?.durationSeconds ?: 0

            return ParsedCollection(
                title = buildTitle(originalUrl, owner, caption),
                thumbnailUrl = thumb,
                durationSeconds = duration,
                slides = slides
            )
        }
        return null
    }

    private fun findPolarisMediaRoot(
        node: Any?,
        targetShortcode: String?,
        requireCodeMatch: Boolean
    ): JSONObject? {
        when (node) {
            is JSONObject -> {
                val code = node.optString("code").ifBlank { node.optString("shortcode") }
                val codeAllowed = if (requireCodeMatch && !targetShortcode.isNullOrBlank()) {
                    code == targetShortcode
                } else {
                    (code.isBlank() && !requireCodeMatch) ||
                        targetShortcode.isNullOrBlank() ||
                        code == targetShortcode
                }
                if (codeAllowed && (hasPlayableVideo(node) || node.has("carousel_media") ||
                        (code.isNotBlank() && node.has("image_versions2")))
                ) {
                    return node
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findPolarisMediaRoot(node.opt(keys.next()), targetShortcode, requireCodeMatch)
                    if (found != null) return found
                }
            }
            is org.json.JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findPolarisMediaRoot(node.opt(i), targetShortcode, requireCodeMatch)
                    if (found != null) return found
                }
            }
        }
        return null
    }

    private fun polarisItemToSlide(html: String, media: JSONObject, item: JSONObject): EmbedSlide? {
        val imageCand = item.optJSONObject("image_versions2")?.optJSONArray("candidates")?.optJSONObject(0)
            ?: media.optJSONObject("image_versions2")?.optJSONArray("candidates")?.optJSONObject(0)
        val thumb = imageCand?.optString("url")?.takeIf { it.startsWith("http") }
            ?: extractMetaContent(html, "og:image")

        if (hasPlayableVideo(item)) {
            var bestUrl: String? = null
            var bestPixels = -1L
            var bestW = 0
            var bestH = 0
            val versions = item.optJSONArray("video_versions")
            if (versions != null) {
                for (i in 0 until versions.length()) {
                    val v = versions.optJSONObject(i) ?: continue
                    val url = v.optString("url")
                    if (!url.startsWith("http")) continue
                    val w = v.optInt("width", 0)
                    val h = v.optInt("height", 0)
                    val pixels = w.toLong() * h.toLong()
                    if (bestUrl == null || pixels > bestPixels) {
                        bestUrl = url
                        bestPixels = pixels
                        bestW = w
                        bestH = h
                    }
                }
            }
            val videoUrl = bestUrl ?: item.optString("video_url").takeIf { it.startsWith("http") } ?: return null
            val w = item.optInt("original_width", 0).takeIf { it > 0 } ?: bestW.takeIf { it > 0 } ?: (imageCand?.optInt("width", 0) ?: 0)
            val h = item.optInt("original_height", 0).takeIf { it > 0 } ?: bestH.takeIf { it > 0 } ?: (imageCand?.optInt("height", 0) ?: 0)
            val duration = item.optDouble("video_duration", 0.0).takeIf { it > 0.0 }?.roundToInt()
                ?: media.optDouble("video_duration", 0.0).takeIf { it > 0.0 }?.roundToInt()
                ?: parseIsoDurationSeconds(item.optString("video_dash_manifest")).takeIf { it > 0 }
                ?: parseIsoDurationSeconds(media.optString("video_dash_manifest"))
            return EmbedSlide(videoUrl, thumb, isVideo = true, width = w, height = h, durationSeconds = duration)
        }

        val imgUrl = imageCand?.optString("url")?.takeIf { it.startsWith("http") } ?: return null
        val w = item.optInt("original_width", 0).takeIf { it > 0 } ?: (imageCand.optInt("width", 0))
        val h = item.optInt("original_height", 0).takeIf { it > 0 } ?: (imageCand.optInt("height", 0))
        return EmbedSlide(imgUrl, imgUrl, isVideo = false, width = w, height = h, durationSeconds = 0)
    }

    private fun parseMetaCollection(originalUrl: String, html: String): ParsedCollection? {
        val embed = parseMetaTagFallback(originalUrl, html)
        if (embed != null) {
            return ParsedCollection(
                title = embed.title,
                thumbnailUrl = embed.thumbnailUrl,
                durationSeconds = embed.durationSeconds,
                slides = listOf(EmbedSlide(embed.videoUrl, embed.thumbnailUrl, true, 0, 0, 0))
            )
        }
        val looksLikeBlockedVideo = html.contains("copyright_blocked") ||
            html.contains("\"is_video\":true") ||
            html.contains("\\\"is_video\\\":true")
        if (looksLikeBlockedVideo) return null

        val imgUrl = extractMetaContent(html, "og:image") ?: return null
        val caption = extractMetaContent(html, "og:title").orEmpty()
        return ParsedCollection(
            title = buildTitle(originalUrl, "", caption),
            thumbnailUrl = imgUrl,
            durationSeconds = 0,
            slides = listOf(EmbedSlide(imgUrl, imgUrl, isVideo = false, width = 0, height = 0, durationSeconds = 0))
        )
    }

    private fun parseGqlDataPayload(originalUrl: String, html: String): ParsedEmbed? {
        val gqlJson = extractGqlDataJson(html) ?: return null
        val root = runCatching { JSONObject(gqlJson) }.getOrNull() ?: return null
        val media = root.optJSONObject("shortcode_media") ?: return null

        val targetNode = resolveVideoNode(media) ?: return null
        val videoUrl = targetNode.optString("video_url").takeIf { it.startsWith("http") } ?: return null
        val thumb = targetNode.optString("display_url").takeIf { it.startsWith("http") }
            ?: media.optString("display_url").takeIf { it.startsWith("http") }

        val dims = targetNode.optJSONObject("dimensions")
        val width = dims?.optInt("width", 0) ?: 0
        val height = dims?.optInt("height", 0) ?: 0
        val duration = targetNode.optDouble("video_duration", 0.0).takeIf { it > 0.0 }?.roundToInt() ?: 0

        val owner = media.optJSONObject("owner")?.optString("username").orEmpty()
        val caption = media.optJSONObject("edge_media_to_caption")
            ?.optJSONArray("edges")
            ?.optJSONObject(0)
            ?.optJSONObject("node")
            ?.optString("text")
            .orEmpty()
            .replace(Regex("""\s+"""), " ")
            .trim()

        return ParsedEmbed(
            videoUrl = videoUrl,
            thumbnailUrl = thumb,
            title = buildTitle(originalUrl, owner, caption),
            durationSeconds = duration,
            width = width,
            height = height
        )
    }

    private data class PolarisMediaMatch(
        val media: JSONObject,
        val videoSource: JSONObject
    )

    private fun parsePolarisJsonPayload(originalUrl: String, html: String): ParsedEmbed? {
        val targetShortcode = extractShortcode(originalUrl)
        var pos = 0
        while (true) {
            val scriptStart = html.indexOf("<script", pos, ignoreCase = true)
            if (scriptStart < 0) break
            val tagEnd = html.indexOf('>', scriptStart)
            if (tagEnd < 0) break
            val closeStart = html.indexOf("</script>", tagEnd + 1, ignoreCase = true)
            if (closeStart < 0) break
            pos = closeStart + 9

            val attrs = html.substring(scriptStart, tagEnd)
            if (!attrs.contains("application/json", ignoreCase = true)) continue

            val jsonText = html.substring(tagEnd + 1, closeStart)
            if (!jsonText.contains("video_versions") && !jsonText.contains("video_url")) continue

            val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: continue
            val matched = findPolarisMediaNode(root, targetShortcode, requireCodeMatch = true)
                ?: findPolarisMediaNode(root, targetShortcode, requireCodeMatch = false)
                ?: continue

            val parsed = extractFromPolarisNode(originalUrl, html, matched.media, matched.videoSource)
            if (parsed != null) return parsed
        }
        return null
    }

    private fun findPolarisMediaNode(
        node: Any?,
        targetShortcode: String?,
        requireCodeMatch: Boolean
    ): PolarisMediaMatch? {
        when (node) {
            is JSONObject -> {
                val code = node.optString("code").ifBlank { node.optString("shortcode") }
                val codeAllowed = if (requireCodeMatch && !targetShortcode.isNullOrBlank()) {
                    code == targetShortcode
                } else {
                    code.isBlank() || targetShortcode.isNullOrBlank() || code == targetShortcode
                }

                if (codeAllowed) {
                    if (hasPlayableVideo(node)) {
                        return PolarisMediaMatch(media = node, videoSource = node)
                    }
                    val carousel = node.optJSONArray("carousel_media")
                    if (carousel != null) {
                        for (i in 0 until carousel.length()) {
                            val item = carousel.optJSONObject(i) ?: continue
                            if (hasPlayableVideo(item)) {
                                return PolarisMediaMatch(media = node, videoSource = item)
                            }
                        }
                    }
                }

                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val found = findPolarisMediaNode(node.opt(key), targetShortcode, requireCodeMatch)
                    if (found != null) return found
                }
            }
            is org.json.JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findPolarisMediaNode(node.opt(i), targetShortcode, requireCodeMatch)
                    if (found != null) return found
                }
            }
        }
        return null
    }

    private fun hasPlayableVideo(obj: JSONObject): Boolean {
        val versions = obj.optJSONArray("video_versions")
        if (versions != null) {
            for (i in 0 until versions.length()) {
                val url = versions.optJSONObject(i)?.optString("url").orEmpty()
                if (url.startsWith("http")) return true
            }
        }
        return obj.optString("video_url").startsWith("http")
    }

    private fun extractFromPolarisNode(
        originalUrl: String,
        html: String,
        media: JSONObject,
        videoSource: JSONObject
    ): ParsedEmbed? {
        var bestUrl: String? = null
        var bestPixels = -1L
        var bestW = 0
        var bestH = 0

        val versions = videoSource.optJSONArray("video_versions")
        if (versions != null) {
            for (i in 0 until versions.length()) {
                val item = versions.optJSONObject(i) ?: continue
                val url = item.optString("url")
                if (!url.startsWith("http")) continue
                val w = item.optInt("width", 0)
                val h = item.optInt("height", 0)
                val pixels = w.toLong() * h.toLong()
                if (bestUrl == null || pixels > bestPixels) {
                    bestUrl = url
                    bestPixels = pixels
                    bestW = w
                    bestH = h
                }
            }
        }
        val videoUrl = bestUrl
            ?: videoSource.optString("video_url").takeIf { it.startsWith("http") }
            ?: return null

        val imageCand = videoSource.optJSONObject("image_versions2")?.optJSONArray("candidates")?.optJSONObject(0)
            ?: media.optJSONObject("image_versions2")?.optJSONArray("candidates")?.optJSONObject(0)
        val thumb = imageCand?.optString("url")?.takeIf { it.startsWith("http") }
            ?: extractMetaContent(html, "og:image")

        val width = videoSource.optInt("original_width", 0)
            .takeIf { it > 0 }
            ?: bestW.takeIf { it > 0 }
            ?: (imageCand?.optInt("width", 0) ?: 0)
        val height = videoSource.optInt("original_height", 0)
            .takeIf { it > 0 }
            ?: bestH.takeIf { it > 0 }
            ?: (imageCand?.optInt("height", 0) ?: 0)

        val duration = videoSource.optDouble("video_duration", 0.0).takeIf { it > 0.0 }?.roundToInt()
            ?: media.optDouble("video_duration", 0.0).takeIf { it > 0.0 }?.roundToInt()
            ?: parseIsoDurationSeconds(videoSource.optString("video_dash_manifest"))
                .takeIf { it > 0 }
            ?: parseIsoDurationSeconds(media.optString("video_dash_manifest"))

        val owner = media.optJSONObject("user")?.optString("username").orEmpty()
        val caption = media.optJSONObject("caption")?.optString("text").orEmpty()
            .replace(Regex("""\s+"""), " ")
            .trim()

        return ParsedEmbed(
            videoUrl = videoUrl,
            thumbnailUrl = thumb,
            title = buildTitle(originalUrl, owner, caption),
            durationSeconds = duration,
            width = width,
            height = height
        )
    }

    private fun parseMetaTagFallback(originalUrl: String, html: String): ParsedEmbed? {
        val videoUrl = extractMetaContent(html, "og:video:secure_url")
            ?: extractMetaContent(html, "og:video")
            ?: return null
        val thumb = extractMetaContent(html, "og:image")
        val caption = extractMetaContent(html, "og:title").orEmpty()
        return ParsedEmbed(
            videoUrl = videoUrl,
            thumbnailUrl = thumb,
            title = buildTitle(originalUrl, "", caption),
            durationSeconds = 0,
            width = 0,
            height = 0
        )
    }

    private fun buildTitle(originalUrl: String, owner: String, caption: String): String = when {
        caption.isNotBlank() && owner.isNotBlank() -> "@$owner — ${caption.take(72)}"
        caption.isNotBlank() -> caption.take(80)
        owner.isNotBlank() -> "Instagram Reel by @$owner"
        else -> "Instagram ${extractShortcode(originalUrl) ?: "Reel"}"
    }

    private fun parseIsoDurationSeconds(manifest: String): Int {
        if (manifest.isBlank()) return 0
        val m = ISO_DURATION_REGEX.find(manifest) ?: return 0
        val hours = m.groupValues[1].toDoubleOrNull() ?: 0.0
        val minutes = m.groupValues[2].toDoubleOrNull() ?: 0.0
        val seconds = m.groupValues[3].toDoubleOrNull() ?: 0.0
        return (hours * 3600.0 + minutes * 60.0 + seconds).roundToInt()
    }

    private fun extractMetaContent(html: String, propertyName: String): String? {
        val pattern = Regex(
            """<meta[^>]+property=["']${Regex.escape(propertyName)}["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        val raw = pattern.find(html)?.groupValues?.getOrNull(1) ?: return null
        return raw.replace("&amp;", "&").trim().takeIf { it.startsWith("http") || propertyName == "og:title" }
    }

    private fun resolveVideoNode(media: JSONObject): JSONObject? {
        if (media.optBoolean("is_video", false) && media.has("video_url")) {
            return media
        }
        val edges = media.optJSONObject("edge_sidecar_to_children")?.optJSONArray("edges") ?: return null
        for (i in 0 until edges.length()) {
            val node = edges.optJSONObject(i)?.optJSONObject("node") ?: continue
            if (node.optBoolean("is_video", false) && node.has("video_url")) {
                return node
            }
        }
        return null
    }

    private fun extractGqlDataJson(html: String): String? {
        // Case 1: Escaped inside JS string literal: \"gql_data\":{...}
        val escapedMarker = """\"gql_data\":"""
        val escapedIdx = html.indexOf(escapedMarker)
        if (escapedIdx >= 0) {
            val start = html.indexOf('{', escapedIdx + escapedMarker.length)
            if (start >= 0) {
                val slice = extractBalancedEscapedObject(html, start)
                if (slice != null) {
                    return unescapeJsJsonSlice(slice)
                }
            }
        }

        // Case 2: Unescaped JSON: "gql_data":{...}
        val plainMarker = """"gql_data":"""
        val plainIdx = html.indexOf(plainMarker)
        if (plainIdx >= 0) {
            val start = html.indexOf('{', plainIdx + plainMarker.length)
            if (start >= 0) {
                return extractBalancedPlainObject(html, start)
            }
        }
        return null
    }

    private fun extractBalancedEscapedObject(text: String, start: Int): String? {
        var depth = 0
        var inStr = false
        var i = start
        val len = text.length
        while (i < len) {
            val ch = text[i]
            if (ch == '\\') {
                // Triple-escaped quote inside a string value (\\\" ) stays inside string
                if (i + 3 < len && text[i + 1] == '\\' && text[i + 2] == '\\' && text[i + 3] == '"') {
                    i += 4
                    continue
                }
                // Escaped backslash (\\\\)
                if (i + 1 < len && text[i + 1] == '\\') {
                    i += 2
                    continue
                }
                // Escaped quote (\" ) delimits JSON strings inside the JS string literal
                if (i + 1 < len && text[i + 1] == '"') {
                    inStr = !inStr
                    i += 2
                    continue
                }
                i += 2
                continue
            }
            if (!inStr) {
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
            i++
        }
        return null
    }

    private fun extractBalancedPlainObject(text: String, start: Int): String? {
        var depth = 0
        var inStr = false
        var i = start
        val len = text.length
        while (i < len) {
            val ch = text[i]
            if (inStr && ch == '\\') {
                i += 2
                continue
            }
            if (ch == '"') {
                inStr = !inStr
            } else if (!inStr) {
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
            i++
        }
        return null
    }

    private fun unescapeJsJsonSlice(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        val len = raw.length
        while (i < len) {
            val ch = raw[i]
            if (ch == '\\' && i + 1 < len) {
                val next = raw[i + 1]
                when (next) {
                    '"' -> {
                        sb.append('"')
                        i += 2
                    }
                    '\\' -> {
                        sb.append('\\')
                        i += 2
                    }
                    '/' -> {
                        sb.append('/')
                        i += 2
                    }
                    else -> {
                        sb.append(ch)
                        i++
                    }
                }
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    private fun fetchSlideSizesParallel(slides: List<EmbedSlide>): LongArray {
        val pool = Executors.newFixedThreadPool(minOf(4, slides.size.coerceAtLeast(1)))
        return try {
            val futures = slides.map { slide ->
                pool.submit(Callable { fetchContentLength(slide.mediaUrl) })
            }
            LongArray(slides.size) { i -> runCatching { futures[i].get() }.getOrDefault(0L) }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun resolveRedirectUrl(url: String): String? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 4000
            readTimeout = 4000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", CRAWLER_USER_AGENT)
            setRequestProperty("Accept", "text/html,*/*")
        }
        try {
            conn.responseCode
            conn.url?.toString()?.takeIf { extractShortcode(it) != null }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun fetchText(url: String, userAgent: String): String? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 4500
            readTimeout = 6000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Accept", "text/html,*/*")
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        }
        try {
            if (conn.responseCode !in 200..299) return null
            if (conn.url?.path?.contains("/accounts/login") == true) return null
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun fetchContentLength(url: String): Long = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "HEAD"
            connectTimeout = 2500
            readTimeout = 2500
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", EMBED_USER_AGENT)
        }
        try {
            conn.contentLengthLong.coerceAtLeast(0L)
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(0L)
}
