package com.v2m.app.core

import java.io.Closeable
import java.io.OutputStream
import java.nio.charset.StandardCharsets

/**
 * Minimal RFC 3533 / RFC 7845 Ogg/Opus container muxer in pure Kotlin.
 * Wraps raw Opus packets emitted by Android's `MediaCodec` ("audio/opus") into a
 * universally playable `.ogg` file with `OpusHead`, `OpusTags`, and accurate CRC32.
 */
class OggOpusMuxer(
    private val output: OutputStream,
    private val channels: Int,
    private val inputSampleRate: Int = 48_000,
    private val title: String = "",
    private val encoderName: String = "V2M",
    private val serialNumber: Int = 0x56324D01 // "V2M\x01"
) : Closeable {

    private var pageSequence = 0
    private var granulePosition = 0L
    private var headersWritten = false
    private var eosWritten = false
    private var closed = false

    fun writeHeaders(preSkipSamples: Int = 312) {
        if (headersWritten) return
        headersWritten = true

        // Page 0: OpusHead (BOS)
        val opusHead = ByteArray(19)
        "OpusHead".toByteArray(StandardCharsets.US_ASCII).copyInto(opusHead, 0)
        opusHead[8] = 1 // Version
        opusHead[9] = channels.coerceIn(1, 2).toByte()
        putShortLE(opusHead, 10, preSkipSamples.coerceIn(0, 65535))
        putIntLE(opusHead, 12, inputSampleRate)
        putShortLE(opusHead, 16, 0) // Output gain = 0 dB
        opusHead[18] = 0 // Channel mapping family 0 (mono/stereo)
        writePage(
            packets = listOf(opusHead),
            headerType = FLAG_BOS,
            granulePos = 0L
        )

        // Page 1: OpusTags
        val opusTags = buildOpusTags(title, encoderName)
        writePage(
            packets = listOf(opusTags),
            headerType = 0,
            granulePos = 0L
        )
    }

    /**
     * Appends one raw Opus packet.
     * [packetDurationSamples48k] is the packet's duration expressed at 48 kHz
     * (standard Opus frame size = 960 samples = 20 ms).
     */
    fun writePacket(packet: ByteArray, packetDurationSamples48k: Long = 960L, isEndOfStream: Boolean = false) {
        if (!headersWritten) writeHeaders()
        if (packet.isEmpty() && !isEndOfStream) return
        granulePosition += packetDurationSamples48k.coerceAtLeast(0L)
        if (isEndOfStream) eosWritten = true
        writePage(
            packets = if (packet.isNotEmpty()) listOf(packet) else emptyList(),
            headerType = if (isEndOfStream) FLAG_EOS else 0,
            granulePos = granulePosition
        )
    }

    override fun close() {
        if (closed) return
        closed = true
        if (headersWritten && !eosWritten) {
            eosWritten = true
            // Emit final empty EOS page cleanly to seal the stream
            writePage(
                packets = emptyList(),
                headerType = FLAG_EOS,
                granulePos = granulePosition
            )
        }
        output.flush()
        output.close()
    }

    private fun buildOpusTags(title: String, encoder: String): ByteArray {
        val vendorBytes = encoder.toByteArray(StandardCharsets.UTF_8)
        val comments = buildList {
            if (title.isNotBlank()) add("TITLE=${title.trim()}")
            add("ENCODER=$encoder")
        }.map { it.toByteArray(StandardCharsets.UTF_8) }

        val totalSize = 8 + 4 + vendorBytes.size + 4 + comments.sumOf { 4 + it.size }
        val buf = ByteArray(totalSize)
        var pos = 0

        "OpusTags".toByteArray(StandardCharsets.US_ASCII).copyInto(buf, pos)
        pos += 8

        putIntLE(buf, pos, vendorBytes.size)
        pos += 4
        vendorBytes.copyInto(buf, pos)
        pos += vendorBytes.size

        putIntLE(buf, pos, comments.size)
        pos += 4
        for (comment in comments) {
            putIntLE(buf, pos, comment.size)
            pos += 4
            comment.copyInto(buf, pos)
            pos += comment.size
        }
        return buf
    }

    private fun writePage(packets: List<ByteArray>, headerType: Int, granulePos: Long) {
        val lacing = ArrayList<Byte>(packets.size + 4)
        var bodySize = 0
        for (packet in packets) {
            var remaining = packet.size
            while (remaining >= 255) {
                lacing.add(255.toByte())
                remaining -= 255
            }
            lacing.add(remaining.toByte())
            bodySize += packet.size
        }

        val headerSize = 27 + lacing.size
        val page = ByteArray(headerSize + bodySize)

        // Capture pattern "OggS"
        page[0] = 'O'.code.toByte()
        page[1] = 'g'.code.toByte()
        page[2] = 'g'.code.toByte()
        page[3] = 'S'.code.toByte()
        page[4] = 0 // stream_structure_version
        page[5] = headerType.toByte()
        putLongLE(page, 6, granulePos)
        putIntLE(page, 14, serialNumber)
        putIntLE(page, 18, pageSequence++)
        putIntLE(page, 22, 0) // CRC placeholder
        page[26] = lacing.size.toByte()

        for (i in lacing.indices) {
            page[27 + i] = lacing[i]
        }

        var offset = headerSize
        for (packet in packets) {
            packet.copyInto(page, offset)
            offset += packet.size
        }

        val crc = computeOggCrc32(page)
        putIntLE(page, 22, crc)
        output.write(page)
    }

    companion object {
        private const val FLAG_BOS = 0x02
        private const val FLAG_EOS = 0x04

        private val CRC_TABLE = IntArray(256).also { table ->
            for (i in 0 until 256) {
                var r = i shl 24
                for (j in 0 until 8) {
                    r = if ((r and Int.MIN_VALUE) != 0) {
                        (r shl 1) xor 0x04C11DB7
                    } else {
                        r shl 1
                    }
                }
                table[i] = r
            }
        }

        internal fun computeOggCrc32(data: ByteArray): Int {
            var crc = 0
            for (b in data) {
                val index = ((crc ushr 24) xor (b.toInt() and 0xFF)) and 0xFF
                crc = (crc shl 8) xor CRC_TABLE[index]
            }
            return crc
        }

        /**
         * Reads the Opus packet duration (at 48 kHz) from the TOC byte (RFC 6716 §3.1).
         */
        fun parseOpusPacketSamples48k(packet: ByteArray): Long {
            if (packet.isEmpty()) return 960L
            val toc = packet[0].toInt() and 0xFF
            val config = toc ushr 3
            val frameDurationSamples = when (config) {
                0, 4, 8, 12 -> 480L // 10 ms
                1, 5, 9, 13 -> 960L // 20 ms
                2, 6, 10, 14 -> 1920L // 40 ms
                3, 7, 11, 15 -> 2880L // 60 ms
                16, 20, 24, 28 -> 120L // 2.5 ms
                17, 21, 25, 29 -> 240L // 5 ms
                18, 22, 26, 30 -> 480L // 10 ms
                19, 23, 27, 31 -> 960L // 20 ms
                else -> 960L
            }
            val frameCount = when (toc and 0x03) {
                0 -> 1
                1, 2 -> 2
                else -> if (packet.size > 1) (packet[1].toInt() and 0x3F).coerceAtLeast(1) else 1
            }
            return frameDurationSamples * frameCount
        }

        private fun putShortLE(buf: ByteArray, offset: Int, value: Int) {
            buf[offset] = (value and 0xFF).toByte()
            buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        }

        private fun putIntLE(buf: ByteArray, offset: Int, value: Int) {
            buf[offset] = (value and 0xFF).toByte()
            buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
            buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
            buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
        }

        private fun putLongLE(buf: ByteArray, offset: Int, value: Long) {
            for (i in 0 until 8) {
                buf[offset + i] = ((value ushr (i * 8)) and 0xFFL).toByte()
            }
        }
    }
}
