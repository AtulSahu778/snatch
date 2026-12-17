package com.linkgrabber.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstagramFallbackTest {

    @Test
    fun extractShortcode_handlesReelWithQueryParams() {
        val url = "https://www.instagram.com/reel/DhAyCUcNA6D/?knvt=c2x3OGN6M2Q4ejI3"
        assertTrue(InstagramFallback.isInstagramPostUrl(url))
        assertEquals("DhAyCUcNA6D", InstagramFallback.extractShortcode(url))
    }

    @Test
    fun extractShortcode_handlesUsernameAndMobileAndShareUrls() {
        val withUser = "https://www.instagram.com/stykahealthcare/reel/DhAyCUcNA6D/"
        assertTrue(InstagramFallback.isInstagramPostUrl(withUser))
        assertEquals("DhAyCUcNA6D", InstagramFallback.extractShortcode(withUser))

        val mobile = "https://m.instagram.com/p/Dg_3cBozXe8/"
        assertTrue(InstagramFallback.isInstagramPostUrl(mobile))
        assertEquals("Dg_3cBozXe8", InstagramFallback.extractShortcode(mobile))

        val share = "https://www.instagram.com/share/reel/BA12345/"
        assertTrue(InstagramFallback.isInstagramPostUrl(share))
        assertNull(InstagramFallback.extractShortcode(share))
    }

    @Test
    fun parseEmbedHtml_extractsEscapedGqlDataVideo() {
        val sampleHtml = """
            <script>
            {"data":"{\"context\":{\"shortcode\":\"DhAyCUcNA6D\"},\"gql_data\":{\"shortcode_media\":{\"__typename\":\"GraphVideo\",\"is_video\":true,\"video_url\":\"https:\\/\\/cdn.example.com\\/reel.mp4?a=1\\u0026b=2\",\"display_url\":\"https:\\/\\/cdn.example.com\\/thumb.jpg\",\"dimensions\":{\"width\":640,\"height\":1136},\"video_duration\":89.9,\"owner\":{\"username\":\"creator\"},\"edge_media_to_caption\":{\"edges\":[{\"node\":{\"text\":\"Test \\\"quote\\\" caption\"}}]}}}}"}
            </script>
        """.trimIndent()

        val parsed = InstagramFallback.parseEmbedHtml(
            "https://www.instagram.com/reel/DhAyCUcNA6D/",
            sampleHtml
        )
        assertNotNull(parsed)
        assertEquals("https://cdn.example.com/reel.mp4?a=1&b=2", parsed!!.videoUrl)
        assertEquals("https://cdn.example.com/thumb.jpg", parsed.thumbnailUrl)
        assertEquals(640, parsed.width)
        assertEquals(1136, parsed.height)
        assertEquals(90, parsed.durationSeconds)
        assertTrue(parsed.title.contains("@creator"))
    }

    @Test
    fun parseEmbedHtml_returnsNullWhenCopyrightBlockedOmitsVideoUrl() {
        val blockedEmbedHtml = """
            <script>
            {"data":"{\"context\":{\"shortcode\":\"Dg_3cBozXe8\",\"copyright_blocked\":true},\"gql_data\":{\"shortcode_media\":{\"__typename\":\"GraphVideo\",\"is_video\":true,\"display_url\":\"https:\\/\\/cdn.example.com\\/thumb.jpg\"}}}"}
            </script>
        """.trimIndent()

        val parsed = InstagramFallback.parseEmbedHtml(
            "https://www.instagram.com/reel/Dg_3cBozXe8/?knvt=ZHVpazBzanU5NmZh",
            blockedEmbedHtml
        )
        assertNull(parsed)
    }

    @Test
    fun parseEmbedHtml_extractsPolarisVideoVersionsForMatchingShortcode() {
        val polarisHtml = """
            <html>
            <head><meta property="og:image" content="https://cdn.example.com/og.jpg" /></head>
            <body>
            <script type="application/json" data-sjs>{"require":[["ScheduledServerJS","handle",null,[{"__bbox":{"result":{"data":{"media":{"code":"Dg_3cBozXe8","original_width":720,"original_height":1280,"video_dash_manifest":"<MPD mediaPresentationDuration=\"PT13.303583S\"></MPD>","user":{"username":"withyouimran","polaris_ordered_timeline_connection":{"edges":[{"node":{"code":"OTHER123","video_versions":[{"type":101,"url":"https://cdn.example.com/wrong.mp4"}]}}]}},"caption":{"text":"Mountain view\n#travel"},"image_versions2":{"candidates":[{"url":"https://cdn.example.com/cover.jpg","width":640,"height":1136}]},"video_versions":[{"type":101,"url":"https://cdn.example.com/dg_3cBozXe8.mp4?token=1"}]}}}}}]]]}</script>
            </body>
            </html>
        """.trimIndent()

        val parsed = InstagramFallback.parseEmbedHtml(
            "https://www.instagram.com/reel/Dg_3cBozXe8/?knvt=ZHVpazBzanU5NmZh",
            polarisHtml
        )
        assertNotNull(parsed)
        assertEquals("https://cdn.example.com/dg_3cBozXe8.mp4?token=1", parsed!!.videoUrl)
        assertEquals("https://cdn.example.com/cover.jpg", parsed.thumbnailUrl)
        assertEquals(720, parsed.width)
        assertEquals(1280, parsed.height)
        assertEquals(13, parsed.durationSeconds)
        assertEquals("@withyouimran — Mountain view #travel", parsed.title)
    }

    @Test
    fun parseEmbedHtml_extractsCarouselVideoFromPolarisJson() {
        val carouselHtml = """
            <script type="application/json" data-sjs>{"data":{"media":{"code":"CAR123","user":{"username":"albumuser"},"caption":{"text":"Carousel clip"},"carousel_media":[{"image_versions2":{"candidates":[{"url":"https://cdn.example.com/slide1.jpg","width":1080,"height":1350}]}},{"original_width":1080,"original_height":1920,"video_duration":15.2,"video_versions":[{"type":101,"url":"https://cdn.example.com/slide2.mp4"}]}]}}}</script>
        """.trimIndent()

        val parsed = InstagramFallback.parseEmbedHtml(
            "https://www.instagram.com/p/CAR123/",
            carouselHtml
        )
        assertNotNull(parsed)
        assertEquals("https://cdn.example.com/slide2.mp4", parsed!!.videoUrl)
        assertEquals(1080, parsed.width)
        assertEquals(1920, parsed.height)
        assertEquals(15, parsed.durationSeconds)
        assertEquals("@albumuser — Carousel clip", parsed.title)
    }

    @Test
    fun parseMediaCollection_extractsAllCarouselSlidesPhotosAndVideos() {
        val carouselHtml = """
            <script type="application/json" data-sjs>{"data":{"media":{"code":"CAR123","user":{"username":"albumuser"},"caption":{"text":"Multi slide"},"carousel_media":[{"image_versions2":{"candidates":[{"url":"https://cdn.example.com/slide1.jpg","width":1080,"height":1350}]}},{"original_width":1080,"original_height":1920,"video_duration":15.2,"video_versions":[{"type":101,"url":"https://cdn.example.com/slide2.mp4"}]}]}}}</script>
        """.trimIndent()

        val collection = InstagramFallback.parseMediaCollection(
            "https://www.instagram.com/p/CAR123/",
            carouselHtml
        )
        assertNotNull(collection)
        assertEquals(2, collection!!.slides.size)
        assertFalse(collection.slides[0].isVideo)
        assertEquals("https://cdn.example.com/slide1.jpg", collection.slides[0].mediaUrl)
        assertTrue(collection.slides[1].isVideo)
        assertEquals("https://cdn.example.com/slide2.mp4", collection.slides[1].mediaUrl)
    }
}
