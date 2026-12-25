package com.v2m.app.core

import java.util.Locale

object FilenameUtils {

    private val INVALID_CHARS = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
    private val MULTI_SPACE = Regex("\\s+")

    /**
     * Removes the file extension if present, preserving dots inside the title
     * (e.g. "clip.2026.final.mp4" -> "clip.2026.final").
     */
    fun stripExtension(name: String): String {
        val trimmed = name.trim()
        val lastDot = trimmed.lastIndexOf('.')
        return if (lastDot > 0) trimmed.substring(0, lastDot) else trimmed
    }

    /**
     * Sanitizes a user-supplied base filename for safe storage across Android
     * filesystems and MediaStore while fully keeping Persian/Unicode characters.
     */
    fun sanitizeBaseName(raw: String, fallback: String = "audio"): String {
        val cleaned = raw
            .replace(INVALID_CHARS, "_")
            .replace(MULTI_SPACE, " ")
            .trim()
            .trimEnd('.', ' ', '_')
        val bounded = if (cleaned.length > 100) cleaned.substring(0, 100).trimEnd('.', ' ', '_') else cleaned
        return bounded.ifBlank { fallback }
    }

    /**
     * Picks a non-colliding display filename given a set of existing filenames
     * (case-insensitive comparison).
     */
    fun resolveUniqueFileName(
        baseName: String,
        extension: String,
        existingNames: Set<String>
    ): String {
        val safeBase = sanitizeBaseName(baseName)
        val normalizedExisting = existingNames.map { it.lowercase(Locale.ROOT) }.toSet()
        val candidate = "$safeBase.$extension"
        if (candidate.lowercase(Locale.ROOT) !in normalizedExisting) {
            return candidate
        }
        var index = 1
        while (true) {
            val numbered = "$safeBase ($index).$extension"
            if (numbered.lowercase(Locale.ROOT) !in normalizedExisting) {
                return numbered
            }
            index++
        }
    }

    /**
     * Formats milliseconds as mm:ss or hh:mm:ss.
     */
    fun formatDuration(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L) + 500L) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    /**
     * Formats byte size cleanly (B / KB / MB / GB).
     */
    fun formatFileSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "$safe B"
            safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
            safe < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
        }
    }

    /**
     * Short readable codec name for display chips (e.g. "audio/mp4a-latm" -> "AAC").
     */
    fun friendlyCodecName(mimeType: String?): String = when (mimeType?.lowercase(Locale.ROOT)) {
        "audio/mp4a-latm", "audio/aac" -> "AAC"
        "audio/mpeg" -> "MP3"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/flac" -> "FLAC"
        "audio/raw" -> "PCM"
        "audio/ac3" -> "AC3"
        "audio/eac3" -> "EAC3"
        "audio/amr-wb", "audio/3gpp" -> "AMR"
        null, "" -> "Unknown"
        else -> mimeType.substringAfter('/').uppercase(Locale.ROOT)
    }

    /**
     * Estimates uncompressed WAV output size in bytes for preview hints.
     */
    fun estimateOutputSizeBytes(
        durationMs: Long,
        extension: String,
        bitrateKbps: Int,
        sampleRate: Int,
        channels: Int
    ): Long {
        if (durationMs <= 0L) return 0L
        val seconds = durationMs / 1000.0
        return when (extension.lowercase(Locale.ROOT)) {
            "wav" -> {
                val sr = if (sampleRate > 0) sampleRate else 44100
                val ch = if (channels > 0) channels.coerceAtMost(2) else 2
                (seconds * sr * ch * 2).toLong() + 44L
            }
            "flac" -> {
                val sr = if (sampleRate > 0) sampleRate else 44100
                val ch = if (channels > 0) channels.coerceAtMost(2) else 2
                (seconds * sr * ch * 2 * 0.55).toLong()
            }
            else -> {
                val kbps = if (bitrateKbps > 0) bitrateKbps else 192
                ((kbps * 1000.0 / 8.0) * seconds).toLong()
            }
        }
    }
}
