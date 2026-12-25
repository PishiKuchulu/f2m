package com.v2m.app.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.v2m.app.core.FilenameUtils
import com.v2m.app.domain.AudioFormat
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

data class SavedAudio(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long
)

/**
 * Saves finished audio files safely to `Music/V2M/` with Scoped Storage (`MediaStore`)
 * on Android 10+ (no storage permission required) and legacy public dir on Android 8-9.
 */
object AudioStorage {

    const val RELATIVE_SUBDIR = "V2M"

    fun saveToMusicLibrary(
        context: Context,
        sourceFile: File,
        desiredBaseName: String,
        format: AudioFormat
    ): SavedAudio {
        val safeBase = FilenameUtils.sanitizeBaseName(desiredBaseName)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveWithMediaStore(context, sourceFile, safeBase, format)
        } else {
            saveLegacy(context, sourceFile, safeBase, format)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveWithMediaStore(
        context: Context,
        sourceFile: File,
        baseName: String,
        format: AudioFormat
    ): SavedAudio {
        val resolver = context.contentResolver
        val relativePath = "${Environment.DIRECTORY_MUSIC}/$RELATIVE_SUBDIR/"
        val existingNames = queryExistingNames(context, relativePath)
        val uniqueName = FilenameUtils.resolveUniqueFileName(baseName, format.extension, existingNames)

        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, uniqueName)
            put(MediaStore.Audio.Media.TITLE, FilenameUtils.stripExtension(uniqueName))
            put(MediaStore.Audio.Media.MIME_TYPE, format.mimeType)
            put(MediaStore.Audio.Media.RELATIVE_PATH, relativePath)
            put(MediaStore.Audio.Media.IS_MUSIC, 1)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }

        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val targetUri = resolver.insert(collection, values)
            ?: throw IllegalStateException("Could not create MediaStore entry")

        try {
            resolver.openOutputStream(targetUri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            } ?: throw IllegalStateException("Could not open output stream")

            val doneValues = ContentValues().apply {
                put(MediaStore.Audio.Media.IS_PENDING, 0)
            }
            resolver.update(targetUri, doneValues, null, null)
            return SavedAudio(
                uri = targetUri,
                displayName = uniqueName,
                sizeBytes = sourceFile.length()
            )
        } catch (e: Throwable) {
            runCatching { resolver.delete(targetUri, null, null) }
            throw e
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun queryExistingNames(context: Context, relativePath: String): Set<String> {
        val names = HashSet<String>()
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        context.contentResolver.query(
            collection,
            arrayOf(MediaStore.Audio.Media.DISPLAY_NAME),
            "${MediaStore.Audio.Media.RELATIVE_PATH} = ?",
            arrayOf(relativePath),
            null
        )?.use { cursor ->
            val idx = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
            while (cursor.moveToNext()) {
                if (idx >= 0 && !cursor.isNull(idx)) {
                    names.add(cursor.getString(idx))
                }
            }
        }
        return names
    }

    @Suppress("DEPRECATION")
    private fun saveLegacy(
        context: Context,
        sourceFile: File,
        baseName: String,
        format: AudioFormat
    ): SavedAudio {
        val musicRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
        val dir = File(musicRoot, RELATIVE_SUBDIR)
        if (!dir.exists() && !dir.mkdirs()) {
            throw IllegalStateException("Could not create Music/$RELATIVE_SUBDIR folder")
        }
        val existingNames = dir.list()?.toSet() ?: emptySet()
        val uniqueName = FilenameUtils.resolveUniqueFileName(baseName, format.extension, existingNames)
        val targetFile = File(dir, uniqueName)

        FileInputStream(sourceFile).use { input ->
            FileOutputStream(targetFile).use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        }

        MediaScannerConnection.scanFile(
            context,
            arrayOf(targetFile.absolutePath),
            arrayOf(format.mimeType),
            null
        )
        return SavedAudio(
            uri = Uri.fromFile(targetFile),
            displayName = uniqueName,
            sizeBytes = targetFile.length()
        )
    }
}
