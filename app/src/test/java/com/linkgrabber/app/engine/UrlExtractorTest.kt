package com.linkgrabber.app.engine

import com.linkgrabber.app.data.DownloadHistoryStore
import com.linkgrabber.app.data.HistoryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UrlExtractorTest {

    @Test
    fun extractFirstUrl_stripsSurroundingShareTextAndPunctuation() {
        val raw = "Check out this video! https://youtu.be/dQw4w9WgXcQ?si=abc123. Amazing!"
        assertEquals("https://youtu.be/dQw4w9WgXcQ?si=abc123", UrlExtractor.extractFirstUrl(raw))
    }

    @Test
    fun extractFirstUrl_returnsNullWhenMissing() {
        assertNull(UrlExtractor.extractFirstUrl("Just plain text without links"))
    }

    @Test
    fun formatBytes_formatsReadableUnits() {
        assertEquals("Est. size varies", UrlExtractor.formatBytes(0L))
        assertEquals("512 KB", UrlExtractor.formatBytes(512 * 1024L))
        assertEquals("12.5 MB", UrlExtractor.formatBytes((12.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun sanitizeFileName_removesIllegalChars() {
        val result = StorageSaver.sanitizeFileName("My: Video / Test? *2026*", "mp4")
        assertEquals("My Video Test 2026.mp4", result)
    }

    @Test
    fun formatOptionSize_distinguishesExactEstimatedAndUnknown() {
        assertEquals("12.5 MB", UrlExtractor.formatOptionSize((12.5 * 1024 * 1024).toLong(), isExact = true))
        assertEquals("~12.5 MB", UrlExtractor.formatOptionSize((12.5 * 1024 * 1024).toLong(), isExact = false))
        assertEquals("Size unknown", UrlExtractor.formatOptionSize(0L, isExact = false, isStreaming = false))
        assertEquals("Streaming (size unknown)", UrlExtractor.formatOptionSize(0L, isExact = false, isStreaming = true))
    }

    @Test
    fun normalizeUrl_stripsWhitespaceAndTrailingSlash() {
        assertEquals(
            "https://www.instagram.com/reel/abc123",
            DownloadHistoryStore.normalizeUrl("  https://www.instagram.com/reel/abc123/  ")
        )
    }

    @Test
    fun filterHistoryItems_filtersByMediaTypeAndSearchQuery() {
        val items = listOf(
            HistoryItem("1", "Lofi Study Mix", "YouTube", "M4A", 1000L, "u1", null, "audio/mp4", 1L),
            HistoryItem("2", "Funny Cat Reel", "Instagram", "1080p", 2000L, "u2", null, "video/mp4", 2L),
            HistoryItem("3", "Kotlin Talk", "YouTube", "720p", 3000L, "u3", null, "video/mp4", 3L)
        )

        assertEquals(3, DownloadHistoryStore.filterItems(items, "", DownloadHistoryStore.HistoryFilter.ALL).size)
        assertEquals(listOf("2", "3"), DownloadHistoryStore.filterItems(items, "", DownloadHistoryStore.HistoryFilter.VIDEO).map { it.id })
        assertEquals(listOf("1"), DownloadHistoryStore.filterItems(items, "", DownloadHistoryStore.HistoryFilter.AUDIO).map { it.id })
        assertEquals(listOf("3"), DownloadHistoryStore.filterItems(items, "youtube", DownloadHistoryStore.HistoryFilter.VIDEO).map { it.id })
    }
}
