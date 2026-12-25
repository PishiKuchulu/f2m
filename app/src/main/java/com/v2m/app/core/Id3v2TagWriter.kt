package com.v2m.app.core

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * Builds a compact ID3v2.3 header with UTF-16LE text frames so Persian, Arabic,
 * emoji, and all Unicode titles render accurately across Android & desktop players.
 */
object Id3v2TagWriter {

    fun buildHeader(
        title: String,
        encoder: String = "V2M"
    ): ByteArray {
        val frames = ByteArrayOutputStream()
        if (title.isNotBlank()) {
            frames.write(buildUtf16TextFrame("TIT2", title.trim()))
        }
        if (encoder.isNotBlank()) {
            frames.write(buildUtf16TextFrame("TSSE", encoder.trim()))
        }
        val payload = frames.toByteArray()
        val tagSize = payload.size

        val header = ByteArray(10 + tagSize)
        // "ID3"
        header[0] = 'I'.code.toByte()
        header[1] = 'D'.code.toByte()
        header[2] = '3'.code.toByte()
        // Version 2.3.0
        header[3] = 3
        header[4] = 0
        // Flags
        header[5] = 0
        // Synchsafe 28-bit size
        header[6] = ((tagSize ushr 21) and 0x7F).toByte()
        header[7] = ((tagSize ushr 14) and 0x7F).toByte()
        header[8] = ((tagSize ushr 7) and 0x7F).toByte()
        header[9] = (tagSize and 0x7F).toByte()

        System.arraycopy(payload, 0, header, 10, tagSize)
        return header
    }

    private fun buildUtf16TextFrame(frameId: String, text: String): ByteArray {
        val idBytes = frameId.toByteArray(StandardCharsets.ISO_8859_1)
        val encodedText = text.toByteArray(StandardCharsets.UTF_16LE)
        // Payload: 1 byte encoding (0x01 = UTF-16 with BOM) + 2 byte BOM (FF FE) + UTF-16LE bytes
        val frameSize = 1 + 2 + encodedText.size
        val out = ByteArray(10 + frameSize)

        System.arraycopy(idBytes, 0, out, 0, 4)
        // Big-endian size (ID3v2.3 uses plain 32-bit BE size, not synchsafe)
        out[4] = ((frameSize ushr 24) and 0xFF).toByte()
        out[5] = ((frameSize ushr 16) and 0xFF).toByte()
        out[6] = ((frameSize ushr 8) and 0xFF).toByte()
        out[7] = (frameSize and 0xFF).toByte()
        // Flags = 0
        out[8] = 0
        out[9] = 0
        // UTF-16 with BOM marker
        out[10] = 0x01
        out[11] = 0xFF.toByte()
        out[12] = 0xFE.toByte()
        System.arraycopy(encodedText, 0, out, 13, encodedText.size)
        return out
    }
}
