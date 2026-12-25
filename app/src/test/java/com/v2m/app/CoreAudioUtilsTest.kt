package com.v2m.app

import com.v2m.app.core.FilenameUtils
import com.v2m.app.core.Id3v2TagWriter
import com.v2m.app.core.OggOpusMuxer
import com.v2m.app.core.PcmUtils
import com.v2m.app.core.WavWriter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

class CoreAudioUtilsTest {

    @Test
    fun filenameSanitize_preservesPersianAndRemovesInvalidChars() {
        assertEquals(
            "ویدیو_تست_ 1",
            FilenameUtils.sanitizeBaseName("  ویدیو/تست:   1*  ")
        )
        assertEquals(
            "clip.2026.final",
            FilenameUtils.stripExtension("clip.2026.final.mp4")
        )
        assertEquals(
            "podcast (2).mp3",
            FilenameUtils.resolveUniqueFileName(
                baseName = "podcast",
                extension = "mp3",
                existingNames = setOf("podcast.mp3", "PODCAST (1).mp3")
            )
        )
    }

    @Test
    fun durationAndSizeFormatting_matchExpectedOutput() {
        assertEquals("00:05", FilenameUtils.formatDuration(5_000L))
        assertEquals("02:15", FilenameUtils.formatDuration(135_000L))
        assertEquals("1:01:02", FilenameUtils.formatDuration(3_662_000L))
        assertEquals("1.5 MB", FilenameUtils.formatFileSize((1.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun wavWriter_writesValidRiffHeaderAndSizes() {
        val temp = File.createTempFile("v2m_test", ".wav")
        try {
            val samples = ShortArray(400) { (it * 10).toShort() }
            WavWriter(temp, sampleRate = 44_100, channels = 2).use { writer ->
                writer.writePcmShorts(samples)
            }
            val bytes = temp.readBytes()
            val expectedDataSize = samples.size * 2
            assertEquals(44 + expectedDataSize, bytes.size)
            assertEquals("RIFF", String(bytes, 0, 4, StandardCharsets.US_ASCII))
            assertEquals("WAVE", String(bytes, 8, 4, StandardCharsets.US_ASCII))
            assertEquals("fmt ", String(bytes, 12, 4, StandardCharsets.US_ASCII))
            assertEquals("data", String(bytes, 36, 4, StandardCharsets.US_ASCII))

            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(36 + expectedDataSize, bb.getInt(4))
            assertEquals(1.toShort(), bb.getShort(20)) // PCM
            assertEquals(2.toShort(), bb.getShort(22)) // stereo
            assertEquals(44_100, bb.getInt(24))
            assertEquals(expectedDataSize, bb.getInt(40))
        } finally {
            temp.delete()
        }
    }

    @Test
    fun id3v2Writer_encodesUnicodeTitleWithSynchsafeSize() {
        val header = Id3v2TagWriter.buildHeader(title = "موزیک جدید")
        assertEquals("ID3", String(header, 0, 3, StandardCharsets.US_ASCII))
        assertEquals(3, header[3].toInt()) // ID3v2.3
        assertEquals(0, header[4].toInt())
        val synchsafeSize = ((header[6].toInt() and 0x7F) shl 21) or
            ((header[7].toInt() and 0x7F) shl 14) or
            ((header[8].toInt() and 0x7F) shl 7) or
            (header[9].toInt() and 0x7F)
        assertEquals(header.size - 10, synchsafeSize)
        assertEquals("TIT2", String(header, 10, 4, StandardCharsets.US_ASCII))
        assertEquals(0x01, header[20].toInt()) // UTF-16 with BOM
    }

    @Test
    fun oggOpusMuxer_writesBosTagsAndSingleEosPage() {
        val out = ByteArrayOutputStream()
        OggOpusMuxer(
            output = out,
            channels = 2,
            inputSampleRate = 48_000,
            title = "Sample"
        ).use { muxer ->
            muxer.writeHeaders(preSkipSamples = 312)
            // Synthetic 20ms Opus packet (TOC config 1 => 20 ms / 960 samples)
            muxer.writePacket(byteArrayOf(0x08, 0x11, 0x22, 0x33), 960L, isEndOfStream = false)
            muxer.writePacket(byteArrayOf(0x08, 0x44, 0x55), 960L, isEndOfStream = true)
        }
        val bytes = out.toByteArray()
        assertEquals("OggS", String(bytes, 0, 4, StandardCharsets.US_ASCII))
        assertEquals(0x02, bytes[5].toInt()) // BOS on page 0

        // Count OggS pages and ensure exactly one EOS flag
        var offset = 0
        var pageCount = 0
        var eosCount = 0
        while (offset < bytes.size) {
            assertEquals("OggS", String(bytes, offset, 4, StandardCharsets.US_ASCII))
            val flags = bytes[offset + 5].toInt() and 0xFF
            if ((flags and 0x04) != 0) eosCount++
            val segCount = bytes[offset + 26].toInt() and 0xFF
            var bodyLen = 0
            for (i in 0 until segCount) {
                bodyLen += bytes[offset + 27 + i].toInt() and 0xFF
            }
            offset += 27 + segCount + bodyLen
            pageCount++
        }
        assertEquals(4, pageCount) // OpusHead, OpusTags, packet1, packet2(EOS)
        assertEquals(1, eosCount)
    }

    @Test
    fun pcmUtils_normalizeAndDeinterleave() {
        val stereo = shortArrayOf(100, 300, -200, 200)
        val mono = PcmUtils.normalizeChannels(stereo, stereo.size, inputChannels = 2, targetChannels = 1)
        assertArrayEquals(shortArrayOf(200, 0), mono)

        val (left, right) = PcmUtils.deinterleave(stereo, stereo.size, channels = 2)
        assertArrayEquals(shortArrayOf(100, -200), left)
        assertArrayEquals(shortArrayOf(300, 200), right)

        val resampler = PcmUtils.LinearResampler(44_100, 48_000, channels = 1)
        val in44k = ShortArray(441) { (it * 10).toShort() }
        val out48k = resampler.process(in44k)
        assertTrue(out48k.size in 470..490)
    }
}
