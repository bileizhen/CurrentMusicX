package io.github.currencortex.music.core.media

import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import io.github.currencortex.music.data.settings.AudioOutputMode
import io.github.currencortex.music.data.settings.AudioOutputSettings
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

@androidx.annotation.OptIn(UnstableApi::class)
class HiResPlaybackError1004Test {

    @Test
    fun ensureLittleEndianPcmBufferNormalizesBigEndianWithoutMutatingBoundsOrBytes() {
        val raw = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x11, 0x22, 0x33, 0x44)
        val buffer = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
        buffer.position(2)
        buffer.limit(6)

        assertTrue(ensureLittleEndianPcmBuffer(buffer))
        assertEquals(ByteOrder.LITTLE_ENDIAN, buffer.order())
        assertEquals(2, buffer.position())
        assertEquals(6, buffer.limit())
        val remaining = ByteArray(buffer.remaining())
        buffer.slice().get(remaining)
        assertArrayEquals(byteArrayOf(0x03, 0x04, 0x11, 0x22), remaining)
        // Second call is a no-op once already little-endian.
        assertFalse(ensureLittleEndianPcmBuffer(buffer))
        assertFalse(ensureLittleEndianPcmBuffer(null))

        // Read-only BIG_ENDIAN buffers (e.g. sliced/duplicated MediaCodec outputs) normalize cleanly.
        val readOnly = ByteBuffer.wrap(raw).asReadOnlyBuffer().order(ByteOrder.BIG_ENDIAN)
        readOnly.position(1)
        readOnly.limit(5)
        assertTrue(ensureLittleEndianPcmBuffer(readOnly))
        assertEquals(ByteOrder.LITTLE_ENDIAN, readOnly.order())
        assertEquals(1, readOnly.position())
        assertEquals(5, readOnly.limit())
        val readOnlyBytes = ByteArray(readOnly.remaining())
        readOnly.slice().get(readOnlyBytes)
        assertArrayEquals(byteArrayOf(0x02, 0x03, 0x04, 0x11), readOnlyBytes)
    }

    @Test
    fun isValidAndroidOutputChannelMaskRejectsWaveMasksAndAcceptsCanonicalAndroidMasks() {
        // WAVE/FLAC masks have invalid bits 0-1 and trigger AudioTrack.ERROR_BAD_VALUE (1004).
        assertFalse(isValidAndroidOutputChannelMask(0x1, 1, sdkInt = 37))
        assertFalse(isValidAndroidOutputChannelMask(0x3, 2, sdkInt = 37))
        assertFalse(isValidAndroidOutputChannelMask(0x3F, 6, sdkInt = 37))
        assertFalse(isValidAndroidOutputChannelMask(0x63F, 8, sdkInt = 37))
        // Asymmetric / bit-count mismatch / reserved high bits.
        assertFalse(isValidAndroidOutputChannelMask(0x14, 2, sdkInt = 37))
        assertFalse(isValidAndroidOutputChannelMask(0x5C, 4, sdkInt = 37))
        assertFalse(isValidAndroidOutputChannelMask(0xC, 1, sdkInt = 37))
        assertFalse(isValidAndroidOutputChannelMask(0x1000000C, 3, sdkInt = 37))
        // API < 32 rejects API 32+ bits (e.g. top-side L/R 0x300000).
        assertFalse(isValidAndroidOutputChannelMask(0x3B58FC, 14, sdkInt = 31))

        // Valid Android CHANNEL_OUT_* masks.
        assertTrue(isValidAndroidOutputChannelMask(0x4, 1, sdkInt = 37))       // MONO
        assertTrue(isValidAndroidOutputChannelMask(0xC, 2, sdkInt = 37))       // STEREO
        assertTrue(isValidAndroidOutputChannelMask(0x1C, 3, sdkInt = 37))      // 3.0
        assertTrue(isValidAndroidOutputChannelMask(0xCC, 4, sdkInt = 37))      // QUAD
        assertTrue(isValidAndroidOutputChannelMask(0xFC, 6, sdkInt = 37))      // 5.1
        assertTrue(isValidAndroidOutputChannelMask(0x18FC, 8, sdkInt = 37))    // 7.1 SURROUND
        assertTrue(isValidAndroidOutputChannelMask(0xB58FC, 12, sdkInt = 31))  // 7.1.4
        assertTrue(isValidAndroidOutputChannelMask(0x3B58FC, 14, sdkInt = 32)) // 7.1.6 (API 32+)
    }

    @Test
    fun resolvedDecoderOutputPcmEncodingPreservesValidEncodingsAndRepairsInvalidOnes() {
        // Valid reported PCM encodings need no override.
        assertEquals(null, resolvedDecoderOutputPcmEncoding(C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT, 24))
        assertEquals(null, resolvedDecoderOutputPcmEncoding(C.ENCODING_PCM_24BIT, C.ENCODING_PCM_FLOAT, 24))
        assertEquals(null, resolvedDecoderOutputPcmEncoding(C.ENCODING_PCM_24BIT, null, 24))
        assertEquals(null, resolvedDecoderOutputPcmEncoding(C.ENCODING_PCM_16BIT, null, null))

        // Invalid reported PCM encoding falls back to valid v-bits-per-sample, declared, or 16-bit.
        assertEquals(
            C.ENCODING_PCM_24BIT,
            resolvedDecoderOutputPcmEncoding(C.ENCODING_PCM_16BIT, C.ENCODING_INVALID, 24),
        )
        assertEquals(
            C.ENCODING_PCM_24BIT,
            resolvedDecoderOutputPcmEncoding(C.ENCODING_PCM_24BIT, 999, null),
        )
        assertEquals(
            C.ENCODING_PCM_16BIT,
            resolvedDecoderOutputPcmEncoding(Format.NO_VALUE, C.ENCODING_INVALID, null),
        )

        // Unsupported v-bits-per-sample (e.g. 20-bit FLAC -> Util.getPcmEncoding(20) == 0 -> 1004).
        assertEquals(
            C.ENCODING_PCM_24BIT,
            resolvedDecoderOutputPcmEncoding(C.ENCODING_PCM_24BIT, null, 20),
        )
        assertEquals(
            C.ENCODING_PCM_16BIT,
            resolvedDecoderOutputPcmEncoding(Format.NO_VALUE, null, 20),
        )

        // sanitizeDecoderOutputMediaFormat repairs invalid source channelMask & AUDIO_RAW pcmEncoding.
        val diagnostics = mutableListOf<String>()
        val badWaveRawFormat = Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setSampleRate(96_000)
            .setChannelCount(2)
            .setChannelMask(0x3)
            .setPcmEncoding(C.ENCODING_INVALID)
            .build()
        val sanitized = sanitizeDecoderOutputMediaFormat(badWaveRawFormat, null, diagnostics::add)
        assertEquals(Format.NO_VALUE, sanitized.channelMask)
        assertEquals(C.ENCODING_PCM_16BIT, sanitized.pcmEncoding)
        assertEquals(2, diagnostics.size)
    }

    @Test
    fun resolveSupportedOutputSampleRateFastPathsSupportedAndDownsamplesUnsupportedHiRes() {
        // Fast path: 96 kHz & 192 kHz supported -> unchanged.
        assertEquals(
            96_000,
            resolveSupportedOutputSampleRate(96_000, 0, 2, C.ENCODING_PCM_16BIT) { rate, _, _ -> rate <= 192_000 },
        )
        assertEquals(
            192_000,
            resolveSupportedOutputSampleRate(192_000, 0, 2, C.ENCODING_PCM_16BIT) { rate, _, _ -> rate <= 192_000 },
        )

        // 384 kHz on 192 kHz max AudioTrack -> halves cleanly to 192 kHz.
        assertEquals(
            192_000,
            resolveSupportedOutputSampleRate(384_000, 0, 2, C.ENCODING_PCM_16BIT) { rate, _, _ -> rate <= 192_000 },
        )
        // 384 kHz on 96 kHz max AudioTrack -> 96 kHz.
        assertEquals(
            96_000,
            resolveSupportedOutputSampleRate(384_000, 0, 2, C.ENCODING_PCM_16BIT) { rate, _, _ -> rate <= 96_000 },
        )
        // 192 kHz on 48 kHz max AudioTrack -> 48 kHz.
        assertEquals(
            48_000,
            resolveSupportedOutputSampleRate(192_000, 0, 2, C.ENCODING_PCM_16BIT) { rate, _, _ -> rate <= 48_000 },
        )
        // 352.8 kHz / 176.4 kHz stay in 44.1 kHz clock family.
        assertEquals(
            176_400,
            resolveSupportedOutputSampleRate(352_800, 0, 2, C.ENCODING_PCM_16BIT) { rate, _, _ -> rate <= 192_000 },
        )
        assertEquals(
            44_100,
            resolveSupportedOutputSampleRate(176_400, 0, 2, C.ENCODING_PCM_16BIT) { rate, _, _ -> rate <= 48_000 },
        )
        // Ultra-low unsupported rate upsamples to 44.1 kHz.
        assertEquals(
            44_100,
            resolveSupportedOutputSampleRate(2_000, 0, 2, C.ENCODING_PCM_16BIT) { rate, _, _ -> rate >= 44_100 },
        )
    }

    @Test
    fun outputSampleRateProcessorPassThroughWhenSupportedAndResamplesWhenAudioTrackRejectsHiRes() {
        val diagnostics = mutableListOf<String>()
        val passthrough = OutputSampleRateProcessor(
            requestedRate = { 0 },
            supportsSampleRate = { rate, _, _ -> rate <= 192_000 },
            recordDiagnostic = diagnostics::add,
        )
        val input192k = AudioProcessor.AudioFormat(192_000, 2, C.ENCODING_PCM_16BIT)
        val outSupported = passthrough.configure(input192k)
        assertEquals(192_000, outSupported.sampleRate)
        assertFalse(passthrough.isActive)
        assertTrue(diagnostics.isEmpty())

        // Device rejects 192 kHz (e.g. AudioTrack.getMinBufferSize == ERROR_BAD_VALUE), accepts <= 96 kHz.
        val resampler = OutputSampleRateProcessor(
            requestedRate = { 0 },
            supportsSampleRate = { rate, _, _ -> rate <= 96_000 },
            recordDiagnostic = diagnostics::add,
        )
        val outFallback = resampler.configure(input192k)
        assertEquals(96_000, outFallback.sampleRate)
        assertTrue(resampler.isActive)
        assertEquals(1, diagnostics.size)

        // Verify Sonic actually resamples a 192 kHz PCM buffer to 96 kHz without throwing.
        resampler.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val pcmIn = ByteBuffer.allocate(1920 * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 1920) {
            val sample = ((i % 64) * 200).toShort()
            pcmIn.putShort(sample)
            pcmIn.putShort(sample)
        }
        pcmIn.flip()
        resampler.queueInput(pcmIn)
        resampler.queueEndOfStream()
        var producedBytes = 0
        while (!resampler.isEnded) {
            val out = resampler.output
            producedBytes += out.remaining()
            out.position(out.limit())
            if (producedBytes > 0 && !out.hasRemaining() && !resampler.isEnded) break
        }
        assertTrue("Expected resampled PCM output bytes", producedBytes > 0)

        // Direct / bypassProcessing mode skips both user-requested and automatic AudioTrack resampling.
        val directDiagnostics = mutableListOf<String>()
        val directBypass = OutputSampleRateProcessor(
            requestedRate = { 48_000 },
            bypassResampling = { true },
            supportsSampleRate = { rate, _, _ -> rate <= 48_000 },
            recordDiagnostic = directDiagnostics::add,
        )
        val outDirect = directBypass.configure(input192k)
        assertEquals(192_000, outDirect.sampleRate)
        assertFalse(directBypass.isActive)
        assertTrue(directDiagnostics.isEmpty())

        // Invalid sampleRate / channelCount throws UnhandledAudioFormatException rather than 1004.
        try {
            resampler.configure(AudioProcessor.AudioFormat(0, 2, C.ENCODING_PCM_16BIT))
            fail("Expected UnhandledAudioFormatException for sampleRate=0")
        } catch (_: AudioProcessor.UnhandledAudioFormatException) {
            // Expected.
        }
    }

    @Test
    fun musicAudioOutputProviderSanitizesWaveMaskRetriesAndTranslatesRuntimeErrors() {
        val seenChannelMasks = mutableListOf<Int>()
        val waveMaskProvider = object : FakeAudioOutputProvider() {
            override fun getOutputConfig(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.OutputConfig {
                seenChannelMasks.add(formatConfig.format.channelMask)
                if (formatConfig.format.channelMask != Format.NO_VALUE) {
                    throw IllegalStateException("AudioTrack.ERROR_BAD_VALUE")
                }
                return AudioOutputProvider.OutputConfig.Builder()
                    .setSampleRate(formatConfig.format.sampleRate)
                    .setChannelMask(0xC)
                    .setEncoding(C.ENCODING_PCM_16BIT)
                    .setBufferSize(8192)
                    .build()
            }
        }
        val provider = MusicAudioOutputProvider(
            manager = null,
            settings = { AudioOutputSettings(mode = AudioOutputMode.AUDIO_TRACK) },
            report = {},
            fallback = waveMaskProvider,
            recordDiagnostic = {},
        )

        // WAVE stereo channel mask 0x3 is cleared proactively before reaching fallback.
        val waveFormat = Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setSampleRate(96_000)
            .setChannelCount(2)
            .setChannelMask(0x3)
            .setPcmEncoding(C.ENCODING_PCM_16BIT)
            .build()
        val config = provider.getOutputConfig(AudioOutputProvider.FormatConfig.Builder(waveFormat).build())
        assertEquals(96_000, config.sampleRate)
        assertEquals(listOf(Format.NO_VALUE), seenChannelMasks)

        // Valid-looking mask that fallback still rejects with IllegalStateException retries once without channelMask.
        seenChannelMasks.clear()
        val rejectedMaskFormat = Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setSampleRate(96_000)
            .setChannelCount(6)
            .setChannelMask(0xFC)
            .setPcmEncoding(C.ENCODING_PCM_16BIT)
            .build()
        provider.getOutputConfig(AudioOutputProvider.FormatConfig.Builder(rejectedMaskFormat).build())
        assertEquals(listOf(0xFC, Format.NO_VALUE), seenChannelMasks)

        // Persistent IllegalStateException (e.g. AudioTrack.getMinBufferSize == ERROR_BAD_VALUE)
        // becomes ConfigurationException instead of leaking as errorCode=1004.
        val failingProvider = MusicAudioOutputProvider(
            manager = null,
            settings = { AudioOutputSettings(mode = AudioOutputMode.AUDIO_TRACK) },
            report = {},
            fallback = object : FakeAudioOutputProvider() {
                override fun getOutputConfig(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.OutputConfig {
                    throw IllegalStateException("AudioTrack.ERROR_BAD_VALUE")
                }
            },
            recordDiagnostic = {},
        )
        try {
            failingProvider.getOutputConfig(
                AudioOutputProvider.FormatConfig.Builder(
                    Format.Builder()
                        .setSampleMimeType(MimeTypes.AUDIO_RAW)
                        .setSampleRate(384_000)
                        .setChannelCount(2)
                        .setPcmEncoding(C.ENCODING_PCM_16BIT)
                        .build(),
                ).build(),
            )
            fail("Expected AudioOutputProvider.ConfigurationException")
        } catch (_: AudioOutputProvider.ConfigurationException) {
            // Expected.
        }

        // Invalid PCM encoding becomes ConfigurationException instead of IllegalArgumentException (1004).
        try {
            provider.getOutputConfig(
                AudioOutputProvider.FormatConfig.Builder(
                    Format.Builder()
                        .setSampleMimeType(MimeTypes.AUDIO_RAW)
                        .setSampleRate(96_000)
                        .setChannelCount(2)
                        .setPcmEncoding(C.ENCODING_INVALID)
                        .build(),
                ).build(),
            )
            fail("Expected AudioOutputProvider.ConfigurationException for invalid PCM encoding")
        } catch (_: AudioOutputProvider.ConfigurationException) {
            // Expected.
        }

        // Raw-PCM mode race in getAudioOutput throws InitializationException instead of bare IllegalStateException (1004).
        val rawModeProvider = MusicAudioOutputProvider(
            manager = null,
            settings = { AudioOutputSettings(mode = AudioOutputMode.BIT_PERFECT) },
            report = {},
            fallback = waveMaskProvider,
            recordDiagnostic = {},
        )
        try {
            rawModeProvider.getAudioOutput(config)
            fail("Expected AudioOutputProvider.InitializationException")
        } catch (error: AudioOutputProvider.InitializationException) {
            assertTrue(error.cause is IllegalStateException)
        }
    }

    @Test
    fun bitPerfectAudioSinkNormalizesBigEndianBuffersAndTranslatesConfigureRuntimeErrors() {
        var observedOrder: ByteOrder? = null
        var throwOnConfigure: RuntimeException? = null
        val delegate = object : StubAudioSink() {
            override fun configure(config: AudioSink.AudioSinkConfig) {
                throwOnConfigure?.let { throw it }
            }

            override fun handleBuffer(
                buffer: ByteBuffer,
                presentationTimeUs: Long,
                encodedAccessUnitCount: Int,
            ): Boolean {
                observedOrder = buffer.order()
                return true
            }
        }
        val sink = BitPerfectAudioSink(
            normal = delegate,
            settings = { AudioOutputSettings(mode = AudioOutputMode.AUDIO_TRACK) },
            report = {},
            open = { _, _, _ -> error("Raw stream should not open in AUDIO_TRACK mode") },
        )

        val pcmBuffer = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
        assertTrue(sink.handleBuffer(pcmBuffer, 0L, 1))
        assertEquals(ByteOrder.LITTLE_ENDIAN, observedOrder)

        throwOnConfigure = IllegalStateException("AudioTrack.ERROR_BAD_VALUE")
        val hiResFormat = Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setSampleRate(192_000)
            .setChannelCount(2)
            .setPcmEncoding(C.ENCODING_PCM_24BIT)
            .build()
        try {
            sink.configure(AudioSink.AudioSinkConfig.Builder(hiResFormat).build())
            fail("Expected AudioSink.ConfigurationException")
        } catch (error: AudioSink.ConfigurationException) {
            assertTrue(error.cause is IllegalStateException)
        }
    }

    private open class FakeAudioOutputProvider : AudioOutputProvider {
        override fun getFormatSupport(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.FormatSupport =
            AudioOutputProvider.FormatSupport.Builder()
                .setFormatSupportLevel(AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY)
                .build()

        override fun getOutputConfig(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.OutputConfig =
            AudioOutputProvider.OutputConfig.Builder()
                .setSampleRate(formatConfig.format.sampleRate)
                .setChannelMask(0xC)
                .setEncoding(C.ENCODING_PCM_16BIT)
                .setBufferSize(4096)
                .build()

        override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput =
            throw AudioOutputProvider.InitializationException()

        override fun addListener(listener: AudioOutputProvider.Listener) = Unit
        override fun removeListener(listener: AudioOutputProvider.Listener) = Unit
        override fun release() = Unit
    }

    private open class StubAudioSink : AudioSink {
        override fun setListener(listener: AudioSink.Listener) = Unit
        override fun supportsFormat(format: Format): Boolean = true
        override fun getFormatSupport(format: Format): Int = AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
        override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport = AudioOffloadSupport.DEFAULT_UNSUPPORTED
        override fun getCurrentPositionUs(sourceEnded: Boolean): Long = AudioSink.CURRENT_POSITION_NOT_SET
        override fun configure(config: AudioSink.AudioSinkConfig) = Unit
        override fun play() = Unit
        override fun handleDiscontinuity() = Unit
        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean = true
        override fun playToEndOfStream() = Unit
        override fun isEnded(): Boolean = false
        override fun hasPendingData(): Boolean = false
        override fun setPlaybackParameters(playbackParameters: PlaybackParameters) = Unit
        override fun getPlaybackParameters(): PlaybackParameters = PlaybackParameters.DEFAULT
        override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) = Unit
        override fun getSkipSilenceEnabled(): Boolean = false
        override fun setAudioAttributes(audioAttributes: AudioAttributes) = Unit
        override fun getAudioAttributes(): AudioAttributes = AudioAttributes.DEFAULT
        override fun setAudioSessionId(audioSessionId: Int) = Unit
        override fun setAuxEffectInfo(auxEffectInfo: AuxEffectInfo) = Unit
        override fun enableTunnelingV21() = Unit
        override fun disableTunneling() = Unit
        override fun setVolume(volume: Float) = Unit
        override fun getAudioTrackBufferSizeUs(): Long = 0L
        override fun pause() = Unit
        override fun flush() = Unit
        override fun reset() = Unit
        override fun release() = Unit
    }
}
