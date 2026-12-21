package io.github.currencortex.music.core.media

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes as PlatformAudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat as PlatformAudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import io.github.currencortex.music.data.settings.AudioOutputMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

internal data class StereoDownmixWeights(
    val left: DoubleArray,
    val right: DoubleArray,
)

private val MINUS_3_DB = sqrt(0.5)
private const val TOP_SIDE_COEF = 0.6057043428

/**
 * Stereo downmix coefficients matching Android's AOSP `ChannelMix` (ITU-R BS.775-2 / Dolby).
 * Keeps FL/FR at unity gain, folds Center at -3 dB and LFE at -6 dB to both channels, and maps
 * surround/height pairs to their respective left/right outputs.
 */
internal fun stereoDownmixWeights(channelCount: Int): StereoDownmixWeights {
    require(channelCount > 2) { "Stereo downmix requires more than 2 channels, got $channelCount" }
    val left = DoubleArray(channelCount)
    val right = DoubleArray(channelCount)
    when (channelCount) {
        3 -> { // FL, FR, FC
            left[0] = 1.0
            right[1] = 1.0
            left[2] = MINUS_3_DB; right[2] = MINUS_3_DB
        }
        4 -> { // FL, FR, BL, BR
            left[0] = 1.0
            right[1] = 1.0
            left[2] = MINUS_3_DB
            right[3] = MINUS_3_DB
        }
        5 -> { // FL, FR, FC, BL, BR
            left[0] = 1.0
            right[1] = 1.0
            left[2] = MINUS_3_DB; right[2] = MINUS_3_DB
            left[3] = MINUS_3_DB
            right[4] = MINUS_3_DB
        }
        6 -> { // 5.1: FL, FR, FC, LFE, BL, BR
            left[0] = 1.0
            right[1] = 1.0
            left[2] = MINUS_3_DB; right[2] = MINUS_3_DB
            left[3] = 0.5; right[3] = 0.5
            left[4] = MINUS_3_DB
            right[5] = MINUS_3_DB
        }
        7 -> { // 6.1: FL, FR, FC, LFE, BC, SL, SR
            left[0] = 1.0
            right[1] = 1.0
            left[2] = MINUS_3_DB; right[2] = MINUS_3_DB
            left[3] = 0.5; right[3] = 0.5
            left[4] = 0.5; right[4] = 0.5
            left[5] = MINUS_3_DB
            right[6] = MINUS_3_DB
        }
        8 -> { // 7.1: FL, FR, FC, LFE, BL, BR, SL, SR
            left[0] = 1.0
            right[1] = 1.0
            left[2] = MINUS_3_DB; right[2] = MINUS_3_DB
            left[3] = 0.5; right[3] = 0.5
            left[4] = MINUS_3_DB
            right[5] = MINUS_3_DB
            left[6] = MINUS_3_DB
            right[7] = MINUS_3_DB
        }
        10 -> { // 5.1.4: FL, FR, FC, LFE, BL, BR, TFL, TFR, TBL, TBR
            left[0] = 1.0
            right[1] = 1.0
            left[2] = MINUS_3_DB; right[2] = MINUS_3_DB
            left[3] = 0.5; right[3] = 0.5
            left[4] = MINUS_3_DB
            right[5] = MINUS_3_DB
            left[6] = 1.0
            right[7] = 1.0
            left[8] = MINUS_3_DB
            right[9] = MINUS_3_DB
        }
        12 -> { // 7.1.4: FL, FR, FC, LFE, BL, BR, SL, SR, TFL, TFR, TBL, TBR
            left[0] = 1.0
            right[1] = 1.0
            left[2] = MINUS_3_DB; right[2] = MINUS_3_DB
            left[3] = 0.5; right[3] = 0.5
            left[4] = MINUS_3_DB
            right[5] = MINUS_3_DB
            left[6] = MINUS_3_DB
            right[7] = MINUS_3_DB
            left[8] = 1.0
            right[9] = 1.0
            left[10] = MINUS_3_DB
            right[11] = MINUS_3_DB
        }
        14 -> { // 9.1.4: 7.1.4 + FWL, FWR
            left[0] = 1.0
            right[1] = 1.0
            left[2] = MINUS_3_DB; right[2] = MINUS_3_DB
            left[3] = 0.5; right[3] = 0.5
            left[4] = MINUS_3_DB
            right[5] = MINUS_3_DB
            left[6] = MINUS_3_DB
            right[7] = MINUS_3_DB
            left[8] = 1.0
            right[9] = 1.0
            left[10] = MINUS_3_DB
            right[11] = MINUS_3_DB
            left[12] = MINUS_3_DB
            right[13] = MINUS_3_DB
        }
        16 -> { // 9.1.6: 9.1.4 + TSL, TSR
            left[0] = 1.0
            right[1] = 1.0
            left[2] = MINUS_3_DB; right[2] = MINUS_3_DB
            left[3] = 0.5; right[3] = 0.5
            left[4] = MINUS_3_DB
            right[5] = MINUS_3_DB
            left[6] = MINUS_3_DB
            right[7] = MINUS_3_DB
            left[8] = 1.0
            right[9] = 1.0
            left[10] = MINUS_3_DB
            right[11] = MINUS_3_DB
            left[12] = MINUS_3_DB
            right[13] = MINUS_3_DB
            left[14] = TOP_SIDE_COEF
            right[15] = TOP_SIDE_COEF
        }
        else -> {
            left[0] = 1.0
            right[1] = 1.0
            var channel = 2
            while (channel + 1 < channelCount) {
                left[channel] = MINUS_3_DB
                right[channel + 1] = MINUS_3_DB
                channel += 2
            }
            if (channel < channelCount) {
                left[channel] = MINUS_3_DB
                right[channel] = MINUS_3_DB
            }
            val energyNorm = sqrt(maxOf(left.sumOf { it * it }, right.sumOf { it * it }))
            if (energyNorm > 2.5) {
                val scale = 2.5 / energyNorm
                for (i in 0 until channelCount) {
                    left[i] *= scale
                    right[i] *= scale
                }
            }
        }
    }
    return StereoDownmixWeights(left, right)
}

