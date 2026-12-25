package com.v2m.app.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Pure-Kotlin PCM 16-bit helpers for channel mixing, splitting, and resampling.
 */
object PcmUtils {

    /**
     * Converts a little-endian PCM 16-bit byte buffer slice into a ShortArray.
     */
    fun bytesToShortsLE(src: ByteBuffer, byteCount: Int): ShortArray {
        val sampleCount = byteCount / 2
        val out = ShortArray(sampleCount)
        val duplicate = src.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        duplicate.asShortBuffer().get(out, 0, sampleCount)
        return out
    }

    /**
     * Converts an interleaved ShortArray to a little-endian ByteArray.
     */
    fun shortsToBytesLE(samples: ShortArray, count: Int = samples.size): ByteArray {
        val out = ByteArray(count * 2)
        for (i in 0 until count) {
            val s = samples[i].toInt()
            out[i * 2] = (s and 0xFF).toByte()
            out[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        return out
    }

    /**
     * Downmixes multi-channel interleaved PCM 16-bit samples to mono (1ch) or stereo (2ch).
     * For >2 channels, averages front/all channels symmetrically to prevent clipping.
     */
    fun normalizeChannels(
        interleaved: ShortArray,
        sampleCount: Int,
        inputChannels: Int,
        targetChannels: Int
    ): ShortArray {
        if (inputChannels == targetChannels || inputChannels <= 0 || sampleCount <= 0) {
            return if (sampleCount == interleaved.size) interleaved else interleaved.copyOf(sampleCount)
        }
        val frameCount = sampleCount / inputChannels
        if (targetChannels == 1) {
            val mono = ShortArray(frameCount)
            for (f in 0 until frameCount) {
                var sum = 0
                val base = f * inputChannels
                for (ch in 0 until inputChannels) {
                    sum += interleaved[base + ch].toInt()
                }
                mono[f] = (sum / inputChannels).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            return mono
        }
        // Target stereo (2 channels)
        val stereo = ShortArray(frameCount * 2)
        if (inputChannels == 1) {
            for (f in 0 until frameCount) {
                val v = interleaved[f]
                stereo[f * 2] = v
                stereo[f * 2 + 1] = v
            }
        } else {
            // Take first two channels mixed gently with remaining channels if present
            for (f in 0 until frameCount) {
                val base = f * inputChannels
                var leftSum = interleaved[base].toInt()
                var rightSum = interleaved[base + 1].toInt()
                var leftCount = 1
                var rightCount = 1
                for (ch in 2 until inputChannels) {
                    if (ch % 2 == 0) {
                        leftSum += interleaved[base + ch].toInt()
                        leftCount++
                    } else {
                        rightSum += interleaved[base + ch].toInt()
                        rightCount++
                    }
                }
                stereo[f * 2] = (leftSum / leftCount).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                stereo[f * 2 + 1] = (rightSum / rightCount).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
        return stereo
    }

    /**
     * Splits interleaved PCM 16-bit samples into separate left and right arrays
     * suitable for LAME MP3 encoding (`encode(left, right, framesPerChannel, out)`).
     */
    fun deinterleave(
        interleaved: ShortArray,
        sampleCount: Int,
        channels: Int
    ): Pair<ShortArray, ShortArray> {
        val safeChannels = channels.coerceAtLeast(1)
        val frames = sampleCount / safeChannels
        val left = ShortArray(frames)
        val right = ShortArray(frames)
        if (safeChannels == 1) {
            for (f in 0 until frames) {
                val s = interleaved[f]
                left[f] = s
                right[f] = s
            }
        } else {
            for (f in 0 until frames) {
                val base = f * safeChannels
                left[f] = interleaved[base]
                right[f] = interleaved[base + 1]
            }
        }
        return left to right
    }

    /**
     * Stateful linear PCM resampler supporting multi-channel interleaved 16-bit audio.
     * Used primarily when converting 44.1 kHz / 32 kHz / etc. to 48 kHz for Opus encoding.
     */
    class LinearResampler(
        private val inputSampleRate: Int,
        private val outputSampleRate: Int,
        private val channels: Int
    ) {
        private val ratio: Double = inputSampleRate.toDouble() / outputSampleRate.toDouble()
        private var position: Double = 0.0
        private var prevFrame: ShortArray = ShortArray(channels)
        private var hasPrev: Boolean = false

        fun process(input: ShortArray, inputSamples: Int = input.size): ShortArray {
            if (inputSampleRate == outputSampleRate || inputSamples <= 0) {
                return if (inputSamples == input.size) input else input.copyOf(inputSamples)
            }
            val inFrames = inputSamples / channels
            if (inFrames == 0) return ShortArray(0)

            val estimatedOutFrames = ((inFrames / ratio) + 4).toInt()
            val out = ShortArray(estimatedOutFrames * channels)
            var outFrame = 0

            while (true) {
                val idx0 = position.toInt()
                if (idx0 >= inFrames - 1 && !hasPrev) break
                if (idx0 >= inFrames) break

                val frac = position - idx0
                val nextIdx = idx0 + 1
                if (nextIdx >= inFrames) break

                if (outFrame * channels + channels > out.size) {
                    // Grow shouldn't usually trigger thanks to +4 slack
                    break
                }
                val outBase = outFrame * channels
                for (ch in 0 until channels) {
                    val s0 = if (idx0 < 0) prevFrame[ch].toDouble() else input[idx0 * channels + ch].toDouble()
                    val s1 = input[nextIdx * channels + ch].toDouble()
                    val interp = s0 + (s1 - s0) * frac
                    out[outBase + ch] = interp.roundToInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        .toShort()
                }
                outFrame++
                position += ratio
            }

            // Retain the final frame for seamless continuity into the next buffer
            for (ch in 0 until channels) {
                prevFrame[ch] = input[(inFrames - 1) * channels + ch]
            }
            hasPrev = true
            position -= inFrames
            if (position < -1.0) position = 0.0

            return out.copyOf(outFrame * channels)
        }
    }
}
