package com.linkgrabber.app.engine

import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.mapper.VideoInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadEngineTest {

    private fun parseVideoInfo(json: String): VideoInfo {
        val instance = YoutubeDL.getInstance()
        val mapper = instance.javaClass.getMethod("getObjectMapper").invoke(instance)
        val readValue = mapper.javaClass.getMethod("readValue", String::class.java, Class::class.java)
        return readValue.invoke(mapper, json, VideoInfo::class.java) as VideoInfo
    }

    @Test
    fun extractDownloadOptions_treatsUnknownAcodecMp4AsPreMuxedNotVideoOnly() {
        val info = parseVideoInfo(
            """
            {
              "duration": 30,
              "formats": [
                {
                  "format_id": "hls-720",
                  "ext": "mp4",
                  "vcodec": "avc1.4d401f",
                  "acodec": null,
                  "height": 720,
                  "tbr": 1200
                },
                {
                  "format_id": "aud-1",
                  "ext": "m4a",
                  "vcodec": "none",
                  "acodec": "mp4a.40.2",
                  "abr": 128
                }
              ]
            }
            """.trimIndent()
        )

        val options = DownloadEngine.extractDownloadOptions(info)
        val videoOpt = options.first { !it.isAudioOnly }
        assertFalse("Unknown acodec MP4 should not be forced into split mux", videoOpt.isSplitMux)
        assertEquals("hls-720", videoOpt.videoFormatId)
    }

    @Test
    fun extractDownloadOptions_includesPreMuxedMp4WhenBothCodecsNull() {
        val info = parseVideoInfo(
            """
            {
              "duration": 20,
              "formats": [
                {
                  "format_id": "http-480",
                  "ext": "mp4",
                  "vcodec": null,
                  "acodec": null,
                  "height": 480,
                  "tbr": 800
                }
              ]
            }
            """.trimIndent()
        )

        val options = DownloadEngine.extractDownloadOptions(info)
        val videoOpt = options.first { !it.isAudioOnly }
        assertEquals("480p MP4", videoOpt.label)
        assertEquals("http-480", videoOpt.videoFormatId)
        assertFalse(videoOpt.isSplitMux)
    }

    @Test
    fun buildSingleStreamSelector_appendsFallbackSelector() {
        assertEquals(
            "18/best[ext=mp4]/best",
            DownloadEngine.buildSingleStreamSelector("18", "best[ext=mp4]/best")
        )
        assertEquals(
            "best[ext=mp4]/best",
            DownloadEngine.buildSingleStreamSelector(null, "best[ext=mp4]/best")
        )
    }

    @Test
    fun mimeTypeForExtension_mapsNonMp4ContainersCorrectly() {
        assertEquals("video/mp4", DownloadEngine.mimeTypeForExtension("mp4", isAudioOnly = false))
        assertEquals("video/webm", DownloadEngine.mimeTypeForExtension("webm", isAudioOnly = false))
        assertEquals("video/x-matroska", DownloadEngine.mimeTypeForExtension("mkv", isAudioOnly = false))
        assertEquals("video/quicktime", DownloadEngine.mimeTypeForExtension("mov", isAudioOnly = false))
        assertEquals("audio/mp4", DownloadEngine.mimeTypeForExtension("m4a", isAudioOnly = true))
        assertEquals("audio/webm", DownloadEngine.mimeTypeForExtension("webm", isAudioOnly = true))
    }

    @Test
    fun shouldUpgradeBundledYtdlp_detectsOutdatedOrMissingVersions() {
        assertTrue(DownloadEngine.shouldUpgradeBundledYtdlp(null))
        assertTrue(DownloadEngine.shouldUpgradeBundledYtdlp("2025.11.12"))
        assertTrue(DownloadEngine.shouldUpgradeBundledYtdlp("2026.12.11"))
        assertFalse(DownloadEngine.shouldUpgradeBundledYtdlp(DownloadEngine.BUNDLED_YTDLP_VERSION))
        assertFalse(DownloadEngine.shouldUpgradeBundledYtdlp("2026.12.15"))
    }

    @Test
    fun extractDownloadOptions_handlesTwitterAudioAndPrefersMp4aOverAc3() {
        val twitterInfo = parseVideoInfo(
            """
            {
              "duration": 29,
              "formats": [
                {
                  "format_id": "hls-audio-32000-Audio",
                  "ext": "mp4",
                  "vcodec": "none",
                  "acodec": null,
                  "abr": 32,
                  "tbr": 32
                },
                {
                  "format_id": "http-256",
                  "ext": "mp4",
                  "vcodec": null,
                  "acodec": null,
                  "height": 270,
                  "tbr": 256
                }
              ]
            }
            """.trimIndent()
        )
        val twitterOpts = DownloadEngine.extractDownloadOptions(twitterInfo)
        val twitterAudio = twitterOpts.first { it.isAudioOnly }
        assertEquals("hls-audio-32000-Audio", twitterAudio.audioFormatId)
        assertEquals("270p MP4", twitterOpts.first { !it.isAudioOnly }.label)

        val ytInfo = parseVideoInfo(
            """
            {
              "duration": 60,
              "formats": [
                {
                  "format_id": "380",
                  "ext": "m4a",
                  "vcodec": "none",
                  "acodec": "ac-3",
                  "abr": 384
                },
                {
                  "format_id": "140",
                  "ext": "m4a",
                  "vcodec": "none",
                  "acodec": "mp4a.40.2",
                  "abr": 128
                },
                {
                  "format_id": "299",
                  "ext": "mp4",
                  "vcodec": "avc1.64002A",
                  "acodec": "none",
                  "height": 1080,
                  "tbr": 4000
                }
              ]
            }
            """.trimIndent()
        )
        val ytOpts = DownloadEngine.extractDownloadOptions(ytInfo)
        assertEquals("140", ytOpts.first { it.isAudioOnly }.audioFormatId)
        assertEquals("140", ytOpts.first { it.isSplitMux }.audioFormatId)
    }

    @Test
    fun formatErrorMessage_stripsWarningPreambleAndSurfacesErrorLine() {
        val err = IllegalStateException(
            "WARNING: Your yt-dlp version is older than 90 days!\n" +
                "WARNING: Some extra note\n" +
                "ERROR: [twitter] Unable to extract video"
        )
        assertEquals("ERROR: [twitter] Unable to extract video", DownloadEngine.formatErrorMessage(err))
    }

    @Test
    fun extractDownloadOptions_includesExactSizeResolutionAndVerticalQuality() {
        val info = parseVideoInfo(
            """
            {
              "duration": 30,
              "formats": [
                {
                  "format_id": "137",
                  "ext": "mp4",
                  "vcodec": "avc1.640028",
                  "acodec": "none",
                  "width": 1080,
                  "height": 1920,
                  "fps": 60,
                  "filesize": 10485760
                },
                {
                  "format_id": "140",
                  "ext": "m4a",
                  "vcodec": "none",
                  "acodec": "mp4a.40.2",
                  "abr": 128,
                  "filesize": 1048576
                }
              ]
            }
            """.trimIndent()
        )

        val options = DownloadEngine.extractDownloadOptions(info)
        val videoOpt = options.first { !it.isAudioOnly }
        assertEquals("1080p HD MP4", videoOpt.label)
        assertTrue(videoOpt.isSizeExact)
        assertEquals(11534336L, videoOpt.estimatedBytes)
        assertTrue(videoOpt.detail.contains("Recommended"))
        assertTrue(videoOpt.detail.contains("1080×1920"))
        assertTrue(videoOpt.detail.contains("60fps"))
        assertTrue(videoOpt.detail.contains("11.0 MB"))
        assertFalse(videoOpt.detail.contains("~"))
    }

    @Test
    fun formatYtdlpProgressMessage_parsesSpeedAndBytes() {
        val msg = DownloadEngine.formatYtdlpProgressMessage(
            stageLabel = "Downloading video",
            progress = 50.0f,
            line = "[download]  50.0% of   20.00MiB at    2.50MiB/s ETA 00:04"
        )
        assertEquals("Downloading video 50% • 2.5 MB/s • 10.0 MB / 20.0 MB", msg)

        val fallback = DownloadEngine.formatYtdlpProgressMessage(
            stageLabel = "Downloading audio",
            progress = 30.0f,
            line = "[download]  30.0% of Unknown B at Unknown B/s ETA Unknown"
        )
        assertEquals("Downloading audio 30%", fallback)
    }

    @Test
    fun parsePlaylistJson_extractsValidEntriesAndSkipsDeleted() {
        val json = """
            {
              "title": "My Coding Playlist",
              "entries": [
                {"id": "abc123", "title": "Intro to Kotlin", "duration": 125},
                {"id": "del1", "title": "[Deleted video]", "duration": 0},
                {"id": "priv1", "title": "[Private video]", "duration": 0},
                {"webpage_url": "https://www.youtube.com/watch?v=xyz789", "title": "Coroutines Deep Dive", "duration": 640}
              ]
            }
        """.trimIndent()
        val preview = DownloadEngine.parsePlaylistJson("https://www.youtube.com/playlist?list=PL123", json)
        assertEquals("My Coding Playlist", preview.title)
        assertEquals(2, preview.playlistEntries.size)
        assertEquals("https://www.youtube.com/watch?v=abc123", preview.playlistEntries[0].url)
        assertEquals(125, preview.playlistEntries[0].durationSeconds)
        assertEquals("https://www.youtube.com/watch?v=xyz789", preview.playlistEntries[1].url)
    }

    @Test
    fun mimeTypeForExtension_handlesImagesAndSubtitles() {
        assertEquals("image/jpeg", DownloadEngine.mimeTypeForExtension("jpg", isAudioOnly = false))
        assertEquals("image/png", DownloadEngine.mimeTypeForExtension("png", isAudioOnly = false))
        assertEquals("application/x-subrip", DownloadEngine.mimeTypeForExtension("srt", isAudioOnly = false))
        assertEquals("text/vtt", DownloadEngine.mimeTypeForExtension("vtt", isAudioOnly = false))
    }

    @Test
    fun extractDownloadOptions_capturesDirectUrlsForNonManifestStreams() {
        val info = parseVideoInfo(
            """
            {
              "duration": 20,
              "formats": [
                {
                  "format_id": "137",
                  "ext": "mp4",
                  "vcodec": "avc1.640028",
                  "acodec": "none",
                  "width": 1920,
                  "height": 1080,
                  "url": "https://cdn.example.com/video_1080.mp4"
                },
                {
                  "format_id": "140",
                  "ext": "m4a",
                  "vcodec": "none",
                  "acodec": "mp4a.40.2",
                  "abr": 128,
                  "url": "https://cdn.example.com/audio_128.m4a"
                }
              ]
            }
            """.trimIndent()
        )
        val options = DownloadEngine.extractDownloadOptions(info)
        val videoOpt = options.first { !it.isAudioOnly }
        val audioOpt = options.first { it.isAudioOnly }
        assertEquals("https://cdn.example.com/video_1080.mp4", videoOpt.videoDirectUrl)
        assertEquals("https://cdn.example.com/audio_128.m4a", videoOpt.audioDirectUrl)
        assertEquals("https://cdn.example.com/audio_128.m4a", audioOpt.audioDirectUrl)
    }
}
