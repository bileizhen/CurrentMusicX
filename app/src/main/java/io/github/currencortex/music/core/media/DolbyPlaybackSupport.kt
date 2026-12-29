package io.github.currencortex.music.core.media

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.media3.common.AudioAttributes
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import io.github.currencortex.music.data.settings.AudioOutputMode
import io.github.currencortex.music.data.settings.AudioOutputSettings

/** The service's sink decodes to PCM. Encoded HDMI passthrough and a Dolby effect toggle
 * do not establish that this renderer and its current output can play the source. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class DolbyPlaybackSupport(private val context: Context, attributes: AudioAttributes) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val platformAttributes = attributes.platformAudioAttributes
    private val hasDecoder by lazy {
        listOf(MimeTypes.AUDIO_E_AC3_JOC, MimeTypes.AUDIO_E_AC3).any { mimeType ->
            runCatching {
                val format = Format.Builder().setSampleMimeType(mimeType)
                    .setSampleRate(SOURCE_RATE).setChannelCount(CHANNELS).build()
                MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, false, false).any { it.isFormatSupported(context, format) }
            }.getOrDefault(false)
        }
    }

    fun supports(mode: PlayerMode, output: AudioOutputSettings): Boolean = canPreferDolby(mode, output.mode,
        routeSupportsPcm = { Build.VERSION.SDK_INT >= 33 && runCatching { supportsRoutedPcm(output) }.getOrDefault(false) },
        decoderAvailable = { hasDecoder })

    @RequiresApi(33)
    private fun supportsRoutedPcm(output: AudioOutputSettings): Boolean {
        val device = manager.getAudioDevicesForAttributes(platformAttributes).singleOrNull() ?: return false
        if (device.type == AudioDeviceInfo.TYPE_REMOTE_SUBMIX || device.type == AudioDeviceInfo.TYPE_UNKNOWN) return false
        // AudioTrack's preferred device is only a hint. Require it to agree with the system route.
        if (output.deviceKey.isNotBlank() && device.outputKey() != output.deviceKey) return false
        val rate = output.sampleRate.takeIf { it > 0 } ?: SOURCE_RATE
        val pcm = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_5POINT1).setSampleRate(rate).build()
        val multichannel = device.audioProfiles.any { profile ->
            profile.format == pcm.encoding && pcm.channelMask in profile.channelMasks && rate in profile.sampleRates
        }
        // This is a check for a usable PCM path. It is not evidence of Atmos rendering.
        val spatializer = manager.spatializer
        return multichannel || spatializer.isAvailable && spatializer.isEnabled && spatializer.canBeSpatialized(platformAttributes, pcm)
    }

    private companion object {
        const val SOURCE_RATE = 48_000
        const val CHANNELS = 6
    }
}

internal fun canPreferDolby(mode: PlayerMode, output: AudioOutputMode,
    routeSupportsPcm: () -> Boolean, decoderAvailable: () -> Boolean): Boolean =
    mode == PlayerMode.LOCAL && output == AudioOutputMode.AUDIO_TRACK && routeSupportsPcm() && decoderAvailable()

/** Checks whether MediaCodec exposes a DTS:X (`audio/vnd.dts.uhd;profile=p2`) decoder on this device. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class DtsXPlaybackSupport(private val context: Context) {
    private val hasDecoder by lazy {
        runCatching {
            val format = Format.Builder()
                .setSampleMimeType(MimeTypes.AUDIO_DTS_X)
                .setSampleRate(SOURCE_RATE)
                .setChannelCount(CHANNELS)
                .build()
            MediaCodecSelector.DEFAULT.getDecoderInfos(MimeTypes.AUDIO_DTS_X, false, false)
                .any { it.isFormatSupported(context, format) }
        }.getOrDefault(false)
    }

    fun canDecode(): Boolean = hasDecoder

    fun supports(mode: PlayerMode, output: AudioOutputSettings): Boolean =
        canPreferDtsX(mode, output.mode, decoderAvailable = { hasDecoder })

    private companion object {
        const val SOURCE_RATE = 48_000
        const val CHANNELS = 6
    }
}

internal fun canPreferDtsX(mode: PlayerMode, output: AudioOutputMode,
    decoderAvailable: () -> Boolean): Boolean =
    mode == PlayerMode.LOCAL && output == AudioOutputMode.AUDIO_TRACK && decoderAvailable()

/** Checks whether MediaCodec exposes an MPEG-H 3D Audio (`audio/mhm1`) decoder for QQ 360 Reality Audio. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class Ra360PlaybackSupport(private val context: Context) {
    private val hasDecoder by lazy {
        runCatching {
            val format = Format.Builder()
                .setSampleMimeType(MIME_MPEGH_MHM1)
                .setSampleRate(SOURCE_RATE)
                .setChannelCount(CHANNELS)
                .build()
            MediaCodecSelector.DEFAULT.getDecoderInfos(MIME_MPEGH_MHM1, false, false)
                .any { it.isFormatSupported(context, format) }
        }.getOrDefault(false)
    }

    fun canDecode(): Boolean = hasDecoder

    fun supports(mode: PlayerMode, output: AudioOutputSettings): Boolean =
        canPrefer360ra(mode, output.mode, decoderAvailable = { hasDecoder })

    private companion object {
        const val MIME_MPEGH_MHM1 = "audio/mhm1"
        const val SOURCE_RATE = 48_000
        const val CHANNELS = 2
    }
}

internal fun canPrefer360ra(mode: PlayerMode, output: AudioOutputMode,
    decoderAvailable: () -> Boolean): Boolean =
    mode == PlayerMode.LOCAL && output == AudioOutputMode.AUDIO_TRACK && decoderAvailable()

/**
 * Stock Media3 Mp4Extractor does not parse Audio Vivid (`av3a` / AVS3-P3) sample entries,
 * causing zero selected audio tracks and immediate STATE_ENDED with no decoder error.
 */
