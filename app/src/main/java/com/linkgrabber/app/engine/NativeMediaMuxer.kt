package com.linkgrabber.app.engine

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max

/**
 * Zero-FFmpeg MP4 muxer built on Android's native MediaExtractor + MediaMuxer.
 * Copies H.264/AVC video and AAC audio tracks with exact presentation timestamps
 * without transcoding.
 */
object NativeMediaMuxer {
    private const val DEFAULT_BUFFER_SIZE = 2 * 1024 * 1024 // 2 MB
    private const val MAX_BUFFER_SIZE = 8 * 1024 * 1024 // 8 MB

    fun mux(
        videoFile: File,
        audioFile: File,
        outputFile: File,
        isCancelled: () -> Boolean = { false }
    ) {
        var videoExtractor: MediaExtractor? = null
        var audioExtractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null

        try {
            videoExtractor = MediaExtractor().apply { setDataSource(videoFile.absolutePath) }
            audioExtractor = MediaExtractor().apply { setDataSource(audioFile.absolutePath) }

            val videoTrackIdx = findTrack(videoExtractor, "video/")
                ?: throw IllegalStateException("No video track found in ${videoFile.name}")
            val audioTrackIdx = findTrack(audioExtractor, "audio/")
                ?: throw IllegalStateException("No audio track found in ${audioFile.name}")

            videoExtractor.selectTrack(videoTrackIdx)
            audioExtractor.selectTrack(audioTrackIdx)

            val videoFormat = videoExtractor.getTrackFormat(videoTrackIdx)
            val audioFormat = audioExtractor.getTrackFormat(audioTrackIdx)

            val maxInput = max(
                videoFormat.getIntegerOrDefault(MediaFormat.KEY_MAX_INPUT_SIZE, DEFAULT_BUFFER_SIZE),
                audioFormat.getIntegerOrDefault(MediaFormat.KEY_MAX_INPUT_SIZE, DEFAULT_BUFFER_SIZE)
            ).coerceIn(DEFAULT_BUFFER_SIZE, MAX_BUFFER_SIZE)

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outVideoTrack = muxer.addTrack(videoFormat)
            val outAudioTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val buffer = ByteBuffer.allocateDirect(maxInput)
            copyTrack(videoExtractor, muxer, outVideoTrack, buffer, isCancelled)
            copyTrack(audioExtractor, muxer, outAudioTrack, buffer, isCancelled)
        } finally {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { videoExtractor?.release() }
            runCatching { audioExtractor?.release() }
        }
    }

    /**
     * Extracts the audio track from an MP4 container into an .m4a file without transcoding.
     */
    fun extractAudioOnly(
        inputFile: File,
        outputFile: File,
        isCancelled: () -> Boolean = { false }
    ) {
        var extractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null

        try {
            extractor = MediaExtractor().apply { setDataSource(inputFile.absolutePath) }
            val audioTrackIdx = findTrack(extractor, "audio/")
                ?: throw IllegalStateException("No audio track found in ${inputFile.name}")
            extractor.selectTrack(audioTrackIdx)

            val audioFormat = extractor.getTrackFormat(audioTrackIdx)
            val maxInput = audioFormat
                .getIntegerOrDefault(MediaFormat.KEY_MAX_INPUT_SIZE, DEFAULT_BUFFER_SIZE)
                .coerceIn(DEFAULT_BUFFER_SIZE, MAX_BUFFER_SIZE)

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outAudioTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val buffer = ByteBuffer.allocateDirect(maxInput)
            copyTrack(extractor, muxer, outAudioTrack, buffer, isCancelled)
        } finally {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { extractor?.release() }
        }
    }

    private fun findTrack(extractor: MediaExtractor, mimePrefix: String): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(mimePrefix)) return i
        }
        return null
    }

    private fun copyTrack(
        extractor: MediaExtractor,
        muxer: MediaMuxer,
        destTrackIndex: Int,
        buffer: ByteBuffer,
        isCancelled: () -> Boolean
    ) {
        val info = MediaCodec.BufferInfo()
        while (true) {
            if (isCancelled() || Thread.currentThread().isInterrupted) {
                throw InterruptedException("Muxing cancelled")
            }
            buffer.clear()
            val sampleSize = extractor.readSampleData(buffer, 0)
            if (sampleSize < 0) break

            info.offset = 0
            info.size = sampleSize
            info.presentationTimeUs = extractor.sampleTime
            @Suppress("WrongConstant")
            info.flags = extractor.sampleFlags
            muxer.writeSampleData(destTrackIndex, buffer, info)
            extractor.advance()
        }
    }

    private fun MediaFormat.getIntegerOrDefault(key: String, defaultValue: Int): Int =
        if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(defaultValue) else defaultValue
}
