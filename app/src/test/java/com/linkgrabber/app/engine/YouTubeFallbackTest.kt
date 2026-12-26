package com.linkgrabber.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeFallbackTest {

    @Test
    fun parsePlayerResponse_extractsExactSizesDirectUrlsAndAudio() {
        val sampleJson = """
            {
              "playabilityStatus": {"status": "OK"},
              "videoDetails": {
                "videoId": "dQw4w9WgXcQ",
                "title": "Sample 4K Clip",
                "lengthSeconds": "213",
                "thumbnail": {
                  "thumbnails": [
                    {"url": "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"},
                    {"url": "https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg"}
                  ]
                }
              },
              "streamingData": {
                "formats": [
                  {
                    "itag": 18,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=18",
                    "mimeType": "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"",
                    "width": 640,
                    "height": 360,
                    "fps": 25,
                    "bitrate": 450000
                  }
                ],
                "adaptiveFormats": [
                  {
                    "itag": 137,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=137",
                    "mimeType": "video/mp4; codecs=\"avc1.640028\"",
                    "width": 1920,
                    "height": 1080,
                    "fps": 60,
                    "bitrate": 4000000,
                    "contentLength": "10485760"
                  },
                  {
                    "itag": 140,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=140",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "averageBitrate": 128000,
                    "contentLength": "1048576"
                  }
                ]
              }
            }
        """.trimIndent()

        val preview = YouTubeFallback.parsePlayerResponse(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            sampleJson
        )
        assertNotNull(preview)
        assertEquals("Sample 4K Clip", preview!!.title)
        assertEquals(213, preview.durationSeconds)
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg", preview.thumbnailUrl)

        val hd1080 = preview.options.first { !it.isAudioOnly }
        assertEquals("1080p HD MP4", hd1080.label)
        assertTrue(hd1080.isSplitMux)
        assertTrue(hd1080.isSizeExact)
        assertEquals(11534336L, hd1080.estimatedBytes)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=137", hd1080.videoDirectUrl)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=140", hd1080.audioDirectUrl)
        assertTrue(hd1080.detail.contains("Recommended"))
        assertTrue(hd1080.detail.contains("1920×1080"))
        assertTrue(hd1080.detail.contains("60fps"))
        assertTrue(hd1080.detail.contains("11.0 MB"))

        val audio = preview.options.first { it.isAudioOnly }
        assertEquals("Audio M4A", audio.label)
        assertTrue(audio.isSizeExact)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=140", audio.audioDirectUrl)
        assertTrue(audio.detail.contains("128 kbps"))
    }

    @Test
    fun parsePlayerResponse_returnsNullWhenLoginRequiredOrUnplayable() {
        val blockedJson = """
            {
              "playabilityStatus": {"status": "LOGIN_REQUIRED", "reason": "Sign in"}
            }
        """.trimIndent()
        assertNull(YouTubeFallback.parsePlayerResponse("https://youtu.be/dQw4w9WgXcQ", blockedJson))

        val cipherOnlyJson = """
            {
              "playabilityStatus": {"status": "OK"},
              "videoDetails": {"title": "Ciphered"},
              "streamingData": {
                "adaptiveFormats": [
                  {"itag": 137, "signatureCipher": "s=abc", "mimeType": "video/mp4; codecs=\"avc1.640028\"", "height": 1080}
                ]
              }
            }
        """.trimIndent()
        assertNull(YouTubeFallback.parsePlayerResponse("https://youtu.be/dQw4w9WgXcQ", cipherOnlyJson))
        assertEquals("VISIONOS", YouTubeFallback.DEFAULT_CLIENTS.first().name)
        assertEquals("IOS_PRODUCER", YouTubeFallback.DEFAULT_CLIENTS[1].name)
        assertFalse(YouTubeFallback.VISIONOS_CLIENT.userAgent.isBlank())
        assertFalse(YouTubeFallback.IOS_PRODUCER_CLIENT.userAgent.isBlank())
    }

    @Test
    fun buildPlayerPayload_includesClientMetadataAndCheckOkFlags() {
        val payload = YouTubeFallback.buildPlayerPayload("dQw4w9WgXcQ", YouTubeFallback.VISIONOS_CLIENT)
        val root = org.json.JSONObject(payload)
        assertEquals("dQw4w9WgXcQ", root.getString("videoId"))
        assertTrue(root.getBoolean("contentCheckOk"))
        assertTrue(root.getBoolean("racyCheckOk"))
        val client = root.getJSONObject("context").getJSONObject("client")
        assertEquals("VISIONOS", client.getString("clientName"))
        assertEquals(YouTubeFallback.VISIONOS_CLIENT.clientVersion, client.getString("clientVersion"))
    }
}
