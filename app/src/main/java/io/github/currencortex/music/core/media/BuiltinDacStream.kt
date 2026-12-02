package io.github.currencortex.music.core.media

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.media.AudioRouting
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.Clock
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioTrackAudioOutput
import io.github.currencortex.music.data.settings.AudioOutputSettings
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Losslessly adapts PCM encoding into the AudioTrack's negotiated PCM encoding while advancing
 * the caller buffer strictly by whole frames actually accepted by [delegate].
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class PcmConvertingAudioOutput(
    private val delegate: AudioOutput,
    private val inputEncoding: Int,
    private val outputEncoding: Int,
    private val channels: Int,
) : AudioOutput by delegate {
    private val inFrameBytes = channels * pcmSampleBytes(inputEncoding)
    private val outFrameBytes = channels * pcmSampleBytes(outputEncoding)
    private val scratch = ByteBuffer.allocateDirect(maxOf(16384, outFrameBytes * 256)).order(ByteOrder.LITTLE_ENDIAN).apply {
        limit(0)
    }

    override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
        if (scratch.hasRemaining()) {
            delegate.write(scratch, 1, presentationTimeUs)
            if (scratch.hasRemaining()) return false
        }
        while (buffer.hasRemaining()) {
            scratch.clear()
            val maxBytes = (scratch.capacity() / outFrameBytes) * outFrameBytes
            scratch.limit(maxBytes)
            val packedInputBytes = packPcmSamples(buffer, inputEncoding, channels, scratch, outputEncoding, 1.0)
            if (packedInputBytes <= 0) break
            scratch.flip()
            val beforePos = scratch.position()
            delegate.write(scratch, encodedAccessUnitCount, presentationTimeUs)
            val writtenOutBytes = scratch.position() - beforePos
            val completeFramesWritten = writtenOutBytes / outFrameBytes
            val partialFrameBytes = writtenOutBytes % outFrameBytes
            if (partialFrameBytes == 0) {
                buffer.position(buffer.position() + completeFramesWritten * inFrameBytes)
                scratch.clear()
                scratch.limit(0)
                if (writtenOutBytes < maxBytes && buffer.hasRemaining()) {
                    // Delegate could not accept the full chunk; yield to Media3 backpressure.
                    return false
                }
            } else {
                // Rare sub-frame write: consume that frame from caller and keep only its remaining tail in scratch.
                val framesToConsume = completeFramesWritten + 1
                buffer.position(buffer.position() + framesToConsume * inFrameBytes)
                val frameEnd = framesToConsume * outFrameBytes
                scratch.limit(frameEnd)
                return false
            }
        }
        return !buffer.hasRemaining() && !scratch.hasRemaining()
    }

    override fun flush() {
        scratch.clear()
        scratch.limit(0)
        delegate.flush()
    }

    override fun stop() {
        if (scratch.hasRemaining()) {
            delegate.write(scratch, 1, 0L)
        }
        delegate.stop()
    }

    override fun canReuseAudioOutput(
        currentConfig: AudioOutputProvider.OutputConfig,
        newFormat: AudioOutputProvider.FormatConfig,
        newConfig: AudioOutputProvider.OutputConfig,
    ) = false
}

