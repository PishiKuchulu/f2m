package com.v2m.app.core

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import com.naman14.androidlame.AndroidLame
import com.naman14.androidlame.LameBuilder
import com.naman14.androidlame.Mode
import com.v2m.app.domain.AudioFormat
import com.v2m.app.domain.ConversionSettings
import com.v2m.app.domain.TrimRange
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

data class ExtractionResult(
    val outputFile: File,
    val usedStreamCopy: Boolean
)

class ExtractionCancelledException : Exception("Extraction cancelled")

/**
 * Offline, zero-FFmpeg audio extraction engine built on Android MediaExtractor /
 * MediaCodec / MediaMuxer plus a lightweight 16 KB aligned LAME MP3 encoder.
 */
object AudioExtractor {

    private const val CODEC_TIMEOUT_US = 10_000L
    private const val COPY_BUFFER_SIZE = 256 * 1024
    private const val OPUS_SAMPLE_RATE = 48_000

    fun extract(
        context: Context,
        sourceUri: Uri,
        outputFile: File,
        title: String,
        settings: ConversionSettings,
        trimRange: TrimRange?,
        totalDurationMs: Long,
        isCancelled: AtomicBoolean,
        onProgress: (Float, Boolean) -> Unit
    ): ExtractionResult {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, sourceUri, null)
            val audioTrackIndex = findAudioTrack(extractor)
                ?: throw IllegalStateException("No audio track found in this video")

            val sourceFormat = extractor.getTrackFormat(audioTrackIndex)
            val sourceMime = sourceFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IllegalStateException("Unknown audio codec")
            val sourceDurationUs = if (sourceFormat.containsKey(MediaFormat.KEY_DURATION)) {
                sourceFormat.getLong(MediaFormat.KEY_DURATION)
            } else {
                totalDurationMs * 1000L
            }

            val trimStartUs = (trimRange?.startMs ?: 0L).coerceAtLeast(0L) * 1000L
            val trimEndUs = trimRange?.endMs?.let { (it * 1000L).coerceAtMost(sourceDurationUs.takeIf { d -> d > 0 } ?: Long.MAX_VALUE) }
                ?: sourceDurationUs.takeIf { it > 0L } ?: Long.MAX_VALUE

            // Fast lossless stream copy when extracting AAC video tracks to M4A
            val canStreamCopy = settings.format.isStreamCopy(settings.bitrateKbps) &&
                sourceMime == MediaFormat.MIMETYPE_AUDIO_AAC
            if (canStreamCopy) {
                streamCopyAacToM4a(
                    extractor = extractor,
                    trackIndex = audioTrackIndex,
                    sourceFormat = sourceFormat,
                    outputFile = outputFile,
                    trimStartUs = trimStartUs,
                    trimEndUs = trimEndUs,
                    totalDurationUs = sourceDurationUs,
                    isCancelled = isCancelled,
                    onProgress = { p -> onProgress(p, true) }
                )
                return ExtractionResult(outputFile = outputFile, usedStreamCopy = true)
            }

