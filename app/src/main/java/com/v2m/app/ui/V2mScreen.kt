package com.v2m.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.v2m.app.R
import com.v2m.app.core.FilenameUtils
import com.v2m.app.domain.AudioFormat
import com.v2m.app.domain.ConversionStatus
import com.v2m.app.domain.VideoItem
import com.v2m.app.ui.components.SettingsBottomSheet
import com.v2m.app.ui.components.TrimBottomSheet
import com.v2m.app.ui.components.VideoQueueCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun V2mScreen(viewModel: MainViewModel) {
    val context = LocalContext.current
    val items by viewModel.items.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val batchProgress by viewModel.batchProgress.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val isLoadingVideos by viewModel.isLoadingVideos.collectAsStateWithLifecycle()

    var trimTarget by remember { mutableStateOf<VideoItem?>(null) }
    var renameTarget by remember { mutableStateOf<VideoItem?>(null) }
    var showSettings by remember { mutableStateOf(false) }

    val availableFormats = remember { AudioFormat.availableFormats() }
    val convertibleCount = remember(items) { items.count { it.hasAudio } }

    val pickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addVideoUris(uris)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.startExtraction()
    }

    val storagePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startExtraction()
        } else {
            Toast.makeText(
                context,
                context.getString(R.string.error_storage_permission),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun requestStartExtraction() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                return
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        viewModel.startExtraction()
    }

    fun playCompleted(status: ConversionStatus.Completed) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(status.outputUri, status.outputMimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            Toast.makeText(context, context.getString(R.string.error_no_player), Toast.LENGTH_SHORT).show()
        }
    }

    fun shareCompleted(status: ConversionStatus.Completed) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = status.outputMimeType
            putExtra(Intent.EXTRA_STREAM, status.outputUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, status.outputFileName))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.GraphicEq,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge
                        )
                    }
                },
                actions = {
                    if (items.isNotEmpty() && !batchProgress.isRunning) {
                        IconButton(onClick = { pickerLauncher.launch("video/*") }) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = stringResource(R.string.action_add_videos)
                            )
                        }
                        IconButton(onClick = { viewModel.clearAll() }) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteSweep,
                                contentDescription = stringResource(R.string.action_clear_all)
                            )
                        }
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = stringResource(R.string.settings_title)
                        )
                    }
                }
            )
        },
        bottomBar = {
            if (items.isNotEmpty()) {
                val estimatedBytes = remember(items, settings) {
                    items.filter { it.hasAudio }.sumOf {
                        FilenameUtils.estimateOutputSizeBytes(
                            durationMs = it.effectiveDurationMs,
                            extension = settings.format.extension,
                            bitrateKbps = if (settings.bitrateKbps > 0) settings.bitrateKbps else 192,
                            sampleRate = it.sampleRate,
                            channels = if (settings.mono) 1 else it.channelCount
                        )
                    }
                }
                ControlBottomBar(
                    availableFormats = availableFormats,
                    selectedFormat = settings.format,
                    selectedBitrate = settings.bitrateKbps,
                    mono = settings.mono,
                    convertibleCount = convertibleCount,
                    estimatedTotalBytes = estimatedBytes,
                    batchProgress = batchProgress,
                    onSelectFormat = { viewModel.selectFormat(it) },
                    onSelectBitrate = { viewModel.selectBitrate(it) },
                    onStart = { requestStartExtraction() },
                    onCancel = { viewModel.cancelExtraction() }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AnimatedVisibility(visible = isLoadingVideos, enter = fadeIn(), exit = fadeOut()) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (items.isEmpty()) {
                EmptyState(
                    onPickVideos = { pickerLauncher.launch("video/*") },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (batchProgress.isRunning && batchProgress.totalCount > 1) {
                        item(key = "batch_banner") {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = stringResource(
                                                R.string.notif_converting_batch,
                                                batchProgress.currentIndex,
                                                batchProgress.totalCount
                                            ),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                        Text(
                                            text = "${(batchProgress.overallProgress * 100).toInt()}%",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                    LinearProgressIndicator(
                                        progress = { batchProgress.overallProgress.coerceIn(0f, 1f) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(5.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                    )
                                }
                            }
                        }
                    }

                    items(items = items, key = { it.id }) { video ->
                        VideoQueueCard(
                            item = video,
                            targetExtension = settings.format.extension,
                            isRunning = batchProgress.isRunning,
                            onRename = { renameTarget = video },
                            onTrim = { trimTarget = video },
                            onRemove = { viewModel.removeItem(video.id) },
                            onPlayOutput = { playCompleted(it) },
                            onShareOutput = { shareCompleted(it) }
                        )
                    }

                    item { Spacer(Modifier.height(8.dp)) }
                }
            }
        }
    }

    trimTarget?.let { target ->
        TrimBottomSheet(
            item = target,
            onDismiss = { trimTarget = null },
            onApply = { range ->
                viewModel.applyTrim(target.id, range)
                trimTarget = null
            }
        )
    }

    renameTarget?.let { target ->
        RenameDialog(
            initialName = target.outputBaseName,
            extension = settings.format.extension,
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                viewModel.renameItem(target.id, newName)
                renameTarget = null
            }
        )
    }

    if (showSettings) {
        SettingsBottomSheet(
            themeMode = themeMode,
            mono = settings.mono,
            isConverting = batchProgress.isRunning,
            onSelectTheme = { viewModel.setThemeMode(it) },
            onToggleMono = { viewModel.setMono(it) },
            onDismiss = { showSettings = false }
        )
    }
}

