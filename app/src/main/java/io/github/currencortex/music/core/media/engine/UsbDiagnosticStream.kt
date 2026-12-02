package io.github.currencortex.music.core.media.engine

import androidx.media3.exoplayer.audio.AudioOutput
import io.github.currencortex.music.core.media.BitPerfectStream
import io.github.currencortex.music.core.media.NeteaseUsbStream
import java.nio.ByteBuffer

/** Authorized USB FD and descriptor declarations do not establish the DAC's active clock/format. */
internal data class UsbOutputSnapshot(
    val deviceLabel: String,
    val requestedWireFormat: AudioPcmFormat,
    val declaredCapabilities: String,
    val softwareBufferFrames: Long,
    val validBits: Int,
    val subslotBytes: Int,
    val hardwareVolume: Boolean,
    val bitExactPcm: Boolean,
    val volumeSummary: String,
)

internal fun usbDiagnostics(previous: AudioDiagnosticsSnapshot, snapshot: UsbOutputSnapshot) = previous.copy(
    backend = "USB Host / 网易云原生引擎",
    device = snapshot.deviceLabel,
    // UsbDevice.deviceId and AudioDeviceInfo.id are different namespaces.
    deviceId = null,
    output = snapshot.requestedWireFormat,
    softwareBufferFrames = snapshot.softwareBufferFrames,
    deviceBufferFrames = null,
    capacityFrames = null,
    underruns = null,
    latencyMs = null,
    latencyEvidence = "驱动未提供可验证的 DAC 时间戳或输出延迟",
    usbCapabilities = snapshot.declaredCapabilities,
    formatEvidence = "UAC 请求 ${snapshot.requestedWireFormat.describe()}（有效 ${snapshot.validBits}-bit / ${snapshot.subslotBytes}B 容器 · ${snapshot.volumeSummary} · 已禁用淡入）；物理 DAC 时钟未实测",
    bitPerfect = if (snapshot.bitExactPcm) BitPerfectEvidence.USB_HOST_BIT_EXACT else BitPerfectEvidence.UNVERIFIED,
)

/** Samples metadata on the writer thread; never adds a second PCM buffer, DSP or audio owner. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class UsbDiagnosticStream(
    private val delegate: NeteaseUsbStream,
    private val diagnostics: AudioDiagnostics,
    private val primary: () -> Boolean,
) : BitPerfectStream {
    private var lastPublishedHardwareVolume: Boolean? = null
    private fun publish() {
        val hwVol = delegate.hardwareVolumeActive
        if (lastPublishedHardwareVolume == hwVol || !primary()) return
        val value = delegate.snapshot()
        diagnostics.update { usbDiagnostics(it, value) }
        lastPublishedHardwareVolume = hwVol
    }

    override val supportsPlayerVolume: Boolean get() = delegate.supportsPlayerVolume

    override val output: AudioOutput = object : AudioOutput by delegate.output {
        override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
            val result = delegate.output.write(buffer, encodedAccessUnitCount, presentationTimeUs)
            runCatching { publish() } // Observers must never turn successful delivery into output failure.
            return result
        }

        override fun play() {
            delegate.output.play()
            runCatching { publish() }
        }
    }

    override fun verify() {
        delegate.verify()
        runCatching { publish() }
    }

    override fun close() = delegate.close()
}
