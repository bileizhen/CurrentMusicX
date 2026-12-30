package io.github.currencortex.music.core.media

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink

@androidx.annotation.OptIn(UnstableApi::class)
internal class DockRenderersFactory(context: Context, private val meter: DockAudioLevel,
    private val probe: TrackEnergyProbe? = null,
    private val originalPreset: () -> NeteaseOriginalPreset? = { null },
    private val originalFailure: (NeteaseOriginalPreset?, String) -> Unit = { _, _ -> },
    private val originalProcessing: (NeteaseOriginalPreset) -> Unit = {},
    private val kugouPreset: () -> KugouOriginalPreset? = { null },
    private val kugouFailure: (KugouOriginalPreset?, String) -> Unit = { _, _ -> },
    private val kugouProcessing: (KugouOriginalPreset) -> Unit = {},
    private val outputSampleRate: () -> Int = { 0 },
    private val outputSettings: () -> io.github.currencortex.music.data.settings.AudioOutputSettings = {
        io.github.currencortex.music.data.settings.AudioOutputSettings(sampleRate = outputSampleRate()) },
    private val outputStatus: (String) -> Unit = {},
    private val diagnostics: io.github.currencortex.music.core.media.engine.AudioDiagnostics? = null,
    private val primary: () -> Boolean = { true },
    private val router: io.github.currencortex.music.core.media.engine.AudioOutputRouter? = null,
    private val processingSettings: () -> io.github.currencortex.music.data.settings.AudioOutputSettings = outputSettings,
    private val formatState: io.github.currencortex.music.core.media.engine.AudioFormatState = io.github.currencortex.music.core.media.engine.AudioFormatState(),
    private val adaptiveSettings: () -> io.github.currencortex.music.data.settings.AdaptiveAudioSettings = { io.github.currencortex.music.data.settings.AdaptiveAudioSettings() },
    private val hapticTimeline: MusicHapticTimeline = MusicHapticTimeline(),
    private val adaptiveReport: (AdaptiveAudioRuntime) -> Unit = {},
    private val volumeNormalizationSettings: () -> VolumeNormalizationSettings = { VolumeNormalizationSettings() },
    private val volumeNormalizationTrack: () -> TrackLoudnessSpec = { TrackLoudnessSpec() },
    private val volumeNormalizationMeasured: (String, Float, Float, Int) -> Unit = { _, _, _, _ -> },
    private val volumeNormalizationReport: (VolumeNormalizationRuntime) -> Unit = {}) : DefaultRenderersFactory(context) {
    private val latestSourceBits = java.util.concurrent.atomic.AtomicInteger(16)
    init {
        // Allow Media3 to try secondary platform decoders (e.g. c2.android.flac.decoder)
        // if the primary decoder fails initialization on newer Android versions.
        setEnableDecoderFallback(true)
    }
    override fun buildAudioRenderers(context: Context, extensionRendererMode: Int,
        mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector, enableDecoderFallback: Boolean,
        audioSink: AudioSink, eventHandler: android.os.Handler,
        eventListener: androidx.media3.exoplayer.audio.AudioRendererEventListener,
        out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>) {
        // The app uses platform audio decoders. Preserve the source's declared integer
        // precision instead of Media3's automatic float preference in bit-perfect mode.
        out.add(object : androidx.media3.exoplayer.audio.MediaCodecAudioRenderer(context, codecAdapterFactory,
            mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, audioSink) {
            override fun getDurationToProgressUs(positionUs: Long, elapsedRealtimeUs: Long,
                isOnBufferAvailableListenerRegistered: Boolean): Long {
                val normalUs = super.getDurationToProgressUs(positionUs, elapsedRealtimeUs, isOnBufferAvailableListenerRegistered)
                // With a full AudioTrack, Media3 can sleep for half its buffer. currentPosition then
                // advances in large steps, folding distinct onsets into one service poll.
                return if (state == androidx.media3.exoplayer.Renderer.STATE_STARTED)
                    hapticTimeline.rendererWakeupIntervalUs(normalUs) else normalUs
            }
            override fun getMediaFormat(format: androidx.media3.common.Format, codecMimeType: String,
                codecMaxInputSize: Int, codecOperatingRate: Float): android.media.MediaFormat {
                val result = super.getMediaFormat(format, codecMimeType, codecMaxInputSize, codecOperatingRate)
                if (outputSettings().mode.rawPcm) {
                    CurrentMusicAudioDiagnostics.format("source.declared", format)
                    val requestedEncoding = when {
                        format.pcmEncoding !in BitPerfectAudioSink.PCM_ENCODINGS -> androidx.media3.common.C.ENCODING_PCM_16BIT
                        android.os.Build.VERSION.SDK_INT < 31 &&
                            (format.pcmEncoding == androidx.media3.common.C.ENCODING_PCM_24BIT ||
                                format.pcmEncoding == androidx.media3.common.C.ENCODING_PCM_32BIT) ->
                            androidx.media3.common.C.ENCODING_PCM_FLOAT
                        else -> format.pcmEncoding
                    }
                    result.setInteger(android.media.MediaFormat.KEY_PCM_ENCODING, requestedEncoding)
                    CurrentMusicAudioDiagnostics.record("decoder.requestedPcmEncoding=${result.getInteger(android.media.MediaFormat.KEY_PCM_ENCODING)}; source metadata is not decoded PCM")
                }
                return result
            }
            override fun onOutputFormatChanged(format: androidx.media3.common.Format, mediaFormat: android.media.MediaFormat?) {
                repairVorbisOutputMediaFormat(format, mediaFormat)
                val declaredBits = when (format.pcmEncoding) {
                    androidx.media3.common.C.ENCODING_PCM_24BIT -> 24
                    androidx.media3.common.C.ENCODING_PCM_32BIT -> 32
                    else -> 16
                }
                latestSourceBits.set(declaredBits)
                runCatching {
                    formatState.source(io.github.currencortex.music.core.media.engine.AudioPcmFormat(
                        format.sampleRate.takeIf { it > 0 }, format.pcmEncoding.takeIf { it > 0 }, format.channelCount.takeIf { it > 0 }))
                    if (primary()) diagnostics?.let(formatState::publish)
                }
                if (outputSettings().mode.rawPcm) {
                    CurrentMusicAudioDiagnostics.format("source.declared", format)
                    fun number(key: String) = mediaFormat?.takeIf { it.containsKey(key) }?.getInteger(key)
                    CurrentMusicAudioDiagnostics.record("decoder.output rate=${number(android.media.MediaFormat.KEY_SAMPLE_RATE)} " +
                        "encoding=${number(android.media.MediaFormat.KEY_PCM_ENCODING)} channels=${number(android.media.MediaFormat.KEY_CHANNEL_COUNT)}; absent fields are unknown, not hardware limitations")
                }
                if (outputSettings().mode.rawPcm &&
                    format.sampleMimeType != androidx.media3.common.MimeTypes.AUDIO_RAW && mediaFormat != null &&
                    format.pcmEncoding in BitPerfectAudioSink.PCM_ENCODINGS) {
                    val actual = if (mediaFormat.containsKey(android.media.MediaFormat.KEY_PCM_ENCODING))
                        mediaFormat.getInteger(android.media.MediaFormat.KEY_PCM_ENCODING) else androidx.media3.common.C.ENCODING_PCM_16BIT
                    if (!decoderPreservesPrecision(format.pcmEncoding, actual)) {
                        if (outputSettings().mode == io.github.currencortex.music.data.settings.AudioOutputMode.BIT_PERFECT) {
                            val reason = "${outputSettings().mode.label} 已停止：[DECODER_PCM_MISMATCH] 解码器输出 ${pcmLabel(actual)}($actual)，与源声明 ${pcmLabel(format.pcmEncoding)}(${format.pcmEncoding}) 不一致"
                            CurrentMusicAudioDiagnostics.record(reason)
                            outputStatus(reason)
                            throw createRendererException(IllegalStateException(reason), format,
                                androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)
                        } else {
                            CurrentMusicAudioDiagnostics.record("decoder.precisionReduced declared=${format.pcmEncoding} actual=$actual")
                        }
                    }
                }
                val sanitizedFormat = sanitizeDecoderOutputMediaFormat(format, mediaFormat)
                super.onOutputFormatChanged(sanitizedFormat, mediaFormat)
            }
            override fun processOutputBuffer(
                positionUs: Long,
                elapsedRealtimeUs: Long,
                codec: androidx.media3.exoplayer.mediacodec.MediaCodecAdapter?,
                buffer: java.nio.ByteBuffer?,
                bufferIndex: Int,
                bufferFlags: Int,
                sampleCount: Int,
                bufferPresentationTimeUs: Long,
                isDecodeOnlyBuffer: Boolean,
                isLastBuffer: Boolean,
                format: androidx.media3.common.Format,
            ): Boolean {
                // DefaultAudioSink.handleBuffer() enforces ByteOrder.LITTLE_ENDIAN with
                // Preconditions.checkArgument (uncaught -> errorCode=1004). Some Android 17+
                // and vendor FLAC decoders return ByteBuffers with JVM's default BIG_ENDIAN.
                ensureLittleEndianPcmBuffer(buffer)
                return super.processOutputBuffer(
                    positionUs, elapsedRealtimeUs, codec, buffer, bufferIndex, bufferFlags,
                    sampleCount, bufferPresentationTimeUs, isDecodeOnlyBuffer, isLastBuffer, format,
                )
            }
        })
    }
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink {
        val sink = BitPerfectAudioSink(context, DefaultAudioSink.Builder(context).setEnableFloatOutput(false)
            .setEnableAudioOutputPlaybackParameters(false)
            .setAudioOutputProvider(MusicAudioOutputProvider(context, outputSettings, outputStatus,
                diagnostics = diagnostics, primary = primary, router = router))
            // Keep the optional stage present before an engine import, so an existing
            // playback session can begin using it without recreating the player.
            .setAudioProcessors(arrayOf(MultichannelDownmixAudioProcessor { audioFormat ->
                val current = outputSettings()
                shouldDownmixMultichannelToStereo(context, current.mode, current.deviceKey, audioFormat)
            }, LoudnessNormalizationProcessor({
                val settings = volumeNormalizationSettings()
                if (processingSettings().mode.bypassProcessing) settings.copy(enabled = false) else settings
            }, volumeNormalizationTrack, volumeNormalizationMeasured, volumeNormalizationReport), NeteaseOriginalAudioProcessor({
                if (processingSettings().mode.bypassProcessing) null else originalPreset()
            }, originalFailure, originalProcessing), KugouOriginalAudioProcessor({
                if (processingSettings().mode.bypassProcessing) null else kugouPreset()
            }, kugouFailure, kugouProcessing), AdaptiveAudioProcessor({
                val settings = adaptiveSettings()
                if (processingSettings().mode.bypassProcessing) settings.copy(enabled = false) else settings
            }, hapticTimeline, adaptiveReport), DockAudioProcessor(meter, probe), OutputSampleRateProcessor(
                requestedRate = { if (processingSettings().mode.bypassProcessing) 0 else outputSampleRate() },
                bypassResampling = { processingSettings().mode.bypassProcessing },
            ))).build(), outputSettings, outputStatus, diagnostics, primary) { latestSourceBits.get() }
        return diagnostics?.let { io.github.currencortex.music.core.media.engine.DiagnosticAudioSink(sink, it, primary, formatState) } ?: sink
    }
}

