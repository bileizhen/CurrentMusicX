package io.github.currencortex.music.core.media

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.media.AudioTrack
import android.os.Build

internal const val BUILTIN_DAC_KEY_PREFIX = "builtin:"
internal const val USB_HOST_KEY_PREFIX = "usb:"

internal fun AudioDeviceInfo.isWiredBuiltInDac(): Boolean = type in WIRED_BUILTIN_DAC_TYPES

internal fun AudioDeviceInfo.isUsbAudioOutput(): Boolean =
    type == AudioDeviceInfo.TYPE_USB_DEVICE || type == AudioDeviceInfo.TYPE_USB_HEADSET

internal fun AudioDeviceInfo.isExclusiveDacCandidate(): Boolean = isUsbAudioOutput() || isWiredBuiltInDac()

internal fun AudioDeviceInfo.outputKey(): String {
    val route = if (Build.VERSION.SDK_INT >= 28) address else id.toString()
    return "$type:$route:$productName"
}

internal fun AudioDeviceInfo.builtInDacKey(): String = BUILTIN_DAC_KEY_PREFIX + outputKey()

internal fun AudioDeviceInfo.outputLabel(): String = when (type) {
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "设备扬声器"
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "听筒"
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "有线耳机 / 内置 DAC · $productName"
    AudioDeviceInfo.TYPE_WIRED_HEADSET -> "有线耳麦 · $productName"
    AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_AUX_LINE -> "模拟线路输出 · $productName"
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET -> "蓝牙 · $productName"
    AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB · $productName"
    else -> productName.toString()
}

internal fun AudioManager.preferredOutput(key: String): AudioDeviceInfo? =
    getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.outputKey() == key }

internal fun AudioManager.builtInDacOutputs(usbHostCount: Int): List<AudioDeviceInfo> =
    getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { device ->
        device.isWiredBuiltInDac() || (usbHostCount == 0 && device.isUsbAudioOutput())
    }

internal fun AudioManager.findBuiltInDac(keyWithPrefix: String, usbHostCount: Int): AudioDeviceInfo? {
    val candidates = builtInDacOutputs(usbHostCount)
    if (keyWithPrefix.isEmpty()) return candidates.singleOrNull() ?: candidates.firstOrNull { it.isWiredBuiltInDac() }
    val rawKey = keyWithPrefix.removePrefix(BUILTIN_DAC_KEY_PREFIX)
    return candidates.firstOrNull { it.outputKey() == rawKey }
}

internal data class BuiltInDacCapability(
    val rates: List<Int>,
    val encodings: List<Int>,
    val supportsBitPerfectMixer: Boolean,
    val supportsDirectPcm: Boolean,
    val summary: String,
)

internal fun inspectBuiltInDac(
    manager: AudioManager,
    device: AudioDeviceInfo,
    attributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build(),
): BuiltInDacCapability {
    val profileRates = if (Build.VERSION.SDK_INT >= 31) {
        device.audioProfiles.flatMap { it.sampleRates.toList() }
    } else emptyList()
    val profileEncodings = if (Build.VERSION.SDK_INT >= 31) {
        device.audioProfiles.map { it.format }
    } else emptyList()

    val rates = (device.sampleRates.toList() + profileRates).filter { it > 0 }.distinct().sorted()
    val encodings = (device.encodings.toList() + profileEncodings).filter { it > 0 }.distinct()

    val supportsBitPerfect = if (Build.VERSION.SDK_INT >= 34) {
        runCatching {
            manager.getSupportedMixerAttributes(device)
                .any { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT }
        }.getOrDefault(false)
    } else false

    val probeEncodings = buildList {
        add(AudioFormat.ENCODING_PCM_16BIT)
        if (Build.VERSION.SDK_INT >= 31) {
            add(AudioFormat.ENCODING_PCM_24BIT_PACKED)
            add(AudioFormat.ENCODING_PCM_32BIT)
        }
        add(AudioFormat.ENCODING_PCM_FLOAT)
    }
    val probeRates = (rates.filter { it >= 44100 } + listOf(48000, 96000, 192000)).distinct()
    val directEncodings = mutableSetOf<Int>()
    val directRates = mutableSetOf<Int>()
    for (enc in probeEncodings) {
        for (rate in probeRates) {
            val fmt = runCatching {
                AudioFormat.Builder()
                    .setEncoding(enc)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            }.getOrNull() ?: continue
            if (isDirectPcmSupported(manager, fmt, attributes)) {
                directEncodings += enc
                directRates += rate
            }
        }
    }

    val allRates = (rates + directRates).distinct().sorted()
    val maxRateLabel = allRates.maxOrNull()?.let { "${it / 1000.0}".removeSuffix(".0") + " kHz" } ?: "系统默认采样率"
    val bitLabels = buildList {
        val known = encodings + directEncodings
        if (AudioFormat.ENCODING_PCM_32BIT in known || AudioFormat.ENCODING_PCM_FLOAT in known) add("32/Float")
        if (AudioFormat.ENCODING_PCM_24BIT_PACKED in known) add("24-bit")
        if (AudioFormat.ENCODING_PCM_16BIT in known || isEmpty()) add("16-bit")
    }.joinToString("/")
    val pathLabel = when {
        supportsBitPerfect -> "支持 Android Bit-perfect"
        directEncodings.isNotEmpty() -> "支持 Direct PCM 直通"
        else -> "使用高精度音频直连"
    }
    val summary = "$pathLabel · 最高 $maxRateLabel · $bitLabels"
    return BuiltInDacCapability(
        rates = allRates,
        encodings = (encodings + directEncodings).distinct(),
        supportsBitPerfectMixer = supportsBitPerfect,
        supportsDirectPcm = directEncodings.isNotEmpty(),
        summary = summary,
    )
}

internal fun isDirectPcmSupported(manager: AudioManager, format: AudioFormat, attributes: AudioAttributes): Boolean {
    if (Build.VERSION.SDK_INT >= 33) {
        return runCatching {
            AudioManager.getDirectPlaybackSupport(format, attributes) != AudioManager.DIRECT_PLAYBACK_NOT_SUPPORTED
        }.getOrDefault(false)
    }
    if (Build.VERSION.SDK_INT >= 29) {
        @Suppress("DEPRECATION")
        return runCatching { AudioTrack.isDirectPlaybackSupported(format, attributes) }.getOrDefault(false)
    }
    return false
}

private val WIRED_BUILTIN_DAC_TYPES = setOf(
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_LINE_ANALOG,
    AudioDeviceInfo.TYPE_AUX_LINE,
)
