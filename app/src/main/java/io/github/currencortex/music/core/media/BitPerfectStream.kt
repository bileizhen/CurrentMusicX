package io.github.currencortex.music.core.media

import android.content.Context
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
import androidx.media3.common.Format
import androidx.media3.common.util.Clock
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioTrackAudioOutput
import io.github.currencortex.music.data.settings.AudioOutputSettings
import java.util.concurrent.atomic.AtomicBoolean

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal interface BitPerfectStream : AutoCloseable {
    val output: AudioOutput
    val supportsPlayerVolume: Boolean get() = false
    fun verify()
}

/** Uses only Android-advertised BIT_PERFECT formats; never substitutes the default mixer. */
@androidx.annotation.RequiresApi(34)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class AndroidBitPerfectStream private constructor(
    private val manager: AudioManager,
    private val session: BitPerfectSession,
    private val native: AndroidBitPerfectPlatform,
    override val output: AudioOutput,
) : BitPerfectStream {
    private val track = native.createdTrack!!.track
    private val closed = AtomicBoolean(false)
    private val handler = Handler(Looper.getMainLooper())
    private val routing = AudioRouting.OnRoutingChangedListener { verifyEvent() }
    private val changed = AudioManager.OnPreferredMixerAttributesChangedListener { _, device, _ ->
        if (device.id == session.device.id) verifyEvent()
    }
    private val devices = object : android.media.AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            if (removed.any { it.id == session.device.id }) {
                session.invalidate(BitPerfectFailureCode.DISCONNECTED, "DAC 输出设备已断开")
                close()
            }
        }
    }

    private fun verifyEvent() {
        if (closed.get()) return
        CurrentMusicAudioDiagnostics.record("routing/mixer callback targetId=${session.device.id} actualRoute=${track.routedDevice?.id ?: "unknown"}")
        try { session.verify(forcePolicyCheck = true) } catch (_: Exception) { close() }
    }

    override fun verify() = session.verify()

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { track.removeOnRoutingChangedListener(routing) }
        runCatching { manager.removeOnPreferredMixerAttributesChangedListener(changed) }
        runCatching { manager.unregisterAudioDeviceCallback(devices) }
        try { session.close() } finally { synchronized(ownership) { if (owner === this) owner = null } }
    }

    companion object {
        private val ownership = Any()
        private var owner: AndroidBitPerfectStream? = null

        fun open(
            context: Context,
            format: Format,
            settings: AudioOutputSettings,
            mediaAttributes: AudioAttributes,
            clock: Clock,
            report: (String) -> Unit,
            diagnostics: io.github.currencortex.music.core.media.engine.AudioDiagnostics? = null,
            primary: () -> Boolean = { true },
        ): BitPerfectStream = synchronized(ownership) {
            check(owner == null) { "已有 Bit-perfect 输出占用设备，请先停止另一段播放" }
            val manager = context.getSystemService(AudioManager::class.java)
            val native = AndroidBitPerfectPlatform(manager, mediaAttributes, format, clock)
            val mask = if (format.channelMask != Format.NO_VALUE) format.channelMask else Util.getAudioTrackChannelConfig(format.channelCount)
            val decoded = BitPerfectPcm(format.sampleRate, format.pcmEncoding, format.channelCount, mask)
            val session = BitPerfectSession.open(
                native,
                decoded,
                settings.deviceKey,
                { android.os.SystemClock.elapsedRealtime() },
                CurrentMusicAudioDiagnostics::record,
                report,
            ) { actual ->
                runCatching {
                    if (primary()) diagnostics?.update {
                        it.copy(
                            output = io.github.currencortex.music.core.media.engine.AudioPcmFormat(actual.rate, actual.encoding, actual.channels),
                            backend = "AudioTrack / Android Bit-perfect",
                            bitPerfect = io.github.currencortex.music.core.media.engine.BitPerfectEvidence.ANDROID_CONFIGURATION_VERIFIED,
                            formatEvidence = "Android API 已确认逐位配置和实际 DAC 路由；最终 DAC 逐位透明度未验证",
                            device = sessionDeviceLabel(native, settings.deviceKey),
                        )
                    }
                }
            }
            val created = native.createdTrack!!
            val baseOutput: AudioOutput = if (diagnostics == null) {
                created.output
            } else {
                val actualFormat = session.mixer.format
                val diagMask = if (actualFormat.positionMask != 0) actualFormat.positionMask else mask
                val config = AudioOutputProvider.OutputConfig.Builder()
                    .setEncoding(actualFormat.encoding)
                    .setSampleRate(actualFormat.rate)
                    .setChannelMask(diagMask)
                    .setBufferSize(0)
                    .setAudioAttributes(mediaAttributes)
                    .build()
                io.github.currencortex.music.core.media.engine.DiagnosticAudioOutput(
                    created.output,
                    config,
                    diagnostics,
                    primary,
                    "AudioTrack / Android Bit-perfect",
                ) { id ->
                    manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.id == id }?.outputLabel()
                }
            }
            val adaptedOutput: AudioOutput = if (session.mixer.format.encoding != format.pcmEncoding) {
                CurrentMusicAudioDiagnostics.record(
                    "bitPerfect.pcmWidening from=${format.pcmEncoding} to=${session.mixer.format.encoding} lossless=true",
                )
                PcmConvertingAudioOutput(baseOutput, format.pcmEncoding, session.mixer.format.encoding, format.channelCount)
            } else {
                baseOutput
            }
            val result = AndroidBitPerfectStream(manager, session, native, adaptedOutput)
            owner = result
            try {
                created.track.addOnRoutingChangedListener(result.routing, result.handler)
                manager.addOnPreferredMixerAttributesChangedListener(context.mainExecutor, result.changed)
                manager.registerAudioDeviceCallback(result.devices, result.handler)
                CurrentMusicAudioDiagnostics.record("callbacks=registered; no ordinary-mixer fallback")
                result
            } catch (e: Exception) {
                session.invalidate(BitPerfectFailureCode.PLATFORM_ERROR, "注册音频路由监听失败（${e.javaClass.simpleName}）")
                result.close()
                throw e
            }
        }
    }
}

