package com.v2m.app.data

import android.content.Context
import android.net.Uri
import com.v2m.app.core.AudioExtractor
import com.v2m.app.core.ExtractionCancelledException
import com.v2m.app.domain.BatchProgress
import com.v2m.app.domain.ConversionSettings
import com.v2m.app.domain.ConversionStatus
import com.v2m.app.domain.TrimRange
import com.v2m.app.domain.VideoItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-scoped state holder connecting the Compose UI and Foreground ConversionService.
 * Zero database, zero DI framework overhead — minimal and crystal clear.
 */
object ConversionRepository {

    private val _items = MutableStateFlow<List<VideoItem>>(emptyList())
    val items: StateFlow<List<VideoItem>> = _items.asStateFlow()

    private val _settings = MutableStateFlow(ConversionSettings())
    val settings: StateFlow<ConversionSettings> = _settings.asStateFlow()

    private val _batchProgress = MutableStateFlow(BatchProgress())
    val batchProgress: StateFlow<BatchProgress> = _batchProgress.asStateFlow()

    private val cancelRequested = AtomicBoolean(false)

    fun addItems(newItems: List<VideoItem>) {
        if (newItems.isEmpty()) return
        _items.update { current ->
            val existingUris = current.mapTo(HashSet()) { it.uri }
            current + newItems.filterNot { it.uri in existingUris }
        }
    }

    fun removeItem(id: String) {
        if (_batchProgress.value.isRunning) return
        _items.update { list -> list.filterNot { it.id == id } }
    }

    fun clearAll() {
        if (_batchProgress.value.isRunning) return
        _items.value = emptyList()
        _batchProgress.value = BatchProgress()
    }

    fun updateOutputName(id: String, newName: String) {
        _items.update { list ->
            list.map { if (it.id == id) it.copy(outputBaseName = newName) else it }
        }
    }

    fun updateTrimRange(id: String, range: TrimRange?) {
        _items.update { list ->
            list.map { if (it.id == id) it.copy(trimRange = range) else it }
        }
    }

    fun updateSettings(transform: (ConversionSettings) -> ConversionSettings) {
        if (_batchProgress.value.isRunning) return
        _settings.update(transform)
    }

    fun requestCancel() {
        cancelRequested.set(true)
    }

    fun resetCancellation() {
        cancelRequested.set(false)
    }

    /**
     * Runs the active queue sequentially on a background thread (called by [ConversionService]).
     */
    fun runBatchBlocking(
        context: Context,
        onProgressNotification: (BatchProgress) -> Unit
    ) {
        val currentSettings = _settings.value
        val targets = _items.value.filter { it.hasAudio }
        if (targets.isEmpty()) return

        cancelRequested.set(false)
        val total = targets.size
        var completed = 0
        var failed = 0

        _items.update { list ->
            list.map { item ->
                if (item.hasAudio) item.copy(status = ConversionStatus.Queued) else item
            }
        }

        val workDir = File(context.cacheDir, "v2m_work").apply { mkdirs() }

        for ((index, item) in targets.withIndex()) {
            if (cancelRequested.get()) {
                markRemainingCancelled(targets.drop(index).map { it.id }.toSet())
                break
            }

            updateItemStatus(item.id, ConversionStatus.Processing(0f))
            val tempFile = File(workDir, "job_${item.id}.${currentSettings.format.extension}")

            val startProgress = BatchProgress(
                isRunning = true,
                currentIndex = index + 1,
                totalCount = total,
                currentItemName = item.outputBaseName,
                currentItemProgress = 0f,
                overallProgress = index.toFloat() / total.toFloat(),
                completedCount = completed,
                failedCount = failed
            )
            _batchProgress.value = startProgress
            onProgressNotification(startProgress)

            try {
                val result = AudioExtractor.extract(
                    context = context,
                    sourceUri = item.uri,
                    outputFile = tempFile,
                    title = item.outputBaseName,
                    settings = currentSettings,
                    trimRange = item.effectiveTrimRange,
                    totalDurationMs = item.durationMs,
                    isCancelled = cancelRequested,
                    onProgress = { progress, usedCopy ->
                        updateItemStatus(item.id, ConversionStatus.Processing(progress, usedCopy))
                        val bp = BatchProgress(
                            isRunning = true,
                            currentIndex = index + 1,
                            totalCount = total,
                            currentItemName = item.outputBaseName,
                            currentItemProgress = progress,
                            overallProgress = (index + progress) / total.toFloat(),
                            completedCount = completed,
                            failedCount = failed
                        )
                        _batchProgress.value = bp
                        onProgressNotification(bp)
                    }
                )

                val saved = AudioStorage.saveToMusicLibrary(
                    context = context,
                    sourceFile = result.outputFile,
                    desiredBaseName = item.outputBaseName,
                    format = currentSettings.format
                )
                completed++
                updateItemStatus(
                    item.id,
                    ConversionStatus.Completed(
                        outputUri = saved.uri,
                        outputFileName = saved.displayName,
                        outputMimeType = currentSettings.format.mimeType,
                        outputSizeBytes = saved.sizeBytes,
                        usedStreamCopy = result.usedStreamCopy
                    )
                )
            } catch (_: ExtractionCancelledException) {
                updateItemStatus(item.id, ConversionStatus.Cancelled)
                markRemainingCancelled(targets.drop(index + 1).map { it.id }.toSet())
                break
            } catch (e: Throwable) {
                failed++
                updateItemStatus(
                    item.id,
                    ConversionStatus.Failed(e.message ?: "Conversion failed")
                )
            } finally {
                tempFile.delete()
            }
        }

        _batchProgress.value = BatchProgress(
            isRunning = false,
            currentIndex = total,
            totalCount = total,
            overallProgress = 1f,
            completedCount = completed,
            failedCount = failed
        )
    }

    private fun updateItemStatus(id: String, status: ConversionStatus) {
        _items.update { list ->
            list.map { if (it.id == id) it.copy(status = status) else it }
        }
    }

    private fun markRemainingCancelled(ids: Set<String>) {
        if (ids.isEmpty()) return
        _items.update { list ->
            list.map { if (it.id in ids) it.copy(status = ConversionStatus.Cancelled) else it }
        }
    }

    fun hasPendingAudioItems(): Boolean = _items.value.any { it.hasAudio }

    fun resetFailedOrCompletedToIdle(uris: List<Uri>) {
        val set = uris.toSet()
        _items.update { list ->
            list.map { if (it.uri in set) it.copy(status = ConversionStatus.Idle) else it }
        }
    }
}
