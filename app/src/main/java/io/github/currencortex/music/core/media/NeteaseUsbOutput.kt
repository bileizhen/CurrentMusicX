package io.github.currencortex.music.core.media

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.media.AudioDeviceInfo
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import io.github.currencortex.music.data.settings.AudioOutputSettings
import io.github.currencortex.music.data.settings.UsbVolumeMode
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@androidx.annotation.Keep
internal object NeteaseUsbBridge {
    const val ADAPTER = "ncm-usb-v5-hwvol-nofade-3byte-384k"
    const val SHA256 = "150daa62df3b2f5a9b9bb5d54a3108e90495e50853c4b5ac7df3f63137f70a7a"
    private var loaded = false

    @Synchronized fun load(context: Context) {
        if (loaded) return
        check(android.os.Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a") {
            "[USB_ABI] 当前设备不支持 arm64 USB 独占引擎"
        }
        val binary = File(context.applicationInfo.nativeLibraryDir, "libncmusbaudio.so")
        check(binary.isFile && binary.inputStream().use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = ByteArray(16384)
            while (true) { val count = input.read(bytes); if (count < 0) break; digest.update(bytes, 0, count) }
            digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == SHA256
        }) { "[USB_DRIVER_HASH] USB 独占引擎缺失或版本不匹配" }
        try {
            System.loadLibrary("ncmusbaudio")
            System.loadLibrary("currentmusic_netease_usb")
            check(checkAbi()) { "[USB_DRIVER_ABI] USB 引擎接口校验失败" }
        } catch (e: LinkageError) { throw IllegalStateException("[USB_DRIVER_LOAD] USB 引擎或适配库加载失败", e) }
        loaded = true
    }

    external fun checkAbi(): Boolean
    external fun open(
        fd: Int,
        rate: Int,
        channels: Int,
        sourceBits: Int,
        initialVolume: Float,
        disableFadeIn: Boolean,
        outNegotiated: IntArray,
    ): Long
    external fun setVolume(handle: Long, volume: Float): Boolean
    external fun diagnostics(): String
    external fun testFormatSelection(): Boolean
    external fun testTransferState(raw: Int, detached: Boolean): Boolean
    external fun testWritePolicy(): Boolean
    external fun write(handle: Long, buffer: ByteBuffer, offset: Int, bytes: Int): Int
    external fun play(handle: Long, playing: Boolean)
    external fun position(handle: Long): Long
    external fun verify(handle: Long)
    external fun close(handle: Long)
}

private object OriginalUsbDriver : NeteaseUsbDriver {
    private inline fun <T> native(action: () -> T): T {
        try { return action() }
        finally { runCatching { NeteaseUsbBridge.diagnostics().lineSequence().filter(String::isNotBlank).forEach(CurrentMusicAudioDiagnostics::record) } }
    }

    override fun open(fd: Int, pcm: NeteaseUsbPcm, initialVolume: Float, disableFadeIn: Boolean): NeteaseUsbOpenResult {
        val negotiated = IntArray(4)
        val handle = native {
            NeteaseUsbBridge.open(fd, pcm.rate, pcm.channels, pcm.validBits, initialVolume, disableFadeIn, negotiated)
        }
        return NeteaseUsbOpenResult(
            handle = handle,
            wire = NeteaseUsbWireFormat(
                rate = pcm.rate,
                channels = pcm.channels,
                subslotBytes = negotiated[0].coerceIn(2, 4),
                validBits = negotiated[1].coerceIn(16, 32),
                hardwareVolume = negotiated[2] != 0,
                candidateIndex = negotiated[3],
            ),
        )
    }

