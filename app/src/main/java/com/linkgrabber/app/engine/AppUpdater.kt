package com.linkgrabber.app.engine

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val releaseNotes: String,
    val publishedAt: String,
    val apkName: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val isPrerelease: Boolean
)

/**
 * Checks GitHub Releases for app updates and previous APK versions, downloads APKs with progress,
 * saves archive APKs to Downloads/Snatch/Updates, and launches Android package installer for upgrades.
 */
object AppUpdater {
    private const val GITHUB_API_BASE = "https://api.github.com/repos"
    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    private val VERSION_NUM_REGEX = Regex("""(\d+(?:\.\d+)*)""")

    fun normalizeRepoSlug(raw: String): String {
        val cleaned = raw.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .trim('/')
            .removeSuffix(".git")
            .trim('/')
        val parts = cleaned.split('/').filter { it.isNotBlank() }
        return if (parts.size >= 2) "${parts[0]}/${parts[1]}" else cleaned
    }

    suspend fun fetchReleases(repoSlug: String): List<AppReleaseInfo> = withContext(Dispatchers.IO) {
        val slug = normalizeRepoSlug(repoSlug)
        require(slug.contains('/')) { "Use owner/repo format (e.g. AtulSahu778/snatch)" }
        val apiUrl = "$GITHUB_API_BASE/$slug/releases?per_page=25"
        val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 10000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Snatch-Android")
        }
        try {
            val code = conn.responseCode
            if (code == 404) {
                throw IllegalStateException("No GitHub Releases found for $slug")
            }
            if (code !in 200..299) {
                throw IllegalStateException("GitHub API returned HTTP $code")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            parseReleasesJson(body)
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseReleasesJson(jsonText: String): List<AppReleaseInfo> {
        val arr = JSONArray(jsonText)
        val releases = mutableListOf<AppReleaseInfo>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optBoolean("draft", false)) continue

            val tagName = obj.optString("tag_name").trim()
            if (tagName.isBlank()) continue

            val assets = obj.optJSONArray("assets") ?: continue
            val apkAsset = pickBestApkAsset(assets) ?: continue
            val apkUrl = apkAsset.optString("browser_download_url")
            if (!apkUrl.startsWith("http")) continue

            val versionName = tagName.trimStart('v', 'V').ifBlank { tagName }
            val rawName = obj.optString("name").trim().ifBlank { tagName }
            val notes = obj.optString("body").trim()
            val publishedDate = obj.optString("published_at").take(10)

            releases += AppReleaseInfo(
                tagName = tagName,
                versionName = versionName,
                title = rawName,
                releaseNotes = notes,
                publishedAt = publishedDate,
                apkName = apkAsset.optString("name").ifBlank { "Snatch-$versionName.apk" },
                apkUrl = apkUrl,
                apkSizeBytes = apkAsset.optLong("size", 0L).coerceAtLeast(0L),
                isPrerelease = obj.optBoolean("prerelease", false)
            )
        }
        return releases
    }

    private fun pickBestApkAsset(assets: JSONArray): org.json.JSONObject? {
        val apkAssets = (0 until assets.length())
            .mapNotNull { assets.optJSONObject(it) }
            .filter { it.optString("name").endsWith(".apk", ignoreCase = true) }
        if (apkAssets.isEmpty()) return null
        return apkAssets.firstOrNull {
            val n = it.optString("name").lowercase()
            n.contains("arm64") && !n.contains("debug")
        } ?: apkAssets.firstOrNull {
            !it.optString("name").lowercase().contains("debug")
        } ?: apkAssets.first()
    }

    /**
     * Returns >0 if [remote] is newer than [current], 0 if equal, <0 if older.
     */
    fun compareVersions(remote: String, current: String): Int {
        val rNums = extractNumericParts(remote)
        val cNums = extractNumericParts(current)
        val maxLen = maxOf(rNums.size, cNums.size)
        for (i in 0 until maxLen) {
            val r = rNums.getOrElse(i) { 0 }
            val c = cNums.getOrElse(i) { 0 }
            if (r != c) return r.compareTo(c)
        }
        val rPre = remote.contains('-')
        val cPre = current.contains('-')
        return when {
            !rPre && cPre -> 1
            rPre && !cPre -> -1
            else -> 0
        }
    }

    private fun extractNumericParts(version: String): List<Int> {
        val clean = version.trim().trimStart('v', 'V')
        val match = VERSION_NUM_REGEX.find(clean)?.groupValues?.getOrNull(1) ?: return listOf(0)
        return match.split('.').map { it.toIntOrNull() ?: 0 }
    }

    suspend fun downloadApkToCache(
        context: Context,
        release: AppReleaseInfo,
        onProgress: (percent: Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val otaDir = File(context.cacheDir, "ota_updates").apply {
            if (exists()) {
                listFiles()?.forEach { it.delete() }
            } else {
                mkdirs()
            }
        }
        val safeName = release.apkName.replace(Regex("""[\\/:*?"<>|\s]+"""), "_")
        val destFile = File(otaDir, safeName)

        val conn = (URL(release.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Snatch-Android")
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("Download failed (HTTP ${conn.responseCode})")
            }
            val total = conn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
            var copied = 0L
            var lastPct = -1
            val buf = ByteArray(64 * 1024)
            conn.inputStream.use { input ->
                destFile.outputStream().use { out ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        copied += read
                        if (total > 0L) {
                            val pct = ((copied * 100L) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
            onProgress(100)
            destFile
        } finally {
            conn.disconnect()
        }
    }

    fun saveApkToDownloads(context: Context, apkFile: File, release: AppReleaseInfo): SavedMediaResult {
        return StorageSaver.saveToDownloads(
            context = context,
            sourceFile = apkFile,
            rawTitle = "Snatch_${release.versionName}",
            ext = "apk",
            mimeType = APK_MIME_TYPE,
            subfolder = "Updates"
        )
    }

    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun buildInstallSettingsIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        )
    }

    fun launchApkInstall(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