            // Otherwise decode source audio to 16-bit PCM and feed the target encoder
            extractor.selectTrack(audioTrackIndex)
            if (trimStartUs > 0L) {
                extractor.seekTo(trimStartUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }

            val sourceSampleRate = sourceFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44_100)
            val sourceChannels = sourceFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 2)
            val targetChannels = if (settings.mono) 1 else sourceChannels.coerceIn(1, 2)
            val targetBitrateKbps = when {
                settings.bitrateKbps > 0 -> settings.bitrateKbps
                settings.format == AudioFormat.M4A -> 192
                settings.format == AudioFormat.OGG -> 128
                else -> 192
            }

            val pcmSink: PcmSink = when (settings.format) {
                AudioFormat.MP3 -> Mp3LameSink(
                    outputFile = outputFile,
                    title = title,
                    sampleRate = sourceSampleRate,
                    channels = targetChannels,
                    bitrateKbps = targetBitrateKbps
                )
                AudioFormat.WAV -> WavPcmSink(
                    outputFile = outputFile,
                    sampleRate = sourceSampleRate,
                    channels = targetChannels
                )
                AudioFormat.M4A -> AacM4aSink(
                    outputFile = outputFile,
                    sampleRate = sourceSampleRate,
                    channels = targetChannels,
                    bitrateBps = targetBitrateKbps * 1000
                )
                AudioFormat.FLAC -> FlacPcmSink(
                    outputFile = outputFile,
                    sampleRate = sourceSampleRate,
                    channels = targetChannels
                )
                AudioFormat.OGG -> {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        throw IllegalStateException("OGG/Opus encoding requires Android 10 or newer")
                    }
                    OpusOggSink(
                        outputFile = outputFile,
                        title = title,
                        inputSampleRate = sourceSampleRate,
                        channels = targetChannels,
                        bitrateBps = targetBitrateKbps * 1000
                    )
                }
            }

            pcmSink.use { sink ->
                decodeToPcmSink(
                    extractor = extractor,
                    sourceFormat = sourceFormat,
                    sourceMime = sourceMime,
                    initialSampleRate = sourceSampleRate,
                    initialChannels = sourceChannels,
                    targetChannels = targetChannels,
                    trimStartUs = trimStartUs,
                    trimEndUs = trimEndUs,
                    expectedDurationUs = (trimEndUs - trimStartUs).takeIf { it > 0 && trimEndUs != Long.MAX_VALUE }
                        ?: sourceDurationUs,
                    sink = sink,
                    isCancelled = isCancelled,
                    onProgress = { p -> onProgress(p, false) }
                )
            }

            onProgress(1f, false)
            return ExtractionResult(outputFile = outputFile, usedStreamCopy = false)
        } catch (e: Throwable) {
            outputFile.delete()
            throw e
        } finally {
            extractor.release()
        }
    }

    private fun findAudioTrack(extractor: MediaExtractor): Int? {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return null
    }

    private fun streamCopyAacToM4a(
        extractor: MediaExtractor,
        trackIndex: Int,
        sourceFormat: MediaFormat,
        outputFile: File,
        trimStartUs: Long,
        trimEndUs: Long,
        totalDurationUs: Long,
        isCancelled: AtomicBoolean,
        onProgress: (Float) -> Unit
    ) {
        extractor.selectTrack(trackIndex)
        if (trimStartUs > 0L) {
            extractor.seekTo(trimStartUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        }

        val muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerStarted = false
        try {
            val muxTrackIndex = muxer.addTrack(sourceFormat)
            muxer.start()
            muxerStarted = true

            val buffer = ByteBuffer.allocate(COPY_BUFFER_SIZE)
            val bufferInfo = MediaCodec.BufferInfo()
            val expectedDurationUs = (trimEndUs - trimStartUs)
                .takeIf { it > 0L && trimEndUs != Long.MAX_VALUE } ?: totalDurationUs

            var firstSampleTimeUs = -1L
            var lastProgress = -1f

            while (true) {
                if (isCancelled.get()) throw ExtractionCancelledException()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break

                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs < trimStartUs) {
                    extractor.advance()
                    continue
                }
                if (sampleTimeUs > trimEndUs) break

                if (firstSampleTimeUs < 0L) firstSampleTimeUs = sampleTimeUs
                bufferInfo.offset = 0
                bufferInfo.size = sampleSize
                bufferInfo.presentationTimeUs = (sampleTimeUs - firstSampleTimeUs).coerceAtLeast(0L)
                bufferInfo.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                }
                muxer.writeSampleData(muxTrackIndex, buffer, bufferInfo)

                if (expectedDurationUs > 0L) {
                    val progress = ((sampleTimeUs - trimStartUs).toFloat() / expectedDurationUs.toFloat())
                        .coerceIn(0f, 0.99f)
                    if (progress - lastProgress >= 0.01f) {
                        lastProgress = progress
                        onProgress(progress)
                    }
                }
                extractor.advance()
            }
            onProgress(1f)
        } finally {
            if (muxerStarted) {
                runCatching { muxer.stop() }
            }
            runCatching { muxer.release() }
        }
    }

    private fun decodeToPcmSink(
        extractor: MediaExtractor,
        sourceFormat: MediaFormat,
        sourceMime: String,
        initialSampleRate: Int,
        initialChannels: Int,
        targetChannels: Int,
        trimStartUs: Long,
        trimEndUs: Long,
        expectedDurationUs: Long,
        sink: PcmSink,
        isCancelled: AtomicBoolean,
        onProgress: (Float) -> Unit
    ) {
        val decoder = MediaCodec.createDecoderByType(sourceMime)
        var currentSampleRate = initialSampleRate
        var currentChannels = initialChannels
        val bufferInfo = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var lastProgress = -1f
        var started = false

        try {
            decoder.configure(sourceFormat, null, null, 0)
            decoder.start()
            started = true

            while (!outputDone) {
                if (isCancelled.get()) throw ExtractionCancelledException()

                // Feed compressed audio into decoder
                if (!inputDone) {
                    val inIndex = decoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inBuffer = decoder.getInputBuffer(inIndex) ?: continue
                        val sampleSize = extractor.readSampleData(inBuffer, 0)
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(
                                inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            val sampleTimeUs = extractor.sampleTime
                            if (sampleTimeUs > trimEndUs + 200_000L) {
                                decoder.queueInputBuffer(
                                    inIndex, 0, 0, sampleTimeUs,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(inIndex, 0, sampleSize, sampleTimeUs, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                // Read decoded PCM frames from decoder
                val outIndex = decoder.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFormat = decoder.outputFormat
                        currentSampleRate = newFormat.getIntegerOrDefault(
                            MediaFormat.KEY_SAMPLE_RATE, currentSampleRate
                        )
                        currentChannels = newFormat.getIntegerOrDefault(
                            MediaFormat.KEY_CHANNEL_COUNT, currentChannels
                        )
                        sink.onFormatChanged(currentSampleRate, targetChannels)
                    }
                    outIndex >= 0 -> {
                        val outBuffer = decoder.getOutputBuffer(outIndex)
                        if (outBuffer != null && bufferInfo.size > 0 &&
                            (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                        ) {
                            val ptsUs = bufferInfo.presentationTimeUs
                            if (ptsUs in trimStartUs..trimEndUs) {
                                outBuffer.position(bufferInfo.offset)
                                outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                                val rawShorts = PcmUtils.bytesToShortsLE(outBuffer, bufferInfo.size)
                                val normalized = PcmUtils.normalizeChannels(
                                    rawShorts, rawShorts.size, currentChannels, targetChannels
                                )
                                sink.writePcm(normalized, normalized.size, currentSampleRate)
                            } else if (ptsUs > trimEndUs) {
                                outputDone = true
                            }

                            if (expectedDurationUs > 0L) {
                                val progress = ((ptsUs - trimStartUs).toFloat() / expectedDurationUs.toFloat())
                                    .coerceIn(0f, 0.99f)
                                if (progress - lastProgress >= 0.01f) {
                                    lastProgress = progress
                                    onProgress(progress)
                                }
                            }
                        }
                        decoder.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }
            sink.finish()
        } finally {
            if (started) {
                runCatching { decoder.stop() }
            }
            runCatching { decoder.release() }
        }
    }

    private fun MediaFormat.getIntegerOrDefault(key: String, defaultValue: Int): Int =
        if (containsKey(key)) getInteger(key) else defaultValue

    // -------------------------------------------------------------------------
    // PCM Encoding Sinks
    // -------------------------------------------------------------------------

    private interface PcmSink : AutoCloseable {
        fun onFormatChanged(sampleRate: Int, channels: Int) {}
        fun writePcm(samples: ShortArray, sampleCount: Int, sampleRate: Int)
        fun finish() {}
    }

    private class Mp3LameSink(
        outputFile: File,
        private val title: String,
        sampleRate: Int,
        private val channels: Int,
        private val bitrateKbps: Int
    ) : PcmSink {

        private val output = BufferedOutputStream(FileOutputStream(outputFile), 64 * 1024)
        private var lame: AndroidLame? = null
        private var mp3Buffer = ByteArray(16 * 1024)
        private var activeSampleRate = sampleRate
        private var finished = false

        init {
            output.write(Id3v2TagWriter.buildHeader(title = title))
        }

        private fun ensureLame(sampleRate: Int) {
            if (lame != null) return
            activeSampleRate = sampleRate
            lame = LameBuilder()
                .setInSampleRate(sampleRate)
                .setOutSampleRate(sampleRate)
                .setOutChannels(channels)
                .setOutBitrate(bitrateKbps)
                .setMode(if (channels == 1) Mode.MONO else Mode.JSTEREO)
                .setQuality(2) // High quality with fast encoding speed
                .build()
        }

        override fun onFormatChanged(sampleRate: Int, channels: Int) {
            if (lame == null && sampleRate > 0) {
                activeSampleRate = sampleRate
            }
        }

        override fun writePcm(samples: ShortArray, sampleCount: Int, sampleRate: Int) {
            if (sampleCount <= 0) return
            ensureLame(sampleRate)
            val encoder = lame ?: return
            val frames = sampleCount / channels
            if (frames <= 0) return

            val neededBytes = (1.25 * frames + 7200).toInt()
            if (mp3Buffer.size < neededBytes) {
                mp3Buffer = ByteArray(neededBytes)
            }

            val (left, right) = PcmUtils.deinterleave(samples, sampleCount, channels)
            val encoded = encoder.encode(left, right, frames, mp3Buffer)
            if (encoded > 0) {
                output.write(mp3Buffer, 0, encoded)
            }
        }

        override fun finish() {
            if (finished) return
            finished = true
            lame?.let { encoder ->
                val flushed = encoder.flush(mp3Buffer)
                if (flushed > 0) {
                    output.write(mp3Buffer, 0, flushed)
                }
            }
        }

        override fun close() {
            runCatching { finish() }
            runCatching { lame?.close() }
            lame = null
            runCatching { output.flush(); output.close() }
        }
    }

    private class WavPcmSink(
        outputFile: File,
        sampleRate: Int,
        private val channels: Int
    ) : PcmSink {
        private var writer: WavWriter? = null
        private var activeSampleRate = sampleRate
        private val file = outputFile

        override fun onFormatChanged(sampleRate: Int, channels: Int) {
            if (writer == null && sampleRate > 0) activeSampleRate = sampleRate
        }

        override fun writePcm(samples: ShortArray, sampleCount: Int, sampleRate: Int) {
            if (sampleCount <= 0) return
            val w = writer ?: WavWriter(file, if (sampleRate > 0) sampleRate else activeSampleRate, channels).also {
                writer = it
            }
            w.writePcmShorts(samples, sampleCount)
        }

        override fun close() {
            val w = writer ?: WavWriter(file, activeSampleRate, channels)
            w.close()
        }
    }

    private class AacM4aSink(
        private val outputFile: File,
        sampleRate: Int,
        private val channels: Int,
        private val bitrateBps: Int
    ) : PcmSink {

        private var encoder: MediaCodec? = null
        private var muxer: MediaMuxer? = null
        private var trackIndex = -1
        private var muxerStarted = false
        private var encoderStarted = false
        private var activeSampleRate = sampleRate
        private var totalFramesFed = 0L
        private val bufferInfo = MediaCodec.BufferInfo()
        private var finished = false

        private fun ensureEncoder(sampleRate: Int) {
            if (encoder != null) return
            activeSampleRate = sampleRate
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also {
                it.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                it.start()
                encoderStarted = true
            }
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }

        override fun writePcm(samples: ShortArray, sampleCount: Int, sampleRate: Int) {
            if (sampleCount <= 0) return
            ensureEncoder(sampleRate)
            feedBytesToEncoder(PcmUtils.shortsToBytesLE(samples, sampleCount))
        }

        private fun feedBytesToEncoder(bytes: ByteArray) {
            val codec = encoder ?: return
            var offset = 0
            while (offset < bytes.size) {
                val inIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                if (inIndex >= 0) {
                    val inBuffer = codec.getInputBuffer(inIndex) ?: continue
                    inBuffer.clear()
                    val toWrite = minOf(inBuffer.remaining(), bytes.size - offset)
                    inBuffer.put(bytes, offset, toWrite)
                    val ptsUs = (totalFramesFed * 1_000_000L) / activeSampleRate.coerceAtLeast(1)
                    codec.queueInputBuffer(inIndex, 0, toWrite, ptsUs, 0)
                    val frames = (toWrite / (2 * channels)).toLong()
                    totalFramesFed += frames
                    offset += toWrite
                }
                drainEncoder(endOfStream = false)
            }
        }

        private fun drainEncoder(endOfStream: Boolean) {
            val codec = encoder ?: return
            val m = muxer ?: return
            while (true) {
                val outIndex = codec.dequeueOutputBuffer(bufferInfo, if (endOfStream) CODEC_TIMEOUT_US else 0L)
                when {
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!endOfStream) break
                    }
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            trackIndex = m.addTrack(codec.outputFormat)
                            m.start()
                            muxerStarted = true
                        }
                    }
                    outIndex >= 0 -> {
                        val outBuffer = codec.getOutputBuffer(outIndex)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            bufferInfo.size = 0
                        }
                        if (outBuffer != null && bufferInfo.size > 0 && muxerStarted) {
                            outBuffer.position(bufferInfo.offset)
                            outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            m.writeSampleData(trackIndex, outBuffer, bufferInfo)
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            break
                        }
                    }
                }
            }
        }

        override fun finish() {
            if (finished) return
            finished = true
            val codec = encoder ?: return
            val inIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
            if (inIndex >= 0) {
                val ptsUs = (totalFramesFed * 1_000_000L) / activeSampleRate.coerceAtLeast(1)
                codec.queueInputBuffer(inIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
            drainEncoder(endOfStream = true)
        }

        override fun close() {
            runCatching { finish() }
            if (encoderStarted) runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
        }
    }

    private class FlacPcmSink(
        outputFile: File,
        sampleRate: Int,
        private val channels: Int
    ) : PcmSink {

        private val output = BufferedOutputStream(FileOutputStream(outputFile), 64 * 1024)
        private var encoder: MediaCodec? = null
        private var encoderStarted = false
        private var activeSampleRate = sampleRate
        private var totalFramesFed = 0L
        private var wroteFlacMagic = false
        private val bufferInfo = MediaCodec.BufferInfo()
        private var finished = false

        private fun ensureEncoder(sampleRate: Int) {
            if (encoder != null) return
            activeSampleRate = sampleRate
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_FLAC, sampleRate, channels
            ).apply {
                setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL, 5)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_FLAC).also {
                it.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                it.start()
                encoderStarted = true
            }
        }

        override fun writePcm(samples: ShortArray, sampleCount: Int, sampleRate: Int) {
            if (sampleCount <= 0) return
            ensureEncoder(sampleRate)
            val bytes = PcmUtils.shortsToBytesLE(samples, sampleCount)
            val codec = encoder ?: return
            var offset = 0
            while (offset < bytes.size) {
                val inIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                if (inIndex >= 0) {
                    val inBuffer = codec.getInputBuffer(inIndex) ?: continue
                    inBuffer.clear()
                    val toWrite = minOf(inBuffer.remaining(), bytes.size - offset)
                    inBuffer.put(bytes, offset, toWrite)
                    val ptsUs = (totalFramesFed * 1_000_000L) / activeSampleRate.coerceAtLeast(1)
                    codec.queueInputBuffer(inIndex, 0, toWrite, ptsUs, 0)
                    totalFramesFed += (toWrite / (2 * channels)).toLong()
                    offset += toWrite
                }
                drainEncoder(endOfStream = false)
            }
        }

        private fun drainEncoder(endOfStream: Boolean) {
            val codec = encoder ?: return
            while (true) {
                val outIndex = codec.dequeueOutputBuffer(bufferInfo, if (endOfStream) CODEC_TIMEOUT_US else 0L)
                when {
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!endOfStream) break
                    }
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val csd = codec.outputFormat.getByteBuffer("csd-0")
                        if (!wroteFlacMagic && csd != null && csd.remaining() > 0) {
                            val headerBytes = ByteArray(csd.remaining())
                            csd.duplicate().get(headerBytes)
                            output.write(headerBytes)
                            wroteFlacMagic = true
                        }
                    }
                    outIndex >= 0 -> {
                        val outBuffer = codec.getOutputBuffer(outIndex)
                        if (outBuffer != null && bufferInfo.size > 0) {
                            outBuffer.position(bufferInfo.offset)
                            outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            val chunk = ByteArray(bufferInfo.size)
                            outBuffer.get(chunk)
                            val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            if (isConfig && !wroteFlacMagic) {
                                output.write(chunk)
                                wroteFlacMagic = true
                            } else if (!isConfig) {
                                output.write(chunk)
                            }
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            break
                        }
                    }
                }
            }
        }

        override fun finish() {
            if (finished) return
            finished = true
            val codec = encoder ?: return
            val inIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
            if (inIndex >= 0) {
                val ptsUs = (totalFramesFed * 1_000_000L) / activeSampleRate.coerceAtLeast(1)
                codec.queueInputBuffer(inIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
            drainEncoder(endOfStream = true)
        }

        override fun close() {
            runCatching { finish() }
            if (encoderStarted) runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { output.flush(); output.close() }
        }
    }

    private class OpusOggSink(
        outputFile: File,
        title: String,
        private val inputSampleRate: Int,
        private val channels: Int,
        private val bitrateBps: Int
    ) : PcmSink {

        private val muxer = OggOpusMuxer(
            output = BufferedOutputStream(FileOutputStream(outputFile), 64 * 1024),
            channels = channels,
            inputSampleRate = inputSampleRate,
            title = title
        )
        private var resampler: PcmUtils.LinearResampler? = null
        private var encoder: MediaCodec? = null
        private var encoderStarted = false
        private var totalFramesFed = 0L
        private val bufferInfo = MediaCodec.BufferInfo()
        private var finished = false

        private fun ensurePipeline(sampleRate: Int) {
            if (encoder != null) return
            if (sampleRate != OPUS_SAMPLE_RATE) {
                resampler = PcmUtils.LinearResampler(sampleRate, OPUS_SAMPLE_RATE, channels)
            }
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_OPUS, OPUS_SAMPLE_RATE, channels
            ).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS).also {
                it.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                it.start()
                encoderStarted = true
            }
            muxer.writeHeaders(preSkipSamples = 312)
        }

        override fun writePcm(samples: ShortArray, sampleCount: Int, sampleRate: Int) {
            if (sampleCount <= 0) return
            ensurePipeline(sampleRate)
            val pcm48k = resampler?.process(samples, sampleCount)
                ?: if (sampleCount == samples.size) samples else samples.copyOf(sampleCount)
            if (pcm48k.isEmpty()) return

            val bytes = PcmUtils.shortsToBytesLE(pcm48k, pcm48k.size)
            val codec = encoder ?: return
            var offset = 0
            while (offset < bytes.size) {
                val inIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                if (inIndex >= 0) {
                    val inBuffer = codec.getInputBuffer(inIndex) ?: continue
                    inBuffer.clear()
                    val toWrite = minOf(inBuffer.remaining(), bytes.size - offset)
                    inBuffer.put(bytes, offset, toWrite)
                    val ptsUs = (totalFramesFed * 1_000_000L) / OPUS_SAMPLE_RATE
                    codec.queueInputBuffer(inIndex, 0, toWrite, ptsUs, 0)
                    totalFramesFed += (toWrite / (2 * channels)).toLong()
                    offset += toWrite
                }
                drainEncoder(endOfStream = false)
            }
        }

        private fun drainEncoder(endOfStream: Boolean) {
            val codec = encoder ?: return
            while (true) {
                val outIndex = codec.dequeueOutputBuffer(bufferInfo, if (endOfStream) CODEC_TIMEOUT_US else 0L)
                when {
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!endOfStream) break
                    }
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                    outIndex >= 0 -> {
                        val outBuffer = codec.getOutputBuffer(outIndex)
                        val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        if (outBuffer != null && bufferInfo.size > 0 && !isConfig) {
                            outBuffer.position(bufferInfo.offset)
                            outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            val packet = ByteArray(bufferInfo.size)
                            outBuffer.get(packet)
                            val duration48k = OggOpusMuxer.parseOpusPacketSamples48k(packet)
                            muxer.writePacket(packet, duration48k, isEndOfStream = isEos)
                        } else if (isEos) {
                            muxer.writePacket(ByteArray(0), 0L, isEndOfStream = true)
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (isEos) break
                    }
                }
            }
        }

        override fun finish() {
            if (finished) return
            finished = true
            val codec = encoder ?: return
            val inIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
            if (inIndex >= 0) {
                val ptsUs = (totalFramesFed * 1_000_000L) / OPUS_SAMPLE_RATE
                codec.queueInputBuffer(inIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
            drainEncoder(endOfStream = true)
        }

        override fun close() {
            runCatching { finish() }
            if (encoderStarted) runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { muxer.close() }
        }
    }
}