internal fun supportsVividPlayback(): Boolean = false

internal data class DolbyResume(val positionMs: Long, val play: Boolean)

internal fun dolbyResume(autoDolby: Boolean, sameTrack: Boolean, state: PlayerState, quality: AudioQuality,
    positionMs: Long, play: Boolean): DolbyResume? {
    if (!autoDolby || !sameTrack || state.mode != PlayerMode.LOCAL || state.resolving || quality != AudioQuality.AUTO) return null
    return DolbyResume(positionMs.coerceAtLeast(0), play)
}

internal fun fixedSpatialFallbackQuality(
    musicSource: io.github.currencortex.music.data.song.MusicSource?,
    requestedQuality: AudioQuality,
    playingLevel: String?,
    sameTrack: Boolean,
    state: PlayerState,
    alreadyRetried: Boolean,
): AudioQuality? {
    if (alreadyRetried || !sameTrack || state.mode != PlayerMode.LOCAL || state.resolving) return null
    if (musicSource != io.github.currencortex.music.data.song.MusicSource.NETEASE) return null
    val isSpatialRequest = requestedQuality in setOf(AudioQuality.VIVID, AudioQuality.DOLBY, AudioQuality.SKY)
    val isSpatialStream = !playingLevel.isNullOrBlank() && isSpatialAudioLevel(playingLevel)
    if (!isSpatialRequest && !isSpatialStream) return null
    return AudioQuality.JYMASTER
}

/**
 * Translates a file-relative playback position across a same-track stream transition
 * (for example, upgrading a mid-song preview clip with a non-zero [outgoingClipStartMs]
 * to the full recording) without jumping backward or overshooting the target stream.
 */
internal fun translateStreamTransitionPosition(
    positionMs: Long,
    outgoingPreview: Boolean,
    outgoingClipStartMs: Long,
    incomingPreview: Boolean,
    incomingClipStartMs: Long,
    incomingDurationMs: Long = 0L,
): Long {
    val safePosition = positionMs.coerceAtLeast(0L)
    val safeOutgoingStart = if (outgoingPreview) outgoingClipStartMs.coerceAtLeast(0L) else 0L
    val safeIncomingStart = if (incomingPreview) incomingClipStartMs.coerceAtLeast(0L) else 0L
    val songPosition = safePosition + safeOutgoingStart
    val translated = when {
        outgoingPreview && !incomingPreview -> songPosition
        outgoingPreview && incomingPreview -> {
            val relative = songPosition - safeIncomingStart
            if (relative < 0L || (incomingDurationMs > 0L && relative >= incomingDurationMs)) 0L else relative
        }
        !outgoingPreview && incomingPreview -> {
            val relative = songPosition - safeIncomingStart
            if (relative < 0L || (incomingDurationMs > 0L && relative >= incomingDurationMs)) 0L else relative
        }
        else -> safePosition
    }
    return if (incomingDurationMs > 0L) translated.coerceAtMost(incomingDurationMs) else translated
}

/**
 * Restores a lazily recovered NetEase vault before building a revision-scoped request,
 * and retries once if recovery or a concurrent login advances the NetEase revision mid-flight.
 */
internal suspend fun <T> resolveWithNeteaseSessionRecovery(
    isNetease: Boolean,
    ensureLoaded: suspend () -> Unit,
    resolve: suspend () -> T,
): T {
    if (isNetease) ensureLoaded()
    return try {
        resolve()
    } catch (error: io.github.currencortex.music.core.network.ApiException) {
        if (isNetease && error.kind == io.github.currencortex.music.core.network.ErrorKind.NeteaseSessionChanged) {
            ensureLoaded()
            resolve()
        } else throw error
    }
}

internal fun Player.clearForDolbyRetry() {
    // Removing the only prepared item can signal STATE_ENDED and advance the queue.
    stop()
    clearMediaItems()
}

internal fun isDolbyPlaybackFailure(errorCode: Int): Boolean =
    when (errorCode) {
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> true
        else -> false
    }