internal fun decoderPreservesPrecision(declared: Int, actual: Int): Boolean {
    if (actual == declared) return true
    return when (declared) {
        androidx.media3.common.C.ENCODING_PCM_16BIT ->
            actual in setOf(
                androidx.media3.common.C.ENCODING_PCM_24BIT,
                androidx.media3.common.C.ENCODING_PCM_32BIT,
                androidx.media3.common.C.ENCODING_PCM_FLOAT,
            )
        androidx.media3.common.C.ENCODING_PCM_24BIT ->
            actual in setOf(
                androidx.media3.common.C.ENCODING_PCM_32BIT,
                androidx.media3.common.C.ENCODING_PCM_FLOAT,
            )
        else -> false
    }
}

private val VORBIS_HEADER_MAGIC = byteArrayOf(
    0x01,
    'v'.code.toByte(),
    'o'.code.toByte(),
    'r'.code.toByte(),
    'b'.code.toByte(),
    'i'.code.toByte(),
    's'.code.toByte(),
)

/** Extracts the channel count byte from a Vorbis identification header packet (`csd-0`). */
internal fun vorbisHeaderChannelCount(initializationData: List<ByteArray>): Int? {
    val idHeader = initializationData.firstOrNull() ?: return null
    if (idHeader.size < 12) return null
    for (i in VORBIS_HEADER_MAGIC.indices) {
        if (idHeader[i] != VORBIS_HEADER_MAGIC[i]) return null
    }
    return (idHeader[11].toInt() and 0xFF).takeIf { it > 0 }
}