internal fun downmixMultichannelPcmToStereo(
    inputBuffer: ByteBuffer,
    outputBuffer: ByteBuffer,
    encoding: Int,
    weights: StereoDownmixWeights,
    frames: Int,
) {
    val channels = weights.left.size
    val leftWeights = weights.left
    val rightWeights = weights.right
    val input = inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    outputBuffer.order(ByteOrder.LITTLE_ENDIAN)
    repeat(frames) {
        var left = 0.0
        var right = 0.0
        for (channel in 0 until channels) {
            val sample = readPcmSample(input, encoding)
            left += sample * leftWeights[channel]
            right += sample * rightWeights[channel]
        }
        writePcmSample(outputBuffer, encoding, left)
        writePcmSample(outputBuffer, encoding, right)
    }
}

private fun readPcmSample(input: ByteBuffer, encoding: Int): Double = when (encoding) {
    C.ENCODING_PCM_16BIT -> input.short / 32768.0
    C.ENCODING_PCM_24BIT -> {
        val value = (input.get().toInt() and 255) or
            ((input.get().toInt() and 255) shl 8) or
            (input.get().toInt() shl 16)
        (if (value and 0x800000 != 0) value or -0x1000000 else value) / 8388608.0
    }
    C.ENCODING_PCM_32BIT -> input.int / 2147483648.0
    C.ENCODING_PCM_FLOAT -> input.float.toDouble().let { if (it.isFinite()) it else 0.0 }
    else -> error("Unsupported PCM encoding: $encoding")
}