/**
 * Recognizes and drives built-in 3.5mm / 4.4mm DAC outputs (e.g. Moondrop MIAD01, Hi-Fi DAPs/phones).
 * Uses Android 14+ MIXER_BEHAVIOR_BIT_PERFECT when advertised by the HAL, and falls back to a
 * direct/high-res PERFORMANCE_MODE_NONE AudioTrack routed explicitly to the wired DAC on Android 8–13
 * or devices without MixerAttributes bit-perfect support.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class BuiltinDacStream private constructor(
    private val manager: AudioManager,
    private val track: AudioTrack,
    private val targetDevice: AudioDeviceInfo,
    override val output: AudioOutput,
    private val directSupported: Boolean,
    private val report: (String) -> Unit,
    private val diagnostics: io.github.currencortex.music.core.media.engine.AudioDiagnostics?,
    private val primary: () -> Boolean,
) : BitPerfectStream {
    private val closed = AtomicBoolean(false)
    private val handler = Handler(Looper.getMainLooper())
    private var failure: BitPerfectFailure? = null
    private var confirmed = false

    private val routing = AudioRouting.OnRoutingChangedListener {
        if (!closed.get()) runCatching { verify() }
    }
    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            if (removed.any { it.id == targetDevice.id }) {
                invalidate(BitPerfectFailureCode.DISCONNECTED, "手机内置 DAC（有线耳机）已断开")
            }
        }
    }

    override val supportsPlayerVolume: Boolean get() = true

    @Synchronized private fun invalidate(code: BitPerfectFailureCode, detail: String) {
        if (closed.get() || failure != null) return
        failure = BitPerfectFailure(code, detail)
        CurrentMusicAudioDiagnostics.record("builtinDac.failure=${failure!!.message}")
        report("内置 DAC 输出已停止：${failure!!.message}")
        close()
    }

    @Synchronized override fun verify() {
        failure?.let { throw it }
        check(!closed.get()) { "[DAC_CLOSED] 内置 DAC 输出已释放" }
        val connected = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.id == targetDevice.id }
        if (!connected) {
            invalidate(BitPerfectFailureCode.DISCONNECTED, "手机内置 DAC（有线耳机）已断开")
            throw failure!!
        }
        val routed = track.routedDevice
        if (routed != null && routed.id != targetDevice.id && !routed.isExclusiveDacCandidate()) {
            invalidate(BitPerfectFailureCode.ROUTE_MISMATCH, "实际音频路由（${routed.outputLabel()}）已偏离内置 DAC")
            throw failure!!
        }
        if (!confirmed && track.playState == AudioTrack.PLAYSTATE_PLAYING && routed != null) {
            confirmed = true
            val backendLabel = if (directSupported) "AudioTrack / 内置 DAC Direct Hi-Res" else "AudioTrack / 内置 DAC 直连"
            CurrentMusicAudioDiagnostics.record(
                "builtinDac.confirmed routedId=${routed.id} rate=${track.sampleRate} encoding=${track.audioFormat} channels=${track.channelCount} directHal=$directSupported",
            )
            runCatching {
                if (primary()) diagnostics?.update {
                    it.copy(
                        output = io.github.currencortex.music.core.media.engine.AudioPcmFormat(
                            track.sampleRate,
                            track.audioFormat,
                            track.channelCount,
                        ),
                        backend = backendLabel,
                        device = routed.outputLabel(),
                        deviceId = routed.id,
                        bitPerfect = io.github.currencortex.music.core.media.engine.BitPerfectEvidence.BUILTIN_DAC_DIRECT,
                        formatEvidence = if (directSupported) {
                            "Android HAL 已接受 Direct PCM 直通并路由至内置 DAC；物理 DAC 时钟未实测"
                        } else {
                            "已绕过应用音效与重采样并锁定内置 DAC 路由；系统是否 SRC 取决于设备 ROM"
                        },
                    )
                }
            }
        }
    }

    @Synchronized override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { track.removeOnRoutingChangedListener(routing) }
        runCatching { manager.unregisterAudioDeviceCallback(deviceCallback) }
        try {
            runCatching { track.pause() }
            runCatching { track.flush() }
        } finally {
            runCatching { output.release() }
            CurrentMusicAudioDiagnostics.record("builtinDac.resources=RELEASED")
        }
    }

    companion object {
        internal fun candidateEncodings(inputEncoding: Int, sourceBits: Int, sdkInt: Int): List<Int> {
            val result = mutableListOf<Int>()
            val highRes = sdkInt >= 31
            when {
                sourceBits <= 16 && inputEncoding == C.ENCODING_PCM_16BIT -> {
                    result += C.ENCODING_PCM_16BIT
                    if (highRes) {
                        result += AudioFormat.ENCODING_PCM_24BIT_PACKED
                        result += AudioFormat.ENCODING_PCM_32BIT
                    }
                    result += AudioFormat.ENCODING_PCM_FLOAT
                }
                sourceBits <= 24 || inputEncoding == C.ENCODING_PCM_24BIT -> {
                    if (highRes) {
                        result += AudioFormat.ENCODING_PCM_24BIT_PACKED
                        result += AudioFormat.ENCODING_PCM_32BIT
                    }
                    result += AudioFormat.ENCODING_PCM_FLOAT
                }
                else -> {
                    if (highRes) {
                        result += AudioFormat.ENCODING_PCM_32BIT
                    }
                    result += AudioFormat.ENCODING_PCM_FLOAT
                }
            }
            if (inputEncoding in setOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT) ||
                (highRes && inputEncoding in setOf(C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT))
            ) {
                result.remove(inputEncoding)
                result.add(0, inputEncoding)
            }
            return result.distinct()
        }

        fun open(
            context: Context,
            format: Format,
            sourceBits: Int,
            settings: AudioOutputSettings,
            mediaAttributes: AudioAttributes,
            clock: Clock,
            report: (String) -> Unit,
            diagnostics: io.github.currencortex.music.core.media.engine.AudioDiagnostics? = null,
            primary: () -> Boolean = { true },
        ): BitPerfectStream {
            val app = context.applicationContext
            val manager = app.getSystemService(AudioManager::class.java)
            val usbHostCount = NeteaseUsbDevices.devices(app).size
            val targetDevice = manager.findBuiltInDac(settings.usbDeviceKey, usbHostCount)
                ?: throw BitPerfectFailure(BitPerfectFailureCode.USB_MISSING, "未检测到已连接的手机内置 DAC（请插入 3.5mm / 4.4mm 有线耳机）")

            val mask = if (format.channelMask != Format.NO_VALUE) format.channelMask else Util.getAudioTrackChannelConfig(format.channelCount)
            val decoded = BitPerfectPcm(format.sampleRate, format.pcmEncoding, format.channelCount, mask)

            // Tier 1: Android 14+ HAL Bit-perfect MixerAttributes if the built-in DAC exposes it.
            if (Build.VERSION.SDK_INT >= 34) {
                val hasBitPerfect = runCatching {
                    manager.getSupportedMixerAttributes(targetDevice).any { mixer ->
                        mixer.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                            decoded.acceptsLossless(
                                BitPerfectPcm(
                                    mixer.format.sampleRate,
                                    mixer.format.encoding,
                                    mixer.format.channelCount,
                                    mixer.format.channelMask,
                                    mixer.format.channelIndexMask,
                                ),
                            )
                    }
                }.getOrDefault(false)
                if (hasBitPerfect) {
                    CurrentMusicAudioDiagnostics.record("builtinDac.tier=API34_BIT_PERFECT device=${targetDevice.outputLabel()}")
                    return AndroidBitPerfectStream.open(
                        context = app,
                        format = format,
                        settings = settings.copy(deviceKey = targetDevice.outputKey()),
                        mediaAttributes = mediaAttributes,
                        clock = clock,
                        report = report,
                        diagnostics = diagnostics,
                        primary = primary,
                    )
                }
            }

            // Tier 2: Direct / High-Res AudioTrack locked to the built-in wired DAC.
            val platformAttrs = mediaAttributes.audioAttributesV21.audioAttributes
            val candidates = candidateEncodings(format.pcmEncoding, sourceBits, Build.VERSION.SDK_INT)
            data class Candidate(val encoding: Int, val audioFormat: AudioFormat, val minBufferBytes: Int, val direct: Boolean)

            val probed = candidates.mapNotNull { enc ->
                val audioFormat = runCatching {
                    AudioFormat.Builder()
                        .setSampleRate(format.sampleRate)
                        .setChannelMask(mask)
                        .setEncoding(enc)
                        .build()
                }.getOrNull() ?: return@mapNotNull null
                val minBuf = AudioTrack.getMinBufferSize(format.sampleRate, mask, enc)
                if (minBuf <= 0) return@mapNotNull null
                val direct = isDirectPcmSupported(manager, audioFormat, platformAttrs)
                Candidate(enc, audioFormat, minBuf, direct)
            }
            val chosen = probed.firstOrNull { it.direct } ?: probed.firstOrNull()
                ?: throw BitPerfectFailure(BitPerfectFailureCode.TRACK_INITIALIZATION, "内置 DAC 不支持当前 PCM 格式：${decoded.describe()}")

            val frameSize = Util.getPcmFrameSize(chosen.encoding, format.channelCount)
            val bufferBytes = ((maxOf(chosen.minBufferBytes, format.sampleRate * frameSize / 4) + frameSize - 1) / frameSize) * frameSize
            CurrentMusicAudioDiagnostics.record(
                "builtinDac.tier=DIRECT_TRACK device=${targetDevice.outputLabel()} id=${targetDevice.id} " +
                    "rate=${format.sampleRate} sourceEncoding=${format.pcmEncoding} chosenEncoding=${chosen.encoding} " +
                    "directHal=${chosen.direct} bufferBytes=$bufferBytes",
            )

            val track = AudioTrack.Builder()
                .setAudioAttributes(platformAttrs)
                .setAudioFormat(chosen.audioFormat)
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE)
                .build()

            if (track.state != AudioTrack.STATE_INITIALIZED) {
                track.release()
                throw BitPerfectFailure(BitPerfectFailureCode.TRACK_INITIALIZATION, "内置 DAC AudioTrack 初始化失败")
            }

            val preferred = track.setPreferredDevice(targetDevice)
            CurrentMusicAudioDiagnostics.record(
                "builtinDac.setPreferredDevice=$preferred targetId=${targetDevice.id} initialRoute=${track.routedDevice?.id ?: "unknown"}",
            )
            if (!preferred) {
                track.release()
                throw BitPerfectFailure(BitPerfectFailureCode.DEVICE_PREFERENCE, "AudioTrack 拒绝路由至内置 DAC")
            }

            val outputConfig = AudioOutputProvider.OutputConfig.Builder()
                .setEncoding(chosen.encoding)
                .setSampleRate(format.sampleRate)
                .setChannelMask(mask)
                .setBufferSize(bufferBytes)
                .setAudioAttributes(mediaAttributes)
                .setAudioSessionId(track.audioSessionId)
                .build()
            val trackOutput = try {
                AudioTrackAudioOutput(track, outputConfig, null, 1f, clock)
            } catch (e: Exception) {
                track.release()
                throw e
            }

            val backendLabel = if (chosen.direct) "AudioTrack / 内置 DAC Direct Hi-Res" else "AudioTrack / 内置 DAC 直连"
            val diagOutput: AudioOutput = if (diagnostics == null) {
                trackOutput
            } else {
                io.github.currencortex.music.core.media.engine.DiagnosticAudioOutput(
                    trackOutput,
                    outputConfig,
                    diagnostics,
                    primary,
                    backendLabel,
                ) { id ->
                    manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.id == id }?.outputLabel()
                }
            }
            val finalOutput: AudioOutput = if (chosen.encoding != format.pcmEncoding) {
                PcmConvertingAudioOutput(diagOutput, format.pcmEncoding, chosen.encoding, format.channelCount)
            } else {
                diagOutput
            }

            val stream = BuiltinDacStream(manager, track, targetDevice, finalOutput, chosen.direct, report, diagnostics, primary)
            try {
                track.addOnRoutingChangedListener(stream.routing, stream.handler)
                manager.registerAudioDeviceCallback(stream.deviceCallback, stream.handler)
                stream.verify()
            } catch (e: Exception) {
                stream.close()
                throw e
            }

            val cap = inspectBuiltInDac(manager, targetDevice, platformAttrs)
            runCatching {
                if (primary()) diagnostics?.update {
                    it.copy(
                        backend = backendLabel,
                        device = targetDevice.outputLabel(),
                        deviceId = targetDevice.id,
                        usbCapabilities = cap.summary,
                        output = io.github.currencortex.music.core.media.engine.AudioPcmFormat(
                            track.sampleRate,
                            track.audioFormat,
                            track.channelCount,
                        ),
                        bitPerfect = io.github.currencortex.music.core.media.engine.BitPerfectEvidence.BUILTIN_DAC_DIRECT,
                        formatEvidence = if (chosen.direct) {
                            "已打开 Direct PCM 直通并锁定内置 DAC 路由；物理 DAC 时钟未实测"
                        } else {
                            "已绕过应用音效与重采样并锁定内置 DAC 路由；系统是否 SRC 取决于设备 ROM"
                        },
                    )
                }
            }

            report(
                "内置 DAC · ${targetDevice.outputLabel()} · ${track.sampleRate} Hz / ${bitPerfectEncodingLabel(track.audioFormat)}" +
                    if (chosen.direct) " · Direct Hi-Res" else " · 直连",
            )
            return stream
        }
    }
}
