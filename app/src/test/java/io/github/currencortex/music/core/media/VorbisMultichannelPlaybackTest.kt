package io.github.currencortex.music.core.media

import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import io.github.currencortex.music.data.settings.AudioOutputMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

@androidx.annotation.OptIn(UnstableApi::class)
class VorbisMultichannelPlaybackTest {

    private fun vorbisIdHeader(channels: Int, sampleRate: Int = 44_100): ByteArray =
        ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(0x01)
            put("vorbis".toByteArray(Charsets.US_ASCII))
            putInt(0) // vorbis_version
            put(channels.toByte())
            putInt(sampleRate)
            putInt(0) // bitrate_maximum
            putInt(1_320_000) // bitrate_nominal
            putInt(0) // bitrate_minimum
            put(0xB8.toByte()) // blocksize 256 / 2048
            put(0x01) // framing flag
        }.array()

    @Test
    fun `vorbisHeaderChannelCount extracts channels from valid identification header`() {
        assertEquals(12, vorbisHeaderChannelCount(listOf(vorbisIdHeader(12))))
        assertEquals(16, vorbisHeaderChannelCount(listOf(vorbisIdHeader(16))))
        assertEquals(2, vorbisHeaderChannelCount(listOf(vorbisIdHeader(2))))
        assertEquals(255, vorbisHeaderChannelCount(listOf(vorbisIdHeader(255))))
        assertNull(vorbisHeaderChannelCount(emptyList()))
        assertNull(vorbisHeaderChannelCount(listOf(byteArrayOf(0x03, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte(), 0, 0, 0, 0, 12))))
        assertNull(vorbisHeaderChannelCount(listOf(byteArrayOf(0x01, 'v'.code.toByte(), 'o'.code.toByte()))))
        assertNull(vorbisHeaderChannelCount(listOf(vorbisIdHeader(0))))
    }

    @Test
    fun `repairedVorbisOutputChannelCount repairs Android Codec2 8-channel cap mismatch`() {
        val csd12 = listOf(vorbisIdHeader(12))
        val csd16 = listOf(vorbisIdHeader(16))

        // AOSP c2.android.vorbis.decoder silently reverts >8 channels to default 1 (or previous 2).
        assertEquals(12, repairedVorbisOutputChannelCount(MimeTypes.AUDIO_VORBIS, 12, csd12, reportedChannelCount = 1))
        assertEquals(12, repairedVorbisOutputChannelCount(MimeTypes.AUDIO_VORBIS, 12, csd12, reportedChannelCount = 2))
        assertEquals(16, repairedVorbisOutputChannelCount(MimeTypes.AUDIO_VORBIS, 16, csd16, reportedChannelCount = 1))
        assertEquals(12, repairedVorbisOutputChannelCount(MimeTypes.AUDIO_VORBIS, 12, emptyList(), reportedChannelCount = 1))

        // Prefers the actual Vorbis ID header byte over a stale container declaration.
        assertEquals(12, repairedVorbisOutputChannelCount(MimeTypes.AUDIO_VORBIS, 2, csd12, reportedChannelCount = 1))

        // No-op when decoder already reports the true channel count, when <=8ch, or for other codecs.
        assertNull(repairedVorbisOutputChannelCount(MimeTypes.AUDIO_VORBIS, 12, csd12, reportedChannelCount = 12))
        assertNull(repairedVorbisOutputChannelCount(MimeTypes.AUDIO_VORBIS, 2, listOf(vorbisIdHeader(2)), reportedChannelCount = 2))
        assertNull(repairedVorbisOutputChannelCount(MimeTypes.AUDIO_VORBIS, 8, listOf(vorbisIdHeader(8)), reportedChannelCount = 8))
        assertNull(repairedVorbisOutputChannelCount(MimeTypes.AUDIO_FLAC, 12, emptyList(), reportedChannelCount = 1))
        assertNull(repairedVorbisOutputChannelCount(MimeTypes.AUDIO_OPUS, 12, emptyList(), reportedChannelCount = 1))
    }

    @Test
    fun `shouldDownmixMultichannelToStereo preserves supported routes and protects unsupported ones`() {
        // Stereo / mono never downmixed.
        assertFalse(shouldDownmixMultichannelToStereo(1, AudioOutputMode.AUDIO_TRACK, 35, 4, 4096, false))
        assertFalse(shouldDownmixMultichannelToStereo(2, AudioOutputMode.AUDIO_TRACK, 35, 12, 4096, false))

        // Raw PCM modes bypass DefaultAudioSink processors.
        assertFalse(shouldDownmixMultichannelToStereo(12, AudioOutputMode.BIT_PERFECT, 35, 0xB58FC, 4096, false))
        assertFalse(shouldDownmixMultichannelToStereo(12, AudioOutputMode.NETEASE_USB, 35, 0xB58FC, 4096, false))

        // Standard 5.1 / 7.1 on AudioTrack stays multichannel when supported, downmixes if AudioTrack rejects it.
        assertFalse(shouldDownmixMultichannelToStereo(6, AudioOutputMode.AUDIO_TRACK, 31, 252, 8192, false))
        assertFalse(shouldDownmixMultichannelToStereo(8, AudioOutputMode.AUDIO_TRACK, 35, 6396, 8192, false))
        assertTrue(shouldDownmixMultichannelToStereo(6, AudioOutputMode.AUDIO_TRACK, 31, 252, -2, false))

        // 7.1.4 (12ch) and 9.1.6 (16ch) on AudioTrack: downmix on API <33 or non-spatial/stereo routes;
        // preserve only on API 33+ when AudioTrack and the routed device/Spatializer explicitly support it.
        assertTrue(shouldDownmixMultichannelToStereo(12, AudioOutputMode.AUDIO_TRACK, 31, 0xB58FC, -2, false))
        assertTrue(shouldDownmixMultichannelToStereo(12, AudioOutputMode.AUDIO_TRACK, 32, 0xB58FC, 16384, true))
        assertTrue(shouldDownmixMultichannelToStereo(12, AudioOutputMode.AUDIO_TRACK, 35, 0xB58FC, 16384, false))
        assertFalse(shouldDownmixMultichannelToStereo(12, AudioOutputMode.AUDIO_TRACK, 35, 0xB58FC, 16384, true))
        assertTrue(shouldDownmixMultichannelToStereo(16, AudioOutputMode.AUDIO_TRACK, 35, 0xC3B3FC, -2, true))
        assertFalse(shouldDownmixMultichannelToStereo(16, AudioOutputMode.AUDIO_TRACK, 35, 0xC3B3FC, 32768, true))

        // Odd >8 channel counts with no Android AudioFormat mask always downmix.
        assertTrue(shouldDownmixMultichannelToStereo(9, AudioOutputMode.AUDIO_TRACK, 35, 0, -2, false))
        assertTrue(shouldDownmixMultichannelToStereo(15, AudioOutputMode.AUDIO_TRACK, 35, 0, -2, false))

        // Native Oboe outputs (AAudio / OpenSL ES / Direct) cap at 8 channels, so >8ch downmixes to stereo.
        assertTrue(shouldDownmixMultichannelToStereo(12, AudioOutputMode.AAUDIO, 35, 0xB58FC, 16384, true))
        assertTrue(shouldDownmixMultichannelToStereo(12, AudioOutputMode.OPENSL_ES, 35, 0xB58FC, 16384, true))
        assertTrue(shouldDownmixMultichannelToStereo(16, AudioOutputMode.DIRECT, 35, 0xC3B3FC, 32768, true))
        assertFalse(shouldDownmixMultichannelToStereo(6, AudioOutputMode.AAUDIO, 35, 252, 8192, false))
    }

    @Test
    fun `MultichannelDownmixAudioProcessor is inactive for stereo and downmixes 7_1_4 accurately`() {
        val diagnostics = mutableListOf<String>()
        val processor = MultichannelDownmixAudioProcessor(recordDiagnostic = diagnostics::add) { it.channelCount > 8 }

        // Stereo is inactive (zero-copy bypass).
        assertEquals(
            AudioProcessor.AudioFormat.NOT_SET,
            processor.configure(AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT)),
        )
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertFalse(processor.isActive)

        // 12-channel 7.1.4 downmixes to stereo with balanced Center/LFE and proper L/R isolation.
        val outFormat = processor.configure(AudioProcessor.AudioFormat(44_100, 12, C.ENCODING_PCM_16BIT))
        assertEquals(AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT), outFormat)
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertTrue(processor.isActive)
        assertTrue(diagnostics.any { it.contains("12ch_to_2ch") })

        fun runSingle12ChFrame(activeChannel: Int, amplitude: Short = 16_000): Pair<Short, Short> {
            val input = ByteBuffer.allocate(12 * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (ch in 0 until 12) {
                input.putShort(if (ch == activeChannel) amplitude else 0)
            }
            input.flip()
            processor.queueInput(input)
            assertEquals(0, input.remaining())
            val out = processor.output.order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(4, out.remaining())
            return out.short to out.short
        }

        // FL -> Left only; FR -> Right only.
        assertEquals(16_000.toShort() to 0.toShort(), runSingle12ChFrame(0))
        assertEquals(0.toShort() to 16_000.toShort(), runSingle12ChFrame(1))

        // FC -> equal Left & Right at -3 dB (~0.7071).
        val expectedMinus3Db = (16_000 * sqrt(0.5)).roundToInt()
        val (fcL, fcR) = runSingle12ChFrame(2)
        assertEquals(fcL, fcR)
        assertTrue(abs(fcL - expectedMinus3Db) <= 1)

        // LFE -> equal Left & Right at -6 dB (0.5).
        val (lfeL, lfeR) = runSingle12ChFrame(3)
        assertEquals(8_000.toShort(), lfeL)
        assertEquals(8_000.toShort(), lfeR)

        // BL/SL/TBL -> Left only (-3 dB); TFL -> Left only (unity); mirrored on Right.
        val (blL, blR) = runSingle12ChFrame(4)
        assertTrue(abs(blL - expectedMinus3Db) <= 1)
        assertEquals(0.toShort(), blR)

        val (brL, brR) = runSingle12ChFrame(5)
        assertEquals(0.toShort(), brL)
        assertTrue(abs(brR - expectedMinus3Db) <= 1)

        val (tflL, tflR) = runSingle12ChFrame(8)
        assertEquals(16_000.toShort(), tflL)
        assertEquals(0.toShort(), tflR)

        val (tbrL, tbrR) = runSingle12ChFrame(11)
        assertEquals(0.toShort(), tbrL)
        assertTrue(abs(tbrR - expectedMinus3Db) <= 1)
    }

    @Test
    fun `MultichannelDownmixAudioProcessor handles 16ch float and 24bit PCM without clipping overflow`() {
        val floatProcessor = MultichannelDownmixAudioProcessor(recordDiagnostic = {}) { it.channelCount > 2 }
        assertEquals(
            AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT),
            floatProcessor.configure(AudioProcessor.AudioFormat(48_000, 16, C.ENCODING_PCM_FLOAT)),
        )
        floatProcessor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val hotInput = ByteBuffer.allocate(16 * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(16) { hotInput.putFloat(0.9f) }
        hotInput.flip()
        floatProcessor.queueInput(hotInput)
        val hotOut = floatProcessor.output.order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(8, hotOut.remaining())
        assertEquals(1.0f, hotOut.float, 1e-6f)
        assertEquals(1.0f, hotOut.float, 1e-6f)

        val pcm24Processor = MultichannelDownmixAudioProcessor(recordDiagnostic = {}) { it.channelCount > 2 }
        assertEquals(
            AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_24BIT),
            pcm24Processor.configure(AudioProcessor.AudioFormat(48_000, 6, C.ENCODING_PCM_24BIT)),
        )
        pcm24Processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val in24 = ByteBuffer.allocate(6 * 3).order(ByteOrder.LITTLE_ENDIAN)
        // Put 0.5 on Center (ch 2), 0 on others.
        for (ch in 0 until 6) {
            val sample = if (ch == 2) 4_194_304 else 0 // 0.5 * 2^23
            in24.put((sample and 0xFF).toByte())
            in24.put(((sample shr 8) and 0xFF).toByte())
            in24.put(((sample shr 16) and 0xFF).toByte())
        }
        in24.flip()
        pcm24Processor.queueInput(in24)
        val out24 = pcm24Processor.output.order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(6, out24.remaining())
        fun read24(buf: ByteBuffer): Int {
            val v = (buf.get().toInt() and 0xFF) or ((buf.get().toInt() and 0xFF) shl 8) or (buf.get().toInt() shl 16)
            return if (v and 0x800000 != 0) v or -0x1000000 else v
        }
        val expected24 = (4_194_304 * sqrt(0.5)).roundToInt()
        val left24 = read24(out24)
        val right24 = read24(out24)
        assertEquals(left24, right24)
        assertTrue(abs(left24 - expected24) <= 2)
    }

    @Test
    fun `NeteaseUsbChannelProcessor balances center and LFE evenly across stereo channels`() {
        val processor = NeteaseUsbChannelProcessor(recordDiagnostic = {}) { true }
        assertEquals(
            AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT),
            processor.configure(AudioProcessor.AudioFormat(44_100, 12, C.ENCODING_PCM_16BIT)),
        )
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)

        val input = ByteBuffer.allocate(12 * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (ch in 0 until 12) {
            input.putShort(if (ch == 2) 10_000 else 0) // Center channel only
        }
        input.flip()
        processor.queueInput(input)
        val output = processor.output.order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(4, output.remaining())
        val left = output.short
        val right = output.short
        assertEquals(left, right)
        assertTrue(abs(left - (10_000 * sqrt(0.5)).roundToInt()) <= 1)
    }

    @Test
    fun `platformPcmEncoding maps Media3 synthetic PCM constants to Android AudioFormat values`() {
        assertEquals(2, platformPcmEncoding(C.ENCODING_PCM_16BIT, sdkInt = 26))
        assertEquals(4, platformPcmEncoding(C.ENCODING_PCM_FLOAT, sdkInt = 26))
        assertEquals(2, platformPcmEncoding(C.ENCODING_PCM_24BIT, sdkInt = 30))
        assertEquals(21, platformPcmEncoding(C.ENCODING_PCM_24BIT, sdkInt = 31))
        assertEquals(2, platformPcmEncoding(C.ENCODING_PCM_32BIT, sdkInt = 30))
        assertEquals(22, platformPcmEncoding(C.ENCODING_PCM_32BIT, sdkInt = 31))
    }

    @Test
    fun `EbuR128Meter assigns zero LFE weight for 7_1_4 and 9_1_6 layouts`() {
        assertEquals(1.0, EbuR128Meter.channelWeight(12, 0), 1e-9)
        assertEquals(1.0, EbuR128Meter.channelWeight(12, 2), 1e-9)
        assertEquals(0.0, EbuR128Meter.channelWeight(12, 3), 1e-9)
        assertEquals(1.41, EbuR128Meter.channelWeight(12, 8), 1e-9)
        assertEquals(0.0, EbuR128Meter.channelWeight(16, 3), 1e-9)
        assertEquals(1.41, EbuR128Meter.channelWeight(16, 15), 1e-9)
    }
}
