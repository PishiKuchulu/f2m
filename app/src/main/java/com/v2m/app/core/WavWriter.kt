package com.v2m.app.core

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/**
 * Streaming RIFF/WAVE writer for uncompressed 16-bit little-endian PCM audio.
 * Writes a placeholder 44-byte header and patches chunk sizes accurately on [close].
 */
class WavWriter(
    file: File,
    private val sampleRate: Int,
    private val channels: Int,
    private val bitsPerSample: Int = 16
) : Closeable {

    private val raf = RandomAccessFile(file, "rw")
    private var dataSizeBytes: Long = 0L
    private var closed = false

    init {
        raf.setLength(0L)
        writeHeader(0L)
    }

    fun writePcm(data: ByteArray, offset: Int = 0, length: Int = data.size) {
        if (length <= 0) return
        raf.write(data, offset, length)
        dataSizeBytes += length.toLong()
    }

    fun writePcmShorts(samples: ShortArray, count: Int = samples.size) {
        if (count <= 0) return
        val bytes = PcmUtils.shortsToBytesLE(samples, count)
        writePcm(bytes)
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            // WAV RIFF requires 16-bit alignment / even data chunk size
            if (dataSizeBytes % 2L != 0L) {
                raf.write(0)
            }
            val safeDataSize = dataSizeBytes.coerceAtMost(0xFFFF_FFFFL - 36L)
            raf.seek(0L)
            writeHeader(safeDataSize)
        } finally {
            raf.close()
        }
    }

    private fun writeHeader(dataSize: Long) {
        val byteRate = sampleRate.toLong() * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)
        val riffChunkSize = 36L + dataSize

        val header = ByteArray(44)
        // "RIFF"
        header[0] = 'R'.code.toByte()
        header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte()
        header[3] = 'F'.code.toByte()
        putIntLE(header, 4, riffChunkSize.toInt())
        // "WAVE"
        header[8] = 'W'.code.toByte()
        header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte()
        header[11] = 'E'.code.toByte()
        // "fmt "
        header[12] = 'f'.code.toByte()
        header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte()
        header[15] = ' '.code.toByte()
        putIntLE(header, 16, 16) // PCM fmt chunk size
        putShortLE(header, 20, 1) // AudioFormat = 1 (PCM)
        putShortLE(header, 22, channels)
        putIntLE(header, 24, sampleRate)
        putIntLE(header, 28, byteRate.toInt())
        putShortLE(header, 32, blockAlign)
        putShortLE(header, 34, bitsPerSample)
        // "data"
        header[36] = 'd'.code.toByte()
        header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte()
        header[39] = 'a'.code.toByte()
        putIntLE(header, 40, dataSize.toInt())

        raf.write(header)
    }

    private fun putIntLE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun putShortLE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }
}