private fun writePcmSample(output: ByteBuffer, encoding: Int, value: Double) {
    val normalized = if (value.isFinite()) value.coerceIn(-1.0, 1.0) else 0.0
    when (encoding) {
        C.ENCODING_PCM_16BIT -> output.putShort((normalized * 32768.0).roundToInt().coerceIn(-32768, 32767).toShort())
        C.ENCODING_PCM_24BIT -> {
            val sample = (normalized * 8388608.0).roundToInt().coerceIn(-8388608, 8388607)
            output.put((sample and 255).toByte())
            output.put(((sample shr 8) and 255).toByte())
            output.put(((sample shr 16) and 255).toByte())
        }
        C.ENCODING_PCM_32BIT -> output.putInt(
            (normalized * 2147483648.0).roundToLong().coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt(),
        )
        C.ENCODING_PCM_FLOAT -> output.putFloat(normalized.toFloat())
    }
}

/**
 * Downmixes multichannel PCM (e.g. 7.1.4 / 9.1.6 Vorbis or >8ch streams) to stereo when the
 * active output path cannot safely accept or spatialize the original channel layout.
 * Completely inactive (zero copy) when not needed.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class MultichannelDownmixAudioProcessor(
    private val recordDiagnostic: (String) -> Unit = CurrentMusicAudioDiagnostics::record,
    private val shouldDownmixToStereo: (AudioFormat) -> Boolean,
) : BaseAudioProcessor() {
    private var weights: StereoDownmixWeights? = null

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.channelCount <= 2 ||
            inputAudioFormat.encoding !in SUPPORTED_ENCODINGS ||
            !shouldDownmixToStereo(inputAudioFormat)
        ) {
            weights = null
            return AudioFormat.NOT_SET
        }
        weights = stereoDownmixWeights(inputAudioFormat.channelCount)
        recordDiagnostic(
            "audio.multichannelDownmix=${inputAudioFormat.channelCount}ch_to_2ch rate=${inputAudioFormat.sampleRate} encoding=${inputAudioFormat.encoding}",
        )
        return AudioFormat(inputAudioFormat.sampleRate, 2, inputAudioFormat.encoding)
    }

    override fun onFlush(streamMetadata: StreamMetadata) = Unit

    override fun onReset() {
        weights = null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val activeWeights = weights
        if (activeWeights == null || !inputBuffer.hasRemaining()) {
            if (inputBuffer.hasRemaining()) {
                replaceOutputBuffer(inputBuffer.remaining()).put(inputBuffer).flip()
            }
            return
        }
        val format = inputAudioFormat
        val frameBytes = format.bytesPerFrame
        if (frameBytes <= 0 || inputBuffer.remaining() < frameBytes) return
        val sampleBytes = frameBytes / format.channelCount
        val frames = inputBuffer.remaining() / frameBytes
        val output = replaceOutputBuffer(frames * sampleBytes * 2)
        downmixMultichannelPcmToStereo(inputBuffer, output, format.encoding, activeWeights, frames)
        inputBuffer.position(inputBuffer.position() + frames * frameBytes)
        output.flip()
    }

    companion object {
        internal val SUPPORTED_ENCODINGS = setOf(
            C.ENCODING_PCM_16BIT,
            C.ENCODING_PCM_24BIT,
            C.ENCODING_PCM_32BIT,
            C.ENCODING_PCM_FLOAT,
        )
    }
}

internal fun shouldDownmixMultichannelToStereo(
    channelCount: Int,
    outputMode: AudioOutputMode,
    sdkInt: Int,
    channelMask: Int,
    minBufferSize: Int,
    routeSupportsHighChannelCount: Boolean,
): Boolean {
    if (channelCount <= 2) return false
    if (outputMode.rawPcm) return false
    // Native Oboe output (OpenSL ES / AAudio / Direct) hard-caps at 8 channels.
    if (outputMode != AudioOutputMode.AUDIO_TRACK) {
        return channelCount > 8 || channelMask == PlatformAudioFormat.CHANNEL_INVALID
    }
    if (channelMask == PlatformAudioFormat.CHANNEL_INVALID || minBufferSize <= 0) return true
    if (channelCount > 8) {
        // Android < 13 lacks 7.1.4 / 9.1.6 ChannelMix/Spatializer; on Android 13+, only keep >8ch
        // when the routed device or Spatializer explicitly supports this layout.
        return sdkInt < 33 || !routeSupportsHighChannelCount
    }
    return false
}

@SuppressLint("InlinedApi")
internal fun platformPcmEncoding(encoding: Int, sdkInt: Int = Build.VERSION.SDK_INT): Int = when (encoding) {
    C.ENCODING_PCM_16BIT -> PlatformAudioFormat.ENCODING_PCM_16BIT
    C.ENCODING_PCM_FLOAT -> PlatformAudioFormat.ENCODING_PCM_FLOAT
    C.ENCODING_PCM_24BIT -> if (sdkInt >= 31) {
        PlatformAudioFormat.ENCODING_PCM_24BIT_PACKED
    } else {
        PlatformAudioFormat.ENCODING_PCM_16BIT
    }
    C.ENCODING_PCM_32BIT -> if (sdkInt >= 31) {
        PlatformAudioFormat.ENCODING_PCM_32BIT
    } else {
        PlatformAudioFormat.ENCODING_PCM_16BIT
    }
    else -> PlatformAudioFormat.ENCODING_PCM_16BIT
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun shouldDownmixMultichannelToStereo(
    context: Context,
    outputMode: AudioOutputMode,
    deviceKey: String,
    audioFormat: AudioFormat,
): Boolean {
    val channelCount = audioFormat.channelCount
    if (channelCount <= 2 || outputMode.rawPcm) return false
    val channelMask = Util.getAudioTrackChannelConfig(channelCount)
    val platformEncoding = platformPcmEncoding(audioFormat.encoding)
    val minBufferSize = if (channelMask == PlatformAudioFormat.CHANNEL_INVALID) {
        AudioTrack.ERROR_BAD_VALUE
    } else {
        runCatching { AudioTrack.getMinBufferSize(audioFormat.sampleRate, channelMask, platformEncoding) }
            .getOrDefault(AudioTrack.ERROR_BAD_VALUE)
    }
    val routeSupportsHighChannelCount = channelCount > 8 &&
        outputMode == AudioOutputMode.AUDIO_TRACK &&
        Build.VERSION.SDK_INT >= 33 &&
        channelMask != PlatformAudioFormat.CHANNEL_INVALID &&
        minBufferSize > 0 &&
        runCatching {
            supportsRoutedHighChannelCount(context, deviceKey, audioFormat.sampleRate, platformEncoding, channelMask)
        }.getOrDefault(false)
    return shouldDownmixMultichannelToStereo(
        channelCount = channelCount,
        outputMode = outputMode,
        sdkInt = Build.VERSION.SDK_INT,
        channelMask = channelMask,
        minBufferSize = minBufferSize,
        routeSupportsHighChannelCount = routeSupportsHighChannelCount,
    )
}

@RequiresApi(33)
private fun supportsRoutedHighChannelCount(
    context: Context,
    deviceKey: String,
    sampleRate: Int,
    encoding: Int,
    channelMask: Int,
): Boolean {
    val manager = context.getSystemService(AudioManager::class.java) ?: return false
    val attributes = PlatformAudioAttributes.Builder()
        .setUsage(PlatformAudioAttributes.USAGE_MEDIA)
        .setContentType(PlatformAudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
    val device = manager.getAudioDevicesForAttributes(attributes).singleOrNull() ?: return false
    if (device.type == AudioDeviceInfo.TYPE_REMOTE_SUBMIX || device.type == AudioDeviceInfo.TYPE_UNKNOWN) return false
    if (deviceKey.isNotBlank() && device.outputKey() != deviceKey) return false
    val format = PlatformAudioFormat.Builder()
        .setEncoding(encoding)
        .setChannelMask(channelMask)
        .setSampleRate(sampleRate)
        .build()
    val multichannelHardware = device.audioProfiles.any { profile ->
        profile.format == format.encoding &&
            format.channelMask in profile.channelMasks &&
            (profile.sampleRates.isEmpty() || sampleRate in profile.sampleRates)
    }
    if (multichannelHardware) return true
    val spatializer = manager.spatializer
    return spatializer.isAvailable && spatializer.isEnabled && spatializer.canBeSpatialized(attributes, format)
}
