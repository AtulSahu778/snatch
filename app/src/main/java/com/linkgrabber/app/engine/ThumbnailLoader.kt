package com.linkgrabber.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Ultra-lightweight thumbnail loader using HttpURLConnection + BitmapFactory + LruCache.
 * Zero external image library dependencies.
 */
object ThumbnailLoader {
    private const val MAX_WIDTH = 360
    private val memCache = object : LruCache<String, Bitmap>(16) {}

    suspend fun load(context: Context, url: String?): Bitmap? {
        if (url.isNullOrBlank()) return null
        memCache.get(url)?.let { return it }

        return withContext(Dispatchers.IO) {
            runCatching {
                val diskDir = File(context.cacheDir, "thumbs").apply { if (!exists()) mkdirs() }
                val diskFile = File(diskDir, sha256(url) + ".img")

                val bytes = if (diskFile.exists() && diskFile.length() > 0) {
                    diskFile.readBytes()
                } else {
                    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 6000
                        readTimeout = 6000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "Mozilla/5.0")
                    }
                    try {
                        if (conn.responseCode !in 200..299) return@runCatching null
                        val downloaded = conn.inputStream.use { it.readBytes() }
                        runCatching { diskFile.writeBytes(downloaded) }
                        downloaded
                    } finally {
                        conn.disconnect()
                    }
                }

                decodeScaled(bytes)?.also { bmp ->
                    memCache.put(url, bmp)
                }
            }.getOrNull()
        }
    }

    private fun decodeScaled(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (bounds.outWidth / sampleSize > MAX_WIDTH * 2) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }
}
