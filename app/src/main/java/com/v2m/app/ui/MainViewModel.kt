package com.v2m.app.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.v2m.app.core.FilenameUtils
import com.v2m.app.data.ConversionRepository
import com.v2m.app.data.MediaInspector
import com.v2m.app.domain.AudioFormat
import com.v2m.app.domain.BatchProgress
import com.v2m.app.domain.ConversionSettings
import com.v2m.app.domain.ThemeMode
import com.v2m.app.domain.TrimRange
import com.v2m.app.domain.VideoItem
import com.v2m.app.service.ConversionService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val items: StateFlow<List<VideoItem>> = ConversionRepository.items
    val settings: StateFlow<ConversionSettings> = ConversionRepository.settings
    val batchProgress: StateFlow<BatchProgress> = ConversionRepository.batchProgress

    private val _themeMode = MutableStateFlow(loadThemeMode())
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _isLoadingVideos = MutableStateFlow(false)
    val isLoadingVideos: StateFlow<Boolean> = _isLoadingVideos.asStateFlow()

    init {
        // Restore user's preferred format/quality/mono settings
        val savedFormatName = prefs.getString(KEY_FORMAT, AudioFormat.MP3.name)
        val restoredFormat = AudioFormat.entries.firstOrNull {
            it.name == savedFormatName && it.isSupportedOnDevice
        } ?: AudioFormat.MP3
        val savedBitrate = prefs.getInt(KEY_BITRATE, restoredFormat.defaultBitrateKbps)
        val validBitrate = if (savedBitrate in restoredFormat.qualityOptions || restoredFormat.qualityOptions.isEmpty()) {
            savedBitrate
        } else {
            restoredFormat.defaultBitrateKbps
        }
        val savedMono = prefs.getBoolean(KEY_MONO, false)
        ConversionRepository.updateSettings {
            ConversionSettings(format = restoredFormat, bitrateKbps = validBitrate, mono = savedMono)
        }
    }

    fun addVideoUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            _isLoadingVideos.value = true
            try {
                val inspected = uris.map { uri -> MediaInspector.inspectVideo(ctx, uri) }
                ConversionRepository.addItems(inspected)
            } finally {
                _isLoadingVideos.value = false
            }
        }
    }

    fun removeItem(id: String) = ConversionRepository.removeItem(id)

    fun clearAll() = ConversionRepository.clearAll()

    fun renameItem(id: String, rawName: String) {
        val clean = FilenameUtils.sanitizeBaseName(rawName)
        ConversionRepository.updateOutputName(id, clean)
    }

    fun applyTrim(id: String, range: TrimRange?) {
        ConversionRepository.updateTrimRange(id, range)
    }

    fun selectFormat(format: AudioFormat) {
        if (!format.isSupportedOnDevice) return
        val defaultBitrate = format.defaultBitrateKbps
        ConversionRepository.updateSettings { current ->
            current.copy(format = format, bitrateKbps = defaultBitrate)
        }
        prefs.edit()
            .putString(KEY_FORMAT, format.name)
            .putInt(KEY_BITRATE, defaultBitrate)
            .apply()
    }

    fun selectBitrate(bitrateKbps: Int) {
        ConversionRepository.updateSettings { current ->
            current.copy(bitrateKbps = bitrateKbps)
        }
        prefs.edit().putInt(KEY_BITRATE, bitrateKbps).apply()
    }

    fun setMono(mono: Boolean) {
        ConversionRepository.updateSettings { current ->
            current.copy(mono = mono)
        }
        prefs.edit().putBoolean(KEY_MONO, mono).apply()
    }

    fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        prefs.edit().putString(KEY_THEME, mode.name).apply()
    }

    fun startExtraction() {
        if (!ConversionRepository.hasPendingAudioItems()) return
        ConversionService.start(getApplication())
    }

    fun cancelExtraction() {
        ConversionService.cancel(getApplication())
    }

    private fun loadThemeMode(): ThemeMode {
        val saved = prefs.getString(KEY_THEME, ThemeMode.SYSTEM.name)
        return ThemeMode.entries.firstOrNull { it.name == saved } ?: ThemeMode.SYSTEM
    }

    companion object {
        private const val PREFS_NAME = "v2m_prefs"
        private const val KEY_FORMAT = "format"
        private const val KEY_BITRATE = "bitrate"
        private const val KEY_MONO = "mono"
        private const val KEY_THEME = "theme_mode"
    }
}
