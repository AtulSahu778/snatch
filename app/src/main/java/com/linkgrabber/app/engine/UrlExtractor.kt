package com.linkgrabber.app.engine

import android.net.Uri

/**
 * Extracts and sanitizes HTTP(S) URLs from share intents or clipboard text,
 * and tags common media platforms.
 */
object UrlExtractor {
    private val URL_REGEX = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
    private val TRAILING_PUNCTUATION = charArrayOf('.', ',', ';', ':', '!', '?', ')', ']', '}', '"', '\'', '>')

    fun extractFirstUrl(rawText: CharSequence?): String? {
        if (rawText.isNullOrBlank()) return null
        val match = URL_REGEX.find(rawText.toString()) ?: return null
        return match.value.trimEnd(*TRAILING_PUNCTUATION).takeIf { it.length > 8 }
    }

    fun detectPlatform(url: String): String {
        val host = runCatching { Uri.parse(url).host?.lowercase().orEmpty() }.getOrDefault("")
        return when {
            host.contains("youtube.com") || host.contains("youtu.be") -> "YouTube"
            host.contains("twitter.com") || host.contains("x.com") || host.contains("t.co") -> "X"
            host.contains("instagram.com") -> "Instagram"
            host.contains("tiktok.com") -> "TikTok"
            host.contains("reddit.com") || host.contains("redd.it") -> "Reddit"
            host.contains("vimeo.com") -> "Vimeo"
            host.contains("twitch.tv") -> "Twitch"
            host.contains("facebook.com") || host.contains("fb.watch") -> "Facebook"
            else -> host.removePrefix("www.").ifBlank { "Web" }
        }
    }

    fun formatShortUrl(url: String, maxLength: Int = 44): String {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return url.take(maxLength)
        val host = uri.host?.removePrefix("www.").orEmpty()
        val path = uri.encodedPath.orEmpty()
        val combined = if (host.isNotBlank()) "$host$path" else url
        return if (combined.length > maxLength) {
            combined.take(maxLength - 1) + "…"
        } else {
            combined
        }
    }

    fun formatDuration(seconds: Int): String {
        if (seconds <= 0) return ""
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) {
            String.format("%d:%02d:%02d", h, m, s)
        } else {
            String.format("%d:%02d", m, s)
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "Est. size varies"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format("%.1f GB", bytes / gb)
            bytes >= mb -> String.format("%.1f MB", bytes / mb)
            else -> String.format("%.0f KB", bytes / kb)
        }
    }

    fun formatOptionSize(bytes: Long, isExact: Boolean, isStreaming: Boolean = false): String {
        if (bytes <= 0L) {
            return if (isStreaming) "Streaming (size unknown)" else "Size unknown"
        }
        val formatted = formatBytes(bytes)
        return if (isExact) formatted else "~$formatted"
    }

    fun isExplicitPlaylistUrl(url: String): Boolean {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase().orEmpty()
        if (!host.contains("youtube.com") && !host.contains("youtu.be")) return false
        val listParam = uri.getQueryParameter("list")
        if (listParam.isNullOrBlank()) return false
        val path = uri.encodedPath.orEmpty()
        return path.contains("/playlist", ignoreCase = true) || uri.getQueryParameter("v").isNullOrBlank()
    }

    fun extractPlaylistUrl(url: String): String? {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase().orEmpty()
        if (!host.contains("youtube.com") && !host.contains("youtu.be")) return null
        val listParam = uri.getQueryParameter("list")?.takeIf { it.isNotBlank() } ?: return null
        return "https://www.youtube.com/playlist?list=$listParam"
    }
}