    override fun setVolume(handle: Long, volume: Float) = native { NeteaseUsbBridge.setVolume(handle, volume) }
    override fun write(handle: Long, buffer: ByteBuffer) = native { NeteaseUsbBridge.write(handle, buffer, buffer.position(), buffer.remaining()) }
    override fun play(handle: Long, playing: Boolean) = native { NeteaseUsbBridge.play(handle, playing) }
    override fun position(handle: Long) = native { NeteaseUsbBridge.position(handle) }
    override fun verify(handle: Long) = native { NeteaseUsbBridge.verify(handle) }
    override fun close(handle: Long) = native { NeteaseUsbBridge.close(handle) }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class NeteaseUsbStream private constructor(
    private val context: Context,
    private val session: NeteaseUsbSession,
    private val deviceId: Int,
    private val deviceLabel: String,
    private val declared: UsbAudioDescriptorReport,
    private val volumeMode: UsbVolumeMode,
    report: (String) -> Unit,
) : BitPerfectStream {
    private val closed = AtomicBoolean(false)
    private val outputImpl = OriginalUsbOutput(session, UsbMediaVolume(context), volumeMode, report, ::close)
    override val supportsPlayerVolume: Boolean get() = true
    override val output: AudioOutput get() = outputImpl
    val hardwareVolumeActive: Boolean get() = session.hardwareVolumeActive

    fun snapshot(): io.github.currencortex.music.core.media.engine.UsbOutputSnapshot {
        val wire = session.wire
        val hwVol = session.hardwareVolumeActive
        val capability = if (!declared.valid) "系统未提供有效 USB 描述符；DAC 能力未验证" else {
            val entries = declared.formats.take(8).joinToString("；") { value ->
                val rates = when {
                    value.discreteRates.isNotEmpty() -> value.discreteRates.joinToString("/") + " Hz"
                    value.continuousRateRange != null -> "${value.continuousRateRange.first}–${value.continuousRateRange.last} Hz"
                    else -> "时钟范围未查询"
                }
                "UAC${value.uacVersion} ${value.channels}ch/${value.validBits}bit/${value.subslotBytes}B $rates"
            }
            "描述符声明 ${declared.formats.size} 个 PCM alternate：${entries.ifBlank { "无可解析声明" }}"
        }
        val volumeSummary = when {
            volumeMode == UsbVolumeMode.FIXED_FULL_SCALE -> "固定满幅逐位直出"
            hwVol -> "DAC 硬件音量"
            session.hardwareVolumeFallback -> "系统软件音量（硬件音量回退）"
            else -> "系统软件音量"
        }
        val bitExactPcm = volumeMode == UsbVolumeMode.FIXED_FULL_SCALE || hwVol
        return io.github.currencortex.music.core.media.engine.UsbOutputSnapshot(
            deviceLabel = deviceLabel,
            requestedWireFormat = io.github.currencortex.music.core.media.engine.AudioPcmFormat(wire.rate, wire.encoding, wire.channels),
            declaredCapabilities = capability,
            softwareBufferFrames = outputImpl.bufferSizeInFrames,
            validBits = wire.validBits,
            subslotBytes = wire.subslotBytes,
            hardwareVolume = hwVol,
            bitExactPcm = bitExactPcm,
            volumeSummary = volumeSummary,
        )
    }

    private val detached = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            @Suppress("DEPRECATION") val device = intent.getParcelableExtra<android.hardware.usb.UsbDevice>(UsbManager.EXTRA_DEVICE)
            if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED && device?.deviceId == deviceId) {
                CurrentMusicAudioDiagnostics.record("usbHost.finalState=DISCONNECTED")
                report("USB 独占已停止：[USB_DISCONNECTED] USB DAC 已断开")
                cleanup.execute { close() }
            }
        }
    }
    private var registered = false

    @Synchronized private fun register() {
        ContextCompat.registerReceiver(context, detached, IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED), ContextCompat.RECEIVER_NOT_EXPORTED)
        registered = true
        session.verify() // Catch detach between open and receiver registration.
    }

    override fun verify() { check(!closed.get()) { "[USB_CLOSED] USB 输出已释放" }; outputImpl.verify() }

    @Synchronized override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try { if (registered) { registered = false; context.unregisterReceiver(detached) } }
        finally { try { session.close() } finally { CurrentMusicAudioDiagnostics.record("usbHost.resources=RELEASED") } }
    }

    companion object {
        private val cleanup = Executors.newSingleThreadExecutor { task -> Thread(task, "UsbExclusiveCleanup").apply { isDaemon = true } }

        fun open(
            context: Context,
            format: Format,
            sourceBits: Int,
            settings: AudioOutputSettings,
            report: (String) -> Unit,
        ): NeteaseUsbStream {
            val effectiveBits = sourceBits.takeIf { it in setOf(16, 24, 32) }
                ?: NeteaseUsbPcm.defaultSourceBits(format.pcmEncoding)
            val pcm = NeteaseUsbPcm(format.sampleRate, format.channelCount, format.pcmEncoding, effectiveBits)
            pcm.validate()
            val app = context.applicationContext
            NeteaseUsbBridge.load(app)
            val manager = app.getSystemService(UsbManager::class.java)
            val device = NeteaseUsbDevices.select(NeteaseUsbDevices.devices(app), settings.usbDeviceKey)
            val permitted = manager.hasPermission(device)
            CurrentMusicAudioDiagnostics.record(
                "usbHost.engine=NetEase9.6.15 adapter=${NeteaseUsbBridge.ADAPTER} abi=arm64 sha256=${NeteaseUsbBridge.SHA256} " +
                    "vendor=${device.vendorId} product=${device.productId} permission=$permitted decoded=$pcm volumeMode=${settings.usbVolumeMode.name} AndroidMixer=unused",
            )
            check(permitted) { "[USB_PERMISSION] 请在音频输出设置中授权访问 USB DAC" }
            val connection = manager.openDevice(device) ?: error("[USB_OPEN] Android 无法打开已授权的 USB DAC")
            val declared = try { UsbAudioDescriptorParser.parse(connection.rawDescriptors) }
            catch (_: Exception) { UsbAudioDescriptorReport(emptyList(), "系统未提供描述符") }
            CurrentMusicAudioDiagnostics.record(
                "usbHost.descriptorFormats=${declared.formats.size} " +
                    "descriptorRead=${if (declared.valid) "OK" else "INVALID"} " +
                    "rates=descriptor_declarations UAC2_clock_ranges=not_queried",
            )
            val initialVolume = if (settings.usbVolumeMode == UsbVolumeMode.FIXED_FULL_SCALE) 1f else UsbMediaVolume(app).fraction()
            val session = NeteaseUsbSession.open(
                pcm = pcm,
                permitted = permitted,
                fd = connection.fileDescriptor,
                connection = AutoCloseable { connection.close() },
                connected = { manager.deviceList.values.any { it.deviceId == device.deviceId } && manager.hasPermission(device) },
                driver = OriginalUsbDriver,
                initialVolume = initialVolume,
                disableFadeIn = true,
            )
            val wire = session.wire
            CurrentMusicAudioDiagnostics.record(
                "usbHost.negotiated wire=${wire.rate}Hz/${wire.validBits}bit/${wire.subslotBytes}B/${wire.channels}ch " +
                    "hwVolume=${wire.hardwareVolume} zeroCopy=${pcm.encoding == wire.encoding} fadeIn=disabled",
            )
            val stream = NeteaseUsbStream(app, session, device.deviceId, NeteaseUsbDevices.label(device), declared, settings.usbVolumeMode, report)
            try { stream.register() } catch (e: Exception) { stream.close(); throw e }
            CurrentMusicAudioDiagnostics.record("usbHost.finalState=OPENED positionClock=engine_queue_estimate")
            val volNote = when {
                settings.usbVolumeMode == UsbVolumeMode.FIXED_FULL_SCALE -> "固定满幅直出"
                wire.hardwareVolume -> "DAC 硬件音量"
                else -> "系统媒体音量"
            }
            report("USB 独占 · ${NeteaseUsbDevices.label(device)} · ${wire.rate} Hz / ${wire.validBits}-bit(${wire.subslotBytes}B) · $volNote")
            return stream
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class OriginalUsbOutput(
    private val session: NeteaseUsbSession,
    private val mediaVolume: UsbMediaVolume,
    private val volumeMode: UsbVolumeMode,
    private val report: (String) -> Unit,
    private val releaseStream: () -> Unit,
) : AudioOutput {
    private val listeners = mutableSetOf<AudioOutput.Listener>()
    private var playing = false
    private var draining = false
    private var bytes = 0L
    private var announced = false
    private var released = false
    private var playerVolume = 1f
    private var hardwareFallbackReported = false
    private var lastPosition = 0L
    private var lastAdvance = SystemClock.elapsedRealtime()

    fun verify() {
        session.verify()
        val pendingUs = bytes / session.pcm.frameBytes * 1_000_000 / sampleRate - lastPosition
        if (playing && pendingUs > 20000 && SystemClock.elapsedRealtime() - lastAdvance > 5000)
            error("[USB_STALLED] USB 输出超过 5 秒未前进，请检查 DAC 和完整诊断")
    }

    override fun play() { session.play(true); playing = true; lastAdvance = SystemClock.elapsedRealtime() }
    override fun pause() { session.play(false); playing = false }

    override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
        verify()
        val softwareGain = resolveUsbSoftwareGain(
            volumeMode = volumeMode,
            mediaVolumeFraction = mediaVolume.fraction(),
            mediaVolumeGain = mediaVolume.gain(),
            playerVolume = playerVolume,
            hardwareVolumeActive = session.hardwareVolumeActive,
            applyHardwareVolume = { target ->
                val ok = session.setHardwareVolume(target)
                if (!ok && !hardwareFallbackReported) {
                    hardwareFallbackReported = true
                    CurrentMusicAudioDiagnostics.record("usbHost.hardwareVolume.fallback=software target=$target")
                    val wire = session.wire
                    report("USB 独占 · ${wire.rate} Hz / ${wire.validBits}-bit(${wire.subslotBytes}B) · 硬件音量失败，已切换软件音量")
                }
                ok
            },
        )
        bytes += session.write(buffer, softwareGain)
        return !buffer.hasRemaining()
    }

    override fun getPositionUs(): Long {
        val duration = bytes / session.pcm.frameBytes * 1_000_000 / sampleRate
        val position = session.position().coerceAtMost(duration)
        if (position > lastPosition) {
            lastPosition = position; lastAdvance = SystemClock.elapsedRealtime()
            if (!announced) {
                announced = true
                val hwVol = session.hardwareVolumeActive
                val bitExact = volumeMode == UsbVolumeMode.FIXED_FULL_SCALE || hwVol
                CurrentMusicAudioDiagnostics.record("usbHost.finalState=ADVANCING bitExactPcm=$bitExact")
                val wire = session.wire
                val volNote = when {
                    volumeMode == UsbVolumeMode.FIXED_FULL_SCALE -> "固定满幅直出"
                    hwVol -> "硬件音量"
                    else -> "软件音量"
                }
                report("USB 独占 · ${wire.rate} Hz / ${wire.validBits}-bit(${wire.subslotBytes}B) · $volNote · 输出运行中")
                listeners.toList().forEach { it.onPositionAdvancing(System.currentTimeMillis()) }
            }
        }
        if (draining && position >= duration && playing) pause()
        return position
    }

    // The raw sink handles flush by closing/recreating this entire stream. Never
    // reset the engine ring while Media3 still accounts those bytes as submitted.
    override fun flush() { release() }
    override fun stop() { draining = true }

    override fun release() {
        if (released) return
        released = true
        try { releaseStream() } finally { listeners.toList().forEach { it.onReleased() } }
    }

    override fun setVolume(volume: Float) {
        val gain = usbVolumeGain(volume)
        if (this.playerVolume != gain) CurrentMusicAudioDiagnostics.record("usbHost.playerVolume=$gain")
        this.playerVolume = gain
    }

    override fun isOffloadedPlayback() = false
    override fun getAudioSessionId() = C.AUDIO_SESSION_ID_UNSET
    override fun getSampleRate() = session.pcm.rate
    override fun getBufferSizeInFrames() = sampleRate * session.pcm.bufferDurationMs / 1000L
    override fun getPlaybackParameters() = PlaybackParameters.DEFAULT
    override fun isStalled() = false
    override fun addListener(listener: AudioOutput.Listener) { listeners += listener }
    override fun removeListener(listener: AudioOutput.Listener) { listeners -= listener }
    override fun setPlaybackParameters(playbackParams: PlaybackParameters) = Unit
    override fun setOffloadDelayPadding(delayInFrames: Int, paddingInFrames: Int) = Unit
    override fun setOffloadEndOfStream() = Unit
    override fun attachAuxEffect(effectId: Int) = Unit
    override fun setAuxEffectSendLevel(level: Float) = Unit
    override fun setPreferredDevice(preferredDevice: AudioDeviceInfo?) = Unit // Actual route is the authorized USB FD.
    override fun canReuseAudioOutput(currentConfig: AudioOutputProvider.OutputConfig,
        newFormat: AudioOutputProvider.FormatConfig, newConfig: AudioOutputProvider.OutputConfig) = false
}

internal fun resolveUsbSoftwareGain(
    volumeMode: UsbVolumeMode,
    mediaVolumeFraction: Float,
    mediaVolumeGain: Float,
    playerVolume: Float,
    hardwareVolumeActive: Boolean,
    applyHardwareVolume: (Float) -> Boolean,
): Float {
    val player = usbVolumeGain(playerVolume)
    if (player == 0f) {
        if (hardwareVolumeActive) applyHardwareVolume(0f)
        return 0f
    }
    if (volumeMode == UsbVolumeMode.FIXED_FULL_SCALE) {
        if (hardwareVolumeActive) applyHardwareVolume(1f)
        return 1f
    }
    val mediaFraction = usbVolumeGain(mediaVolumeFraction)
    if (mediaFraction == 0f) {
        if (hardwareVolumeActive) applyHardwareVolume(0f)
        return 0f
    }
    if (hardwareVolumeActive && applyHardwareVolume(mediaFraction * player)) {
        return 1f
    }
    return usbVolumeGain(mediaVolumeGain) * player
}
