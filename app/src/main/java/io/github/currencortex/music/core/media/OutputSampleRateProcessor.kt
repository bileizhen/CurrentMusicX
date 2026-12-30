package io.github.currencortex.music.core.media

import android.media.AudioFormat
import android.media.AudioTrack
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util

/** Resample decoded PCM, without changing speed or pitch. Re-read after sink reconfiguration. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class OutputSampleRateProcessor(
    private val requestedRate: () -> Int,
    private val bypassResampling: () -> Boolean = { false },
    private val sonic: SonicAudioProcessor = SonicAudioProcessor(),
    private val supportsSampleRate: (sampleRate: Int, channelCount: Int, encoding: Int) -> Boolean = ::isAudioTrackSampleRateSupported,
    private val recordDiagnostic: (String) -> Unit = CurrentMusicAudioDiagnostics::record,
) : AudioProcessor by sonic {
    override fun flush(streamMetadata: AudioProcessor.StreamMetadata) = sonic.flush(streamMetadata)
    @Deprecated("Use stream metadata")
    override fun flush() = sonic.flush(AudioProcessor.StreamMetadata(androidx.media3.common.C.TIME_UNSET))
    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.sampleRate <= 0 || inputAudioFormat.channelCount <= 0) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        if (bypassResampling()) {
            sonic.setOutputSampleRateHz(SonicAudioProcessor.SAMPLE_RATE_NO_CHANGE)
            return sonic.configure(inputAudioFormat)
        }
        val requested = requestedRate().takeIf { it > 0 } ?: 0
        val desired = if (requested > 0) requested else inputAudioFormat.sampleRate
        val target = resolveSupportedOutputSampleRate(
            inputSampleRate = inputAudioFormat.sampleRate,
            requestedSampleRate = requested,
            channelCount = inputAudioFormat.channelCount,
            encoding = inputAudioFormat.encoding,
            supportsSampleRate = supportsSampleRate,
        )
        if (target != desired) {
            recordDiagnostic(
                "audio.sampleRateFallback input=${inputAudioFormat.sampleRate} requested=$requested target=$target " +
                    "channels=${inputAudioFormat.channelCount} encoding=${inputAudioFormat.encoding}",
            )
        }
        sonic.setOutputSampleRateHz(
            if (target == inputAudioFormat.sampleRate) SonicAudioProcessor.SAMPLE_RATE_NO_CHANGE else target,
        )
        return sonic.configure(inputAudioFormat)
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun isAudioTrackSampleRateSupported(sampleRate: Int, channelCount: Int, encoding: Int): Boolean {
    if (sampleRate <= 0 || channelCount <= 0) return false
    val channelMask = Util.getAudioTrackChannelConfig(channelCount)
    if (channelMask == AudioFormat.CHANNEL_INVALID) return true
    return try {
        val minBufferSize = AudioTrack.getMinBufferSize(sampleRate, channelMask, encoding)
        minBufferSize != AudioTrack.ERROR_BAD_VALUE && minBufferSize != AudioTrack.ERROR
    } catch (_: Throwable) {
        true
    }
}

/**
 * Picks the highest AudioTrack-supported output sample rate matching the target clock family.
 * Fast-paths supported rates without resampling so standard Hi-Res playback remains untouched.
 */
internal fun resolveSupportedOutputSampleRate(
    inputSampleRate: Int,
    requestedSampleRate: Int,
    channelCount: Int,
    encoding: Int,
    supportsSampleRate: (sampleRate: Int, channelCount: Int, encoding: Int) -> Boolean,
): Int {
    val desired = if (requestedSampleRate > 0) requestedSampleRate else inputSampleRate
    if (desired <= 0) return desired
    if (supportsSampleRate(desired, channelCount, encoding)) return desired

    val candidates = linkedSetOf<Int>()
    var halved = desired
    while (halved > 48_000 && halved % 2 == 0) {
        halved /= 2
        candidates.add(halved)
    }
    val standardFamily = if (desired % 44_100 == 0 || desired % 11_025 == 0) {
        intArrayOf(176_400, 88_200, 44_100, 48_000)
    } else {
        intArrayOf(192_000, 96_000, 48_000, 44_100)
    }
    for (rate in standardFamily) {
        if (rate <= desired) candidates.add(rate)
    }
    for (rate in standardFamily.reversed()) {
        if (rate > desired) candidates.add(rate)
    }
    return candidates.firstOrNull { supportsSampleRate(it, channelCount, encoding) } ?: desired
}