/**
 * Android's AOSP `c2.android.vorbis.decoder` restricts its `C2StreamChannelCountInfo` parameter to
 * `1..8` with `StrictValueWithNoDeps`, which silently reverts `channel-count` to its previous value
 * (default `1`) while Tremolo still writes all `mVi->channels` interleaved PCM channels into output
 * buffers. Returns the true channel count when that mismatch occurs, or null when no repair applies.
 */
internal fun repairedVorbisOutputChannelCount(
    sampleMimeType: String?,
    declaredChannelCount: Int,
    initializationData: List<ByteArray>,
    reportedChannelCount: Int,
): Int? {
    if (sampleMimeType != androidx.media3.common.MimeTypes.AUDIO_VORBIS) return null
    val expected = vorbisHeaderChannelCount(initializationData) ?: declaredChannelCount
    if (expected <= 8 || reportedChannelCount == expected) return null
    return expected
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun repairVorbisOutputMediaFormat(
    format: androidx.media3.common.Format,
    mediaFormat: android.media.MediaFormat?,
): Int? {
    if (mediaFormat == null) return null
    val reported = if (mediaFormat.containsKey(android.media.MediaFormat.KEY_CHANNEL_COUNT)) {
        mediaFormat.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
    } else {
        androidx.media3.common.Format.NO_VALUE
    }
    val repaired = repairedVorbisOutputChannelCount(
        sampleMimeType = format.sampleMimeType,
        declaredChannelCount = format.channelCount,
        initializationData = format.initializationData,
        reportedChannelCount = reported,
    ) ?: return null
    mediaFormat.setInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT, repaired)
    if (mediaFormat.containsKey(android.media.MediaFormat.KEY_CHANNEL_MASK)) {
        val reportedMask = mediaFormat.getInteger(android.media.MediaFormat.KEY_CHANNEL_MASK)
        if (Integer.bitCount(reportedMask) != repaired) {
            mediaFormat.setInteger(android.media.MediaFormat.KEY_CHANNEL_MASK, 0)
        }
    }
    CurrentMusicAudioDiagnostics.record(
        "decoder.vorbisChannelCountRepaired declared=$repaired reported=$reported",
    )
    return repaired
}

