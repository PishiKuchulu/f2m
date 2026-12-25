package com.v2m.app.ui.components

import android.graphics.Bitmap
import android.media.MediaPlayer
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.v2m.app.R
import com.v2m.app.core.FilenameUtils
import com.v2m.app.data.MediaInspector
import com.v2m.app.domain.TrimRange
import com.v2m.app.domain.VideoItem
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrimBottomSheet(
    item: VideoItem,
    onDismiss: () -> Unit,
    onApply: (TrimRange?) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val totalMs = item.durationMs.coerceAtLeast(1_000L)
    val minGapMs = minOf(1_000L, totalMs)

    var startMs by remember(item.id) {
        mutableStateOf(item.trimRange?.startMs?.coerceIn(0L, totalMs) ?: 0L)
    }
    var endMs by remember(item.id) {
        mutableStateOf(item.trimRange?.endMs?.coerceIn(minGapMs, totalMs) ?: totalMs)
    }
    var thumbnails by remember(item.id) { mutableStateOf<List<Bitmap>>(emptyList()) }
    var isPreviewPlaying by remember { mutableStateOf(false) }

    val mediaPlayer = remember(item.id) { MediaPlayer() }
    var playerPrepared by remember(item.id) { mutableStateOf(false) }

    LaunchedEffect(item.id) {
        thumbnails = MediaInspector.loadTimelineThumbnails(context, item.uri, totalMs, count = 8)
    }

    DisposableEffect(item.id) {
        runCatching {
            mediaPlayer.setDataSource(context, item.uri)
            mediaPlayer.setOnPreparedListener {
                playerPrepared = true
            }
            mediaPlayer.setOnCompletionListener {
                isPreviewPlaying = false
            }
            mediaPlayer.prepareAsync()
        }
        onDispose {
            runCatching {
                if (mediaPlayer.isPlaying) mediaPlayer.stop()
            }
            runCatching { mediaPlayer.release() }
        }
    }

    LaunchedEffect(isPreviewPlaying, endMs) {
        while (isPreviewPlaying) {
            val pos = runCatching { mediaPlayer.currentPosition.toLong() }.getOrDefault(0L)
            if (pos >= endMs) {
                runCatching { mediaPlayer.pause() }
                isPreviewPlaying = false
                break
            }
            delay(100L)
        }
    }

    fun togglePreview() {
        if (!playerPrepared) return
        if (isPreviewPlaying) {
            runCatching { mediaPlayer.pause() }
            isPreviewPlaying = false
        } else {
            runCatching {
                mediaPlayer.seekTo(startMs.toInt())
                mediaPlayer.start()
                isPreviewPlaying = true
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.trim_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = item.outputBaseName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(
                            text = FilenameUtils.formatDuration((endMs - startMs).coerceAtLeast(0L)),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // Visual thumbnail filmstrip with highlighted active window (always LTR time axis)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    ) {
                        if (thumbnails.isNotEmpty()) {
                            Row(modifier = Modifier.fillMaxSize()) {
                                thumbnails.forEach { bmp ->
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                    )
                                }
                            }
                        }

                        val startFraction = (startMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
                        val endFraction = (endMs.toFloat() / totalMs.toFloat()).coerceIn(startFraction, 1f)
                        Row(modifier = Modifier.fillMaxSize()) {
                            if (startFraction > 0f) {
                                Box(
                                    modifier = Modifier
                                        .weight(startFraction)
                                        .fillMaxHeight()
                                        .background(Color.Black.copy(alpha = 0.62f))
                                )
                            }
                            val selectedWeight = (endFraction - startFraction).coerceAtLeast(0.01f)
                            Box(
                                modifier = Modifier
                                    .weight(selectedWeight)
                                    .fillMaxHeight()
                                    .border(
                                        width = 2.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                        shape = RoundedCornerShape(4.dp)
                                    )
                            )
                            val tailWeight = (1f - endFraction).coerceAtLeast(0f)
                            if (tailWeight > 0f) {
                                Box(
                                    modifier = Modifier
                                        .weight(tailWeight)
                                        .fillMaxHeight()
                                        .background(Color.Black.copy(alpha = 0.62f))
                                )
                            }
                        }
                    }

                    RangeSlider(
                        value = startMs.toFloat()..endMs.toFloat(),
                        valueRange = 0f..totalMs.toFloat(),
                        onValueChange = { range ->
                            if (isPreviewPlaying) {
                                runCatching { mediaPlayer.pause() }
                                isPreviewPlaying = false
                            }
                            val newStart = range.start.toLong()
                            val newEnd = range.endInclusive.toLong()
                            if (newEnd - newStart >= minGapMs) {
                                startMs = newStart
                                endMs = newEnd
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Fine nudge controls for Start / End
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                NudgeControl(
                    label = stringResource(R.string.trim_start),
                    timeMs = startMs,
                    onMinus = {
                        startMs = (startMs - 1_000L).coerceAtLeast(0L)
                    },
                    onPlus = {
                        startMs = (startMs + 1_000L).coerceAtMost(endMs - minGapMs)
                    },
                    modifier = Modifier.weight(1f)
                )
                NudgeControl(
                    label = stringResource(R.string.trim_end),
                    timeMs = endMs,
                    onMinus = {
                        endMs = (endMs - 1_000L).coerceAtLeast(startMs + minGapMs)
                    },
                    onPlus = {
                        endMs = (endMs + 1_000L).coerceAtMost(totalMs)
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            // Preview + Reset + Apply row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalIconButton(
                    onClick = { togglePreview() },
                    enabled = playerPrepared,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = if (isPreviewPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(R.string.action_preview)
                    )
                }

                OutlinedButton(
                    onClick = {
                        startMs = 0L
                        endMs = totalMs
                    },
                    modifier = Modifier.height(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_reset))
                }

                Button(
                    onClick = {
                        val candidate = TrimRange(startMs = startMs, endMs = endMs)
                        onApply(candidate.takeUnless { it.isFullRange(totalMs) })
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text(stringResource(R.string.action_apply))
                }
            }
        }
    }
}

@Composable
private fun NudgeControl(
    label: String,
    timeMs: Long,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilledTonalIconButton(
                        onClick = onMinus,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Remove,
                            contentDescription = "-1s",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Text(
                        text = FilenameUtils.formatDuration(timeMs),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    FilledTonalIconButton(
                        onClick = onPlus,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "+1s",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}
