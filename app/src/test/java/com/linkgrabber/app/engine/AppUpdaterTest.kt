package com.linkgrabber.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun normalizeRepoSlug_extractsOwnerAndRepo() {
        assertEquals("AtulSahu778/snatch", AppUpdater.normalizeRepoSlug("https://github.com/AtulSahu778/snatch"))
        assertEquals("AtulSahu778/snatch", AppUpdater.normalizeRepoSlug("https://github.com/AtulSahu778/snatch.git/"))
        assertEquals("AtulSahu778/snatch", AppUpdater.normalizeRepoSlug(" AtulSahu778/snatch/ "))
    }

    @Test
    fun compareVersions_handlesSemverAndPrefixes() {
        assertTrue(AppUpdater.compareVersions("v1.0.1", "1.0.0") > 0)
        assertTrue(AppUpdater.compareVersions("v1.10.0", "1.2.0") > 0)
        assertEquals(0, AppUpdater.compareVersions("v1.0.0", "1.0.0"))
        assertTrue(AppUpdater.compareVersions("v0.9.8", "1.0.0") < 0)
        assertTrue(AppUpdater.compareVersions("1.0.1-beta", "1.0.1") < 0)
    }

    @Test
    fun parseReleasesJson_extractsApkReleasesAndSkipsDraftsOrEmpty() {
        val sampleJson = """
            [
              {
                "tag_name": "v1.0.2",
                "name": "Snatch 1.0.2",
                "body": "OTA speed boost",
                "draft": false,
                "prerelease": false,
                "published_at": "2026-12-17T10:00:00Z",
                "assets": [
                  {
                    "name": "Snatch-1.0.2-debug.apk",
                    "size": 1000,
                    "browser_download_url": "https://github.com/AtulSahu778/snatch/releases/download/v1.0.2/Snatch-1.0.2-debug.apk"
                  },
                  {
                    "name": "Snatch-1.0.2-arm64.apk",
                    "size": 45000000,
                    "browser_download_url": "https://github.com/AtulSahu778/snatch/releases/download/v1.0.2/Snatch-1.0.2-arm64.apk"
                  }
                ]
              },
              {
                "tag_name": "v1.0.3-draft",
                "draft": true,
                "assets": [
                  {
                    "name": "Snatch-1.0.3.apk",
                    "size": 45000000,
                    "browser_download_url": "https://example.com/draft.apk"
                  }
                ]
              },
              {
                "tag_name": "v1.0.0",
                "name": "Initial",
                "draft": false,
                "assets": [
                  {
                    "name": "source.zip",
                    "size": 1000,
                    "browser_download_url": "https://example.com/source.zip"
                  }
                ]
              }
            ]
        """.trimIndent()

        val parsed = AppUpdater.parseReleasesJson(sampleJson)
        assertEquals(1, parsed.size)
        val r = parsed.first()
        assertEquals("v1.0.2", r.tagName)
        assertEquals("1.0.2", r.versionName)
        assertEquals("Snatch 1.0.2", r.title)
        assertEquals("OTA speed boost", r.releaseNotes)
        assertEquals("2026-12-17", r.publishedAt)
        assertEquals("Snatch-1.0.2-arm64.apk", r.apkName)
        assertEquals(45000000L, r.apkSizeBytes)
    }
}