/**
 * Normalizes decoded PCM output buffers to [java.nio.ByteOrder.LITTLE_ENDIAN] without altering
 * buffer position, limit, or contents. Returns true if the buffer's byte order was changed.
 */
internal fun ensureLittleEndianPcmBuffer(buffer: java.nio.ByteBuffer?): Boolean {
    if (buffer == null || buffer.order() == java.nio.ByteOrder.LITTLE_ENDIAN) return false
    buffer.order(java.nio.ByteOrder.LITTLE_ENDIAN)
    return true
}

private val CHANNEL_OUT_LR_PAIRS = arrayOf(
    0x4 to 0x8,             // FL / FR
    0x40 to 0x80,           // BL / BR
    0x100 to 0x200,         // FLC / FRC
    0x800 to 0x1000,        // SL / SR
    0x4000 to 0x10000,      // TFL / TFR
    0x20000 to 0x80000,     // TBL / TBR
    0x100000 to 0x200000,   // TSL / TSR
    0x400000 to 0x1000000,  // BFL / BFR
    0x4000000 to 0x8000000, // FWL / FWR
)

/**
 * Validates that [mask] is a legal Android [android.media.AudioFormat] `CHANNEL_OUT_*` bitmask
 * matching [channelCount]. Rejects WAVE/FLAC speaker masks (e.g. stereo `0x3`, 5.1 `0x3F`) that
 * set invalid bits 0-1 and cause `AudioTrack.getMinBufferSize()` to fail with `ERROR_BAD_VALUE`.
 */