@Composable
private fun EmptyState(
    onPickVideos: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
            modifier = Modifier.size(88.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.Audiotrack,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(42.dp)
                )
            }
        }

        Spacer(Modifier.height(22.dp))

        Text(
            text = stringResource(R.string.empty_title),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(8.dp))

        Text(
            text = stringResource(R.string.empty_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(24.dp))

        Button(
            onClick = onPickVideos,
            shape = RoundedCornerShape(14.dp),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.action_select_videos))
        }

        Spacer(Modifier.height(16.dp))

        Text(
            text = stringResource(R.string.empty_privacy_badge),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun ControlBottomBar(
    availableFormats: List<AudioFormat>,
    selectedFormat: AudioFormat,
    selectedBitrate: Int,
    mono: Boolean,
    convertibleCount: Int,
    estimatedTotalBytes: Long,
    batchProgress: com.v2m.app.domain.BatchProgress,
    onSelectFormat: (AudioFormat) -> Unit,
    onSelectBitrate: (Int) -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 4.dp,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Format chips row
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    availableFormats.forEach { format ->
                        FilterChip(
                            selected = format == selectedFormat,
                            enabled = !batchProgress.isRunning,
                            onClick = { onSelectFormat(format) },
                            label = {
                                Text(
                                    text = format.displayLabel,
                                    fontWeight = if (format == selectedFormat) FontWeight.SemiBold else FontWeight.Medium
                                )
                            }
                        )
                    }
                }
            }

            // Quality chips / lossless note + rough total size estimate
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val options = selectedFormat.qualityOptions
                if (options.isNotEmpty()) {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            options.forEach { bitrate ->
                                val label = if (bitrate == 0) {
                                    stringResource(R.string.quality_copy)
                                } else {
                                    "${bitrate}k"
                                }
                                FilterChip(
                                    selected = selectedBitrate == bitrate,
                                    enabled = !batchProgress.isRunning,
                                    onClick = { onSelectBitrate(bitrate) },
                                    label = { Text(label, style = MaterialTheme.typography.labelMedium) }
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = when (selectedFormat) {
                            AudioFormat.WAV -> stringResource(R.string.quality_wav_desc)
                            AudioFormat.FLAC -> stringResource(R.string.quality_flac_desc)
                            else -> ""
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (estimatedTotalBytes > 0L) {
                    Spacer(Modifier.width(8.dp))
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(
                            text = (if (mono) "Mono · " else "") + "≈ ${FilenameUtils.formatFileSize(estimatedTotalBytes)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Primary Extract / Cancel action
            if (batchProgress.isRunning) {
                Button(
                    onClick = onCancel,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_cancel))
                }
            } else {
                Button(
                    onClick = onStart,
                    enabled = convertibleCount > 0,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                ) {
                    Text(
                        text = if (convertibleCount > 1) {
                            stringResource(R.string.action_extract_batch, convertibleCount)
                        } else {
                            stringResource(R.string.action_extract_single)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun RenameDialog(
    initialName: String,
    extension: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember(initialName) { mutableStateOf(initialName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rename_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                suffix = { Text(".$extension") },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(text) },
                enabled = text.isNotBlank()
            ) {
                Text(stringResource(R.string.action_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