private fun sessionDeviceLabel(platform: BitPerfectPlatform, key: String): String? {
    val candidates = platform.devices()
    return candidates.firstOrNull { it.key == key }?.label
        ?: if (key.isEmpty()) candidates.firstOrNull()?.label else null
}

@androidx.annotation.RequiresApi(34)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class AndroidBitPerfectPlatform(
    private val manager: AudioManager,
    private val media: AudioAttributes,
    private val decoded: Format,
    private val clock: Clock,
) : BitPerfectPlatform {
    private val attributes = media.audioAttributesV21.audioAttributes
    private val nativeDevices = mutableMapOf<Int, AudioDeviceInfo>()
    private val supportedByDevice = mutableMapOf<Int, List<AudioMixerAttributes>>()
    private var selectedMixer: AudioMixerAttributes? = null
    var createdTrack: AndroidBitPerfectTrack? = null
        private set

    override val sdk get() = Build.VERSION.SDK_INT
    override val usage get() = attributes.usage

    override fun devices(): List<BitPerfectDevice> = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        .filter { it.isExclusiveDacCandidate() }
        .onEach { nativeDevices[it.id] = it }
        .map(CurrentMusicAudioDiagnostics::device)

    private fun nativeDevice(value: BitPerfectDevice) = requireNotNull(nativeDevices[value.id])

    override fun mixers(device: BitPerfectDevice): List<BitPerfectMixer> {
        val list = manager.getSupportedMixerAttributes(nativeDevice(device))
        supportedByDevice[device.id] = list
        return list.mapIndexed { index, mixer -> mixer.snapshot(index) }
    }

    override fun setPreferred(device: BitPerfectDevice, mixer: BitPerfectMixer): Boolean {
        val nativeMixer = requireNotNull(supportedByDevice[device.id]?.getOrNull(mixer.token)) {
            "Mixer token ${mixer.token} unavailable for device ${device.id}"
        }
        val accepted = manager.setPreferredMixerAttributes(attributes, nativeDevice(device), nativeMixer)
        if (accepted) selectedMixer = nativeMixer
        return accepted
    }

    override fun getPreferred(device: BitPerfectDevice) =
        manager.getPreferredMixerAttributes(attributes, nativeDevice(device))?.snapshot(-1)

    override fun clearPreferred(device: BitPerfectDevice) =
        manager.clearPreferredMixerAttributes(attributes, nativeDevice(device))

    override fun createTrack(mixer: BitPerfectMixer): BitPerfectTrack {
        // Keep the exact HAL-returned AudioFormat, including its positional/index masks.
        val actualFormat = requireNotNull(selectedMixer) {
            "Preferred mixer attributes not selected before track creation"
        }.format
        val frameSize = Util.getPcmFrameSize(actualFormat.encoding, actualFormat.channelCount)
        val trackingMask = if (decoded.channelMask != Format.NO_VALUE) decoded.channelMask else Util.getAudioTrackChannelConfig(decoded.channelCount)
        // This legacy sizing API accepts positional masks only. This does NOT select the track format.
        val minimum = AudioTrack.getMinBufferSize(actualFormat.sampleRate, trackingMask, actualFormat.encoding)
        CurrentMusicAudioDiagnostics.record("minBufferBytes=$minimum frameBytes=$frameSize trackingPositionMask=0x${trackingMask.toString(16)}")
        if (minimum <= 0) throw BitPerfectFailure(BitPerfectFailureCode.TRACK_INITIALIZATION, "AudioTrack 缓冲区查询拒绝此 PCM 格式，返回 $minimum")
        val bytes = ((maxOf(minimum, actualFormat.sampleRate * frameSize / 4) + frameSize - 1) / frameSize) * frameSize
        val track = AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(actualFormat)
            .setBufferSizeInBytes(bytes).setTransferMode(AudioTrack.MODE_STREAM).build()
        return try {
            // AudioTrackAudioOutput uses channelMask only to count interleaved channels for its clock.
            // The AudioTrack itself was already constructed above from the unchanged HAL AudioFormat.
            val config = AudioOutputProvider.OutputConfig.Builder().setEncoding(actualFormat.encoding)
                .setSampleRate(actualFormat.sampleRate).setChannelMask(trackingMask).setBufferSize(bytes)
                .setAudioAttributes(media).setAudioSessionId(track.audioSessionId).build()
            AndroidBitPerfectTrack(track, AudioTrackAudioOutput(track, config, null, 1f, clock), nativeDevices)
                .also { createdTrack = it }
        } catch (e: Exception) { track.release(); throw e }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class AndroidBitPerfectTrack(
    val track: AudioTrack,
    val output: AudioTrackAudioOutput,
    private val devices: Map<Int, AudioDeviceInfo>,
) : BitPerfectTrack {
    override val initialized get() = track.state == AudioTrack.STATE_INITIALIZED
    override val format get() = track.format.snapshot()
    override val playing get() = track.playState == AudioTrack.PLAYSTATE_PLAYING
    override val routedDeviceId get() = track.routedDevice?.id
    override fun prefer(device: BitPerfectDevice) = track.setPreferredDevice(requireNotNull(devices[device.id]))
    override fun pauseAndFlush() { try { track.pause() } finally { track.flush() } }
    override fun release() {
        try { output.release() }
        catch (e: Exception) {
            // If Media3 fails before scheduling its asynchronous release, still release the track.
            runCatching { track.release() }
                .onFailure { CurrentMusicAudioDiagnostics.record("cleanup.rawAudioTrack=${it.javaClass.simpleName}") }
            throw e
        }
    }
}

private fun AudioFormat.snapshot() = BitPerfectPcm(sampleRate, encoding, channelCount, channelMask, channelIndexMask)
@androidx.annotation.RequiresApi(34)
private fun AudioMixerAttributes.snapshot(token: Int) = BitPerfectMixer(token, format.snapshot(), mixerBehavior)
internal fun pcmLabel(encoding: Int) = bitPerfectEncodingLabel(encoding)
