package com.v2m.app.domain

import android.os.Build

enum class AudioFormat(
    val extension: String,
    val mimeType: String,
    val displayLabel: String,
    val minApiLevel: Int = 26,
    val defaultBitrateKbps: Int = 0
) {
    MP3(
        extension = "mp3",
        mimeType = "audio/mpeg",
        displayLabel = "MP3",
        minApiLevel = 26,
        defaultBitrateKbps = 192
    ),
    M4A(
        extension = "m4a",
        mimeType = "audio/mp4",
        displayLabel = "M4A",
        minApiLevel = 26,
        defaultBitrateKbps = 0 // 0 = Stream Copy when source is AAC (lossless & instant)
    ),
    WAV(
        extension = "wav",
        mimeType = "audio/wav",
        displayLabel = "WAV",
        minApiLevel = 26,
        defaultBitrateKbps = 0
    ),
    FLAC(
        extension = "flac",
        mimeType = "audio/flac",
        displayLabel = "FLAC",
        minApiLevel = 26,
        defaultBitrateKbps = 0
    ),
    OGG(
        extension = "ogg",
        mimeType = "audio/ogg",
        displayLabel = "OGG",
        minApiLevel = 29, // Android MediaCodec Opus encoder available from API 29
        defaultBitrateKbps = 128
    );

    val isSupportedOnDevice: Boolean
        get() = Build.VERSION.SDK_INT >= minApiLevel

    val qualityOptions: List<Int>
        get() = when (this) {
            MP3 -> listOf(128, 192, 256, 320)
            M4A -> listOf(0, 128, 192, 256) // 0 represents instant lossless AAC copy
            OGG -> listOf(64, 96, 128, 192)
            WAV -> emptyList()
            FLAC -> emptyList()
        }

    fun isStreamCopy(bitrateKbps: Int): Boolean =
        this == M4A && bitrateKbps == 0

    companion object {
        fun availableFormats(): List<AudioFormat> =
            entries.filter { it.isSupportedOnDevice }
    }
}

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

data class ConversionSettings(
    val format: AudioFormat = AudioFormat.MP3,
    val bitrateKbps: Int = AudioFormat.MP3.defaultBitrateKbps,
    val mono: Boolean = false
)