internal fun isValidAndroidOutputChannelMask(
    mask: Int,
    channelCount: Int,
    sdkInt: Int = android.os.Build.VERSION.SDK_INT,
): Boolean {
    if (mask <= 0 || channelCount <= 0) return false
    val validBits = if (sdkInt >= 32) 0x0FFFFFFC else 0x000FFFFC
    if ((mask and validBits.inv()) != 0) return false
    if (Integer.bitCount(mask) != channelCount) return false
    return when (channelCount) {
        1 -> mask == 0x4
        2 -> mask == 0xC
        else -> (mask and 0xC) == 0xC &&
            CHANNEL_OUT_LR_PAIRS.all { (left, right) -> ((mask and left) != 0) == ((mask and right) != 0) }
    }
}

/**
 * Returns a valid linear-PCM encoding override when a decoder's reported `pcm-encoding` or
 * `v-bits-per-sample` would otherwise cause Media3's `DefaultAudioSink` to fail its linear-PCM
 * precondition (`errorCode=1004`), or null when no repair is needed.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun resolvedDecoderOutputPcmEncoding(
    declaredPcmEncoding: Int,
    reportedPcmEncoding: Int?,
    reportedBitsPerSample: Int?,
): Int? {
    if (reportedPcmEncoding != null) {
        if (androidx.media3.common.util.Util.isEncodingLinearPcm(reportedPcmEncoding)) return null
        val fromBits = reportedBitsPerSample
            ?.let(androidx.media3.common.util.Util::getPcmEncoding)
            ?.takeIf(androidx.media3.common.util.Util::isEncodingLinearPcm)
        return fromBits
            ?: declaredPcmEncoding.takeIf(androidx.media3.common.util.Util::isEncodingLinearPcm)
            ?: androidx.media3.common.C.ENCODING_PCM_16BIT
    }
    if (reportedBitsPerSample != null) {
        val fromBits = androidx.media3.common.util.Util.getPcmEncoding(reportedBitsPerSample)
        if (!androidx.media3.common.util.Util.isEncodingLinearPcm(fromBits)) {
            return declaredPcmEncoding.takeIf(androidx.media3.common.util.Util::isEncodingLinearPcm)
                ?: androidx.media3.common.C.ENCODING_PCM_16BIT
        }
    }
    return null
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun sanitizeDecoderOutputMediaFormat(
    format: androidx.media3.common.Format,
    mediaFormat: android.media.MediaFormat?,
    recordDiagnostic: (String) -> Unit = CurrentMusicAudioDiagnostics::record,
): androidx.media3.common.Format {
    var effectiveChannelCount = format.channelCount
    if (mediaFormat != null) {
        val reportedRate = if (mediaFormat.containsKey(android.media.MediaFormat.KEY_SAMPLE_RATE)) {
            mediaFormat.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
        } else {
            androidx.media3.common.Format.NO_VALUE
        }
        if (reportedRate <= 0 && format.sampleRate > 0) {
            mediaFormat.setInteger(android.media.MediaFormat.KEY_SAMPLE_RATE, format.sampleRate)
            recordDiagnostic("decoder.sampleRateRepaired declared=${format.sampleRate} reported=$reportedRate")
        }

        val reportedChannels = if (mediaFormat.containsKey(android.media.MediaFormat.KEY_CHANNEL_COUNT)) {
            mediaFormat.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
        } else {
            androidx.media3.common.Format.NO_VALUE
        }
        if (reportedChannels <= 0 && format.channelCount > 0) {
            mediaFormat.setInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT, format.channelCount)
            recordDiagnostic("decoder.channelCountRepaired declared=${format.channelCount} reported=$reportedChannels")
        } else if (reportedChannels > 0) {
            effectiveChannelCount = reportedChannels
        }

        if (format.sampleMimeType != androidx.media3.common.MimeTypes.AUDIO_RAW) {
            val reportedPcm = if (mediaFormat.containsKey(android.media.MediaFormat.KEY_PCM_ENCODING)) {
                mediaFormat.getInteger(android.media.MediaFormat.KEY_PCM_ENCODING)
            } else {
                null
            }
            val reportedBits = if (mediaFormat.containsKey("v-bits-per-sample")) {
                mediaFormat.getInteger("v-bits-per-sample")
            } else {
                null
            }
            val repairedPcm = resolvedDecoderOutputPcmEncoding(format.pcmEncoding, reportedPcm, reportedBits)
            if (repairedPcm != null) {
                mediaFormat.setInteger(android.media.MediaFormat.KEY_PCM_ENCODING, repairedPcm)
                recordDiagnostic(
                    "decoder.pcmEncodingRepaired reported=$reportedPcm bits=$reportedBits repaired=$repairedPcm",
                )
            }
        }

        if (mediaFormat.containsKey(android.media.MediaFormat.KEY_CHANNEL_MASK)) {
            val reportedMask = mediaFormat.getInteger(android.media.MediaFormat.KEY_CHANNEL_MASK)
            if (reportedMask != 0 && !isValidAndroidOutputChannelMask(reportedMask, effectiveChannelCount)) {
                mediaFormat.setInteger(android.media.MediaFormat.KEY_CHANNEL_MASK, 0)
                recordDiagnostic(
                    "decoder.channelMaskCleared reported=0x${reportedMask.toString(16)} channels=$effectiveChannelCount",
                )
            }
        }
    }

    var sanitized = format
    if (sanitized.channelMask != androidx.media3.common.Format.NO_VALUE &&
        !isValidAndroidOutputChannelMask(sanitized.channelMask, effectiveChannelCount)
    ) {
        recordDiagnostic(
            "source.channelMaskCleared mask=0x${sanitized.channelMask.toString(16)} channels=$effectiveChannelCount",
        )
        sanitized = sanitized.buildUpon().setChannelMask(androidx.media3.common.Format.NO_VALUE).build()
    }
    if (sanitized.sampleMimeType == androidx.media3.common.MimeTypes.AUDIO_RAW &&
        !androidx.media3.common.util.Util.isEncodingLinearPcm(sanitized.pcmEncoding)
    ) {
        recordDiagnostic("source.rawPcmEncodingRepaired reported=${sanitized.pcmEncoding}")
        sanitized = sanitized.buildUpon().setPcmEncoding(androidx.media3.common.C.ENCODING_PCM_16BIT).build()
    }
    return sanitized
}
