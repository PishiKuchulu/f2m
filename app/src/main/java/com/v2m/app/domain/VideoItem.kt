package com.v2m.app.domain

import android.graphics.Bitmap
import android.net.Uri
import java.util.UUID

data class TrimRange(
    val startMs: Long,
    val endMs: Long
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)

    fun isFullRange(totalDurationMs: Long): Boolean {
        if (totalDurationMs <= 0L) return true
        return startMs <= 100L && endMs >= totalDurationMs - 100L
    }
}

sealed interface ConversionStatus {
    data object Idle : ConversionStatus
    data object Queued : ConversionStatus
    data class Processing(val progress: Float, val usedStreamCopy: Boolean = false) : ConversionStatus
    data class Completed(
        val outputUri: Uri,
        val outputFileName: String,
        val outputMimeType: String,
        val outputSizeBytes: Long,
        val usedStreamCopy: Boolean = false
    ) : ConversionStatus
    data class Failed(val errorMessage: String) : ConversionStatus
    data object Cancelled : ConversionStatus
}

data class VideoItem(
    val id: String = UUID.randomUUID().toString(),
    val uri: Uri,
    val originalName: String,
    val outputBaseName: String,
    val durationMs: Long = 0L,
    val fileSizeBytes: Long = 0L,
    val hasAudio: Boolean = true,
    val audioMimeType: String? = null,
    val sampleRate: Int = 0,
    val channelCount: Int = 0,
    val trimRange: TrimRange? = null,
    val thumbnail: Bitmap? = null,
    val status: ConversionStatus = ConversionStatus.Idle
) {
    val effectiveTrimRange: TrimRange?
        get() = trimRange?.takeUnless { it.isFullRange(durationMs) }

    val effectiveDurationMs: Long
        get() = effectiveTrimRange?.durationMs ?: durationMs

    val isAacSource: Boolean
        get() = audioMimeType == "audio/mp4a-latm"
}

data class BatchProgress(
    val isRunning: Boolean = false,
    val currentIndex: Int = 0,
    val totalCount: Int = 0,
    val currentItemName: String = "",
    val currentItemProgress: Float = 0f,
    val overallProgress: Float = 0f,
    val completedCount: Int = 0,
    val failedCount: Int = 0
)
