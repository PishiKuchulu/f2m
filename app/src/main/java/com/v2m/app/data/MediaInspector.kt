package com.v2m.app.data

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.v2m.app.core.FilenameUtils
import com.v2m.app.domain.VideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object MediaInspector {

    suspend fun inspectVideo(context: Context, uri: Uri): VideoItem = withContext(Dispatchers.IO) {
        var displayName = "video"
        var fileSize = 0L

        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                    displayName = cursor.getString(nameIdx)
                }
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    fileSize = cursor.getLong(sizeIdx)
                }
            }
        }

        val baseName = FilenameUtils.sanitizeBaseName(FilenameUtils.stripExtension(displayName))
        var durationMs = 0L
        var hasAudio = false
        var audioMime: String? = null
        var sampleRate = 0
        var channelCount = 0

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    hasAudio = true
                    audioMime = mime
                    if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    }
                    if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    if (format.containsKey(MediaFormat.KEY_DURATION)) {
                        durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000L
                    }
                    break
                }
            }
        } catch (_: Throwable) {
            // Fall back to MediaMetadataRetriever below
        } finally {
            runCatching { extractor.release() }
        }

        var thumbnail: Bitmap? = null
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            if (durationMs <= 0L) {
                durationMs = retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
            }
            if (!hasAudio) {
                val hasAudioMeta = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                hasAudio = hasAudioMeta.equals("yes", ignoreCase = true)
            }
            val thumbTimeUs = if (durationMs > 2000L) 1_000_000L else 0L
            thumbnail = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    thumbTimeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    160,
                    160
                )
            } else {
                retriever.getFrameAtTime(thumbTimeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
        } catch (_: Throwable) {
            // Non-fatal: item still renders with placeholder icon
        } finally {
            runCatching { retriever.release() }
        }

        VideoItem(
            uri = uri,
            originalName = displayName,
            outputBaseName = baseName,
            durationMs = durationMs,
            fileSizeBytes = fileSize,
            hasAudio = hasAudio,
            audioMimeType = audioMime,
            sampleRate = sampleRate,
            channelCount = channelCount,
            thumbnail = thumbnail
        )
    }

    /**
     * Extracts evenly spaced small video frames for the visual trim strip.
     */
    suspend fun loadTimelineThumbnails(
        context: Context,
        uri: Uri,
        durationMs: Long,
        count: Int = 8
    ): List<Bitmap> = withContext(Dispatchers.IO) {
        if (durationMs <= 0L || count <= 0) return@withContext emptyList()
        val frames = ArrayList<Bitmap>(count)
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val stepUs = (durationMs * 1000L) / count
            for (i in 0 until count) {
                val timeUs = (i * stepUs + stepUs / 2L).coerceAtLeast(0L)
                val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        timeUs,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        120,
                        120
                    )
                } else {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
                if (bmp != null) frames.add(bmp)
            }
        } catch (_: Throwable) {
            // Keep whatever frames succeeded
        } finally {
            runCatching { retriever.release() }
        }
        frames
    }
}
